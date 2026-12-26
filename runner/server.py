#!/usr/bin/env python3
"""
9droid Runner — server MCP (Streamable HTTP) untuk VPS.

Memberi agent 9droid "komputer" sendiri:
  * shell di container Docker terpisah per workspace (bukan di sistem VPS),
  * baca/tulis file, link unduhan,
  * build APK Android dengan kunci tanda tangan tetap,
  * preview website publik instan.

Tanpa dependensi selain Python 3 standar. Konfigurasi lewat environment
(lihat /etc/9runner/env yang dibuat install.sh).
"""
import base64
import hashlib
import fnmatch
import tempfile
import hmac
import json
import os
import re
import secrets
import shutil
import socket
import subprocess
import sys
import threading
import time
import urllib.parse
import urllib.request
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

VERSION = "1.24.0"
TOKEN = os.environ.get("RUNNER_TOKEN", "")
DATA = Path(os.environ.get("RUNNER_DATA", "/srv/9runner"))
HOST = os.environ.get("RUNNER_HOST", "127.0.0.1")
PORT = int(os.environ.get("RUNNER_PORT", "8787"))
IMAGE = os.environ.get("RUNNER_IMAGE", "9runner-ws")
CPUS = str(min(float(os.environ.get("RUNNER_CPUS", "8") or 8), float(os.cpu_count() or 1)))
MEMORY = os.environ.get("RUNNER_MEMORY", "12g")
IDLE_STOP_SEC = int(os.environ.get("RUNNER_IDLE_STOP_MIN", "30")) * 60
PUBLIC_URL_ENV = os.environ.get("RUNNER_PUBLIC_URL", "").rstrip("/")
# Domain untuk website buatan agent: <nama>.SITES_DOMAIN (butuh wildcard DNS/tunnel ke runner).
SITES_DOMAIN = os.environ.get("RUNNER_SITES_DOMAIN", "").strip().strip(".").lower()
TUNNEL_LOG = Path(os.environ.get("RUNNER_TUNNEL_LOG", "/var/log/9runner-tunnel.log"))
GITHUB_TOKEN = os.environ.get("RUNNER_GITHUB_TOKEN", "")
KEY_PASS = os.environ.get("RUNNER_KEY_PASS", "")
NO_DOCKER = os.environ.get("RUNNER_NO_DOCKER") == "1"  # hanya untuk uji lokal
APP_DIR = Path(os.environ.get("RUNNER_APP", "/opt/9runner"))
RUNNER_TZ = os.environ.get("RUNNER_TZ", "Asia/Jakarta")
# Mode ringan untuk VPS kecil (RAM ≤ 1–2 GB, 1 core): tanpa Android SDK/LibreOffice/Chromium/AI lokal,
# satu tugas agent sekaligus. Build APK dialihkan ke GitHub Actions.
LITE = os.environ.get("RUNNER_LITE") == "1"
LITE_OFF = {"build_android", "browse", "transcribe", "semantic_search", "image_tools", "clean_audio", "local_image", "ocr"}
LITE_MSG = ("Fitur ini tidak tersedia di mode ringan VPS (RAM kecil). Untuk APK: push ke GitHub dan biarkan GitHub Actions "
            "yang build. Untuk mengaktifkan semua fitur, pakai VPS ≥ 4 GB RAM lalu jalankan: 9runner penuh")
_lite_slot = threading.BoundedSemaphore(1)
NETWORK = "9runner-net"
# Naikkan bila mount/konfigurasi container berubah: container lama dibuat ulang otomatis (file /work tetap).
CONTAINER_REV = "5"

WS_DIR = DATA / "ws"
CKPT_DIR = DATA / "checkpoints"      # checkpoint percakapan agent per sesi (lanjut setelah terputus)
SNAP_DIR = DATA / "snapshots"        # snapshot workspace sebelum perubahan
SESS_FILES_DIR = DATA / "sessfiles"  # file yang dibuat agent per sesi
SESSION_WS = DATA / "session_ws.json"
JOB_DIR = DATA / "jobs"
PREVIEW_DIR = DATA / "preview"
UPLOAD_DIR = DATA / "uploads"
TASK_DIR = DATA / "tasks"
for d in (WS_DIR, JOB_DIR, PREVIEW_DIR, UPLOAD_DIR, TASK_DIR):
    d.mkdir(parents=True, exist_ok=True)

MAX_OUT = 12000
PROTOCOLS = ("2025-06-18", "2025-03-26", "2024-11-05")

# ---------------------------------------------------------------------------
# Util
# ---------------------------------------------------------------------------


def public_url() -> str:
    if PUBLIC_URL_ENV:
        return PUBLIC_URL_ENV
    try:
        text = TUNNEL_LOG.read_text(errors="ignore")
        found = re.findall(r"https://[a-z0-9-]+\.trycloudflare\.com", text)
        if found:
            return found[-1]
    except OSError:
        pass
    return f"http://{HOST}:{PORT}"


def ws_name(raw) -> str:
    if str(raw or "") == "_uploads":
        return "_uploads"
    name = re.sub(r"[^a-z0-9-]+", "-", str(raw or "default").lower()).strip("-")[:40]
    return name or "default"


def ws_path(ws: str) -> Path:
    if ws == "_uploads":
        return UPLOAD_DIR
    p = WS_DIR / ws
    p.mkdir(parents=True, exist_ok=True)
    return p


def safe_join(base: Path, rel: str) -> Path:
    rel = (rel or ".").strip()
    if rel.startswith("/work"):
        rel = rel[len("/work"):]
    target = (base / rel.lstrip("/")).resolve()
    if target != base.resolve() and base.resolve() not in target.parents:
        raise ValueError("Path di luar workspace tidak diizinkan")
    return target


def sign(path: str) -> str:
    return hmac.new(TOKEN.encode(), path.encode(), hashlib.sha256).hexdigest()[:24]


def file_link(ws: str, rel: str) -> str:
    rel = rel.lstrip("/")
    key = f"{ws}/{rel}"
    return f"{public_url()}/dl/{sign(key)}/{urllib.parse.quote(key)}"


def clip(text: str, limit: int = MAX_OUT) -> str:
    if len(text) <= limit:
        return text
    head = text[: limit // 5]
    tail = text[-(limit - len(head)):]
    return f"{head}\n…[{len(text) - limit} karakter dipotong]…\n{tail}"


# ---------------------------------------------------------------------------
# Container per workspace
# ---------------------------------------------------------------------------

_last_used: dict = {}
_lock = threading.Lock()


def container_name(ws: str) -> str:
    return f"9r-{ws}"


def ensure_container(ws: str) -> None:
    if NO_DOCKER:
        return
    name = container_name(ws)
    with _lock:
        _last_used[ws] = time.time()
        st = subprocess.run(["docker", "inspect", "-f", '{{.State.Running}} {{index .Config.Labels "9runner.rev"}}', name],
                            capture_output=True, text=True)
        if st.returncode == 0:
            running, _, rev = st.stdout.strip().partition(" ")
            if rev != CONTAINER_REV:
                subprocess.run(["docker", "rm", "-f", name], capture_output=True)
            elif running == "true":
                return
            else:
                subprocess.run(["docker", "start", name], capture_output=True, check=True)
                return
        ensure_network()
        cmd = [
            "docker", "run", "-d", "--name", name, "--hostname", ws,
            "--label", f"9runner.rev={CONTAINER_REV}", "--network", NETWORK,
            "-v", f"{UPLOAD_DIR}:/uploads",
            "-v", f"{APP_DIR / 'bin'}:/opt/9r-bin:ro",
            "-v", f"{DATA / 'assets'}:/opt/9r-assets:ro",
            "-v", f"{DATA / 'cache' / 'whisper'}:/root/.cache/huggingface",
            "-e", f"TZ={RUNNER_TZ}",
            "--cpus", CPUS, "--memory", MEMORY, "--pids-limit", "4096",
            "--restart", "no",
            "-v", f"{ws_path(ws)}:/work",
            "-v", f"{DATA / 'cache' / 'gradle'}:/root/.gradle",
            "-v", f"{DATA / 'cache' / 'android'}:/root/.android",
            "-v", f"{DATA / 'cache' / 'npm'}:/root/.npm",
            "-v", f"{DATA / 'cache' / 'pip'}:/root/.cache/pip",
            "-v", f"{DATA / 'keys'}:/keys:ro",
            "-e", f"RUNNER_KEY_PASS={KEY_PASS}",
            "-w", "/work",
        ]
        if GITHUB_TOKEN:
            cmd += ["-e", f"GH_TOKEN={GITHUB_TOKEN}"]
        cmd += [IMAGE, "sleep", "infinity"]
        r = subprocess.run(cmd, capture_output=True, text=True)
        if r.returncode != 0:
            raise RuntimeError(f"Gagal menyalakan container: {r.stderr.strip()}")
        # Kredensial git membaca $GH_TOKEN saat dipakai (dikirim 9droid per perintah).
        subprocess.run(["docker", "exec", name, "bash", "-lc",
                        "git config --global credential.helper '!f() { test -n \"$GH_TOKEN\" && echo username=x-access-token && echo password=$GH_TOKEN; }; f'"],
                       capture_output=True)


_net_ok = False


def ensure_network() -> None:
    global _net_ok
    if _net_ok or NO_DOCKER:
        return
    if subprocess.run(["docker", "network", "inspect", NETWORK], capture_output=True).returncode != 0:
        subprocess.run(["docker", "network", "create", NETWORK], capture_output=True)
    _net_ok = True


def docker(*args, timeout=120) -> subprocess.CompletedProcess:
    return subprocess.run(["docker", *args], capture_output=True, text=True, timeout=timeout)


def gh_env() -> list:
    tok = ""
    try:
        tok = json.loads((DATA / "agent.json").read_text()).get("github_token") or ""
    except (OSError, ValueError):
        pass
    tok = tok or GITHUB_TOKEN
    return ["-e", f"GH_TOKEN={tok}", "-e", f"GITHUB_TOKEN={tok}"] if tok else []


def free_memory() -> dict:
    """Hentikan daemon Gradle/Kotlin yang menganggur di semua workspace (container & file tetap)."""
    names = [] if NO_DOCKER else docker("ps", "--filter", "name=^9r-", "--filter", "label=9runner.rev",
                                        "--format", "{{.Names}}").stdout.split()
    stopped = 0
    for name in names:
        ws = name[3:]
        if any(j.ws == ws and j.running() for j in JOBS.values()):
            continue  # jangan ganggu build yang sedang berjalan
        r = subprocess.run(["docker", "exec", name, "sh", "-c",
                            "pkill -f GradleDaemon; pkill -f KotlinCompileDaemon; pkill -f GradleWorkerMain; true"],
                           capture_output=True)
        stopped += r.returncode == 0
    return {"containers": len(names), "cleaned": stopped}


def idle_reaper() -> None:
    last_sites = 0.0
    while True:
        time.sleep(120)
        now = time.time()
        if now - last_sites > 3600:
            last_sites = now
            try:
                gone = cleanup_temp_sites()
                if gone:
                    print(f"situs sementara dibersihkan: {', '.join(gone)}", file=sys.stderr, flush=True)
            except Exception:
                pass
        # Container yang menyala sejak sebelum runner restart belum tercatat — mulai hitung idle-nya sekarang.
        if not NO_DOCKER:
            for name in docker("ps", "--filter", "name=^9r-", "--filter", "label=9runner.rev", "--format", "{{.Names}}").stdout.split():
                _last_used.setdefault(name[3:], now)
        for ws, t in list(_last_used.items()):
            busy = any(j.ws == ws and j.running() for j in JOBS.values())
            if not busy and now - t > IDLE_STOP_SEC:
                subprocess.run(["docker", "stop", "-t", "5", container_name(ws)], capture_output=True)
                _last_used.pop(ws, None)


# ---------------------------------------------------------------------------
# Job (perintah yang bisa berjalan lama)
# ---------------------------------------------------------------------------


class Job:
    def __init__(self, ws: str, script: str, label: str):
        self.id = secrets.token_hex(4)
        self.ws = ws
        self.label = label
        self.log = JOB_DIR / f"{self.id}.log"
        self.started = time.time()
        self.exit_code = None
        ensure_container(ws)
        if NO_DOCKER:
            argv = ["bash", "-lc", script]
            cwd = str(ws_path(ws))
        else:
            argv = ["docker", "exec", *gh_env(), "-w", "/work", container_name(ws), "bash", "-lc", script]
            cwd = None
        self.fh = open(self.log, "wb")
        self.proc = subprocess.Popen(argv, stdout=self.fh, stderr=subprocess.STDOUT, cwd=cwd,
                                     stdin=subprocess.DEVNULL)
        threading.Thread(target=self._wait, daemon=True).start()

    def _wait(self):
        threading.Thread(target=self._watch, daemon=True).start()
        self.exit_code = self.proc.wait()
        self.fh.close()
        _last_used[self.ws] = time.time()

    def _watch(self):
        """Batas waktu: hentikan job yang macet (tanpa output 15 menit) atau berjalan > 90 menit."""
        idle_max = int(os.environ.get("RUNNER_JOB_IDLE_MIN", "15")) * 60
        total_max = int(os.environ.get("RUNNER_JOB_MAX_MIN", "90")) * 60
        last_size, last_change = -1, time.time()
        while self.running():
            time.sleep(20)
            try:
                size = self.log.stat().st_size
            except OSError:
                size = last_size
            if size != last_size:
                last_size, last_change = size, time.time()
            now = time.time()
            why = None
            if now - last_change > idle_max:
                why = f"tidak ada output selama {idle_max // 60} menit (kemungkinan macet/menunggu input)"
            elif now - self.started > total_max:
                why = f"melewati batas {total_max // 60} menit"
            if why and self.running():
                try:
                    with open(self.log, "ab") as f:
                        f.write(f"\n[9runner] Job dihentikan otomatis: {why}.\n".encode())
                except OSError:
                    pass
                self.stop()
                return

    def running(self) -> bool:
        return self.exit_code is None

    def output(self) -> str:
        try:
            return self.log.read_bytes().decode("utf-8", errors="replace")
        except OSError:
            return ""

    def stop(self):
        if self.running():
            self.proc.terminate()
            if not NO_DOCKER:
                # Hentikan juga proses di dalam container.
                subprocess.run(["docker", "exec", container_name(self.ws), "pkill", "-f", "--", self.label[:40]],
                               capture_output=True)


JOBS: dict = {}


def wait_job(job: Job, seconds: float) -> None:
    deadline = time.time() + max(0.0, min(seconds, 85.0))
    while job.running() and time.time() < deadline:
        time.sleep(0.3)


def describe_job(job: Job) -> str:
    out = job.output()
    files = re.findall(r"^9RUNNER_FILE=(.+)$", out, re.M)
    out = re.sub(r"^9RUNNER_FILE=.+\n?", "", out, flags=re.M)
    elapsed = int(time.time() - job.started)
    if job.running():
        head = (f"⏳ Masih berjalan ({elapsed} dtk) · job_id={job.id}\n"
                f"Panggil job_status dengan job_id ini untuk menunggu hasilnya.\n")
    else:
        head = f"{'✅' if job.exit_code == 0 else '❌'} Selesai dalam {elapsed} dtk · exit code {job.exit_code}\n"
    links = ""
    for f in files:
        rel = f.strip()
        if rel.startswith("/work/"):
            rel = rel[len("/work/"):]
        links += f"📦 {Path(rel).name}: {file_link(job.ws, rel)}\n"
    return head + links + "\n--- output ---\n" + (clip(out.strip()) or "(tanpa output)")


# ---------------------------------------------------------------------------
# Tools
# ---------------------------------------------------------------------------

WS_PROP = {"type": "string", "description": "Nama workspace (mis. nama proyek). Default 'default'. Tiap workspace punya container & folder /work sendiri."}

TOOLS = [
    {
        "name": "workspace",
        "description": "File lintas workspace & snapshot. action: find (cari file/folder by nama atau glob di 'pattern'; all=true = semua workspace & arsip), "
                       "import (salin 'path' dari workspace 'from' — juga dari arsip — ke workspace ini), snapshots (daftar), "
                       "restore (kembalikan workspace ke snapshot 'id', default 'latest' = sebelum perubahan terakhir), snapshot (buat sekarang), workspaces (daftar).",
        "inputSchema": {"type": "object", "properties": {
            "action": {"type": "string", "enum": ["find", "import", "snapshot", "snapshots", "restore", "workspaces"]},
            "pattern": {"type": "string"}, "all": {"type": "boolean"}, "from": {"type": "string"},
            "path": {"type": "string"}, "id": {"type": "string"}, "label": {"type": "string"},
            "workspace": WS_PROP,
        }, "required": ["action"]},
    },
    {
        "name": "shell",
        "description": ("Jalankan perintah bash di container Linux pribadi (Ubuntu, JDK 17, Android SDK, Gradle, Node, Python, git). "
                        "Folder kerja /work tersimpan permanen per workspace. Internet tersedia. "
                        "Perintah lama (build, install) otomatis jadi job: lanjutkan dengan job_status."),
        "inputSchema": {"type": "object", "properties": {
            "command": {"type": "string", "description": "Perintah bash"},
            "workspace": WS_PROP,
            "wait_seconds": {"type": "integer", "description": "Tunggu maksimal (1-85 dtk, default 60) sebelum mengembalikan job_id"},
        }, "required": ["command"]},
    },
    {
        "name": "job_status",
        "description": "Cek/tunggu job yang masih berjalan (dari shell atau build_android). Bisa juga menghentikannya.",
        "inputSchema": {"type": "object", "properties": {
            "job_id": {"type": "string"},
            "wait_seconds": {"type": "integer", "description": "Tunggu maksimal (0-85 dtk, default 85)"},
            "stop": {"type": "boolean", "description": "true = hentikan job"},
        }, "required": ["job_id"]},
        "annotations": {"readOnlyHint": True},
    },
    {
        "name": "write_files",
        "description": "Tulis satu atau banyak file ke workspace (folder dibuat otomatis). Untuk file biner isi base64=true.",
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "files": {"type": "array", "items": {"type": "object", "properties": {
                "path": {"type": "string", "description": "Path relatif terhadap /work"},
                "content": {"type": "string"},
                "append": {"type": "boolean", "description": "true = sambung di akhir file yang sudah ada"},
                "canvas_id": {"type": "string", "description": "Pengganti content: ambil isi dari kanvas ini (tidak perlu ditulis ulang)"},
                "base64": {"type": "boolean"},
            }, "required": ["path"]}},
        }, "required": ["files"]},
    },
    {
        "name": "read_file",
        "description": ("Baca/LIHAT file di workspace. Teks & kode: bernomor baris (file panjang: offset & limit). Gambar (png/jpg/webp): dilampirkan supaya kamu bisa melihatnya. PDF & dokumen Office (docx/xlsx/pptx/odt/…): halaman dirender jadi gambar + teksnya — pakai ini untuk mengecek hasil dokumen buatanmu, JANGAN menerbitkan website hanya untuk melihat file."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "path": {"type": "string"},
            "offset": {"type": "integer", "description": "Baris awal (mulai 1)"},
            "limit": {"type": "integer", "description": "Jumlah baris (default 400)"},
            "pages": {"type": "string", "description": "PDF/dokumen: halaman yang dilihat, mis. '1-3' atau '2' (default 1-3, maks 5 sekaligus)"},
        }, "required": ["path"]},
        "annotations": {"readOnlyHint": True},
    },
    {
        "name": "list_files",
        "description": "Lihat isi folder workspace (rekursif sampai kedalaman tertentu).",
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "path": {"type": "string", "description": "Default '.'"},
            "depth": {"type": "integer", "description": "Default 2, maks 5"},
        }},
        "annotations": {"readOnlyHint": True},
    },
    {
        "name": "live_preview",
        "description": "Pratinjau LANGSUNG website dari folder workspace (hot reload): halaman di HP otomatis "
                       "memuat ulang setiap file berubah — tanpa publish_preview. Pakai saat mengembangkan website, "
                       "lalu publish_preview untuk versi final.",
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "path": {"type": "string", "description": "Folder website (berisi index.html), relatif ke workspace"},
        }, "required": ["path"]},
        "annotations": {"readOnlyHint": True},
    },
    {
        "name": "file_link",
        "description": "Buat link unduhan untuk file di workspace (APK, zip, gambar, dll.) agar bisa dibuka pengguna di HP.",
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "path": {"type": "string"},
        }, "required": ["path"]},
        "annotations": {"readOnlyHint": True},
    },
    {
        "name": "build_android",
        "description": ("Build APK Android di VPS (lebih cepat dari GitHub Actions). Bisa clone/pull repo GitHub dulu. "
                        "APK release ditandatangani dengan kunci tetap runner, jadi update bisa dipasang menimpa versi lama. "
                        "Mengembalikan link unduh APK; bila belum selesai, lanjutkan dengan job_status."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "repo": {"type": "string", "description": "Opsional. owner/repo atau URL git. Di-clone/pull ke /work/<nama-repo>"},
            "branch": {"type": "string", "description": "Opsional. Branch yang di-build"},
            "path": {"type": "string", "description": "Folder proyek di workspace (bila tanpa repo). Default '.'"},
            "variant": {"type": "string", "enum": ["release", "debug"], "description": "Default release"},
            "clean": {"type": "boolean", "description": "true = build bersih (gradle clean)"},
        }},
    },
    {
        "name": "publish_preview",
        "description": ("Publikasikan folder website statis (berisi index.html) ke URL publik instan "
                        "<runner>/p/<name>/ — HANYA bila pengguna butuh link website (mis. minta dibagikan/dibuka orang lain). "
                        "Untuk mengecek hasil sendiri pakai browse path lokal; untuk dokumen/PDF pakai read_file. "
                        "Jangan pernah menerbitkan dokumen (docx/pdf) jadi website — kirim file_link saja."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "path": {"type": "string", "description": "Folder berisi index.html (mis. 'situs' atau 'dist')"},
            "name": {"type": "string", "description": "Nama URL (huruf kecil-tanda hubung). Default: alamat yang sudah dipakai "
                     "folder ini sebelumnya, atau nama workspace. Nama berbeda diabaikan kecuali new_site=true."},
            "new_site": {"type": "boolean", "description": "true HANYA bila pengguna meminta alamat/domain baru"},
        }, "required": ["path"]},
    },
    {
        "name": "semantic_search",
        "description": ("Cari kode/dokumen di workspace berdasarkan MAKNA (bukan kata persis), mis. 'bagian yang mengatur login' "
                        "atau 'tempat harga dihitung'. Pertama kali mengindeks folder (bisa beberapa menit untuk proyek besar), "
                        "berikutnya cepat. Lalu baca file lengkapnya dengan read_file."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "query": {"type": "string", "description": "Apa yang dicari, kalimat biasa (Indonesia/Inggris)"},
            "path": {"type": "string", "description": "Subfolder (default seluruh /work)"},
            "top_k": {"type": "integer", "description": "Jumlah hasil (default 8)"},
        }, "required": ["query"]},
        "annotations": {"readOnlyHint": True},
    },
    {
        "name": "ocr",
        "description": "Baca teks dari gambar/screenshot/foto dokumen/PDF hasil scan (Tesseract, Indonesia+Inggris). Teks disimpan juga ke <nama>.ocr.txt.",
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "path": {"type": "string", "description": "File gambar/PDF di /work atau /uploads"},
            "lang": {"type": "string", "description": "Bahasa Tesseract, default ind+eng"},
            "max_pages": {"type": "integer", "description": "Batas halaman PDF (default 10, maks 30)"},
        }, "required": ["path"]},
        "annotations": {"readOnlyHint": True},
    },
    {
        "name": "image_tools",
        "description": "Olah gambar dengan AI lokal di VPS. action=remove_bg: hapus latar → PNG transparan (ikon, foto produk, aset Play Store). Hasil tampil di chat.",
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "action": {"type": "string", "enum": ["remove_bg"]},
            "path": {"type": "string", "description": "Gambar sumber di /work atau /uploads"},
            "output": {"type": "string", "description": "Path hasil (default <nama>-nobg.png)"},
        }, "required": ["path"]},
    },
    {
        "name": "clean_audio",
        "description": "Bersihkan rekaman dari bising/gema (DeepFilterNet; cadangan noisereduce) → WAV bersih. Cocok sebelum transkripsi atau kloning suara.",
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "path": {"type": "string", "description": "File audio/video di /work atau /uploads"},
            "output": {"type": "string", "description": "Path hasil (default <nama>-bersih.wav)"},
        }, "required": ["path"]},
    },
    {
        "name": "local_image",
        "description": ("Buat gambar GRATIS dengan model open-source di VPS (CPU). model=sd-turbo (cepat, 512px) atau sdxl-turbo "
                        "(lebih bagus, lebih lambat). Prompt bahasa Inggris memberi hasil terbaik. Hasil tampil di chat."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "prompt": {"type": "string"},
            "model": {"type": "string", "enum": ["sd-turbo", "sdxl-turbo"]},
            "width": {"type": "integer"}, "height": {"type": "integer"},
            "steps": {"type": "integer", "description": "1–8 (default 4 untuk sd-turbo, 2 untuk sdxl-turbo)"},
            "seed": {"type": "integer"},
        }, "required": ["prompt"]},
    },
    {
        "name": "make_app_icon",
        "description": ("Buat ikon aplikasi Android seperti desainer: kamu menulis SVG, runner merender semua ukuran + lembar pratinjau "
                        "(bentuk launcher, 48px, ikon bertema, zona aman) + pemeriksaan otomatis, dan gambarnya DIKIRIM KE KAMU untuk dilihat. "
                        "Ulangi perbaikan sampai bagus (maks. 3 putaran). foreground = SVG viewBox 0 0 108 108, simbol di dalam lingkaran "
                        "tengah diameter 66 (ideal 44–60), garis tebal (≥6), 2–3 warna, tanpa teks kecil. background = warna #hex atau SVG 108×108. "
                        "monochrome opsional (siluet untuk ikon bertema). project = path proyek Android → dipasang ke res (adaptive + legacy + "
                        "monokrom) dan ikon lama dihapus. action=concepts: 2–4 konsep [{name, foreground, background}] → lembar perbandingan + "
                        "playground pilihan untuk pengguna. Ikuti /work/brand/brand.json bila ada (appIcon & warna)."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "action": {"type": "string", "enum": ["build", "concepts"]},
            "foreground": {"type": "string", "description": "SVG lapisan depan (viewBox 0 0 108 108)"},
            "foreground_path": {"type": "string", "description": "atau path file SVG di workspace"},
            "background": {"type": "string", "description": "#RRGGBB atau SVG 108×108"},
            "monochrome": {"type": "string"},
            "project": {"type": "string", "description": "path proyek Android (berisi app/src/main/res) untuk dipasang"},
            "title": {"type": "string"}, "out": {"type": "string"},
            "concepts": {"type": "array", "items": {"type": "object"}},
        }},
    },
    {
        "name": "design_studio",
        "description": ("Studio desain ala Claude: kamu menulis SATU desain lengkap (satu file HTML mandiri, CSS di dalam, konten nyata dalam bahasa pengguna, "
                        "bukan lorem ipsum). 2–3 variasi HANYA bila pengguna memintanya, dengan arah gaya yang benar-benar berbeda. Runner menyimpan, "
                        "merender versi HP (dan desktop bila platform=web), menjalankan audit otomatis (luapan, teks terpotong, kontras, "
                        "target sentuh), lalu screenshot-nya DIKIRIM KE KAMU untuk dilihat. Perbaiki yang kurang lalu panggil lagi dengan id "
                        "yang sama (maks. 2 putaran) sebelum melapor. Hasil tampil di Playground 'studio' tempat pengguna memilih variasi, "
                        "mengetuk elemen untuk diubah, dan mengekspor (Compose/web/PNG). Ikuti /work/brand/brand.json bila ada."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "id": {"type": "string", "description": "id studio dari panggilan sebelumnya (untuk revisi); kosong = studio baru"},
            "title": {"type": "string", "description": "Judul singkat, mis. 'Login aplikasi kopi'"},
            "brief": {"type": "string", "description": "Permintaan pengguna (ringkas)"},
            "platform": {"type": "string", "enum": ["hp", "web"], "description": "hp = layar aplikasi seluler; web = halaman website"},
            "variants": {"type": "array", "description": "1 desain; 2–3 hanya bila pengguna meminta pilihan", "items": {"type": "object", "properties": {
                "name": {"type": "string", "description": "Nama arah gaya, mis. 'Hangat & organik'"},
                "note": {"type": "string", "description": "1 kalimat: ide utama desainnya"},
                "html": {"type": "string", "description": "Dokumen HTML lengkap"}}}},
            "review": {"type": "boolean", "description": "Render + audit + screenshot (default true)"},
        }, "required": ["variants"]},
    },
    {
        "name": "ui_icon",
        "description": ("Pustaka ikon UI siap pakai di VPS (±17 rb ikon: Lucide, Tabler, Material Symbols — lisensi bebas). "
                        "Untuk ikon tombol/menu/navigasi JANGAN menggambar sendiri: search (kata Indonesia/Inggris; lembar ikon dikirim "
                        "sebagai gambar supaya kamu bisa memilih) lalu get (format svg untuk web, vector = Android VectorDrawable; "
                        "project = path proyek Android → langsung ke res/drawable). Pakai satu pustaka & ketebalan garis yang sama "
                        "dalam satu aplikasi (lihat brand.json)."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "action": {"type": "string", "enum": ["search", "get"]},
            "query": {"type": "string"}, "lib": {"type": "string", "enum": ["lucide", "tabler", "material"]},
            "style": {"type": "string", "description": "outline/filled (tabler), outlined/rounded (material)"},
            "limit": {"type": "integer"}, "preview": {"type": "boolean"},
            "icons": {"type": "array", "items": {"type": "string"}, "description": "mis. lucide/house, tabler/outline/home, material/rounded/home"},
            "format": {"type": "string", "enum": ["svg", "vector"]},
            "dest": {"type": "string"}, "project": {"type": "string"},
            "color": {"type": "string"}, "stroke": {"type": "number"}, "size": {"type": "integer"},
        }, "required": ["action"]},
    },
    {
        "name": "vectorize",
        "description": ("Ubah gambar bitmap (logo, sketsa, ikon PNG/JPG) jadi SVG vektor dengan potrace (1–6 warna). "
                        "Hasil + pratinjau dikirim ke kamu. Cocok untuk logo dari pengguna atau gambar dari generate_image "
                        "sebelum dijadikan ikon."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP, "path": {"type": "string"}, "colors": {"type": "integer"},
            "out": {"type": "string"}, "keep_background": {"type": "boolean"},
        }, "required": ["path"]},
    },
    {
        "name": "brand_kit",
        "description": ("Brand kit proyek (warna terang/gelap, font, sudut, gaya ikon, gaya ikon aplikasi). list = kit siap pakai "
                        "(9droid, Material You, ala iOS, Nusantara, Fintech, Pastel, Neo-Brutal, Minimal, Alam, Kuliner, Streaming Neon); "
                        "apply id + overrides = pasang ke /work/brand (brand.json, tokens.css, Theme.kt Compose, font TTF; project = "
                        "salin font ke res/font); set = ubah/isi sendiri; get = baca. Setelah ada brand.json, SEMUA UI & aset proyek "
                        "harus mengikutinya."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP, "action": {"type": "string", "enum": ["list", "apply", "set", "get"]},
            "id": {"type": "string"}, "overrides": {"type": "object"}, "project": {"type": "string"},
        }, "required": ["action"]},
    },
    {
        "name": "fonts",
        "description": ("Font Google (lisensi OFL, TTF) untuk aplikasi/website/aset. list = terpasang + pilihan populer per kategori; "
                        "search query; get families=[…] (unduh; project = salin ke res/font Android, dest = folder lain); "
                        "pairs = 2–4 pasangan judul+isi (isi pairs sendiri atau mood=…) → lembar perbandingan dikirim ke kamu + playground "
                        "pilihan untuk pengguna; subset paths=[file/folder] (project = pertahankan semua huruf yang dipakai proyek, web=true "
                        "juga buat .woff2) → ukuran font turun 70–90%."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP, "action": {"type": "string", "enum": ["list", "search", "get", "pairs", "subset"]},
            "query": {"type": "string"}, "family": {"type": "string"}, "families": {"type": "array", "items": {"type": "string"}},
            "project": {"type": "string"}, "dest": {"type": "string"}, "mood": {"type": "string"},
            "pairs": {"type": "array", "items": {"type": "object"}}, "sample": {"type": "object"},
            "paths": {"type": "array", "items": {"type": "string"}}, "path": {"type": "string"}, "text": {"type": "string"}, "web": {"type": "boolean"},
        }, "required": ["action"]},
    },
    {
        "name": "ui_kit",
        "description": ("Komponen & template layar Jetpack Compose yang mengikuti brand kit proyek (butuh /work/brand/brand.json). "
                        "components = BrandComponents.kt (tombol, kartu, kolom isian, chip, top bar, navigasi bawah, dialog, daftar, "
                        "avatar, layar kosong) + BrandIcons.kt (ikon dari pustaka brand) + BrandTheme.kt + font ke res/font + components.css web; "
                        "screens names=[login, onboarding, toko, profil, pengaturan, chat | all] = template layar siap pakai berisi data contoh. "
                        "Gunakan untuk memulai aplikasi baru dengan cepat, lalu build_android."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP, "action": {"type": "string", "enum": ["list", "components", "screens"]},
            "project": {"type": "string"}, "names": {"type": "array", "items": {"type": "string"}},
        }, "required": ["action"]},
    },
    {
        "name": "i18n",
        "description": ("Teks aplikasi Android dua bahasa. scan = bandingkan values/strings.xml dengan values-<locale> (default en), "
                        "daftar yang belum diterjemahkan + teks yang masih tertulis langsung di kode; kamu menerjemahkan, lalu write "
                        "locale entries={nama: teks} (aman di-escape); check = placeholder (%s, %1$d) harus sama & peringatan teks "
                        "yang bisa terpotong di tombol/label."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP, "action": {"type": "string", "enum": ["scan", "write", "check"]},
            "project": {"type": "string"}, "locale": {"type": "string"}, "base": {"type": "string"}, "entries": {"type": "object"},
        }, "required": ["action", "project"]},
    },
    {
        "name": "icon_audit",
        "description": ("Cari emoji/simbol yang dipakai sebagai ikon UI di kode (Kotlin, HTML, JSX, Vue) — mis. '🔍', '⚙', '✕', '☰' — "
                        "dan usulkan ikon pengganti dari pustaka brand (lihat ui_icon). Juga memberi tahu bila pustaka ikon tercampur."),
        "inputSchema": {"type": "object", "properties": {"workspace": WS_PROP, "path": {"type": "string"}}},
    },
    {
        "name": "edit_file",
        "description": ("Ubah file teks dengan mengganti potongan PERSIS: old_text → new_text (seperti Claude). Jauh lebih cepat & aman "
                        "daripada menulis ulang seluruh file — pakai ini untuk SEMUA perubahan pada file yang sudah ada; write_files hanya "
                        "untuk file baru atau penulisan ulang total. Wajib read_file dulu. old_text harus unik (sertakan 1–3 baris sekitar "
                        "bila perlu) dan sama persis termasuk indentasi; replace_all=true untuk mengganti semua kemunculan (mis. ganti nama). "
                        "Banyak perubahan di satu file → kirim sekaligus lewat edits=[…] (diterapkan berurutan; gagal satu = tidak ada yang ditulis)."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP, "path": {"type": "string"},
            "old_text": {"type": "string"}, "new_text": {"type": "string"}, "replace_all": {"type": "boolean"},
            "edits": {"type": "array", "items": {"type": "object", "properties": {
                "old_text": {"type": "string"}, "new_text": {"type": "string"}, "replace_all": {"type": "boolean"}}}},
        }, "required": ["path"]},
    },
    {
        "name": "grep",
        "description": ("Cari isi file dengan regex di workspace (cepat, melewati node_modules/build/.git). output: files (default, daftar file "
                        "+ jumlah), content (baris bernomor; context=N baris sekitar), count. Filter: path (folder/file), glob ('*.kt', "
                        "'**/*.{ts,tsx}'), type (kt, java, py, js, ts, web, xml, json, md, gradle). Pakai ini, bukan grep/find lewat shell."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP, "pattern": {"type": "string"}, "path": {"type": "string"}, "glob": {"type": "string"},
            "type": {"type": "string"}, "output": {"type": "string", "enum": ["files", "content", "count"]},
            "context": {"type": "integer"}, "case_insensitive": {"type": "boolean"}, "limit": {"type": "integer"}, "hidden": {"type": "boolean"},
        }, "required": ["pattern"]},
    },
    {
        "name": "glob",
        "description": "Cari file menurut pola nama ('**/*.kt', 'app/**/Login*', '*.md'); hasil urut terbaru diubah. Melewati node_modules/build/.git.",
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP, "pattern": {"type": "string"}, "path": {"type": "string"}, "limit": {"type": "integer"}, "hidden": {"type": "boolean"},
        }, "required": ["pattern"]},
    },
    {
        "name": "huggingface",
        "description": ("Hugging Face: search_models (query, task mis. text-to-speech/image-segmentation), search_spaces, "
                        "model_info (lisensi, ukuran, bahasa, apakah muat di VPS ini), download (hanya bobot & konfigurasi, tanpa "
                        "kode; batasi dengan patterns), space_api (lihat cara memanggil Space), space_run (jalankan Space publik: "
                        "args = daftar nilai; file ditulis {\"file\": \"/work/x.png\"}). Hasil file Space tampil di chat."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "action": {"type": "string", "enum": ["search_models", "search_spaces", "model_info", "download", "space_api", "space_run"]},
            "query": {"type": "string"}, "task": {"type": "string"}, "limit": {"type": "integer"},
            "repo": {"type": "string", "description": "pemilik/nama model atau Space"},
            "patterns": {"type": "array", "items": {"type": "string"}},
            "api_name": {"type": "string"},
            "args": {"type": "array", "items": {}},
        }, "required": ["action"]},
    },
    {
        "name": "runner_info",
        "description": "Info runner: alamat publik, CPU/RAM/disk, workspace, job yang berjalan, preview aktif.",
        "inputSchema": {"type": "object", "properties": {}},
        "annotations": {"readOnlyHint": True},
    },
    {
        "name": "browse",
        "description": ("Buka halaman web dengan Chromium sungguhan (JavaScript jalan): baca teks halaman yang gagal dibaca "
                        "web_fetch, isi form/klik lewat steps, dan ambil screenshot versi HP atau desktop — screenshot "
                        "dikirim ke kamu untuk DILIHAT. Pakai untuk memeriksa tampilan website buatanmu sebelum melapor. "
                        "url boleh path lokal (mis. /work/situs/index.html atau folder 'situs') — dibuka langsung tanpa diterbitkan; "
                        "untuk mengecek JANGAN publish_preview dulu."),
        "inputSchema": {"type": "object", "properties": {
            "url": {"type": "string", "description": "https://… atau path lokal di workspace (/work/situs/index.html)"},
            "device": {"type": "string", "enum": ["mobile", "desktop"], "description": "Default mobile"},
            "full_page": {"type": "boolean", "description": "Screenshot satu halaman penuh (untuk file link)"},
            "steps": {"type": "array", "description": "Opsional, berurutan: {click: selector} | {click_text: 'Masuk'} | {fill: [selector, teks]} | {select: [selector, nilai]} | {check: selector} | {hover: selector} | {press: 'Enter'} | {wait: ms} | {scroll: px} | {goto: url}. Hasil memuat daftar elemen yang bisa diklik/diisi untuk langkah berikutnya.",
                      "items": {"type": "object"}},
            "wait_ms": {"type": "integer", "description": "Tunggu setelah halaman siap (default 1200)"},
            "screenshot": {"type": "boolean", "description": "Default true"},
            "workspace": WS_PROP,
        }, "required": ["url"]},
    },
    {
        "name": "transcribe",
        "description": "Transkripsi audio/video (Whisper, CPU) menjadi teks + subtitle .srt. File dari /uploads (lampiran pengguna) atau /work.",
        "inputSchema": {"type": "object", "properties": {
            "path": {"type": "string", "description": "Path file, mis. /uploads/20261201-1200/rekaman.m4a"},
            "language": {"type": "string", "description": "Kode bahasa (id, en, …). Kosong = deteksi otomatis"},
            "model": {"type": "string", "enum": ["tiny", "base", "small", "medium"], "description": "Default small; medium lebih akurat tapi lambat"},
            "workspace": WS_PROP,
        }, "required": ["path"]},
    },
    {
        "name": "service",
        "description": ("Jalankan backend yang selalu hidup (API Node/Python, bot, dashboard) dari folder workspace, dengan URL publik "
                        "<runner>/s/<name>/ dan restart otomatis setelah VPS reboot. Aplikasi harus mendengarkan 0.0.0.0:$PORT."),
        "inputSchema": {"type": "object", "properties": {
            "action": {"type": "string", "enum": ["deploy", "list", "logs", "restart", "stop"]},
            "name": {"type": "string", "description": "Nama layanan (huruf kecil-tanda hubung)"},
            "workspace": WS_PROP,
            "path": {"type": "string", "description": "Folder aplikasi di workspace (default '.')"},
            "command": {"type": "string", "description": "Perintah start, mis. 'npm ci && node server.js'"},
            "port": {"type": "integer", "description": "Port aplikasi (default 3000, tersedia di env PORT)"},
            "env": {"type": "object", "description": "Variabel environment tambahan, mis. {DATABASE_URL: ...}"},
            "lines": {"type": "integer"},
        }, "required": ["action"]},
    },
    {
        "name": "database",
        "description": "Buat/kelola database PostgreSQL permanen untuk aplikasi (akses dari workspace & layanan lewat DATABASE_URL).",
        "inputSchema": {"type": "object", "properties": {
            "action": {"type": "string", "enum": ["create", "list", "url", "delete"]},
            "name": {"type": "string", "description": "Nama database (default app)"},
            "confirm": {"type": "boolean", "description": "Wajib true untuk delete, setelah pengguna setuju"},
        }, "required": ["action"]},
    },
    {
        "name": "schedule",
        "description": ("Jadwalkan tugas berulang di VPS (tetap jalan walau HP mati). kind=shell menjalankan perintah; kind=agent "
                        "menjalankan agent AI dengan prompt. Hasil tiap run muncul sebagai notifikasi di 9droid. "
                        "when: 'every 30m', 'hourly', 'daily 07:00', 'weekly senin 08:00' (zona waktu VPS)."),
        "inputSchema": {"type": "object", "properties": {
            "action": {"type": "string", "enum": ["add", "list", "delete"]},
            "name": {"type": "string"},
            "when": {"type": "string"},
            "kind": {"type": "string", "enum": ["shell", "agent"]},
            "command": {"type": "string"},
            "prompt": {"type": "string"},
            "workspace": WS_PROP,
            "id": {"type": "string", "description": "id jadwal (untuk delete)"},
        }, "required": ["action"]},
    },
]


def tool_shell(a):
    ws = ws_name(a.get("workspace"))
    cmd = str(a.get("command") or "").strip()
    if not cmd:
        raise ValueError("command kosong")
    job = Job(ws, cmd, cmd)
    JOBS[job.id] = job
    wait_job(job, float(a.get("wait_seconds") or 60))
    return describe_job(job)


def tool_job_status(a):
    job = JOBS.get(str(a.get("job_id") or ""))
    if not job:
        raise ValueError("job_id tidak dikenal (job hilang bila runner di-restart)")
    if a.get("stop"):
        job.stop()
        wait_job(job, 5)
    else:
        wait = a.get("wait_seconds")
        wait_job(job, float(85 if wait is None else wait))
    return describe_job(job)


SAVED_MARK = "[[9droid:sudah-tersimpan"


def reject_marker(text):
    if SAVED_MARK in str(text or ""):
        raise ValueError("Yang kamu kirim adalah penanda, bukan isi asli. Baca isi aslinya dulu (read_file / canvas action=read).")


def join_text(base: str, add: str) -> str:
    """Sambung isi; bagian akhir yang diulang model dibuang, dan dokumen yang dimulai ulang tidak jadi dobel."""
    def starts(t):
        return t.lstrip()[:40].lower().startswith(("<!doctype", "<html"))
    if starts(add) and starts(base):
        if len(add) >= len(base) * 0.8:
            return add
        tail = base[-60:]
        at = add.find(tail)
        return base + (add[at + len(tail):] if at >= 0 else "")
    for k in range(min(1500, len(base), len(add)), 15, -1):
        if base.endswith(add[:k]):
            return base + add[k:]
    return base + add


def close_partial(raw: str):
    """Argumen JSON yang terpotong → (dict, True bila terpotong di tengah teks). None bila tidak bisa diselamatkan."""
    stack, expect, in_str, is_key, esc_at, need = [], [], False, False, -1, 0
    safe = None
    for i, c in enumerate(raw):
        if in_str:
            if need:
                need -= 1
                if not need:
                    esc_at = -1
            elif esc_at >= 0:
                if c == "u":
                    need = 4
                else:
                    esc_at = -1
            elif c == "\\":
                esc_at = i
            elif c == '"':
                in_str = False
                if is_key:
                    expect[-1] = False
                else:
                    safe = (i + 1, list(stack))
            continue
        if c == '"':
            in_str, is_key = True, bool(stack) and stack[-1] == "{" and expect[-1]
        elif c in "{[":
            stack.append(c)
            expect.append(c == "{")
            safe = (i + 1, list(stack))
        elif c in "}]":
            if not stack:
                return None
            stack.pop()
            expect.pop()
            safe = (i + 1, list(stack))
        elif c == "," and stack:
            safe = (i, list(stack))
            if stack[-1] == "{":
                expect[-1] = True

    def closers(st):
        return "".join("}" if x == "{" else "]" for x in reversed(st))
    cut = in_str and not is_key
    if cut:
        txt = (raw[:esc_at] if esc_at >= 0 else raw) + '"' + closers(stack)
    elif safe:
        txt = raw[:safe[0]] + closers(safe[1])
    else:
        return None
    try:
        v = json.loads(txt, strict=False)
    except ValueError:
        return None
    return (v, cut) if isinstance(v, dict) else None


def tool_write_files(a):
    ws = ws_name(a.get("workspace"))
    base = ws_path(ws)
    files = a.get("files") or []
    if isinstance(files, dict):
        files = [files]
    done, bad = [], []
    for f in files:
        target = safe_join(base, str(f.get("path", "")))
        target.parent.mkdir(parents=True, exist_ok=True)
        content = f.get("content") or ""
        reject_marker(content)
        if f.get("append") and not f.get("base64") and target.is_file():
            content = join_text(target.read_text(errors="replace"), str(content))
        data = base64.b64decode(content) if f.get("base64") else str(content).encode()
        target.write_bytes(data)
        # Verifikasi: file benar-benar ada & ukurannya sesuai.
        ok = target.is_file() and target.stat().st_size == len(data)
        done.append(f"/work/{target.relative_to(base)} ({len(data)} byte) " + ("✓" if ok else "⚠️ GAGAL VERIFIKASI"))
        if not ok:
            bad.append(str(target.relative_to(base)))
    if bad:
        raise ValueError("File gagal ditulis/diverifikasi: " + ", ".join(bad) + "\n" + "\n".join(done))
    return f"Ditulis & diverifikasi {len(done)} file di workspace '{ws}':\n" + "\n".join(done)


def tool_read_file(a):
    ws = ws_name(a.get("workspace"))
    base = ws_path(ws)
    target = safe_join(base, str(a.get("path", "")))
    if not target.is_file():
        raise ValueError(f"File tidak ditemukan di workspace '{ws}': {a.get('path')}" + elsewhere_hint(ws, str(a.get("path") or "")))
    if target.suffix.lower() in DOC_EXT:
        return view_document(ws, target, str(a.get("pages") or ""))
    if target.suffix.lower() in (".png", ".jpg", ".jpeg", ".webp", ".gif"):
        # Gambar (mis. render dokumen/screenshot) dikirim ke model supaya bisa DILIHAT dan diperiksa.
        raw = target.read_bytes()
        if len(raw) > 4_000_000:
            raise ValueError("Gambar terlalu besar untuk dilihat (>4 MB) — perkecil dulu (mis. convert -resize 1600x).")
        mime = {".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".webp": "image/webp", ".gif": "image/gif"}.get(target.suffix.lower(), "image/png")
        return {"text": f"Gambar {a.get('path')} ({len(raw) // 1024} KB) dilampirkan untuk kamu lihat.",
                "images": [{"mime": mime, "data": base64.b64encode(raw).decode()}]}
    lines = target.read_text(errors="replace").splitlines()
    offset = max(1, int(a.get("offset") or 1))
    limit = max(1, min(2000, int(a.get("limit") or 400)))
    chunk = lines[offset - 1: offset - 1 + limit]
    body = "\n".join(f"{i:>5}  {line}" for i, line in enumerate(chunk, start=offset))
    more = ""
    if offset - 1 + limit < len(lines):
        more = f"\n…({len(lines)} baris total; lanjutkan dengan offset={offset + limit})"
    return clip(body, 30000) + more


def tool_list_files(a):
    ws = ws_name(a.get("workspace"))
    base = ws_path(ws)
    root = safe_join(base, str(a.get("path") or "."))
    depth = max(1, min(5, int(a.get("depth") or 2)))
    if not root.exists():
        raise ValueError(f"Folder tidak ditemukan di workspace '{ws}': {a.get('path')}" + elsewhere_hint(ws, str(a.get("path") or "")))
    skip = {".git", "node_modules", ".gradle", "build", "__pycache__", ".venv"}
    out = []

    def walk(p: Path, level: int):
        try:
            entries = sorted(p.iterdir(), key=lambda x: (not x.is_dir(), x.name))
        except OSError:
            return
        for e in entries:
            if len(out) >= 500:
                return
            rel = e.relative_to(base)
            if e.is_dir():
                out.append(f"{'  ' * level}{e.name}/" + (" (dilewati)" if e.name in skip else ""))
                if e.name not in skip and level + 1 < depth:
                    walk(e, level + 1)
            else:
                size = e.stat().st_size
                out.append(f"{'  ' * level}{e.name}  ({size} byte)")
            del rel

    walk(root, 0)
    return f"/work/{root.relative_to(base) if root != base else ''}\n" + ("\n".join(out) or "(kosong)")


# ---------------------------------------------------------------------------
# Workspace: cari lintas workspace, snapshot, catatan proyek, file per sesi
# ---------------------------------------------------------------------------
SNAP_SKIP = {".git", "node_modules", ".gradle", "build", "__pycache__", ".venv", "dist", ".next", ".cache"}
SNAP_MAX_BYTES = 150 * 1024 * 1024


def _walk(base: Path, max_depth: int = 5):
    base_depth = len(base.parts)
    for root, dirs, files in os.walk(base):
        dirs[:] = [d for d in dirs if d not in SNAP_SKIP]
        if len(Path(root).parts) - base_depth >= max_depth:
            dirs[:] = []
        for f in files:
            yield Path(root) / f
        for d in dirs:
            yield Path(root) / d


def _norm_rel(rel: str) -> str:
    rel = (rel or "").strip()
    if rel.startswith("/work"):
        rel = rel[len("/work"):]
    return rel.lstrip("/").rstrip("/")


def find_files(ws: str, pattern: str, all_ws: bool = False, limit: int = 40) -> list:
    """Cari file/folder berdasarkan nama atau pola glob (mis. *.kt, MainActivity*)."""
    import fnmatch
    pat = (pattern or "").strip().strip("/") or "*"
    if "/" in pat:
        pat = pat.rsplit("/", 1)[-1]
    if not any(ch in pat for ch in "*?["):
        pat = f"*{pat}*"
    spaces = [ws] if not all_ws else [ws] + [p.name for p in sorted(WS_DIR.iterdir(), key=lambda x: -x.stat().st_mtime)
                                             if p.is_dir() and p.name != ws] if WS_DIR.exists() else [ws]
    hits = []
    for w in spaces:
        base = ws_path(w)
        for f in _walk(base, 6):
            if fnmatch.fnmatch(f.name.lower(), pat.lower()):
                hits.append(f"{w}: /work/{f.relative_to(base)}" + ("/" if f.is_dir() else ""))
                if len(hits) >= limit:
                    return hits
    return hits


def archived_workspaces() -> list:
    a = DATA / "arsip"
    return sorted((f.name[:-7] for f in a.glob("*.tar.gz")), reverse=True) if a.exists() else []


def elsewhere_hint(ws: str, rel: str) -> str:
    """Saat file tidak ditemukan: tunjukkan lokasinya di workspace ini (nama sama) atau workspace/arsip lain."""
    rel = _norm_rel(rel)
    name = Path(rel).name if rel else ""
    if not name:
        return ""
    lines = []
    try:
        here = [h for h in find_files(ws, name, False, 5) if h.split(": ", 1)[1].rstrip("/") != f"/work/{rel}"]
        if here:
            lines.append("Di workspace ini ada yang bernama sama:\n" + "\n".join("- " + h for h in here))
        other = []
        if WS_DIR.exists():
            for w in sorted(WS_DIR.iterdir(), key=lambda x: -x.stat().st_mtime):
                if w.is_dir() and w.name != ws and (w / rel).exists():
                    other.append(f"- {w.name}: /work/{rel}")
                if len(other) >= 5:
                    break
        if not other:
            other = ["- " + h for h in find_files(ws, name, True, 8) if not h.startswith(ws + ":")][:5]
        if other:
            lines.append("Ditemukan di workspace lain (salin dengan tool workspace action=import from=<workspace> path=<path>):\n" + "\n".join(other))
        arch = archived_workspaces()[:5]
        if arch and not other:
            lines.append("Workspace yang diarsipkan (bisa diimpor dengan action=import from=<nama>): " + ", ".join(arch))
    except Exception:
        return ""
    return ("\n\n" + "\n".join(lines)) if lines else ""


def _ws_size(base: Path, cap: int) -> int:
    total = 0
    for f in _walk(base, 12):
        try:
            if f.is_file():
                total += f.stat().st_size
                if total > cap:
                    return total
        except OSError:
            pass
    return total


def make_snapshot(ws: str, label: str = ""):
    """Simpan isi workspace (tanpa node_modules/build/.git) sebagai tar.gz. Maks 10 per workspace."""
    if ws == "_uploads":
        return None
    base = ws_path(ws)
    if not any(base.iterdir()) or _ws_size(base, SNAP_MAX_BYTES) > SNAP_MAX_BYTES:
        return None
    import tarfile
    d = SNAP_DIR / ws
    d.mkdir(parents=True, exist_ok=True)
    sid = time.strftime("%Y%m%d-%H%M%S")
    n = 1
    while (d / f"{sid}.tar.gz").exists():
        n += 1
        sid = time.strftime("%Y%m%d-%H%M%S") + f"-{n}"
    with tarfile.open(d / f"{sid}.tar.gz", "w:gz", compresslevel=3) as tar:
        tar.add(base, arcname=".", filter=lambda ti: None if any(p in SNAP_SKIP for p in Path(ti.name).parts) else ti)
    (d / f"{sid}.txt").write_text(label[:200])
    snaps = sorted(d.glob("*.tar.gz"), key=lambda f: f.stat().st_mtime)
    for old in snaps[:-10]:
        old.unlink(missing_ok=True)
        old.with_suffix("").with_suffix(".txt").unlink(missing_ok=True)
    return sid


def list_snapshots(ws: str) -> list:
    d = SNAP_DIR / ws
    out = []
    for f in sorted(d.glob("*.tar.gz"), key=lambda f: f.stat().st_mtime, reverse=True) if d.exists() else []:
        sid = f.name[:-7]
        lab = d / f"{sid}.txt"
        out.append({"id": sid, "label": lab.read_text() if lab.exists() else "", "size": f.stat().st_size})
    return out


def restore_snapshot(ws: str, sid: str = "latest") -> str:
    import tarfile
    snaps = list_snapshots(ws)
    if not snaps:
        raise ValueError(f"Belum ada snapshot untuk workspace '{ws}'")
    pick = snaps[0] if sid in ("", "latest", None) else next((x for x in snaps if x["id"] == sid), None)
    if not pick:
        raise ValueError("Snapshot tidak ditemukan. Ada: " + ", ".join(x["id"] for x in snaps[:10]))
    base = ws_path(ws)
    safety = make_snapshot(ws, f"Otomatis sebelum mengembalikan ke {pick['id']}")
    if safety is None and any(f.is_file() for f in _walk(base, 6)):
        raise ValueError("Dibatalkan supaya file tidak hilang: workspace terlalu besar (>150 MB) untuk dicadangkan dulu. "
                         "Salin file tertentu dari snapshot dengan action=import, atau kecilkan workspace.")
    with tarfile.open(SNAP_DIR / ws / f"{pick['id']}.tar.gz") as tar:
        members = [m for m in tar.getmembers() if not m.name.startswith("/") and ".." not in Path(m.name).parts]
        keep = {str(Path(m.name)) for m in members}
        try:
            tar.extractall(base, members=members, filter="data")
        except TypeError:
            tar.extractall(base, members=members)
    # File yang dibuat setelah snapshot dihapus (folder berat seperti node_modules/.git dibiarkan).
    removed = 0
    for f in list(_walk(base, 12)):
        rel = str(f.relative_to(base))
        if f.is_file() and rel not in keep:
            f.unlink(missing_ok=True)
            removed += 1
    when = time.strftime("%d %b %H.%M", time.localtime((SNAP_DIR / ws / f"{pick['id']}.tar.gz").stat().st_mtime))
    return (f"Workspace '{ws}' dikembalikan ke snapshot {pick['id']} ({when}, {pick['label'] or 'tanpa label'}); {removed} file baru dihapus."
            + (f" Keadaan sebelum restore disimpan sebagai snapshot {safety}." if safety else ""))


def import_into(ws: str, src: str, rel: str) -> str:
    """Salin file/folder dari workspace lain (atau arsip) ke workspace ini."""
    import tarfile
    src = ws_name(src)
    rel = _norm_rel(rel)
    dest_base = ws_path(ws)
    src_dir = WS_DIR / src
    if not src_dir.exists():
        arch = DATA / "arsip" / f"{src}.tar.gz"
        if not arch.exists():
            raise ValueError(f"Workspace '{src}' tidak ada (juga tidak di arsip)")
        with tarfile.open(arch) as tar:  # pulihkan arsip dulu
            try:
                tar.extractall(WS_DIR, filter="data")
            except TypeError:
                tar.extractall(WS_DIR)
    source = safe_join(src_dir, rel or ".")
    if not source.exists():
        raise ValueError(f"'{rel}' tidak ada di workspace '{src}'")
    target = safe_join(dest_base, rel or src)
    if source.is_dir():
        shutil.copytree(source, target, dirs_exist_ok=True, ignore=shutil.ignore_patterns(*SNAP_SKIP))
    else:
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(source, target)
    return f"Disalin dari {src}:/work/{rel} ke workspace '{ws}': /work/{target.relative_to(dest_base)}"


def tool_workspace(a):
    ws = ws_name(a.get("workspace"))
    act = str(a.get("action") or "find")
    if act == "find":
        hits = find_files(ws, str(a.get("pattern") or a.get("path") or ""), bool(a.get("all")))
        arch = archived_workspaces() if a.get("all") else []
        return ("\n".join(hits) or "Tidak ada yang cocok.") + (f"\n\nDiarsipkan: {', '.join(arch[:10])}" if arch else "")
    if act == "import":
        if not a.get("from"):
            raise ValueError("isi 'from' (nama workspace sumber)")
        return import_into(ws, str(a["from"]), str(a.get("path") or ""))
    if act == "snapshot":
        sid = make_snapshot(ws, str(a.get("label") or "Manual"))
        return f"Snapshot {sid} dibuat." if sid else "Workspace kosong atau terlalu besar untuk snapshot."
    if act == "snapshots":
        lst = list_snapshots(ws)
        return "\n".join(f"{x['id']} · {x['label']}" for x in lst) or "Belum ada snapshot."
    if act == "restore":
        return restore_snapshot(ws, str(a.get("id") or "latest"))
    if act == "workspaces":
        names = sorted(p.name for p in WS_DIR.iterdir() if p.is_dir()) if WS_DIR.exists() else []
        return "Aktif: " + ", ".join(names) + ("\nDiarsipkan: " + ", ".join(archived_workspaces()) if archived_workspaces() else "")
    raise ValueError("action: find | import | snapshot | snapshots | restore | workspaces")


_SCAN_SKIP = {"node_modules", "build", "dist", "target", "__pycache__", "venv", "Pods", "vendor"}


def changed_files(base: Path, since: float, limit: int = 30, budget: float = 0.8) -> list:
    """File di /work yang dibuat/diubah sejak `since` (dipakai setelah perintah shell; folder besar & tersembunyi dilewati)."""
    out, t0 = [], time.time()
    for root, dirs, files in os.walk(base):
        dirs[:] = [d for d in dirs if d not in _SCAN_SKIP and not d.startswith(".")]
        for f in files:
            fp = os.path.join(root, f)
            try:
                if os.stat(fp).st_mtime >= since - 1:
                    out.append(os.path.relpath(fp, base))
            except OSError:
                pass
        if len(out) >= limit or time.time() - t0 > budget:
            break
    return sorted(out)[:limit]


DUP_RX = re.compile(r"^(?P<stem>.+?)(?:[ _.-]?(?:v?\d{1,2}|new|baru|fix|fixed|final|copy|salinan|old|lama|backup|bak|alt|tmp|temp|revisi|rev\d*))$", re.I)


def duplicate_hint(base: Path, rels: list, fresh=None) -> str:
    """Penjaga file duplikat: nama2.py / nama_new.py / nama_v2.py padahal nama.py sudah ada → peringatan."""
    notes = []
    for rel in rels:
        if fresh is not None and rel not in fresh:
            continue
        p_ = Path(rel)
        m = DUP_RX.match(p_.stem)
        if not m:
            continue
        orig = p_.with_name(m.group("stem").rstrip(" _.-") + p_.suffix)
        try:
            if str(orig) != rel and safe_join(base, str(orig)).is_file():
                notes.append(f"/work/{rel} ↔ /work/{orig}")
        except ValueError:
            pass
    if not notes:
        return ""
    return ("\n⚠️ Kemungkinan file duplikat: " + "; ".join(notes[:5]) + ". Utamakan MENGEDIT file yang sudah ada (edit_file) "
            "daripada membuat salinan. Bila salinan ini tidak dibutuhkan, hapus lalu pakai file aslinya; bila memang perlu, "
            "sebutkan alasannya ke pengguna.")


def record_session_files(run, paths, ws=None):
    sid = re.sub(r"[^A-Za-z0-9_-]", "", str(run.get("session_id") or ""))
    if not sid or not paths:
        return
    run["_wrote"] = True
    SESS_FILES_DIR.mkdir(parents=True, exist_ok=True)
    f = SESS_FILES_DIR / f"{sid}.json"
    data = load_json(f, [])
    w = ws or run["workspace"]
    for p_ in paths:
        entry = f"{w}:/work/{_norm_rel(p_)}"
        if entry in data:
            data.remove(entry)
        data.append(entry)
    save_json(f, data[-150:])


def session_files(sid: str) -> list:
    sid = re.sub(r"[^A-Za-z0-9_-]", "", sid or "")
    return load_json(SESS_FILES_DIR / f"{sid}.json", []) if sid else []


def workspace_context(run) -> str:
    """Konteks workspace yang selalu disertakan: nama, isi /work, file sesi ini, CATATAN.md."""
    ws = run.get("workspace") or "default"
    try:
        base = ws_path(ws)
        parts = [f"\n\n[Workspace aktif: '{ws}' (= /work)] Semua tool file/shell otomatis memakai workspace ini — jangan mengisi "
                 "parameter workspace dengan nama lain. Pakai path relatif terhadap /work. Bila file tidak ada: tool workspace "
                 "action=find (all=true untuk semua workspace & arsip), lalu action=import untuk menyalinnya ke sini. "
                 "Untuk membatalkan perubahan: action=snapshots lalu action=restore."]
        live = published_sites(ws)
        if live:
            parts.append("Situs yang sudah tayang dari workspace ini (update ke alamat yang SAMA, jangan buat domain/nama baru "
                         "kecuali pengguna minta): " + ", ".join(
                             f"/work/{p} → " + (f"https://{n}.{SITES_DOMAIN}/" if SITES_DOMAIN else f"/p/{n}/") for p, n in live))
        tree = tool_list_files({"workspace": ws, "depth": 2}).splitlines()
        if len(tree) > 1:
            parts.append("Isi /work sekarang:\n" + "\n".join(tree[1:61]) + ("\n…" if len(tree) > 61 else ""))
        else:
            parts.append("/work masih kosong.")
        files = session_files(run.get("session_id"))
        if files:
            parts.append("[File yang sudah dibuat/diubah di chat ini — gunakan path persis ini]\n" + "\n".join("- " + x for x in files[-60:]))
        notes = base / "CATATAN.md"
        if notes.is_file():
            parts.append("[/work/CATATAN.md — catatan proyek. Ikuti, dan PERBARUI bila ada perubahan struktur, cara build, atau keputusan penting]\n"
                         + clip(notes.read_text(errors="replace"), 4000))
        else:
            parts.append("Belum ada /work/CATATAN.md. Setelah membuat/mengubah proyek, tulis CATATAN.md singkat: tujuan, struktur folder, "
                         "cara build/jalankan, keputusan penting, langkah berikutnya.")
        legacy = ws_name(run.get("legacy_workspace") or "")
        if legacy and legacy != ws and (WS_DIR / legacy).is_dir() and any((WS_DIR / legacy).iterdir()):
            parts.append(f"Catatan: chat ini dulu memakai workspace '{legacy}'. File lama ada di sana — impor bila dibutuhkan.")
        return "\n".join(parts)
    except Exception:
        return ""


def update_notes(run):
    """Setelah run yang menulis file: pastikan CATATAN.md ada & catat riwayat singkat."""
    if not run.get("_wrote"):
        return
    try:
        base = ws_path(run["workspace"])
        notes = base / "CATATAN.md"
        if notes.is_file():
            txt = notes.read_text(errors="replace")
        else:
            tree = "\n".join(tool_list_files({"workspace": run["workspace"], "depth": 2}).splitlines()[1:40])
            txt = (f"# Catatan proyek ({run['workspace']})\n\n_Dibuat otomatis oleh 9droid — agent memperbaruinya saat bekerja._\n\n"
                   f"## Struktur\n```\n{tree}\n```\n")
        brief = re.sub(r"\s+", " ", run.get("input") or "")[:120]
        entry = f"- {time.strftime('%Y-%m-%d %H:%M')}: {brief}"
        head, sep, hist = txt.partition("\n## Riwayat\n")
        lines = [l for l in hist.splitlines() if l.strip()] if sep else []
        lines = (lines + [entry])[-15:]
        notes.write_text(head.rstrip() + "\n\n## Riwayat\n" + "\n".join(lines) + "\n")
    except Exception:
        pass


def save_session_ws(sid: str, ws: str):
    if not sid:
        return
    m = load_json(SESSION_WS, {})
    if m.get(sid) != ws:
        m[sid] = ws
        save_json(SESSION_WS, m)


# ---- Checkpoint percakapan: agent bisa melanjutkan setelah runner restart / terputus / batas langkah.
def _ckpt_path(sid: str) -> Path:
    return CKPT_DIR / f"{re.sub(r'[^A-Za-z0-9_-]', '', sid)}.json"


def save_checkpoint(run, messages):
    sid = run.get("session_id")
    if not sid:
        return
    try:
        msgs = []
        for m in messages[1:]:
            m2 = dict(m)
            if isinstance(m2.get("content"), list):
                m2["content"] = "[gambar dihapus]"
            msgs.append(m2)
        blob = json.dumps({"run": run["id"], "workspace": run["workspace"], "time": time.time(), "messages": msgs}, ensure_ascii=False)
        if len(blob) > 2_000_000:
            for m in msgs[:-6]:
                if m.get("role") == "tool" and len(m.get("content") or "") > 800:
                    m["content"] = m["content"][:800] + "\n…[dipangkas]"
            blob = json.dumps({"run": run["id"], "workspace": run["workspace"], "time": time.time(), "messages": msgs}, ensure_ascii=False)
        CKPT_DIR.mkdir(parents=True, exist_ok=True)
        tmp = _ckpt_path(sid).with_suffix(".tmp")
        tmp.write_text(blob)
        os.chmod(tmp, 0o600)
        tmp.replace(_ckpt_path(sid))
    except Exception:
        pass


def load_checkpoint(sid: str, max_age: float = 7 * 86400):
    try:
        d = json.loads(_ckpt_path(sid).read_text())
        return d if time.time() - d.get("time", 0) < max_age else None
    except (OSError, ValueError):
        return None


def clear_checkpoint(sid: str):
    if sid:
        _ckpt_path(sid).unlink(missing_ok=True)


def fix_tool_pairs(msgs: list) -> list:
    """Pastikan tiap tool_call punya jawaban tool (checkpoint bisa terputus di tengah tool)."""
    out, i = [], 0
    while i < len(msgs):
        m = msgs[i]
        out.append(m)
        i += 1
        if m.get("role") == "assistant" and m.get("tool_calls"):
            seen = set()
            while i < len(msgs) and msgs[i].get("role") == "tool":
                seen.add(msgs[i].get("tool_call_id"))
                out.append(msgs[i])
                i += 1
            for c in m["tool_calls"]:
                if c.get("id") not in seen:
                    out.append({"role": "tool", "tool_call_id": c.get("id", ""), "content": "Error: terputus sebelum tool ini selesai — periksa hasilnya."})
        elif m.get("role") == "tool" and (len(out) < 2 or out[-2].get("role") not in ("assistant", "tool")):
            out.pop()
    return out


READONLY_SHELL = re.compile(r"^\s*(ls|cat|head|tail|grep|rg|find|tree|pwd|wc|du|df|which|file|stat|echo [^>]*|"
                            r"git (status|log|diff|show|branch|remote)|node -v|python3? --version|java -version)\b[^>|;&]*$")


RESUME_RX = re.compile(r"(?i)\s*(lanjut|lanjutkan|teruskan|lanjutin|continue|resume)\b[\s.!]*(dari (checkpoint|tadi|sebelumnya))?[\s.!]*")


def tool_live_preview(a):
    ws = ws_name(a.get("workspace"))
    folder = safe_join(ws_path(ws), str(a.get("path") or "."))
    if not (folder / "index.html").is_file():
        raise ValueError("index.html tidak ditemukan di folder itu")
    rel = str(folder.relative_to(ws_path(ws))).strip("./")
    key = f"{ws}/{rel}".rstrip("/")
    return (f"Pratinjau langsung (memuat ulang otomatis saat file berubah): {public_url()}/live/{sign('live:' + key)}/{key}/\n"
            "Buka link ini di HP; setiap kamu mengubah file, halamannya ikut berubah.")


_LIVE_JS = b"""<script>(function(){var b=location.pathname.replace(/[^/]*$/,'');var v=null;
setInterval(function(){fetch(b+'__mtime',{cache:'no-store'}).then(function(r){return r.text()}).then(function(t){
if(v!==null&&t!==v)location.reload();v=t}).catch(function(){})},1500)})();</script>"""


def tool_file_link(a):
    ws = ws_name(a.get("workspace"))
    base = ws_path(ws)
    target = safe_join(base, str(a.get("path", "")))
    if not target.is_file():
        raise ValueError("File tidak ditemukan")
    remember_version(ws, target)
    return f"{target.name}: {file_link(ws, str(target.relative_to(base)))}"


BUILD_SCRIPT = r"""
set -eo pipefail
VARIANT="__VARIANT__"
cd "__DIR__"
if [ -f gradlew ]; then chmod +x gradlew; GRADLE=./gradlew; else GRADLE=gradle; fi
TASK="assemble${VARIANT^}"
__CLEAN__
echo "▶ $GRADLE $TASK"
$GRADLE $TASK --console=plain -q --warning-mode=none || { echo "❌ BUILD GAGAL — baca error di atas"; exit 1; }
mkdir -p /work/_out
NAME="$(basename "$(pwd)")"
found=0
for apk in $(find . -path "*/build/outputs/apk/$VARIANT/*.apk" -not -path "*/intermediates/*" | sort); do
  base="$(basename "$apk" .apk)"; base="${base%-unsigned}"
  out="/work/_out/${NAME}-${base}.apk"
  if [ "$VARIANT" = "release" ] && [ -f /keys/release.jks ]; then
    zipalign -f -p 4 "$apk" /tmp/aligned.apk
    apksigner sign --ks /keys/release.jks --ks-pass env:RUNNER_KEY_PASS --ks-key-alias 9runner --out "$out" /tmp/aligned.apk
  else
    cp "$apk" "$out"
  fi
  echo "✔ $(du -h "$out" | cut -f1) $(basename "$out")"
  echo "9RUNNER_FILE=$out"
  found=1
done
[ "$found" = 1 ] || { echo "APK tidak ditemukan di build/outputs/apk/$VARIANT"; exit 1; }
"""


def tool_build_android(a):
    if LITE:
        raise RuntimeError(LITE_MSG)
    ws = ws_name(a.get("workspace"))
    variant = "debug" if str(a.get("variant") or "release").lower() == "debug" else "release"
    prep = ""
    repo = str(a.get("repo") or "").strip()
    if repo:
        url = repo if re.match(r"^(https?://|git@)", repo) else f"https://github.com/{repo.strip('/')}.git"
        name = re.sub(r"\.git$", "", url.rstrip("/").split("/")[-1]) or "repo"
        branch = str(a.get("branch") or "").strip()
        bflag = f"-b {shlex_quote(branch)} " if branch else ""
        prep = (f"if [ -d {shlex_quote('/work/' + name)}/.git ]; then cd {shlex_quote('/work/' + name)} && "
                f"git fetch -q --depth 1 origin {shlex_quote(branch) if branch else ''} && git reset -q --hard FETCH_HEAD && cd /work; "
                f"else git clone -q --depth 1 {bflag}{shlex_quote(url)} {shlex_quote('/work/' + name)}; fi\n"
                f"echo \"▶ repo {name} @ $(git -C {shlex_quote('/work/' + name)} log -1 --format='%h %s')\"\n")
        directory = f"/work/{name}"
    else:
        directory = "/work/" + str(a.get("path") or ".").strip("/").removeprefix("work/")
    script = prep + BUILD_SCRIPT.replace("__VARIANT__", variant).replace("__DIR__", directory) \
        .replace("__CLEAN__", "$GRADLE clean -q" if a.get("clean") else "")
    job = Job(ws, script, "gradle")
    JOBS[job.id] = job
    wait_job(job, 85)
    return describe_job(job)


def shlex_quote(s: str) -> str:
    import shlex
    return shlex.quote(s)


def tool_publish_preview(a):
    ws = ws_name(a.get("workspace"))
    base = ws_path(ws)
    src = safe_join(base, str(a.get("path") or "."))
    if not (src / "index.html").is_file():
        raise ValueError("Folder itu tidak berisi index.html")
    # Satu folder = satu alamat tetap: update berikutnya menimpa situs yang sama, bukan membuat subdomain baru.
    sites = load_json(SITES_FILE, {})
    key = f"{ws}|{str(a.get('path') or '.').strip('/') or '.'}"
    prev = sites.get(key)
    asked = ws_name(a.get("name")) if a.get("name") else None
    note = ""
    if prev and not a.get("new_site"):
        if asked and asked != prev:
            note = f" (nama '{asked}' diabaikan — folder ini sudah tayang di '{prev}'; pakai new_site=true bila pengguna minta alamat baru)"
        name = prev
    else:
        name = asked or ws
    sites[key] = name
    save_json(SITES_FILE, sites)
    meta = load_json(SITES_META, {})
    meta.setdefault(name, {"created": int(time.time()), "delivered": False})
    save_json(SITES_META, meta)
    dest = PREVIEW_DIR / name
    tmp = PREVIEW_DIR / f".{name}.tmp"
    shutil.rmtree(tmp, ignore_errors=True)
    shutil.copytree(src, tmp, ignore=shutil.ignore_patterns(".git", "node_modules"))
    shutil.rmtree(dest, ignore_errors=True)
    tmp.rename(dest)
    if SITES_DOMAIN:
        return f"Website aktif: https://{name}.{SITES_DOMAIN}/ (juga {public_url()}/p/{name}/){note}"
    return f"Preview aktif: {public_url()}/p/{name}/{note}"


SITES_FILE = DATA / "sites.json"
SITES_META = DATA / "sites_meta.json"
TEMP_SITE_RX = re.compile(r"(^|-)(prev|preview|pratinjau|test|tes|cek|check|tmp|temp|draft)(-|\d|$)")


def mark_delivered(text: str) -> None:
    """Situs yang alamatnya muncul di jawaban akhir dianggap dipakai pengguna → tidak ikut dibersihkan."""
    meta = load_json(SITES_META, {})
    changed = False
    for name, m in meta.items():
        hit = f"/p/{name}/" in text or (bool(SITES_DOMAIN) and f"{name}.{SITES_DOMAIN}" in text)
        if not m.get("delivered") and hit:
            m["delivered"] = True
            changed = True
    if changed:
        save_json(SITES_META, meta)


def cleanup_temp_sites(max_age: int = 86400) -> list:
    """Hapus situs sementara (nama *-prev/-preview/-test/…) buatan agen yang tidak pernah dikirim ke pengguna, setelah 24 jam."""
    meta = load_json(SITES_META, {})
    sites = load_json(SITES_FILE, {})
    removed = []
    now = time.time()
    for name, m in list(meta.items()):
        if m.get("delivered") or not TEMP_SITE_RX.search(name) or now - m.get("created", now) < max_age:
            continue
        if any(d.get("target") == name for d in load_json(DOMAINS_FILE, {}).values()):
            continue
        shutil.rmtree(PREVIEW_DIR / name, ignore_errors=True)
        for k in [k for k, v in sites.items() if v == name]:
            sites.pop(k)
        meta.pop(name)
        removed.append(name)
    if removed:
        save_json(SITES_FILE, sites)
        save_json(SITES_META, meta)
    return removed


def published_sites(ws: str) -> list:
    return sorted({(k.split("|", 1)[1], v) for k, v in load_json(SITES_FILE, {}).items() if k.split("|", 1)[0] == ws})


def tool_runner_info(a):
    disk = shutil.disk_usage(DATA)
    try:
        mem = {k: int(v.split()[0]) for k, v in (l.split(":", 1) for l in open("/proc/meminfo")) if k in ("MemTotal", "MemAvailable")}
    except OSError:
        mem = {}
    running = [f"{j.id} [{j.ws}] {j.label[:60]}" for j in JOBS.values() if j.running()]
    workspaces = sorted(p.name for p in WS_DIR.iterdir() if p.is_dir())
    previews = sorted(p.name for p in PREVIEW_DIR.iterdir() if p.is_dir() and not p.name.startswith("."))
    return "\n".join([
        f"9droid Runner v{VERSION}",
        f"Alamat: {public_url()}",
        f"CPU: {os.cpu_count()} core · RAM tersedia: {mem.get('MemAvailable', 0) // 1048576} / {mem.get('MemTotal', 0) // 1048576} GB",
        f"Disk: {disk.free // 2**30} GB kosong dari {disk.total // 2**30} GB",
        f"Batas per container: {CPUS} CPU, RAM {MEMORY}",
        "Mode: ringan (tanpa build APK/browser/AI lokal; satu tugas sekaligus)" if LITE else "Mode: penuh",
        "Workspace: " + (", ".join(workspaces) or "-"),
        "Job berjalan: " + ("; ".join(running) or "-"),
        "Preview: " + (", ".join(f"{public_url()}/p/{p}/" for p in previews) or "-"),
    ])


# ---------------------------------------------------------------------------
# Tool tambahan: browser, transkripsi, layanan (backend), database, jadwal
# ---------------------------------------------------------------------------


def exec_json(ws: str, argv: list, timeout: int = 300) -> dict:
    """Jalankan skrip pembantu di container workspace; kembalikan JSON dari baris terakhir stdout."""
    ensure_container(ws)
    if NO_DOCKER:
        r = subprocess.run(argv, capture_output=True, text=True, timeout=timeout, cwd=str(ws_path(ws)))
    else:
        r = subprocess.run(["docker", "exec", *gh_env(), "-w", "/work", container_name(ws), *argv],
                           capture_output=True, text=True, timeout=timeout)
    lines = [l for l in r.stdout.strip().splitlines() if l.strip()]
    if r.returncode != 0 or not lines:
        raise RuntimeError(clip((r.stderr or r.stdout).strip() or f"exit {r.returncode}", 3000))
    return json.loads(lines[-1])


def host_path(ws: str, container_path: str) -> Path:
    if container_path.startswith("/uploads/"):
        return UPLOAD_DIR / container_path[len("/uploads/"):]
    rel = container_path[len("/work/"):] if container_path.startswith("/work/") else container_path
    return ws_path(ws) / rel


# ---------------------------------------------------------------------------
# Melihat dokumen tanpa menerbitkan apa pun: Office → PDF (LibreOffice di container) → gambar halaman (poppler).
# Dipakai read_file (mata agen) dan kanvas file di aplikasi (/api/render, /api/thumb).
# ---------------------------------------------------------------------------
OFFICE_EXT = {".docx", ".doc", ".odt", ".rtf", ".xlsx", ".xls", ".ods", ".pptx", ".ppt", ".odp"}
DOC_EXT = OFFICE_EXT | {".pdf"}
RENDER_DIR = DATA / "render"
VERSIONS_DIR = DATA / "versions"
_render_lock = threading.Lock()


def _file_key(ws: str, target: Path) -> str:
    st = target.stat()
    return hashlib.sha1(f"{ws}|{target}|{st.st_mtime_ns}|{st.st_size}".encode()).hexdigest()[:20]


def exec_raw(ws: str, argv: list, timeout: int = 180) -> subprocess.CompletedProcess:
    ensure_container(ws)
    if NO_DOCKER:
        return subprocess.run(argv, capture_output=True, text=True, timeout=timeout, cwd=str(ws_path(ws)))
    return subprocess.run(["docker", "exec", "-w", "/work", container_name(ws), *argv], capture_output=True, text=True, timeout=timeout)


def doc_pdf(ws: str, target: Path) -> Path:
    """PDF untuk file ini (cache per isi file). PDF asli dikembalikan apa adanya."""
    if target.suffix.lower() == ".pdf":
        return target
    if target.suffix.lower() not in OFFICE_EXT:
        raise ValueError(f"Tidak bisa dirender: {target.name}")
    RENDER_DIR.mkdir(parents=True, exist_ok=True)
    out = RENDER_DIR / f"{_file_key(ws, target)}.pdf"
    if out.is_file():
        return out
    with _render_lock:  # LibreOffice berat & tidak suka jalan paralel
        if out.is_file():
            return out
        base = ws_path(ws).resolve()
        tmp_rel = f".9droid-render/{secrets.token_hex(4)}"
        tmp_host = base / tmp_rel
        tmp_host.mkdir(parents=True, exist_ok=True)
        try:
            if NO_DOCKER:
                src, outdir = str(target), str(tmp_host)
            else:
                if base not in target.resolve().parents:
                    raise ValueError("File harus berada di workspace")
                src, outdir = "/work/" + str(target.resolve().relative_to(base)), f"/work/{tmp_rel}"
            if LITE:
                raise RuntimeError("Pratinjau/konversi PDF dokumen Office butuh LibreOffice, yang tidak dipasang di mode ringan VPS. "
                                   "File aslinya tetap bisa diunduh.")
            r = exec_raw(ws, ["soffice", f"-env:UserInstallation=file:///tmp/lo-{secrets.token_hex(3)}", "--headless",
                              "--convert-to", "pdf", "--outdir", outdir, src], timeout=180)
            made = list(tmp_host.glob("*.pdf"))
            if not made:
                raise RuntimeError("Konversi ke PDF gagal: " + clip((r.stderr or r.stdout or "").strip(), 600))
            shutil.move(str(made[0]), out)
        finally:
            shutil.rmtree(tmp_host, ignore_errors=True)
            try:
                (base / ".9droid-render").rmdir()
            except OSError:
                pass
        # Cache kecil saja: simpan 80 render terakhir.
        old = sorted(RENDER_DIR.glob("*"), key=lambda f: f.stat().st_mtime)[:-80]
        for f in old:
            f.unlink(missing_ok=True)
    return out


def pdf_pages(pdf: Path) -> int:
    try:
        r = subprocess.run(["pdfinfo", str(pdf)], capture_output=True, text=True, timeout=30)
        m = re.search(r"(?m)^Pages:\s+(\d+)", r.stdout)
        return int(m.group(1)) if m else 0
    except (OSError, subprocess.TimeoutExpired):
        return 0


def pdf_page_image(pdf: Path, page: int, width: int = 1200, fmt: str = "jpeg") -> bytes:
    RENDER_DIR.mkdir(parents=True, exist_ok=True)
    key = hashlib.sha1(f"{pdf}|{pdf.stat().st_mtime_ns}|{page}|{width}|{fmt}".encode()).hexdigest()[:20]
    ext = "jpg" if fmt == "jpeg" else "png"
    out = RENDER_DIR / f"{key}.{ext}"
    if not out.is_file():
        stem = RENDER_DIR / f"{key}-tmp"
        subprocess.run(["pdftoppm", f"-{fmt}", "-f", str(page), "-l", str(page), "-scale-to", str(width),
                        "-singlefile", str(pdf), str(stem)], check=True, capture_output=True, timeout=120)
        Path(f"{stem}.{ext}").rename(out)
    return out.read_bytes()


def _parse_pages(spec: str, total: int, limit: int = 5) -> list:
    spec = (spec or "1-3").replace(" ", "")
    m = re.fullmatch(r"(\d+)(?:-(\d+))?", spec)
    a, b = (int(m.group(1)), int(m.group(2) or m.group(1))) if m else (1, 3)
    a = max(1, min(a, total or 1))
    b = max(a, min(b, total or a, a + limit - 1))
    return list(range(a, b + 1))


def view_document(ws: str, target: Path, pages: str = "") -> dict:
    t0 = time.time()
    pdf = doc_pdf(ws, target)
    total = pdf_pages(pdf)
    pick = _parse_pages(pages, total)
    images = [{"mime": "image/jpeg", "data": base64.b64encode(pdf_page_image(pdf, p, 1100)).decode()} for p in pick]
    try:
        txt = subprocess.run(["pdftotext", "-layout", "-f", str(pick[0]), "-l", str(pick[-1]), str(pdf), "-"],
                             capture_output=True, text=True, timeout=60).stdout.strip()
    except (OSError, subprocess.TimeoutExpired):
        txt = ""
    remember_version(ws, target)
    more = f" Halaman lain: pages='{pick[-1] + 1}-{min(total, pick[-1] + 5)}'." if total > pick[-1] else ""
    head = (f"{target.name}: {total} halaman — halaman {pick[0]}" + (f"–{pick[-1]}" if len(pick) > 1 else "") +
            f" dilampirkan sebagai gambar ({time.time() - t0:.1f} dtk).{more}")
    return {"text": head + ("\n\n--- teks ---\n" + clip(txt, 12000) if txt else "\n(Tidak ada teks — mungkin hasil scan; pakai ocr)"),
            "images": images}


def remember_version(ws: str, target: Path, keep: int = 10) -> None:
    """Simpan salinan file (bila isinya berubah) supaya kanvas di aplikasi bisa menampilkan v1, v2, …"""
    try:
        if not target.is_file() or target.stat().st_size > 30_000_000:
            return
        rel = str(target.resolve().relative_to(ws_path(ws).resolve()))
        d = VERSIONS_DIR / ws / hashlib.sha1(rel.encode()).hexdigest()[:16]
        d.mkdir(parents=True, exist_ok=True)
        digest = hashlib.sha1(target.read_bytes()).hexdigest()[:10]
        vers = sorted(d.glob("*-*" + target.suffix))
        if vers and vers[-1].name.split("-", 1)[1].startswith(digest):
            return
        shutil.copy2(target, d / f"{int(time.time() * 1000)}-{digest}{target.suffix}")
        (d / "path.txt").write_text(rel)
        for f in vers[:-(keep - 1)] if len(vers) >= keep else []:
            f.unlink(missing_ok=True)
    except (OSError, ValueError):
        pass


def file_versions(ws: str, target: Path) -> list:
    rel = str(target.resolve().relative_to(ws_path(ws).resolve()))
    d = VERSIONS_DIR / ws / hashlib.sha1(rel.encode()).hexdigest()[:16]
    vers = sorted(d.glob("*-*" + target.suffix)) if d.is_dir() else []
    return [{"id": f.name, "time": int(int(f.name.split("-", 1)[0]) / 1000), "size": f.stat().st_size} for f in vers]


def version_file(ws: str, target: Path, vid: str) -> Path:
    rel = str(target.resolve().relative_to(ws_path(ws).resolve()))
    if not re.fullmatch(r"\d+-[0-9a-f]+\.[A-Za-z0-9]+", vid or ""):
        raise ValueError("versi tidak dikenal")
    f = VERSIONS_DIR / ws / hashlib.sha1(rel.encode()).hexdigest()[:16] / vid
    if not f.is_file():
        raise ValueError("versi tidak ada")
    return f


# ---------------------------------------------------------------------------
# Aset desain: ikon aplikasi (SVG → render → lihat → perbaiki), ikon UI siap pakai, vektorisasi, brand kit.
# Rendering berjalan di container (Chromium + Pillow + potrace) lewat bin/icon_tool.py.
# ---------------------------------------------------------------------------
ASSETS_DIR = DATA / "assets"


def _brandkits() -> list:
    for p in (APP_DIR / "brandkits.json", Path(__file__).with_name("brandkits.json")):
        if p.is_file():
            try:
                return json.loads(p.read_text())
            except (OSError, ValueError):
                pass
    return []


def icon_job(ws: str, job: dict, timeout: int = 240) -> dict:
    base = ws_path(ws).resolve()
    tmp = base / ".9droid-tmp"
    tmp.mkdir(parents=True, exist_ok=True)
    jf = tmp / f"job-{secrets.token_hex(4)}.json"
    if NO_DOCKER:
        job = dict(job, root=str(base), assets=str(ASSETS_DIR))
        argv = [sys.executable, str(Path(__file__).with_name("bin") / "icon_tool.py"), str(jf)]
    else:
        job = dict(job, root="/work", assets="/opt/9r-assets")
        argv = ["python3", "/opt/9r-bin/icon_tool.py", f"/work/.9droid-tmp/{jf.name}"]
    jf.write_text(json.dumps(job))
    try:
        r = exec_raw(ws, argv, timeout=timeout)
    finally:
        jf.unlink(missing_ok=True)
    line = (r.stdout or "").strip().splitlines()[-1:] or [""]
    try:
        out = json.loads(line[0])
    except ValueError:
        raise RuntimeError("Generator aset gagal: " + clip((r.stderr or r.stdout or "").strip(), 800))
    if not out.get("ok"):
        raise RuntimeError(out.get("error") or "Generator aset gagal")
    return out


def _img_b64(ws: str, rel: str) -> dict:
    p = safe_join(ws_path(ws), rel)
    return {"mime": "image/png", "data": base64.b64encode(p.read_bytes()).decode()}


def _android_res(ws: str, project: str):
    base = ws_path(ws)
    p = safe_join(base, project or ".")  # sudah resolve()
    for c in ([p] if p.name == "res" else [p / "app/src/main/res", p / "src/main/res"]):
        if c.is_dir():
            return c
    return None


def tool_design_studio(a):
    """Simpan variasi desain → render & audit (bila bukan mode ringan) → Playground 'studio' + screenshot untuk dilihat model."""
    ws = ws_name(a.get("workspace", "default"))
    items = a.get("variants") or []
    if isinstance(items, str):
        items = json.loads(items)
    items = [v for v in items if isinstance(v, dict) and str(v.get("html") or "").strip()][:3]
    if not items:
        raise ValueError("variants wajib: 1–3 objek {name, note, html}")
    title = str(a.get("title") or a.get("brief") or "Desain")[:60]
    sid = re.sub(r"[^a-z0-9-]", "", str(a.get("id") or "").lower())[:40] or (
        re.sub(r"[^a-z0-9]+", "-", title.lower()).strip("-")[:28] + "-" + secrets.token_hex(2))
    platform = "web" if str(a.get("platform") or "").lower() == "web" else "hp"
    folder = f"desain/{sid}"
    base = safe_join(ws_path(ws), folder)
    base.mkdir(parents=True, exist_ok=True)
    review = a.get("review", True) is not False and not LITE
    out_vars, images, lines = [], [], []
    for i, v in enumerate(items, 1):
        name = str(v.get("name") or f"Variasi {i}")[:40]
        html = str(v["html"])
        if "<html" not in html.lower():
            html = ("<!doctype html><html lang=\"id\"><head><meta charset=\"utf-8\"><meta name=\"viewport\" "
                    "content=\"width=device-width,initial-scale=1\"></head><body>" + html + "</body></html>")
        fname = f"{i}-" + (re.sub(r"[^a-z0-9]+", "-", name.lower()).strip("-")[:24] or "variasi") + ".html"
        (base / fname).write_text(html)
        rel = f"{folder}/{fname}"
        out_vars.append({"name": name, "note": str(v.get("note") or "")[:200], "html": html, "path": "/work/" + rel})
        if not review:
            continue
        for dev in (["mobile", "desktop"] if platform == "web" else ["mobile"]):
            try:
                res = exec_json(ws, ["python3", "/opt/9r-bin/browse.py", json.dumps({
                    "url": ("/work/" + rel) if not NO_DOCKER else str(base / fname), "device": dev, "wait_ms": 700,
                    "screenshot": True, "preview_full": True, "audit": True, "out_dir": f"/work/{folder}/_shots"})], timeout=120)
            except Exception as e:
                lines.append(f"- {name} ({dev}): render gagal — {str(e)[:160]}")
                continue
            issues = (res.get("audit") or []) + ["Error JS: " + x for x in (res.get("console_errors") or [])[:3]]
            lines.append(f"- {name} ({dev}): " + ("; ".join(issues) if issues else "audit otomatis lolos"))
            prev = host_path(ws, res.get("preview", ""))
            if prev.is_file() and len(images) < 6:
                images.append({"mime": "image/jpeg", "data": base64.b64encode(prev.read_bytes()).decode()})
    data = {"id": sid, "brief": str(a.get("brief") or "")[:600], "platform": platform, "variants": out_vars}
    op = {"id": "studio-" + sid, "title": "Desain: " + title, "type": "playground", "language": "",
          "content": json.dumps({"template": "studio", "data": data}, ensure_ascii=False)}
    if review and not images:
        head = (f"{len(out_vars)} variasi disimpan di /work/{folder}/, tetapi render gagal:\n" + "\n".join(lines) +
                "\nPeriksa kodenya sendiri (kontras, jarak, luapan di layar 360px). Playground 'Desain' tetap tampil untuk pengguna.")
    elif review:
        head = (f"{len(out_vars)} variasi disimpan di /work/{folder}/ dan dirender — screenshot terlampir (LIHAT dengan teliti). "
                "Audit otomatis:\n" + "\n".join(lines) + "\n\nPeriksa juga sendiri: hierarki & fokus, jarak yang konsisten, "
                "tipografi berkarakter (bukan font bawaan generik), kontras, tidak ada yang terpotong, tidak terasa seperti template. "
                f"Bila ada yang kurang, perbaiki lalu panggil design_studio lagi dengan id=\"{sid}\" (maks. 2 putaran). "
                "Bila sudah bagus: beri tahu pengguna 1–2 kalimat per variasi; Playground 'Desain' sudah tampil untuk memilih & mengubah.")
    else:
        head = (f"{len(out_vars)} variasi disimpan di /work/{folder}/ (tanpa render" + (" — mode ringan" if LITE else "") +
                "). Playground 'Desain' tampil untuk pengguna; periksa ulang kodenya sendiri (kontras, jarak, luapan di layar 360px).")
    return {"text": head, "images": images, "canvas_ops": [op]}


def tool_make_app_icon(a):
    ws = ws_name(a.get("workspace", "default"))
    action = str(a.get("action") or "build")
    if action == "concepts":
        items = a.get("concepts") or []
        if isinstance(items, str):
            items = json.loads(items)
        out = icon_job(ws, {"action": "concepts", "concepts": items, "out": a.get("out") or "icon/konsep"})
        data = {"concepts": out["concepts"], "name": a.get("title") or "Aplikasi"}
        op = {"id": "ikon-" + secrets.token_hex(3), "title": "Pilih konsep ikon", "type": "playground", "language": "",
              "content": json.dumps({"template": "icon", "data": data}, ensure_ascii=False)}
        summary = "\n".join(f"- {c['id']} · {c['name']}: " + ("; ".join(c["issues"]) or "lolos pemeriksaan") for c in out["concepts"])
        return {"text": (f"{len(out['concepts'])} konsep dirender — lembar perbandingan terlampir sebagai gambar (lihat!). "
                         f"Playground 'Pilih konsep ikon' tampil untuk pengguna; tunggu pilihannya, lalu poles konsep terpilih "
                         f"dengan action=build. File: /work/{out['preview']}\n{summary}"),
                "images": [_img_b64(ws, out["preview"])], "canvas_ops": [op],
                "chat_images": [(ws, out["preview"], "Konsep ikon")]}
    fg = a.get("foreground") or ""
    if not fg and a.get("foreground_path"):
        fg = safe_join(ws_path(ws), a["foreground_path"]).read_text()
    bg = a.get("background") or "#FFFFFF"
    if isinstance(bg, str) and bg.endswith(".svg") and "<svg" not in bg:
        bg = safe_join(ws_path(ws), bg).read_text()
    project = str(a.get("project") or "")
    res_dir = _android_res(ws, project) if project else None
    if project and res_dir is None:
        return f"Folder res Android tidak ditemukan di /work/{project} (butuh app/src/main/res). Kosongkan project untuk membuat file saja."
    rel_res = str(res_dir.relative_to(ws_path(ws).resolve())) if res_dir else ""
    out = icon_job(ws, {"action": "build", "foreground": fg, "background": bg, "monochrome": a.get("monochrome") or "",
                        "out": a.get("out") or "icon", "title": a.get("title") or "Ikon aplikasi", "project": rel_res})
    lines = [("✗ " if l == "error" else "⚠ " if l == "warn" else "✓ ") + m for l, m in out["lint"]]
    bad = any(l == "error" for l, _ in out["lint"])
    note = []
    if out.get("installed"):
        man = res_dir.parent / "AndroidManifest.xml"
        mt = man.read_text(errors="ignore") if man.is_file() else ""
        if 'android:icon="@mipmap/ic_launcher"' not in mt:
            note.append('AndroidManifest belum memakai android:icon="@mipmap/ic_launcher" — tambahkan (dan android:roundIcon="@mipmap/ic_launcher_round").')
        note.append("Splash Android 12+: di tema aplikasi (values-v31) set android:windowSplashScreenAnimatedIcon=\"@mipmap/ic_launcher_foreground\""
                    + (' dan android:windowSplashScreenBackground="@color/ic_launcher_background_9r".' if out.get("bg_color") else "."))
    text = (("Ikon dirender. LIHAT lembar pratinjau terlampir lalu nilai dengan jujur: terbaca di 48px? seimbang? sesuai brand? "
             "Bila ada ✗/⚠ atau kurang bagus, perbaiki SVG dan panggil lagi (maks. 3 putaran). ") if bad or any(l == "warn" for l, _ in out["lint"])
            else "Ikon dirender dan lolos pemeriksaan. Tetap lihat pratinjau terlampir sebelum melapor. ") + \
        "\nPemeriksaan:\n" + "\n".join(lines) + f"\nAngka: {json.dumps(out['metrics'])}" + \
        f"\nPratinjau: /work/{out['preview']} · Play Store: /work/{out['play']} · {len(out['files'])} file res di /work/{(a.get('out') or 'icon')}/res" + \
        (f"\nTerpasang ke /work/{rel_res} (ikon lama ic_launcher* dihapus)." if out.get("installed") else "\nBelum dipasang ke proyek (isi project=path proyek Android untuk memasang).") + \
        ("\n" + "\n".join(note) if note else "")
    remember_version(ws, safe_join(ws_path(ws), out["preview"]))
    return {"text": text, "images": [_img_b64(ws, out["preview"])], "chat_images": [(ws, out["preview"], "Pratinjau ikon aplikasi")]}


# Kata kunci Indonesia → Inggris untuk mencari ikon.
ID_EN = {"rumah": "home house", "beranda": "home", "cari": "search", "pengaturan": "settings gear", "setelan": "settings",
         "keranjang": "cart shopping", "belanja": "shopping cart bag", "profil": "user profile", "pengguna": "user",
         "akun": "user account", "pesan": "message chat", "obrolan": "chat message", "lonceng": "bell", "notifikasi": "bell notification",
         "kamera": "camera", "foto": "photo image", "gambar": "image photo", "video": "video", "musik": "music", "lagu": "music",
         "hapus": "trash delete", "sampah": "trash", "tambah": "plus add", "edit": "edit pencil", "ubah": "edit pencil",
         "simpan": "save device-floppy", "unduh": "download", "unggah": "upload", "bagikan": "share", "kirim": "send",
         "kalender": "calendar", "jadwal": "calendar clock", "jam": "clock time", "waktu": "clock", "peta": "map",
         "lokasi": "map-pin location", "telepon": "phone", "email": "mail", "surat": "mail letter", "kunci": "lock key",
         "gembok": "lock", "mata": "eye", "lihat": "eye view", "suka": "heart like", "hati": "heart", "bintang": "star",
         "favorit": "star heart", "bendera": "flag", "folder": "folder", "berkas": "file", "dokumen": "file document",
         "uang": "money cash wallet", "dompet": "wallet", "bayar": "credit-card payment", "kartu": "credit-card card",
         "toko": "store building-store shop", "makanan": "food tools-kitchen", "minuman": "coffee cup", "kopi": "coffee",
         "mobil": "car", "motor": "motorbike", "sepeda": "bike bicycle", "pesawat": "plane", "kereta": "train", "bus": "bus",
         "cuaca": "cloud sun weather", "matahari": "sun", "bulan": "moon", "hujan": "cloud-rain", "api": "flame fire",
         "kembali": "arrow-left back", "lanjut": "arrow-right", "atas": "arrow-up", "bawah": "arrow-down", "tutup": "x close",
         "menu": "menu", "daftar": "list", "grafik": "chart", "statistik": "chart-bar", "laporan": "report file-chart",
         "siaran": "broadcast live", "live": "live broadcast", "mikrofon": "microphone", "suara": "volume speaker",
         "wifi": "wifi", "baterai": "battery", "listrik": "bolt", "petir": "bolt", "robot": "robot bot", "kode": "code",
         "terminal": "terminal", "awan": "cloud", "server": "server", "keamanan": "shield", "perisai": "shield",
         "bantuan": "help question", "info": "info", "peringatan": "alert warning", "centang": "check", "salin": "copy",
         "filter": "filter", "urutkan": "sort", "tag": "tag", "hadiah": "gift", "diskon": "discount percentage", "tiket": "ticket",
         "buku": "book", "sekolah": "school", "kesehatan": "heart-rate medical", "obat": "pill medicine", "olahraga": "run barbell",
         "game": "device-gamepad game", "tema": "palette", "warna": "palette color", "gelap": "moon", "terang": "sun"}
_icon_index = None


def _icons_index() -> list:
    global _icon_index
    if _icon_index is None:
        p = ASSETS_DIR / "icons" / "index.json"
        _icon_index = json.loads(p.read_text()) if p.is_file() else []
    return _icon_index


def _icon_path(ref: str):
    parts = ref.strip().strip("/").split("/")
    if parts and parts[-1].endswith(".svg"):
        parts[-1] = parts[-1][:-4]
    if len(parts) == 2:
        lib, name = parts
        style = {"lucide": "", "tabler": "outline", "material": "rounded"}.get(lib, "")
    elif len(parts) == 3:
        lib, style, name = parts
    else:
        raise ValueError(f"Format ikon: lib/nama atau lib/gaya/nama (mis. lucide/house, tabler/outline/home): {ref}")
    if not re.fullmatch(r"[a-z0-9_-]+", name) or lib not in ("lucide", "tabler", "material"):
        raise ValueError(f"Ikon tidak dikenal: {ref}")
    p = ASSETS_DIR / "icons" / lib / (style if lib != "lucide" else "") / f"{name}.svg"
    if not p.is_file():
        raise ValueError(f"Ikon tidak ada: {ref} (cari dulu dengan action=search)")
    return lib, style or "outline", name, p


def svg_to_vector(svg: str, color: str = "#000000", stroke: float = None, size_dp: int = 24) -> tuple:
    """SVG sederhana → Android VectorDrawable. Mendukung path/circle/ellipse/rect/line/polyline/polygon + atribut warisan."""
    import xml.etree.ElementTree as ET
    warn = []
    root = ET.fromstring(re.sub(r"<\?xml[^>]*\?>|<!--.*?-->", "", svg, flags=re.S).strip())
    tag = lambda e: e.tag.split("}")[-1]
    vb = [float(v) for v in re.split(r"[\s,]+", (root.get("viewBox") or f"0 0 {root.get('width', 24)} {root.get('height', 24)}").strip())]
    def col(v, opacity=None):
        if v in (None, "none", "transparent"):
            return None
        if v == "currentColor":
            v = color
        if v.startswith("url("):
            warn.append("gradien tidak didukung — diganti warna polos")
            v = color
        named = {"black": "#000000", "white": "#FFFFFF", "red": "#FF0000"}
        v = named.get(v, v)
        if not re.fullmatch(r"#[0-9a-fA-F]{3}|#[0-9a-fA-F]{6}", v):
            return color.upper()
        if len(v) == 4:
            v = "#" + "".join(c * 2 for c in v[1:])
        if opacity is not None and float(opacity) < 1:
            return "#%02X%s" % (round(float(opacity) * 255), v[1:].upper())
        return v.upper()
    def num(e, k, d=0.0):
        try:
            return float(re.sub(r"[a-z%]+$", "", e.get(k, d) if isinstance(e.get(k, d), str) else str(e.get(k, d))))
        except ValueError:
            return d
    def shape_d(e):
        t = tag(e)
        if t == "path":
            return e.get("d")
        if t in ("circle", "ellipse"):
            cx, cy = num(e, "cx"), num(e, "cy")
            rx = num(e, "r") if t == "circle" else num(e, "rx")
            ry = num(e, "r") if t == "circle" else num(e, "ry")
            return f"M{cx - rx},{cy}a{rx},{ry} 0 1,0 {2 * rx},0a{rx},{ry} 0 1,0 {-2 * rx},0Z"
        if t == "rect":
            x, y, w, h = num(e, "x"), num(e, "y"), num(e, "width"), num(e, "height")
            rx = num(e, "rx", num(e, "ry", 0)); ry = num(e, "ry", rx)
            rx, ry = min(rx, w / 2), min(ry, h / 2)
            if not rx:
                return f"M{x},{y}h{w}v{h}h{-w}Z"
            return (f"M{x + rx},{y}h{w - 2 * rx}a{rx},{ry} 0 0,1 {rx},{ry}v{h - 2 * ry}a{rx},{ry} 0 0,1 {-rx},{ry}"
                    f"h{-(w - 2 * rx)}a{rx},{ry} 0 0,1 {-rx},{-ry}v{-(h - 2 * ry)}a{rx},{ry} 0 0,1 {rx},{-ry}Z")
        if t == "line":
            return f"M{num(e, 'x1')},{num(e, 'y1')}L{num(e, 'x2')},{num(e, 'y2')}"
        if t in ("polyline", "polygon"):
            pts = re.split(r"[\s,]+", (e.get("points") or "").strip())
            pairs = [f"{pts[i]},{pts[i + 1]}" for i in range(0, len(pts) - 1, 2)]
            return ("M" + "L".join(pairs) + ("Z" if t == "polygon" else "")) if pairs else None
        return None
    keys = ("fill", "stroke", "stroke-width", "stroke-linecap", "stroke-linejoin", "fill-rule", "fill-opacity", "stroke-opacity", "opacity")
    def style_of(e, inh):
        st = dict(inh)
        for k in keys:
            if e.get(k) is not None:
                st[k] = e.get(k)
        for part in (e.get("style") or "").split(";"):
            if ":" in part:
                k, v = [x.strip() for x in part.split(":", 1)]
                if k in keys:
                    st[k] = v
        return st
    out = []
    def walk(e, inh, ind):
        for ch in e:
            t = tag(ch)
            st = style_of(ch, inh)
            tr = ch.get("transform")
            g_open = ""
            if tr:
                attrs = []
                for fn, args in re.findall(r"(\w+)\(([^)]*)\)", tr):
                    v = [float(x) for x in re.split(r"[\s,]+", args.strip()) if x]
                    if fn == "translate":
                        attrs += [f'android:translateX="{v[0]}"', f'android:translateY="{v[1] if len(v) > 1 else 0}"']
                    elif fn == "scale":
                        attrs += [f'android:scaleX="{v[0]}"', f'android:scaleY="{v[1] if len(v) > 1 else v[0]}"']
                    elif fn == "rotate":
                        attrs += [f'android:rotation="{v[0]}"'] + ([f'android:pivotX="{v[1]}"', f'android:pivotY="{v[2]}"'] if len(v) == 3 else [])
                    else:
                        warn.append(f"transform {fn}() tidak didukung")
                g_open = f'{ind}<group {" ".join(attrs)}>'
            if t == "g" or (g_open and t != "g"):
                if g_open:
                    out.append(g_open)
                if t == "g":
                    walk(ch, st, ind + "    ")
                else:
                    emit(ch, st, ind + "    ")
                if g_open:
                    out.append(f"{ind}</group>")
                continue
            if t in ("text", "image", "use", "mask", "clipPath", "filter", "linearGradient", "radialGradient", "pattern"):
                if t in ("text", "image", "use", "mask", "filter"):
                    warn.append(f"<{t}> dilewati (tidak didukung VectorDrawable)")
                continue
            emit(ch, st, ind)
    def emit(e, st, ind):
        d = shape_d(e)
        if not d:
            return
        op = st.get("opacity")
        fill = col(st.get("fill", "#000000"), st.get("fill-opacity") or op)
        strk = col(st.get("stroke"), st.get("stroke-opacity") or op)
        if not fill and not strk:
            return
        a = [f'android:pathData="{" ".join(d.split())}"']
        if fill:
            a.append(f'android:fillColor="{fill}"')
            if st.get("fill-rule") == "evenodd":
                a.append('android:fillType="evenOdd"')
        if strk:
            sw = stroke if stroke else float(re.sub(r"[a-z]+$", "", str(st.get("stroke-width", 1))) or 1)
            a += [f'android:strokeColor="{strk}"', f'android:strokeWidth="{sw}"']
            cap = {"round": "round", "square": "square"}.get(st.get("stroke-linecap", ""), "")
            join = {"round": "round", "bevel": "bevel"}.get(st.get("stroke-linejoin", ""), "")
            if cap:
                a.append(f'android:strokeLineCap="{cap}"')
            if join:
                a.append(f'android:strokeLineJoin="{join}"')
        out.append(f"{ind}<path\n{ind}    " + f"\n{ind}    ".join(a) + " />")
    walk(root, style_of(root, {}), "        " if (vb[0] or vb[1]) else "    ")
    w = size_dp
    h = round(size_dp * vb[3] / vb[2]) if vb[2] else size_dp
    head = (f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="{w}dp"\n    android:height="{h}dp"\n'
            f'    android:viewportWidth="{vb[2]:g}"\n    android:viewportHeight="{vb[3]:g}">\n')
    body = "\n".join(out)
    if vb[0] or vb[1]:
        body = f'    <group android:translateX="{(-vb[0]) + 0:g}" android:translateY="{(-vb[1]) + 0:g}">\n{body}\n    </group>'
    return head + body + "\n</vector>\n", sorted(set(warn))


def tool_ui_icon(a):
    ws = ws_name(a.get("workspace", "default"))
    action = str(a.get("action") or "search")
    idx = _icons_index()
    if not idx:
        return "Pustaka ikon belum terunduh di VPS — jalankan `9runner update`."
    if action == "search":
        q = str(a.get("query") or "").lower()
        words = []
        for w in re.findall(r"[a-z0-9-]+", q):
            words += ID_EN.get(w, w).split()
        lib, style = a.get("lib"), a.get("style")
        kit = load_json(ws_path(ws) / "brand" / "brand.json", {}) if (ws_path(ws) / "brand" / "brand.json").is_file() else {}
        pref = (kit.get("icons") or {}).get("lib")
        scored = []
        for it in idx:
            if lib and it["lib"] != lib or style and it["style"] != style:
                continue
            nm, tg = it["name"], " ".join(it.get("tags") or [])
            sc = 0
            for w in words:
                if nm == w:
                    sc += 12
                elif w in nm.split("-") or w in nm.split("_"):
                    sc += 7
                elif w in nm:
                    sc += 3
                if w in (it.get("tags") or []):
                    sc += 4
                elif w in tg:
                    sc += 1
            if sc:
                sc += 2 if it["lib"] == pref else 0
                sc -= 1 if "-off" in nm or nm.endswith("-x") or "_off" in nm else 0
                scored.append((sc, it))
        scored.sort(key=lambda x: (-x[0], len(x[1]["name"])))
        top = [it for _, it in scored[: int(a.get("limit") or 24)]]
        if not top:
            return f"Tidak ada ikon untuk '{q}'. Coba kata Inggris (home, search, cart, user, settings)."
        lines = [f"{it['lib']}/{it['style']}/{it['name']}" + (f" — {', '.join(it['tags'][:5])}" if it.get("tags") else "") for it in top]
        res = {"text": f"{len(top)} ikon (lib/gaya/nama){' — brand kit memakai ' + pref if pref else ''}:\n" + "\n".join(lines)}
        if a.get("preview", True):
            try:
                icons = [[f"/opt/9r-assets/icons/{it['lib']}/{'' if it['lib'] == 'lucide' else it['style'] + '/'}{it['name']}.svg" if not NO_DOCKER
                          else str(ASSETS_DIR / 'icons' / it['lib'] / ('' if it['lib'] == 'lucide' else it['style']) / f"{it['name']}.svg"),
                          f"{it['lib']}/{it['name']}"] for it in top]
                out = icon_job(ws, {"action": "sheet", "icons": icons, "out": ".9droid-tmp/ikon-ui.png"}, timeout=120)
                res["images"] = [_img_b64(ws, out["preview"])]
                res["text"] += "\n(Lembar ikon terlampir — pilih yang paling cocok secara visual.)"
            except Exception as e:  # pratinjau opsional
                res["text"] += f"\n(pratinjau gagal: {e})"
        return res
    if action == "get":
        refs = a.get("icons") or []
        if isinstance(refs, str):
            refs = [r.strip() for r in re.split(r"[\s,]+", refs) if r.strip()]
        fmt = str(a.get("format") or "svg")
        base = ws_path(ws)
        if a.get("project") and fmt == "vector":
            res_dir = _android_res(ws, str(a["project"]))
            if res_dir is None:
                return f"Folder res Android tidak ditemukan di /work/{a['project']}"
            dest = res_dir / "drawable"
        else:
            dest = safe_join(base, str(a.get("dest") or ("icons/drawable" if fmt == "vector" else "icons")))
        dest.mkdir(parents=True, exist_ok=True)
        done, warns = [], []
        for ref in refs[:40]:
            lib, style, name, p = _icon_path(ref)
            svg = p.read_text()
            if fmt == "vector":
                nm = "ic_" + re.sub(r"[^a-z0-9]+", "_", name.lower()).strip("_")
                xml, w = svg_to_vector(svg, color=str(a.get("color") or "#000000"),
                                       stroke=float(a["stroke"]) if a.get("stroke") else None, size_dp=int(a.get("size") or 24))
                (dest / f"{nm}.xml").write_text(xml)
                done.append(f"{nm}.xml ← {lib}/{style}/{name}")
                warns += [f"{name}: {x}" for x in w]
            else:
                if a.get("color"):
                    svg = svg.replace("currentColor", str(a["color"]))
                if a.get("stroke"):
                    svg = re.sub(r'stroke-width="[\d.]+"', f'stroke-width="{a["stroke"]}"', svg)
                (dest / f"{name}.svg").write_text(svg)
                done.append(f"{name}.svg ← {lib}/{style}/{name}")
        rel = str(dest.resolve().relative_to(base.resolve()))
        tip = ("\nCompose: Icon(painterResource(R.drawable.ic_nama), contentDescription = \"…\") — warna mengikuti tint." if fmt == "vector" else "")
        return (f"{len(done)} ikon ditulis ke /work/{rel}:\n" + "\n".join(done) + tip +
                ("\nCatatan: " + "; ".join(sorted(set(warns))) if warns else "") +
                "\nLisensi: Lucide ISC · Tabler MIT · Material Symbols Apache-2.0 (bebas dipakai komersial).")
    return "action: search | get"


def tool_vectorize(a):
    ws = ws_name(a.get("workspace", "default"))
    path = str(a.get("path") or "")
    if not path:
        return "path gambar (png/jpg) wajib"
    out = icon_job(ws, {"action": "vectorize", "path": path.removeprefix("/work/"), "colors": a.get("colors") or 2,
                        "out": (a.get("out") or "").removeprefix("/work/") or None, "keep_background": bool(a.get("keep_background"))})
    return {"text": (f"Vektor jadi: /work/{out['svg']} ({out['layers']} lapis warna, {out['bytes'] // 1024 or 1} KB). Pratinjau terlampir — "
                     "bandingkan dengan aslinya; tambah colors bila detail warna hilang, kurangi bila ada bintik. "
                     "Untuk ikon aplikasi, rapikan SVG-nya (geometri bersih) lalu pakai make_app_icon."),
            "images": [_img_b64(ws, out["preview"])]}




def tool_brand_kit(a):
    ws = ws_name(a.get("workspace", "default"))
    action = str(a.get("action") or "list")
    kits = _brandkits()
    base = ws_path(ws)
    bdir = base / "brand"
    if action == "list":
        return "Brand kit tersedia (pakai action=apply id=…):\n" + "\n".join(
            f"- {k['id']}: {k['name']} — {k['desc']} (font {k['fonts']['heading']}/{k['fonts']['body']}, "
            f"utama {k['colors']['light']['primary']}, ikon {k['icons']['lib']})" for k in kits)
    if action == "get":
        p = bdir / "brand.json"
        return p.read_text() if p.is_file() else "Proyek ini belum punya brand kit (action=list lalu apply, atau action=set)."
    if action in ("apply", "set"):
        cur = load_json(bdir / "brand.json", {}) if (bdir / "brand.json").is_file() else {}
        if action == "apply":
            kit = next((k for k in kits if k["id"] == str(a.get("id") or "")), None)
            if kit is None:
                return f"Brand kit '{a.get('id')}' tidak ada. Pilihan: {', '.join(k['id'] for k in kits)}"
            cur = json.loads(json.dumps(kit))
        over = a.get("overrides") or {}
        if isinstance(over, str):
            over = json.loads(over)
        def merge(x, y):
            for k, v in y.items():
                if isinstance(v, dict) and isinstance(x.get(k), dict):
                    merge(x[k], v)
                else:
                    x[k] = v
        merge(cur, over)
        if not cur.get("colors"):
            return "Brand kit butuh minimal colors.light & colors.dark (pakai apply id=… lalu overrides untuk mengubah)."
        cur.setdefault("name", "Brand proyek")
        bdir.mkdir(parents=True, exist_ok=True)
        (bdir / "brand.json").write_text(json.dumps(cur, indent=2, ensure_ascii=False))
        fonts = cur.get("fonts", {})
        for fam in {fonts.get("heading"), fonts.get("body"), fonts.get("mono")} - {None}:
            try:
                font_install(fam)  # font apa pun dari Google Fonts boleh dipakai brand kit
            except Exception:
                pass
        copied = []
        (bdir / "fonts").mkdir(exist_ok=True)
        for fam in {fonts.get("heading"), fonts.get("body"), fonts.get("mono")} - {None}:
            for f in _font_files(fam):
                shutil.copy2(f, bdir / "fonts" / f.name)
                copied.append(f.name)
        res_dir = _android_res(ws, str(a["project"])) if a.get("project") else None
        if res_dir:
            (res_dir / "font").mkdir(exist_ok=True)
            for f in (bdir / "fonts").glob("*.ttf"):
                shutil.copy2(f, res_dir / "font" / (re.sub(r"[^a-z0-9]+", "_", f.stem.lower()) + ".ttf"))
        # tokens.css
        def css_vars(c):
            return "\n".join(f"  --{re.sub(r'([A-Z])', lambda m: '-' + m.group(1).lower(), k)}: {v};" for k, v in c.items())
        r_ = cur.get("radius", {})
        ff = lambda fam: (f'"{fam}", ' if fam else "") + "system-ui, sans-serif"
        faces = "\n".join(
            f'@font-face {{ font-family: "{fam}"; src: url("fonts/{f.name}") format("truetype"); font-weight: '
            f'{ {"Thin": 100, "ExtraLight": 200, "Light": 300, "Regular": 400, "Medium": 500, "SemiBold": 600, "Bold": 700, "ExtraBold": 800, "Black": 900}.get(f.stem.split("-")[-1], 400)}; }}'
            for fam in {fonts.get("heading"), fonts.get("body"), fonts.get("mono")} - {None} for f in _font_files(fam))
        (bdir / "tokens.css").write_text(
            f"/* Brand kit: {cur['name']} — dibuat 9droid */\n{faces}\n:root {{\n{css_vars(cur['colors']['light'])}\n"
            f"  --radius-sm: {r_.get('sm', 8)}px;\n  --radius-md: {r_.get('md', 12)}px;\n  --radius-lg: {r_.get('lg', 20)}px;\n"
            f"  --font-heading: {ff(fonts.get('heading'))};\n  --font-body: {ff(fonts.get('body'))};\n  --font-mono: {ff(fonts.get('mono'))}, monospace;\n}}\n"
            f"@media (prefers-color-scheme: dark) {{\n  :root {{\n{css_vars(cur['colors']['dark'])}\n  }}\n}}\n")
        # Theme.kt (Compose)
        def kc(h):
            return "Color(0xFF" + h.lstrip("#").upper()[-6:] + ")"
        def scheme(c, fn):
            m = {"primary": "primary", "onPrimary": "onPrimary", "secondary": "secondary", "accent": "tertiary", "background": "background",
                 "surface": "surface", "elevated": "surfaceVariant", "text": "onBackground", "muted": "onSurfaceVariant", "border": "outline", "error": "error"}
            parts = [f"    {m[k]} = {kc(v)}" for k, v in c.items() if k in m]
            if "text" in c:
                parts.append(f"    onSurface = {kc(c['text'])}")
            return f"val Brand{fn} = {fn.lower()}ColorScheme(\n" + ",\n".join(parts) + "\n)"
        wmap = {"Thin": "Thin", "ExtraLight": "ExtraLight", "Light": "Light", "Regular": "Normal", "Medium": "Medium",
                "SemiBold": "SemiBold", "Bold": "Bold", "ExtraBold": "ExtraBold", "Black": "Black"}
        def family_kt(fam, var):
            fs = _font_files(fam) if fam else []
            if not fs:
                return f"val {var} = FontFamily.Default"
            items = ", ".join(f"Font(R.font.{re.sub(r'[^a-z0-9]+', '_', f.stem.lower())}, FontWeight.{wmap.get(f.stem.split('-')[-1], 'Normal')})" for f in fs)
            return f"val {var} = FontFamily({items})"
        (bdir / "Theme.kt").write_text(f"""// Brand kit "{cur['name']}" — dibuat 9droid. Ganti 'package' sesuai proyek; font ada di res/font.
package com.example.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

{scheme(cur['colors']['light'], 'Light')}

{scheme(cur['colors']['dark'], 'Dark')}

{family_kt(fonts.get('heading'), 'HeadingFont')}
{family_kt(fonts.get('body'), 'BodyFont')}

private val base = Typography()
val BrandTypography = Typography(
    displayLarge = base.displayLarge.copy(fontFamily = HeadingFont), displayMedium = base.displayMedium.copy(fontFamily = HeadingFont),
    headlineLarge = base.headlineLarge.copy(fontFamily = HeadingFont), headlineMedium = base.headlineMedium.copy(fontFamily = HeadingFont),
    headlineSmall = base.headlineSmall.copy(fontFamily = HeadingFont), titleLarge = base.titleLarge.copy(fontFamily = HeadingFont),
    titleMedium = base.titleMedium.copy(fontFamily = BodyFont), titleSmall = base.titleSmall.copy(fontFamily = BodyFont),
    bodyLarge = base.bodyLarge.copy(fontFamily = BodyFont), bodyMedium = base.bodyMedium.copy(fontFamily = BodyFont),
    bodySmall = base.bodySmall.copy(fontFamily = BodyFont), labelLarge = base.labelLarge.copy(fontFamily = BodyFont),
    labelMedium = base.labelMedium.copy(fontFamily = BodyFont), labelSmall = base.labelSmall.copy(fontFamily = BodyFont),
)

val BrandShapes = Shapes(
    small = RoundedCornerShape({r_.get('sm', 8)}.dp), medium = RoundedCornerShape({r_.get('md', 12)}.dp), large = RoundedCornerShape({r_.get('lg', 20)}.dp)
)

@Composable
fun BrandTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    MaterialTheme(colorScheme = if (dark) BrandDark else BrandLight, typography = BrandTypography, shapes = BrandShapes, content = content)
""")
        ic, ai = cur.get("icons", {}), cur.get("appIcon", {})
        (bdir / "README.md").write_text(
            f"# Brand: {cur['name']}\n\n{cur.get('desc', '')}\n\n- Suasana: {', '.join(cur.get('mood', []))}\n"
            f"- Font: judul {fonts.get('heading')}, isi {fonts.get('body')}, kode {fonts.get('mono')} (TTF di brand/fonts, lisensi OFL)\n"
            f"- Sudut: {r_} · garis ikon {cur.get('stroke', 2)}px\n- Ikon UI: {ic.get('lib')} ({ic.get('style')}) — {ic.get('note', '')}\n"
            f"- Ikon aplikasi: bentuk {ai.get('shape')}, latar {ai.get('background')}, simbol {ai.get('foreground')} — {ai.get('style', '')}\n"
            f"- Gaya bahasa: {cur.get('voice', '')}\n\nFile: brand.json (sumber), tokens.css (web), Theme.kt (Compose), fonts/.\n")
        res = {"text": (f"Brand kit '{cur['name']}' terpasang di /work/brand (brand.json, tokens.css, Theme.kt, README.md, {len(copied)} font)"
                        + (f"; font juga disalin ke /work/{res_dir.relative_to(base.resolve())}/font" if res_dir else "")
                        + ". Mulai sekarang semua aset & UI di proyek ini mengikuti brand.json. Papan brand terlampir.")}
        try:
            out = icon_job(ws, {"action": "board", "kit": cur, "out": "brand/board.png"}, timeout=120)
            res["images"] = [_img_b64(ws, out["preview"])]
            res["chat_images"] = [(ws, out["preview"], f"Brand kit {cur['name']}")]
        except Exception as e:
            res["text"] += f" (papan brand gagal dirender: {e})"
        return res
    return "action: list | apply | set | get"


# ---------------------------------------------------------------------------
# Font sesuai permintaan, pasangan font, perampingan font, komponen & template layar sesuai brand,
# teks dua bahasa, dan pembersih ikon darurat.
# ---------------------------------------------------------------------------
FONT_WEIGHTS = {"100Thin": "Thin", "200ExtraLight": "ExtraLight", "300Light": "Light", "400Regular": "Regular",
                "500Medium": "Medium", "600SemiBold": "SemiBold", "700Bold": "Bold", "800ExtraBold": "ExtraBold", "900Black": "Black"}
FONT_CATALOG = {  # pilihan populer per kategori (semua Google Fonts, lisensi OFL)
    "sans modern": ["Inter", "Plus Jakarta Sans", "DM Sans", "Manrope", "Figtree", "Outfit", "Sora", "Lexend", "Be Vietnam Pro", "Work Sans"],
    "sans ramah/bulat": ["Nunito", "Quicksand", "Rubik", "Poppins", "Fredoka", "Baloo 2", "Karla"],
    "geometris/teknologi": ["Space Grotesk", "Montserrat", "Raleway", "Archivo", "IBM Plex Sans"],
    "serif/elegan": ["Playfair Display", "Lora", "Merriweather", "Cormorant Garamond", "DM Serif Display", "Source Serif 4"],
    "display/tegas": ["Bebas Neue", "Oswald", "Archivo Black", "Anton"],
    "tulisan tangan/santai": ["Pacifico", "Caveat", "Dancing Script", "Kalam"],
    "mono/kode": ["JetBrains Mono", "Fira Code", "IBM Plex Mono", "Space Mono"],
}
FONT_PAIRS = [
    ("Space Grotesk", "Inter", "teknologi modern tegas aplikasi startup"),
    ("Plus Jakarta Sans", "Plus Jakarta Sans", "lokal indonesia modern bersih"),
    ("Poppins", "Inter", "ramah startup umum toko"),
    ("Playfair Display", "Source Sans 3", "elegan editorial majalah artikel"),
    ("DM Serif Display", "DM Sans", "premium fashion kecantikan mewah"),
    ("Montserrat", "Lato", "bersih korporat profesional"),
    ("Outfit", "Inter", "fintech keuangan tepercaya"),
    ("Sora", "Manrope", "teknologi kripto futuristik"),
    ("Fredoka", "Nunito", "anak ceria lucu pendidikan"),
    ("Baloo 2", "Nunito", "kuliner santai hangat kafe"),
    ("Bebas Neue", "Roboto", "olahraga tegas energik"),
    ("Archivo Black", "Archivo", "neo-brutal berani muda"),
    ("Cormorant Garamond", "Raleway", "mewah pernikahan hotel"),
    ("Rubik", "Karla", "aplikasi ramah produktivitas"),
    ("Oswald", "Open Sans", "berita informasi padat"),
    ("Pacifico", "Poppins", "kafe santai personal"),
    ("Lexend", "Lexend", "pendidikan mudah dibaca aksesibel"),
    ("Space Grotesk", "Space Grotesk", "streaming gaming kreator live"),
]


def _font_dir(family: str):
    root = ASSETS_DIR / "fonts"
    key = re.sub(r"[^a-z0-9]", "", family.lower())
    if root.is_dir():
        for d in root.iterdir():
            if d.is_dir() and d.name.lower() == key and any(d.glob("*.ttf")):
                return d
    return None


def _font_files(family: str) -> list:
    d = _font_dir(family) if family else None
    return sorted(d.glob("*.ttf")) if d else []


def font_install(family: str) -> list:
    """Unduh keluarga font Google (TTF, OFL) ke aset VPS bila belum ada. Mengembalikan daftar file."""
    family = re.sub(r"\s+", " ", str(family or "")).strip()
    if not family:
        raise ValueError("nama font kosong")
    have = _font_files(family)
    if have:
        return have
    slug = re.sub(r"[^a-z0-9]+", "-", family.lower()).strip("-")
    try:
        meta = json.loads(http_bytes(f"https://registry.npmjs.org/@expo-google-fonts%2F{slug}/latest", timeout=30))
    except Exception:
        raise ValueError(f"Font '{family}' tidak ditemukan di Google Fonts (cek ejaan, mis. 'Plus Jakarta Sans').")
    import io as _io
    import tarfile as _tar
    tf = _tar.open(fileobj=_io.BytesIO(http_bytes(meta["dist"]["tarball"], timeout=180)), mode="r:gz")
    out = []
    dest = None
    for m in tf.getmembers():
        parts = m.name.split("/")
        if not (m.isfile() and len(parts) == 3 and parts[1] in FONT_WEIGHTS and parts[2].endswith(".ttf")):
            continue
        canon = parts[2].split("_")[0]  # mis. PlusJakartaSans_400Regular.ttf → PlusJakartaSans
        dest = ASSETS_DIR / "fonts" / canon
        dest.mkdir(parents=True, exist_ok=True)
        f = dest / f"{canon}-{FONT_WEIGHTS[parts[1]]}.ttf"
        f.write_bytes(tf.extractfile(m).read())
        out.append(f)
    if not out:
        raise ValueError(f"Paket font '{family}' tidak berisi TTF.")
    lic = ASSETS_DIR / "LICENSES.md"
    try:
        with open(lic, "a") as fh:
            fh.write(f"- {family} ({len(out)} ketebalan) — SIL Open Font License 1.1 — Google Fonts (diunduh sesuai permintaan)\n")
    except OSError:
        pass
    return sorted(out)


def http_bytes(url: str, timeout: int = 60) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "9droid-runner"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read()


def _installed_fonts() -> dict:
    root = ASSETS_DIR / "fonts"
    out = {}
    if root.is_dir():
        for d in sorted(root.iterdir()):
            fs = sorted(d.glob("*.ttf"))
            if fs:
                out[d.name] = [f.stem.split("-")[-1] for f in fs]
    return out


def tool_fonts(a):
    ws = ws_name(a.get("workspace", "default"))
    action = str(a.get("action") or "list")
    if action == "list":
        inst = _installed_fonts()
        cat = "\n".join(f"- {k}: {', '.join(v)}" for k, v in FONT_CATALOG.items())
        return (f"Font terpasang di VPS ({len(inst)}): " + ", ".join(f"{k} ({len(v)})" for k, v in inst.items()) +
                f"\n\nPilihan populer per kategori (unduh dengan action=get):\n{cat}\n\nFont Google lain juga bisa — sebut namanya.")
    if action == "search":
        q = str(a.get("query") or "").lower().strip()
        hits = [f"{fam}  [{k}]" for k, fams in FONT_CATALOG.items() for fam in fams if q in k or q in fam.lower()]
        try:
            res = json.loads(http_bytes(f"https://registry.npmjs.org/-/v1/search?text={urllib.parse.quote('@expo-google-fonts/' + q)}&size=25", timeout=30))
            for o in res.get("objects", []):
                n = o["package"]["name"]
                if n.startswith("@expo-google-fonts/") and n.split("/")[1] != "dev" and \
                        any(w in n.split("/")[1] for w in re.findall(r"[a-z0-9]+", q)):
                    fam = " ".join(w.capitalize() for w in n.split("/")[1].split("-"))
                    if not any(h.lower().startswith(fam.lower()) for h in hits):
                        hits.append(fam)
        except Exception:
            pass
        return ("Font cocok:\n" + "\n".join(f"- {h}" for h in hits[:30])) if hits else f"Tidak ada font untuk '{q}'."
    if action == "get":
        fams = a.get("families") or [a.get("family")]
        if isinstance(fams, str):
            fams = [x.strip() for x in fams.split(",")]
        lines = []
        for fam in [f for f in fams if f]:
            fs = font_install(fam)
            lines.append(f"✓ {fam}: {', '.join(f.stem.split('-')[-1] for f in fs)}")
            if a.get("dest") or a.get("project"):
                res_dir = _android_res(ws, str(a["project"])) if a.get("project") else None
                d = (res_dir / "font") if res_dir else safe_join(ws_path(ws), str(a.get("dest")))
                d.mkdir(parents=True, exist_ok=True)
                for f in fs:
                    nm = (re.sub(r"[^a-z0-9]+", "_", f.stem.lower()) + ".ttf") if res_dir else f.name
                    shutil.copy2(f, d / nm)
                lines[-1] += f" → disalin ke /work/{d.resolve().relative_to(ws_path(ws).resolve())}"
        return "\n".join(lines) + "\nLisensi OFL: bebas dipakai & disertakan di aplikasi/website."
    if action == "pairs":
        pairs = a.get("pairs") or []
        if isinstance(pairs, str):
            pairs = json.loads(pairs)
        if not pairs:
            mood = set(re.findall(r"\w+", str(a.get("mood") or a.get("query") or "").lower()))
            ranked = sorted(FONT_PAIRS, key=lambda p: -len(mood & set(p[2].split())))
            pairs = [{"heading": h, "body": b, "note": n} for h, b, n in ranked[:4]]
        pairs = pairs[:4]
        for p in pairs:
            for fam in {p.get("heading"), p.get("body")} - {None}:
                font_install(fam)
        sample = a.get("sample") or {}
        out = icon_job(ws, {"action": "fontpairs", "pairs": pairs, "sample": sample, "out": ".9droid-tmp/pasangan-font.png"}, timeout=120)
        for i, p in enumerate(pairs):
            p["id"] = "ABCD"[i]
        op = {"id": "tipografi-" + secrets.token_hex(3), "title": "Pilih pasangan font", "type": "playground", "language": "",
              "content": json.dumps({"template": "typography", "data": {"pairs": pairs, "sample": sample}}, ensure_ascii=False)}
        return {"text": ("Pasangan font (lembar perbandingan terlampir — lihat!):\n" +
                         "\n".join(f"- {p['id']} · {p['heading']} + {p['body']}" + (f" — {p['note']}" if p.get("note") else "") for p in pairs) +
                         "\nPlayground 'Pilih pasangan font' tampil untuk pengguna (bisa atur ukuran & jarak baris). Tunggu pilihannya, "
                         "lalu brand_kit action=set overrides {\"fonts\":{\"heading\":…,\"body\":…}}."),
                "images": [_img_b64(ws, out["preview"])], "canvas_ops": [op], "chat_images": [(ws, out["preview"], "Pasangan font")]}
    if action == "subset":
        paths = a.get("paths") or [a.get("path") or "brand/fonts"]
        if isinstance(paths, str):
            paths = [paths]
        text = str(a.get("text") or "")
        if a.get("project"):
            base = safe_join(ws_path(ws), str(a["project"]))
            for f in list(base.rglob("strings.xml"))[:20] + list(base.rglob("*.kt"))[:400] + list(base.rglob("*.html"))[:100]:
                try:
                    text += f.read_text(errors="ignore")[:200_000]
                except OSError:
                    pass
        out = icon_job(ws, {"action": "subset", "paths": [str(p).removeprefix("/work/") for p in paths], "text": text[:2_000_000],
                            "web": bool(a.get("web"))}, timeout=300)
        rows = "\n".join(f"- {r['file']}: {r['before'] // 1024} KB → {r['after'] // 1024} KB" + (f" (+ {r['woff2']})" if r.get("woff2") else "") for r in out["files"])
        tb, ta = sum(r["before"] for r in out["files"]), sum(r["after"] for r in out["files"])
        return (f"{len(out['files'])} font dirampingkan: {tb // 1024} KB → {ta // 1024} KB (hemat {100 - ta * 100 // max(1, tb)}%).\n{rows}\n"
                f"Huruf yang dipertahankan: Latin + tanda baca + angka" + (" + semua karakter di proyek" if a.get("project") else "") +
                ". File asli disimpan di /work/.9droid-tmp/font-asli/ bila perlu dikembalikan.")
    return "action: list | search | get | pairs | subset"


# ---- Komponen & template layar Compose sesuai brand
UI_TEMPLATES = Path(__file__).with_name("templates") / "compose"
SCREENS = {"login": "LoginScreen", "onboarding": "OnboardingScreen", "toko": "StoreHomeScreen", "profil": "ProfileScreen",
           "pengaturan": "SettingsScreen", "chat": "ChatScreen"}
BRAND_ICON_SET = {  # nama Kotlin: (lucide, tabler, material)
    "Home": ("house", "home", "home"), "Search": ("search", "search", "search"), "User": ("user", "user", "person"),
    "Settings": ("settings", "settings", "settings"), "Cart": ("shopping-cart", "shopping-cart", "shopping_cart"),
    "Heart": ("heart", "heart", "favorite"), "Bell": ("bell", "bell", "notifications"), "Plus": ("plus", "plus", "add"),
    "Close": ("x", "x", "close"), "Check": ("check", "check", "check"), "ArrowLeft": ("arrow-left", "arrow-left", "arrow_back"),
    "ChevronRight": ("chevron-right", "chevron-right", "chevron_right"), "Send": ("send", "send", "send"),
    "Mail": ("mail", "mail", "mail"), "Lock": ("lock", "lock", "lock"), "Eye": ("eye", "eye", "visibility"),
    "Trash": ("trash-2", "trash", "delete"), "Edit": ("pencil", "pencil", "edit"), "Menu": ("menu", "menu-2", "menu"),
    "Logout": ("log-out", "logout", "logout"), "Image": ("image", "photo", "image"), "Star": ("star", "star", "star"),
    "Chat": ("message-circle", "message-circle", "chat"), "Moon": ("moon", "moon", "dark_mode"),
    "Globe": ("globe", "world", "language"), "Filter": ("sliders-horizontal", "adjustments-horizontal", "tune"),
}


def _android_pkg(res_dir: Path) -> str:
    mod = res_dir.parent.parent.parent  # app/src/main/res → app
    for g in (mod / "build.gradle.kts", mod / "build.gradle"):
        if g.is_file():
            m = re.search(r'namespace\s*=?\s*["\']([\w.]+)["\']', g.read_text(errors="ignore"))
            if m:
                return m.group(1)
    man = res_dir.parent / "AndroidManifest.xml"
    m = re.search(r'package="([\w.]+)"', man.read_text(errors="ignore")) if man.is_file() else None
    if m:
        return m.group(1)
    raise ValueError("Nama paket aplikasi tidak ditemukan (namespace di app/build.gradle.kts)")


def _brand(ws: str) -> dict:
    p = ws_path(ws) / "brand" / "brand.json"
    if not p.is_file():
        raise ValueError("Proyek belum punya brand kit — jalankan brand_kit action=apply dulu (atau action=list untuk pilihan).")
    return json.loads(p.read_text())


def _svg_paths(svg: str):
    """SVG ikon → (viewBox, [pathData], stroke?) untuk ImageVector."""
    import xml.etree.ElementTree as ET
    root = ET.fromstring(re.sub(r"<\?xml[^>]*\?>|<!--.*?-->", "", svg, flags=re.S).strip())
    vb = [float(v) for v in re.split(r"[\s,]+", (root.get("viewBox") or "0 0 24 24").strip())]
    stroke = (root.get("stroke") or "none") != "none" and (root.get("fill") or "") == "none"
    paths = []
    xml, _ = svg_to_vector(svg)
    for m in re.finditer(r'android:pathData="([^"]+)"', xml):
        d = m.group(1)
        if d.replace(" ", "") in ("M0 0h24v24H0z", "M0,0h24v24H0z"):
            continue
        paths.append(d)
    return vb, paths, stroke


def _brand_icons_kt(pkg: str, kit: dict) -> str:
    lib = (kit.get("icons") or {}).get("lib") or "lucide"
    style = (kit.get("icons") or {}).get("style") or ""
    col = {"lucide": 0, "tabler": 1, "material": 2}.get(lib, 0)
    stroke_w = float(kit.get("stroke") or 2)
    lines = []
    for name, refs in BRAND_ICON_SET.items():
        ref = f"{lib}/{('rounded' if style not in ('outlined', 'rounded') else style) if lib == 'material' else ('outline' if lib == 'tabler' else '')}/{refs[col]}".replace("//", "/")
        try:
            _, _, _, p = _icon_path(ref)
        except ValueError:
            _, _, _, p = _icon_path(f"lucide/{BRAND_ICON_SET[name][0]}")
        vb, paths, stroke = _svg_paths(p.read_text())
        args = ", ".join(json.dumps(d) for d in paths)
        lines.append(f"    val {name}: ImageVector by lazy {{ icon({vb[0]:g}f, {vb[1]:g}f, {vb[2]:g}f, {vb[3]:g}f, {str(stroke).lower()}, {args}) }}")
    return f"""package {pkg}.ui.components

// Ikon brand dari pustaka {lib} (garis {stroke_w:g}px) — dibuat 9droid. Warna mengikuti tint Icon().

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

object BrandIcons {{
{chr(10).join(lines)}

    private fun icon(minX: Float, minY: Float, w: Float, h: Float, stroke: Boolean, vararg paths: String): ImageVector =
        ImageVector.Builder(defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = w, viewportHeight = h).apply {{
            addGroup(translationX = -minX, translationY = -minY)
            paths.forEach {{ d ->
                if (stroke) addPath(
                    pathData = addPathNodes(d), stroke = SolidColor(Color.Black), strokeLineWidth = {stroke_w:g}f,
                    strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
                ) else addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black))
            }}
            clearGroup()
        }}.build()
}}
"""




def ui_kit_files(ws: str, project: str, screens: list = None) -> list:
    kit = _brand(ws)
    res_dir = _android_res(ws, project)
    if res_dir is None:
        raise ValueError(f"Folder res Android tidak ditemukan di /work/{project}")
    pkg = _android_pkg(res_dir)
    src_root = res_dir.parent / "java" / Path(*pkg.split("."))
    if not (res_dir.parent / "java").is_dir() and (res_dir.parent / "kotlin").is_dir():
        src_root = res_dir.parent / "kotlin" / Path(*pkg.split("."))
    extras = kit.get("extras") or {}
    border = 2 if "solid" in str(extras.get("border", "")) else 0
    shadow = 4 if extras.get("shadow") else 0
    r_ = kit.get("radius") or {}
    subs = {"__PKG__": pkg, "__NAME__": kit.get("name", "Aplikasi").replace('"', "'"), "__RSM__": str(r_.get("sm", 8)),
            "__RMD__": str(r_.get("md", 12)), "__RLG__": str(r_.get("lg", 20)), "__BORDER__": str(border), "__HARDSHADOW__": str(shadow)}

    def fill(t: str) -> str:
        for k, v in subs.items():
            t = t.replace(k, v)
        return t
    written = []
    comp = src_root / "ui" / "components"
    comp.mkdir(parents=True, exist_ok=True)
    (comp / "BrandComponents.kt").write_text(fill((UI_TEMPLATES / "BrandComponents.kt").read_text()))
    (comp / "BrandIcons.kt").write_text(_brand_icons_kt(pkg, kit))
    written += [comp / "BrandComponents.kt", comp / "BrandIcons.kt"]
    # Tema: Theme.kt dari brand kit dengan paket & R proyek; font disalin ke res/font.
    theme_src = ws_path(ws) / "brand" / "Theme.kt"
    if theme_src.is_file():
        fonts = kit.get("fonts", {})
        (res_dir / "font").mkdir(exist_ok=True)
        for fam in {fonts.get("heading"), fonts.get("body"), fonts.get("mono")} - {None}:
            for f in _font_files(fam):
                dst = res_dir / "font" / (re.sub(r"[^a-z0-9]+", "_", f.stem.lower()) + ".ttf")
                if not dst.exists():
                    shutil.copy2(f, dst)
        th = theme_src.read_text().replace("package com.example.app.ui.theme", f"package {pkg}.ui.theme\n\nimport {pkg}.R", 1)
        (src_root / "ui" / "theme").mkdir(parents=True, exist_ok=True)
        (src_root / "ui" / "theme" / "BrandTheme.kt").write_text(th)
        written.append(src_root / "ui" / "theme" / "BrandTheme.kt")
    for key in screens or []:
        cls = SCREENS.get(key)
        if not cls:
            raise ValueError(f"Template '{key}' tidak ada. Pilihan: {', '.join(SCREENS)}")
        d = src_root / "ui" / "screens" / "template"
        d.mkdir(parents=True, exist_ok=True)
        (d / f"{cls}.kt").write_text(fill((UI_TEMPLATES / "screens" / f"{cls}.kt").read_text()))
        written.append(d / f"{cls}.kt")
    # Versi web: kelas komponen yang memakai tokens.css.
    css = ws_path(ws) / "brand" / "components.css"
    css.write_text(f"""/* Komponen web brand "{kit.get('name')}" — pakai bersama tokens.css. Dibuat 9droid. */
.btn {{ display:inline-flex; align-items:center; gap:8px; padding:12px 20px; border-radius:var(--radius-md); border:{'2px solid var(--text)' if border else '0'};
  background:var(--primary); color:var(--on-primary); font:600 15px var(--font-body); cursor:pointer; {'box-shadow:4px 4px 0 #111;' if shadow else ''} }}
.btn-secondary {{ background:var(--elevated); color:var(--text); }}
.btn-ghost {{ background:transparent; color:var(--primary); border:1px solid var(--border); }}
.card {{ background:var(--surface); color:var(--text); border:{'2px solid var(--text)' if border else '1px solid var(--border)'}; border-radius:var(--radius-lg); padding:16px; {'box-shadow:4px 4px 0 #111;' if shadow else ''} }}
.input {{ width:100%; padding:12px 14px; border-radius:var(--radius-md); border:1.5px solid var(--border); background:var(--surface); color:var(--text); font:15px var(--font-body); }}
.chip {{ display:inline-block; padding:6px 14px; border-radius:99px; border:1px solid var(--border); background:var(--surface); color:var(--text); font:500 13px var(--font-body); }}
.chip.on {{ background:var(--primary); color:var(--on-primary); border-color:var(--primary); }}
h1, h2, h3 {{ font-family:var(--font-heading); color:var(--text); }}
body {{ font-family:var(--font-body); background:var(--background); color:var(--text); }}
""")
    return [str(p.resolve().relative_to(ws_path(ws).resolve())) for p in written] + ["brand/components.css"]


def tool_ui_kit(a):
    ws = ws_name(a.get("workspace", "default"))
    action = str(a.get("action") or "list")
    if action == "list":
        return ("Template layar (action=screens names=[…]): " + ", ".join(f"{k} ({v})" for k, v in SCREENS.items()) +
                "\nKomponen (action=components): BrandButton (Primary/Secondary/Ghost/Danger, ikon, loading), BrandCard, BrandTextField, "
                "BrandChip, BrandTopBar, BrandBottomBar, BrandDialog, BrandListItem, BrandSwitchItem, BrandSectionTitle, BrandAvatar, "
                "BrandEmptyState, BrandDivider + BrandIcons (ikon dari pustaka brand) + BrandTheme.")
    project = str(a.get("project") or "")
    if not project:
        return "project (path proyek Android di workspace) wajib"
    names = a.get("names") or []
    if isinstance(names, str):
        names = [n.strip() for n in names.split(",") if n.strip()]
    if names == ["all"] or names == ["semua"]:
        names = list(SCREENS)
    files = ui_kit_files(ws, project, names if action == "screens" else [])
    return ("File ditulis:\n" + "\n".join(f"- /work/{f}" for f in files) +
            "\nPakai: bungkus setContent dengan BrandTheme { … }; panggil layar template (mis. LoginScreen(onLogin = …)) dari navigasi. "
            "Lalu build_android untuk memastikan semuanya terkompilasi; sesuaikan teks & data contoh.")


# ---- Teks dua bahasa (strings.xml)
def _strings(path: Path) -> dict:
    import xml.etree.ElementTree as ET
    if not path.is_file():
        return {}
    try:
        root = ET.parse(path).getroot()
    except ET.ParseError as e:
        raise ValueError(f"{path.name} rusak: {e}")
    return {e.get("name"): "".join(e.itertext()) for e in root.findall("string") if e.get("name") and e.get("translatable") != "false"}


def _xml_escape_android(s: str) -> str:
    s = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    s = re.sub(r"(?<!\\)'", r"\\'", s)
    s = re.sub(r'(?<!\\)"', r'\\"', s)
    if s.startswith("@") or s.startswith("?"):
        s = "\\" + s
    return s


def tool_i18n(a):
    ws = ws_name(a.get("workspace", "default"))
    action = str(a.get("action") or "scan")
    res_dir = _android_res(ws, str(a.get("project") or ""))
    if res_dir is None:
        return "project (path proyek Android) wajib dan harus berisi app/src/main/res"
    base_lang = str(a.get("base") or "id")
    target = str(a.get("locale") or ("en" if base_lang == "id" else "id"))
    src = _strings(res_dir / "values" / "strings.xml")
    tgt_file = res_dir / f"values-{target}" / "strings.xml"
    tgt = _strings(tgt_file)
    ph = lambda s: sorted(re.findall(r"%(?:\d+\$)?[sdf]|\{\w+\}", s))
    if action == "write":
        entries = a.get("entries") or {}
        if isinstance(entries, str):
            entries = json.loads(entries)
        merged = dict(tgt)
        merged.update({k: str(v) for k, v in entries.items() if k in src})
        tgt_file.parent.mkdir(parents=True, exist_ok=True)
        body = "\n".join(f'    <string name="{k}">{_xml_escape_android(merged[k])}</string>' for k in src if k in merged)
        tgt_file.write_text(f'<?xml version="1.0" encoding="utf-8"?>\n<!-- Terjemahan {target} — dibuat 9droid -->\n<resources>\n{body}\n</resources>\n')
        skipped = [k for k in entries if k not in src]
        action = "check"
        tgt = _strings(tgt_file)
        note = f"{len(entries) - len(skipped)} teks ditulis ke /work/{tgt_file.resolve().relative_to(ws_path(ws).resolve())}." + \
            (f" Dilewati (tidak ada di sumber): {', '.join(skipped[:10])}." if skipped else "") + "\n"
    else:
        note = ""
    missing = [k for k in src if k not in tgt]
    issues = []
    for k, v in src.items():
        if k in tgt:
            if ph(v) != ph(tgt[k]):
                issues.append(f"✗ {k}: placeholder beda ({' '.join(ph(v)) or '-'} vs {' '.join(ph(tgt[k])) or '-'})")
            long_ = len(tgt[k]) > max(12, len(v) * 1.4)
            short_label = re.search(r"(btn|button|tombol|action|tab|label|title|judul|menu|nav)", k, re.I)
            if long_ and (short_label or len(v) <= 20):
                issues.append(f"⚠ {k}: '{tgt[k]}' jauh lebih panjang dari '{v}' — bisa terpotong di tombol/label")
    # Teks yang masih ditulis langsung di kode (belum di strings.xml).
    hard = []
    java = res_dir.parent / "java"
    kt_root = java if java.is_dir() else res_dir.parent / "kotlin"
    if kt_root.is_dir():
        for f in kt_root.rglob("*.kt"):
            try:
                for i, line in enumerate(f.read_text(errors="ignore").splitlines(), 1):
                    for m in re.finditer(r'\bText\(\s*"([^"$]{3,})"', line):
                        hard.append(f"{f.relative_to(kt_root)}:{i} \"{m.group(1)[:50]}\"")
            except OSError:
                pass
    if action == "scan":
        sample = {k: src[k] for k in missing[:80]}
        return (f"{note}Sumber values/strings.xml ({base_lang}): {len(src)} teks · values-{target}: {len(tgt)} teks · belum diterjemahkan: {len(missing)}.\n"
                + (f"Terjemahkan lalu panggil action=write locale={target} entries={{nama: teks}}:\n{json.dumps(sample, ensure_ascii=False, indent=1)}\n" if missing else "")
                + (f"\nTeks yang masih ditulis langsung di kode ({len(hard)}) — pindahkan ke strings.xml + stringResource(R.string.…):\n" + "\n".join(hard[:40]) if hard else "")
                + ("\n\nMasalah:\n" + "\n".join(issues[:40]) if issues else ""))
    return (f"{note}Cek values-{target}: {len(tgt)}/{len(src)} teks diterjemahkan" + (f", {len(missing)} belum: {', '.join(missing[:20])}" if missing else " ✓") +
            ("\n" + "\n".join(issues[:40]) if issues else "\nTidak ada masalah placeholder/panjang.") +
            (f"\n{len(hard)} teks masih tertulis langsung di kode (lihat action=scan)." if hard else ""))


# ---- Pembersih ikon darurat
EMOJI_ICON = {"🔍": "search", "🔎": "search", "⚙": "settings", "🏠": "home", "🏡": "home", "❤": "heart", "♥": "heart", "🛒": "shopping-cart",
              "✕": "x", "×": "x", "✖": "x", "❌": "x", "←": "arrow-left", "⬅": "arrow-left", "→": "arrow-right", "➡": "arrow-right",
              "☰": "menu", "≡": "menu", "➕": "plus", "＋": "plus", "🗑": "trash", "✏": "pencil", "✎": "pencil", "📷": "camera",
              "📞": "phone", "☎": "phone", "✉": "mail", "📧": "mail", "⭐": "star", "★": "star", "☆": "star", "🔔": "bell", "👤": "user",
              "📍": "map-pin", "⏰": "alarm-clock", "🕒": "clock", "📅": "calendar", "🔒": "lock", "🔓": "lock-open", "✓": "check",
              "✔": "check", "⬇": "download", "⬆": "upload", "↻": "refresh-cw", "🔄": "refresh-cw", "📁": "folder", "📄": "file",
              "💬": "message-circle", "📤": "share", "🔗": "link", "👁": "eye", "⚠": "triangle-alert", "ℹ": "info", "❓": "circle-help",
              "🌙": "moon", "☀": "sun", "🎤": "mic", "🔊": "volume-2", "▶": "play", "⏸": "pause", "⏹": "square"}


def tool_icon_audit(a):
    ws = ws_name(a.get("workspace", "default"))
    base = safe_join(ws_path(ws), str(a.get("path") or a.get("project") or "."))
    rx = re.compile("(" + "|".join(re.escape(k) for k in sorted(EMOJI_ICON, key=len, reverse=True)) + ")️?")
    ui_ctx = re.compile(r'(Text\(|Icon|Button|label\s*=|title\s*=|<button|<span|<a |<i |content:|innerHTML|textContent|placeholder)')
    found, libs = [], set()
    for f in list(base.rglob("*.kt"))[:2000] + list(base.rglob("*.html"))[:500] + list(base.rglob("*.jsx"))[:500] + list(base.rglob("*.tsx"))[:500] + list(base.rglob("*.vue"))[:300]:
        if any(p in ("build", "node_modules", ".gradle", "dist", ".git") for p in f.parts):
            continue
        try:
            lines = f.read_text(errors="ignore").splitlines()
        except OSError:
            continue
        for i, line in enumerate(lines, 1):
            if "Icons.Default." in line or "Icons.Filled." in line or "Icons.Outlined." in line or "Icons.Rounded." in line:
                libs.add("material-icons (androidx)")
            if "BrandIcons." in line:
                libs.add("BrandIcons")
            if re.search(r"lucide|tabler", line, re.I):
                libs.add("lucide/tabler (web)")
            if not ui_ctx.search(line):
                continue
            for m in rx.finditer(line):
                found.append((str(f.relative_to(base)), i, m.group(1), EMOJI_ICON[m.group(1)], line.strip()[:90]))
    kit = load_json(ws_path(ws) / "brand" / "brand.json", {}) if (ws_path(ws) / "brand" / "brand.json").is_file() else {}
    lib = (kit.get("icons") or {}).get("lib") or "lucide"
    if not found:
        return f"Tidak ada emoji/simbol yang dipakai sebagai ikon UI. Pustaka ikon yang terlihat: {', '.join(sorted(libs)) or '-'}."
    by_icon = {}
    for _, _, _, ic, _ in found:
        by_icon[ic] = by_icon.get(ic, 0) + 1
    rows = "\n".join(f"- {fn}:{ln}  '{ch}' → {lib}/{ic}   | {src}" for fn, ln, ch, ic, src in found[:80])
    mixed = " ⚠ Proyek mencampur beberapa pustaka ikon — seragamkan." if len(libs - {"BrandIcons"}) > 1 else ""
    return (f"{len(found)} emoji/simbol dipakai sebagai ikon UI (pustaka brand: {lib}).{mixed}\n{rows}\n\n"
            f"Perbaiki: ambil ikonnya dengan ui_icon action=get icons=[{', '.join(f'{lib}/{k}' for k in list(by_icon)[:12])}] "
            f"format=vector (Android) atau svg (web) — atau pakai BrandIcons bila ui_kit sudah dipasang — lalu ganti di kode. "
            f"Emoji di dalam teks percakapan/konten (bukan tombol/ikon) boleh dibiarkan.")


# ---------------------------------------------------------------------------
# AI lokal (CPU) lewat worker terpisah di venv /opt/9runner-ai: pencarian makna, OCR, hapus latar, pembersih
# rekaman, pembuat gambar gratis (SD-Turbo), dan Hugging Face.
# ---------------------------------------------------------------------------
AI_VENV = Path(os.environ.get("RUNNER_AI_VENV", "/opt/9runner-ai"))
AI_PY = AI_VENV / "bin" / "python"
AI_PORT = int(os.environ.get("RUNNER_AI_PORT", "8792"))
AI_MODELS = DATA / "models"
INDEX_DIR = DATA / "index"
_ai_lock = threading.Lock()
_ai_proc = None


def ai_available() -> bool:
    return AI_PY.exists() and (APP_DIR / "bin" / "ai_worker.py").exists()


def _ai_health(timeout=2):
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{AI_PORT}/health", timeout=timeout) as r:
            return json.loads(r.read().decode())
    except Exception:
        return None


def _ai_ensure():
    global _ai_proc
    with _ai_lock:
        if _ai_health():
            return
        if not ai_available():
            raise RuntimeError("Fitur AI lokal belum terpasang di VPS — jalankan: 9runner update")
        env = dict(os.environ, HF_HOME=str(AI_MODELS / "hf"), U2NET_HOME=str(AI_MODELS / "rembg"),
                   HF_HUB_DISABLE_TELEMETRY="1", TOKENIZERS_PARALLELISM="false", PYTHONUNBUFFERED="1")
        env["XDG_CACHE_HOME"] = str(AI_MODELS / "cache")
        (DATA / "logs").mkdir(parents=True, exist_ok=True)
        log = open(DATA / "logs" / "ai-worker.log", "ab")
        _ai_proc = subprocess.Popen([str(AI_PY), str(APP_DIR / "bin" / "ai_worker.py"), "--port", str(AI_PORT)],
                                    stdout=log, stderr=log, env=env, start_new_session=True)
        for _ in range(120):
            time.sleep(0.5)
            if _ai_health():
                return
            if _ai_proc.poll() is not None:
                break
        raise RuntimeError(f"Worker AI gagal menyala — lihat {DATA}/logs/ai-worker.log")


def ai_call(task: str, args: dict, timeout: int = 1800) -> dict:
    _ai_ensure()
    req = urllib.request.Request(f"http://127.0.0.1:{AI_PORT}/run", data=json.dumps({"task": task, "args": args}).encode(),
                                 headers={"Content-Type": "application/json"}, method="POST")
    with urllib.request.urlopen(req, timeout=timeout) as r:
        res = json.loads(r.read().decode())
    if res.get("error"):
        raise RuntimeError(res["error"])
    return res


def ai_status() -> dict:
    h = _ai_health() if ai_available() else None
    return {"installed": ai_available(), "running": bool(h), "features": (h or {}).get("features"),
            "loaded": (h or {}).get("loaded"), "ocr": bool(shutil.which("tesseract"))}


def _ai_path(ws: str, p: str) -> Path:
    p = str(p or "").strip()
    if not p:
        raise ValueError("path wajib")
    if p.startswith("/uploads/"):
        return safe_join(UPLOAD_DIR, p[len("/uploads/"):])
    return safe_join(ws_path(ws), p[len("/work/"):] if p.startswith("/work/") else p.lstrip("/"))


def _rel(ws: str, hp: Path) -> str:
    return str(hp.relative_to(ws_path(ws)))


def tool_semantic_search(a):
    ws = ws_name(a.get("workspace"))
    sub = str(a.get("path") or ".").strip() or "."
    whole = sub in (".", "/work", "/work/")
    root = ws_path(ws) if whole else _ai_path(ws, sub)
    query = str(a.get("query") or "").strip()
    if not query:
        raise ValueError("query wajib — jelaskan apa yang dicari dengan kalimat biasa")
    key = index_key(ws) if whole else index_key(ws, sub)
    t0 = time.time()
    res = ai_call("search", {"root": str(root), "index": str(INDEX_DIR / f"{key}.pkl"), "query": query, "top_k": a.get("top_k") or 8})
    hits = res.get("hits") or []
    head = (f"{len(hits)} bagian paling relevan dari {res.get('indexed_files')} file"
            + (f" ({res.get('new_files')} file baru diindeks, {time.time() - t0:.0f} dtk)" if res.get("new_files") else "") + ":")
    body = "\n\n".join(f"/work/{(sub.strip('/') + '/') if sub not in ('.', '') else ''}{h['path']}:{h['start']}-{h['end']} "
                       f"(skor {h['score']})\n{h['snippet']}" for h in hits)
    return head + "\n\n" + (body or "Tidak ada yang cocok.") + "\n\nBaca file lengkapnya dengan read_file bila perlu."


def tool_ocr(a):
    ws = ws_name(a.get("workspace"))
    src = _ai_path(ws, a.get("path"))
    if not src.is_file():
        raise ValueError(f"File tidak ada: {a.get('path')}")
    exe = shutil.which("tesseract")
    if not exe:
        raise RuntimeError("Tesseract belum terpasang di VPS — jalankan: 9runner update")
    lang = re.sub(r"[^a-z+_]", "", str(a.get("lang") or "ind+eng"))
    pages = [src]
    tmpdir = None
    if src.suffix.lower() == ".pdf":
        tmpdir = Path(tempfile.mkdtemp(prefix="ocr-"))
        last = str(min(30, int(a.get("max_pages") or 10)))
        subprocess.run(["pdftoppm", "-r", "200", "-png", "-l", last, str(src), str(tmpdir / "p")], check=True, timeout=600)
        pages = sorted(tmpdir.glob("p*.png"))
    out = []
    try:
        for i, pg in enumerate(pages, 1):
            r = subprocess.run([exe, str(pg), "stdout", "-l", lang, "--psm", str(int(a.get("psm") or 3))],
                               capture_output=True, text=True, timeout=300)
            text = r.stdout.strip()
            out.append(f"--- halaman {i} ---\n{text}" if len(pages) > 1 else text)
    finally:
        if tmpdir:
            shutil.rmtree(tmpdir, ignore_errors=True)
    text = "\n\n".join(out).strip()
    if a.get("save", True) and text:
        dst = src.with_suffix(".ocr.txt") if str(src).startswith(str(ws_path(ws))) else ws_path(ws) / f"{src.stem}.ocr.txt"
        dst.write_text(text)
        note = f"\n\n(Teks lengkap disimpan di /work/{_rel(ws, dst)})"
    else:
        note = ""
    return (text[:20000] or "(Tidak ada teks terbaca — coba gambar yang lebih tajam/lebih besar.)") + note


def tool_image_tools(a):
    ws = ws_name(a.get("workspace"))
    action = str(a.get("action") or "remove_bg")
    if action != "remove_bg":
        raise ValueError("action yang tersedia: remove_bg")
    src = _ai_path(ws, a.get("path"))
    if not src.is_file():
        raise ValueError(f"File tidak ada: {a.get('path')}")
    dst = _ai_path(ws, a["output"]) if a.get("output") else (src.with_name(src.stem + "-nobg.png")
                                                              if str(src).startswith(str(ws_path(ws))) else ws_path(ws) / f"{src.stem}-nobg.png")
    res = ai_call("remove_bg", {"input": str(src), "output": str(dst), "model": a.get("model")})
    rel = _rel(ws, dst)
    return {"text": f"Latar dihapus ({res.get('model')}, {res['size'][0]}×{res['size'][1]} PNG transparan): /work/{rel} · {file_link(ws, rel)}",
            "chat_images": [(ws, rel, "tanpa latar")]}


def tool_clean_audio(a):
    ws = ws_name(a.get("workspace"))
    src = _ai_path(ws, a.get("path"))
    if not src.is_file():
        raise ValueError(f"File tidak ada: {a.get('path')}")
    dst = _ai_path(ws, a["output"]) if a.get("output") else (src.with_name(src.stem + "-bersih.wav")
                                                              if str(src).startswith(str(ws_path(ws))) else ws_path(ws) / f"{src.stem}-bersih.wav")
    res = ai_call("denoise", {"input": str(src), "output": str(dst)})
    rel = _rel(ws, dst)
    return {"text": f"Rekaman dibersihkan ({res.get('engine')}, {res.get('seconds')} dtk): /work/{rel} · {file_link(ws, rel)}",
            "chat_audio": [(ws, rel, dst.name)]}


def tool_local_image(a):
    ws = ws_name(a.get("workspace") or "gambar")
    prompt = str(a.get("prompt") or "").strip()
    if not prompt:
        raise ValueError("prompt wajib (bahasa Inggris memberi hasil terbaik)")
    rel = f"_images/{time.strftime('%Y%m%d-%H%M%S')}-{secrets.token_hex(2)}.png"
    dst = ws_path(ws) / rel
    res = ai_call("txt2img", {"prompt": prompt, "output": str(dst), "model": a.get("model") or "sd-turbo",
                              "width": a.get("width"), "height": a.get("height"), "steps": a.get("steps"), "seed": a.get("seed")})
    return {"text": (f"Gambar dibuat di VPS ({res['model']} · {res.get('engine') or '-'}, {res['size'][0]}×{res['size'][1]}, {res['steps']} langkah, "
                     f"{res['seconds']} dtk, seed {res['seed']}): /work/{rel} · {file_link(ws, rel)}"),
            "chat_images": [(ws, rel, prompt[:80])]}


HF_API = "https://huggingface.co/api"


def _hf_get(path: str):
    headers = {"User-Agent": "9droid-runner"}
    if os.environ.get("HF_TOKEN"):
        headers["Authorization"] = "Bearer " + os.environ["HF_TOKEN"]
    with urllib.request.urlopen(urllib.request.Request(HF_API + path, headers=headers), timeout=30) as r:
        return json.loads(r.read().decode())


def _fmt_bytes(n: float) -> str:
    for unit in ("B", "KB", "MB", "GB"):
        if n < 1024:
            return f"{n:.0f} {unit}"
        n /= 1024
    return f"{n:.1f} TB"


def tool_huggingface(a):
    action = str(a.get("action") or "search_models")
    ws = ws_name(a.get("workspace") or "hf")
    q = urllib.parse.quote(str(a.get("query") or ""))
    lim = max(1, min(20, int(a.get("limit") or 8)))
    if action == "search_models":
        f = f"&pipeline_tag={urllib.parse.quote(str(a['task']))}" if a.get("task") else ""
        rows = _hf_get(f"/models?search={q}{f}&sort=downloads&direction=-1&limit={lim}")
        return "Model (urut unduhan):\n" + "\n".join(
            f"- {m['id']} · {m.get('pipeline_tag') or '-'} · {m.get('downloads', 0):,} unduhan · {m.get('likes', 0)} suka"
            for m in rows) if rows else "Tidak ada model yang cocok."
    if action == "search_spaces":
        rows = _hf_get(f"/spaces?search={q}&sort=likes&direction=-1&limit={lim}&full=true")
        return "Space (urut suka):\n" + "\n".join(
            f"- {s['id']} · {s.get('sdk') or '-'} · {s.get('likes', 0)} suka" + (" · berjalan" if (s.get("runtime") or {}).get("stage") == "RUNNING" else "")
            for s in rows) if rows else "Tidak ada Space yang cocok."
    repo = str(a.get("repo") or a.get("space") or "").strip()
    if not re.fullmatch(r"[\w.-]+/[\w.-]+", repo):
        raise ValueError("repo/space harus berbentuk pemilik/nama, mis. intfloat/multilingual-e5-small")
    if action == "model_info":
        m = _hf_get(f"/models/{repo}?blobs=true")
        files = [x for x in m.get("siblings") or [] if x.get("size")]
        weights = [x for x in files if re.search(r"\.(safetensors|bin|onnx|gguf|pt|ckpt)$", x["rfilename"])]
        gguf = sorted((x for x in weights if x["rfilename"].endswith(".gguf")), key=lambda x: x["size"])
        # Repo sering berisi beberapa format sekaligus (safetensors + bin + onnx): cukup hitung satu format.
        total = 0
        for ext in (".safetensors", ".bin", ".onnx", ".pt", ".ckpt"):
            fmt = [x for x in weights if x["rfilename"].endswith(ext) and "/" not in x["rfilename"].replace("onnx/", "", 1)]
            if fmt:
                total = sum(x["size"] for x in fmt)
                break
        need = gguf[0]["size"] if gguf else total
        params = (m.get("safetensors") or {}).get("total")
        card = m.get("cardData") or {}
        langs = card.get("language") or []
        mem_gb = round((meminfo().get("MemTotal") or 0) / 1024**3)
        fit = ("muat & cepat" if need < 2e9 else "muat, agak lambat di CPU" if need < 8e9 else
               "muat tapi lambat (tanpa GPU)" if need < (mem_gb or 31) * 0.6e9 else "terlalu besar untuk VPS ini")
        return "\n".join([
            f"{repo}", f"Tugas: {m.get('pipeline_tag') or '-'} · library: {m.get('library_name') or '-'}",
            f"Lisensi: {card.get('license') or '-'} · unduhan: {m.get('downloads', 0):,} · suka: {m.get('likes', 0)}",
            f"Parameter: {params:,}" if params else "Parameter: -",
            f"Bobot: {_fmt_bytes(total)}" + (f" (GGUF terkecil {gguf[0]['rfilename']}: {_fmt_bytes(gguf[0]['size'])})" if gguf else ""),
            f"Bahasa: {', '.join(langs[:15]) if isinstance(langs, list) else langs}",
            f"Perkiraan di VPS ini (CPU, RAM {mem_gb or '?'} GB, tanpa GPU): {fit}",
            "Gated (perlu setuju lisensi/token HF): ya" if m.get("gated") else "",
        ]).strip()
    if action == "download":
        m = _hf_get(f"/models/{repo}?blobs=true")
        pats = a.get("patterns") if isinstance(a.get("patterns"), list) else None
        size = sum(x.get("size") or 0 for x in m.get("siblings") or []
                   if not pats or any(fnmatch.fnmatch(x["rfilename"], p) for p in pats))
        if size > 15e9:
            raise ValueError(f"Terlalu besar ({_fmt_bytes(size)}). Batasi dengan patterns, mis. ['*Q4_K_M*.gguf'].")
        res = ai_call("hf_download", {"repo": repo, "dest": str(AI_MODELS / "hf-local" / repo.replace("/", "__")), "patterns": pats})
        return f"Diunduh {_fmt_bytes(res['bytes'])} (hanya bobot & konfigurasi, tanpa kode) ke {res['path']}"
    if action == "space_api":
        api = ai_call("space_api", {"space": repo}, timeout=120)["api"]
        return "API Space " + repo + ":\n" + json.dumps(api, ensure_ascii=False)[:6000]
    if action == "space_run":
        args = a.get("args") if isinstance(a.get("args"), list) else []
        conv = [{"file": str(_ai_path(ws, x["file"]))} if isinstance(x, dict) and set(x) == {"file"} else x for x in args]
        out_dir = ws_path(ws) / "_hf"
        res = ai_call("space_run", {"space": repo, "api_name": a.get("api_name") or "/predict", "args": conv, "outdir": str(out_dir)}, timeout=900)
        files = [_rel(ws, Path(f)) for f in res.get("files") or []]
        imgs = [(ws, f, repo) for f in files if re.search(r"\.(png|jpe?g|webp|gif)$", f, re.I)]
        auds = [(ws, f, Path(f).name) for f in files if re.search(r"\.(wav|mp3|ogg|flac|m4a)$", f, re.I)]
        txt = json.dumps(res.get("result"), ensure_ascii=False)[:4000]
        for ws_, f in [(ws, f) for f in files]:
            txt = txt.replace(str(ws_path(ws_) / f), f"/work/{f}")
        return {"text": f"Hasil Space {repo}: {txt}" + "".join(f"\n· /work/{f} · {file_link(ws, f)}" for f in files),
                "chat_images": imgs, "chat_audio": auds}
    raise ValueError("action: search_models, search_spaces, model_info, download, space_api, space_run")


CHATLOG_DIR = DATA / "chatlog"
_index_timers: dict = {}


def index_key(ws: str, sub: str = ".") -> str:
    return re.sub(r"[^a-z0-9_-]+", "_", f"{ws}__{sub}".lower())[:120]


def index_soon(ws: str, root: Path = None, delay: float = 20):
    """Perbarui indeks pencarian makna di latar (sekali setelah rentetan perubahan), supaya pencarian langsung siap."""
    if not ai_available():
        return
    old = _index_timers.pop(ws, None)
    if old:
        old.cancel()

    def go():
        try:
            ai_call("search", {"root": str(root or ws_path(ws)), "index": str(INDEX_DIR / f"{index_key(ws)}.pkl"), "query": ""}, timeout=1800)
        except Exception as e:
            print(f"Indeks latar {ws} gagal: {e}", flush=True)
    t = threading.Timer(delay, go)
    t.daemon = True
    _index_timers[ws] = t
    t.start()


def tool_search_past_chats(a):
    q = str(a.get("query") or "").strip()
    if not q:
        raise ValueError("query wajib")
    if not CHATLOG_DIR.exists():
        return "Belum ada riwayat chat mode VPS yang tersimpan."
    if ai_available():
        res = ai_call("search", {"root": str(CHATLOG_DIR), "index": str(INDEX_DIR / f"{index_key('_chatlog')}.pkl"), "query": q,
                                 "top_k": a.get("top_k") or 6})
        hits = res.get("hits") or []
        return ("Potongan chat lama paling relevan (berdasarkan makna):\\n\\n" + "\\n\\n".join(
            f"[sesi {h['path'][:-3]} · skor {h['score']}]\\n{h['snippet']}" for h in hits)) if hits else "Tidak ada chat lama yang cocok."
    words = [w for w in re.findall(r"\w{3,}", q.lower())]
    rows = []
    for f in CHATLOG_DIR.glob("*.md"):
        for block in f.read_text(errors="ignore").split("\\n## "):
            sc = sum(block.lower().count(w) for w in words)
            if sc:
                rows.append((sc, f.stem, block[:900]))
    rows.sort(key=lambda r: -r[0])
    return "\\n\\n".join(f"[sesi {r[1]}]\\n{r[2]}" for r in rows[:6]) or "Tidak ada chat lama yang cocok."


PAST_DEF = {"name": "search_past_chats", "description": (
    "Cari percakapan lama (mode VPS) berdasarkan MAKNA — mis. 'waktu kita bahas login aplikasi kasir'. Pakai bila pengguna "
    "merujuk obrolan sebelumnya yang tidak ada di konteks."),
    "inputSchema": {"type": "object", "properties": {"query": {"type": "string"}, "top_k": {"type": "integer"}}, "required": ["query"]}}


def share_page(title: str, html: str) -> str:
    name = "share-" + secrets.token_hex(6)
    d = PREVIEW_DIR / name
    d.mkdir(parents=True, exist_ok=True)
    (d / "index.html").write_text(html)
    (d / ".share").write_text(json.dumps({"title": title[:200], "at": time.time()}))
    return f"https://{name}.{SITES_DOMAIN}/" if SITES_DOMAIN else f"{public_url()}/p/{name}/"


EVAL_FILE = DATA / "eval.json"
EVAL_TASKS = [
    {"id": "hitung", "prompt": "Berapa 17 × 23 + 9? Jawab angkanya saja.", "check": ("text", r"\b400\b")},
    {"id": "file", "prompt": "Buat file hello.py yang mencetak tepat: Halo 9droid", "check": ("file", "hello.py", r"Halo 9droid")},
    {"id": "web", "prompt": "Buat index.html sederhana berjudul Toko Kue berisi 3 produk kue dengan harga.",
     "check": ("file", "index.html", r"(?is)<title>[^<]*Toko Kue")},
    {"id": "perbaiki", "prompt": "Fungsi tambah di calc.py salah hasilnya. Perbaiki.", "setup": {"calc.py": "def tambah(a, b):\n    return a - b\n"},
     "check": ("file", "calc.py", r"a\s*\+\s*b")},
    {"id": "json", "prompt": "Buat data.json berisi array 3 kota di Indonesia, tiap item punya field nama dan provinsi.",
     "check": ("json", "data.json", 3)},
    {"id": "tanya", "prompt": "Buatkan aplikasi.", "check": ("ask",)},
]


def run_eval(data: dict):
    state = {"status": "running", "started": time.time(), "results": []}
    save_json(EVAL_FILE, state)
    for t in EVAL_TASKS:
        ws = f"_eval-{t['id']}"
        shutil.rmtree(WS_DIR / ws, ignore_errors=True)
        base = ws_path(ws)
        for fn, body in (t.get("setup") or {}).items():
            (base / fn).write_text(body)
        res = {"id": t["id"], "prompt": t["prompt"], "ok": False}
        t0 = time.time()
        try:
            run = start_chat_run(dict(data, input=t["prompt"], workspace=ws, session_id=f"eval-{t['id']}-{int(t0)}",
                                      history=[], approval_mode="full", verify=t["id"] not in ("hitung", "tanya")))
            run["_eval"] = True
            while run.get("status") in ("running", "waiting_approval") and time.time() - t0 < 360:
                time.sleep(2)
            kind = t["check"][0]
            if kind == "ask":
                res["ok"] = run.get("status") == "waiting_input"
                if run.get("status") == "waiting_input":
                    run["_cancel"] = True
            elif kind == "text":
                res["ok"] = bool(re.search(t["check"][1], run.get("text") or ""))
            elif kind == "file":
                f = base / t["check"][1]
                res["ok"] = f.exists() and bool(re.search(t["check"][2], f.read_text(errors="ignore")))
            elif kind == "json":
                f = base / t["check"][1]
                try:
                    arr = json.loads(f.read_text())
                    res["ok"] = isinstance(arr, list) and len(arr) == t["check"][2] and all("nama" in x and "provinsi" in x for x in arr)
                except Exception:
                    res["ok"] = False
            res["status"] = run.get("status")
            res["steps"] = len(run.get("steps") or [])
            res["tokens"] = (run.get("usage") or {}).get("total_tokens")
            if not res["ok"]:
                res["detail"] = str(run.get("error") or run.get("text") or "")[:300]
        except Exception as e:
            res["detail"] = str(e)[:300]
        res["seconds"] = round(time.time() - t0)
        state["results"].append(res)
        save_json(EVAL_FILE, state)
        shutil.rmtree(WS_DIR / ws, ignore_errors=True)
    state["status"] = "done"
    state["score"] = sum(1 for r in state["results"] if r["ok"])
    state["total"] = len(EVAL_TASKS)
    state["finished"] = time.time()
    save_json(EVAL_FILE, state)


def tool_browse(a):
    if LITE:
        raise RuntimeError(LITE_MSG)
    ws = ws_name(a.get("workspace"))
    url = str(a.get("url") or "").strip()
    local = None
    if not re.match(r"^https?://", url):
        # File lokal di workspace: dibuka langsung di container, tidak perlu publish_preview.
        rel = url[len("file://"):] if url.startswith("file://") else url
        try:
            local = safe_join(ws_path(ws), rel)
        except ValueError:
            local = None
        if local is None or not (local.is_file() or (local / "index.html").is_file()):
            raise ValueError("url harus http(s)://… atau path file/folder di workspace (mis. /work/situs/index.html)")
        url = "/work/" + str(local.resolve().relative_to(ws_path(ws).resolve())) if not NO_DOCKER else str(local)
    args = {
        "url": url, "device": a.get("device") or "mobile", "wait_ms": a.get("wait_ms") or 1200,
        "full_page": bool(a.get("full_page")), "steps": a.get("steps") or [],
        "screenshot": a.get("screenshot", True) is not False, "out_dir": "/work/_shots",
    }
    res = exec_json(ws, ["python3", "/opt/9r-bin/browse.py", json.dumps(args)], timeout=150)
    lines = [f"Judul: {res.get('title', '')}", f"URL akhir: {res.get('final_url', url)}"]
    if res.get("steps"):
        lines.append("Langkah: " + "; ".join(res["steps"]))
    if res.get("elements"):
        lines.append("Elemen interaktif: " + " | ".join(res["elements"][:60]))
    if res.get("console_errors"):
        lines.append("Error console: " + " | ".join(res["console_errors"][:8]))
    images = []
    if res.get("screenshot"):
        rel = res["screenshot"][len("/work/"):]
        lines.append(f"Screenshot ({args['device']}): {file_link(ws, rel)}")
        prev = host_path(ws, res.get("preview", ""))
        if prev.is_file():
            images.append({"mime": "image/jpeg", "data": base64.b64encode(prev.read_bytes()).decode()})
    lines.append("\n--- teks halaman ---\n" + clip(res.get("text", ""), 8000))
    return {"text": "\n".join(lines), "images": images}


def tool_transcribe(a):
    ws = ws_name(a.get("workspace"))
    path = str(a.get("path") or "").strip()
    if not path:
        raise ValueError("path wajib (file audio/video di /work atau /uploads)")
    if not path.startswith("/"):
        path = "/work/" + path
    args = {"path": path, "model": a.get("model") or "small", "language": a.get("language") or None}
    res = exec_json(ws, ["python3", "/opt/9r-bin/transcribe.py", json.dumps(args)], timeout=1800)
    out = [f"Bahasa: {res.get('language')} · durasi {res.get('duration')} dtk"]
    for key in ("txt", "srt"):
        hp = host_path(ws, res[key])
        if hp.is_file() and res[key].startswith("/work/"):
            out.append(f"{key.upper()}: {file_link(ws, res[key][len('/work/'):])}")
        elif res[key].startswith("/uploads/"):
            out.append(f"{key.upper()}: {file_link('_uploads', res[key][len('/uploads/'):])}")
    out.append("\n" + clip(res.get("text", ""), 12000))
    return "\n".join(out)


# ---- Layanan (backend yang selalu hidup) -----------------------------------

SERVICES_FILE = DATA / "services.json"
DB_FILE = DATA / "databases.json"


def load_json(path: Path, default):
    try:
        return json.loads(path.read_text())
    except (OSError, ValueError):
        return default


def save_json(path: Path, data) -> None:
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(data, ensure_ascii=False, indent=1))
    os.chmod(tmp, 0o600)
    tmp.replace(path)


def svc_status(name: str) -> str:
    if NO_DOCKER:
        return "unknown"
    r = docker("inspect", "-f", "{{.State.Status}}", f"9s-{name}")
    return r.stdout.strip() if r.returncode == 0 else "tidak ada"


_ip_cache: dict = {}


def container_ip(cname: str) -> str:
    hit = _ip_cache.get(cname)
    if hit and time.time() - hit[1] < 30:
        return hit[0]
    r = docker("inspect", "-f", '{{(index .NetworkSettings.Networks "%s").IPAddress}}' % NETWORK, cname)
    ip = r.stdout.strip() if r.returncode == 0 else ""
    _ip_cache[cname] = (ip, time.time())
    return ip


def tool_service(a):
    action = str(a.get("action") or "list").lower()
    services = load_json(SERVICES_FILE, {})
    name = ws_name(a.get("name")) if a.get("name") else ""
    if action == "list":
        if not services:
            return "Belum ada layanan."
        return "\n".join(f"- {n}: {svc_status(n)} · {public_url()}/s/{n}/ · port {c['port']} · `{c['command']}`"
                         for n, c in services.items())
    if not name:
        raise ValueError("name wajib")
    cname = f"9s-{name}"
    if action == "deploy":
        ws = ws_name(a.get("workspace") or name)
        workdir = "/work/" + str(a.get("path") or ".").strip("/").removeprefix("work/")
        command = str(a.get("command") or "").strip()
        if not command:
            raise ValueError("command wajib, mis. 'npm ci && node server.js' atau 'pip install -r requirements.txt && python app.py'")
        port = int(a.get("port") or 3000)
        env = a.get("env") or {}
        ensure_network()
        docker("rm", "-f", cname)
        cmd = ["run", "-d", "--name", cname, "--network", NETWORK, "--restart", "unless-stopped",
               "--label", "9runner.service=1", "--cpus", "2", "--memory", "2g",
               "-v", f"{ws_path(ws)}:/work", "-v", f"{UPLOAD_DIR}:/uploads",
               "-v", f"{DATA / 'cache' / 'npm'}:/root/.npm", "-v", f"{DATA / 'cache' / 'pip'}:/root/.cache/pip",
               "-w", workdir, "-e", f"PORT={port}", "-e", f"BASE_PATH=/s/{name}", "-e", f"TZ={RUNNER_TZ}",
               "-e", f"PUBLIC_URL={public_url()}/s/{name}"]
        for k, v in (env.items() if isinstance(env, dict) else []):
            cmd += ["-e", f"{k}={v}"]
        cmd += [IMAGE, "bash", "-lc", command]
        r = docker(*cmd)
        if r.returncode != 0:
            raise RuntimeError(r.stderr.strip())
        services[name] = {"workspace": ws, "path": workdir, "command": command, "port": port, "created": time.time()}
        save_json(SERVICES_FILE, services)
        _ip_cache.pop(cname, None)
        time.sleep(6)
        logs = docker("logs", "--tail", "40", cname).stdout + docker("logs", "--tail", "40", cname).stderr
        return (f"Layanan '{name}' berjalan ({svc_status(name)}).\nURL publik: {public_url()}/s/{name}/\n"
                + (f"Domain sendiri: https://{name}.{SITES_DOMAIN}/\n" if SITES_DOMAIN else "") +
                f"Aplikasi harus mendengarkan di 0.0.0.0:$PORT ({port}). Prefix URL /s/{name} dibuang sebelum diteruskan.\n"
                f"Menyala lagi otomatis setelah VPS restart.\n\n--- log awal ---\n{clip(logs.strip(), 4000)}")
    if name not in services:
        raise ValueError(f"Layanan '{name}' tidak ada")
    if action == "logs":
        r = docker("logs", "--tail", str(int(a.get("lines") or 120)), cname)
        return clip((r.stdout + r.stderr).strip() or "(log kosong)")
    if action == "restart":
        docker("restart", cname)
        _ip_cache.pop(cname, None)
        return f"Layanan '{name}' di-restart ({svc_status(name)})."
    if action in ("stop", "delete"):
        docker("rm", "-f", cname)
        services.pop(name, None)
        save_json(SERVICES_FILE, services)
        return f"Layanan '{name}' dihentikan & dihapus (file di workspace tetap)."
    raise ValueError("action: deploy, list, logs, restart, stop")


def tool_database(a):
    action = str(a.get("action") or "list").lower()
    dbs = load_json(DB_FILE, {})
    if action == "list":
        if not dbs:
            return "Belum ada database."
        return "\n".join(f"- {n}: {db_status(n)} · DATABASE_URL={c['url']}" for n, c in dbs.items())
    name = ws_name(a.get("name") or "app")
    cname = f"9db-{name}"
    if action == "create":
        if name in dbs and db_status(name) == "running":
            return f"Database '{name}' sudah ada.\nDATABASE_URL={dbs[name]['url']}"
        pw = dbs.get(name, {}).get("password") or secrets.token_hex(12)
        ensure_network()
        (DATA / "db" / name).mkdir(parents=True, exist_ok=True)
        docker("rm", "-f", cname)
        r = docker("run", "-d", "--name", cname, "--network", NETWORK, "--restart", "unless-stopped",
                   "--label", "9runner.db=1", "--memory", "1g",
                   "-e", "POSTGRES_USER=app", "-e", f"POSTGRES_PASSWORD={pw}", "-e", "POSTGRES_DB=app",
                   "-v", f"{DATA / 'db' / name}:/var/lib/postgresql/data", "postgres:16-alpine", timeout=600)
        if r.returncode != 0:
            raise RuntimeError(r.stderr.strip())
        url = f"postgresql://app:{pw}@{cname}:5432/app"
        dbs[name] = {"password": pw, "url": url, "created": time.time()}
        save_json(DB_FILE, dbs)
        return (f"Database PostgreSQL '{name}' siap.\nDATABASE_URL={url}\n"
                "Bisa diakses dari workspace & layanan runner (jaringan internal, tidak terbuka ke internet). "
                "Data tersimpan permanen di VPS.")
    if name not in dbs:
        raise ValueError(f"Database '{name}' tidak ada")
    if action == "url":
        return f"DATABASE_URL={dbs[name]['url']}"
    if action == "delete":
        if not a.get("confirm"):
            return "Menghapus database akan MENGHAPUS SEMUA DATANYA. Panggil lagi dengan confirm=true bila pengguna sudah setuju."
        docker("rm", "-f", cname)
        shutil.rmtree(DATA / "db" / name, ignore_errors=True)
        dbs.pop(name, None)
        save_json(DB_FILE, dbs)
        return f"Database '{name}' dihapus."
    raise ValueError("action: create, list, url, delete")


def db_status(name: str) -> str:
    if NO_DOCKER:
        return "unknown"
    r = docker("inspect", "-f", "{{.State.Status}}", f"9db-{name}")
    return r.stdout.strip() if r.returncode == 0 else "tidak ada"


# ---- Jadwal -----------------------------------------------------------------

SCHED_FILE = DATA / "schedules.json"
AGENT_CFG = DATA / "agent.json"
_sched_lock = threading.Lock()
DOW = {"senin": 0, "mon": 0, "selasa": 1, "tue": 1, "rabu": 2, "wed": 2, "kamis": 3, "thu": 3,
       "jumat": 4, "fri": 4, "sabtu": 5, "sat": 5, "minggu": 6, "sun": 6}


def tz_name() -> str:
    """Zona waktu jadwal: dikirim 9droid (zona waktu HP), cadangan RUNNER_TZ."""
    return load_json(AGENT_CFG, {}).get("tz") or RUNNER_TZ


def _tz():
    try:
        from zoneinfo import ZoneInfo
        return ZoneInfo(tz_name())
    except Exception:
        return None


def fmt_time(t: float) -> str:
    import datetime as dt
    return dt.datetime.fromtimestamp(t, _tz()).strftime("%d %b %H:%M")


def next_run(when: str, after: float) -> float:
    """Format: 'every 30m', 'hourly', 'daily 07:00', 'weekly senin 08:00'."""
    import datetime as dt
    w = when.strip().lower()
    m = re.match(r"^(every|tiap|setiap)\s+(\d+)\s*(m|menit|h|jam)$", w)
    if m:
        n = int(m.group(2)) * (60 if m.group(3) in ("m", "menit") else 3600)
        return after + max(300, n)
    if w in ("hourly", "tiap jam", "setiap jam"):
        return (int(after // 3600) + 1) * 3600
    tz = _tz()
    now = dt.datetime.fromtimestamp(after, tz)
    m = re.match(r"^(daily|harian|tiap hari|setiap hari)\s+(\d{1,2})[:.](\d{2})$", w)
    if m:
        t = now.replace(hour=int(m.group(2)), minute=int(m.group(3)), second=0, microsecond=0)
        if t.timestamp() <= after:
            t += dt.timedelta(days=1)
        return t.timestamp()
    m = re.match(r"^(weekly|mingguan|tiap|setiap)\s+([a-z]+)\s+(\d{1,2})[:.](\d{2})$", w)
    if m and m.group(2) in DOW:
        t = now.replace(hour=int(m.group(3)), minute=int(m.group(4)), second=0, microsecond=0)
        t += dt.timedelta(days=(DOW[m.group(2)] - now.weekday()) % 7)
        if t.timestamp() <= after:
            t += dt.timedelta(days=7)
        return t.timestamp()
    raise ValueError("Format jadwal: 'every 30m', 'hourly', 'daily 07:00', atau 'weekly senin 08:00'")


def tool_schedule(a):
    action = str(a.get("action") or "list").lower()
    with _sched_lock:
        items = load_json(SCHED_FILE, [])
        if action == "list":
            if not items:
                return "Belum ada jadwal."
            return "\n".join(f"- [{i['id']}] {i['name']} · {i['when']} · {i['kind']} · berikutnya {fmt_time(i['next'])}" for i in items)
        if action == "add":
            when = str(a.get("when") or "").strip()
            kind = "agent" if str(a.get("kind") or "shell").lower() == "agent" else "shell"
            text = str(a.get("prompt") or a.get("command") or "").strip()
            if not text:
                raise ValueError("command (kind=shell) atau prompt (kind=agent) wajib")
            if kind == "agent" and not load_json(AGENT_CFG, {}).get("endpoints"):
                raise ValueError("Model untuk agent VPS belum dikirim dari 9droid. Buka 9droid → Pengaturan → VPS Runner → Panel sekali.")
            item = {"id": secrets.token_hex(3), "name": str(a.get("name") or text[:40]), "when": when, "kind": kind,
                    "text": text, "workspace": ws_name(a.get("workspace") or "jadwal"),
                    "next": next_run(when, time.time()), "created": time.time()}
            items.append(item)
            save_json(SCHED_FILE, items)
            return f"Jadwal [{item['id']}] '{item['name']}' dibuat · {when} · pertama kali {fmt_time(item['next'])} ({tz_name()}). Hasil tiap run muncul di 9droid."
        if action in ("delete", "remove"):
            sid = str(a.get("id") or "")
            rest = [i for i in items if i["id"] != sid]
            if len(rest) == len(items):
                raise ValueError("id jadwal tidak ditemukan")
            save_json(SCHED_FILE, rest)
            return f"Jadwal [{sid}] dihapus."
    raise ValueError("action: add, list, delete")


def scheduler_loop():
    while True:
        time.sleep(30)
        try:
            with _sched_lock:
                items = load_json(SCHED_FILE, [])
                due = [i for i in items if i["next"] <= time.time()]
                for i in due:
                    if not str(i["when"]).startswith("once "):
                        i["next"] = next_run(i["when"], time.time())
                    i["last"] = time.time()
                if due:
                    # Pesan terjadwal sekali-jalan dihapus setelah dijalankan.
                    items = [i for i in items if not (i in due and str(i["when"]).startswith("once "))]
                    save_json(SCHED_FILE, items)
            for i in due:
                start_task(i["text"], title=f"⏰ {i['name']}", workspace=i["workspace"],
                           kind=i["kind"], source="schedule", session_id=i.get("session_id", ""))
        except Exception as e:  # jangan biarkan scheduler mati
            print("scheduler error:", e, flush=True)


# ---------------------------------------------------------------------------
# Tugas latar: agent yang berjalan di VPS (tetap jalan walau HP mati)
# ---------------------------------------------------------------------------

import urllib.request
import urllib.error
import html as _html

TASKS: dict = {}
_task_lock = threading.Lock()


def task_path(tid: str) -> Path:
    return TASK_DIR / f"{re.sub(r'[^a-z0-9]', '', tid)}.json"


def save_task(t: dict) -> None:
    with _task_lock:
        tmp = task_path(t["id"]).with_suffix(".tmp")
        tmp.write_text(json.dumps(t, ensure_ascii=False))
        tmp.replace(task_path(t["id"]))


def load_task(tid: str):
    try:
        return json.loads(task_path(tid).read_text())
    except (OSError, ValueError):
        return None


def list_tasks(limit: int = 50) -> list:
    files = sorted(TASK_DIR.glob("*.json"), key=lambda f: f.stat().st_mtime, reverse=True)[:limit]
    out = []
    for f in files:
        try:
            t = json.loads(f.read_text())
        except (OSError, ValueError):
            continue
        out.append({k: t.get(k) for k in ("id", "title", "status", "created", "finished", "source", "session_id", "kind")}
                   | {"preview": (t.get("result") or t.get("error") or "")[:200], "steps": len(t.get("steps", []))})
    return out


def start_task(text: str, title: str = "", workspace: str = "tugas", kind: str = "agent", source: str = "app",
               session_id: str = "", endpoints=None, system: str = "") -> dict:
    t = {"id": secrets.token_hex(5), "title": title or text[:60], "prompt": text, "kind": kind,
         "workspace": ws_name(workspace), "status": "running", "created": time.time(), "finished": None,
         "source": source, "session_id": session_id, "steps": [], "result": "", "error": ""}
    save_task(t)
    TASKS[t["id"]] = {"cancel": False}
    target = run_shell_task if kind == "shell" else run_agent_task
    threading.Thread(target=target, args=(t, endpoints, system), daemon=True).start()
    return t


def run_shell_task(t, _e=None, _s=None):
    try:
        job = Job(t["workspace"], t["prompt"], t["prompt"])
        JOBS[job.id] = job
        while job.running():
            if TASKS.get(t["id"], {}).get("cancel"):
                job.stop()
            time.sleep(2)
        t["result"] = describe_job(job)
        t["status"] = "done" if job.exit_code == 0 else "error"
    except Exception as e:
        t["status"], t["error"] = "error", str(e)
    t["finished"] = time.time()
    save_task(t)
    notify(("✅ " if t["status"] == "done" else "❌ ") + t["title"], clip(t.get("result") or t.get("error") or "", 300))


# ---- Tool web untuk agent VPS ----------------------------------------------

UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"


def http_get(url: str, data: bytes = None, timeout: int = 25) -> str:
    req = urllib.request.Request(url, data=data, headers={"User-Agent": UA, "Accept-Language": "id-ID,id;q=0.9,en;q=0.8"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        raw = r.read(3_000_000)
        charset = r.headers.get_content_charset() or "utf-8"
    return raw.decode(charset, errors="replace")


def strip_html(h: str) -> str:
    h = re.sub(r"(?is)<(script|style|noscript|svg)[^>]*>.*?</\1>", " ", h)
    h = re.sub(r"(?i)<br\s*/?>|</(p|div|li|h[1-6]|tr)>", "\n", h)
    h = re.sub(r"<[^>]+>", " ", h)
    h = _html.unescape(h)
    h = re.sub(r"[ \t\r\f\v]+", " ", h)
    return re.sub(r"\n\s*\n+", "\n\n", h).strip()


def tool_web_search(a):
    q = str(a.get("query") or "").strip()
    if not q:
        raise ValueError("query wajib")
    body = urllib.parse.urlencode({"q": q}).encode()
    page = http_get("https://html.duckduckgo.com/html/", data=body)
    hits = []
    for block in page.split('class="result__body"')[1:]:
        m = re.search(r'class="result__a"[^>]*href="([^"]+)"[^>]*>(.*?)</a>', block, re.S)
        if not m:
            continue
        href = _html.unescape(m.group(1))
        if "uddg=" in href:
            href = urllib.parse.unquote(href.split("uddg=")[1].split("&")[0])
        if href.startswith("//"):
            href = "https:" + href
        if "duckduckgo.com/y.js" in href:
            continue
        sn = re.search(r'class="result__snippet"[^>]*>(.*?)</a>', block, re.S)
        hits.append(f"{len(hits) + 1}. {strip_html(m.group(2))}\n   {href}\n   {strip_html(sn.group(1)) if sn else ''}")
        if len(hits) >= int(a.get("count") or 6):
            break
    return "\n".join(hits) or "Tidak ada hasil."


_WEB_CACHE: dict = {}


def _web_cached(kind: str, a: dict, fn):
    key = kind + json.dumps(a, sort_keys=True, ensure_ascii=False)
    hit = _WEB_CACHE.get(key)
    if hit and time.time() - hit[0] < 3600:
        return hit[1] + "\n(dari cache ≤1 jam)"
    out = fn(a)
    if len(_WEB_CACHE) > 300:
        for k in sorted(_WEB_CACHE, key=lambda k: _WEB_CACHE[k][0])[:100]:
            _WEB_CACHE.pop(k, None)
    _WEB_CACHE[key] = (time.time(), out)
    return out


def tool_web_fetch(a):
    url = str(a.get("url") or "")
    if not re.match(r"^https?://", url):
        raise ValueError("url harus http(s)")
    text = strip_html(http_get(url))
    off = int(a.get("offset") or 0)
    return clip(text[off:off + 15000], 15000) + (f"\n…(lanjut dengan offset={off + 15000})" if len(text) > off + 15000 else "")


AGENT_TOOLS = ["shell", "job_status", "write_files", "read_file", "list_files", "file_link", "build_android",
               "publish_preview", "browse", "transcribe", "service", "database"]
PLAYGROUND_TEMPLATES = ["studio", "design", "palette", "regex", "concept", "review-doc", "diff", "codemap", "icon", "easing", "schedule",
                        "chart", "flow", "wireframe", "responsive", "form", "chatfmt", "typography", "brandkit", "custom"]
PLAYGROUND_HELP = (
    "Desain lengkap (mockup/layar/halaman): pakai tool design_studio (render + audit), bukan canvas. "
    "Template & data: design/palette/regex/easing/schedule/icon/form/chatfmt/wireframe/flow (data opsional: nilai awal); "
    "concept {topic, nodes:[{id,label,desc,group}], edges:[[from,to,label]]} untuk peta konsep belajar; "
    "review-doc {path, suggestions:[{id,before,after,reason}]} untuk saran perbaikan dokumen yang diterima/ditolak pengguna; "
    "diff {diff?} (kosong = git diff workspace); codemap {} (diisi otomatis dari workspace); chart {path} (CSV di workspace); "
    "typography {pairs:[{heading, body, note}], sample:{title, subtitle, body}} (lebih praktis: fonts action=pairs); brandkit {}; "
    "responsive {path} (index.html di workspace, tanpa diterbitkan); custom {html} untuk playground buatanmu sendiri "
    "(satu file HTML; panggil PG.send(teks) untuk mengirim hasil ke agent). Saat pengguna minta 'playground'/alat interaktif, pakai ini.")


WEB_TOOL_DEFS = [
    {"name": "web_search", "description": "Cari di internet (DuckDuckGo). Kembalikan judul, URL, cuplikan.",
     "inputSchema": {"type": "object", "properties": {"query": {"type": "string"}, "count": {"type": "integer"}}, "required": ["query"]}},
    {"name": "web_fetch", "description": "Ambil teks halaman web (tanpa JavaScript). Untuk halaman berat JS pakai browse.",
     "inputSchema": {"type": "object", "properties": {"url": {"type": "string"}, "offset": {"type": "integer"}}, "required": ["url"]}},
]

VPS_AGENT_NOTE = """

[Mode tugas latar di VPS]
Kamu berjalan di VPS milik pengguna tanpa pengguna yang menunggu: JANGAN bertanya, ambil asumsi paling wajar dan sebutkan.
Aturan ini mengalahkan instruksi "tanya dulu / pahami dulu" di atas — jangan pernah mengakhiri tugas hanya dengan pertanyaan.
Kerjakan sampai selesai memakai tool yang ada (shell, file, build_android, browse, service, database, web_search, web_fetch).
Workspace default: {ws}. File unggahan pengguna ada di /uploads.
Akhiri dengan laporan ringkas dalam bahasa pengguna: apa yang dikerjakan, hasil, dan link (file_link/preview/APK)."""


LLM_UA = "okhttp/4.12.0"


TOKEN_LIMIT_RX = re.compile(r"(?i)max_(completion_|output_)?tokens|maxoutputtokens|maximum (output|completion)|output tokens")


def output_cap(ep: dict, messages: list, tools: list) -> int:
    """Batas output untuk permintaan ini: sesuai model (max_output dari aplikasi), dan muat di sisa jendela konteksnya."""
    want = int(ep.get("max_output") or ep.get("max_tokens") or 0)
    win = ep_window(ep)
    if want and win:
        used = int((msgs_size(messages) + (len(json.dumps(tools)) if tools else 0)) / 3.5)
        want = max(1024, min(want, win - used - 1024))
    return want


def lower_cap(ep: dict, raw: str, current: int) -> int:
    """Penyedia menolak batas output → ambil angka batas dari pesannya (atau seperempatnya) dan ingat untuk permintaan berikutnya."""
    nums = [int(re.sub(r"[,_.]", "", n)) for n in re.findall(r"\d[\d,_.]*\d|\d", raw)]
    nums = [n for n in nums if 256 <= n < current]
    cap = max(1024, min(max(nums) if nums else current // 4, current - 1))
    ep["max_output"] = cap
    return cap


def call_llm(endpoints: list, messages: list, tools: list, temperature: float = 0.3, deep=False, cancel=None, on_text=None) -> dict:
    last = "tidak ada endpoint model"
    for ep in endpoints:
        if cancel and cancel():
            raise RuntimeError("Dihentikan pengguna")
        base = str(ep.get("base_url", "")).rstrip("/")
        url = base if base.endswith("/chat/completions") else base + "/chat/completions"
        body = {"model": ep["model"], "messages": messages, "temperature": temperature}
        if tools:
            body["tools"] = tools
        out_cap = output_cap(ep, messages, tools)
        if out_cap:
            body["max_tokens"] = out_cap
        m = str(ep["model"]).lower().split("/")[-1]
        if deep and re.match(r"^(o1|o3|o4|gpt-5)", m):
            body["reasoning_effort"] = "high"
            body.pop("temperature", None)
        if deep and "openrouter.ai" in base:
            body["reasoning"] = {"effort": "high"}
        # Prompt caching: OpenAI memakai prompt_cache_key; Claude lewat OpenRouter butuh penanda cache_control.
        if "api.openai.com" in base and run_key_ctx.get("key"):
            body["prompt_cache_key"] = run_key_ctx["key"]
        if "openrouter.ai" in base and "claude" in m and messages and messages[0].get("role") == "system" \
                and isinstance(messages[0].get("content"), str):
            body["messages"] = [{"role": "system", "content": [{"type": "text", "text": messages[0]["content"],
                                                                 "cache_control": {"type": "ephemeral"}}]}] + messages[1:]
        # User-Agent bawaan Python ("Python-urllib") sering diblokir Cloudflare (error 1010) — pakai UA klien HP.
        headers = {"Content-Type": "application/json", "Accept": "application/json", "User-Agent": LLM_UA,
                   "Authorization": f"Bearer {ep.get('api_key', '')}"}
        if "anthropic.com" in base:
            headers["x-api-key"] = ep.get("api_key", "")
        headers.update(ep.get("headers") or {})
        # Gangguan sementara di penyedia (5xx, 429, timeout) dicoba ulang dengan jeda makin panjang (±1,5 menit total).
        for attempt, pause in enumerate((4, 8, 15, 25, 0)):
            if cancel and cancel():
                raise RuntimeError("Dihentikan pengguna")
            try:
                if on_text is not None:
                    data = stream_llm(ep, body, headers, url, on_text, cancel)
                else:
                    t0 = time.time()
                    with pooled_request(url, json.dumps(body).encode(), headers, timeout=300) as r:
                        data = json.loads(r.read().decode())
                        speed_record(ep, (time.time() - t0) * 1000, r.connect_ms)
                if data.get("choices"):
                    return data
                last = f"respons tanpa choices: {str(data)[:300]}"
            except urllib.error.HTTPError as e:
                raw = e.read().decode(errors='replace')
                last = f"HTTP {e.code}: {friendly_http(e.code, raw)}"
                if e.code in (400, 422) and body.get("max_tokens", 0) > 1024 and not ep.get("_cap_tried") and TOKEN_LIMIT_RX.search(raw):
                    ep["_cap_tried"] = True
                    body["max_tokens"] = lower_cap(ep, raw, body["max_tokens"])
                    continue
                speed_record(ep, ok=False)
                if e.code in (400, 401, 403, 404):
                    break  # coba endpoint berikutnya
            except FirstByteTimeout as e:
                last = str(e)
                break  # penyedia lambat — langsung pindah ke endpoint cadangan
            except Exception as e:
                last = str(e)
            if pause:
                time.sleep(pause)
    raise RuntimeError(f"Semua model gagal — {last}")


# ---------------------------------------------------------------------------
# Koneksi tetap ke penyedia model (tanpa jabat tangan TLS tiap langkah) + statistik kecepatan
# ---------------------------------------------------------------------------
import http.client
import io
import ssl

_POOL: dict = {}
_POOL_LOCK = threading.Lock()
_SSL_CTX = ssl.create_default_context()
SPEED_FILE = DATA / "speed.json"
SPEED: dict = {}
_speed_saved = 0.0
_STALE = (http.client.RemoteDisconnected, http.client.CannotSendRequest, http.client.BadStatusLine,
          ConnectionResetError, BrokenPipeError, ConnectionAbortedError)


def _pool_key(url: str):
    u = urllib.parse.urlsplit(url)
    tls = u.scheme == "https"
    return (u.hostname, u.port or (443 if tls else 80), tls), (u.path or "/") + ("?" + u.query if u.query else "")


def _conn_take(key, timeout):
    with _POOL_LOCK:
        idle = _POOL.get(key) or []
        while idle:
            c, t = idle.pop()
            if time.time() - t < 45 and c.sock is not None:
                return c, True
            try:
                c.close()
            except Exception:
                pass
    host, port, tls = key
    c = http.client.HTTPSConnection(host, port, timeout=timeout, context=_SSL_CTX) if tls \
        else http.client.HTTPConnection(host, port, timeout=timeout)
    return c, False


def _conn_give(key, c):
    with _POOL_LOCK:
        idle = _POOL.setdefault(key, [])
        if len(idle) < 4 and c.sock is not None:
            idle.append((c, time.time()))
            return
    try:
        c.close()
    except Exception:
        pass


class PooledResponse:
    """Respons HTTP yang mengembalikan koneksinya ke pool setelah selesai dibaca."""

    def __init__(self, key, conn, resp, connect_ms):
        self.key, self.conn, self.r, self.connect_ms = key, conn, resp, connect_ms
        self.headers = resp.headers
        self.status = resp.status

    def __iter__(self):
        return iter(self.r)

    def read(self, *a):
        return self.r.read(*a)

    def settimeout(self, t):
        try:
            self.conn.sock.settimeout(t)
        except Exception:
            pass

    def close(self):
        try:
            if not self.r.isclosed():
                self.r.read()  # habiskan sisa (penutup chunk) supaya koneksi bisa dipakai ulang
        except Exception:
            self.conn.close()
            return
        if self.r.will_close:
            self.conn.close()
        else:
            _conn_give(self.key, self.conn)

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        if exc[0] is not None:
            self.conn.close()
        else:
            self.close()


def pooled_request(url: str, body: bytes, headers: dict, timeout: float = 25, method: str = "POST") -> PooledResponse:
    """POST lewat koneksi yang dipakai ulang. Error HTTP dinaikkan sebagai urllib.error.HTTPError."""
    key, path = _pool_key(url)
    last = None
    for attempt in (0, 1):
        c, reused = _conn_take(key, timeout)
        t0 = time.time()
        try:
            if c.sock is None:
                c.connect()
            connect_ms = 0 if reused else int((time.time() - t0) * 1000)
            c.sock.settimeout(timeout)
            c.request(method, path, body=body, headers=headers)
            r = c.getresponse()
        except _STALE as e:
            c.close()
            last = e
            if reused and attempt == 0:
                continue  # koneksi lama sudah ditutup server — buka yang baru
            raise
        except BaseException:
            c.close()
            raise
        pr = PooledResponse(key, c, r, connect_ms)
        if r.status >= 400:
            data = r.read()
            pr.close()
            raise urllib.error.HTTPError(url, r.status, r.reason, r.headers, io.BytesIO(data))
        return pr
    raise last or RuntimeError("koneksi gagal")


def warm_connection(url: str) -> int:
    """Buka koneksi (TCP+TLS) lebih dulu dan simpan di pool. Mengembalikan lama connect (ms), -1 bila gagal."""
    key, _ = _pool_key(url)
    with _POOL_LOCK:
        if any(time.time() - t < 40 for _, t in _POOL.get(key) or []):
            return 0
    c, _ = _conn_take(key, 10)
    t0 = time.time()
    try:
        if c.sock is None:
            c.connect()
        ms = int((time.time() - t0) * 1000)
        _conn_give(key, c)
        return ms
    except Exception:
        c.close()
        return -1


def _ep_key(ep: dict) -> str:
    return f"{str(ep.get('base_url', '')).rstrip('/')}|{ep.get('model', '')}|{str(ep.get('api_key', ''))[-4:]}"


def speed_record(ep: dict, ttft_ms: float = None, connect_ms: float = None, ok: bool = True):
    global _speed_saved
    with _POOL_LOCK:
        if not SPEED and SPEED_FILE.exists():
            SPEED.update(load_json(SPEED_FILE, {}))
        st = SPEED.setdefault(_ep_key(ep), {"ttft": None, "connect": None, "n": 0, "fail": 0})
        st["model"] = ep.get("model")
        st["host"] = urllib.parse.urlsplit(str(ep.get("base_url", ""))).hostname
        if ttft_ms is not None:
            st["ttft"] = ttft_ms if st["ttft"] is None else round(st["ttft"] * 0.7 + ttft_ms * 0.3)
        if connect_ms:
            st["connect"] = connect_ms if st["connect"] is None else round(st["connect"] * 0.7 + connect_ms * 0.3)
        st["n"] += 1
        if not ok:
            st["fail"] += 1
        st["t"] = time.time()
        if time.time() - _speed_saved > 30:
            _speed_saved = time.time()
            save_json(SPEED_FILE, SPEED)


def order_fastest(eps: list) -> list:
    """Urutkan endpoint menurut waktu sampai kata pertama (TTFT). Yang belum terukur memakai median."""
    if not SPEED and SPEED_FILE.exists():
        SPEED.update(load_json(SPEED_FILE, {}))
    known = [SPEED[_ep_key(e)]["ttft"] for e in eps if (SPEED.get(_ep_key(e)) or {}).get("ttft")]
    med = sorted(known)[len(known) // 2] if known else 0
    def score(e):
        st = SPEED.get(_ep_key(e)) or {}
        base = st.get("ttft") or med
        return base * (1 + min(st.get("fail", 0), 5) * 0.3)
    return sorted(eps, key=score)


class FirstByteTimeout(Exception):
    pass


run_key_ctx: dict = {}


def friendly_http(code: int, raw: str) -> str:
    """Ringkas pesan error penyedia (HTML/JSON Cloudflare) menjadi satu kalimat jelas."""
    if code in (502, 503, 504, 520, 521, 522, 523, 524, 530):
        return "server penyedia API sedang bermasalah/kelebihan beban (bukan VPS-mu). Coba lagi sebentar, atau pakai key/provider lain."
    if code == 429:
        return "batas kuota/rate limit API key tercapai. Tunggu sebentar atau tambah key lain."
    if code in (401, 403) and "1010" in raw:
        return "diblokir Cloudflare penyedia API (error 1010)."
    if code in (401, 403):
        return "API key ditolak/tidak berizin. " + strip_html(raw)[:150]
    return strip_html(raw)[:250]


def run_agent_task(t, endpoints=None, system=None):
    cfg = load_json(AGENT_CFG, {})
    endpoints = endpoints or cfg.get("endpoints") or []
    system = (system or cfg.get("system") or "Kamu adalah asisten AI yang cakap.") + VPS_AGENT_NOTE.format(ws=t["workspace"])
    defs = [d for d in TOOLS if d["name"] in AGENT_TOOLS] + WEB_TOOL_DEFS
    tools = [{"type": "function", "function": {"name": d["name"], "description": d["description"], "parameters": d["inputSchema"]}}
             for d in defs]
    messages = [{"role": "system", "content": system}, {"role": "user", "content": t["prompt"]}]
    try:
        if not endpoints:
            raise RuntimeError("Model belum dikonfigurasi. Buka panel VPS di 9droid sekali agar model dikirim.")
        for step in range(int(cfg.get("max_steps") or 40)):
            if TASKS.get(t["id"], {}).get("cancel"):
                raise RuntimeError("Dibatalkan pengguna")
            # Pangkas hasil tool lama agar konteks tetap ringan.
            total = sum(len(m.get("content") or "") for m in messages)
            if total > 180_000:
                for m in messages[2:-6]:
                    if m.get("role") == "tool" and len(m.get("content") or "") > 600:
                        m["content"] = m["content"][:600] + "\n…[dipangkas]"
            data = call_llm(endpoints, messages, tools)
            msg = data["choices"][0]["message"]
            calls = msg.get("tool_calls") or []
            messages.append({"role": "assistant", "content": msg.get("content") or "", **({"tool_calls": calls} if calls else {})})
            if msg.get("content"):
                t["steps"].append({"type": "thought", "text": msg["content"][:2000], "at": time.time()})
            if not calls:
                t["result"] = msg.get("content") or "(selesai tanpa teks)"
                t["status"] = "done"
                break
            for c in calls:
                fn = c.get("function", {})
                name = fn.get("name", "")
                args = parse_tool_args(fn.get("arguments"))[0] or {}
                if "workspace" not in args and name not in ("web_search", "web_fetch", "job_status", "database"):
                    args["workspace"] = t["workspace"]
                handler = HANDLERS.get(name) or {"web_search": lambda a: _web_cached("s", a, tool_web_search), "web_fetch": lambda a: _web_cached("f", a, tool_web_fetch)}.get(name)
                try:
                    out = handler(args) if handler else f"Tool tidak dikenal: {name}"
                    if isinstance(out, dict):
                        out = out.get("text", "")
                except Exception as e:
                    out = f"Error: {e}"
                out = clip(str(out), 12000)
                t["steps"].append({"type": "tool", "name": name, "args": json.dumps(args, ensure_ascii=False)[:600],
                                   "output": out[-1500:], "at": time.time()})
                messages.append({"role": "tool", "tool_call_id": c.get("id", ""), "content": out})
            save_task(t)
        else:
            t["status"] = "done"
            t["result"] = (messages[-1].get("content") or "") + "\n\n_Batas langkah tugas VPS tercapai._"
    except Exception as e:
        t["status"], t["error"] = "error", str(e)
    t["finished"] = time.time()
    save_task(t)
    TASKS.pop(t["id"], None)
    notify(("✅ " if t["status"] == "done" else "❌ ") + t["title"], re.sub(r"[*_`#>]", "", t.get("result") or t.get("error") or "")[:300],
           click=f"ninedroid://chat/{t.get('session_id') or ''}")


# ---------------------------------------------------------------------------
# Mesin chat VPS: seluruh percakapan 9droid dikerjakan di VPS (tetap jalan walau HP mati)
# ---------------------------------------------------------------------------

# ---- Streaming model (teks mengalir di Mode VPS) ----------------------------


def stream_llm(ep: dict, body: dict, headers: dict, url: str, on_text, cancel) -> dict:
    """Panggil chat/completions dengan stream=true; rakit kembali menjadi respons gaya non-stream."""
    b = dict(body, stream=True)
    content, reasoning, finish, model, usage = [], [], None, None, None
    calls: dict = {}
    t0 = time.time()
    first = [None]
    emit_at = [0.0]

    def emit(force=False):
        # Kirim ke aplikasi paling sering tiap 40 md: cukup halus untuk mata, ringan untuk CPU & tunnel.
        now = time.time()
        if not force and now - emit_at[0] < 0.04:
            return
        emit_at[0] = now
        try:
            if content:
                on_text("".join(content))
            if reasoning and getattr(on_text, "live", False):
                on_text(None, think="".join(reasoning))
            if calls and getattr(on_text, "live", False):
                last = calls[max(calls)]
                on_text(None, tool=live_tool_view(last["function"]["name"], last["function"]["arguments"]))
        except TypeError:
            pass
    # Cadangan cepat: penyedia yang belum menjawab dalam 25 detik dianggap lambat. Koneksi dipakai ulang (tanpa TLS baru).
    try:
        r = pooled_request(url, json.dumps(b).encode(), dict(headers, Accept="text/event-stream"), timeout=25)
    except (TimeoutError, socket.timeout) as e:
        speed_record(ep, ok=False)
        raise FirstByteTimeout(f"penyedia {ep.get('model')} lambat merespons (>25 dtk)") from e
    r.settimeout(300)  # setelah mulai menjawab, beri waktu panjang antar-potongan
    with r:
        ctype = r.headers.get("Content-Type", "")
        if "event-stream" not in ctype:
            data = json.loads(r.read().decode())  # penyedia mengabaikan stream
            speed_record(ep, (time.time() - t0) * 1000, r.connect_ms)
            if data.get("choices"):
                return data
            raise RuntimeError(f"respons tanpa choices: {str(data)[:300]}")
        for raw in r:
            if cancel and cancel():
                raise RuntimeError("Dihentikan pengguna")
            line = raw.decode("utf-8", errors="replace").strip()
            if not line.startswith("data:"):
                continue
            payload = line[5:].strip()
            if payload == "[DONE]":
                break
            try:
                chunk = json.loads(payload)
            except ValueError:
                continue
            if chunk.get("error"):
                raise RuntimeError(str(chunk["error"])[:300])
            model = chunk.get("model") or model
            usage = chunk.get("usage") or usage
            for ch in chunk.get("choices") or []:
                d = ch.get("delta") or {}
                if first[0] is None and (d.get("content") or d.get("tool_calls") or d.get("reasoning_content") or d.get("reasoning")):
                    first[0] = (time.time() - t0) * 1000
                    speed_record(ep, first[0], r.connect_ms)
                if d.get("content"):
                    content.append(d["content"])
                rc = d.get("reasoning_content") or d.get("reasoning")
                if isinstance(rc, str) and rc:
                    reasoning.append(rc)
                for tc in d.get("tool_calls") or []:
                    slot = calls.setdefault(tc.get("index", len(calls)), {"id": "", "type": "function", "function": {"name": "", "arguments": ""}})
                    if tc.get("id"):
                        slot["id"] = tc["id"]
                    fn = tc.get("function") or {}
                    if fn.get("name"):
                        slot["function"]["name"] += fn["name"]
                    if fn.get("arguments"):
                        slot["function"]["arguments"] += fn["arguments"]
                if ch.get("finish_reason"):
                    finish = ch["finish_reason"]
            emit()
    emit(force=True)
    msg = {"role": "assistant", "content": "".join(content)}
    if reasoning:
        msg["reasoning_content"] = "".join(reasoning)
    if calls:
        msg["tool_calls"] = [dict(v, id=v["id"] or f"call_{i}") for i, v in sorted(calls.items())]
    return {"choices": [{"message": msg, "finish_reason": finish}], "usage": usage or {}, "model": model}


# ---- Klien MCP (server MCP milik pengguna, dipakai di Mode VPS) ------------

_mcp_sessions: dict = {}


def mcp_rpc(server: dict, method: str, params: dict, notify: bool = False):
    url = server["url"]
    headers = {"Content-Type": "application/json", "Accept": "application/json, text/event-stream",
               "User-Agent": LLM_UA, "MCP-Protocol-Version": "2025-06-18"}
    headers.update(server.get("headers") or {})
    sid = _mcp_sessions.get(url)
    if sid and method != "initialize":
        headers["Mcp-Session-Id"] = sid
    msg = {"jsonrpc": "2.0", "method": method, "params": params}
    if not notify:
        msg["id"] = secrets.randbelow(10 ** 9)
    req = urllib.request.Request(url, data=json.dumps(msg).encode(), headers=headers, method="POST")
    with urllib.request.urlopen(req, timeout=120) as r:
        if r.headers.get("Mcp-Session-Id"):
            _mcp_sessions[url] = r.headers["Mcp-Session-Id"]
        if notify:
            return None
        body = r.read().decode(errors="replace")
        if "event-stream" in (r.headers.get("Content-Type") or ""):
            for line in body.splitlines():
                if line.startswith("data:"):
                    try:
                        obj = json.loads(line[5:].strip())
                    except ValueError:
                        continue
                    if obj.get("id") == msg["id"]:
                        body = json.dumps(obj)
                        break
        obj = json.loads(body)
    if obj.get("error"):
        raise RuntimeError(f"MCP error: {obj['error'].get('message', obj['error'])}")
    return obj.get("result") or {}


def mcp_call(server: dict, tool: str, args: dict):
    url = server["url"]
    for attempt in range(2):
        try:
            if url not in _mcp_sessions:
                mcp_rpc(server, "initialize", {"protocolVersion": "2025-06-18", "capabilities": {},
                                               "clientInfo": {"name": "9droid-vps", "version": VERSION}})
                _mcp_sessions.setdefault(url, "")
                mcp_rpc(server, "notifications/initialized", {}, notify=True)
            res = mcp_rpc(server, "tools/call", {"name": tool, "arguments": args})
            break
        except urllib.error.HTTPError as e:
            if e.code == 404 and attempt == 0:
                _mcp_sessions.pop(url, None)  # sesi kedaluwarsa
                continue
            raise RuntimeError(f"HTTP {e.code}: {friendly_http(e.code, e.read().decode(errors='replace'))}")
    parts, images = [], []
    for c in res.get("content") or []:
        if c.get("type") == "text":
            parts.append(c.get("text", ""))
        elif c.get("type") == "image" and c.get("data"):
            images.append({"mime": c.get("mimeType", "image/png"), "data": c["data"]})
        elif c.get("type") == "resource":
            parts.append(str((c.get("resource") or {}).get("text") or ""))
    text = "\n".join(parts).strip() or (json.dumps(res.get("structuredContent"))[:8000] if res.get("structuredContent") else "(tanpa output)")
    if res.get("isError"):
        raise RuntimeError(text)
    return {"text": text, "images": images}


# ---- Dokumen pengetahuan (dikirim 9droid, dicari di VPS) -------------------

def _tokens(s: str) -> list:
    return [t for t in re.findall(r"[a-z0-9à-ÿ]+", s.lower()) if len(t) > 1]


def knowledge_search(chunks: list, query: str, k: int = 5) -> str:
    import math
    q = set(_tokens(query))
    if not q or not chunks:
        return "Tidak ada dokumen pengetahuan."
    n = len(chunks)
    df = {t: sum(1 for c in chunks if t in c["_tok"]) for t in q}
    scored = []
    for c in chunks:
        tf = c["_tf"]
        score = sum((tf.get(t, 0) / (tf.get(t, 0) + 1.2)) * math.log(1 + n / (1 + df[t])) for t in q)
        if score > 0:
            scored.append((score, c))
    scored.sort(key=lambda x: -x[0])
    if not scored:
        return f"Tidak ada bagian dokumen yang cocok dengan \"{query}\"."
    return "\n\n".join(f"[{c['doc']}, hal. {c['page']}]\n{c['text'][:1500]}" for _, c in scored[:k])


def prepare_knowledge(raw: list) -> list:
    out = []
    for c in raw or []:
        toks = _tokens(c.get("text", ""))
        tf: dict = {}
        for t in toks:
            tf[t] = tf.get(t, 0) + 1
        out.append({"doc": c.get("doc", ""), "page": c.get("page", 0), "text": c.get("text", ""), "_tok": set(toks), "_tf": tf})
    return out


KNOWLEDGE_DEF = {"name": "search_knowledge", "description": "Cari di dokumen pengetahuan agent (PDF/teks yang diunggah pengguna). Kutip sumbernya [nama, hal. N].",
                 "inputSchema": {"type": "object", "properties": {"query": {"type": "string"}}, "required": ["query"]}}


CHAT_DIR = DATA / "chat"
CHAT_DIR.mkdir(parents=True, exist_ok=True)
RUNS: dict = {}          # id -> state (in-memory, dipersist ke disk)
_run_lock = threading.RLock()


def gh_token() -> str:
    return load_json(AGENT_CFG, {}).get("github_token") or GITHUB_TOKEN


def safe_calc(expr: str) -> str:
    import ast
    import math
    import operator as op
    ops = {ast.Add: op.add, ast.Sub: op.sub, ast.Mult: op.mul, ast.Div: op.truediv, ast.Pow: op.pow,
           ast.Mod: op.mod, ast.USub: op.neg, ast.UAdd: op.pos, ast.FloorDiv: op.floordiv}
    funcs = {k: getattr(math, k) for k in ("sqrt", "sin", "cos", "tan", "log", "log10", "log2", "exp", "floor", "ceil",
                                             "asin", "acos", "atan", "fabs")}
    funcs.update(abs=abs, round=round, min=min, max=max, pow=pow)
    consts = {"pi": math.pi, "e": math.e}

    def ev(n):
        if isinstance(n, ast.Expression):
            return ev(n.body)
        if isinstance(n, ast.Constant) and isinstance(n.value, (int, float)):
            return n.value
        if isinstance(n, ast.BinOp) and type(n.op) in ops:
            return ops[type(n.op)](ev(n.left), ev(n.right))
        if isinstance(n, ast.UnaryOp) and type(n.op) in ops:
            return ops[type(n.op)](ev(n.operand))
        if isinstance(n, ast.Name) and n.id in consts:
            return consts[n.id]
        if isinstance(n, ast.Call) and isinstance(n.func, ast.Name) and n.func.id in funcs:
            return funcs[n.func.id](*[ev(a) for a in n.args])
        raise ValueError("ekspresi tidak didukung")
    return f"{expr} = {ev(ast.parse(expr.replace('^', '**'), mode='eval'))}"


def tool_calculator(a):
    return safe_calc(str(a.get("expression") or ""))


def tool_http_request(a):
    url = str(a.get("url") or "")
    if not re.match(r"^https?://", url):
        raise ValueError("url harus http(s)")
    method = str(a.get("method") or "GET").upper()
    body = a.get("body")
    data = (body if isinstance(body, str) else json.dumps(body)).encode() if body is not None else None
    headers = {"User-Agent": UA}
    headers.update({str(k): str(v) for k, v in (a.get("headers") or {}).items()})
    if data and "Content-Type" not in headers:
        headers["Content-Type"] = "application/json"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return f"HTTP {r.status}\n" + clip(r.read(2_000_000).decode(errors="replace"), 8000)
    except urllib.error.HTTPError as e:
        return f"HTTP {e.code}\n" + clip(e.read().decode(errors="replace"), 4000)


def tool_run_javascript(a):
    code = str(a.get("code") or "")
    ws = ws_name(a.get("workspace") or "default")
    path = ws_path(ws) / ".9runner" / f"js-{secrets.token_hex(3)}.js"
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(code)
    job = Job(ws, f"node /work/.9runner/{path.name}", "node")
    JOBS[job.id] = job
    wait_job(job, 60)
    return describe_job(job)


def tool_android_scaffold(a):
    tpl = load_json(AGENT_CFG, {}).get("android_template") or {}
    if not tpl:
        raise ValueError("Template Android belum dikirim 9droid (buka 9droid sekali saat terhubung).")
    name = str(a.get("app_name") or "").strip()
    pkg = str(a.get("package_name") or "").strip().lower()
    if not name or not re.match(r"^[a-z][a-z0-9_]*(\.[a-z][a-z0-9_]*)+$", pkg):
        raise ValueError("app_name & package_name (mis. com.nama.aplikasi) wajib")
    ws = ws_name(a.get("workspace") or pkg.split(".")[-1])
    dest = safe_join(ws_path(ws), str(a.get("path") or "."))
    count = 0
    for rel, content in tpl.items():
        rel2 = rel.replace("zzpkg/zzapp/zzname", pkg.replace(".", "/"))
        content = content.replace("zzpkg.zzapp.zzname", pkg).replace("ZZAPPNAMEZZ", name)
        target = safe_join(dest, rel2)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(content)
        count += 1
    return (f"Template Android ({count} file) ditulis ke /work/{dest.relative_to(ws_path(ws).resolve()) if dest != ws_path(ws).resolve() else ''} "
            f"(workspace {ws}). Lanjutkan: ubah layar di app/src/main/java/{pkg.replace('.', '/')}/, lalu build_android(path=...) "
            "atau git init + gh repo create untuk menyimpannya di GitHub.")


def tool_generate_image(a, run=None):
    eps = (run or {}).get("image_endpoints") or load_json(AGENT_CFG, {}).get("image_endpoints") or []
    if not eps or a.get("engine") == "local" or ((run or {}).get("image_prefer") == "local" and ai_available() and a.get("engine") != "api"):
        if not ai_available():
            raise ValueError("Tidak ada model gambar di router 9droid (dan AI lokal VPS belum terpasang — 9runner update).")
        out = tool_local_image(a)
        if run is not None:
            for w, rel, label in out["chat_images"]:
                run.setdefault("images", []).append({"ws": w, "path": rel, "prompt": label})
        return out["text"]
    prompt = str(a.get("prompt") or "").strip()
    size = str(a.get("size") or "1024x1024")
    last = ""
    for ep in eps:
        base = str(ep["base_url"]).rstrip("/")
        body = {"model": ep["model"], "prompt": prompt, "n": 1, "size": size}
        if "dall-e" in ep["model"]:
            body["response_format"] = "b64_json"
        headers = {"Content-Type": "application/json", "Accept": "application/json", "User-Agent": LLM_UA,
                   "Authorization": f"Bearer {ep.get('api_key', '')}"}
        headers.update(ep.get("headers") or {})
        try:
            req = urllib.request.Request(base + "/images/generations", data=json.dumps(body).encode(), headers=headers, method="POST")
            with urllib.request.urlopen(req, timeout=240) as r:
                data = json.loads(r.read().decode())
            item = (data.get("data") or [{}])[0]
            raw = base64.b64decode(item["b64_json"]) if item.get("b64_json") else urllib.request.urlopen(item["url"], timeout=60).read()
            ws = ws_name(a.get("workspace") or "gambar")
            rel = f"_images/{time.strftime('%Y%m%d-%H%M%S')}-{secrets.token_hex(2)}.png"
            p = ws_path(ws) / rel
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_bytes(raw)
            if run is not None:
                run.setdefault("images", []).append({"ws": ws, "path": rel, "prompt": prompt[:80]})
            return f"Gambar dibuat ({ep['model']}) dan akan tampil di chat. File: /work/{rel} (workspace {ws}) · {file_link(ws, rel)}"
        except Exception as e:
            last = str(e)
    raise RuntimeError(f"Gagal membuat gambar: {last}")


EL_API = "https://api.elevenlabs.io"
EL_DEFAULT_VOICE = "JBFqnCBsd6RMkjVDRZzb"


def _el(key: str, method: str, path: str, body=None, timeout: int = 240):
    req = urllib.request.Request(EL_API + path, data=json.dumps(body).encode() if body is not None else None, method=method,
                                 headers={"xi-api-key": key, "Content-Type": "application/json", "Accept": "*/*", "User-Agent": LLM_UA})
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.read(), r.headers.get("Content-Type", "")
    except urllib.error.HTTPError as e:
        raw = e.read().decode(errors="replace")
        status = None
        try:
            d = json.loads(raw).get("detail")
            status = d.get("status") if isinstance(d, dict) else None
            msg = (d.get("message") or d.get("status")) if isinstance(d, dict) else d
        except Exception:
            msg = raw[:200]
        if status == "quota_exceeded" or "quota" in str(msg).lower():
            raise RuntimeError(f"Kredit ElevenLabs tidak cukup ({msg}). Jangan dicoba ulang; beri tahu pengguna untuk cek kredit/batas kredit API key.")
        if status == "missing_permissions":
            raise RuntimeError(f"API key ElevenLabs belum diberi izin untuk fitur ini ({msg}).")
        hint = {401: " (API key salah/dihapus)", 402: " (butuh paket berbayar)", 429: " (terlalu banyak permintaan bersamaan)"}.get(e.code, "")
        raise RuntimeError(f"ElevenLabs HTTP {e.code}{hint}: {msg}")


def _el_voices(key: str) -> list:
    raw, _ = _el(key, "GET", "/v2/voices?page_size=100")
    return json.loads(raw.decode()).get("voices") or []


def tool_elevenlabs(a, run):
    key = (run or {}).get("_el_key")
    if not key:
        return "API key ElevenLabs belum diisi di 9droid (Pengaturan → Suara → ElevenLabs)."
    action = str(a.get("action") or "speak")
    if action == "voices":
        vs = _el_voices(key)
        return "Suara di akun ElevenLabs:\n" + "\n".join(
            f"- {v.get('name')} (voice_id {v.get('voice_id')}) · {v.get('category', '')} · "
            + ", ".join(f"{k}: {x}" for k, x in (v.get("labels") or {}).items() if x)[:120] for v in vs[:60])
    if action == "credits":
        raw, _ = _el(key, "GET", "/v1/user/subscription")
        d = json.loads(raw.decode())
        return f"Paket {d.get('tier')}: terpakai {d.get('character_count')} dari {d.get('character_limit')} kredit; reset {d.get('next_character_count_reset_unix')}."
    text = str(a.get("text") or a.get("prompt") or "").strip()
    if not text:
        raise ValueError("Isi 'text' (untuk speak) atau 'prompt' (untuk sound_effect/music)")
    fmt = "?output_format=mp3_44100_128"
    if action == "speak":
        voice = str(a.get("voice") or (run or {}).get("el_voice") or EL_DEFAULT_VOICE)
        if not re.fullmatch(r"[A-Za-z0-9]{16,40}", voice):  # nama suara → cari id-nya
            match = [v for v in _el_voices(key) if voice.lower() in str(v.get("name", "")).lower()]
            if not match:
                raise ValueError(f"Suara '{voice}' tidak ditemukan. Pakai action=voices untuk melihat daftar.")
            voice = match[0]["voice_id"]
        body = {"text": text[:9500], "model_id": str(a.get("model") or "eleven_v4")}
        if a.get("speed"):
            body["voice_settings"] = {"speed": max(0.7, min(1.2, float(a["speed"])))}
        audio, _ = _el(key, "POST", f"/v1/text-to-speech/{voice}{fmt}", body)
    elif action == "sound_effect":
        body = {"text": text[:450], "model_id": "eleven_text_to_sound_v3"}
        if a.get("duration"):
            body["duration_seconds"] = max(0.5, min(30.0, float(a["duration"])))
        if a.get("loop"):
            body["loop"] = True
        audio, _ = _el(key, "POST", f"/v1/sound-generation{fmt}", body)
    elif action == "music":
        ms = int(float(a.get("duration") or 30) * 1000)
        audio, _ = _el(key, "POST", f"/v1/music{fmt}", {"prompt": text[:2000], "music_length_ms": max(10_000, min(300_000, ms)),
                                                     "model_id": "music_v2_5"}, timeout=400)
    else:
        raise ValueError("action harus speak, sound_effect, music, voices, atau credits")
    ws = ws_name(a.get("workspace") or "audio")
    slug = re.sub(r"[^a-z0-9]+", "-", text.lower())[:40].strip("-") or action
    rel = f"audio/{time.strftime('%Y%m%d-%H%M%S')}-{slug}.mp3"
    p = ws_path(ws) / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(audio)
    if run is not None:
        run.setdefault("audio", []).append({"ws": ws, "path": rel, "name": slug + ".mp3"})
    return (f"Audio dibuat ({len(audio) // 1024} KB) dan akan tampil di chat sebagai pemutar. "
            f"File: /work/{rel} (workspace {ws}) · {file_link(ws, rel)}")


EL_DEF = {"name": "elevenlabs", "description": (
    "Buat audio dengan ElevenLabs (memakai kredit akun pengguna): action=speak (teks → suara; boleh tag emosi seperti "
    "[excited], [whispers], [laughs] di teks; voice = nama atau voice_id; model default eleven_v4), sound_effect (prompt → efek "
    "suara, duration 0.5–30 dtk, loop), music (prompt → musik, duration detik), voices (daftar suara akun), credits (sisa kredit). "
    "Hasil MP3 disimpan di workspace /work/audio/ dan tampil di chat. Jangan mengulang pembuatan tanpa diminta (setiap panggilan memakai kredit)."),
    "inputSchema": {"type": "object", "properties": {
        "action": {"type": "string", "enum": ["speak", "sound_effect", "music", "voices", "credits"]},
        "text": {"type": "string", "description": "Teks yang dibacakan (speak)"},
        "prompt": {"type": "string", "description": "Deskripsi efek suara/musik"},
        "voice": {"type": "string"}, "model": {"type": "string"},
        "speed": {"type": "number"}, "duration": {"type": "number"}, "loop": {"type": "boolean"}},
        "required": ["action"]}}


ENGINE_TOOL_DEFS = WEB_TOOL_DEFS + [
    {"name": "http_request", "description": "HTTP request ke API (GET/POST/PUT/PATCH/DELETE).",
     "inputSchema": {"type": "object", "properties": {"url": {"type": "string"}, "method": {"type": "string"},
                                                      "headers": {"type": "object"}, "body": {}}, "required": ["url"]}},
    {"name": "calculator", "description": "Hitung ekspresi matematika (+ - * / ^ %, sqrt, sin, log, …).",
     "inputSchema": {"type": "object", "properties": {"expression": {"type": "string"}}, "required": ["expression"]}},
    {"name": "run_javascript", "description": "Jalankan kode JavaScript (Node 22) dan kembalikan output console.",
     "inputSchema": {"type": "object", "properties": {"code": {"type": "string"}}, "required": ["code"]}},
    {"name": "android_scaffold", "description": "Tulis template proyek Android (Kotlin + Compose, siap build) ke workspace.",
     "inputSchema": {"type": "object", "properties": {"app_name": {"type": "string"}, "package_name": {"type": "string"},
                                                      "workspace": WS_PROP, "path": {"type": "string"}},
                     "required": ["app_name", "package_name"]}},
    {"name": "generate_image", "description": "Buat gambar dari teks dengan model gambar router; gambar tampil di chat.",
     "inputSchema": {"type": "object", "properties": {"prompt": {"type": "string"}, "size": {"type": "string"},
                                                      "workspace": WS_PROP}, "required": ["prompt"]}},
    {"name": "update_todos", "description": "Buat/perbarui daftar tugas untuk pekerjaan multi-langkah (kirim seluruh daftar; status pending/in_progress/done).",
     "inputSchema": {"type": "object", "properties": {"todos": {"type": "array", "items": {"type": "object", "properties": {
         "text": {"type": "string"}, "status": {"type": "string", "enum": ["pending", "in_progress", "done"]}}}}}, "required": ["todos"]}},
    {"name": "memory", "description": "Simpan/ubah/hapus ingatan jangka panjang tentang pengguna (fakta & preferensi yang dinyatakan pengguna).",
     "inputSchema": {"type": "object", "properties": {"action": {"type": "string", "enum": ["save", "update", "delete"]},
                                                      "text": {"type": "string"}, "id": {"type": "string"}}, "required": ["action"]}},
    {"name": "canvas", "description": ("Tampilkan hasil panjang yang akan disimpan/diedit/dibagikan di layar Kanvas: dokumen (markdown), "
                                       "halaman HTML satu file (html), atau kode (code+language). action=create; edit(old_text→new_text); append(sambungan); read(baca isi, start_line/end_line); update hanya bila SELURUH isi diganti. "
                                       "Satu permintaan = satu kanvas; opsi/versi lain hanya bila diminta. Isi dari file workspace: beri path tanpa content. "
                                       "type=playground: alat interaktif di aplikasi (kontrol + pratinjau + tombol 'Kirim ke agent') — isi template & data. "
                                       + PLAYGROUND_HELP),
     "inputSchema": {"type": "object", "properties": {"action": {"type": "string", "enum": ["create", "edit", "append", "read", "update"]},
                                                      "path": {"type": "string"}, "start_line": {"type": "integer"}, "end_line": {"type": "integer"},
                                                      "id": {"type": "string"}, "title": {"type": "string"},
                                                      "type": {"type": "string", "enum": ["markdown", "html", "code", "react", "playground"]},
                                                      "template": {"type": "string", "enum": PLAYGROUND_TEMPLATES,
                                                                   "description": "type=playground: jenis playground"},
                                                      "data": {"type": "object", "description": "type=playground: data awal (lihat deskripsi)"},
                                                      "language": {"type": "string"}, "content": {"type": "string"},
                                                      "old_text": {"type": "string"}, "new_text": {"type": "string"}},
                     "required": ["action"]}},
    {"name": "load_skill", "description": "Muat instruksi lengkap sebuah skill.",
     "inputSchema": {"type": "object", "properties": {"name": {"type": "string"}}, "required": ["name"]}},
]
ASK_DEF = {"name": "ask_user", "description": ("Tanyakan SATU hal penting ke pengguna dengan 2-4 pilihan (pengguna bisa mengetik sendiri). "
                                               "Hanya untuk pekerjaan besar yang ambigu. Maks 2 kali per tugas."),
           "inputSchema": {"type": "object", "properties": {"question": {"type": "string"},
                                                            "options": {"type": "array", "items": {"type": "string"}},
                                                            "multiple": {"type": "boolean"}}, "required": ["question", "options"]}}
DELEGATE_DEF = {"name": "delegate_to_agent", "description": "Serahkan sub-tugas ke agent spesialis lain lalu terima hasilnya. Panggil beberapa sekaligus agar paralel.",
                "inputSchema": {"type": "object", "properties": {"agent": {"type": "string"}, "task": {"type": "string"}},
                                "required": ["agent", "task"]}}
RUN_SCRIPT_DEF = {"name": "run_script", "description": (
    "Jalankan skrip Python yang memanggil tool 9droid langsung — pakai untuk ≥3 panggilan tool berantai, filter, atau perulangan "
    "(mis. baca 10 file lalu rangkum, cek banyak URL). Hanya print() yang kembali ke kamu, jadi konteks tetap ringan. Di skrip tersedia "
    "tool(name, **args) dan pintasan web_search(query), web_fetch(url), read_file(path, offset=None, limit=None), write_file(path, content), "
    "edit_file(path, old_text, new_text), grep(pattern, **k), glob(pattern), list_files(path='.'), shell(command). Batas 5 menit & 50 panggilan."),
    "inputSchema": {"type": "object", "properties": {"code": {"type": "string", "description": "Kode Python 3"}}, "required": ["code"]}}
SKILL_MANAGE_DEF = {"name": "skill_manage", "description": (
    "Simpan cara kerja sebagai skill agar dipakai lagi: action=create (name, description, instructions) setelah menyelesaikan alur kerja "
    "rumit (≥5 langkah) yang berhasil atau setelah dikoreksi pengguna; action=patch (name, old_text, new_text) untuk memperbaiki skill. "
    "Pengguna menyetujui dulu."),
    "inputSchema": {"type": "object", "properties": {
        "action": {"type": "string", "enum": ["create", "patch"]}, "name": {"type": "string"}, "description": {"type": "string"},
        "instructions": {"type": "string"}, "old_text": {"type": "string"}, "new_text": {"type": "string"}}, "required": ["action", "name"]}}
SCRIPT_TOOLS = {"web_search", "web_fetch", "read_file", "write_files", "edit_file", "grep", "glob", "list_files", "shell", "http_request",
                "file_link", "calculator"}
SCRIPT_PRELUDE = r"""
import json as _json, socket as _socket
_SOCK = %r
def tool(name, **args):
    s = _socket.socket(_socket.AF_UNIX, _socket.SOCK_STREAM)
    s.connect(_SOCK)
    s.sendall((_json.dumps({"tool": name, "args": args}) + "\n").encode())
    buf = b""
    while True:
        ch = s.recv(65536)
        if not ch:
            break
        buf += ch
    s.close()
    r = _json.loads(buf.decode() or "{}")
    if r.get("error"):
        raise RuntimeError(r["error"])
    return r.get("result", "")
def web_search(query, **k): return tool("web_search", query=query, **k)
def web_fetch(url, **k): return tool("web_fetch", url=url, **k)
def read_file(path, offset=None, limit=None): return tool("read_file", path=path, **({"offset": offset} if offset else {}), **({"limit": limit} if limit else {}))
def write_file(path, content): return tool("write_files", files=[{"path": path, "content": content}])
def edit_file(path, old_text, new_text, replace_all=False): return tool("edit_file", path=path, old_text=old_text, new_text=new_text, replace_all=replace_all)
def grep(pattern, **k): return tool("grep", pattern=pattern, **k)
def glob(pattern, **k): return tool("glob", pattern=pattern, **k)
def list_files(path=".", depth=2): return tool("list_files", path=path, depth=depth)
def shell(command, **k): return tool("shell", command=command, **k)
# ---- skrip agent ----
"""

CORE_RUNNER = ["shell", "job_status", "write_files", "read_file", "list_files", "file_link", "build_android",
               "publish_preview", "browse", "transcribe", "service", "database", "schedule", "workspace",
               "semantic_search", "ocr", "image_tools", "clean_audio", "local_image", "huggingface",
               "make_app_icon", "ui_icon", "vectorize", "brand_kit", "fonts", "ui_kit", "i18n", "icon_audit",
               "edit_file", "grep", "glob", "design_studio"]

VERIFY_NUDGE = ("[Pemeriksaan 9droid] Kamu mengubah kode tapi belum membuktikannya. Jalankan cek tercepat yang relevan (compile/tes/"
                "buka halaman dengan browse path lokal), perbaiki bila gagal, lalu tulis laporan akhir: yang diubah, bukti singkat, link/hasil. "
                "Bila sudah terbukti sebelumnya, langsung laporan akhir.")
CODE_EXT = {".kt", ".kts", ".java", ".py", ".js", ".mjs", ".cjs", ".jsx", ".ts", ".tsx", ".vue", ".svelte", ".go", ".rs", ".php", ".dart",
            ".swift", ".c", ".cc", ".cpp", ".h", ".cs", ".rb", ".html", ".css", ".scss", ".xml", ".gradle", ".sh"}
VERIFY_RX = re.compile(r"(?i)gradlew|gradle\s|npm\s+(run\s+)?(build|test|lint)|npx\s+(tsc|vitest|jest|eslint)|pnpm\s|yarn\s+(build|test)|"
                       r"pytest|python3?\s+-m\s+(pytest|py_compile|unittest)|python3?\s+\S+\.py|node\s+\S+|tsc\b|cargo\s+(build|test|check)|"
                       r"go\s+(build|test|vet)|make\b|flutter\s+(build|test|analyze)|php\s+-l|curl\s")


VPS_CHAT_NOTE = """

[Lingkungan: VPS milik pengguna (mode VPS 9droid) — kerja tetap jalan walau aplikasi ditutup]
- Container Linux per workspace: /work permanen, lampiran di /uploads; git, gh (login via GH_TOKEN), Node 22, Python, JDK 17 + Android SDK, ffmpeg.
- GitHub lewat shell (git/gh). Android: android_scaffold → kode → build_android → kirim link APK.
- Ubah file yang ada dengan edit_file (bukan tulis ulang); cari dengan grep/glob; pencarian luas → explore; tool yang tidak saling
  bergantung panggil sekaligus; ≥3 panggilan berantai/perulangan → run_script (hanya print yang kembali).
- Lihat hasil sendiri: read_file menampilkan gambar/PDF/Office sebagai gambar; website dicek dengan browse path lokal (/work/…/index.html).
- File untuk pengguna: SELALU link https dari file_link, bukan path /work/….
- Aset visual, font, brand, playground, gambar: muat tool-nya lewat find_tools (make_app_icon, ui_icon, brand_kit, ui_kit, fonts, canvas…).
  Bila /work/brand/brand.json ada, warna/font/ikon WAJIB mengikutinya."""


PUBLISH_RX = re.compile(r"(?i)\bgit\s+push\b|\bgh\s+release\s+create\b|\bnpm\s+publish\b|\bgh\s+pr\s+merge\b|\bfirebase\s+deploy\b|\bvercel\b.*--prod")


def risk_of(name: str, args: dict) -> str:
    """'none' | 'write' | 'publish' (terbit/push — tetap minta izin di mode Langsung) | 'destructive'."""
    cmd = str(args.get("command") or "")
    if name == "database" and args.get("action") == "delete":
        return "destructive"
    if name == "service" and args.get("action") in ("stop",):
        return "destructive"
    if name == "shell" and PUBLISH_RX.search(cmd) and not re.search(r"git\s+push\s+.*(--force|-f\b)", cmd):
        return "publish"
    if name == "publish_preview":
        return "publish"
    if name == "shell":
        if re.search(r"rm\s+-[a-z]*r[a-z]*f?\s+(/|~|\*|\.\s|\.\.)|git\s+push\s+.*(--force|-f\b)|gh\s+repo\s+delete|drop\s+(database|table)|mkfs|dd\s+if=|truncate\s+table|:\(\)\s*\{",
                     cmd, re.I):
            return "destructive"
        return "write"
    if name == "workspace":
        return "write" if args.get("action") in ("import", "restore") else "none"
    if name == "elevenlabs":
        return "none" if args.get("action") in ("voices", "credits") else "write"  # memakai kredit
    if name in ("semantic_search", "ocr"):
        return "none"
    if name == "huggingface":
        return "write" if args.get("action") in ("download", "space_run") else "none"
    if name in ("image_tools", "clean_audio", "local_image"):
        return "write"
    if name in ("write_files", "edit_file", "build_android", "publish_preview", "service", "database", "schedule", "android_scaffold",
                "generate_image", "http_request"):
        if name == "http_request" and str(args.get("method") or "GET").upper() == "GET":
            return "none"
        if name in ("service", "database", "schedule") and args.get("action") in ("list", "logs", "url"):
            return "none"
        return "write"
    return "none"


def run_path(rid: str) -> Path:
    return CHAT_DIR / f"{re.sub(r'[^a-z0-9]', '', rid)}.json"


def persist_run(run: dict) -> None:
    with _run_lock:
        run["rev"] = run.get("rev", 0) + 1
        run["updated"] = time.time()
        # API key model tidak ditulis ke disk (hanya di memori selama run berjalan).
        data = {k: v for k, v in run.items() if not k.startswith("_") and k not in ("endpoints", "image_endpoints", "explore_endpoints")}
        tmp = run_path(run["id"]).with_suffix(".tmp")
        tmp.write_text(json.dumps(data, ensure_ascii=False))
        os.chmod(tmp, 0o600)
        tmp.replace(run_path(run["id"]))
    live_notify()


# ---- Teks live (ala Claude): token mengalir ke aplikasi tanpa menulis disk tiap potongan ----
_live_cv = threading.Condition()


def live_notify() -> None:
    with _live_cv:
        _live_cv.notify_all()


def live_wait(timeout: float) -> None:
    with _live_cv:
        _live_cv.wait(timeout)


def persist_quiet(run: dict) -> None:
    """Simpan ke disk (cadangan bila runner restart) tanpa menaikkan rev — rev hanya untuk perubahan struktur."""
    with _run_lock:
        data = {k: v for k, v in run.items() if not k.startswith("_") and k not in ("endpoints", "image_endpoints", "explore_endpoints")}
        tmp = run_path(run["id"]).with_suffix(".tmp")
        tmp.write_text(json.dumps(data, ensure_ascii=False))
        os.chmod(tmp, 0o600)
        tmp.replace(run_path(run["id"]))


def live_push(run: dict) -> None:
    run["_trev"] = run.get("_trev", 0) + 1
    now = time.time()
    if now - run.get("_quiet_at", 0) > 3:
        run["_quiet_at"] = now
        try:
            persist_quiet(run)
        except OSError:
            pass
    live_notify()


_LIVE_KEYS = ("content", "new_string", "code", "command", "html", "text", "body", "script")


def _partial_json_str(raw: str, key: str):
    """Ambil nilai string (boleh belum selesai) dari JSON argumen tool yang masih mengalir."""
    i = raw.rfind(f'"{key}"')
    if i < 0:
        return None
    colon = raw.find(":", i + len(key) + 2)
    if colon < 0:
        return None
    j = raw.find('"', colon + 1)
    if j < 0 or raw[colon + 1:j].strip():
        return None
    out, k = [], j + 1
    while k < len(raw):
        c = raw[k]
        if c == '"':
            break
        if c == "\\":
            if k + 1 >= len(raw):
                break
            n = raw[k + 1]
            if n == "u":
                if k + 6 > len(raw):
                    break
                try:
                    out.append(chr(int(raw[k + 2:k + 6], 16)))
                except ValueError:
                    pass
                k += 6
                continue
            out.append({"n": "\n", "t": "\t", "r": "", "b": "", "f": ""}.get(n, n))
            k += 2
            continue
        out.append(c)
        k += 1
    return "".join(out)


def live_tool_view(name: str, args: str) -> dict:
    """Ringkasan tool yang sedang 'diketik' model: nama, file tujuan, dan ekor isinya."""
    v = {"name": name}
    path = _partial_json_str(args, "path") or _partial_json_str(args, "file")
    if path:
        v["path"] = path[-120:]
    for key in _LIVE_KEYS:
        val = _partial_json_str(args, key)
        if val:
            v["preview"] = val[-1800:]
            v["chars"] = len(val)
            break
    return v


def load_run(rid: str):
    with _run_lock:
        if rid in RUNS:
            return RUNS[rid]
    try:
        return json.loads(run_path(rid).read_text())
    except (OSError, ValueError):
        return None


def new_step(run, type_, title, input_="", output="", status="DONE", iteration=1, parent=None):
    st = {"id": secrets.token_hex(6), "type": type_, "title": title, "input": input_[:4000], "output": output[:4000],
          "status": status, "durationMs": 0, "iteration": iteration, "children": []}
    (parent["children"] if parent is not None else run["steps"]).append(st)
    return st


def wait_user(run, kind: str, payload: dict, timeout: int = 1800):
    """Berhenti & tunggu jawaban pengguna (izin/pertanyaan). Mengembalikan jawaban atau None bila habis waktu."""
    ev = threading.Event()
    run["_wait"] = {"event": ev, "answer": None}
    run["pending"] = {"kind": kind, **payload, "since": time.time()}
    run["status"] = "waiting_approval" if kind == "approval" else "waiting_input"
    persist_run(run)
    if time.time() - run.get("_last_poll", 0) > 8:  # aplikasi tidak sedang terbuka di chat ini
        notify("🖥️ Agent butuh izin" if kind == "approval" else "🖥️ Agent bertanya",
               payload.get("summary") or payload.get("question") or "Buka 9droid untuk menjawab",
               click=f"ninedroid://chat/{run.get('session_id', '')}", priority=4)
    deadline = time.time() + timeout
    while not ev.is_set() and time.time() < deadline:
        if run.get("_cancel"):
            break
        ev.wait(2)
    ans = run["_wait"]["answer"]
    run["pending"] = None
    run["status"] = "running"
    run.pop("_wait", None)
    persist_run(run)
    return ans


def engine_call(run, messages, tools, temperature, on_text=None, endpoints=None, deep=None):
    run_key_ctx["key"] = "9droid-" + str(run.get("session_id") or run.get("id") or "")[:40]
    eps = endpoints or (order_fastest(run["endpoints"]) if run.get("prefer_fast") else run["endpoints"])
    deep = run.get("deep_think") if deep is None else deep
    try:
        data = call_llm(eps, messages, tools, temperature=temperature, deep=deep,
                        cancel=lambda: run.get("_cancel"), on_text=on_text)
    except RuntimeError:
        # Model tanpa dukungan gambar: buang screenshot lalu coba sekali lagi.
        if not any(isinstance(m.get("content"), list) for m in messages):
            raise
        for m in messages:
            if isinstance(m.get("content"), list):
                m["content"] = "[Screenshot tidak bisa dikirim ke model ini (tidak mendukung gambar)]"
        data = call_llm(eps, messages, tools, temperature=temperature, deep=deep,
                        cancel=lambda: run.get("_cancel"), on_text=on_text)
    u = data.get("usage") or {}
    pt, ct = int(u.get("prompt_tokens") or 0), int(u.get("completion_tokens") or 0)
    run["usage"]["prompt"] += pt
    run["usage"]["completion"] += ct
    run["model"] = data.get("model") or eps[0].get("model")
    ep = next((e for e in eps if e.get("model") and e["model"] in str(run["model"])), eps[0])
    if endpoints is None and ep_window(ep) >= 8_000:
        run["_ctx_used"] = ep_window(ep)
    run["cost_usd"] = run.get("cost_usd", 0.0) + (pt * float(ep.get("price_in") or 1.0) + ct * float(ep.get("price_out") or 3.0)) / 1e6
    check_budget(run)
    return data


class BudgetStop(BaseException):
    """Turunan BaseException agar tidak tertelan oleh `except Exception` di eksekusi tool."""
    pass


def check_budget(run):
    budget = float(run.get("budget_usd") or 0)
    level = run.setdefault("_budget_level", 1)
    if budget <= 0 or run.get("cost_usd", 0) <= budget * level:
        return
    ans = wait_user(run, "approval", {
        "tool": "batas_biaya",
        "summary": f"Biaya jawaban ini sudah ${run['cost_usd']:.2f} (batas ${budget * level:.2f}). Lanjutkan?",
        "detail": f"Izinkan untuk melanjutkan hingga ${budget * (level + 1):.2f}, atau tolak untuk berhenti. Atur batas di Pengaturan → Kecerdasan agent.",
        "destructive": True})
    if ans in ("allow", "allow_tool", "allow_all"):
        run["_budget_level"] = level + 1
        return
    run["_budget_stop"] = f"batas biaya ${budget * level:.2f} tercapai"
    raise BudgetStop(run["_budget_stop"])


def msgs_size(messages) -> int:
    """Perkiraan ukuran konteks dalam karakter (gambar dihitung ±1500, bukan panjang base64-nya)."""
    total = 0
    for m in messages:
        c = m.get("content")
        if isinstance(c, list):
            total += sum(len(p.get("text", "")) if p.get("type") == "text" else 1500 for p in c if isinstance(p, dict))
        else:
            total += len(str(c or ""))
        for tc in m.get("tool_calls") or []:
            total += len(tc.get("function", {}).get("arguments") or "")
    return total


CTX_DEFAULT = 128_000  # token, bila jendela konteks model tidak diketahui
SUMMARY_MARK = "[Ringkasan progres]"


# Tabel jendela konteks (cadangan bila aplikasi tidak mengirimnya) — dicocokkan dengan nama model, pola terpanjang menang.
CTX_TABLE = [
    (r"claude", 200_000), (r"gpt-5", 400_000), (r"gpt-4\.1", 1_000_000), (r"gpt-4o|o[134]-|o[134]$", 128_000),
    (r"gemini", 1_000_000), (r"deepseek", 128_000), (r"qwen3?-coder", 256_000), (r"qwen", 128_000),
    (r"kimi|moonshot", 256_000), (r"grok-4", 256_000), (r"grok", 128_000), (r"glm-4\.[56]", 200_000), (r"glm", 128_000),
    (r"llama-?4", 1_000_000), (r"llama", 128_000), (r"mistral|codestral|devstral", 128_000), (r"minimax", 1_000_000),
    (r"gpt-oss", 128_000), (r"hermes", 128_000),
]


def model_window(model: str) -> int:
    m = str(model or "").lower()
    best = (0, 0)
    for pat, win in CTX_TABLE:
        hit = re.search(pat, m)
        if hit and len(hit.group(0)) > best[0]:
            best = (len(hit.group(0)), win)
    return best[1]


def ep_window(ep: dict) -> int:
    v = int((ep or {}).get("context_window") or 0)
    return v if v >= 8_000 else model_window((ep or {}).get("model"))


def ctx_window(run, agent=None) -> int:
    """Ala Hermes: jendela konteks model UTAMA yang benar-benar melayani (bukan yang terkecil di grup)."""
    v = int((agent or {}).get("context_window") or 0)
    if v >= 8_000:
        return v
    if (agent or {}).get("_endpoints"):
        v = ep_window(agent["_endpoints"][0])
        if v >= 8_000:
            return v
    v = int(run.get("_ctx_used") or 0) or (ep_window(run["endpoints"][0]) if run.get("endpoints") else 0) \
        or int(run.get("context_window") or 0)
    return v if v >= 8_000 else CTX_DEFAULT


def ctx_threshold(win: int) -> int:
    """Ambang pemadatan ala Hermes: 50%, tetapi minimal 75% untuk jendela < 512K (jarang memadatkan → jarang lupa)."""
    return int(win * (0.50 if win >= 512_000 else 0.75))


def _tail_start(messages, budget_tokens: int) -> int:
    """Awal ekor yang dilindungi (±budget token terakhir), tidak memotong pasangan tool_call/hasil, min. 1 pesan pengguna."""
    size, i = 0, len(messages)
    while i > 2 and size / 3.5 < budget_tokens:
        i -= 1
        size += msgs_size([messages[i]])
    while i > 2 and messages[i].get("role") == "tool":
        i -= 1
    if not any(m.get("role") == "user" for m in messages[i:]):
        k = max((n for n, m in enumerate(messages) if m.get("role") == "user" and n >= 2), default=i)
        i = min(i, k)
    return max(i, 2)


def _tool_names(messages) -> dict:
    """tool_call_id → (nama tool, argumen singkat)."""
    out = {}
    for m in messages:
        for c in m.get("tool_calls") or []:
            fn = c.get("function") or {}
            try:
                a = json.loads(fn.get("arguments") or "{}")
            except ValueError:
                a = {}
            arg = ""
            if isinstance(a, dict):
                arg = str(a.get("command") or a.get("path") or a.get("query") or a.get("url") or a.get("action") or "")
            out[c.get("id", "")] = (fn.get("name") or "tool", re.sub(r"\s+", " ", arg)[:140])
    return out


def _digest(content: str) -> str:
    """Jejak satu baris hasil tool: exit code, baris error, dan baris terakhir — agent tahu hasilnya tanpa menjalankan ulang."""
    lines = [l.strip() for l in content.splitlines() if l.strip()]
    bits = []
    ex = re.search(r"exit(?:_| )code[:= ]+(-?\d+)", content, re.I)
    if ex:
        bits.append(f"exit {ex.group(1)}")
    errs = [l[:160] for l in lines if re.search(r"(?i)error|gagal|exception|failed|traceback", l)][:2]
    if errs:
        bits.append("error: " + " | ".join(errs))
    if lines:
        bits.append("akhir: " + lines[-1][:160])
    return f"{len(content)} karakter" + ("; " + "; ".join(bits) if bits else "")


def archive_tool_results(run, messages, upto: int, keep_recent_assistant: int = 0) -> int:
    """Simpan hasil tool lama yang panjang ke /work/.9droid/pruned/ lalu ganti dengan jejak singkat + lokasi arsip
    (ala cache/pruned Hermes) — bisa dibaca ulang dengan read_file, tidak perlu menjalankan ulang perintahnya."""
    names = _tool_names(messages)
    try:
        d = ws_path(run["workspace"]) / ".9droid" / "pruned"
        d.mkdir(parents=True, exist_ok=True)
        if not run.get("_arch_clean"):
            run["_arch_clean"] = True
            for old_ in d.iterdir():  # arsip lebih dari 7 hari dibuang
                if time.time() - old_.stat().st_mtime > 7 * 86_400:
                    old_.unlink(missing_ok=True)
    except Exception:
        d = None
    n = 0
    for m in messages[1:upto]:
        c = m.get("content") if m.get("role") == "tool" else None
        if not isinstance(c, str) or len(c) <= 200 or c.startswith(("[Arsip hasil tool", "[Hasil tool lama")):
            continue
        tool, arg = names.get(m.get("tool_call_id", ""), ("tool", ""))
        where = ""
        if d is not None:
            run["_arch_n"] = int(run.get("_arch_n") or 0) + 1
            f = d / f"{run['id']}-{run['_arch_n']}.txt"
            try:
                f.write_text(f"# {tool} {arg}\n\n{c}")
                where = f" · arsip lengkap: /work/.9droid/pruned/{f.name}"
            except OSError:
                pass
        m["content"] = f"[Arsip hasil tool] {tool}({arg}) → {_digest(c)}{where}. Sudah dijalankan — jangan ulangi; baca arsipnya bila butuh detail."
        n += 1
    return n


def compact_context(run, messages, agent, scope, it, last_prompt_tokens=0) -> bool:
    """Pemadatan ala Hermes: ambang 50% (min. 75% untuk jendela < 512K) dari model utama.
    Bagian tengah SELALU diringkas dari hasil aslinya (tidak pernah dikosongkan tanpa ringkasan); hasil tool lama
    diarsipkan ke file dan diganti jejak satu baris. Gagal meringkas → cadangan: arsip + jejak saja."""
    win = ctx_window(run, agent)
    trigger = ctx_threshold(win)
    cur = max(int(last_prompt_tokens or 0), int(msgs_size(messages) / 3.5))
    if cur <= trigger:
        return False
    last = run.setdefault("_sum_at", {}).get(scope, -99)
    if it - last < 2:
        return False
    run["_sum_at"][scope] = it
    tail_budget = min(max(int(win * 0.025), 10_000), 25_000, int(trigger * 0.4))
    ts = _tail_start(messages, tail_budget)
    if not summarize_middle(run, messages, agent, ts):
        n = archive_tool_results(run, messages, ts)
        if n:
            new_step(run, "ROUTING", "🗜️ Konteks dirapikan", output=f"Ringkasan gagal dibuat — {n} hasil tool lama diarsipkan "
                     "(jejak singkat + file arsip tetap ada).")
    # Hasil tool yang sangat panjang di ekor (sudah dijawab model) ikut dijadikan jejak + arsip.
    ts2 = _tail_start(messages, tail_budget)
    last_asst = max((i for i, m in enumerate(messages) if m.get("role") == "assistant"), default=0)
    names = _tool_names(messages)
    for i in range(ts2, last_asst):
        m = messages[i]
        if m.get("role") == "tool" and isinstance(m.get("content"), str) and len(m["content"]) > 6_000:
            holder = [{"role": "assistant", "tool_calls": [{"id": m.get("tool_call_id", ""), "function": {
                "name": names.get(m.get("tool_call_id", ""), ("tool", ""))[0],
                "arguments": json.dumps({"command": names.get(m.get("tool_call_id", ""), ("", ""))[1]})}}]}, m]
            archive_tool_results(run, holder, 2)
    run.setdefault("_pruned_at", {})[scope] = it
    return True


ANCHOR_RX = re.compile(r"(/work/[\w./@+-]+|https?://[^\s)\]\"']+|\b[0-9a-f]{7,40}\b(?=.*commit)|#\d{2,6}\b|v\d+\.\d+\.\d+)")


def _anchors(middle) -> list:
    """Indeks jangkar ala Hermes: path, URL, versi, nomor PR/issue, dan baris error dari bagian yang diringkas."""
    seen, out = set(), []
    for m in middle:
        c = str(m.get("content") or "")
        for x in ANCHOR_RX.findall(c):
            x = x.rstrip(".,;:")
            if x not in seen and len(x) > 4 and "/.9droid/" not in x:
                seen.add(x)
                out.append(x)
        if m.get("role") == "tool":
            for l in c.splitlines():
                l = l.strip()
                if re.search(r"(?i)\b(error|exception|traceback|failed|gagal)\b", l) and l[:160] not in seen:
                    seen.add(l[:160])
                    out.append("⚠ " + l[:160])
    return out[-60:]


def _sample(text: str, limit: int) -> str:
    """Potong teks panjang dengan mengambil awal + akhir (bagian tengah disampel), bukan hanya awalnya."""
    if len(text) <= limit:
        return text
    h = int(limit * 0.6)
    return text[:h] + f"\n…[{len(text) - limit} karakter disampel]…\n" + text[-(limit - h):]


def summarize_middle(run, messages, agent=None, tail_start=None) -> bool:
    """Ringkasan terstruktur ala Hermes untuk bagian tengah: diperbarui (bukan dari nol), dibuat dari hasil ASLI tool,
    ditambah log sesi, indeks jangkar, dan semua pesan pengguna apa adanya. Hasil tool asli diarsipkan ke file."""
    if len(messages) < 6:
        return False
    ts = tail_start if tail_start is not None else _tail_start(messages, 15_000)
    head, middle, tail = messages[:2], messages[2:ts], messages[ts:]
    if len(middle) < 3:
        return False
    win = ctx_window(run, agent)
    prev = next((str(m.get("content")) for m in middle if str(m.get("content") or "").startswith(SUMMARY_MARK)), "")
    names = _tool_names(messages)
    body = [m for m in middle if not str(m.get("content") or "").startswith(SUMMARY_MARK)]
    per = max(1200, min(6000, int(160_000 / max(1, len(body)))))
    rows = []
    for m in body:
        role = m.get("role")
        c = str(m.get("content") or "") if not isinstance(m.get("content"), list) else "[gambar]"
        if role == "tool":
            tool, arg = names.get(m.get("tool_call_id", ""), ("tool", ""))
            rows.append(f"HASIL {tool}({arg}):\n{_sample(c, per)}")
        elif role == "assistant":
            calls = ", ".join(f"{names.get(x.get('id', ''), ('?', ''))[0]}({names.get(x.get('id', ''), ('', ''))[1]})"
                              for x in m.get("tool_calls") or [])
            rows.append("AGENT: " + _sample(c, per) + (f"\n→ memanggil: {calls}" if calls else ""))
        else:
            rows.append(f"{str(role).upper()}: {_sample(c, per)}")
    transcript = _sample("\n\n".join(rows), 200_000)
    content_tokens = msgs_size(body) / 3.5
    budget = int(max(2_000, min(content_tokens * 0.20, min(win * 0.05, 12_000))))
    words = max(400, int(budget / 1.4))
    try:
        data = engine_call(run, [{"role": "system", "content": (
            f"Kamu memadatkan riwayat kerja agent supaya ia bisa melanjutkan TANPA mengulang pekerjaan. Maks ±{words} kata. "
            "Pakai PERSIS bagian berikut:\n## Tujuan\n## Batasan & Preferensi\n## Progres\n### Selesai\n### Sedang dikerjakan\n"
            "### Terhambat\n## Keputusan Penting\n## File Relevan (path persis; tandai dibaca/dibuat/diubah + isi penting)\n"
            "## Perintah yang Sudah Dijalankan (perintah → hasil singkat; agar tidak diulang)\n## Langkah Berikutnya\n"
            "## Konteks Kritis (nilai, ID, pesan error persis, konfigurasi)\n## Log Sesi (kronologis singkat)\n"
            "Jangan menambah info yang tidak ada di riwayat."
            + (" Ada ringkasan sebelumnya: PERBARUI — pindahkan yang sudah tuntas dari Sedang dikerjakan ke Selesai, tambah "
               "progres baru, buang detail usang." if prev else ""))},
            {"role": "user", "content": (("Ringkasan sebelumnya:\n" + prev + "\n\nRiwayat baru:\n") if prev else "") + transcript}],
            [], 0.2, endpoints=run.get("explore_endpoints") or order_fastest(run["endpoints"]), deep=False)
        summary = (data["choices"][0]["message"].get("content") or "").strip()
    except Exception:
        return False
    if len(summary) < 40:
        return False
    # Hasil asli diarsipkan sebelum bagian tengah dibuang (bisa dibaca ulang dengan read_file).
    archive_tool_results(run, messages, ts)
    users = [str(m.get("content") or "") for m in body if m.get("role") == "user"
             and not str(m.get("content") or "").startswith("[Sistem]")]
    anchors = _anchors(body)
    files = session_files(run.get("session_id") or "")[-40:]
    todo = run.get("todos_text") or ""
    extra = ""
    if users:
        extra += "\n\n## Pesan Pengguna (apa adanya)\n" + "\n".join("> " + _sample(u, 1500).replace("\n", "\n> ") for u in users[-12:])
    if anchors:
        extra += "\n\n## Indeks Jangkar\n" + "\n".join("- " + a for a in anchors)
    if files:
        extra += "\n\n## File Sesi Ini\n" + "\n".join("- " + f for f in files)
    if todo:
        extra += f"\n\n## Daftar Tugas\n{todo}"
    extra += "\n\n(Hasil tool lama diarsipkan di /work/.9droid/pruned/ — baca dengan read_file bila butuh detail; jangan jalankan ulang " \
             "perintah yang tercatat sudah berhasil. Detail percakapan lama juga bisa dicari dengan search_past_chats.)"
    messages[:] = head + [{"role": "assistant", "content": SUMMARY_MARK + "\n" + summary + extra},
                          {"role": "user", "content": "[Sistem] Riwayat lama sudah dipadatkan. Lanjutkan dari Langkah Berikutnya — jangan "
                                                      "mengulang yang sudah Selesai; edit file yang ada, jangan membuat salinan baru."}] + tail
    new_step(run, "ROUTING", "🗜️ Konteks dipadatkan", output=f"Bagian tengah ({len(body)} pesan) diringkas ala Hermes: tujuan, progres, "
             f"keputusan, file, perintah yang sudah jalan, log sesi + {len(users)} pesanmu apa adanya, {len(anchors)} jangkar. "
             "Hasil tool asli diarsipkan.")
    return True


def tool_run_script(run, agent, args, depth, step) -> str:
    """Ala execute_code Hermes: skrip Python di container memanggil tool lewat soket Unix; hanya stdout yang kembali."""
    import socketserver
    code = str(args.get("code") or "")
    if not code.strip():
        return "Error: code kosong."
    ws = run["workspace"]
    base = ws_path(ws)
    tok = secrets.token_hex(5)
    d = base / ".9droid"
    d.mkdir(parents=True, exist_ok=True)
    sock_host, script_host = d / f"rpc-{tok}.sock", d / f"script-{tok}.py"
    inner = (lambda p: str(p)) if NO_DOCKER else (lambda p: "/work/" + str(p.relative_to(base)))
    calls = {"n": 0}
    scope_mode = run.get("approval_mode", "auto")

    class H(socketserver.StreamRequestHandler):
        def handle(self):
            res = {}
            try:
                req = json.loads(self.rfile.readline().decode() or "{}")
                name, a = str(req.get("tool") or ""), req.get("args") or {}
                calls["n"] += 1
                lvl = risk_of(name, a) if isinstance(a, dict) else "none"
                if calls["n"] > 50:
                    res = {"error": "batas 50 panggilan tool per skrip tercapai"}
                elif name not in SCRIPT_TOOLS or not isinstance(a, dict):
                    res = {"error": f"tool '{name}' tidak bisa dipanggil dari skrip. Tersedia: {', '.join(sorted(SCRIPT_TOOLS))}"}
                elif lvl in ("destructive", "publish") and scope_mode != "full":
                    res = {"error": "tindakan ini butuh izin pengguna — jalankan lewat tool biasa, bukan dari skrip"}
                else:
                    t0 = time.time()
                    st = new_step(run, "TOOL_CALL", name, input_=json.dumps(a, ensure_ascii=False)[:1500], status="RUNNING", parent=step)
                    try:
                        out = str(exec_tool(run, agent, name, a, depth, st))
                        st.update(output=out[:2000], status="DONE")
                        res = {"result": out}
                    except Exception as e:
                        st.update(output=str(e)[:2000], status="ERROR")
                        res = {"error": str(e)}
                    st["durationMs"] = int((time.time() - t0) * 1000)
            except Exception as e:
                res = {"error": f"permintaan tidak valid: {e}"}
            self.wfile.write(json.dumps(res, ensure_ascii=False).encode())

    srv = socketserver.ThreadingUnixStreamServer(str(sock_host), H)
    srv.daemon_threads = True
    os.chmod(sock_host, 0o777)
    th = threading.Thread(target=srv.serve_forever, daemon=True)
    th.start()
    try:
        script_host.write_text(SCRIPT_PRELUDE % inner(sock_host) + code)
        try:
            r = exec_raw(ws, ["timeout", "-k", "5", "300", "python3", inner(script_host)], timeout=320)
            out, err, rc = r.stdout or "", r.stderr or "", r.returncode
        except subprocess.TimeoutExpired:
            out, err, rc = "", "Skrip dihentikan: melewati 5 menit.", 124
    finally:
        srv.shutdown()
        srv.server_close()
        for f in (sock_host, script_host):
            try:
                f.unlink()
            except OSError:
                pass
    if len(out) > 50_000:
        out = out[:40_000] + f"\n…[stdout dipangkas: {len(out)} karakter]…\n" + out[-10_000:]
    res = out.strip() or "(skrip tidak mencetak apa pun — gunakan print() untuk hasil)"
    res += f"\n[{calls['n']} panggilan tool · exit {rc}]"
    if rc != 0 and err.strip():
        res += "\nstderr:\n" + err[-10_000:]
    return res


def tool_skill_manage(run, args) -> str:
    action = str(args.get("action") or "")
    name = re.sub(r"[^a-z0-9-]+", "-", str(args.get("name") or "").lower().lstrip("/")).strip("-")[:30]
    if not name:
        return "Error: name wajib."
    skills = run.setdefault("skills", [])
    cur = next((x for x in skills if x.get("name") == name), None)
    if action == "create":
        instr = str(args.get("instructions") or "").strip()
        desc = str(args.get("description") or "").strip()[:300]
        if not instr or not desc:
            return "Error: description & instructions wajib untuk create."
        summary, detail = f"Simpan skill baru /{name}: {desc}", instr[:3000]
        op = {"action": "create", "name": name, "description": desc, "instructions": instr[:60_000]}
    elif action == "patch":
        if not cur:
            return f"Skill /{name} tidak ada. Pakai action=create."
        old, new = str(args.get("old_text") or ""), str(args.get("new_text") or "")
        if not old or old not in (cur.get("instructions") or ""):
            return "Error: old_text tidak ditemukan persis di instruksi skill."
        summary, detail = f"Perbarui skill /{name}", f"- {old[:1400]}\n+ {new[:1400]}"
        op = {"action": "patch", "name": name, "old_text": old, "new_text": new}
    else:
        return "Error: action harus create atau patch."
    ans = wait_user(run, "approval", {"tool": "skill_manage", "summary": summary, "detail": detail, "destructive": False})
    if ans not in ("allow", "allow_tool", "allow_all"):
        return "Pengguna tidak menyetujui perubahan skill. Lanjutkan tanpa menyimpannya."
    run.setdefault("skill_ops", []).append(op)
    if action == "create":
        skills[:] = [x for x in skills if x.get("name") != name] + [{"name": name, "instructions": op["instructions"]}]
        return f"Skill /{name} disimpan — bisa dipanggil lagi lewat load_skill atau /{name}."
    cur["instructions"] = cur["instructions"].replace(op["old_text"], op["new_text"], 1)
    return f"Skill /{name} diperbarui."


def exec_tool(run, agent, name, args, depth, parent_step):
    mcp = (run.get("_mcp_map") or {}).get(name)
    if mcp:
        out = mcp_call(mcp["server"], mcp["tool"], args)
        for im in out.get("images", [])[:2]:
            run.setdefault("_vision", []).append(im)
        return out["text"]
    if name == "search_knowledge":
        return knowledge_search(run.get("_knowledge") or [], str(args.get("query") or ""))
    scope = f"{depth}:{agent.get('name', '')}"
    if name == "find_tools":
        return find_tools(run, scope, args)
    if name in ((run.get("_deferred") or {}).get(scope) or []) and name not in _loaded(run, scope):
        _loaded(run, scope).append(name)  # dipanggil langsung tanpa dimuat: tetap dijalankan & tetap aktif
    if name == "explore":
        return explore(run, agent, args, depth, parent_step)
    if name in ("read_file", "edit_file", "grep", "glob", "write_files"):
        args["workspace"] = run["workspace"]
    if name == "edit_file":
        out = tool_edit_file(args, run, scope)
        if out.startswith("✓"):
            run["_wrote"] = True
            record_session_files(run, [str(args.get("path", ""))])
            out += syntax_check(ws_path(run["workspace"]), [str(args.get("path", ""))])
            index_soon(run["workspace"])
        return out
    if name == "read_file":
        # Pelacakan file yang sudah dibaca (ala Claude): bacaan identik yang isinya masih ada di konteks tidak dikirim ulang.
        try:
            tgt = safe_join(ws_path(run["workspace"]), str(args.get("path") or "").removeprefix("/work/").lstrip("/"))
            st = tgt.stat() if tgt.is_file() else None
        except (ValueError, OSError):
            tgt, st = None, None
        seen_all = run.setdefault("_seen", {}).setdefault(scope, {})
        if st is not None:
            key, sig, rng = str(tgt), (st.st_mtime_ns, st.st_size), (args.get("offset"), args.get("limit"), args.get("pages"))
            prev = seen_all.get(key)
            now_it = (run.get("_iter") or {}).get(scope, 0)
            if prev and prev["sig"] == sig and prev.get("args") == rng and prev.get("it", -1) >= 0 \
                    and now_it - prev["it"] <= 6 and (run.get("_pruned_at") or {}).get(scope, -1) < prev["it"] \
                    and tgt.suffix.lower() not in DOC_EXT | {".png", ".jpg", ".jpeg", ".webp", ".gif"}:
                return (f"[Tidak dikirim ulang] /work/{_relpath(ws_path(run['workspace']), tgt)} belum berubah sejak kamu baca di langkah "
                        f"{prev['it']} — isinya masih ada di atas. Lanjutkan dengan isi itu.")
            seen_all[key] = {"sig": sig, "it": now_it, "args": rng}
    if name in HANDLERS and name in CORE_RUNNER:
        # Workspace dikunci ke workspace chat/proyek ini — agent tidak bisa "nyasar" ke folder lain.
        if name not in ("job_status", "database", "schedule") and args.get("workspace") != "_uploads":
            if args.get("workspace") and ws_name(args["workspace"]) != run["workspace"]:
                new_step(run, "ROUTING", "Workspace dikunci", output=f"Agent meminta '{args['workspace']}', tetap dipakai '{run['workspace']}'.",
                         parent=parent_step)
            args["workspace"] = run["workspace"]
        t_call = time.time()
        pre_new = set()
        if name == "write_files":
            fl0 = args.get("files") or []
            for f0 in ([fl0] if isinstance(fl0, dict) else fl0):
                if isinstance(f0, dict) and f0.get("canvas_id"):
                    cv = (run.get("canvases") or {}).get(str(f0["canvas_id"]))
                    if not cv:
                        return f"Error: kanvas {f0['canvas_id']} tidak ditemukan."
                    f0["content"] = cv.get("content") or ""
                    f0.pop("canvas_id")
            for f0 in ([fl0] if isinstance(fl0, dict) else fl0):
                if isinstance(f0, dict):
                    rel0 = _norm_rel(str(f0.get("path", "")))
                    try:
                        if not safe_join(ws_path(run["workspace"]), rel0).exists():
                            pre_new.add(rel0)
                    except ValueError:
                        pass
        out = HANDLERS[name](args)
        if name == "write_files" and isinstance(out, str):
            if pre_new:
                out += duplicate_hint(ws_path(run["workspace"]), sorted(pre_new))
            fl1 = args.get("files") or []
            out += syntax_check(ws_path(run["workspace"]), [str(f1.get("path", "")) for f1 in ([fl1] if isinstance(fl1, dict) else fl1)
                                                           if isinstance(f1, dict) and not f1.get("base64")])
        if name == "shell" and isinstance(out, str) and not READONLY_SHELL.match(str(args.get("command") or "")):
            # File yang dibuat lewat shell (cat > x, python, unzip, …) ikut dicatat — tidak hilang setelah konteks dipadatkan.
            try:
                base_ = ws_path(run["workspace"])
                ch = changed_files(base_, t_call)
                if ch:
                    before = set(_norm_rel(x.split(":/work/", 1)[-1]) for x in session_files(run.get("session_id") or ""))
                    record_session_files(run, ch)
                    out += "\n[File baru/berubah: " + ", ".join("/work/" + c for c in ch[:15]) + (" …" if len(ch) > 15 else "") + "]"
                    out += duplicate_hint(base_, ch, fresh={c for c in ch if c not in before})
            except Exception:
                pass
        if name == "write_files":
            fl = args.get("files") or []
            paths_ = [str(f.get("path", "")) for f in ([fl] if isinstance(fl, dict) else fl) if isinstance(f, dict)]
            record_session_files(run, paths_)
            for p_ in paths_:  # file yang ditulis agent sendiri dianggap sudah diketahui isinya → boleh langsung edit_file
                try:
                    t_ = safe_join(ws_path(run["workspace"]), p_.removeprefix("/work/").lstrip("/"))
                    st_ = t_.stat()
                    run.setdefault("_seen", {}).setdefault(scope, {})[str(t_)] = {"sig": (st_.st_mtime_ns, st_.st_size), "it": -1, "args": None}
                except (ValueError, OSError):
                    pass
        elif name == "workspace" and args.get("action") == "import" and args.get("path"):
            record_session_files(run, [str(args["path"])])
        elif name == "shell" and not READONLY_SHELL.match(str(args.get("command") or "")):
            run["_wrote"] = True
        if run.get("_wrote") and name in ("write_files", "shell", "android_scaffold"):
            index_soon(run["workspace"])
        if isinstance(out, dict):
            for im in out.get("images", [])[:2]:
                run.setdefault("_vision", []).append(im)
            for w, rel, label in out.get("chat_images", []):
                run.setdefault("images", []).append({"ws": w, "path": rel, "prompt": label})
            for op in out.get("canvas_ops", []):
                run["canvas_ops"] = [o for o in run.get("canvas_ops", []) if o["id"] != op["id"]] + [op]
            for w, rel, label in out.get("chat_audio", []):
                run.setdefault("audio", []).append({"ws": w, "path": rel, "name": label})
            if out.get("chat_images") or out.get("chat_audio"):
                run["_wrote"] = True
            out = out.get("text", "")
        return out
    simple = {"web_search": lambda a: _web_cached("s", a, tool_web_search), "web_fetch": lambda a: _web_cached("f", a, tool_web_fetch), "http_request": tool_http_request,
              "calculator": tool_calculator, "android_scaffold": tool_android_scaffold}
    if name in simple:
        if name == "android_scaffold":
            args["workspace"] = run["workspace"]
            run["_wrote"] = True
        return simple[name](args)
    if name == "run_javascript":
        args["workspace"] = run["workspace"]
        return tool_run_javascript(args)
    if name == "generate_image":
        args["workspace"] = run["workspace"]
        return tool_generate_image(args, run)
    if name == "search_past_chats":
        return tool_search_past_chats(args)
    if name == "elevenlabs":
        args["workspace"] = run["workspace"]
        if args.get("action") not in ("voices", "credits"):
            run["_wrote"] = True
        return tool_elevenlabs(args, run)
    if name == "update_todos":
        todos = args.get("todos") or []
        if isinstance(todos, str):
            todos = json.loads(todos)
        box = {"done": "[x]", "in_progress": "[~]"}
        run["todos_text"] = "\n".join(f"{box.get(t.get('status'), '[ ]')} {t.get('text', '')}" for t in todos if isinstance(t, dict))
        return "Daftar tugas:\n" + run["todos_text"]
    if name == "memory":
        op = {"action": args.get("action"), "text": args.get("text"), "id": args.get("id")}
        run.setdefault("memory_ops", []).append(op)
        return "Ingatan diperbarui." if op["action"] != "save" else f"Tersimpan di ingatan: {op['text']}"
    if name == "canvas":
        return canvas_op(run, args)
    if name == "run_script":
        return tool_run_script(run, agent, args, depth, parent_step)
    if name == "skill_manage":
        return tool_skill_manage(run, args)
    if name == "load_skill":
        sk = next((s for s in run.get("skills", []) if s.get("name") == str(args.get("name", "")).strip("/")), None)
        return f"Instruksi skill /{sk['name']}:\n{sk['instructions']}" if sk else "Skill tidak ditemukan."
    if name == "ask_user":
        opts = args.get("options") or []
        if isinstance(opts, str):
            opts = [o.strip() for o in re.split(r"[\n;|]", opts) if o.strip()]
        ans = wait_user(run, "question", {"question": str(args.get("question") or ""), "options": opts[:6],
                                          "multiple": bool(args.get("multiple"))})
        return f"Jawaban pengguna: {ans}" if ans else "Pengguna tidak menjawab. Ambil asumsi paling wajar, sebutkan, lalu lanjutkan."
    if name == "delegate_to_agent":
        return delegate(run, agent, args, depth, parent_step)
    return f"Tool '{name}' tidak tersedia di mode VPS."


def _pg_codemap(ws: str) -> dict:
    """Peta kode sederhana: file sumber + hubungan import antar-file (heuristik nama)."""
    base = ws_path(ws)
    exts = {".kt", ".java", ".py", ".js", ".jsx", ".ts", ".tsx", ".vue", ".svelte", ".go", ".rs", ".php", ".dart", ".swift", ".html", ".css"}
    skip = {"node_modules", ".git", "build", "dist", ".gradle", "__pycache__", ".venv", "venv", ".next", ".idea"}
    files = []
    for f in sorted(base.rglob("*")):
        if len(files) >= 80:
            break
        rel = f.relative_to(base)
        if f.is_file() and f.suffix.lower() in exts and not any(p in skip or p.startswith(".") for p in rel.parts[:-1]):
            files.append(rel)
    stems = {}
    for r in files:
        stems.setdefault(r.stem, str(r))
    nodes, edges = [], []
    for r in files:
        group = r.parts[0] if len(r.parts) > 1 else "/"
        nodes.append({"id": str(r), "label": r.name, "group": group, "path": str(r)})
        try:
            txt = (base / r).read_text(errors="ignore")[:60000]
        except OSError:
            continue
        seen = set()
        for line in txt.splitlines():
            l = line.strip()
            if not (l.startswith(("import ", "from ", "#include", "require(", "use ")) or " from " in l or "require(" in l or "<script" in l or "<link" in l):
                continue
            for tok in re.findall(r"[A-Za-z_][A-Za-z0-9_]*", l):
                tgt = stems.get(tok)
                if tgt and tgt != str(r) and tgt not in seen:
                    seen.add(tgt)
                    edges.append([str(r), tgt, ""])
    return {"nodes": nodes, "edges": edges[:300], "root": ws}


def _pg_fill(run, template: str, data: dict) -> dict:
    ws = run.get("workspace") or "default"
    data = dict(data or {})
    if template == "codemap" and not data.get("nodes"):
        data.update(_pg_codemap(ws))
    elif template == "diff" and not data.get("diff"):
        r = exec_raw(ws, ["sh", "-c", "git diff HEAD 2>/dev/null || git diff 2>/dev/null"], timeout=60)
        data["diff"] = clip(r.stdout or "", 200_000)
        if not data["diff"].strip():
            raise ValueError("Tidak ada perubahan git di workspace (git diff kosong). Kirim data.diff sendiri.")
    elif template == "chart" and data.get("path") and not data.get("csv"):
        f = safe_join(ws_path(ws), str(data["path"]))
        data["csv"] = f.read_text(errors="ignore")[:300_000]
        data.setdefault("name", f.name)
    elif template == "responsive" and data.get("path") and not data.get("url"):
        f = safe_join(ws_path(ws), str(data["path"]))
        if f.is_dir():
            f = f / "index.html"
        if not f.is_file():
            raise ValueError(f"File tidak ada: {data['path']}")
        sub = str(f.parent.resolve().relative_to(ws_path(ws).resolve()))
        key = f"{ws}/{'' if sub == '.' else sub}".rstrip("/")
        data["url"] = f"{public_url()}/live/{sign('live:' + key)}/{key}/{urllib.parse.quote(f.name)}"
    elif template == "review-doc" and not data.get("suggestions"):
        raise ValueError("review-doc butuh data.suggestions: [{id, before, after, reason}]")
    elif template == "custom" and not data.get("html"):
        raise ValueError("custom butuh data.html (satu file HTML)")
    return data


def _canvas_key(title) -> tuple:
    noise = {"versi", "version", "revisi", "final", "baru", "new", "update", "perbaikan", "ulang", "lengkap"}
    return tuple(sorted({w for w in re.findall(r"\w+", str(title or "").lower()) if w not in noise and not re.fullmatch(r"v\d+", w)}))


def canvas_op(run, a):
    action = str(a.get("action") or "create")
    if str(a.get("type") or "") == "playground" and action != "edit":
        tpl = str(a.get("template") or "custom")
        if tpl not in PLAYGROUND_TEMPLATES:
            return f"template tidak dikenal: {tpl}. Pilihan: {', '.join(PLAYGROUND_TEMPLATES)}"
        data = a.get("data") if isinstance(a.get("data"), dict) else {}
        try:
            data = _pg_fill(run, tpl, data)
        except (ValueError, OSError, subprocess.TimeoutExpired) as e:
            return f"Playground gagal disiapkan: {e}"
        a = dict(a, content=json.dumps({"template": tpl, "data": data}, ensure_ascii=False))
    canv = run.setdefault("canvases", {})
    cid = str(a.get("id") or "")
    if action == "read":
        if cid not in canv:
            return f"Kanvas {cid} tidak ditemukan."
        lines = str(canv[cid].get("content") or "").splitlines()
        lo = max(1, int(a.get("start_line") or 1))
        hi = min(len(lines), int(a.get("end_line") or len(lines)))
        out, size, i = [], 0, lo
        while i <= hi and (not out or size + len(lines[i - 1]) < 28_000):
            out.append(lines[i - 1])
            size += len(lines[i - 1]) + 1
            i += 1
        return f"Kanvas {cid} — baris {lo}–{i - 1} dari {len(lines)}:\n" + "\n".join(out)[:30_000] + (f"\n…lanjutkan dengan start_line={i}" if i <= hi else "")
    reject_marker(a.get("content"))
    reject_marker(a.get("new_text"))
    if a.get("path") and not a.get("content"):
        f_ = safe_join(ws_path(run["workspace"]), str(a["path"]).removeprefix("/work/").lstrip("/"))
        if not f_.is_file():
            return f"Error: file {a['path']} tidak ditemukan."
        a = dict(a, content=f_.read_text(errors="replace")[:1_000_000])
        if not a.get("type") and f_.suffix.lower() in (".html", ".htm"):
            a["type"] = "html"
    if action == "create" and not cid and str(a.get("title") or "Kanvas") != "Kanvas" and a.get("type") != "playground":
        # Kanvas yang sama dibuat ulang → perbarui yang ada, bukan kartu baru.
        same = [c for c in canv.values() if _canvas_key(c.get("title")) == _canvas_key(a["title"]) and c.get("type") == (a.get("type") or "markdown")]
        if same:
            cid = same[-1]["id"]
    if action == "create" or not cid:
        cid = cid or secrets.token_hex(4)
        canv[cid] = {"id": cid, "title": a.get("title") or "Kanvas", "type": a.get("type") or "markdown",
                     "language": a.get("language") or "", "content": str(a.get("content") or "")}
    else:
        cur = canv.get(cid) or {"id": cid, "title": a.get("title") or "Kanvas", "type": a.get("type") or "markdown",
                                "language": a.get("language") or "", "content": ""}
        if action == "edit":
            old, new = str(a.get("old_text") or ""), str(a.get("new_text") or "")
            n = cur["content"].count(old) if old else 0
            if n != 1:
                return "Error: old_text tidak ditemukan persis/unik di kanvas; baca bagiannya dengan action=read lalu coba lagi."
            cur["content"] = cur["content"].replace(old, new)
        elif action == "append":
            cur["content"] = join_text(cur["content"], str(a.get("content") or ""))
        else:
            cur["content"] = str(a.get("content") or "")
        if a.get("title"):
            cur["title"] = a["title"]
        canv[cid] = cur
    run.setdefault("canvas_ops", [])
    run["canvas_ops"] = [o for o in run["canvas_ops"] if o["id"] != cid] + [dict(canv[cid])]
    return f"Kanvas \"{canv[cid]['title']}\" (id={cid}) tampil untuk pengguna. Di chat cukup ringkas isinya."


def delegate(run, agent, a, depth, parent_step):
    if depth >= 2:
        return "Delegasi bertingkat tidak diizinkan. Kerjakan langsung."
    target = str(a.get("agent") or "").strip().lower()
    task = str(a.get("task") or "")
    agents = run.get("agents") or []
    sub = next((x for x in agents if x["name"].lower() == target), None) or next((x for x in agents if target in x["name"].lower()), None)
    if not sub:
        return "Agent tidak ditemukan. Pilihan: " + ", ".join(x["name"] for x in agents)
    if sub["name"] == agent["name"]:
        return "Tidak bisa mendelegasikan ke diri sendiri."
    step = new_step(run, "TOOL_CALL", f"{sub.get('emoji', '')} {sub['name']}".strip(), input_=task, status="RUNNING", parent=parent_step)
    sub_agent = dict(sub, system=sub["system"] + "\n\nKamu dipanggil agent lain sebagai sub-agent. Kerjakan tugasnya lalu laporkan hasil ringkas & konkret.")
    text = agent_loop(run, sub_agent, [{"role": "user", "content": task}], depth + 1, step)
    step["status"] = "DONE"
    step["output"] = text[:4000]
    return text


# ---------------------------------------------------------------------------
# Cara kerja ala Claude: edit presisi, alat cari khusus, sub-agent Penjelajah, pelacakan file yang dibaca.
# ---------------------------------------------------------------------------
SEARCH_SKIP = {".git", "node_modules", "build", ".gradle", "dist", ".venv", "venv", "__pycache__", ".next", ".idea",
               ".9droid-tmp", ".9droid-render", "target", ".cache", ".pytest_cache", ".dart_tool", "Pods"}
TYPE_EXT = {"kt": [".kt", ".kts"], "java": [".java"], "py": [".py"], "js": [".js", ".mjs", ".cjs", ".jsx"], "ts": [".ts", ".tsx"],
            "web": [".html", ".css", ".js", ".jsx", ".ts", ".tsx", ".vue", ".svelte"], "xml": [".xml"], "json": [".json"],
            "md": [".md"], "gradle": [".gradle", ".kts"], "go": [".go"], "rs": [".rs"], "php": [".php"], "dart": [".dart"]}


def _glob_rx(pat: str):
    pat = pat.strip().lstrip("./") or "*"
    out, i = "", 0
    while i < len(pat):
        ch = pat[i]
        if pat[i:i + 3] == "**/":
            out += "(?:.*/)?"
            i += 3
            continue
        if pat[i:i + 2] == "**":
            out += ".*"
            i += 2
            continue
        if ch == "*":
            out += "[^/]*"
        elif ch == "?":
            out += "[^/]"
        elif ch == "{":
            j = pat.find("}", i)
            if j > i:
                out += "(?:" + "|".join(re.escape(x) for x in pat[i + 1:j].split(",")) + ")"
                i = j + 1
                continue
            out += re.escape(ch)
        else:
            out += re.escape(ch)
        i += 1
    # Pola tanpa "/" berlaku untuk nama file di folder mana pun (seperti rg --glob).
    return re.compile(("(?:.*/)?" if "/" not in pat else "") + out + "$")


def _walk_files(root: Path, hidden: bool = False):
    for dp, dns, fns in os.walk(root):
        dns[:] = [d for d in dns if d not in SEARCH_SKIP and (hidden or not d.startswith("."))]
        for f in fns:
            if hidden or not f.startswith("."):
                yield Path(dp) / f


def _relpath(base: Path, p: Path) -> str:
    try:
        return str(p.resolve().relative_to(base.resolve()))
    except ValueError:
        return str(p)


def tool_glob(a):
    ws = ws_name(a.get("workspace", "default"))
    base = ws_path(ws)
    root = safe_join(base, str(a.get("path") or ".").removeprefix("/work/").lstrip("/") or ".")
    rx = _glob_rx(str(a.get("pattern") or "*"))
    hits = []
    for f in _walk_files(root, bool(a.get("hidden"))):
        r = _relpath(root, f)
        if rx.match(r):
            try:
                hits.append((f.stat().st_mtime, _relpath(base, f)))
            except OSError:
                pass
        if len(hits) > 5000:
            break
    hits.sort(reverse=True)
    lim = int(a.get("limit") or 200)
    if not hits:
        return f"Tidak ada file cocok '{a.get('pattern')}' di /work/{_relpath(base, root)}."
    return (f"{len(hits)} file (terbaru diubah dulu):\n" + "\n".join(p for _, p in hits[:lim]) +
            (f"\n… {len(hits) - lim} lainnya — persempit pola/path." if len(hits) > lim else ""))


def tool_grep(a):
    ws = ws_name(a.get("workspace", "default"))
    base = ws_path(ws)
    root = safe_join(base, str(a.get("path") or ".").removeprefix("/work/").lstrip("/") or ".")
    pat = str(a.get("pattern") or "")
    if not pat:
        return "pattern wajib (regex)."
    try:
        rx = re.compile(pat, re.I if a.get("case_insensitive") else 0)
    except re.error as e:
        return f"Regex tidak valid: {e}. Escape karakter khusus, mis. \\( \\. \\{{"
    mode = str(a.get("output") or "files")
    ctx = max(0, min(10, int(a.get("context") or 0)))
    lim = int(a.get("limit") or (100 if mode == "content" else 60))
    grx = _glob_rx(a["glob"]) if a.get("glob") else None
    exts = TYPE_EXT.get(str(a.get("type") or "").lower())
    files = [root] if root.is_file() else _walk_files(root, bool(a.get("hidden")))
    res_files, lines_out, total, scanned = [], [], 0, 0
    for f in files:
        r = _relpath(root, f) if root.is_dir() else f.name
        if grx and not grx.match(r):
            continue
        if exts and f.suffix.lower() not in exts:
            continue
        try:
            if f.stat().st_size > 1_500_000:
                continue
            raw = f.read_bytes()
        except OSError:
            continue
        if b"\0" in raw[:4096]:
            continue
        scanned += 1
        text = raw.decode("utf-8", errors="replace")
        lines = text.splitlines()
        hit_idx = [i for i, l in enumerate(lines) if rx.search(l)]
        if not hit_idx:
            continue
        total += len(hit_idx)
        relp = _relpath(base, f)
        res_files.append((relp, len(hit_idx)))
        if mode == "content" and len(lines_out) < lim:
            shown = set()
            for i in hit_idx:
                lo, hi = max(0, i - ctx), min(len(lines) - 1, i + ctx)
                if ctx and lines_out and lo > 0 and (lo - 1) not in shown:
                    lines_out.append("--")
                for j in range(lo, hi + 1):
                    if j in shown:
                        continue
                    shown.add(j)
                    sep = ":" if j == i or j in hit_idx else "-"
                    lines_out.append(f"{relp}{sep}{j + 1}{sep}{lines[j][:300]}")
                if len(lines_out) >= lim:
                    break
    if not res_files:
        return f"Tidak ada yang cocok dengan /{pat}/ ({scanned} file diperiksa)."
    if mode == "count":
        return f"{total} kecocokan di {len(res_files)} file:\n" + "\n".join(f"{p}: {n}" for p, n in res_files[:lim])
    if mode == "content":
        more = "" if len(lines_out) < lim else f"\n… dipotong di {lim} baris — persempit path/glob atau naikkan limit."
        return "\n".join(lines_out[:lim]) + more
    return (f"{total} kecocokan di {len(res_files)} file:\n" + "\n".join(f"{p} ({n})" for p, n in res_files[:lim]) +
            (f"\n… {len(res_files) - lim} file lainnya." if len(res_files) > lim else "") +
            "\n(Lihat barisnya: output=content, context=2.)")


def _closest_hint(text: str, old: str) -> str:
    import difflib
    lines = text.split("\n")
    first = next((l.strip() for l in old.split("\n") if l.strip()), "")
    if not first:
        return ""
    # Cocok bila spasi/indentasi diabaikan?
    norm = lambda s: re.sub(r"\s+", " ", s).strip()
    on = norm(old)
    if on and on in norm(text):
        idx = next((i for i, l in enumerate(lines) if norm(l) and norm(l) in on and first[:20] in l), None)
        return (f"Teksnya ada bila spasi/indentasi diabaikan" + (f" (sekitar baris {idx + 1})" if idx is not None else "") +
                " — salin persis termasuk indentasi.")
    stripped = [l.strip() for l in lines]
    m = difflib.get_close_matches(first, stripped, n=1, cutoff=0.6)
    if m:
        i = stripped.index(m[0])
        return f"Paling mirip di baris {i + 1}: `{lines[i].strip()[:160]}`."
    return ""


def parse_tool_args(raw):
    """Argumen tool dari model → dict. JSON rusak yang umum diperbaiki dulu (pagar ```, koma berlebih, True/None ala Python,
    kutip tunggal, kurung kurang). Mengembalikan (dict, catatan perbaikan) atau (None, "") bila tetap tidak bisa dibaca."""
    if isinstance(raw, dict):
        return raw, ""
    txt = str(raw or "").strip() or "{}"
    try:
        v = json.loads(txt)
        return (v, "") if isinstance(v, dict) else (None, "")
    except ValueError:
        pass
    fixes, t = [], txt
    m = re.fullmatch(r"```(?:json)?\s*(.*?)\s*```", t, re.S)
    if m:
        t, _ = m.group(1), fixes.append("pagar kode dibuang")
    if not t.startswith("{") and "{" in t:
        t, _ = t[t.index("{"):], fixes.append("teks sebelum { dibuang")
    t2 = re.sub(r",\s*([}\]])", r"\1", t)
    if t2 != t:
        t, _ = t2, fixes.append("koma berlebih")
    attempts = [t]
    py = re.sub(r"\bTrue\b", "true", re.sub(r"\bFalse\b", "false", re.sub(r"\bNone\b", "null", t)))
    if py != t:
        attempts.append(py)
    if "'" in t and '"' not in t:
        attempts.append(py.replace("'", '"'))
    for a in list(attempts):
        depth_c, depth_s, in_str, esc = 0, 0, False, False
        for ch in a:
            if esc:
                esc = False
            elif ch == "\\":
                esc = True
            elif ch == '"':
                in_str = not in_str
            elif not in_str:
                depth_c += (ch == "{") - (ch == "}")
                depth_s += (ch == "[") - (ch == "]")
        if (depth_c > 0 or depth_s > 0) and not in_str:
            attempts.append(a + "]" * max(depth_s, 0) + "}" * max(depth_c, 0))
    for n, a in enumerate(attempts):
        try:
            v = json.loads(a, strict=False)
        except ValueError:
            continue
        if isinstance(v, dict):
            if n > 0:
                fixes.append("format ala Python/kutip/kurung")
            return v, ", ".join(fixes) or "karakter kontrol di string"
    return None, ""


SYNTAX_EXT = {".py", ".json", ".sh", ".bash", ".xml", ".yaml", ".yml", ".js", ".mjs", ".cjs", ".toml", ".svg"}


def syntax_check(base: Path, rels) -> str:
    """Cek sintaks cepat setelah file disimpan (tanpa menjalankan kodenya) — error langsung kelihatan, bukan saat build."""
    errs = []
    for rel in list(dict.fromkeys(_norm_rel(str(r_)) for r_ in rels if r_))[:12]:
        try:
            p_ = safe_join(base, _norm_rel(str(rel)))
            ext = p_.suffix.lower()
            if ext not in SYNTAX_EXT or not p_.is_file() or p_.stat().st_size > 2_000_000:
                continue
            src = p_.read_text(errors="replace")
            name = "/work/" + _norm_rel(str(rel))
            if ext == ".py":
                try:
                    compile(src, name, "exec", dont_inherit=True)
                except SyntaxError as e:
                    errs.append(f"{name} baris {e.lineno}: {e.msg}")
            elif ext == ".json":
                try:
                    json.loads(src)
                except ValueError as e:
                    errs.append(f"{name}: {e}")
            elif ext in (".xml", ".svg"):
                import xml.etree.ElementTree as ET
                try:
                    ET.fromstring(src)
                except ET.ParseError as e:
                    errs.append(f"{name}: {e}")
            elif ext in (".yaml", ".yml"):
                try:
                    import yaml  # type: ignore
                    yaml.safe_load(src)
                except ImportError:
                    pass
                except Exception as e:
                    errs.append(f"{name}: {str(e).splitlines()[0][:200]}")
            elif ext == ".toml":
                try:
                    import tomllib  # type: ignore
                    tomllib.loads(src)
                except ImportError:
                    pass
                except Exception as e:
                    errs.append(f"{name}: {e}")
            elif ext in (".sh", ".bash"):
                r = subprocess.run(["bash", "-n", str(p_)], capture_output=True, text=True, timeout=10)
                if r.returncode:
                    errs.append(f"{name}: " + (r.stderr.strip().splitlines() or ["error"])[-1].replace(str(p_), name)[:200])
            elif ext in (".js", ".mjs", ".cjs") and shutil.which("node"):
                r = subprocess.run(["node", "--check", str(p_)], capture_output=True, text=True, timeout=15)
                if r.returncode:
                    lines = [l for l in r.stderr.splitlines() if l.strip()]
                    where = next((l for l in lines if str(p_) in l), "").replace(str(p_), name)
                    msg = next((l for l in lines if "Error" in l), lines[-1] if lines else "error")
                    errs.append(f"{where or name}: {msg[:200]}")
        except Exception:
            continue
    if not errs:
        return ""
    return "\n⚠️ Cek sintaks GAGAL — perbaiki sekarang sebelum lanjut:\n" + "\n".join("- " + e for e in errs)


def tool_edit_file(a, run=None, scope=None):
    ws = ws_name(a.get("workspace", "default"))
    base = ws_path(ws)
    rel = str(a.get("path") or "").removeprefix("/work/").lstrip("/")
    if not rel:
        return "Error: path wajib."
    target = safe_join(base, rel)
    if not target.is_file():
        return f"Error: file /work/{rel} tidak ada — untuk file baru pakai write_files."
    edits = a.get("edits")
    if isinstance(edits, str):
        edits = json.loads(edits)
    if not edits:
        edits = [{"old_text": a.get("old_text"), "new_text": a.get("new_text"), "replace_all": a.get("replace_all")}]
    if run is not None:
        seen = (run.get("_seen") or {}).get(scope, {}).get(str(target))
        if not seen:
            return (f"Error: baca dulu /work/{rel} dengan read_file sebelum mengedit (supaya old_text persis sama dengan isi file). "
                    "Cukup bagian yang mau diubah (offset/limit).")
        st = target.stat()
        if seen["sig"] != (st.st_mtime_ns, st.st_size):
            return f"Error: /work/{rel} berubah sejak terakhir kamu baca (oleh perintah lain) — baca ulang bagian itu lalu edit lagi."
    raw = target.read_bytes()
    if b"\0" in raw[:8192]:
        return "Error: file biner tidak bisa diedit dengan edit_file."
    try:
        text = raw.decode("utf-8")
    except UnicodeDecodeError:
        return "Error: file bukan UTF-8 — pakai write_files atau shell."
    crlf = "\r\n" in text
    work = text.replace("\r\n", "\n") if crlf else text
    fuzzy_notes = []
    for i, e in enumerate(edits, 1):
        old = str(e.get("old_text") or "")
        new = "" if e.get("new_text") is None else str(e.get("new_text"))
        if crlf:
            old, new = old.replace("\r\n", "\n"), new.replace("\r\n", "\n")
        if not old:
            return f"Error: edit #{i}: old_text kosong. (Untuk menambah di awal/akhir file, sertakan baris yang sudah ada sebagai patokan.)"
        if old == new:
            return f"Error: edit #{i}: old_text dan new_text sama."
        n = work.count(old)
        if n == 0 and not e.get("replace_all"):
            loose = _loose_edit(work, old, new)
            if loose is not None:
                work, how = loose
                fuzzy_notes.append(f"edit #{i} cocok setelah {how}")
                continue
        if n == 0:
            return (f"Error: edit #{i}: old_text tidak ditemukan persis di /work/{rel}. {_closest_hint(work, old)} "
                    "Tidak ada perubahan yang ditulis. Baca ulang bagian itu (read_file offset/limit) lalu salin persis.").replace("  ", " ")
        if n > 1 and not e.get("replace_all"):
            return (f"Error: edit #{i}: old_text muncul {n} kali — tambahkan baris di sekitarnya supaya unik, atau replace_all=true "
                    "bila semuanya memang mau diganti. Tidak ada perubahan yang ditulis.")
        work = work.replace(old, new) if e.get("replace_all") else work.replace(old, new, 1)
    import difflib
    before, after = text.replace("\r\n", "\n").split("\n"), work.split("\n")
    diff = [l for l in difflib.unified_diff(before, after, lineterm="", n=1)][2:]
    add = sum(1 for l in diff if l.startswith("+") and not l.startswith("+++"))
    rem = sum(1 for l in diff if l.startswith("-") and not l.startswith("---"))
    target.write_bytes((work.replace("\n", "\r\n") if crlf else work).encode("utf-8"))
    if run is not None:
        st = target.stat()
        run.setdefault("_seen", {}).setdefault(scope, {})[str(target)] = {"sig": (st.st_mtime_ns, st.st_size), "it": -1, "args": None}
    shown = "\n".join(l[:200] for l in diff[:60]) + (f"\n… (+{len(diff) - 60} baris diff)" if len(diff) > 60 else "")
    note = (" (" + "; ".join(fuzzy_notes) + " — periksa diff)") if fuzzy_notes else ""
    return f"✓ {len(edits)} edit diterapkan ke /work/{rel} (+{add} −{rem} baris){note}.\n{shown}"


def _loose_edit(work: str, old: str, new: str):
    """old_text tidak cocok persis: coba cocokkan per baris dengan (1) spasi di akhir baris diabaikan, lalu
    (2) indentasi diabaikan (tab/spasi). Hanya diterapkan bila tepat SATU tempat cocok; indentasi new_text disesuaikan."""
    olines = old.split("\n")
    while olines and not olines[-1].strip():
        olines.pop()
    while olines and not olines[0].strip():
        olines.pop(0)
    if not olines or sum(1 for l in olines if l.strip()) < 1:
        return None
    flines = work.split("\n")
    k = len(olines)
    for how, norm in (("mengabaikan spasi di akhir baris", lambda l: l.rstrip()),
                      ("mengabaikan perbedaan indentasi", lambda l: l.strip())):
        want = [norm(l) for l in olines]
        hits = [j for j in range(len(flines) - k + 1) if [norm(l) for l in flines[j:j + k]] == want]
        if len(hits) != 1:
            continue
        j = hits[0]
        nlines = new.split("\n")
        if old.endswith("\n") and new.endswith("\n"):
            nlines = nlines[:-1]
        if old.startswith("\n") and new.startswith("\n"):
            nlines = nlines[1:]
        if how.startswith("mengabaikan perbedaan indentasi"):
            src = next((l for l in olines if l.strip()), "")
            dst = next((l for l in flines[j:j + k] if l.strip()), "")
            si, di = src[:len(src) - len(src.lstrip())], dst[:len(dst) - len(dst.lstrip())]
            nlines = [(di + l[len(si):]) if l.startswith(si) and l.strip() else (di + l.lstrip() if l.strip() else l) for l in nlines]
        out = flines[:j] + nlines + flines[j + k:]
        return "\n".join(out), how
    return None


EXPLORE_DEF = {
    "name": "explore",
    "description": ("Kirim sub-agent Penjelajah (baca-saja, model cepat) untuk pencarian LUAS di workspace: menemukan file/fungsi, "
                    "memahami alur, 'di mana X ditangani', 'bagian mana yang memakai Y'. Ia memakai grep/glob/read_file sendiri dan hanya "
                    "mengembalikan kesimpulan + lokasi file:baris — konteksmu tetap bersih. Pakai bila butuh lebih dari ±3 kali cari/baca; "
                    "untuk satu file/simbol yang jelas langsung grep/read_file. Beberapa explore boleh dipanggil sekaligus (paralel). "
                    "Tulis task yang lengkap (apa yang dicari & kenapa) karena ia tidak melihat percakapan ini."),
    "inputSchema": {"type": "object", "properties": {
        "task": {"type": "string", "description": "Apa yang harus ditemukan/dijawab, selengkap mungkin"},
        "thoroughness": {"type": "string", "enum": ["quick", "medium", "thorough"], "description": "quick ±6 langkah, medium ±12, thorough ±24"},
    }, "required": ["task"]},
}
EXPLORE_SYSTEM = (
    "Kamu Penjelajah: sub-agent BACA-SAJA yang mencari & memahami kode/file di workspace /work untuk agent lain. "
    "Pakai glob (cari nama file), grep (cari isi; output=content context=2 untuk melihat baris), read_file (offset/limit untuk "
    "bagian yang perlu), list_files. Panggil beberapa tool sekaligus bila tidak saling bergantung. Jangan mengubah apa pun. "
    "Berhenti segera setelah jawabannya cukup jelas. Jawaban akhir (bahasa Indonesia, ringkas, maks ±250 kata): kesimpulan langsung, "
    "lalu daftar lokasi penting sebagai `path:baris` + satu kalimat peran masing-masing. Jangan menempelkan isi file panjang; "
    "kutip potongan pendek hanya bila penting. Sebutkan bila sesuatu tidak ditemukan.")


def explore(run, agent, a, depth, parent_step):
    if depth >= 2:
        return "Penjelajah tidak bisa dipanggil dari sub-agent tingkat ini — pakai grep/glob/read_file langsung."
    task = str(a.get("task") or "").strip()
    if not task:
        return "task wajib."
    steps = {"quick": 6, "medium": 12, "thorough": 24}.get(str(a.get("thoroughness") or "medium"), 12)
    eps = run.get("explore_endpoints") or order_fastest(run["endpoints"])
    sub = {"name": "Penjelajah", "emoji": "🔎", "system": EXPLORE_SYSTEM, "max_iterations": steps, "temperature": 0.2,
           "_lean": True, "_endpoints": eps, "_no_think": True,
           "_tools": ["read_file", "list_files", "grep", "glob"] + (["semantic_search"] if ai_available() else [])}
    step = new_step(run, "TOOL_CALL", "🔎 Penjelajah", input_=task, status="RUNNING", parent=parent_step)
    t0 = time.time()
    try:
        text = agent_loop(run, sub, [{"role": "user", "content": task}], depth + 1, step)
    finally:
        step["status"] = "DONE"
        step["durationMs"] = int((time.time() - t0) * 1000)
    step["output"] = text[:4000]
    return "[Hasil Penjelajah]\n" + clip(text, 6000)


# Tool dimuat sesuai kebutuhan (ala Claude Code): hanya tool inti yang selalu dikirim; sisanya dicari lewat find_tools
# atau dimuat otomatis bila pesan pengguna menyebut topiknya (pramuat).
CORE_ALWAYS = ["read_file", "edit_file", "write_files", "grep", "glob", "list_files", "shell", "job_status", "file_link",
               "web_search", "web_fetch", "update_todos", "memory", "load_skill", "run_script", "skill_manage",
               "ask_user", "explore", "delegate_to_agent", "search_knowledge"]
# Deskripsi ringkas untuk tool inti (dikirim tiap langkah — makin pendek makin cepat & murah). Definisi lengkap tetap untuk MCP.
COMPACT_DESC = {
    "shell": "Jalankan bash di container Linux (/work permanen, internet ada). Perintah lama otomatis jadi job → job_status.",
    "write_files": "Tulis file baru / penulisan ulang total (folder dibuat otomatis; biner: base64=true).",
    "read_file": "Baca file bernomor baris (offset/limit). Gambar, PDF & dokumen Office tampil sebagai gambar halaman untukmu.",
    "edit_file": ("Ubah file: ganti potongan PERSIS old_text→new_text (unik, indentasi sama; replace_all=true untuk semua). "
                  "Banyak ubahan satu file: edits=[…]. Pakai ini untuk semua perubahan file yang sudah ada."),
    "grep": "Cari isi file dengan regex (lewati node_modules/build/.git). output files|content|count; filter path, glob, type.",
    "glob": "Cari file menurut pola nama ('**/*.kt'), terbaru dulu.",
    "list_files": "Lihat isi folder workspace.",
    "file_link": "Link unduhan https untuk file di workspace (untuk diberikan ke pengguna).",
    "job_status": "Cek/tunggu/hentikan job yang masih berjalan.",
    "explore": ("Sub-agent baca-saja (model cepat) untuk pencarian LUAS di workspace; kembali dengan kesimpulan + file:baris. "
                "Tulis task lengkap; boleh beberapa sekaligus."),
}
PRELOAD = [
    (r"ikon|icon|logo|launcher", ["make_app_icon", "ui_icon", "vectorize"]),
    (r"desain|design|mockup|mock-up|tampilan|landing|ui\b|ux\b|layar|halaman|poster|kartu nama|studio", ["design_studio", "fonts", "brand_kit"]),
    (r"font|tipografi|huruf", ["fonts"]),
    (r"brand|tema|warna|palet|gaya desain|design system", ["brand_kit", "ui_kit"]),
    (r"apk|android|aplikasi hp|aplikasi android|compose|play ?store", ["build_android", "android_scaffold", "ui_kit"]),
    (r"layar|screen|komponen|template|login|onboarding", ["ui_kit"]),
    (r"website|situs|landing|halaman web|web ?app|terbitkan|publish|domain|link|html|css|tampilan", ["publish_preview", "browse"]),
    (r"cek (tampilan|halaman)|screenshot|buka (halaman|situs|web)|klik|isi form", ["browse"]),
    (r"gambar|foto|image|ilustrasi|poster|banner|hapus latar|background", ["generate_image", "image_tools", "local_image"]),
    (r"database|db|tabel|sql", ["database"]),
    (r"jadwal|schedule|tiap hari|setiap (hari|jam|minggu)|pengingat|cron", ["schedule"]),
    (r"server|bot|layanan|service|24 jam|jalan terus|deploy", ["service"]),
    (r"audio|suara|rekaman|transkrip|podcast|video|mp3|wav", ["transcribe", "clean_audio", "elevenlabs"]),
    (r"ocr|scan|teks dari gambar|foto dokumen", ["ocr"]),
    (r"terjemah|dua bahasa|bahasa inggris|strings\.xml|i18n", ["i18n"]),
    (r"emoji", ["icon_audit"]),
    (r"kanvas|canvas|playground|dokumen|artikel|laporan|surat|esai|proposal|catatan", ["canvas"]),
    (r"hugging ?face|model ai|space", ["huggingface"]),
    (r"cari (yang )?mirip|makna|semantic", ["semantic_search"]),
    (r"snapshot|kembalikan|restore|workspace|proyek lain", ["workspace"]),
    (r"api|endpoint|http|webhook|json", ["http_request"]),
    (r"hitung|kalkul|persen|rumus", ["calculator"]),
    (r"javascript|js", ["run_javascript"]),
    (r"obrolan (lama|sebelumnya)|chat (lama|sebelumnya)|pernah (kita|aku|saya) (bahas|bicara|tanya)", ["search_past_chats"]),
]


def _short(desc: str, n: int = 110) -> str:
    d = re.split(r"(?<=[.!?:(—])\s", str(desc or "").strip(), maxsplit=1)[0].rstrip(":(— ")
    return d[:n] + ("…" if len(d) > n else "")


def _loaded(run, scope) -> list:
    return run.setdefault("_loaded", {}).setdefault(scope, [])


def preload_tools(run, scope, text: str) -> None:
    low = str(text or "").lower()
    got = _loaded(run, scope)
    for rx, names in PRELOAD:
        if re.search(rx, low):
            for n in names:
                if n not in got:
                    got.append(n)


def tools_for(agent, depth, run):
    if agent.get("_tools"):  # sub-agent khusus (mis. Penjelajah): hanya tool yang ditentukan
        want = set(agent["_tools"])
        return [{"type": "function", "function": {"name": d["name"], "description": d["description"], "parameters": d["inputSchema"]}}
                for d in TOOLS if d["name"] in want]
    names = set(CORE_RUNNER) | {"web_search", "web_fetch", "http_request", "calculator", "run_javascript",
                                 "android_scaffold", "update_todos", "canvas"}
    if run.get("image_endpoints") or ai_available():
        names.add("generate_image")
    if not ai_available():
        names -= {"semantic_search", "image_tools", "clean_audio", "local_image"}
    if not shutil.which("tesseract"):
        names.discard("ocr")
    if LITE:
        names -= LITE_OFF
    if run.get("_el_key"):
        names.add("elevenlabs")
    if depth == 0:
        names |= {"memory", "load_skill"} if run.get("memory_enabled", True) else {"load_skill"}
    defs = [d for d in TOOLS if d["name"] in names] + [d for d in ENGINE_TOOL_DEFS if d["name"] in names]
    if "elevenlabs" in names:
        defs.append(EL_DEF)
    if depth == 0 and CHATLOG_DIR.exists():
        defs.append(PAST_DEF)
    if depth == 0:
        defs.append(ASK_DEF)
        defs.append(SKILL_MANAGE_DEF)
        if run.get("_knowledge"):
            defs.append(KNOWLEDGE_DEF)
    defs.append(RUN_SCRIPT_DEF)
    for exposed, m in (run.get("_mcp_map") or {}).items():
        defs.append({"name": exposed, "description": m["description"] or f"Tool {m['tool']} dari {m['server']['name']}",
                     "inputSchema": m["schema"] if isinstance(m.get("schema"), dict) else {"type": "object", "properties": {}}})
    if depth < 2:
        defs.append(EXPLORE_DEF)
    if depth < 2 and len(run.get("agents") or []) > 1:
        roster = "; ".join(f"{x['name']}: {x.get('role', '')[:90]}" for x in run["agents"] if x["name"] != agent["name"])
        defs.append(dict(DELEGATE_DEF, description=DELEGATE_DEF["description"] + " Agent: " + roster))
    # Pisahkan inti (selalu) & tambahan (dimuat sesuai kebutuhan). Urutan stabil supaya cache prompt penyedia tetap kena.
    scope = f"{depth}:{agent.get('name', '')}"
    loaded = _loaded(run, scope)
    mcp_names = set((run.get("_mcp_map") or {}).keys())
    by = {d["name"]: d for d in defs}
    core = [d for d in defs if d["name"] in CORE_ALWAYS or d["name"] in mcp_names]
    extra = [d for d in defs if d not in core]
    if extra:
        listing = "; ".join(f"{d['name']} ({_short(d['description'], 48)})" for d in extra)
        core.append({"name": "find_tools", "description": (
            "Muat tool tambahan sebelum memakainya (tool di bawah belum aktif sampai dimuat). Isi names dengan nama tool yang "
            "dibutuhkan (boleh beberapa sekaligus), atau query untuk mencari. Tool tambahan: " + listing),
            "inputSchema": {"type": "object", "properties": {
                "names": {"type": "array", "items": {"type": "string"}}, "query": {"type": "string"}}}})
        core += [by[n] for n in loaded if n in by and by[n] not in core]
    run.setdefault("_deferred", {})[scope] = [d["name"] for d in extra]
    return [{"type": "function", "function": {"name": d["name"], "description": COMPACT_DESC.get(d["name"], d["description"]),
                                              "parameters": _lean_schema(d["inputSchema"])}}
            for d in core]


def _lean_schema(schema):
    """Parameter workspace tidak dikirim ke model (selalu dikunci ke workspace chat) — hemat token tiap langkah."""
    if not isinstance(schema, dict) or "workspace" not in (schema.get("properties") or {}):
        return schema
    props = {k: v for k, v in schema["properties"].items() if k != "workspace"}
    out = dict(schema, properties=props)
    if "required" in out:
        out["required"] = [r for r in out["required"] if r != "workspace"]
    return out


def find_tools(run, scope, a) -> str:
    avail = (run.get("_deferred") or {}).get(scope) or []
    names = a.get("names") or []
    if isinstance(names, str):
        names = [n.strip() for n in re.split(r"[,\s]+", names) if n.strip()]
    picked = [n for n in names if n in avail]
    q = str(a.get("query") or "").lower().strip()
    if q:
        for d in TOOLS + ENGINE_TOOL_DEFS:
            if d["name"] in avail and d["name"] not in picked and \
                    any(w in (d["name"] + " " + d["description"]).lower() for w in re.findall(r"\w{3,}", q)):
                picked.append(d["name"])
        before = set(_loaded(run, scope))
        preload_tools(run, scope, q)
        picked += [n for n in _loaded(run, scope) if n in avail and n not in picked and n not in before]
    got = _loaded(run, scope)
    for n in picked:
        if n not in got:
            got.append(n)
    unknown = [n for n in names if n not in avail and n not in CORE_ALWAYS]
    if not picked:
        return "Tidak ada tool cocok. Tool tambahan yang tersedia: " + ", ".join(avail)
    return (f"Dimuat: {', '.join(picked[:12])} — sekarang bisa langsung dipanggil." +
            (f" Tidak dikenal: {', '.join(unknown)}." if unknown else ""))


PARALLEL_SAFE = {"read_file", "list_files", "web_search", "web_fetch", "job_status", "runner_info", "search_knowledge",
                 "calculator", "load_skill", "file_link", "grep", "glob", "find_tools"}
_ERR_RX = re.compile(r"(?i)(error|exception|failed|failure|fatal|unresolved|cannot|not found|e: )")


def smart_trim(out: str, limit: int = 7000) -> str:
    """Hasil panjang → awal + baris error (dengan konteks) + akhir, supaya model cepat & fokus."""
    if len(out) <= limit:
        return out
    lines = out.splitlines()
    keep = sorted({j for i, l in enumerate(lines) if _ERR_RX.search(l) for j in range(max(0, i - 2), min(len(lines), i + 3))})
    mid, prev, size = [], -2, 0
    for i in keep:
        if size > limit - 3800:
            break
        if i != prev + 1:
            mid.append("…")
        mid.append(lines[i][:300])
        size += len(mid[-1])
        prev = i
    return (out[:1500] + f"\n\n…[dipangkas: {len(out)} karakter → bagian penting saja]…\n"
            + ("Baris error yang relevan:\n" + "\n".join(mid) + "\n" if mid else "") + "…\n" + out[-2000:])


class LoopGuard:
    """Deteksi agent mengulang tool/error yang sama → paksa ganti pendekatan, lalu berhenti & lapor."""

    def __init__(self):
        self.calls, self.errors, self.nudges = {}, {}, 0

    def record(self, name: str, args: dict, out: str, is_err: bool):
        sig = name + ":" + re.sub(r"\s+", "", json.dumps(args, sort_keys=True, ensure_ascii=False))[:400]
        self.calls[sig] = self.calls.get(sig, 0) + 1
        reason = None
        if self.calls[sig] >= 3:
            reason = f"Memanggil {name} dengan isi yang sama {self.calls[sig]} kali."
        if is_err or re.search(r"(?i)exit code [1-9]|build failed|error:", out[:4000]):
            e = name + ":" + re.sub(r"[0-9]+", "#", (_ERR_RX.search(out) and out[_ERR_RX.search(out).start():][:160] or out[:160]).lower())
            self.errors[e] = self.errors.get(e, 0) + 1
            if self.errors[e] >= 3:
                reason = f"Error yang sama muncul {self.errors[e]} kali di {name}."
        return reason

    def nudge(self, reason: str) -> str:
        self.nudges += 1
        self.calls.clear()
        self.errors.clear()
        if self.nudges >= 3:
            return (f"[Sistem] Kamu sudah beberapa kali tersendat ({reason}). BERHENTI memanggil tool. Tulis jawaban akhir sekarang: "
                    "apa yang sudah dicoba, dugaan penyebab, dan 2–3 pilihan langkah berikutnya untuk pengguna.")
        return (f"[Sistem] Kamu mengulang langkah yang sama ({reason}). Jangan ulangi. Pikirkan penyebabnya lalu GANTI pendekatan "
                "(baca bagian lain, cek asumsi, cara lain), atau tanyakan pengguna dengan ask_user bila butuh keputusan.")


HARD_CAP = 250  # pengaman mode tanpa batas
PROJECT_FILES = ["9DROID.md", ".9droid.md", "AGENTS.md", "CLAUDE.md", ".cursorrules"]


def project_context(run) -> str:
    """Lapisan konteks proyek (ala Hermes): 9DROID.md / AGENTS.md / CLAUDE.md pertama yang ditemukan di /work atau repo di dalamnya."""
    try:
        base = ws_path(run["workspace"])
        dirs = [base] + sorted((d for d in base.iterdir() if d.is_dir() and (d / ".git").exists()),
                               key=lambda d: d.stat().st_mtime, reverse=True)[:4]
        for d in dirs:
            for name in PROJECT_FILES:
                f = d / name
                if f.is_file():
                    t = f.read_text(errors="replace")
                    if len(t) > 20_000:
                        t = t[:14_000] + "\n…[dipotong]…\n" + t[-4_000:]
                    rel = "/work/" + str(f.relative_to(base))
                    return f"\n\n[Konteks proyek — {rel} (otomatis; ikuti aturannya)]\n{t.strip()}"
    except Exception:
        pass
    return ""


def _is_code_path(p) -> bool:
    return Path(str(p or "")).suffix.lower() in CODE_EXT


def _track_verify(run, name, args, out, is_err):
    """Verifikasi pintar: catat perubahan kode & apakah sudah dibuktikan (build/tes/buka halaman) sesudahnya."""
    if name in ("write_files", "edit_file", "android_scaffold"):
        fl = args.get("files") or []
        paths = [args.get("path")] + [f.get("path") for f in ([fl] if isinstance(fl, dict) else fl) if isinstance(f, dict)]
        if name == "android_scaffold" or any(_is_code_path(x) for x in paths):
            run["_code_changed"] = True
            run["_verified"] = False
    elif not is_err and (name in ("build_android", "browse") or (name == "shell" and VERIFY_RX.search(str(args.get("command") or "")))):
        if run.get("_code_changed"):
            run["_verified"] = True


def _need_approval(run, name, args):
    level = risk_of(name, args)
    mm = (run.get("_mcp_map") or {}).get(name)
    if mm and not mm.get("read_only") and level == "none":
        level = "write"
    mode = run.get("approval_mode", "auto")
    allowed = run.setdefault("allowed_tools", [])
    if level == "destructive":
        return mode != "full", level
    if level == "publish":
        return mode != "full" and "__publish" not in allowed, level
    return level == "write" and mode == "ask" and name not in allowed, level


def _run_call(run, agent, name, args, depth, it, parent_step):
    """Satu panggilan tool lengkap: langkah UI, izin bila perlu, eksekusi, pemangkasan. → (keluaran, error?)"""
    if name in ("delegate_to_agent", "explore"):
        try:
            fn_ = delegate if name == "delegate_to_agent" else explore
            return smart_trim(str(fn_(run, agent, args, depth, parent_step)), 12_000), False
        except BudgetStop:
            raise
        except Exception as e:
            return f"Error: {e}", True
    step = new_step(run, "TOOL_CALL", name, input_=json.dumps(args, ensure_ascii=False, indent=1), status="RUNNING",
                    iteration=it, parent=parent_step)
    persist_run(run)
    started = time.time()
    out, is_err = "", False
    need, level = _need_approval(run, name, args)
    if need:
        summary = (args.get("command") or args.get("action") or args.get("path") or "")
        ans = wait_user(run, "approval", {"tool": name, "summary": f"{name}: {str(summary)[:300]}".strip(": "),
                                          "detail": json.dumps(args, ensure_ascii=False, indent=1)[:3000],
                                          "destructive": level == "destructive"})
        allowed = run.setdefault("allowed_tools", [])
        if ans == "allow_tool":
            allowed.append("__publish" if level == "publish" else name)
        elif ans == "allow_all":
            run["approval_mode"] = "full"
        elif ans != "allow":
            out, is_err = "Pengguna menolak tindakan ini. Jangan ulangi tanpa izin; cari alternatif.", True
    if not is_err:
        try:
            out = str(exec_tool(run, agent, name, args, depth, step))
        except BudgetStop:
            raise
        except Exception as e:
            out, is_err = f"Error: {e}", True
    if name not in ("read_file", "canvas", "load_skill"):  # tool baca sudah membatasi hasilnya sendiri
        out = smart_trim(out)
    step.update(output=out[:4000], status="ERROR" if is_err else "DONE", durationMs=int((time.time() - started) * 1000))
    _track_verify(run, name, args, out, is_err)
    return out, is_err


def _ensure_snapshot(run, prepared, it, parent_step):
    if run.get("_snapped"):
        return
    for _c, name, args, _bad in prepared:
        if name in ("write_files", "edit_file", "shell", "android_scaffold", "run_script") and risk_of(name, args) != "none" \
                and not (name == "shell" and READONLY_SHELL.match(str(args.get("command") or ""))):
            run["_snapped"] = True
            th = run.get("_snap_thread")
            if th is not None:
                th.join(timeout=60)
            sid_ = run.get("_snap_id")
            if sid_:
                new_step(run, "ROUTING", "📸 Snapshot workspace", output=f"Snapshot {sid_} — bisa dikembalikan dengan "
                         "\"kembalikan ke sebelum tadi\".", iteration=it, parent=parent_step)
            elif run.get("_snap_skipped"):
                new_step(run, "ROUTING", "📸 Snapshot dilewati", output="Workspace >150 MB — snapshot tidak dibuat untuk tugas ini.",
                         iteration=it, parent=parent_step)
            return


def salvage_call(run, name, raw, call=None, it=0, parent_step=None):
    """Isi yang terpotong batas output disimpan dulu lalu disambung, bukan ditulis ulang dari nol. → (argumen pendek, pesan) atau None."""
    got = close_partial(raw)
    if not got or not got[1] or int(run.get("_cut_saves") or 0) >= 10:
        return None
    a = got[0]
    ask = "tulis HANYA lanjutannya, mulai tepat setelah teks ini (jangan mengulang, jangan mulai dari awal):\n…"
    if name == "canvas":
        content = str(a.get("content") or "")
        act = str(a.get("action") or "create")
        if len(content) < 200 or act not in ("create", "update", "append") or a.get("type") == "playground" or SAVED_MARK in content:
            return None
        cid = str(a.get("id") or "")
        old = len(((run.get("canvases") or {}).get(cid) or {}).get("content") or "")
        msg = canvas_op(run, a)
        cid = cid or (re.search(r"id=([0-9a-f]+)", msg) or [None, ""])[1]
        cur = ((run.get("canvases") or {}).get(cid) or {}).get("content") or ""
        if not cur or (act == "append" and len(cur) - old < 200):
            return None
        return ({"action": act, "id": cid, "content": f"{SAVED_MARK} {len(content)} karakter; ini penanda, bukan isi]]"},
                f"Tersimpan SEBAGIAN di kanvas id={cid} (batas output tercapai). Sambung dengan canvas action=append id={cid}: {ask}{cur[-300:]}")
    if name == "write_files":
        fl = a.get("files")
        fl = [f for f in ([fl] if isinstance(fl, dict) else fl or []) if isinstance(f, dict) and f.get("path") and f.get("content") and not f.get("base64")]
        if not fl or sum(len(str(f["content"])) for f in fl) < 200:
            return None
        if _need_approval(run, name, {"files": fl})[0]:
            return None  # mode "tanya dulu": tidak menulis apa pun tanpa izin
        _ensure_snapshot(run, [(call, name, {"files": fl}, None)], it, parent_step)
        last = safe_join(ws_path(run["workspace"]), _norm_rel(str(fl[-1]["path"])))
        old = last.stat().st_size if fl[-1].get("append") and last.is_file() else 0
        fl = [dict(f, path=_norm_rel(str(f["path"]))) for f in fl]
        tool_write_files({"workspace": run["workspace"], "files": fl})
        record_session_files(run, [f["path"] for f in fl])
        cur = last.read_text(errors="replace")
        if old and last.stat().st_size - old < 200:
            return None
        p = fl[-1]["path"]
        done = ", ".join(f["path"] for f in fl[:-1])
        return ({"files": [{"path": f["path"], "content": f"{SAVED_MARK} {len(str(f['content']))} karakter; ini penanda, bukan isi]]"} for f in fl]},
                (f"Tersimpan lengkap: {done}. " if done else "") + f"/work/{p} tersimpan SEBAGIAN (batas output tercapai). "
                f"Sambung dengan write_files files=[{{path:'{p}', append:true, content:…}}]: {ask}{cur[-300:]}")
    return None


def shrink_old_args(messages, keep=2, limit=20_000):
    """Isi file/kanvas dari langkah lama tidak dikirim ulang terus: diringkas sekaligus saat menumpuk (cache prompt jarang batal)."""
    old = [m for m in messages if m.get("role") == "assistant" and m.get("tool_calls")][:-keep]
    big = [c["function"] for m in old for c in m["tool_calls"] if len((c.get("function") or {}).get("arguments") or "") > 1500]
    if sum(len(f["arguments"]) for f in big) < limit:
        return

    def sh(v):
        if isinstance(v, dict):
            return {k: sh(x) for k, x in v.items()}
        if isinstance(v, list):
            return [sh(x) for x in v]
        if isinstance(v, str) and len(v) > 1200 and SAVED_MARK not in v:
            return f"{SAVED_MARK} {len(v)} karakter; ini penanda, bukan isi. Baca lagi file/kanvasnya bila butuh]]"
        return v
    for f in big:
        try:
            f["arguments"] = json.dumps(sh(json.loads(f["arguments"])), ensure_ascii=False)
        except ValueError:
            pass


def execute_calls(run, agent, calls, choice, depth, it, parent_step, guard, messages):
    """Ala Hermes: semua tool dalam satu langkah dijalankan BERSAMAAN, kecuali yang interaktif (ask_user) atau butuh izin;
    hasil dimasukkan kembali sesuai urutan panggilan."""
    prepared, rescued = [], set()
    for c in calls:
        fn = c.get("function", {})
        name = fn.get("name", "")
        bad = None
        args, how = parse_tool_args(fn.get("arguments"))
        if args is None and c is calls[-1]:
            saved = salvage_call(run, name, str(fn.get("arguments") or ""), c, it, parent_step)
            if saved:
                stub, bad = saved
                fn["arguments"] = json.dumps(stub, ensure_ascii=False)
                run["_cuts"] = 0
                run["_cut_saves"] = int(run.get("_cut_saves") or 0) + 1
                new_step(run, "ROUTING", "Hasil panjang disimpan — menyambung bagian berikutnya", output=bad[:300], iteration=it, parent=parent_step)
                prepared.append((c, name, stub, bad))
                rescued.add(id(c))
                continue
            run["_cuts"] = int(run.get("_cuts") or 0) + (2 if choice.get("finish_reason") == "length" else 1)
            fn["arguments"] = "{}"  # JSON rusak di riwayat membuat sebagian penyedia menolak permintaan berikutnya
        elif args is not None:
            run["_cuts"] = 0
        if args is None:
            args = {}
            if choice.get("finish_reason") == "length":
                bad = "Argumen terpotong batas output — TIDAK dijalankan. Pecah jadi panggilan lebih kecil (satu file per panggilan)."
            else:
                bad = ("Argumen tool bukan JSON yang valid — TIDAK dijalankan. Kirim ulang panggilan ini dengan objek JSON yang benar "
                       "(kutip ganda, tanpa koma berlebih, string multi-baris pakai \\n).")
        elif how:
            new_step(run, "ROUTING", "🔧 Argumen tool diperbaiki", output=f"{name}: {how}", iteration=it, parent=parent_step)
        if not isinstance(args, dict):
            args = {}
        prepared.append((c, name, args, bad))
    _ensure_snapshot(run, prepared, it, parent_step)
    results = {}
    for c, name, args, bad in prepared:
        if bad:
            results[c.get("id")] = (bad, id(c) not in rescued)
    conc = [(c, name, args) for c, name, args, bad in prepared
            if not bad and name not in ("ask_user", "skill_manage") and not _need_approval(run, name, args)[0]]
    if len(conc) > 1:
        from concurrent.futures import ThreadPoolExecutor

        def work(item):
            c, name, args = item
            try:
                return c.get("id"), _run_call(run, agent, name, args, depth, it, parent_step)
            except BaseException as e:  # BudgetStop dll. — dilaporkan sebagai hasil, dicek lagi di langkah berikutnya
                return c.get("id"), (f"Error: {e}", True)
        with ThreadPoolExecutor(max_workers=min(8, len(conc))) as ex:
            for cid, res in ex.map(work, conc):
                results[cid] = res
        persist_run(run)
    for c, name, args, bad in prepared:
        if c.get("id") not in results:
            results[c.get("id")] = _run_call(run, agent, name, args, depth, it, parent_step)
            persist_run(run)
    for c, name, args, bad in prepared:
        out, is_err = results[c.get("id")]
        messages.append({"role": "tool", "tool_call_id": c.get("id", ""), "content": out})
        if name in ("delegate_to_agent", "explore") or id(c) in rescued:
            continue
        reason = guard.record(name, args, out, is_err)
        if reason:
            new_step(run, "ROUTING", "🌀 Pengaman putaran", output=reason, iteration=it, parent=parent_step)
            messages.append({"role": "user", "content": guard.nudge(reason)})
            new_step(run, "ROUTING", "⚠️ Agent tersendat — diminta ganti pendekatan", output=reason, status="ERROR",
                     iteration=it, parent=parent_step)
    persist_run(run)


def _timeline_step(run, parent_step):
    tl = run.get("timeline") or []
    if len(tl) < 2:
        return
    tot = sum(t["sec"] for t in tl)
    toks = sum(t["pt"] + t["ct"] for t in tl)
    rows = "\n".join(f"| {t['it']} | {t['model'][:28]} | {t['llm']:.1f} | {t['tools']:.1f} | {t['pt']:,} | {t['ct']:,} | {', '.join(t['names'])[:60]} |"
                     for t in tl[-60:])
    slow = max(tl, key=lambda t: t["sec"])
    new_step(run, "ROUTING", f"⏱ {len(tl)} langkah · {tot:.0f} dtk · {toks:,} token".replace(",", "."), output=(
        f"Langkah terlama: #{slow['it']} ({slow['sec']:.1f} dtk)\n\n| # | Model | Model (dtk) | Tool (dtk) | Token masuk | Token keluar | Tool |\n"
        "|---|---|---|---|---|---|---|\n" + rows), parent=parent_step)


def agent_loop(run, agent, messages_tail, depth, parent_step):
    # Lapisan instruksi ala Hermes: (1) identitas & aturan agent — stabil, (2) konteks proyek (AGENTS.md/9DROID.md),
    # (3) skill & ingatan dari aplikasi. Konteks workspace yang berubah tiap pesan ditempel di pesan pengguna terakhir.
    fast = depth == 0 and run.get("fast")
    system = agent["system"] if fast or agent.get("_lean") else agent["system"] + VPS_CHAT_NOTE
    scope = f"{depth}:{agent.get('name', '')}"
    messages_tail = list(messages_tail)
    if not fast and depth == 0:
        system += project_context(run)
    if not fast and messages_tail and messages_tail[-1].get("role") == "user" and isinstance(messages_tail[-1].get("content"), str) \
            and "[Konteks workspace" not in messages_tail[-1]["content"]:
        ctx = workspace_context(run)
        if ctx:
            messages_tail[-1] = dict(messages_tail[-1], content=messages_tail[-1]["content"] + "\n\n[Konteks workspace — otomatis]" + ctx)
    if LITE and depth == 0:
        system += ("\n\n[VPS mode ringan] RAM VPS kecil: tidak ada JDK/Android SDK/Gradle, browser, LibreOffice, atau AI lokal. "
                   "Jangan jalankan build Gradle di VPS — untuk APK, commit & push ke GitHub supaya GitHub Actions yang build. "
                   "Hindari perintah berat (npm install besar, kompilasi lama); kerjakan bertahap.")
    messages = [{"role": "system", "content": system}] + messages_tail
    if not fast and not agent.get("_tools"):
        last_user = next((m.get("content") for m in reversed(messages_tail) if m.get("role") == "user" and isinstance(m.get("content"), str)), "")
        preload_tools(run, f"{depth}:{agent.get('name', '')}", last_user.split("[Konteks workspace")[0])
    tools = [] if fast else tools_for(agent, depth, run)
    if depth == 0 and run.get("unlimited"):
        max_iter = HARD_CAP  # tanpa batas langkah; pengaman: LoopGuard, batas biaya, tombol Stop
    else:
        max_iter = int(agent.get("max_iterations") or 20) * (1 + int(run.get("auto_rounds") or 0))
    final = ""
    carry = ""
    continuations = 0
    last_pt = 0
    guard = LoopGuard()
    for it in range(1, max_iter + 1):
        run.setdefault("_iter", {})[scope] = it
        if run.get("_cancel"):
            raise RuntimeError("Dihentikan pengguna")
        # Arahan pengguna yang dikirim saat agent bekerja (tombol "Arahkan").
        if depth == 0:
            while run.get("_steer"):
                note = run["_steer"].pop(0)
                messages.append({"role": "user", "content": f"[Arahan pengguna di tengah pekerjaan — utamakan ini] {note}"})
                new_step(run, "ROUTING", "Arahan pengguna", output=note, iteration=it, parent=parent_step)
        if run.get("_budget_stop"):
            raise BudgetStop(run["_budget_stop"])
        # Hanya screenshot terbaru yang dikirim ke model; yang lama diganti catatan teks.
        img_msgs = [m for m in messages if isinstance(m.get("content"), list)]
        for m in img_msgs[:-1]:
            m["content"] = "[Screenshot lama dihapus dari konteks]"
        if not fast:
            compact_context(run, messages, agent, scope, it, last_pt)
        if it == max_iter:
            messages.append({"role": "user", "content": (
                "[Sistem] Ini langkah terakhir yang diizinkan. Jangan memanggil tool. Tulis ringkasan: apa yang sudah selesai, "
                "apa yang belum, dan langkah berikutnya.")})
        stream_cb = None
        if depth == 0:
            def stream_cb(partial, think=None, tool=None, _carry=carry):
                lv = run.setdefault("_live", {})
                if partial is not None:
                    run["text"] = _carry + partial
                if think is not None:
                    lv["think"] = think[-8000:]
                    now = time.time()
                    run.setdefault("_think_t0", now)
                    run["_think_t1"] = now
                if tool is not None:
                    lv["tool"] = tool
                live_push(run)
            stream_cb.live = True
        if not fast:
            tools = tools_for(agent, depth, run)  # tool yang baru dimuat (find_tools) ikut terkirim di langkah berikutnya
        if depth == 0:
            run.pop("_think_t0", None)
            run.pop("_think_t1", None)
        t_llm = time.time()
        try:
            data = engine_call(run, messages, tools if it < max_iter else [], float(agent.get("temperature") or 0.5), stream_cb,
                               endpoints=agent.get("_endpoints"), deep=False if agent.get("_no_think") else None)
        finally:
            if depth == 0 and run.get("_live"):
                run["_live"] = {}
                live_push(run)
        t_llm = time.time() - t_llm
        usage = data.get("usage") or {}
        last_pt = int(usage.get("prompt_tokens") or 0)
        choice = data["choices"][0]
        msg = choice.get("message") or {}
        content = msg.get("content") or ""
        if isinstance(content, list):
            content = "".join(p.get("text", "") for p in content if isinstance(p, dict))
        calls = msg.get("tool_calls") or []
        tl_entry = {"it": it, "model": str(data.get("model") or run.get("model") or ""), "llm": t_llm, "tools": 0.0, "sec": t_llm,
                    "pt": last_pt, "ct": int(usage.get("completion_tokens") or 0),
                    "names": [c.get("function", {}).get("name", "") for c in calls]}
        if depth == 0:
            run.setdefault("timeline", []).append(tl_entry)
        reasoning = msg.get("reasoning_content") or msg.get("reasoning") or ""
        if reasoning and depth == 0:
            rs = new_step(run, "REASONING", f"Reasoning model (iterasi {it})", output=str(reasoning)[:4000], iteration=it, parent=parent_step)
            if run.get("_think_t0"):
                # Lama berpikir (ala Claude: "Berpikir selama 6 dtk").
                rs["durationMs"] = int((run.get("_think_t1", run["_think_t0"]) - run["_think_t0"]) * 1000)
        if not calls:
            if choice.get("finish_reason") == "length" and continuations < 3 and content:
                continuations += 1
                carry += content
                messages.append({"role": "assistant", "content": content})
                messages.append({"role": "user", "content": "[Sistem] Jawabanmu terpotong batas panjang. Lanjutkan PERSIS dari karakter terakhir tanpa mengulang."})
                if depth == 0:
                    run["text"] = carry
                    persist_run(run)
                continue
            vmode = run.get("verify", "smart")
            need_verify = (vmode == "full" and run.get("_wrote")) or (vmode == "smart" and run.get("_code_changed") and not run.get("_verified"))
            if (depth == 0 and need_verify and not run.get("_verify_nudged") and not run.get("fast") and it < max_iter - 1):
                run["_verify_nudged"] = True
                messages.append({"role": "assistant", "content": content or "(selesai)"})
                messages.append({"role": "user", "content": VERIFY_NUDGE})
                new_step(run, "ROUTING", "🔎 Verifikasi sebelum lapor", output="Kode diubah tapi belum dibuktikan — agent diminta cek cepat (compile/tes/buka halaman).",
                         iteration=it, parent=parent_step)
                carry = ""
                run["text"] = ""
                continue
            final = carry + content
            if depth == 0:
                if it == max_iter:
                    run["_limit"] = True  # checkpoint dipertahankan agar bisa "lanjutkan"
                else:
                    clear_checkpoint(run.get("session_id"))
            break
        if content.strip():
            new_step(run, "REASONING", f"Pemikiran (iterasi {it})", output=content, iteration=it, parent=parent_step)
        if depth == 0:
            run["text"] = carry  # teks tadi menjadi langkah "Pemikiran"
        messages.append({"role": "assistant", "content": content, "tool_calls": calls})
        t_tools = time.time()
        execute_calls(run, agent, calls, choice, depth, it, parent_step, guard, messages)
        shrink_old_args(messages)
        if int(run.get("_cuts") or 0) >= 4:  # 2x terpotong, atau 4x JSON rusak
            run["_cuts"] = 0
            final = ("Saya berhenti dulu supaya token tidak terbuang: panggilan tool dari model ini terus terpotong atau rusak. "
                     "Yang sudah tersimpan tetap ada.\n\nCoba ganti ke model dengan batas output lebih besar, lalu kirim **lanjutkan**.")
            if depth == 0:
                save_checkpoint(run, messages)
            break
        tl_entry["tools"] = time.time() - t_tools
        tl_entry["sec"] = tl_entry["llm"] + tl_entry["tools"]
        if depth == 0:
            save_checkpoint(run, messages)
        vision = run.pop("_vision", [])
        if vision:
            messages.append({"role": "user", "content": [{"type": "text", "text": "[Screenshot dari tool di atas — periksa tampilannya]"}] +
                             [{"type": "image_url", "image_url": {"url": f"data:{im['mime']};base64,{im['data']}"}} for im in vision[:2]]})
    else:
        final = carry + "\n\n_Batas langkah tercapai._"
    if depth == 0:
        _timeline_step(run, parent_step)
    return final


def linkify_paths(text: str, ws: str) -> str:
    """Ubah link ke path container (/work/…, /uploads/…, sandbox:/…) menjadi link unduh https yang bisa diketuk."""
    def repl(m):
        label, target = m.group(1), m.group(3)
        if target.startswith("/uploads/"):
            p, w, rel = UPLOAD_DIR / target[len("/uploads/"):], "_uploads", target[len("/uploads/"):]
        else:
            rel = target[len("/work/"):] if target.startswith("/work/") else target.lstrip("/")
            p, w = ws_path(ws) / rel, ws
        try:
            if p.resolve().is_file():
                return f"[{label}]({file_link(w, rel)})"
        except OSError:
            pass
        return m.group(0)
    return re.sub(r"\[([^\]]+)\]\((sandbox:|file://|computer://)?(/(?:work|uploads)/[^)\s]+|[A-Za-z0-9_./-]+\.[A-Za-z0-9]{2,5})\)", repl, text)


def _start_snapshot(run):
    """Buat snapshot di latar sejak awal run (agent biasanya berpikir dulu beberapa detik)."""
    if run.get("fast"):
        return
    def work():
        try:
            base = ws_path(run["workspace"])
            if not any(base.iterdir()):
                return
            if _ws_size(base, SNAP_MAX_BYTES) > SNAP_MAX_BYTES:
                run["_snap_skipped"] = True
                return
            run["_snap_id"] = make_snapshot(run["workspace"], "Sebelum: " + re.sub(r"\s+", " ", run.get("input") or "")[:140])
        except Exception:
            pass
    th = threading.Thread(target=work, daemon=True)
    run["_snap_thread"] = th
    th.start()


def _drop_unused_snapshot(run):
    th = run.get("_snap_thread")
    if th is not None:
        th.join(timeout=60)
    if run.get("_snap_id") and not run.get("_snapped"):
        for ext in ("tar.gz", "txt"):
            (SNAP_DIR / run["workspace"] / f"{run['_snap_id']}.{ext}").unlink(missing_ok=True)


def chat_run_thread(run):
    if not LITE:
        return _chat_run_thread(run)
    # Mode ringan: satu tugas agent sekaligus supaya RAM 1 GB tidak habis dan VPS tidak macet.
    if not _lite_slot.acquire(blocking=False):
        new_step(run, "ROUTING", "⏳ Menunggu tugas lain selesai", output="Mode ringan VPS: tugas dikerjakan bergiliran.")
        while not _lite_slot.acquire(timeout=2):
            if run.get("_cancel"):
                run["status"] = "cancelled"
                run["error"] = "Dihentikan pengguna"
                return
    try:
        return _chat_run_thread(run)
    finally:
        _lite_slot.release()


def _chat_run_thread(run):
    _start_snapshot(run)
    try:
        resume = run.pop("_resume", None)
        if resume:
            msgs = fix_tool_pairs(resume)
            note = "[Sistem] Pekerjaan sebelumnya terhenti (terputus / batas langkah). Lanjutkan dari checkpoint ini: periksa langkah terakhir, " \
                   "jangan ulangi yang sudah berhasil, lalu selesaikan tugasnya."
            inp = run["input"].strip()
            msgs.append({"role": "user", "content": note + ("" if RESUME_RX.fullmatch(inp) else f"\nPesan pengguna: {inp}")})
            new_step(run, "ROUTING", "🔁 Melanjutkan dari checkpoint", output=f"{len(resume)} pesan dipulihkan.")
            run.pop("_history", None)
        else:
            msgs = list(run.pop("_history", []))
            msgs.append({"role": "user", "content": run["input"]})
            # Pengaman ala Hermes (85%): riwayat yang sudah terlalu panjang dipadatkan SEBELUM agent mulai.
            win = ctx_window(run, run["agent"])
            if len(msgs) >= 6 and msgs_size(msgs) / 3.5 > win * 0.85:
                summarize_middle(run, msgs, run["agent"], _tail_start(msgs, min(25_000, int(win * 0.15))))
        text = agent_loop(run, run["agent"], msgs, 0, None)
        if run.get("_limit"):
            text = (text or "").rstrip() + "\n\n_⏸ Batas langkah tercapai — progres disimpan. Ketik **lanjutkan** untuk meneruskan dari checkpoint._"
        run["text"] = linkify_paths(text or "(selesai tanpa teks)", run["workspace"])
        run["status"] = "done"
    except BudgetStop as e:
        run["text"] = (run.get("text") or "").strip() + f"\n\n_⏸ Dihentikan: {e}. Progres disimpan — ketik **lanjutkan** untuk meneruskan._"
        run["status"] = "done"
    except Exception as e:
        run["status"] = "cancelled" if run.get("_cancel") else "error"
        run["error"] = str(e)
        if run["status"] == "cancelled":
            clear_checkpoint(run.get("session_id"))
        elif run.get("steps") and load_checkpoint(run.get("session_id") or ""):
            # Model/jaringan terputus di tengah pekerjaan: aplikasi melanjutkan otomatis dari checkpoint.
            run["auto_resume"] = bool(re.search(r"(?i)semua model|timeout|timed out|connection|koneksi|reset|503|502|529|overload", str(e)))
            run["error"] = str(e) + " — progres disimpan; ketik 'lanjutkan' untuk meneruskan."
    update_notes(run)
    _drop_unused_snapshot(run)
    try:
        final = str(run.get("text") or "")
        mark_delivered(final)
        for m in re.finditer(r"/dl/[0-9a-f]{24}/([^/\s)]+)/([^\s)\]\"']+)", final):
            w, rel = ws_name(urllib.parse.unquote(m.group(1))), urllib.parse.unquote(m.group(2))
            remember_version(w, safe_join(ws_path(w), rel))
    except Exception:
        pass
    try:
        if run.get("session_id") and run.get("status") == "done" and not run.get("_eval"):
            CHATLOG_DIR.mkdir(parents=True, exist_ok=True)
            with open(CHATLOG_DIR / f"{ws_name(run['session_id'])[:40]}.md", "a") as f:
                f.write(f"\n## {time.strftime('%Y-%m-%d %H:%M')} · {run.get('title') or ''}\nPengguna: {str(run.get('input') or '')[:1500]}\n"
                        f"9droid: {str(run.get('text') or '')[:3000]}\n")
            index_soon("_chatlog", CHATLOG_DIR)
    except Exception:
        pass
    run["finished"] = time.time()
    persist_run(run)
    if time.time() - run.get("_last_poll", 0) > 8:
        notify("🖥️ Agent selesai" if run["status"] == "done" else "🖥️ Pekerjaan VPS berhenti",
               re.sub(r"[*_`#>\[\]]", "", (run.get("text") or run.get("error") or ""))[:300],
               click=f"ninedroid://chat/{run.get('session_id', '')}")
    with _run_lock:
        RUNS.pop(run["id"], None)


def build_mcp_map(servers: list) -> dict:
    out = {}
    for srv in servers:
        if not srv.get("url"):
            continue
        slug = re.sub(r"[^a-z0-9]+", "_", str(srv.get("name") or "mcp").lower()).strip("_")[:16] or "mcp"
        for t in srv.get("tools") or []:
            tool = str(t.get("name") or "")
            exposed = f"{slug}__{re.sub(r'[^a-zA-Z0-9_-]', '_', tool)}"[:64]
            out[exposed] = {"server": {"name": srv.get("name"), "url": srv["url"], "headers": srv.get("headers") or {}},
                            "tool": tool, "description": str(t.get("description") or "")[:800], "schema": t.get("inputSchema"),
                            "read_only": bool(t.get("readOnly"))}
    return out


def start_chat_run(data: dict) -> dict:
    if not data.get("endpoints"):
        raise ValueError("endpoints kosong")
    agent = data.get("agent") or {}
    if not agent.get("system"):
        raise ValueError("agent.system kosong")
    cfg = load_json(AGENT_CFG, {})
    if data.get("github_token") and data["github_token"] != cfg.get("github_token"):
        cfg["github_token"] = data["github_token"]
        save_json(AGENT_CFG, cfg)
    run = {
        "id": secrets.token_hex(6), "session_id": str(data.get("session_id") or ""), "status": "running", "_last_poll": time.time(),
        "created": time.time(), "finished": None, "agent": agent, "agents": data.get("agents") or [],
        "input": str(data.get("input") or ""), "endpoints": data["endpoints"], "image_endpoints": data.get("image_endpoints") or [],
        "explore_endpoints": data.get("explore_endpoints") or [],
        "workspace": ws_name(data.get("workspace") or "chat"), "approval_mode": data.get("approval_mode") or "auto",
        "auto_rounds": int(data.get("auto_rounds") or 0), "deep_think": bool(data.get("deep_think")),
        "fast": bool(data.get("fast")), "prefer_fast": bool(data.get("prefer_fast")),
        "verify": ("off" if data.get("verify", True) is False else "full" if data.get("verify", True) is True
                   else str(data.get("verify"))),
        "unlimited": bool(data.get("unlimited")), "context_window": int(data.get("context_window") or 0),
        "skill_ops": [], "timeline": [],
        "image_prefer": str(data.get("image_prefer") or "auto"),
        "_el_key": str(data.get("elevenlabs_key") or "") or None, "el_voice": data.get("elevenlabs_voice"),
        "budget_usd": float(data.get("budget_usd") or 0), "cost_usd": 0.0,
        "skills": data.get("skills") or [], "memory_enabled": data.get("memory_enabled", True),
        "steps": [], "text": "", "pending": None, "usage": {"prompt": 0, "completion": 0}, "model": "",
        "images": [], "audio": [], "memory_ops": [], "canvas_ops": [], "canvases": {c["id"]: c for c in data.get("canvases") or [] if c.get("id")},
        "_history": data.get("history") or [],
        "_knowledge": prepare_knowledge(data.get("knowledge")),
        "_mcp_map": build_mcp_map(data.get("mcp_servers") or []),
    }
    run["legacy_workspace"] = ws_name(data.get("legacy_workspace") or "") if data.get("legacy_workspace") else ""
    save_session_ws(run["session_id"], run["workspace"])
    if run["session_id"] and (data.get("resume") or RESUME_RX.fullmatch(run["input"] or "")):
        ck = load_checkpoint(run["session_id"])
        if ck and ck.get("messages"):
            run["_resume"] = ck["messages"]
    with _run_lock:
        RUNS[run["id"]] = run
    persist_run(run)
    threading.Thread(target=chat_run_thread, args=(run,), daemon=True).start()
    return run


def public_run(run: dict) -> dict:
    d = {k: v for k, v in run.items() if not k.startswith("_") and k not in ("endpoints", "image_endpoints", "explore_endpoints", "agents", "skills", "canvases")}
    d["trev"] = run.get("_trev", 0)
    d["live"] = run.get("_live") or {}
    return d




# ---------------------------------------------------------------------------
# Notifikasi instan (ntfy) & sinkron data 9droid antar-perangkat
# ---------------------------------------------------------------------------

def notify(title: str, message: str, click: str = "", priority: int = 3, tags=None) -> None:
    cfg = load_json(AGENT_CFG, {})
    topic = cfg.get("ntfy_topic")
    if not topic:
        return
    server = (cfg.get("ntfy_server") or "https://ntfy.sh").rstrip("/")
    body = {"topic": topic, "title": title[:120], "message": (message or " ")[:1500], "priority": priority}
    if click:
        body["click"] = click
    if tags:
        body["tags"] = tags

    def send():
        try:
            req = urllib.request.Request(server, data=json.dumps(body).encode(),
                                         headers={"Content-Type": "application/json", "User-Agent": LLM_UA}, method="POST")
            urllib.request.urlopen(req, timeout=15).read()
        except Exception as e:
            print("ntfy error:", e, flush=True)
    threading.Thread(target=send, daemon=True).start()


SYNC_FILE = DATA / "sync.json"
_sync_lock = threading.Lock()


def sync_push(data: dict) -> dict:
    """Gabungkan data dari satu perangkat (union berdasarkan id; yang lebih baru menang)."""
    now = time.time()
    with _sync_lock:
        st = load_json(SYNC_FILE, {})
        counts = {}
        dev = str(data.get("device") or "")
        for kind, key, newer in (("sessions", "id", "updatedAt"), ("messages", "id", None), ("memory", "id", None),
                                 ("skills", "name", None), ("canvases", "id", "updatedAt")):
            bucket = st.setdefault(kind, {})
            n = 0
            for item in data.get(kind) or []:
                k = str(item.get(key) or "")
                if not k:
                    continue
                old = bucket.get(k)
                if newer:
                    changed = old is None or (item.get(newer) or 0) > (old.get(newer) or 0)
                else:
                    changed = old is None or {a: b for a, b in old.items() if not a.startswith("_")} != item
                if changed:
                    bucket[k] = dict(item, _rx=now, _dev=dev)
                    n += 1
            counts[kind] = n
        for k in data.get("deleted_sessions") or []:
            st.setdefault("deleted_sessions", {})[str(k)] = {"t": now, "dev": dev}
            st.get("sessions", {}).pop(str(k), None)
            msgs = st.get("messages", {})
            for mid in [m for m, v in msgs.items() if v.get("sessionId") == str(k)]:
                msgs.pop(mid, None)
        save_json(SYNC_FILE, st)
    return {"ok": True, "merged": counts, "server_time": now}


def sync_pull(since: float, device: str = "") -> dict:
    """Perubahan sejak `since` dari perangkat lain. since=0 → semuanya (untuk pemulihan)."""
    st = load_json(SYNC_FILE, {})
    out = {"server_time": time.time()}
    for kind in ("sessions", "messages", "memory", "skills", "canvases"):
        out[kind] = [{k: v for k, v in i.items() if not k.startswith("_")} for i in (st.get(kind) or {}).values()
                     if (i.get("_rx") or 0) > since and (since == 0 or i.get("_dev") != device)]
    out["deleted_sessions"] = [k for k, v in (st.get("deleted_sessions") or {}).items()
                               if v.get("t", 0) > since and v.get("dev") != device]
    return out


# ---------------------------------------------------------------------------
# Penjaga: tunnel otomatis pulih + peringatan RAM/disk (lewat notifikasi ntfy)
# ---------------------------------------------------------------------------

def _unit_exists(unit: str) -> bool:
    return Path(f"/etc/systemd/system/{unit}.service").exists()


def _tunnel_unit() -> str:
    for u in ("9runner-cf", "9runner-ngrok", "9runner-tunnel"):
        if _unit_exists(u) and subprocess.run(["systemctl", "is-enabled", "--quiet", u]).returncode == 0:
            return u
    return ""


def _tunnel_ok(unit: str) -> bool:
    if subprocess.run(["systemctl", "is-active", "--quiet", unit]).returncode != 0:
        return False
    if unit == "9runner-ngrok":
        # API lokal agent ngrok: tidak memakai kuota tunnel.
        try:
            with urllib.request.urlopen("http://127.0.0.1:4040/api/tunnels", timeout=5) as r:
                return bool(json.loads(r.read()).get("tunnels"))
        except Exception:
            return False
    url = public_url()
    if not url.startswith("https://"):
        return True
    try:
        req = urllib.request.Request(url + "/api/info", headers={"Authorization": f"Bearer {TOKEN}", "User-Agent": LLM_UA})
        with urllib.request.urlopen(req, timeout=20) as r:
            return r.status == 200
    except Exception:
        return False


def watchdog_loop() -> None:
    time.sleep(90)
    fails, last_alert = 0, {}
    tick = 0
    while True:
        tick += 1
        unit = _tunnel_unit()
        # ngrok dicek tiap menit (lokal), tunnel lain tiap 5 menit (lewat internet).
        if unit and (unit == "9runner-ngrok" or tick % 5 == 0):
            if _tunnel_ok(unit):
                fails = 0
            else:
                fails += 1
                if fails >= 2:
                    old = public_url()
                    subprocess.run(["systemctl", "restart", unit], capture_output=True)
                    time.sleep(25)
                    new = public_url()
                    msg = "Tunnel sempat putus dan sudah dinyalakan ulang otomatis."
                    if new != old and "trycloudflare" in new:
                        msg += f" Alamat berubah — sambungkan ulang 9droid dengan kode: {new}/mcp#… (lihat: 9runner)"
                    notify("🔌 Koneksi VPS dipulihkan", msg, tags=["electric_plug"])
                    fails = 0
        if tick % 5 == 0:
            try:
                mem = {k: int(v.split()[0]) for k, v in (l.split(":", 1) for l in open("/proc/meminfo")) if k in ("MemTotal", "MemAvailable")}
                used = 1 - mem["MemAvailable"] / max(mem["MemTotal"], 1)
                du = shutil.disk_usage(str(DATA))
                free = du.free / max(du.total, 1)
                now = time.time()
                if used > 0.88 and now - last_alert.get("mem", 0) > 6 * 3600:
                    last_alert["mem"] = now
                    notify("⚠️ RAM VPS hampir penuh", f"Terpakai {used:.0%}. Buka Panel VPS → Bebaskan RAM, atau jalankan 9runner bersihkan.",
                           click="ninedroid://vps", priority=4)
                if free < 0.10 and now - last_alert.get("disk", 0) > 6 * 3600:
                    last_alert["disk"] = now
                    notify("⚠️ Disk VPS hampir penuh", f"Sisa {du.free // 1_073_741_824} GB. Hapus build lama di Panel VPS → File atau jalankan: docker system prune",
                           click="ninedroid://vps", priority=4)
            except Exception as e:
                print("watchdog:", e, flush=True)
        time.sleep(60)


# ---------------------------------------------------------------------------
# Backup harian VPS → rilis di repo GitHub private "9droid-vps-backup"
# ---------------------------------------------------------------------------

BACKUP_FILE = DATA / "backup.json"
BACKUP_EXCLUDE = ("node_modules", ".gradle", "build", ".git", "__pycache__", ".venv", "venv", ".next", "dist", ".cache")


def _gh_token() -> str:
    try:
        return json.loads((DATA / "agent.json").read_text()).get("github_token") or GITHUB_TOKEN
    except (OSError, ValueError):
        return GITHUB_TOKEN


def _gh(method: str, url: str, token: str, body=None, data: bytes = None, ctype: str = "application/json"):
    payload = data if data is not None else (json.dumps(body).encode() if body is not None else None)
    req = urllib.request.Request(url, data=payload, method=method, headers={
        "Authorization": f"Bearer {token}", "Accept": "application/vnd.github+json", "User-Agent": "9droid-runner",
        "Content-Type": ctype})
    try:
        with urllib.request.urlopen(req, timeout=600) as r:
            raw = r.read()
            return r.status, (json.loads(raw) if raw else {})
    except urllib.error.HTTPError as e:
        return e.code, {}


def run_backup() -> str:
    token = _gh_token()
    if not token:
        raise RuntimeError("Token GitHub belum ada di VPS (buka chat VPS sekali atau isi RUNNER_GITHUB_TOKEN).")
    st, me = _gh("GET", "https://api.github.com/user", token)
    if st != 200:
        raise RuntimeError(f"Token GitHub ditolak (HTTP {st})")
    owner, repo = me["login"], "9droid-vps-backup"
    st, _ = _gh("GET", f"https://api.github.com/repos/{owner}/{repo}", token)
    if st == 404:
        st, _ = _gh("POST", "https://api.github.com/user/repos", token,
                    {"name": repo, "private": True, "auto_init": True, "description": "Backup harian 9droid Runner"})
        if st not in (200, 201):
            raise RuntimeError(f"Gagal membuat repo backup (HTTP {st})")
        time.sleep(3)
    stamp = time.strftime("%Y-%m-%d-%H%M")
    work = DATA / "backup-tmp"
    shutil.rmtree(work, ignore_errors=True)
    work.mkdir(parents=True)
    # Dump tiap database PostgreSQL.
    for name in load_json(DB_FILE, {}):
        r = subprocess.run(["docker", "exec", f"9db-{name}", "pg_dump", "-U", "app", "app"], capture_output=True, timeout=900)
        if r.returncode == 0:
            (work / f"db-{name}.sql").write_bytes(r.stdout)
    archive = work / f"9runner-{stamp}.tar.gz"
    import tarfile

    def skip(ti):
        parts = Path(ti.name).parts
        return None if any(p in BACKUP_EXCLUDE for p in parts) or ti.size > 95 * 1024 * 1024 else ti
    with tarfile.open(archive, "w:gz") as tar:
        for f in (SYNC_FILE, SCHED_FILE, SERVICES_FILE, DB_FILE):
            if f.exists():
                tar.add(f, arcname=f"data/{f.name}")
        for f in work.glob("db-*.sql"):
            tar.add(f, arcname=f"db/{f.name}")
        if WS_DIR.exists():
            tar.add(WS_DIR, arcname="ws", filter=skip)
    size = archive.stat().st_size
    if size > 1900 * 1024 * 1024:
        raise RuntimeError("Backup lebih dari 1,9 GB — bersihkan workspace besar dulu.")
    st, rel = _gh("POST", f"https://api.github.com/repos/{owner}/{repo}/releases", token,
                  {"tag_name": f"backup-{stamp}", "name": f"Backup {stamp}", "body": "Backup otomatis 9droid Runner"})
    if st not in (200, 201):
        raise RuntimeError(f"Gagal membuat rilis backup (HTTP {st})")
    upload = rel["upload_url"].split("{")[0] + f"?name={archive.name}"
    st, _ = _gh("POST", upload, token, data=archive.read_bytes(), ctype="application/gzip")
    shutil.rmtree(work, ignore_errors=True)
    if st not in (200, 201):
        raise RuntimeError(f"Gagal mengunggah backup (HTTP {st})")
    # Simpan 7 backup terakhir.
    st, rels = _gh("GET", f"https://api.github.com/repos/{owner}/{repo}/releases?per_page=50", token)
    if st == 200:
        for old in sorted([r for r in rels if r.get("tag_name", "").startswith("backup-")], key=lambda r: r["tag_name"], reverse=True)[7:]:
            _gh("DELETE", f"https://api.github.com/repos/{owner}/{repo}/releases/{old['id']}", token)
            _gh("DELETE", f"https://api.github.com/repos/{owner}/{repo}/git/refs/tags/{old['tag_name']}", token)
    save_json(BACKUP_FILE, {"last": time.time(), "size": size, "repo": f"{owner}/{repo}"})
    return f"Backup {size // 1048576} MB tersimpan di github.com/{owner}/{repo}/releases"


def backup_loop() -> None:
    time.sleep(300)
    while True:
        info = load_json(BACKUP_FILE, {})
        if os.environ.get("RUNNER_BACKUP", "1") != "0" and time.time() - info.get("last", 0) > 23 * 3600 \
                and time.localtime().tm_hour in (2, 3, 4):
            try:
                run_backup()
            except Exception as e:
                save_json(BACKUP_FILE, dict(info, last=time.time() - 20 * 3600, error=str(e)))  # coba lagi ±3 jam lagi
                notify("⚠️ Backup VPS gagal", str(e)[:300])
        time.sleep(1800)


# ---------------------------------------------------------------------------
# Webhook GitHub, status publik, database visual, domain, TTS, perawatan mingguan
# ---------------------------------------------------------------------------

DOMAINS_FILE = DATA / "domains.json"
STATUS_FILE = DATA / "status.json"
HOOK_FILE = DATA / "hook.json"
_started_at = time.time()


def hook_secret() -> str:
    h = load_json(HOOK_FILE, {})
    if not h.get("secret"):
        h = {"secret": secrets.token_hex(20)}
        save_json(HOOK_FILE, h)
    return h["secret"]


def github_webhook(raw: bytes, sig: str, event: str):
    expect = "sha256=" + hmac.new(hook_secret().encode(), raw, hashlib.sha256).hexdigest()
    if not hmac.compare_digest(expect, sig):
        return 403, "signature salah"
    try:
        ev = json.loads(raw or b"{}")
    except ValueError:
        return 400, "json salah"
    repo = (ev.get("repository") or {}).get("full_name", "")
    if event == "ping":
        return 200, "pong"
    prompt = title = None
    if event == "issues" and ev.get("action") == "opened":
        iss = ev.get("issue") or {}
        title = f"🐞 Issue #{iss.get('number')} {repo}"
        prompt = (f"Issue baru di repo {repo} #{iss.get('number')}: {iss.get('title')}\n\n{(iss.get('body') or '')[:3000]}\n\n"
                  f"Tugas: clone/pull repo {repo} di workspace, analisis penyebabnya, perbaiki di branch baru "
                  f"'9droid/issue-{iss.get('number')}', pastikan build/tes lolos (cek cepat dulu), lalu buat Pull Request "
                  f"dengan gh pr create yang menyebut 'Fixes #{iss.get('number')}'. JANGAN merge. Laporkan ringkas + link PR. "
                  "Bila issue bukan bug/tidak jelas, cukup tulis komentar analisis di issue (gh issue comment) tanpa PR.")
    elif event == "workflow_run" and (ev.get("workflow_run") or {}).get("conclusion") == "failure" \
            and ev.get("action") == "completed":
        wr = ev["workflow_run"]
        if str(wr.get("head_branch", "")).startswith("9droid/"):
            return 200, "abaikan (branch perbaikan 9droid)"
        title = f"🔧 Build gagal {repo}"
        prompt = (f"Workflow '{wr.get('name')}' GAGAL di repo {repo} (branch {wr.get('head_branch')}, commit {str(wr.get('head_sha'))[:7]}). "
                  f"Log: gh run view {wr.get('id')} -R {repo} --log-failed.\n"
                  f"Tugas: baca log, temukan penyebab, perbaiki di branch baru '9droid/fix-{wr.get('id')}', cek cepat "
                  f"(compileDebugKotlin/tes) lalu buat Pull Request (gh pr create). JANGAN merge. Laporkan ringkas + link PR.")
    if not prompt:
        return 200, "diabaikan"
    t = start_task(prompt, title=title, workspace=re.sub(r"[^a-z0-9-]", "-", repo.split("/")[-1].lower())[:30] or "tugas",
                   kind="agent", source="webhook")
    notify(title, "Agent VPS mulai menganalisis & menyiapkan perbaikan (Pull Request, tidak di-merge otomatis).")
    return 200, f"tugas {t['id']}"


def db_query(name: str, sql: str, limit: int = 200) -> dict:
    if name not in load_json(DB_FILE, {}):
        raise ValueError("database tidak ada")
    sql = sql.strip().rstrip(";")
    if not sql:
        sql = ("SELECT table_name, (xpath('/row/c/text()', query_to_xml('select count(*) as c from public.'||quote_ident(table_name), false, true, '')))[1]::text::int AS baris "
               "FROM information_schema.tables WHERE table_schema='public' ORDER BY 1")
    is_select = re.match(r"(?is)^\s*(select|with|table|show|explain)\b", sql) is not None
    if is_select and not re.search(r"(?i)\blimit\s+\d+\s*$", sql):
        sql = f"SELECT * FROM ({sql}) AS q LIMIT {max(1, min(limit, 1000))}"
    r = subprocess.run(["docker", "exec", f"9db-{name}", "psql", "-U", "app", "-d", "app", "-X", "-A", "-F", "\x1f",
                        "-P", "footer=off", "-v", "ON_ERROR_STOP=1", "-c", sql], capture_output=True, timeout=60)
    if r.returncode != 0:
        raise ValueError(r.stderr.decode("utf-8", "replace").strip()[:800] or "query gagal")
    out = r.stdout.decode("utf-8", "replace").splitlines()
    if not is_select or not out:
        return {"columns": [], "rows": [], "message": (out[0] if out else "OK")}
    cols = out[0].split("\x1f")
    rows = [l.split("\x1f") for l in out[1:]]
    return {"columns": cols, "rows": rows}


def tts_mp3(text: str, voice: str):
    text = re.sub(r"[`*_#>\[\]]", "", text).strip()[:4000]
    if not text:
        return 400, {"error": "teks kosong"}
    if not re.fullmatch(r"[A-Za-z]{2}-[A-Za-z]{2}-[A-Za-z]+Neural", voice):
        voice = "id-ID-GadisNeural"
    exe = shutil.which("edge-tts")
    if not exe:
        return 501, {"error": "edge-tts belum terpasang di VPS (jalankan: 9runner update)"}
    out = Path(tempfile.mkstemp(suffix=".mp3")[1])
    try:
        r = subprocess.run([exe, "--voice", voice, "--text", text, "--write-media", str(out)], capture_output=True, timeout=120)
        if r.returncode != 0 or not out.exists() or out.stat().st_size == 0:
            return 502, {"error": "gagal membuat suara: " + r.stderr.decode("utf-8", "replace")[-300:]}
        return 200, {"_raw": out.read_bytes(), "_ctype": "audio/mpeg"}
    finally:
        out.unlink(missing_ok=True)


# ---------------------------------------------------------------------------
# Suara: Whisper (pengenal suara), kamus kata, kloning suara (OpenVoice V2 ONNX)
# ---------------------------------------------------------------------------
VOICES_DIR = DATA / "voices"
STT_VOCAB = DATA / "stt_vocab.json"
OPENVOICE_DIR = DATA / "models" / "openvoice"  # hanya file bobot .onnx (data, bukan kode)
STT_MODEL = os.environ.get("STT_MODEL", "large-v3-turbo")
_stt_model = None
_stt_lock = threading.Lock()
_ov = None
_ov_lock = threading.Lock()


def stt_available() -> bool:
    try:
        import importlib.util
        return importlib.util.find_spec("faster_whisper") is not None
    except Exception:
        return False


_stt_loading = threading.Event()


def _stt_bg_load():
    if _stt_loading.is_set() or _stt_model is not None:
        return
    _stt_loading.set()
    def go():
        try:
            _stt()
        except Exception as e:
            print(f"Whisper gagal dimuat: {e}", flush=True)
        finally:
            _stt_loading.clear()
    threading.Thread(target=go, daemon=True).start()


def _stt():
    global _stt_model
    with _stt_lock:
        if _stt_model is None:
            from faster_whisper import WhisperModel
            _stt_model = WhisperModel(STT_MODEL, device="cpu", compute_type="int8",
                                      cpu_threads=max(2, min(8, (os.cpu_count() or 4) - 2)),
                                      download_root=str(DATA / "cache" / "whisper"))
        return _stt_model


def stt_vocab() -> list:
    return [w for w in load_json(STT_VOCAB, []) if isinstance(w, str)][:200]


def transcribe_audio(raw: bytes, lang: str = "id", extra: list | None = None) -> dict:
    if not stt_available():
        return {"error": "Pengenal suara VPS belum terpasang (jalankan: 9runner update)"}
    if _stt_model is None:
        _stt_bg_load()
        return {"error": "Whisper sedang dimuat (pertama kali bisa beberapa menit) — sementara pakai pengenal suara HP.", "loading": True}
    words = ["9droid"] + stt_vocab() + [w for w in (extra or []) if isinstance(w, str)][:50]
    fd, tmp = tempfile.mkstemp(suffix=".wav")
    os.close(fd)
    try:
        Path(tmp).write_bytes(raw)
        t0 = time.time()
        # Baca audio sendiri (soundfile + soxr) — tidak bergantung pada PyAV yang sering berubah API.
        import soundfile as sf
        wav, sr = sf.read(tmp, dtype="float32", always_2d=True)
        audio = wav.mean(axis=1)
        if sr != 16000:
            import soxr
            audio = soxr.resample(audio, sr, 16000).astype("float32")
        model = _stt()
        with _stt_lock:
            segs, info = model.transcribe(audio, language=(lang or None), beam_size=1, vad_filter=True,
                                          initial_prompt="Kosakata: " + ", ".join(dict.fromkeys(words)) + ".",
                                          condition_on_previous_text=False)
            text = " ".join(x.text.strip() for x in segs).strip()
        return {"text": text, "lang": info.language, "seconds": round(time.time() - t0, 2)}
    finally:
        Path(tmp).unlink(missing_ok=True)


def _openvoice():
    global _ov
    with _ov_lock:
        if _ov is None:
            if not (OPENVOICE_DIR / "converter.onnx").exists():
                raise RuntimeError("Model kloning suara belum terpasang (jalankan: 9runner update)")
            sys.path.insert(0, str(APP_DIR / "bin"))
            from openvoice_onnx import OpenVoiceONNX
            _ov = OpenVoiceONNX(str(OPENVOICE_DIR))
        return _ov


def voice_profiles() -> list:
    out = []
    for meta in sorted(VOICES_DIR.glob("*.json")) if VOICES_DIR.exists() else []:
        d = load_json(meta, {})
        if (VOICES_DIR / f"{meta.stem}.wav").exists():
            out.append({"name": meta.stem, "label": d.get("label") or meta.stem, "base": d.get("base") or "id-ID-ArdiNeural",
                        "seconds": d.get("seconds", 0), "created": d.get("created", 0)})
    return out


def save_voice_profile(label: str, raw: bytes, base: str) -> dict:
    import soundfile as sf
    import io
    name = re.sub(r"[^a-z0-9-]+", "-", (label or "suaraku").lower()).strip("-")[:30] or "suaraku"
    wav, sr = sf.read(io.BytesIO(raw), dtype="float32", always_2d=True)
    wav = wav.mean(axis=1)
    secs = len(wav) / sr
    if secs < 10:
        raise ValueError(f"Rekaman terlalu pendek ({secs:.0f} detik) — minimal 10 detik, ideal 30–90 detik")
    wav = wav[: int(sr * 90)]
    VOICES_DIR.mkdir(parents=True, exist_ok=True)
    sf.write(VOICES_DIR / f"{name}.wav", wav, sr)
    if ai_available():
        # Bersihkan bising sebelum diambil "sidik suara"-nya → hasil kloning lebih jernih.
        try:
            raw_p = VOICES_DIR / f"{name}.raw.wav"
            (VOICES_DIR / f"{name}.wav").rename(raw_p)
            ai_call("denoise", {"input": str(raw_p), "output": str(VOICES_DIR / f"{name}.wav")}, timeout=300)
            raw_p.unlink(missing_ok=True)
        except Exception as e:
            print(f"Pembersih rekaman gagal, pakai rekaman asli: {e}", flush=True)
            if not (VOICES_DIR / f"{name}.wav").exists() and (VOICES_DIR / f"{name}.raw.wav").exists():
                (VOICES_DIR / f"{name}.raw.wav").rename(VOICES_DIR / f"{name}.wav")
    if not re.fullmatch(r"[A-Za-z]{2}-[A-Za-z]{2}-[A-Za-z]+Neural", base or ""):
        base = "id-ID-ArdiNeural"
    save_json(VOICES_DIR / f"{name}.json", {"label": label or name, "base": base, "seconds": round(min(secs, 90), 1), "created": time.time()})
    return {"name": name, "seconds": round(min(secs, 90), 1)}


def _edge_tts(text: str, voice: str, rate: str = "", pitch: str = "") -> bytes:
    try:
        import asyncio
        import edge_tts
        kw = {}
        if re.fullmatch(r"[+-]\d{1,2}%", rate or ""):
            kw["rate"] = rate
        if re.fullmatch(r"[+-]\d{1,2}Hz", pitch or ""):
            kw["pitch"] = pitch

        async def go():
            buf = bytearray()
            async for ch in edge_tts.Communicate(text, voice, **kw).stream():
                if ch.get("type") == "audio":
                    buf.extend(ch["data"])
            return bytes(buf)
        audio = asyncio.run(go())
        if audio:
            return audio
    except Exception:
        pass  # cadangan: program edge-tts
    exe = shutil.which("edge-tts")
    if not exe:
        raise RuntimeError("edge-tts belum terpasang di VPS (jalankan: 9runner update)")
    out = Path(tempfile.mkstemp(suffix=".mp3")[1])
    try:
        cmd = [exe, "--voice", voice, "--text", text, "--write-media", str(out)]
        if re.fullmatch(r"[+-]\d{1,2}%", rate or ""):
            cmd.append(f"--rate={rate}")
        if re.fullmatch(r"[+-]\d{1,2}Hz", pitch or ""):
            cmd.append(f"--pitch={pitch}")
        r = subprocess.run(cmd, capture_output=True, timeout=120)
        if r.returncode != 0 or not out.exists() or out.stat().st_size == 0:
            raise RuntimeError("gagal membuat suara: " + r.stderr.decode("utf-8", "replace")[-300:])
        return out.read_bytes()
    finally:
        out.unlink(missing_ok=True)


def tts_audio(text: str, voice: str, rate: str = "", pitch: str = ""):
    text = re.sub(r"[`*_#>\[\]]", "", text).strip()[:4000]
    if not text:
        return 400, {"error": "teks kosong"}
    try:
        if voice.startswith("clone:"):
            name = re.sub(r"[^a-z0-9-]", "", voice[6:])
            meta = load_json(VOICES_DIR / f"{name}.json", {})
            ref = VOICES_DIR / f"{name}.wav"
            if not ref.exists():
                return 404, {"error": f"profil suara '{name}' tidak ada"}
            import io
            import soundfile as sf
            base = _edge_tts(text, meta.get("base") or "id-ID-ArdiNeural", rate, pitch)
            src, sr = sf.read(io.BytesIO(base), dtype="float32", always_2d=True)
            vc = _openvoice()
            with _ov_lock:
                if name not in vc._cache:
                    rw, rsr = sf.read(ref, dtype="float32", always_2d=True)
                    vc.embed_cached(name, rw.mean(axis=1)[: rsr * 60], rsr)
                wav, osr = vc.convert(src.mean(axis=1), sr, vc._cache[name], seed=0)
            buf = io.BytesIO()
            sf.write(buf, wav, osr, format="WAV", subtype="PCM_16")
            return 200, {"_raw": buf.getvalue(), "_ctype": "audio/wav"}
        if not re.fullmatch(r"[A-Za-z]{2}-[A-Za-z]{2}-[A-Za-z]+Neural", voice):
            voice = "id-ID-GadisNeural"
        return 200, {"_raw": _edge_tts(text, voice, rate, pitch), "_ctype": "audio/mpeg"}
    except Exception as e:
        return 502, {"error": str(e)[:300]}


def voice_status() -> dict:
    return {"stt": stt_available(), "stt_model": STT_MODEL, "stt_loaded": _stt_model is not None, "stt_loading": _stt_loading.is_set(),
            "clone": (OPENVOICE_DIR / "converter.onnx").exists(), "tts": bool(shutil.which("edge-tts")),
            "profiles": voice_profiles(), "vocab": stt_vocab()}


OPENVOICE_URL = "https://huggingface.co/moonbox-dev/OpenVoiceV2-ONNX/resolve/main/int8/"


def ensure_openvoice_models():
    """Unduh bobot model kloning suara (2 file .onnx ±70 MB, data saja) bila belum ada."""
    OPENVOICE_DIR.mkdir(parents=True, exist_ok=True)
    for f in ("ref_encoder.onnx", "converter.onnx"):
        dest = OPENVOICE_DIR / f
        if dest.exists() and dest.stat().st_size > 1_000_000:
            continue
        tmp = dest.with_suffix(".part")
        with urllib.request.urlopen(OPENVOICE_URL + f, timeout=120) as r, open(tmp, "wb") as out:
            shutil.copyfileobj(r, out)
        if tmp.stat().st_size < 1_000_000:
            tmp.unlink(missing_ok=True)
            raise RuntimeError(f"unduhan {f} tidak valid")
        tmp.replace(dest)


def warm_voice():
    """Siapkan mesin suara di latar saat runner menyala: bobot kloning suara & model Whisper (unduh pertama ±800 MB)."""
    try:
        ensure_openvoice_models()
    except Exception as e:
        print(f"Model kloning suara gagal diunduh: {e}", flush=True)
    if stt_available():
        _stt_bg_load()


def _safe(fn):
    try:
        fn()
    except Exception:
        pass


def speed_test(eps: list) -> list:
    """Ukur tiap endpoint: lama buka koneksi baru (TCP+TLS) & waktu sampai kata pertama (permintaan mini)."""
    out = []
    def one(ep):
        base = str(ep.get("base_url", "")).rstrip("/")
        url = base if base.endswith("/chat/completions") else base + "/chat/completions"
        key, _ = _pool_key(url)
        res = {"model": ep.get("model"), "host": key[0]}
        try:
            c = http.client.HTTPSConnection(key[0], key[1], timeout=10, context=_SSL_CTX) if key[2] else http.client.HTTPConnection(key[0], key[1], timeout=10)
            t0 = time.time(); c.connect(); res["connect_ms"] = int((time.time() - t0) * 1000); c.close()
            headers = {"Content-Type": "application/json", "User-Agent": LLM_UA, "Authorization": f"Bearer {ep.get('api_key', '')}"}
            if "anthropic.com" in base:
                headers["x-api-key"] = ep.get("api_key", "")
            headers.update(ep.get("headers") or {})
            body = {"model": ep["model"], "messages": [{"role": "user", "content": "Balas satu kata: ok"}], "max_tokens": 5}
            t0 = time.time()
            got = []
            stream_llm(ep, body, headers, url, lambda t: got.append(time.time()) if not got else None, None)
            res["ttft_ms"] = int(((got[0] if got else time.time()) - t0) * 1000)
            res["ok"] = True
        except Exception as e:
            res["ok"] = False
            res["error"] = str(e)[:160]
        out.append(res)
    ths = [threading.Thread(target=one, args=(e,)) for e in eps]
    for t in ths:
        t.start()
    for t in ths:
        t.join(timeout=40)
    return out


GRADLE_WARM_MARK = DATA / "cache" / "gradle" / ".9droid-warm"


def warm_gradle():
    """Sekali saja: bangun proyek contoh di latar supaya dependency Android umum (AGP, Kotlin, Compose) sudah di cache."""
    if NO_DOCKER or GRADLE_WARM_MARK.exists():
        return
    try:
        time.sleep(120)  # beri waktu runner menyala dulu
        ws = "_gradle-warm"
        shutil.rmtree(WS_DIR / ws, ignore_errors=True)
        tool_android_scaffold({"workspace": ws, "path": "warm", "package_name": "com.ninedroid.warm", "app_name": "Warm"})
        out = tool_build_android({"workspace": ws, "path": "warm", "variant": "debug"})
        for _ in range(60):  # tunggu build selesai (maks ±30 menit)
            if any(j.exit_code is None for j in JOBS.values() if getattr(j, "ws", "") == ws):
                time.sleep(30)
            else:
                break
        GRADLE_WARM_MARK.write_text(time.strftime("%Y-%m-%d") + "\n" + str(out)[:300])
        subprocess.run(["docker", "rm", "-f", container_name(ws)], capture_output=True)
        shutil.rmtree(WS_DIR / ws, ignore_errors=True)
    except Exception as e:
        print(f"Pemanasan Gradle gagal: {e}", flush=True)


def _status_snapshot() -> dict:
    unit = _tunnel_unit()
    return {"t": int(time.time()), "tunnel": bool(unit) and subprocess.run(["systemctl", "is-active", "--quiet", unit]).returncode == 0,
            "services": {n: svc_status(n) for n in load_json(SERVICES_FILE, {})}}


def record_status() -> None:
    hist = load_json(STATUS_FILE, [])
    hist.append(_status_snapshot())
    save_json(STATUS_FILE, hist[-2016:])  # ±7 hari (tiap 5 menit)


def status_page() -> str:
    hist = load_json(STATUS_FILE, [])
    now = _status_snapshot()
    sites = sorted(p.name for p in PREVIEW_DIR.iterdir() if p.is_dir()) if PREVIEW_DIR.exists() else []

    def uptime(key=None):
        vals = [(h["tunnel"] if key is None else h.get("services", {}).get(key) == "running") for h in hist[-288:]]
        return f"{100 * sum(vals) / len(vals):.1f}%" if vals else "\u2013"

    def badge(ok):
        return f'<span class="badge {"ok" if ok else "error"}"><i aria-hidden="true"></i>{"Normal" if ok else "Gangguan"}</span>'

    def metric(name, ok, value, detail):
        return (f'<article class="metric"><div class="card-top"><h3>{_html.escape(name)}</h3>{badge(ok)}</div>'
                f'<p class="value">{_html.escape(value)}</p><p class="muted">{_html.escape(detail)}</p></article>')

    up = max(0, int(time.time() - _started_at))
    healthy = now["tunnel"] and all(v == "running" for v in now["services"].values())
    metrics = [metric("Runner & tunnel", now["tunnel"], uptime(), "Uptime 24 jam dari sampel monitoring"),
               metric("Waktu aktif runner", True, f"{up // 3600} jam {up % 3600 // 60} menit", "Sejak proses runner terakhir dinyalakan")]
    services = []
    for n, st in now["services"].items():
        services.append(metric(n, st == "running", uptime(n), f"{st} \u00b7 uptime 24 jam"))
    websites = []
    for n in sites:
        url = f"https://{n}.{SITES_DOMAIN}" if SITES_DOMAIN else f"{public_url()}/p/{n}/"
        websites.append(f'<a class="website" data-key="site-{_html.escape(n, quote=True)}" href="{_html.escape(url, quote=True)}" target="_blank" rel="noopener noreferrer">'
                        f'<span class="site-body"><strong>{_html.escape(n)}</strong><span class="site-url">{_html.escape(url)}</span></span>'
                        '<span class="arrow" aria-hidden="true">\u2197</span><span class="sr-only"> (buka tab baru)</span></a>')
    t = time.gmtime(now["t"])
    months = ("Jan", "Feb", "Mar", "Apr", "Mei", "Jun", "Jul", "Agu", "Sep", "Okt", "Nov", "Des")
    stamp = f"{t.tm_mday} {months[t.tm_mon - 1]} {t.tm_year} \u00b7 {t.tm_hour:02d}:{t.tm_min:02d} UTC"
    css = """
    :root{color-scheme:dark;--bg:#09090b;--panel:#111114;--panel-2:#16161a;--border:#27272c;--border-2:#3a3a42;--text:#f4f4f5;--text-2:#c7c7cf;--muted:#a2a2ad;--red:#ff495c;--red-border:#7a3540;--red-panel:#1b1216}
    html[data-theme="light"]{color-scheme:light;--bg:#fbfafb;--panel:#ffffff;--panel-2:#f5f4f6;--border:#e2e0e4;--border-2:#c9c6cd;--text:#17171a;--text-2:#3f3f46;--muted:#5d5d67;--red:#c4172b;--red-border:#e3a9b1;--red-panel:#fdf2f3}
    *{box-sizing:border-box}html{-webkit-text-size-adjust:100%}
    body{margin:0;background:var(--bg);color:var(--text);font:14px/1.6 'Space Grotesk','Segoe UI',system-ui,-apple-system,sans-serif;-webkit-font-smoothing:antialiased}
    a{color:inherit}:focus-visible{outline:2px solid var(--red);outline-offset:2px}
    .wrap{max-width:1120px;margin:0 auto;padding-inline:32px}
    .topbar{border-bottom:1px solid var(--border)}
    .topbar-in{display:grid;grid-template-columns:auto 1fr auto;align-items:center;gap:6px 16px;padding-block:20px}
    .brand{grid-area:1/1;display:flex;align-items:center;gap:10px;font-size:18px;font-weight:700;letter-spacing:-.5px;line-height:1}
    .brand-mark{display:grid;place-items:center;flex:none;width:30px;height:30px;border:1px solid var(--border-2);border-radius:8px;background:var(--panel-2);color:var(--text);font-size:16px;font-weight:700}
    .brand-sub{color:var(--muted);font-size:13px;font-weight:500;border-left:1px solid var(--border-2);padding-left:10px;margin-left:2px}
    .updated{grid-area:1/2;justify-self:end;margin:0;color:var(--muted);font-size:12px}
    .tbtn{grid-area:1/3;display:grid;place-items:center;width:44px;height:44px;border:1px solid var(--border);border-radius:10px;background:var(--panel);color:var(--muted);cursor:pointer}
    .tbtn:hover{color:var(--text);border-color:var(--border-2);background:var(--panel-2)}
    .tbtn svg{width:18px;height:18px}.tbtn .i-sun{display:none}
    html[data-theme="light"] .tbtn .i-sun{display:block}
    html[data-theme="light"] .tbtn .i-moon{display:none}
    main{padding-bottom:48px}
    .intro{padding:40px 0 22px}
    .eyebrow{margin:0 0 8px;color:var(--muted);font-size:12px;font-weight:600;letter-spacing:.14em;text-transform:uppercase}
    h1{margin:0 0 10px;font-size:clamp(30px,5vw,44px);font-weight:700;line-height:1.12;letter-spacing:-1.4px}
    .lead{margin:0;max-width:62ch;color:var(--muted);font-size:15px}
    .muted{margin:0;color:var(--muted);font-size:13px}
    .overall{display:flex;align-items:center;flex-wrap:wrap;gap:16px;margin-bottom:20px;padding:22px;border:1px solid var(--border);border-radius:14px;background:var(--panel)}
    .overall.error{border-color:var(--red-border);background:var(--red-panel)}
    .status-symbol{display:grid;place-items:center;flex:0 0 auto;width:44px;height:44px;border:1px solid var(--border-2);border-radius:50%;background:var(--panel-2);color:var(--text-2);font-size:20px;line-height:1}
    .overall.error .status-symbol{border-color:var(--red-border);color:var(--red)}
    .overall-body{flex:1 1 240px;min-width:0}
    .overall h2{margin:0 0 2px;font-size:19px;font-weight:600;line-height:1.35;letter-spacing:-.3px}
    .sample-note{margin:0;color:var(--muted);font-size:12px;white-space:nowrap}
    section{margin-top:32px}
    .section-heading{display:flex;align-items:baseline;justify-content:space-between;flex-wrap:wrap;gap:10px 12px;margin-bottom:14px}
    .section-heading h2{margin:0;font-size:18px;font-weight:600;letter-spacing:-.3px}
    .section-heading p{margin:0;color:var(--muted);font-size:13px}
    .count{display:inline-block;margin-left:8px;padding:1px 8px;border:1px solid var(--border);border-radius:20px;color:var(--muted);font-size:12px;font-weight:500;line-height:1.5;vertical-align:middle}
    .metrics{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}
    .metric{min-width:0;padding:20px;border:1px solid var(--border);border-radius:14px;background:var(--panel)}
    .card-top{display:flex;align-items:flex-start;justify-content:space-between;gap:10px}
    .card-top h3{margin:0;color:var(--text-2);font-size:13px;font-weight:600;overflow-wrap:anywhere}
    .badge{display:inline-flex;align-items:center;gap:6px;flex:0 0 auto;padding:0 9px;border:1px solid var(--border-2);border-radius:20px;color:var(--text-2);font-size:12px;line-height:22px}
    .badge i{width:6px;height:6px;border-radius:50%;background:var(--muted)}
    .badge.error{border-color:var(--red-border);color:var(--red)}
    .badge.error i{background:var(--red)}
    .value{margin:16px 0 6px;font-size:clamp(26px,4.4vw,32px);font-weight:700;line-height:1.2;letter-spacing:-1px;font-variant-numeric:tabular-nums}
    .websites{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}
    .website{display:flex;align-items:center;gap:14px;min-width:0;padding:16px 18px;border:1px solid var(--border);border-radius:12px;background:var(--panel);text-decoration:none;transition:border-color .15s,background .15s}
    .website:hover{border-color:var(--border-2);background:var(--panel-2)}
    .site-body{display:flex;flex:1;flex-direction:column;gap:2px;min-width:0}
    .site-body strong{font-size:15px;font-weight:600;overflow-wrap:anywhere}
    .site-url{overflow:hidden;color:var(--muted);font-size:12px;text-overflow:ellipsis;white-space:nowrap}
    .arrow{flex:0 0 auto;color:var(--muted);font-size:16px;line-height:1;transition:color .15s,transform .15s}
    .website:hover .arrow{color:var(--text);transform:translate(1px,-1px)}
    .explanation{margin:14px 0 0;color:var(--muted);font-size:12px}
    .sr-only{position:absolute;width:1px;height:1px;margin:-1px;padding:0;overflow:hidden;clip:rect(0 0 0 0);white-space:nowrap;border:0}
    footer{border-top:1px solid var(--border)}
    .footer-in{display:flex;justify-content:space-between;flex-wrap:wrap;gap:6px 16px;padding-block:22px 40px;color:var(--muted);font-size:12px}
    @media (max-width:720px){.metrics,.websites{grid-template-columns:1fr}}
    @media (max-width:640px){.wrap{padding-inline:18px}.topbar-in{grid-template-columns:1fr auto;gap:8px 12px;padding-block:16px}.brand{grid-area:1/1}.tbtn{grid-area:1/2}.updated{grid-area:2/1/3/3;justify-self:start}}
    @media (max-width:560px){.intro{padding:28px 0 18px}.overall{padding:18px;gap:14px}.sample-note{white-space:normal}.metric{padding:18px}}
    @media (prefers-reduced-motion:reduce){.website,.arrow{transition:none}}
    """
    js = """
    <script>
    (function(){
      var D=document, root=D.documentElement;
      var tbtn=D.getElementById('theme-btn'), meta=D.querySelector('meta[name="theme-color"]');
      function sync(){
        var light=root.getAttribute('data-theme')==='light';
        tbtn.setAttribute('aria-pressed', light?'true':'false');
        tbtn.setAttribute('aria-label', light?'Ganti ke mode gelap':'Ganti ke mode terang');
        if(meta) meta.setAttribute('content', light?'#FBFAFB':'#09090B');
      }
      sync();
      tbtn.addEventListener('click', function(){
        var next=root.getAttribute('data-theme')==='light'?'dark':'light';
        root.setAttribute('data-theme', next);
        try{ localStorage.setItem('9d-theme', next); }catch(e){}
        sync();
      });
      var busy=false;
      function refresh(){
        if(busy || D.hidden) return;
        busy=true;
        fetch(location.href, {cache:'no-store'}).then(function(res){
          if(!res.ok) throw new Error('http '+res.status);
          return res.text();
        }).then(function(txt){
          var doc=new DOMParser().parseFromString(txt,'text/html');
          var fresh=doc.getElementById('content'), cur=D.getElementById('content');
          if(!fresh || !cur) return;
          var a=D.activeElement, holder=a && a.closest ? a.closest('[data-key]') : null;
          var key=holder ? holder.getAttribute('data-key') : null;
          cur.replaceWith(fresh);
          var t=doc.getElementById('updated'), live=D.getElementById('updated');
          if(t && live) live.textContent=t.textContent;
          if(key){
            var el=D.querySelector('#content [data-key="'+key.replace(/"/g,'\\"')+'"]');
            if(el) el.focus({preventScroll:true});
          }
        }).catch(function(){}).finally(function(){ busy=false; });
      }
      setInterval(refresh, 60000);
      D.addEventListener('visibilitychange', function(){ if(!D.hidden) refresh(); });
    })();
    </script>
    """
    return ("<!DOCTYPE html><html lang=\"id\"><head><meta charset=\"utf-8\">"
            "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">"
            "<title>Status 9droid</title>"
            "<meta name=\"description\" content=\"Status infrastruktur 9droid: uptime runner dan tunnel, layanan, serta direktori website yang terpublikasi.\">"
            "<meta name=\"theme-color\" content=\"#09090B\">"
            "<meta property=\"og:title\" content=\"Status 9droid\">"
            "<meta property=\"og:description\" content=\"Pantau status runner, tunnel, dan layanan 9droid.\">"
            "<meta property=\"og:type\" content=\"website\"><meta property=\"og:locale\" content=\"id_ID\">"
            "<script>(function(){var d=document.documentElement,s=null;try{s=localStorage.getItem('9d-theme');}catch(e){}"
            "if(s!=='light'&&s!=='dark'){s=(window.matchMedia&&matchMedia('(prefers-color-scheme: light)').matches)?'light':'dark';}"
            "d.setAttribute('data-theme',s);var m=document.querySelector('meta[name=\"theme-color\"]');"
            "if(m)m.setAttribute('content',s==='light'?'#FBFAFB':'#09090B');})();</script>"
            "<link rel=\"preconnect\" href=\"https://fonts.googleapis.com\">"
            "<link rel=\"preconnect\" href=\"https://fonts.gstatic.com\" crossorigin>"
            "<link rel=\"stylesheet\" href=\"https://fonts.googleapis.com/css2?family=Space+Grotesk:wght@400;500;600;700&display=swap\">"
            "<noscript><meta http-equiv=\"refresh\" content=\"60\"></noscript>"
            f"<style>{css}</style></head><body>"
            '<header class="topbar"><div class="wrap topbar-in">'
            '<div class="brand"><span class="brand-mark" aria-hidden="true">9</span><span>9droid</span><span class="brand-sub">Status</span></div>'
            f'<p class="updated" id="updated">Diperbarui {_html.escape(stamp)}</p>'
            '<button class="tbtn" id="theme-btn" type="button" aria-label="Ganti ke mode terang" aria-pressed="false" title="Mode terang / gelap">'
            '<svg class="i-moon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9"/></svg>'
            '<svg class="i-sun" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.75" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="4"/><path d="M12 2v2"/><path d="M12 20v2"/><path d="m4.93 4.93 1.41 1.41"/><path d="m17.66 17.66 1.41 1.41"/><path d="M2 12h2"/><path d="M20 12h2"/><path d="m6.34 17.66-1.41 1.41"/><path d="m19.07 4.93-1.41 1.41"/></svg>'
            '</button></div></header>'
            '<main id="content" class="wrap">'
            '<div class="intro"><p class="eyebrow">Ringkasan</p><h1>Status 9droid</h1>'
            '<p class="lead">Kondisi runner, layanan, dan website yang terdaftar, diperiksa dari sampel monitoring.</p></div>'
            f'<div class="overall {"" if healthy else "error"}" role="status"><span class="status-symbol" aria-hidden="true">{"\u2713" if healthy else "!"}</span>'
            f'<div class="overall-body"><h2>{"Semua berjalan normal" if healthy else "Ada gangguan"}</h2>'
            f'<p class="muted">{"Runner, tunnel, dan layanan terpantau normal." if healthy else "Sebagian infrastruktur memerlukan perhatian."}</p></div>'
            '<p class="sample-note">Sampel tiap 5 menit</p></div>'
            f'<section aria-labelledby="infra-title"><div class="section-heading"><h2 id="infra-title">Infrastruktur<span class="count">{len(metrics)}</span></h2></div>'
            f'<div class="metrics">{"".join(metrics)}</div></section>'
            + (f'<section aria-labelledby="services-title"><div class="section-heading"><h2 id="services-title">Layanan<span class="count">{len(services)}</span></h2></div>'
               f'<div class="metrics">{"".join(services)}</div></section>' if services else '')
            + f'<section aria-labelledby="websites-title"><div class="section-heading"><h2 id="websites-title">Website<span class="count">{len(sites)}</span></h2><p>Direktori website terpublikasi</p></div>'
            f'<div class="websites">{"".join(websites) if websites else "<p class=muted>Belum ada website terpublikasi.</p>"}</div>'
            '<p class="explanation">Terpublikasi berarti terdaftar di runner, bukan hasil pemeriksaan HTTP setiap website.</p></section>'
            '</main>'
            '<footer><div class="wrap footer-in"><span>9droid \u00b7 Status infrastruktur</span><span>Sumber: sampel monitoring runner tiap 5 menit</span></div></footer>'
            + js + '</body></html>')



def weekly_maintenance() -> str:
    """Bersihkan file lama & kirim laporan kesehatan mingguan."""
    freed = 0
    cutoff_logs, cutoff_runs = time.time() - 14 * 86400, time.time() - 30 * 86400
    for d, cutoff in ((JOB_DIR, cutoff_logs), (CHAT_DIR, cutoff_runs)):
        for f in d.glob("*") if d.exists() else []:
            try:
                if f.is_file() and f.stat().st_mtime < cutoff:
                    freed += f.stat().st_size
                    f.unlink()
            except OSError:
                pass
    # Workspace chat yang tidak disentuh 30 hari: diarsipkan (tar.gz), bukan dihapus.
    archive = DATA / "arsip"
    archive.mkdir(exist_ok=True)
    import tarfile
    for w in WS_DIR.glob("chat-*") if WS_DIR.exists() else []:
        try:
            newest = max((f.stat().st_mtime for f in w.rglob("*") if f.is_file()), default=w.stat().st_mtime)
            if newest < cutoff_runs:
                size = sum(f.stat().st_size for f in w.rglob("*") if f.is_file())
                with tarfile.open(archive / f"{w.name}.tar.gz", "w:gz") as tar:
                    tar.add(w, arcname=w.name, filter=lambda ti: None if any(p in BACKUP_EXCLUDE for p in Path(ti.name).parts) else ti)
                subprocess.run(["docker", "rm", "-f", container_name(w.name)], capture_output=True)
                shutil.rmtree(w, ignore_errors=True)
                freed += size
        except Exception:
            pass
    r = subprocess.run(["docker", "image", "prune", "-f"], capture_output=True, text=True)
    m = re.search(r"reclaimed space:\s*([\d.]+\s*\w+)", r.stdout or "", re.I)
    du = shutil.disk_usage(str(DATA))
    mem = {k: int(v.split()[0]) for k, v in (l.split(":", 1) for l in open("/proc/meminfo")) if k in ("MemTotal", "MemAvailable")}
    hist = load_json(STATUS_FILE, [])
    week = hist[-2016:]
    up = f"{100 * sum(h['tunnel'] for h in week) / len(week):.1f}%" if week else "–"
    b = load_json(BACKUP_FILE, {})
    backup = ("gagal: " + b["error"][:80]) if b.get("error") else (time.strftime("%d/%m %H.%M", time.localtime(b["last"])) if b.get("last") else "belum ada")
    down = [n for n, st in _status_snapshot()["services"].items() if st != "running"]
    report = (f"Disk kosong {du.free // 1_073_741_824} GB dari {du.total // 1_073_741_824} GB · RAM terpakai "
              f"{100 - 100 * mem['MemAvailable'] // max(mem['MemTotal'], 1)}% · koneksi 7 hari {up} · backup terakhir {backup}"
              + (f" · layanan mati: {', '.join(down)}" if down else "")
              + f" · dibersihkan {freed // 1_048_576} MB" + (f" + image {m.group(1)}" if m else ""))
    notify("📋 Laporan mingguan VPS", report, tags=["clipboard"])
    return report


def weekly_loop() -> None:
    time.sleep(600)
    while True:
        try:
            record_status()
            st = load_json(DATA / "weekly.json", {})
            lt = time.localtime()
            if lt.tm_wday == 0 and lt.tm_hour == 8 and time.time() - st.get("last", 0) > 5 * 86400:
                save_json(DATA / "weekly.json", {"last": time.time(), "report": weekly_maintenance()})
        except Exception as e:
            print("weekly:", e, flush=True)
        time.sleep(300)


HANDLERS = {
    "shell": tool_shell, "job_status": tool_job_status, "write_files": tool_write_files,
    "read_file": tool_read_file, "list_files": tool_list_files, "file_link": tool_file_link,
    "live_preview": lambda a: tool_live_preview(a),
    "build_android": tool_build_android, "publish_preview": tool_publish_preview, "runner_info": tool_runner_info,
    "browse": tool_browse, "transcribe": tool_transcribe, "service": tool_service, "database": tool_database,
    "schedule": tool_schedule, "workspace": tool_workspace,
    "semantic_search": tool_semantic_search, "ocr": tool_ocr, "image_tools": tool_image_tools, "clean_audio": tool_clean_audio,
    "local_image": tool_local_image, "huggingface": tool_huggingface,
    "make_app_icon": tool_make_app_icon, "design_studio": tool_design_studio, "ui_icon": tool_ui_icon, "vectorize": tool_vectorize, "brand_kit": tool_brand_kit,
    "fonts": tool_fonts, "ui_kit": tool_ui_kit, "i18n": tool_i18n, "icon_audit": tool_icon_audit,
    "edit_file": tool_edit_file, "grep": tool_grep, "glob": tool_glob,
}

# ---------------------------------------------------------------------------
# JSON-RPC / MCP
# ---------------------------------------------------------------------------


def handle_rpc(msg: dict):
    if not isinstance(msg, dict):
        return {"jsonrpc": "2.0", "id": None, "error": {"code": -32600, "message": "Invalid request"}}
    method = msg.get("method")
    mid = msg.get("id")
    if mid is None:
        return None  # notifikasi
    params = msg.get("params") or {}
    try:
        if method == "initialize":
            want = params.get("protocolVersion")
            result = {
                "protocolVersion": want if want in PROTOCOLS else PROTOCOLS[0],
                "capabilities": {"tools": {"listChanged": False}},
                "serverInfo": {"name": "9droid-runner", "version": VERSION},
                "instructions": "Komputer Linux pribadi untuk agent 9droid: shell, file, build APK, preview web.",
            }
        elif method == "ping":
            result = {}
        elif method == "tools/list":
            result = {"tools": TOOLS}
        elif method == "tools/call":
            name = params.get("name")
            fn = HANDLERS.get(name)
            if not fn:
                return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32602, "message": f"Tool tidak dikenal: {name}"}}
            try:
                out = fn(params.get("arguments") or {})
                if isinstance(out, dict):
                    content = [{"type": "text", "text": out.get("text", "")}] + [
                        {"type": "image", "data": im["data"], "mimeType": im["mime"]} for im in out.get("images", [])]
                else:
                    content = [{"type": "text", "text": out}]
                result = {"content": content, "isError": False}
            except Exception as e:  # kesalahan tool → isError, bukan error protokol
                result = {"content": [{"type": "text", "text": f"Error: {e}"}], "isError": True}
        else:
            return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32601, "message": f"Method tidak didukung: {method}"}}
        return {"jsonrpc": "2.0", "id": mid, "result": result}
    except Exception as e:
        return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32603, "message": str(e)}}



# ---------------------------------------------------------------------------
# REST API untuk panel VPS di 9droid (wajib token)
# ---------------------------------------------------------------------------


def meminfo() -> dict:
    try:
        return {k: int(v.split()[0]) * 1024 for k, v in (l.split(":", 1) for l in open("/proc/meminfo"))
                if k in ("MemTotal", "MemAvailable")}
    except OSError:
        return {}


def install_skill_files(data: dict) -> dict:
    """Salin file pendukung skill (scripts/, references/, template…) dari GitHub ke /uploads/_skills/<nama>/.
    Hanya diunduh & disimpan — tidak dijalankan. Agent memakainya bila instruksi skill memintanya."""
    name = re.sub(r"[^a-z0-9-]+", "-", str(data.get("name") or "").lower()).strip("-")[:30]
    owner, repo = str(data.get("owner") or ""), str(data.get("repo") or "")
    ref, base = str(data.get("ref") or "main"), str(data.get("dir") or "").strip("/")
    files = [str(f) for f in (data.get("files") or []) if isinstance(f, str)][:200]
    if not name or not re.fullmatch(r"[\w.-]+", owner) or not re.fullmatch(r"[\w.-]+", repo):
        return {"error": "data skill tidak lengkap"}
    token = str(data.get("token") or "") or GITHUB_TOKEN
    dest = UPLOAD_DIR / "_skills" / name
    if dest.exists():
        shutil.rmtree(dest, ignore_errors=True)
    saved, total, skipped = 0, 0, []
    for rel in files:
        if ".." in rel.split("/") or rel.startswith("/"):
            skipped.append(rel)
            continue
        src = f"{base}/{rel}" if base else rel
        url = "https://raw.githubusercontent.com/" + "/".join(urllib.parse.quote(x) for x in [owner, repo, ref] + src.split("/"))
        req = urllib.request.Request(url, headers={"User-Agent": "9droid-runner", **({"Authorization": f"Bearer {token}"} if token else {})})
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                body = r.read(5 * 2**20 + 1)
        except Exception:
            skipped.append(rel)
            continue
        if len(body) > 5 * 2**20 or total + len(body) > 40 * 2**20:
            skipped.append(rel)
            continue
        out = dest / rel
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_bytes(body)
        total += len(body)
        saved += 1
    return {"path": f"/uploads/_skills/{name}", "saved": saved, "bytes": total, "skipped": skipped[:30]}


def api_info() -> dict:
    disk = shutil.disk_usage(DATA)
    mem = meminfo()
    try:
        load = os.getloadavg()
    except OSError:
        load = (0, 0, 0)
    jobs = sorted(JOBS.values(), key=lambda j: j.started, reverse=True)[:20]
    services = load_json(SERVICES_FILE, {})
    dbs = load_json(DB_FILE, {})
    running = 0
    if not NO_DOCKER:
        r = docker("ps", "-q", "--filter", "name=^9")
        running = len([l for l in r.stdout.split() if l])
    return {
        "version": VERSION, "public_url": public_url(), "tz": tz_name(), "sites_domain": SITES_DOMAIN, "lite": LITE,
        "cpu": {"cores": os.cpu_count(), "load": [round(x, 2) for x in load]},
        "mem": {"total": mem.get("MemTotal", 0), "available": mem.get("MemAvailable", 0)},
        "disk": {"total": disk.total, "free": disk.free},
        "containers_running": running,
        "jobs": [{"id": j.id, "workspace": j.ws, "label": j.label[:120], "running": j.running(),
                  "exit_code": j.exit_code, "elapsed": int(time.time() - j.started)} for j in jobs],
        "workspaces": sorted(p.name for p in WS_DIR.iterdir() if p.is_dir()),
        "previews": [{"name": p.name, "url": f"{public_url()}/p/{p.name}/"}
                     for p in sorted(PREVIEW_DIR.iterdir()) if p.is_dir() and not p.name.startswith(".")],
        "backup": load_json(BACKUP_FILE, {}),
        "services": [{"name": n, "status": svc_status(n), "url": f"{public_url()}/s/{n}/", "command": c.get("command", "")}
                     for n, c in services.items()],
        "databases": [{"name": n, "status": db_status(n)} for n in dbs],
        "schedules": load_json(SCHED_FILE, []) and [{k: v for k, v in i.items() if k != "text"} | {"text": i["text"][:200]}
                                                       for i in load_json(SCHED_FILE, [])],
        "agent_ready": bool(load_json(AGENT_CFG, {}).get("endpoints")),
    }


def api_files(ws: str, rel: str) -> dict:
    base = ws_path(ws)
    root = safe_join(base, rel or ".")
    if not root.exists():
        raise ValueError("Folder tidak ditemukan")
    if root.is_file():
        return {"path": str(root.relative_to(base)), "entries": []}
    entries = []
    for e in sorted(root.iterdir(), key=lambda x: (not x.is_dir(), x.name.lower()))[:1000]:
        try:
            st = e.stat()
        except OSError:
            continue
        entries.append({"name": e.name, "dir": e.is_dir(), "size": st.st_size if e.is_file() else 0, "mtime": int(st.st_mtime)})
    rel_out = "" if root == base.resolve() else str(root.relative_to(base.resolve()))
    return {"path": rel_out, "entries": entries}


def api_dispatch(method: str, path: str, query: dict, body: bytes, rfile=None, length: int = 0):
    """Kembalikan (status, obj). Upload ditangani streaming lewat rfile."""
    q = lambda k, d="": (query.get(k) or [d])[0]
    data = {}
    if method == "POST" and path != "/api/upload" and body:
        data = json.loads(body.decode() or "{}")
    if path == "/api/info" and method == "GET":
        return 200, api_info()
    if path == "/api/job" and method == "GET":
        job = JOBS.get(q("id"))
        if not job:
            return 404, {"error": "job tidak dikenal"}
        out = job.output()
        tail = int(q("tail", "6000"))
        return 200, {"id": job.id, "running": job.running(), "exit_code": job.exit_code, "output": out[-tail:],
                     "elapsed": int(time.time() - job.started)}
    if path == "/api/live" and method == "GET":
        ws = ws_name(q("ws", "default"))
        cand = [j for j in JOBS.values() if j.ws == ws and (j.running() or time.time() - j.started < 600)]
        if not cand:
            return 200, {"running": False, "output": ""}
        j = max(cand, key=lambda x: x.started)
        return 200, {"id": j.id, "running": j.running(), "output": j.output()[-3000:], "elapsed": int(time.time() - j.started)}
    if path == "/api/job/stop" and method == "POST":
        job = JOBS.get(str(data.get("id", "")))
        if job:
            job.stop()
        return 200, {"ok": bool(job)}
    if path == "/api/action" and method == "POST":
        act = data.get("action")
        if act == "restart":
            threading.Timer(1.0, lambda: os._exit(0)).start()  # systemd menyalakan ulang
            return 200, {"ok": True, "message": "Runner restart dalam 1 detik"}
        if act == "cleanup":
            if not NO_DOCKER:
                ids = docker("ps", "-aq", "--filter", "name=^9r-").stdout.split()
                if ids:
                    docker("rm", "-f", *ids)
            return 200, {"ok": True, "message": "Container workspace dihapus (file tetap). Layanan & database tidak disentuh."}
        if act == "update":
            unit = f"9runner-update-{int(time.time())}"
            try:
                subprocess.Popen(["systemd-run", "--unit", unit, "/usr/local/bin/9runner", "update"],
                                 stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            except OSError:
                subprocess.Popen(["nohup", "/usr/local/bin/9runner", "update"], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
            return 200, {"ok": True, "message": "Update berjalan di latar (±1–10 menit). Runner akan restart sendiri."}
        if act == "weekly":
            return 200, {"ok": True, "message": weekly_maintenance()}
        if act == "backup":
            def go():
                try:
                    notify("💾 Backup VPS selesai", run_backup())
                except Exception as e:
                    notify("⚠️ Backup VPS gagal", str(e)[:300])
            threading.Thread(target=go, daemon=True).start()
            return 200, {"ok": True, "message": "Backup berjalan di latar — hasilnya dikirim lewat notifikasi."}
        if act == "free_mem":
            r = free_memory()
            return 200, {"ok": True, **r, "message": f"Daemon build yang menganggur dihentikan di {r['cleaned']} workspace. "
                                                       "Container yang tidak dipakai 30 menit juga dimatikan otomatis."}
        if act == "rotate_token":
            # Kunci baru langsung berlaku; kunci lama ditolak. Disimpan ke env supaya bertahan setelah restart.
            global TOKEN
            new = secrets.token_hex(24)
            env_file = Path(os.environ.get("RUNNER_ENV_FILE", "/etc/9runner/env"))
            try:
                txt = env_file.read_text()
                txt = re.sub(r"(?m)^RUNNER_TOKEN=.*$", f"RUNNER_TOKEN={new}", txt) if "RUNNER_TOKEN=" in txt else txt + f"\nRUNNER_TOKEN={new}\n"
                env_file.write_text(txt)
            except OSError as e:
                if not NO_DOCKER:
                    return 500, {"error": f"gagal menyimpan kunci baru: {e}"}
            TOKEN = new
            return 200, {"ok": True, "token": new, "message": "Kunci baru aktif. Kode sambung lama tidak berlaku lagi."}
        return 400, {"error": "action tidak dikenal"}
    if path == "/api/workspaces" and method == "GET":
        return 200, {"workspaces": ["_uploads"] + sorted(p.name for p in WS_DIR.iterdir() if p.is_dir()), "archived": archived_workspaces(),
                     "sessions": load_json(SESSION_WS, {})}
    if path == "/api/file" and method == "GET":
        ws = ws_name(q("ws", "default"))
        target = safe_join(ws_path(ws), q("path"))
        if not target.is_file():
            return 404, {"error": "file tidak ada"}
        raw = target.read_bytes()[:300_000]
        if b"\x00" in raw[:4000]:
            return 200, {"binary": True, "size": target.stat().st_size}
        return 200, {"text": raw.decode(errors="replace"), "size": target.stat().st_size, "truncated": target.stat().st_size > 300_000}
    if path in ("/api/render", "/api/thumb", "/api/raw") and method == "GET":
        # Kanvas file di aplikasi: dokumen → PDF (tanpa terbit), thumbnail halaman 1, atau file asli / versi lama.
        ws = ws_name(q("ws", "default"))
        target = safe_join(ws_path(ws), q("path"))
        if not target.is_file():
            return 404, {"error": "file tidak ada"}
        remember_version(ws, target)
        src = version_file(ws, target, q("v")) if q("v") else target
        if path == "/api/raw":
            return 200, {"_raw": src.read_bytes(), "_ctype": MIME.get(src.suffix.lower(), "application/octet-stream")}
        if src.suffix.lower() not in DOC_EXT:
            return 400, {"error": "bukan dokumen"}
        pdf = doc_pdf(ws, src)
        if path == "/api/render":
            return 200, {"_raw": pdf.read_bytes(), "_ctype": "application/pdf"}
        return 200, {"_raw": pdf_page_image(pdf, 1, int(q("w", "480")), "png"), "_ctype": "image/png"}
    if path == "/api/font" and method == "GET":
        # Font asli untuk pratinjau di playground aplikasi (diunduh dulu bila belum ada).
        fam, weight = q("family"), re.sub(r"[^A-Za-z]", "", q("weight", "Regular")) or "Regular"
        try:
            fs = font_install(fam)
        except Exception as e:
            return 404, {"error": str(e)}
        f = next((x for x in fs if x.stem.lower().endswith("-" + weight.lower())), None) or \
            next((x for x in fs if x.stem.endswith("-Regular")), fs[0])
        return 200, {"_raw": f.read_bytes(), "_ctype": "font/ttf"}
    if path == "/api/fonts" and method == "GET":
        return 200, {"fonts": _installed_fonts(), "catalog": FONT_CATALOG}
    if path == "/api/versions" and method == "GET":
        ws = ws_name(q("ws", "default"))
        target = safe_join(ws_path(ws), q("path"))
        if not target.is_file():
            return 404, {"error": "file tidak ada"}
        remember_version(ws, target)
        sub = str(target.parent.resolve().relative_to(ws_path(ws).resolve()))
        key = f"{ws}/{'' if sub == '.' else sub}".rstrip("/")
        return 200, {"versions": file_versions(ws, target),
                     "live": f"{public_url()}/live/{sign('live:' + key)}/{key}/{urllib.parse.quote(target.name)}",
                     "pages": pdf_pages(doc_pdf(ws, target)) if target.suffix.lower() == ".pdf" else None}
    if path == "/api/find" and method == "GET":
        return 200, {"hits": find_files(ws_name(q("ws", "default")), q("q"), q("all") == "1", 80)}
    if path == "/api/snapshots" and method == "GET":
        return 200, {"snapshots": list_snapshots(ws_name(q("ws", "default")))}
    if path == "/api/snapshots" and method == "POST":
        ws = ws_name(data.get("ws") or "default")
        if data.get("action") == "restore":
            return 200, {"ok": True, "message": restore_snapshot(ws, str(data.get("id") or "latest"))}
        sid = make_snapshot(ws, str(data.get("label") or "Manual dari aplikasi"))
        return 200, {"ok": bool(sid), "id": sid}
    if path == "/api/session-files" and method == "GET":
        return 200, {"files": session_files(q("session")), "workspace": load_json(SESSION_WS, {}).get(q("session"))}
    if path == "/api/files" and method == "GET":
        return 200, api_files(ws_name(q("ws", "default")), q("path", "."))
    if path == "/api/link" and method == "GET":
        ws = ws_name(q("ws", "default"))
        target = safe_join(ws_path(ws), q("path"))
        if not target.is_file():
            return 404, {"error": "file tidak ada"}
        return 200, {"url": file_link(ws, str(target.relative_to(ws_path(ws).resolve())))}
    if path == "/api/upload" and method == "POST":
        ws = ws_name(q("ws", "_uploads"))
        target = safe_join(ws_path(ws), q("path"))
        if length > 500 * 1024 * 1024:
            return 413, {"error": "maks 500 MB"}
        target.parent.mkdir(parents=True, exist_ok=True)
        remaining = length
        with open(target, "wb") as f:
            while remaining > 0:
                chunk = rfile.read(min(1 << 20, remaining))
                if not chunk:
                    break
                f.write(chunk)
                remaining -= len(chunk)
        rel = str(target.relative_to(ws_path(ws).resolve()))
        cpath = f"/uploads/{rel}" if ws == "_uploads" else f"/work/{rel}"
        return 200, {"path": cpath, "size": length - remaining, "url": file_link(ws, rel)}
    if path == "/api/delete" and method == "POST":
        ws = ws_name(data.get("ws"))
        target = safe_join(ws_path(ws), str(data.get("path") or ""))
        if target == ws_path(ws).resolve():
            if ws == "_uploads" or not data.get("workspace"):
                return 400, {"error": "Tidak bisa menghapus folder akar"}
            shutil.rmtree(target, ignore_errors=True)
            if not NO_DOCKER:
                docker("rm", "-f", container_name(ws))
            return 200, {"ok": True}
        if target.is_dir():
            shutil.rmtree(target)
        elif target.exists():
            target.unlink()
        return 200, {"ok": True}
    if path == "/api/skills/install" and method == "POST":
        return 200, install_skill_files(data)
    if path == "/api/exec" and method == "POST":
        ws = ws_name(data.get("ws"))
        cmd = str(data.get("command") or "").strip()
        if not cmd:
            return 400, {"error": "command kosong"}
        job = Job(ws, cmd, cmd)
        JOBS[job.id] = job
        wait_job(job, float(min(25, data.get("wait") or 20)))
        return 200, {"id": job.id, "running": job.running(), "exit_code": job.exit_code, "output": job.output()[-20000:]}
    if path == "/api/telegram" and method == "GET":
        return 200, tg_status()
    if path == "/api/telegram" and method == "POST":
        try:
            return 200, tg_configure(data)
        except Exception as e:
            return 400, {"error": str(e)}
    if path == "/api/agent-config" and method == "POST":
        cfg = load_json(AGENT_CFG, {})
        for k in ("endpoints", "system", "max_steps", "tz", "android_template", "image_endpoints", "github_token",
                  "ntfy_topic", "ntfy_server"):
            if k in data:
                cfg[k] = data[k]
        save_json(AGENT_CFG, cfg)
        return 200, {"ok": True, "endpoints": len(cfg.get("endpoints") or [])}
    if path == "/api/tasks" and method == "GET":
        return 200, {"tasks": list_tasks(int(q("limit", "50")))}
    if path == "/api/tasks" and method == "POST":
        prompt = str(data.get("prompt") or "").strip()
        if not prompt:
            return 400, {"error": "prompt kosong"}
        at = float(data.get("at") or 0)
        if at > time.time() + 30:
            # Pesan terjadwal: dijalankan VPS pada waktunya (HP boleh mati), hasilnya masuk ke chat asal.
            with _sched_lock:
                items = load_json(SCHED_FILE, [])
                sid = secrets.token_hex(4)
                items.append({"id": sid, "name": str(data.get("title") or prompt[:40]), "when": f"once {int(at)}",
                              "next": at, "text": prompt, "kind": "agent", "workspace": data.get("workspace") or "tugas",
                              "session_id": str(data.get("session_id") or ""), "created": time.time()})
                save_json(SCHED_FILE, items)
            return 200, {"id": sid, "status": "scheduled", "at": at}
        t = start_task(prompt, title=str(data.get("title") or ""), workspace=data.get("workspace") or "tugas",
                       kind="agent", source="app", session_id=str(data.get("session_id") or ""),
                       endpoints=data.get("endpoints"), system=data.get("system"))
        return 200, {"id": t["id"], "status": t["status"]}
    m = re.match(r"^/api/tasks/([a-z0-9]+)(/cancel)?$", path)
    if m:
        if m.group(2) and method == "POST":
            if m.group(1) in TASKS:
                TASKS[m.group(1)]["cancel"] = True
            return 200, {"ok": True}
        t = load_task(m.group(1))
        return (200, t) if t else (404, {"error": "tugas tidak ada"})
    if path == "/api/web/chat" and method == "POST":
        # 9droid versi web: pakai API key & instruksi yang dikirim aplikasi HP ke agent-config.
        cfg = load_json(AGENT_CFG, {})
        if not cfg.get("endpoints"):
            return 400, {"error": "Buka 9droid di HP sekali (mode VPS) agar API key tersedia untuk versi web."}
        run = start_chat_run({
            "session_id": data.get("session_id"), "input": data.get("input"), "history": data.get("history") or [],
            "endpoints": cfg["endpoints"], "image_endpoints": cfg.get("image_endpoints") or [],
            "agent": {"name": "Asisten", "emoji": "✨", "system": cfg.get("system") or
                      "Kamu asisten 9droid yang membantu dengan jelas dan ringkas dalam bahasa Indonesia.",
                      "max_iterations": cfg.get("max_steps") or 20},
            "workspace": data.get("workspace") or load_json(SESSION_WS, {}).get(str(data.get("session_id") or "")) or "chat-web",
            "approval_mode": data.get("approval_mode") or "ask", "github_token": cfg.get("github_token"),
        })
        return 200, {"id": run["id"]}
    if path == "/api/hook/info" and method == "GET":
        h = hook_secret()
        return 200, {"url": f"{public_url()}/hook/github", "secret": h}
    if path == "/api/db/query" and method == "POST":
        return 200, db_query(str(data.get("name") or ""), str(data.get("sql") or ""), int(data.get("limit") or 200))
    if path == "/api/domains" and method == "GET":
        return 200, {"domains": load_json(DOMAINS_FILE, {}), "sites_domain": SITES_DOMAIN, "public_url": public_url()}
    if path == "/api/domains" and method == "POST":
        host = str(data.get("host") or "").strip().lower().removeprefix("https://").strip("/")
        target = str(data.get("target") or "").strip()
        if not re.fullmatch(r"[a-z0-9.-]+\.[a-z]{2,}", host) or not re.fullmatch(r"[a-z0-9-]+", target):
            return 400, {"error": "domain atau nama proyek tidak valid"}
        d = load_json(DOMAINS_FILE, {})
        if data.get("remove"):
            d.pop(host, None)
        else:
            d[host] = {"target": target, "added": time.time()}
        save_json(DOMAINS_FILE, d)
        return 200, {"ok": True, "domains": d}
    if path == "/api/tts" and method == "POST":
        return tts_audio(str(data.get("text") or ""), str(data.get("voice") or "id-ID-GadisNeural"),
                         str(data.get("rate") or ""), str(data.get("pitch") or ""))
    if path == "/api/stt" and method == "POST":
        try:
            raw = base64.b64decode(str(data.get("audio") or ""))
        except Exception:
            return 400, {"error": "audio tidak valid"}
        if not raw:
            return 400, {"error": "audio kosong"}
        r = transcribe_audio(raw, str(data.get("lang") or "id"), data.get("words") if isinstance(data.get("words"), list) else None)
        return (503 if r.get("loading") else 501 if "error" in r else 200), r
    if path == "/api/voice" and method == "GET":
        return 200, voice_status()
    if path == "/api/ai" and method == "GET":
        return 200, ai_status()
    if path == "/api/share" and method == "POST":
        html = str(data.get("html") or "")
        if not html.strip() or len(html) > 8_000_000:
            raise ValueError("html kosong/terlalu besar")
        return 200, {"url": share_page(str(data.get("title") or "9droid"), html)}
    if path == "/api/eval" and method == "POST":
        if load_json(EVAL_FILE, {}).get("status") == "running" and not data.get("force"):
            return 409, {"error": "Uji kualitas sedang berjalan"}
        if not data.get("endpoints") or not (data.get("agent") or {}).get("system"):
            raise ValueError("endpoints & agent wajib")
        threading.Thread(target=run_eval, args=(data,), daemon=True).start()
        return 200, {"ok": True, "total": len(EVAL_TASKS)}
    if path == "/api/eval" and method == "GET":
        return 200, load_json(EVAL_FILE, {"status": "none"})
    if path == "/api/voice/test" and method == "POST":
        return tts_audio(str(data.get("text") or "Halo, ini contoh suara dari 9droid. Apakah terdengar seperti suaramu?"),
                         str(data.get("voice") or "id-ID-GadisNeural"))
    if path == "/api/warm" and method == "POST":
        hosts = {str(e.get("base_url") or "").rstrip("/") for e in (data.get("endpoints") or []) if isinstance(e, dict)}
        for h in list(hosts)[:6]:
            if h.startswith("http"):
                threading.Thread(target=warm_connection, args=(h + "/",), daemon=True).start()
        ws = data.get("workspace")
        if ws and not NO_DOCKER:
            threading.Thread(target=lambda: _safe(lambda: ensure_container(ws_name(ws))), daemon=True).start()
        return 200, {"ok": True}
    if path == "/api/speed" and method == "GET":
        if not SPEED and SPEED_FILE.exists():
            SPEED.update(load_json(SPEED_FILE, {}))
        return 200, {"endpoints": [dict(v, key=k.split("|")[0]) for k, v in SPEED.items()]}
    if path == "/api/speed/test" and method == "POST":
        return 200, {"results": speed_test([e for e in (data.get("endpoints") or []) if isinstance(e, dict)][:6])}
    if path == "/api/voice/vocab" and method in ("POST", "PUT"):
        words = [str(w).strip()[:40] for w in (data.get("words") or []) if str(w).strip()][:200]
        save_json(STT_VOCAB, words)
        return 200, {"ok": True, "vocab": words}
    if path == "/api/voice/profiles" and method == "POST":
        try:
            raw = base64.b64decode(str(data.get("audio") or ""))
            return 200, {"ok": True, **save_voice_profile(str(data.get("label") or "Suaraku"), raw, str(data.get("base") or ""))}
        except Exception as e:
            return 400, {"error": str(e)[:300]}
    m_vp = re.fullmatch(r"/api/voice/profiles/([a-z0-9-]+)", path)
    if m_vp and method == "DELETE":
        for ext in ("wav", "json"):
            (VOICES_DIR / f"{m_vp.group(1)}.{ext}").unlink(missing_ok=True)
        if _ov is not None:
            _ov._cache.pop(m_vp.group(1), None)
        return 200, {"ok": True}
    m_steer = re.fullmatch(r"/api/chat/runs/([a-z0-9]+)/steer", path)
    if m_steer and method == "POST":
        run = RUNS.get(m_steer.group(1))
        if not run:
            return 404, {"error": "run tidak aktif"}
        text = str(data.get("text") or "").strip()[:2000]
        if text:
            run.setdefault("_steer", []).append(text)
        return 200, {"ok": True}
    if path == "/api/sync/push" and method == "POST":
        return 200, sync_push(data)
    if path == "/api/sync/pull" and method == "GET":
        return 200, sync_pull(float(q("since", "0") or 0), q("device", ""))
    if path == "/api/notify/test" and method == "POST":
        notify("9droid", "Notifikasi instan dari VPS berhasil ✅", tags=["white_check_mark"])
        return 200, {"ok": True}
    if path == "/api/chat/run" and method == "POST":
        run = start_chat_run(data)
        return 200, {"id": run["id"], "status": run["status"]}
    if path == "/api/chat/active" and method == "GET":
        with _run_lock:
            act = [{"id": r["id"], "session_id": r["session_id"], "status": r["status"]} for r in RUNS.values()]
        return 200, {"runs": act}
    m = re.match(r"^/api/chat/runs/([a-z0-9]+)(/respond|/cancel|/ack)?$", path)
    if m:
        rid, act = m.group(1), m.group(2)
        run = load_run(rid)
        if not run:
            return 404, {"error": "run tidak ada"}
        if act == "/respond" and method == "POST":
            w = run.get("_wait")
            if w:
                w["answer"] = data.get("answer")
                w["event"].set()
            return 200, {"ok": bool(w)}
        if act == "/cancel" and method == "POST":
            run["_cancel"] = True
            w = run.get("_wait")
            if w:
                w["event"].set()
            return 200, {"ok": True}
        if act == "/ack" and method == "POST":
            if run.get("status") not in ("running", "waiting_approval", "waiting_input"):
                run_path(rid).unlink(missing_ok=True)
            return 200, {"ok": True}
        if rid in RUNS:
            RUNS[rid]["_last_poll"] = time.time()
        rev = q("rev")
        # Long-poll (hemat kuota tunnel): tunggu sampai ada perubahan, maks `wait` detik.
        wait = min(float(q("wait", "0") or 0), 25.0)
        # textwake=0: aplikasi sudah menerima teks lewat /stream → long-poll hanya untuk perubahan struktur.
        text_wake = q("textwake", "1") != "0"
        tl = q("tl")  # aplikasi baru: kirim hanya potongan teks sejak posisi ini (hemat kuota)
        trev0 = run.get("_trev", 0)
        if rev and wait > 0 and rid in RUNS:
            deadline = time.time() + wait
            while (str(RUNS.get(rid, run).get("rev")) == rev and time.time() < deadline and rid in RUNS
                   and not (text_wake and RUNS.get(rid, run).get("_trev", 0) != trev0)):
                RUNS[rid]["_last_poll"] = time.time()
                live_wait(min(1.0, max(0.05, deadline - time.time())))
            run = RUNS.get(rid) or load_run(rid) or run
            if str(run.get("rev")) == rev and run.get("_trev", 0) != trev0 and run.get("status") == "running":
                # Kumpulkan sedikit lagi supaya satu permintaan membawa beberapa kata sekaligus.
                time.sleep(0.12 if tl is not None else 0.9)
                run = RUNS.get(rid) or run
        if rev and str(run.get("rev")) == rev:
            if run.get("_trev", 0) == trev0 or not text_wake:
                return 200, {"rev": run.get("rev"), "unchanged": True}
            if tl is not None:
                text, n = run.get("text") or "", int(tl or 0)
                out = {"rev": run.get("rev"), "lite": True, "status": run.get("status"), "trev": run.get("_trev", 0),
                       "live": run.get("_live") or {}}
                if 0 <= n <= len(text):
                    out.update(text_from=n, text_delta=text[n:])
                else:
                    out["text"] = text
                return 200, out
        return 200, public_run(run)
    if path == "/api/schedules" and method == "GET":
        return 200, {"schedules": [i | {"next_text": fmt_time(i["next"])} for i in load_json(SCHED_FILE, [])], "tz": tz_name()}
    if path == "/api/schedules" and method == "POST":
        return 200, {"message": tool_schedule(data | {"action": "add"})}
    if path == "/api/schedules/delete" and method == "POST":
        return 200, {"message": tool_schedule({"action": "delete", "id": data.get("id")})}
    return 404, {"error": "endpoint tidak dikenal"}


HOP = {"connection", "keep-alive", "proxy-authenticate", "proxy-authorization", "te", "trailers",
       "transfer-encoding", "upgrade", "host", "content-length"}


MIME = {
    ".html": "text/html; charset=utf-8", ".htm": "text/html; charset=utf-8", ".css": "text/css; charset=utf-8",
    ".js": "text/javascript; charset=utf-8", ".mjs": "text/javascript; charset=utf-8", ".json": "application/json",
    ".svg": "image/svg+xml", ".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg", ".gif": "image/gif",
    ".webp": "image/webp", ".ico": "image/x-icon", ".txt": "text/plain; charset=utf-8", ".wasm": "application/wasm",
    ".apk": "application/vnd.android.package-archive", ".zip": "application/zip", ".pdf": "application/pdf",
    ".mp3": "audio/mpeg", ".mp4": "video/mp4", ".woff2": "font/woff2", ".woff": "font/woff", ".xml": "application/xml",
}


class Handler(BaseHTTPRequestHandler):
    server_version = "9runner/" + VERSION
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    def _send(self, code, body: bytes = b"", ctype="text/plain; charset=utf-8", headers=None):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _authorized(self) -> bool:
        auth = self.headers.get("Authorization", "")
        given = auth[7:].strip() if auth.lower().startswith("bearer ") else self.headers.get("X-Runner-Token", "")
        return bool(TOKEN) and hmac.compare_digest(given, TOKEN)


    def _json(self, code, obj):
        return self._send(code, json.dumps(obj, ensure_ascii=False).encode(), "application/json; charset=utf-8")

    def _sse(self, rid: str, qs: dict):
        """Stream teks jawaban token demi token (Server-Sent Events) — seperti Claude mengetik langsung."""
        if not self._authorized():
            return self._json(401, {"error": "unauthorized"})
        run = RUNS.get(rid) or load_run(rid)
        if not run:
            return self._json(404, {"error": "run tidak ada"})
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Cache-Control", "no-cache, no-transform")
        self.send_header("X-Accel-Buffering", "no")  # jangan ditahan proxy/tunnel
        self.send_header("Transfer-Encoding", "chunked")
        self.end_headers()

        def put(raw: str):
            b = raw.encode()
            self.wfile.write(f"{len(b):x}\r\n".encode() + b + b"\r\n")
            self.wfile.flush()

        def ev(name, obj):
            put(f"event: {name}\ndata: {json.dumps(obj, ensure_ascii=False)}\n\n")

        def qi(k):
            try:
                return int((qs.get(k) or ["0"])[0])
            except ValueError:
                return 0
        sent_text = (run.get("text") or "")[:qi("from")]
        sent_think = ((run.get("_live") or {}).get("think") or "")[:qi("tfrom")]
        sent_tool, sent_rev = None, run.get("rev")
        # Bantalan 2 KB: sebagian proxy baru meneruskan stream setelah menerima cukup banyak byte.
        put(":" + " " * 2048 + "\n\n")
        ev("hello", {"rev": sent_rev, "status": run.get("status")})
        ping_at = time.time()
        deadline = time.time() + 600
        try:
            while time.time() < deadline:
                run = RUNS.get(rid) or load_run(rid) or run
                if rid in RUNS:
                    RUNS[rid]["_last_poll"] = time.time()
                text = run.get("text") or ""
                if text != sent_text:
                    if text.startswith(sent_text):
                        ev("text", {"o": len(sent_text), "d": text[len(sent_text):]})
                    else:
                        ev("text", {"o": 0, "d": text})
                    sent_text = text
                lv = run.get("_live") or {}
                think = lv.get("think") or ""
                if think != sent_think:
                    if think.startswith(sent_think):
                        ev("think", {"o": len(sent_think), "d": think[len(sent_think):]})
                    else:
                        ev("think", {"o": 0, "d": think})
                    sent_think = think
                tool = lv.get("tool")
                if tool != sent_tool:
                    ev("tool", tool or {})
                    sent_tool = tool
                if run.get("rev") != sent_rev:
                    sent_rev = run.get("rev")
                    ev("rev", {"rev": sent_rev, "status": run.get("status")})
                if run.get("status") not in ("running", "waiting_approval", "waiting_input", "queued"):
                    ev("end", {"status": run.get("status"), "rev": run.get("rev")})
                    break
                if time.time() - ping_at > 10:
                    put(": ping\n\n")  # detak supaya tunnel tidak menutup koneksi diam
                    ping_at = time.time()
                live_wait(5)
                time.sleep(0.03)  # gabungkan token yang datang hampir bersamaan
            put("")
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, TimeoutError, OSError):
            pass
        self.close_connection = True

    def _api(self, method):
        parsed = urllib.parse.urlparse(self.path)
        if not self._authorized():
            return self._json(401, {"error": "unauthorized"})
        length = int(self.headers.get("Content-Length") or 0)
        body = b""
        if parsed.path != "/api/upload" and length:
            body = self.rfile.read(length)
        try:
            code, obj = api_dispatch(method, parsed.path.rstrip("/"), urllib.parse.parse_qs(parsed.query), body,
                                     rfile=self.rfile, length=length)
        except (ValueError, KeyError) as e:
            code, obj = 400, {"error": str(e)}
        except Exception as e:
            code, obj = 500, {"error": str(e)}
        if isinstance(obj, dict) and "_raw" in obj:
            return self._send(code, obj["_raw"], obj.get("_ctype", "application/octet-stream"))
        return self._json(code, obj)

    def _proxy(self):
        import http.client
        parsed = urllib.parse.urlparse(self.path)
        m = re.match(r"^/s/([a-z0-9-]+)(/.*)?$", parsed.path)
        name = m.group(1)
        if m.group(2) is None:
            return self._send(301, b"", headers={"Location": f"/s/{name}/"})
        svc = load_json(SERVICES_FILE, {}).get(name)
        ip = container_ip(f"9s-{name}") if svc else ""
        if not svc or not ip:
            return self._send(502, f"Layanan '{name}' tidak berjalan".encode())
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else None
        headers = {k: v for k, v in self.headers.items() if k.lower() not in HOP}
        headers["X-Forwarded-Prefix"] = f"/s/{name}"
        target = m.group(2) + (f"?{parsed.query}" if parsed.query else "")
        try:
            conn = http.client.HTTPConnection(ip, int(svc["port"]), timeout=90)
            conn.request(self.command, target, body=body, headers=headers)
            r = conn.getresponse()
            data = r.read()
        except Exception as e:
            return self._send(502, f"Layanan '{name}' tidak merespons: {e}".encode())
        self.send_response(r.status)
        for k, v in r.getheaders():
            if k.lower() not in HOP:
                if k.lower() == "location" and v.startswith("/") and not v.startswith(f"/s/{name}"):
                    v = f"/s/{name}{v}"
                self.send_header(k, v)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def _vhost(self) -> None:
        """<nama>.SITES_DOMAIN → layanan (/s/nama) atau website statis (/p/nama); domain kustom per proyek."""
        host = (self.headers.get("Host") or "").split(":")[0].lower()
        custom = load_json(DOMAINS_FILE, {}).get(host)
        if custom and not self.path.startswith(("/api/", "/mcp", "/dl/")):
            name = custom.get("target", "")
            if (PREVIEW_DIR / name).is_dir():
                self.path = f"/p/{name}{self.path}"
            else:
                self.path = f"/s/{name}{self.path}"
            return
        if not SITES_DOMAIN:
            return
        if not host.endswith("." + SITES_DOMAIN):
            return
        # Alamat runner sendiri (mis. runner.domainmu.com) tetap dilayani sebagai runner.
        if host == (urllib.parse.urlparse(public_url()).hostname or ""):
            return
        name = host[: -len(SITES_DOMAIN) - 1]
        if not re.fullmatch(r"[a-z0-9-]+", name) or self.path.startswith(("/api/", "/mcp", "/dl/")):
            return
        if name == "status":
            self.path = "/status"
        elif name == "app" and not (PREVIEW_DIR / name).is_dir():
            self.path = "/app" if self.path in ("/", "") else self.path
        elif (PREVIEW_DIR / name).is_dir():
            self.path = f"/p/{name}{self.path}"
        else:
            self.path = f"/s/{name}{self.path}"

    def _other(self):
        self._vhost()
        path = urllib.parse.urlparse(self.path).path
        if path.startswith("/s/"):
            return self._proxy()
        if path.startswith("/api/"):
            return self._api(self.command)
        return self._send(405, b"method not allowed")

    do_PUT = do_PATCH = do_DELETE = do_OPTIONS = _other

    def do_POST(self):
        self._vhost()
        path = urllib.parse.urlparse(self.path).path
        if path.startswith("/hook/github"):
            n = int(self.headers.get("Content-Length") or 0)
            raw = self.rfile.read(min(n, 5_000_000))
            code, msg = github_webhook(raw, self.headers.get("X-Hub-Signature-256") or "", self.headers.get("X-GitHub-Event") or "")
            return self._send(code, msg.encode(), ctype="text/plain")
        if path.startswith("/api/"):
            return self._api("POST")
        if path.startswith("/s/"):
            return self._proxy()
        if path.rstrip("/") != "/mcp":
            return self._send(404, b"not found")
        if not self._authorized():
            return self._send(401, b"unauthorized", headers={"WWW-Authenticate": "Bearer"})
        length = int(self.headers.get("Content-Length") or 0)
        try:
            payload = json.loads(self.rfile.read(length) or b"null")
        except ValueError:
            return self._send(400, json.dumps({"jsonrpc": "2.0", "id": None, "error": {"code": -32700, "message": "Parse error"}}).encode(), "application/json")
        if isinstance(payload, list):
            replies = [r for r in (handle_rpc(m) for m in payload) if r is not None]
            if not replies:
                return self._send(202)
            return self._send(200, json.dumps(replies).encode(), "application/json")
        reply = handle_rpc(payload)
        if reply is None:
            return self._send(202)
        return self._send(200, json.dumps(reply, ensure_ascii=False).encode(), "application/json")

    def _public_base(self) -> str:
        host = (self.headers.get("X-Forwarded-Host") or self.headers.get("Host") or "").split(",")[0].strip()
        proto = (self.headers.get("X-Forwarded-Proto") or "").split(",")[0].strip()
        if not proto:
            proto = "http" if host.startswith(("127.0.0.1", "localhost")) else "https"
        return f"{proto}://{host}"

    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        path = urllib.parse.unquote(parsed.path)
        # Login OAuth server MCP (mis. ElevenLabs) dengan "Client ID Metadata Document": alamat dokumen ini = client_id.
        if path == "/oauth/client.json":
            base = self._public_base()
            doc = {"client_id": f"{base}/oauth/client.json", "client_name": "9droid",
                   "client_uri": "https://github.com/edulazycreator-beep/9droid",
                   "redirect_uris": [f"{base}/oauth/callback"],
                   "grant_types": ["authorization_code", "refresh_token"], "response_types": ["code"],
                   "token_endpoint_auth_method": "none"}
            return self._send(200, json.dumps(doc).encode(), "application/json", headers={"Cache-Control": "public, max-age=300"})
        if path == "/oauth/callback":
            # Diteruskan ke aplikasi 9droid (kode sekali pakai, terikat PKCE di HP).
            q = parsed.query
            return self._send(302, b"", headers={"Location": "com.ninedroid.app://oauth/callback" + (f"?{q}" if q else ""),
                                                 "Cache-Control": "no-store"})
        self._vhost()
        parsed = urllib.parse.urlparse(self.path)
        path = urllib.parse.unquote(parsed.path)
        if path in ("/", "/health"):
            return self._send(200, f"9droid Runner v{VERSION} OK\n".encode())
        ms = re.fullmatch(r"/api/chat/runs/([a-z0-9]+)/stream", path)
        if ms:
            return self._sse(ms.group(1), urllib.parse.parse_qs(parsed.query))
        if path.startswith("/api/"):
            return self._api("GET")
        if path.startswith("/s/"):
            return self._proxy()
        if path.rstrip("/") == "/mcp":
            return self._send(405, b"Use POST", headers={"Allow": "POST"})
        if path.rstrip("/") == "/status":
            return self._send(200, status_page().encode(), ctype="text/html; charset=utf-8")
        if path.rstrip("/") == "/app":
            return self._file(Path(__file__).with_name("web") / "index.html")
        m = re.match(r"^/live/([0-9a-f]{24})/([^/]+(?:/[^?#]*?)?)/(__mtime|[^?#]*)$", path)
        if m:
            sig, key, rest = m.group(1), m.group(2).rstrip("/"), m.group(3)
            # Kunci = ws/folder; cari batas folder yang tanda tangannya cocok.
            parts = (key + "/" + rest).split("/")
            found = None
            for n in range(len(parts), 0, -1):
                k = "/".join(parts[:n])
                if hmac.compare_digest(sig, sign("live:" + k)):
                    found = (k, "/".join(parts[n:]))
                    break
            if not found:
                return self._send(403, b"forbidden")
            k, rel = found
            ws, _, sub = k.partition("/")
            try:
                root = safe_join(WS_DIR / ws_name(ws), sub or ".")
                if rel == "__mtime":
                    newest = 0.0
                    for i, f in enumerate(root.rglob("*")):
                        if i > 3000:
                            break
                        if f.is_file() and "node_modules" not in f.parts:
                            newest = max(newest, f.stat().st_mtime)
                    return self._send(200, str(newest).encode(), ctype="text/plain")
                target = safe_join(root, rel or "index.html")
                if target.is_dir():
                    target = target / "index.html"
            except ValueError:
                return self._send(403, b"forbidden")
            if target.suffix.lower() in (".html", ".htm") and target.is_file():
                body = target.read_bytes()
                body = body.replace(b"</body>", _LIVE_JS + b"</body>") if b"</body>" in body else body + _LIVE_JS
                return self._send(200, body, ctype="text/html; charset=utf-8")
            return self._file(target)
        m = re.match(r"^/dl/([0-9a-f]{24})/(.+)$", path)
        if m:
            sig, key = m.group(1), m.group(2)
            if not hmac.compare_digest(sig, sign(key)):
                return self._send(403, b"forbidden")
            ws, _, rel = key.partition("/")
            try:
                target = safe_join(WS_DIR / ws_name(ws), rel)
            except ValueError:
                return self._send(403, b"forbidden")
            # Chat yang dibagikan (_share) & ?lihat=1 ditampilkan di browser, bukan diunduh.
            inline = ws_name(ws) == "share" or "lihat=1" in (urllib.parse.urlparse(self.path).query or "")
            return self._file(target, attachment=not inline)
        m = re.match(r"^/p/([a-z0-9-]+)(/.*)?$", path)
        if m:
            name, rest = m.group(1), m.group(2)
            if rest is None:
                return self._send(301, b"", headers={"Location": f"/p/{name}/"})
            root = PREVIEW_DIR / name
            try:
                target = safe_join(root, rest)
            except ValueError:
                return self._send(403, b"forbidden")
            if target.is_dir():
                target = target / "index.html"
            if not target.is_file() and not Path(rest).suffix:
                target = root / "index.html"  # SPA fallback
            return self._file(target)
        return self._send(404, b"not found")

    do_HEAD = do_GET

    def _file(self, target: Path, attachment=False):
        if not target.is_file():
            return self._send(404, b"not found")
        size = target.stat().st_size
        ctype = MIME.get(target.suffix.lower(), "application/octet-stream")
        self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(size))
        self.send_header("Cache-Control", "no-cache")
        if attachment:
            self.send_header("Content-Disposition", f'attachment; filename="{target.name}"')
        self.end_headers()
        if self.command == "HEAD":
            return
        with open(target, "rb") as f:
            shutil.copyfileobj(f, self.wfile, 256 * 1024)


class Server(ThreadingHTTPServer):
    daemon_threads = True

    def handle_error(self, request, client_address):
        # Klien/tunnel memutus koneksi di tengah jalan (mis. tunnel reconnect): bukan error server.
        import sys
        exc = sys.exc_info()[1]
        if isinstance(exc, (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, TimeoutError)):
            return
        super().handle_error(request, client_address)



# ---------------------------------------------------------------------------
# Gerbang Telegram (ala Hermes): chat dengan agent 9droid lewat bot Telegram pribadi.
# Pemilik dipasangkan dengan kode sekali pakai dari aplikasi; pesan dari orang lain diabaikan.
# Percakapan ditulis ke penyimpanan sinkron, jadi ikut muncul di Riwayat 9droid.
# ---------------------------------------------------------------------------

TG_FILE = DATA / "telegram.json"
_tg_lock = threading.Lock()
_tg_runs: dict = {}   # chat_id → run aktif
TG_NOTE = ("\n\n[Saluran: Telegram] Pengguna mengirim pesan lewat Telegram dari HP-nya. Jawab ringkas dan jelas, "
           "format sederhana (paragraf pendek, daftar pendek), tanpa tabel lebar. Tautan file tulis sebagai URL lengkap.")


def _tg_log(s: str) -> None:
    print(s, file=sys.stderr, flush=True)


def tg_cfg() -> dict:
    return load_json(TG_FILE, {})


def tg_save(cfg: dict) -> None:
    with _tg_lock:
        save_json(TG_FILE, cfg)


def tg_api(token: str, method: str, params=None, timeout: int = 30) -> dict:
    body = json.dumps(params or {}).encode()
    req = urllib.request.Request(f"https://api.telegram.org/bot{token}/{method}", data=body,
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        data = json.loads(r.read() or b"{}")
    if not data.get("ok"):
        raise RuntimeError(str(data.get("description") or "Telegram menolak permintaan"))
    return data.get("result")


def tg_send(token: str, chat_id, text: str) -> None:
    text = (text or "").strip() or "(kosong)"
    base = public_url()
    text = re.sub(r"(?<![\w/])(/(?:dl|s)/)", base + r"\1", text)
    while text:
        part, text = text[:3900], text[3900:]
        try:
            tg_api(token, "sendMessage", {"chat_id": chat_id, "text": part, "disable_web_page_preview": True})
        except Exception as e:
            _tg_log(f"telegram kirim gagal: {e}")
            return


def tg_status() -> dict:
    cfg = tg_cfg()
    return {"connected": bool(cfg.get("token")), "bot": cfg.get("bot_name") or "", "paired": bool(cfg.get("owner")),
            "owner_name": cfg.get("owner_name") or "", "pair_code": "" if cfg.get("owner") else cfg.get("pair") or "",
            "error": cfg.get("error") or ""}


def tg_configure(data: dict) -> dict:
    if data.get("disconnect"):
        tg_save({})
        return tg_status()
    token = str(data.get("token") or "").strip()
    if not re.fullmatch(r"\d{5,}:[A-Za-z0-9_-]{30,}", token):
        raise ValueError("Token bot tidak valid. Salin token dari @BotFather (bentuknya 123456:ABC…).")
    me = tg_api(token, "getMe", timeout=15)
    tg_save({"token": token, "bot_name": "@" + str(me.get("username") or ""), "pair": f"{secrets.randbelow(900000) + 100000}",
             "offset": 0})
    return tg_status()


def _sync_put(kind: str, items: list) -> None:
    if items:
        try:
            sync_push({"device": "telegram", kind: items})
        except Exception as e:
            _tg_log(f"telegram sinkron gagal: {e}")


def _tg_history(session_id: str, limit: int = 24) -> list:
    st = load_json(SYNC_FILE, {})
    msgs = sorted((m for m in (st.get("messages") or {}).values() if m.get("sessionId") == session_id and not m.get("isError")),
                  key=lambda m: m.get("createdAt") or 0)[-limit:]
    out = []
    for m in msgs:
        role = "user" if m.get("role") == "USER" else "assistant"
        if m.get("content"):
            out.append({"role": role, "content": str(m["content"])[:6000]})
    return out


def _tg_memory_block() -> str:
    st = load_json(SYNC_FILE, {})
    items = [str(m.get("text") or "") for m in (st.get("memory") or {}).values() if m.get("text")][-60:]
    return ("\n\nIngatan tentang pengguna:\n" + "\n".join("- " + t for t in items)) if items else ""


def _tg_save_msg(session_id: str, title: str, role: str, content: str, extra=None) -> None:
    now = int(time.time() * 1000)
    st = load_json(SYNC_FILE, {})
    old = (st.get("sessions") or {}).get(session_id) or {}
    _sync_put("sessions", [{"id": session_id, "title": old.get("title") or title, "agentProfileId": old.get("agentProfileId"),
                            "createdAt": old.get("createdAt") or now, "updatedAt": now, "pinned": bool(old.get("pinned")),
                            "summary": old.get("summary"), "summarizedCount": old.get("summarizedCount") or 0}])
    _sync_put("messages", [dict({"id": secrets.token_hex(8), "sessionId": session_id, "role": role, "content": content,
                                 "stepsJson": "[]", "attachmentsJson": "[]", "isError": False, "createdAt": now}, **(extra or {}))])


def tg_run(token: str, chat_id, text: str) -> None:
    cfg = tg_cfg()
    acfg = load_json(AGENT_CFG, {})
    if not acfg.get("endpoints"):
        tg_send(token, chat_id, "Model belum dikirim ke VPS. Buka 9droid sekali dengan Mode VPS menyala, lalu kirim lagi.")
        return
    sid = (cfg.get("sessions") or {}).get(str(chat_id))
    if not sid:
        sid = "tg-" + secrets.token_hex(6)
        cfg.setdefault("sessions", {})[str(chat_id)] = sid
        tg_save(cfg)
    history = _tg_history(sid)
    title = "✈️ " + (text.splitlines()[0] if text else "Telegram")[:44]
    _tg_save_msg(sid, title, "USER", text)
    st = load_json(SYNC_FILE, {})
    skills = [{"name": s.get("name"), "instructions": s.get("instructions") or ""} for s in (st.get("skills") or {}).values() if s.get("name")]
    system = (acfg.get("system") or "Kamu adalah 9droid, asisten AI yang cakap.") + _tg_memory_block() + TG_NOTE
    try:
        run = start_chat_run({"endpoints": acfg["endpoints"], "image_endpoints": acfg.get("image_endpoints") or [],
                              "agent": {"name": "9droid", "system": system}, "input": text, "history": history,
                              "session_id": sid, "workspace": "chat", "approval_mode": "auto", "verify": "smart",
                              "unlimited": True, "skills": skills, "memory_enabled": True})
    except Exception as e:
        tg_send(token, chat_id, f"Gagal memulai: {e}")
        return
    run["title"] = title
    _tg_runs[str(chat_id)] = run
    asked = None
    last_typing = 0.0
    try:
        while run.get("status") in ("running", "waiting_approval", "waiting_input"):
            run["_last_poll"] = time.time()  # jangan kirim notifikasi ntfy ganda
            p = run.get("pending")
            if p and asked is not p:
                asked = p
                if p.get("kind") == "approval":
                    tg_send(token, chat_id, "🔐 Izin diperlukan:\n" + str(p.get("summary") or p.get("tool") or "") +
                            "\n\nBalas: ya · tidak · ya semua")
                else:
                    opts = p.get("options") or []
                    tg_send(token, chat_id, "❓ " + str(p.get("question") or "") +
                            ("\n" + "\n".join(f"• {o.get('label') if isinstance(o, dict) else o}" for o in opts) if opts else ""))
            if time.time() - last_typing > 4 and not p:
                last_typing = time.time()
                try:
                    tg_api(token, "sendChatAction", {"chat_id": chat_id, "action": "typing"}, timeout=10)
                except Exception:
                    pass
            time.sleep(1)
    finally:
        _tg_runs.pop(str(chat_id), None)
    if run.get("status") == "done":
        answer = str(run.get("text") or "(selesai)")
        tg_send(token, chat_id, answer)
        _tg_save_msg(sid, title, "ASSISTANT", answer, {"model": run.get("model") or None,
                                                       "promptTokens": (run.get("usage") or {}).get("prompt", 0),
                                                       "completionTokens": (run.get("usage") or {}).get("completion", 0)})
        mem = [{"id": secrets.token_hex(6), "text": str(m.get("text") or ""), "createdAt": int(time.time() * 1000)}
               for m in run.get("memory_ops") or [] if m.get("action") == "save" and m.get("text")]
        _sync_put("memory", mem)
        sk = [{"name": o.get("name"), "description": o.get("description") or "", "instructions": o.get("instructions") or ""}
              for o in run.get("skill_ops") or [] if o.get("action") == "create" and o.get("name")]
        _sync_put("skills", sk)
    elif run.get("status") == "cancelled":
        tg_send(token, chat_id, "⏹ Dihentikan.")
    else:
        tg_send(token, chat_id, "⚠️ " + str(run.get("error") or "Gagal"))


def tg_handle(token: str, msg: dict) -> None:
    chat_id = (msg.get("chat") or {}).get("id")
    text = str(msg.get("text") or msg.get("caption") or "").strip()
    if chat_id is None or not text or (msg.get("chat") or {}).get("type") != "private":
        return
    cfg = tg_cfg()
    if not cfg.get("owner"):
        code = re.sub(r"\D", "", text)
        if cfg.get("pair") and code == cfg["pair"]:
            cfg["owner"] = chat_id
            cfg["owner_name"] = str((msg.get("from") or {}).get("first_name") or "")
            cfg.pop("pair", None)
            tg_save(cfg)
            tg_send(token, chat_id, "✅ Tersambung dengan 9droid. Kirim pesan apa saja untuk mulai.\n/baru → percakapan baru · /stop → hentikan")
        else:
            tg_send(token, chat_id, "Kirim kode sambung 6 angka yang tampil di 9droid → Pengaturan → VPS Runner → Telegram.")
        return
    if chat_id != cfg.get("owner"):
        return  # bukan pemilik: abaikan diam-diam
    run = _tg_runs.get(str(chat_id))
    low = text.lower()
    if run:
        if low in ("/stop", "stop", "berhenti"):
            run["_cancel"] = True
            w = run.get("_wait")
            if w:
                w["event"].set()
            return
        w, p = run.get("_wait"), run.get("pending") or {}
        if w:
            if p.get("kind") == "approval":
                w["answer"] = {"ya": "allow", "y": "allow", "izinkan": "allow", "ya semua": "allow_all",
                               "semua": "allow_all"}.get(low, "deny")
            else:
                w["answer"] = text
            w["event"].set()
            return
        tg_send(token, chat_id, "⏳ Masih mengerjakan. Kirim /stop untuk menghentikan.")
        return
    if low in ("/baru", "/new", "/start"):
        cfg.setdefault("sessions", {}).pop(str(chat_id), None)
        tg_save(cfg)
        tg_send(token, chat_id, "🆕 Percakapan baru dimulai.")
        return
    threading.Thread(target=lambda: _safe(lambda: tg_run(token, chat_id, text)), daemon=True).start()


def telegram_loop() -> None:
    while True:
        cfg = tg_cfg()
        token = cfg.get("token")
        if not token:
            time.sleep(8)
            continue
        try:
            ups = tg_api(token, "getUpdates", {"offset": int(cfg.get("offset") or 0), "timeout": 45,
                                               "allowed_updates": ["message"]}, timeout=60) or []
            if cfg.get("error"):
                cfg.pop("error", None)
                tg_save(cfg)
            for u in ups:
                cfg = tg_cfg()
                cfg["offset"] = int(u.get("update_id", 0)) + 1
                tg_save(cfg)
                if u.get("message"):
                    _safe(lambda: tg_handle(token, u["message"]))
        except Exception as e:
            cfg = tg_cfg()
            if cfg.get("token") == token:
                cfg["error"] = str(e)[:200]
                tg_save(cfg)
            time.sleep(15)


def main():
    if not TOKEN:
        raise SystemExit("RUNNER_TOKEN belum diisi")
    if not NO_DOCKER:
        threading.Thread(target=idle_reaper, daemon=True).start()
        threading.Thread(target=watchdog_loop, daemon=True).start()
        threading.Thread(target=backup_loop, daemon=True).start()
        threading.Thread(target=weekly_loop, daemon=True).start()
        subprocess.run(["pkill", "-f", "bin/ai_worker.py"], capture_output=True)  # worker versi lama
        threading.Thread(target=warm_voice, daemon=True).start()
        threading.Thread(target=warm_gradle, daemon=True).start()
    threading.Thread(target=scheduler_loop, daemon=True).start()
    threading.Thread(target=telegram_loop, daemon=True).start()
    for f in CHAT_DIR.glob("*.json"):
        r = load_run(f.stem)
        if r and r.get("status") in ("running", "waiting_approval", "waiting_input"):
            r.update(status="error", error="Runner restart saat chat berjalan. Kirim 'lanjutkan' untuk meneruskan.", finished=time.time(), pending=None,
                     auto_resume=bool(load_checkpoint(r.get("session_id") or "")))
            persist_run(r)
        elif r and time.time() - (r.get("updated") or 0) > 14 * 86400:
            f.unlink(missing_ok=True)
    # Tugas yang terputus karena restart ditandai gagal agar tidak "berjalan" selamanya.
    for f in TASK_DIR.glob("*.json"):
        t = load_task(f.stem)
        if t and t.get("status") == "running":
            t["status"], t["error"], t["finished"] = "error", "Runner restart saat tugas berjalan", time.time()
            save_task(t)
    httpd = Server((HOST, PORT), Handler)
    print(f"9droid Runner v{VERSION} di {HOST}:{PORT} · publik: {public_url()}", flush=True)
    httpd.serve_forever()


if __name__ == "__main__":
    main()
