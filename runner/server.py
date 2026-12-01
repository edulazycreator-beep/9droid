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
import hmac
import json
import os
import re
import secrets
import shutil
import subprocess
import threading
import time
import urllib.parse
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

VERSION = "1.1.0"
TOKEN = os.environ.get("RUNNER_TOKEN", "")
DATA = Path(os.environ.get("RUNNER_DATA", "/srv/9runner"))
HOST = os.environ.get("RUNNER_HOST", "127.0.0.1")
PORT = int(os.environ.get("RUNNER_PORT", "8787"))
IMAGE = os.environ.get("RUNNER_IMAGE", "9runner-ws")
CPUS = str(min(float(os.environ.get("RUNNER_CPUS", "8") or 8), float(os.cpu_count() or 1)))
MEMORY = os.environ.get("RUNNER_MEMORY", "12g")
IDLE_STOP_SEC = int(os.environ.get("RUNNER_IDLE_STOP_MIN", "120")) * 60
PUBLIC_URL_ENV = os.environ.get("RUNNER_PUBLIC_URL", "").rstrip("/")
TUNNEL_LOG = Path(os.environ.get("RUNNER_TUNNEL_LOG", "/var/log/9runner-tunnel.log"))
GITHUB_TOKEN = os.environ.get("RUNNER_GITHUB_TOKEN", "")
KEY_PASS = os.environ.get("RUNNER_KEY_PASS", "")
NO_DOCKER = os.environ.get("RUNNER_NO_DOCKER") == "1"  # hanya untuk uji lokal
APP_DIR = Path(os.environ.get("RUNNER_APP", "/opt/9runner"))
RUNNER_TZ = os.environ.get("RUNNER_TZ", "Asia/Jakarta")
NETWORK = "9runner-net"
# Naikkan bila mount/konfigurasi container berubah: container lama dibuat ulang otomatis (file /work tetap).
CONTAINER_REV = "2"

WS_DIR = DATA / "ws"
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
        if GITHUB_TOKEN:
            subprocess.run(["docker", "exec", name, "bash", "-lc",
                            "git config --global credential.helper '!f() { echo username=x-access-token; echo password=$GH_TOKEN; }; f'"],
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


def idle_reaper() -> None:
    while True:
        time.sleep(600)
        now = time.time()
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
            argv = ["docker", "exec", "-w", "/work", container_name(ws), "bash", "-lc", script]
            cwd = None
        self.fh = open(self.log, "wb")
        self.proc = subprocess.Popen(argv, stdout=self.fh, stderr=subprocess.STDOUT, cwd=cwd,
                                     stdin=subprocess.DEVNULL)
        threading.Thread(target=self._wait, daemon=True).start()

    def _wait(self):
        self.exit_code = self.proc.wait()
        self.fh.close()
        _last_used[self.ws] = time.time()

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
                "base64": {"type": "boolean"},
            }, "required": ["path", "content"]}},
        }, "required": ["files"]},
    },
    {
        "name": "read_file",
        "description": "Baca file teks dari workspace (bernomor baris). File panjang: pakai offset & limit.",
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "path": {"type": "string"},
            "offset": {"type": "integer", "description": "Baris awal (mulai 1)"},
            "limit": {"type": "integer", "description": "Jumlah baris (default 400)"},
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
                        "<runner>/p/<name>/ — untuk preview sebelum GitHub Pages."),
        "inputSchema": {"type": "object", "properties": {
            "workspace": WS_PROP,
            "path": {"type": "string", "description": "Folder berisi index.html (mis. 'situs' atau 'dist')"},
            "name": {"type": "string", "description": "Nama URL (huruf kecil-tanda hubung). Default nama workspace"},
        }, "required": ["path"]},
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
                        "dikirim ke kamu untuk DILIHAT. Pakai untuk memeriksa tampilan website buatanmu sebelum melapor."),
        "inputSchema": {"type": "object", "properties": {
            "url": {"type": "string"},
            "device": {"type": "string", "enum": ["mobile", "desktop"], "description": "Default mobile"},
            "full_page": {"type": "boolean", "description": "Screenshot satu halaman penuh (untuk file link)"},
            "steps": {"type": "array", "description": "Opsional, berurutan: {click: selector} | {fill: [selector, teks]} | {press: 'Enter'} | {wait: ms} | {scroll: px} | {goto: url}",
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


def tool_write_files(a):
    ws = ws_name(a.get("workspace"))
    base = ws_path(ws)
    files = a.get("files") or []
    if isinstance(files, dict):
        files = [files]
    done = []
    for f in files:
        target = safe_join(base, str(f.get("path", "")))
        target.parent.mkdir(parents=True, exist_ok=True)
        content = f.get("content") or ""
        data = base64.b64decode(content) if f.get("base64") else str(content).encode()
        target.write_bytes(data)
        done.append(f"{target.relative_to(base)} ({len(data)} byte)")
    return f"Ditulis {len(done)} file di workspace '{ws}':\n" + "\n".join(done)


def tool_read_file(a):
    ws = ws_name(a.get("workspace"))
    base = ws_path(ws)
    target = safe_join(base, str(a.get("path", "")))
    if not target.is_file():
        raise ValueError(f"File tidak ditemukan: {a.get('path')}")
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
        raise ValueError("Folder tidak ditemukan")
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


def tool_file_link(a):
    ws = ws_name(a.get("workspace"))
    base = ws_path(ws)
    target = safe_join(base, str(a.get("path", "")))
    if not target.is_file():
        raise ValueError("File tidak ditemukan")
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
    name = ws_name(a.get("name") or ws)
    dest = PREVIEW_DIR / name
    tmp = PREVIEW_DIR / f".{name}.tmp"
    shutil.rmtree(tmp, ignore_errors=True)
    shutil.copytree(src, tmp, ignore=shutil.ignore_patterns(".git", "node_modules"))
    shutil.rmtree(dest, ignore_errors=True)
    tmp.rename(dest)
    return f"Preview aktif: {public_url()}/p/{name}/"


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
        r = subprocess.run(["docker", "exec", "-w", "/work", container_name(ws), *argv],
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


def tool_browse(a):
    ws = ws_name(a.get("workspace"))
    url = str(a.get("url") or "").strip()
    if not re.match(r"^https?://", url):
        raise ValueError("url harus diawali http(s)://")
    args = {
        "url": url, "device": a.get("device") or "mobile", "wait_ms": a.get("wait_ms") or 1200,
        "full_page": bool(a.get("full_page")), "steps": a.get("steps") or [],
        "screenshot": a.get("screenshot", True) is not False, "out_dir": "/work/_shots",
    }
    res = exec_json(ws, ["python3", "/opt/9r-bin/browse.py", json.dumps(args)], timeout=150)
    lines = [f"Judul: {res.get('title', '')}", f"URL akhir: {res.get('final_url', url)}"]
    if res.get("steps"):
        lines.append("Langkah: " + "; ".join(res["steps"]))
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
                    i["next"] = next_run(i["when"], time.time())
                    i["last"] = time.time()
                if due:
                    save_json(SCHED_FILE, items)
            for i in due:
                start_task(i["text"], title=f"⏰ {i['name']}", workspace=i["workspace"],
                           kind=i["kind"], source="schedule")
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


def tool_web_fetch(a):
    url = str(a.get("url") or "")
    if not re.match(r"^https?://", url):
        raise ValueError("url harus http(s)")
    text = strip_html(http_get(url))
    off = int(a.get("offset") or 0)
    return clip(text[off:off + 15000], 15000) + (f"\n…(lanjut dengan offset={off + 15000})" if len(text) > off + 15000 else "")


AGENT_TOOLS = ["shell", "job_status", "write_files", "read_file", "list_files", "file_link", "build_android",
               "publish_preview", "browse", "transcribe", "service", "database"]
WEB_TOOL_DEFS = [
    {"name": "web_search", "description": "Cari di internet (DuckDuckGo). Kembalikan judul, URL, cuplikan.",
     "inputSchema": {"type": "object", "properties": {"query": {"type": "string"}, "count": {"type": "integer"}}, "required": ["query"]}},
    {"name": "web_fetch", "description": "Ambil teks halaman web (tanpa JavaScript). Untuk halaman berat JS pakai browse.",
     "inputSchema": {"type": "object", "properties": {"url": {"type": "string"}, "offset": {"type": "integer"}}, "required": ["url"]}},
]

VPS_AGENT_NOTE = """

[Mode tugas latar di VPS]
Kamu berjalan di VPS milik pengguna tanpa pengguna yang menunggu: JANGAN bertanya, ambil asumsi paling wajar dan sebutkan.
Kerjakan sampai selesai memakai tool yang ada (shell, file, build_android, browse, service, database, web_search, web_fetch).
Workspace default: {ws}. File unggahan pengguna ada di /uploads.
Akhiri dengan laporan ringkas dalam bahasa pengguna: apa yang dikerjakan, hasil, dan link (file_link/preview/APK)."""


def call_llm(endpoints: list, messages: list, tools: list) -> dict:
    last = "tidak ada endpoint model"
    for ep in endpoints:
        base = str(ep.get("base_url", "")).rstrip("/")
        url = base if base.endswith("/chat/completions") else base + "/chat/completions"
        body = {"model": ep["model"], "messages": messages, "tools": tools, "temperature": 0.3}
        if ep.get("max_tokens"):
            body["max_tokens"] = int(ep["max_tokens"])
        headers = {"Content-Type": "application/json", "Authorization": f"Bearer {ep.get('api_key', '')}"}
        if "anthropic.com" in base:
            headers["x-api-key"] = ep.get("api_key", "")
        headers.update(ep.get("headers") or {})
        for attempt in range(3):
            try:
                req = urllib.request.Request(url, data=json.dumps(body).encode(), headers=headers, method="POST")
                with urllib.request.urlopen(req, timeout=300) as r:
                    data = json.loads(r.read().decode())
                if data.get("choices"):
                    return data
                last = f"respons tanpa choices: {str(data)[:300]}"
            except urllib.error.HTTPError as e:
                last = f"HTTP {e.code}: {e.read().decode(errors='replace')[:300]}"
                if e.code in (400, 401, 403, 404):
                    break  # coba endpoint berikutnya
            except Exception as e:
                last = str(e)
            time.sleep(3 * (attempt + 1))
    raise RuntimeError(f"Semua model gagal: {last}")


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
                try:
                    args = json.loads(fn.get("arguments") or "{}")
                except ValueError:
                    args = {}
                if "workspace" not in args and name not in ("web_search", "web_fetch", "job_status", "database"):
                    args["workspace"] = t["workspace"]
                handler = HANDLERS.get(name) or {"web_search": tool_web_search, "web_fetch": tool_web_fetch}.get(name)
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


HANDLERS = {
    "shell": tool_shell, "job_status": tool_job_status, "write_files": tool_write_files,
    "read_file": tool_read_file, "list_files": tool_list_files, "file_link": tool_file_link,
    "build_android": tool_build_android, "publish_preview": tool_publish_preview, "runner_info": tool_runner_info,
    "browse": tool_browse, "transcribe": tool_transcribe, "service": tool_service, "database": tool_database,
    "schedule": tool_schedule,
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
        "version": VERSION, "public_url": public_url(), "tz": tz_name(),
        "cpu": {"cores": os.cpu_count(), "load": [round(x, 2) for x in load]},
        "mem": {"total": mem.get("MemTotal", 0), "available": mem.get("MemAvailable", 0)},
        "disk": {"total": disk.total, "free": disk.free},
        "containers_running": running,
        "jobs": [{"id": j.id, "workspace": j.ws, "label": j.label[:120], "running": j.running(),
                  "exit_code": j.exit_code, "elapsed": int(time.time() - j.started)} for j in jobs],
        "workspaces": sorted(p.name for p in WS_DIR.iterdir() if p.is_dir()),
        "previews": [{"name": p.name, "url": f"{public_url()}/p/{p.name}/"}
                     for p in sorted(PREVIEW_DIR.iterdir()) if p.is_dir() and not p.name.startswith(".")],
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
        return 400, {"error": "action tidak dikenal"}
    if path == "/api/workspaces" and method == "GET":
        return 200, {"workspaces": ["_uploads"] + sorted(p.name for p in WS_DIR.iterdir() if p.is_dir())}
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
    if path == "/api/exec" and method == "POST":
        ws = ws_name(data.get("ws"))
        cmd = str(data.get("command") or "").strip()
        if not cmd:
            return 400, {"error": "command kosong"}
        job = Job(ws, cmd, cmd)
        JOBS[job.id] = job
        wait_job(job, float(min(25, data.get("wait") or 20)))
        return 200, {"id": job.id, "running": job.running(), "exit_code": job.exit_code, "output": job.output()[-20000:]}
    if path == "/api/agent-config" and method == "POST":
        cfg = load_json(AGENT_CFG, {})
        for k in ("endpoints", "system", "max_steps", "tz"):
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

    def _other(self):
        path = urllib.parse.urlparse(self.path).path
        if path.startswith("/s/"):
            return self._proxy()
        if path.startswith("/api/"):
            return self._api(self.command)
        return self._send(405, b"method not allowed")

    do_PUT = do_PATCH = do_DELETE = do_OPTIONS = _other

    def do_POST(self):
        path = urllib.parse.urlparse(self.path).path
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

    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        path = urllib.parse.unquote(parsed.path)
        if path in ("/", "/health"):
            return self._send(200, f"9droid Runner v{VERSION} OK\n".encode())
        if path.startswith("/api/"):
            return self._api("GET")
        if path.startswith("/s/"):
            return self._proxy()
        if path.rstrip("/") == "/mcp":
            return self._send(405, b"Use POST", headers={"Allow": "POST"})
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
            return self._file(target, attachment=True)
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


def main():
    if not TOKEN:
        raise SystemExit("RUNNER_TOKEN belum diisi")
    if not NO_DOCKER:
        threading.Thread(target=idle_reaper, daemon=True).start()
    threading.Thread(target=scheduler_loop, daemon=True).start()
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
