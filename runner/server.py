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

VERSION = "1.0.1"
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

WS_DIR = DATA / "ws"
JOB_DIR = DATA / "jobs"
PREVIEW_DIR = DATA / "preview"
for d in (WS_DIR, JOB_DIR, PREVIEW_DIR):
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
    name = re.sub(r"[^a-z0-9-]+", "-", str(raw or "default").lower()).strip("-")[:40]
    return name or "default"


def ws_path(ws: str) -> Path:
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
        st = subprocess.run(["docker", "inspect", "-f", "{{.State.Running}}", name],
                            capture_output=True, text=True)
        if st.returncode == 0 and st.stdout.strip() == "true":
            return
        if st.returncode == 0:
            subprocess.run(["docker", "start", name], capture_output=True, check=True)
            return
        cmd = [
            "docker", "run", "-d", "--name", name, "--hostname", ws,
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


HANDLERS = {
    "shell": tool_shell, "job_status": tool_job_status, "write_files": tool_write_files,
    "read_file": tool_read_file, "list_files": tool_list_files, "file_link": tool_file_link,
    "build_android": tool_build_android, "publish_preview": tool_publish_preview, "runner_info": tool_runner_info,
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
                text = fn(params.get("arguments") or {})
                result = {"content": [{"type": "text", "text": text}], "isError": False}
            except Exception as e:  # kesalahan tool → isError, bukan error protokol
                result = {"content": [{"type": "text", "text": f"Error: {e}"}], "isError": True}
        else:
            return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32601, "message": f"Method tidak didukung: {method}"}}
        return {"jsonrpc": "2.0", "id": mid, "result": result}
    except Exception as e:
        return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32603, "message": str(e)}}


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

    def do_POST(self):
        path = urllib.parse.urlparse(self.path).path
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
    httpd = Server((HOST, PORT), Handler)
    print(f"9droid Runner v{VERSION} di {HOST}:{PORT} · publik: {public_url()}", flush=True)
    httpd.serve_forever()


if __name__ == "__main__":
    main()
