#!/usr/bin/env bash
# 9droid Runner — pemasang sekali jalan untuk Ubuntu 22.04/24.04.
#   curl -fsSL https://raw.githubusercontent.com/edulazycreator-beep/9droid/main/runner/install.sh | sudo bash
# Pakai domain sendiri (HTTPS via Caddy, alamat tetap):
#   curl -fsSL .../install.sh | sudo DOMAIN=runner.domainmu.com bash
# Jalankan ulang kapan saja untuk memperbarui; token & kunci APK tetap.
set -euo pipefail

RAW="https://raw.githubusercontent.com/edulazycreator-beep/9droid/main/runner"
APP=/opt/9runner
ETC=/etc/9runner
DATA=/srv/9runner
DOMAIN="${DOMAIN:-}"
NGROK_DOMAIN="${NGROK_DOMAIN:-}"
NGROK_AUTHTOKEN="${NGROK_AUTHTOKEN:-}"
# Ingat domain dari pemasangan sebelumnya (untuk "9runner update").
if [ -z "$DOMAIN" ] && [ -f "$ETC/env" ]; then DOMAIN="$(sed -n 's/^RUNNER_DOMAIN=//p' "$ETC/env")"; fi
if [ -z "$NGROK_DOMAIN" ] && [ -f "$ETC/env" ]; then NGROK_DOMAIN="$(sed -n 's/^RUNNER_NGROK_DOMAIN=//p' "$ETC/env")"; fi
NGROK_DOMAIN="${NGROK_DOMAIN#https://}"; NGROK_DOMAIN="${NGROK_DOMAIN%/}"
# Cloudflare Tunnel bernama (domain sendiri, tanpa buka port — cocok untuk VPS di balik NAT):
#   curl -fsSL .../install.sh | sudo CF_TOKEN=eyJ... CF_HOST=runner.domainmu.com bash
# Website buatan agent di <nama>.SITES_DOMAIN (butuh wildcard DNS/tunnel *.SITES_DOMAIN → runner):
SITES_DOMAIN="${SITES_DOMAIN:-}"
if [ -z "$SITES_DOMAIN" ] && [ -f "$ETC/env" ]; then SITES_DOMAIN="$(sed -n 's/^RUNNER_SITES_DOMAIN=//p' "$ETC/env")"; fi
CF_TOKEN="${CF_TOKEN:-}"
CF_HOST="${CF_HOST:-}"
if [ -z "$CF_TOKEN" ] && [ -f "$ETC/env" ]; then CF_TOKEN="$(sed -n 's/^RUNNER_CF_TOKEN=//p' "$ETC/env")"; fi
if [ -z "$CF_HOST" ] && [ -f "$ETC/env" ]; then CF_HOST="$(sed -n 's/^RUNNER_CF_HOST=//p' "$ETC/env")"; fi
CF_HOST="${CF_HOST#https://}"; CF_HOST="${CF_HOST%/}"
# Token cloudflared kadang tersalin bersama perintahnya — ambil bagian token saja.
CF_TOKEN="$(printf '%s' "$CF_TOKEN" | grep -oE 'eyJ[A-Za-z0-9_=-]+' | tail -1 || true)"
if [ -n "$CF_TOKEN" ] && [ -z "$CF_HOST" ]; then echo "CF_HOST wajib diisi (mis. runner.domainmu.com)"; exit 1; fi
if [ -n "$CF_TOKEN" ]; then DOMAIN=""; NGROK_DOMAIN=""; fi

# Mode ringan untuk VPS kecil (RAM ≤ ~2 GB): LITE=1 paksa ringan, LITE=0 paksa penuh, kosong = otomatis dari RAM.
LITE="${LITE:-}"
if [ -z "$LITE" ] && [ -f "$ETC/env" ]; then LITE="$(sed -n 's/^RUNNER_LITE=//p' "$ETC/env")"; fi
MEM_KB=$(awk '/MemTotal/{print $2}' /proc/meminfo)
if [ -z "$LITE" ]; then if [ "$MEM_KB" -lt 2500000 ]; then LITE=1; else LITE=0; fi; fi

# Jangan biarkan apt/needrestart menampilkan dialog tersembunyi yang menunggu input.
export DEBIAN_FRONTEND=noninteractive NEEDRESTART_MODE=a NEEDRESTART_SUSPEND=1

say() { printf '\n\033[1;32m▶ %s\033[0m\n' "$*"; }
warn() { printf '\033[1;33m! %s\033[0m\n' "$*"; }

[ "$(id -u)" = 0 ] || { echo "Jalankan sebagai root: sudo bash install.sh"; exit 1; }
command -v apt-get >/dev/null || { echo "Butuh Ubuntu/Debian"; exit 1; }

if [ "$LITE" = 1 ]; then
  say "Mode RINGAN dipakai (RAM $((MEM_KB / 1024)) MB) — tanpa build APK, browser, dan AI lokal; build APK lewat GitHub Actions."
  # Swap file 2 GB: cadangan saat RAM 1 GB penuh, supaya proses tidak dimatikan dan VPS tidak macet.
  if ! swapon --show=NAME --noheadings 2>/dev/null | grep -q '^/swapfile$'; then
    { [ -f /swapfile ] || fallocate -l 2G /swapfile || dd if=/dev/zero of=/swapfile bs=1M count=2048 status=none; } \
      && chmod 600 /swapfile && mkswap /swapfile >/dev/null && swapon /swapfile \
      && { grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab; } \
      || warn "Swap file tidak bisa dibuat (abaikan bila VPS tidak mendukung)"
  fi
  sysctl -qw vm.swappiness=60 >/dev/null 2>&1 || true
fi
# Log sistem dibatasi supaya disk tidak penuh pelan-pelan.
mkdir -p /etc/systemd/journald.conf.d
printf '[Journal]\nSystemMaxUse=200M\n' > /etc/systemd/journald.conf.d/9runner.conf
systemctl restart systemd-journald >/dev/null 2>&1 || true

say "Memasang paket dasar (Docker, Python)…"
# Ubuntu kadang sedang memasang pembaruan otomatis (unattended-upgrades): tunggu sampai selesai, jangan langsung gagal.
if pgrep -x apt-get >/dev/null || pgrep -f unattended-upgr >/dev/null; then
  echo "  ⏳ Ubuntu sedang memasang pembaruan sistem — menunggu sampai selesai (maks 15 menit)…"
fi
apt-get -o DPkg::Lock::Timeout=900 update -qq </dev/null
apt-get -o DPkg::Lock::Timeout=900 install -y -qq python3 python3-pip curl ca-certificates ufw openssl qrencode </dev/null >/dev/null
# Suara natural (TTS) untuk 9droid.
pip3 install -q --break-system-packages --upgrade edge-tts >/dev/null 2>&1 || pip3 install -q --upgrade edge-tts >/dev/null 2>&1 || true
# Mode panggilan: pengenal suara Whisper & kloning suara (OpenVoice V2, ONNX di CPU).
# Satu per satu + cadangan --ignore-installed (numpy bawaan Ubuntu sering menolak ditimpa); error dicatat di log.
say "Memasang mesin suara (Whisper & kloning suara)…"
VOICE_PKGS="edge-tts soundfile soxr onnxruntime faster-whisper"; [ "$LITE" = 1 ] && VOICE_PKGS="edge-tts"
for p in $VOICE_PKGS; do
  pip3 install -q --break-system-packages "$p" >>/var/log/9runner-voice.log 2>&1 \
    || pip3 install -q --break-system-packages --ignore-installed "$p" >>/var/log/9runner-voice.log 2>&1 \
    || echo "  ⚠️  Gagal memasang $p — lihat: tail -40 /var/log/9runner-voice.log"
done
# AI lokal (CPU): venv terpisah supaya Python sistem tetap bersih. Sekali pasang ±3–6 menit; update berikutnya dilewati.
say "Memasang AI lokal (OCR, hapus latar, pembersih rekaman, pencarian makna, gambar gratis)…"
apt-get -o DPkg::Lock::Timeout=900 install -y -qq python3-venv tesseract-ocr tesseract-ocr-ind tesseract-ocr-eng poppler-utils ffmpeg </dev/null >/dev/null 2>&1 \
  || echo "  ⚠️  Sebagian paket OCR/ffmpeg gagal dipasang"
AI=/opt/9runner-ai; AI_REQ="6"
if [ "$LITE" = 1 ]; then
  echo "  ⏭  AI lokal dilewati (mode ringan)"
elif [ "$(cat $AI/.req 2>/dev/null)" != "$AI_REQ" ]; then
  {
    # Python 3.11 (lewat uv) karena DeepFilterNet belum punya paket untuk Python 3.12 bawaan Ubuntu 24.04.
    rm -rf "$AI"
    { pip3 install -q --break-system-packages uv || pip3 install -q --break-system-packages --ignore-installed uv; } \
      && UV_PYTHON_INSTALL_DIR=/opt/9runner-python uv venv -q --seed --python 3.11 "$AI" \
      || python3 -m venv "$AI"
    "$AI/bin/pip" install -q --upgrade pip \
    && "$AI/bin/pip" install -q torch torchaudio torchvision --index-url https://download.pytorch.org/whl/cpu \
    && "$AI/bin/pip" install -q "numpy<2" diffusers transformers accelerate safetensors sentence-transformers huggingface_hub \
         "rembg[cpu]" noisereduce soundfile soxr gradio_client pillow \
    && {
      # DeepFilterNet (opsional): tanpa dependensi agar torch/numpy tidak diganti; bila gagal, worker memakai noisereduce.
      "$AI/bin/pip" install -q --no-deps deepfilternet deepfilterlib && "$AI/bin/pip" install -q loguru appdirs "packaging<24" requests sympy || true
    }
  } >>/var/log/9runner-ai.log 2>&1 && echo "$AI_REQ" > "$AI/.req" \
    || echo "  ⚠️  AI lokal belum lengkap terpasang — lihat: tail -40 /var/log/9runner-ai.log (coba lagi: 9runner update)"
fi
command -v docker >/dev/null || apt-get -o DPkg::Lock::Timeout=900 install -y -qq docker.io </dev/null >/dev/null
systemctl enable --now docker >/dev/null 2>&1 || true

say "Menyiapkan folder…"
mkdir -p "$APP/bin" "$APP/web" "$APP/templates/compose/screens" "$ETC" "$DATA"/{ws,jobs,preview,keys,uploads,tasks,db} "$DATA"/cache/{gradle,android,npm,pip,whisper}
SRC_DIR="$(cd "$(dirname "${BASH_SOURCE[0]:-$0}")" 2>/dev/null && pwd || echo /nonexistent)"
for f in server.py Dockerfile brandkits.json bin/browse.py bin/transcribe.py bin/openvoice_onnx.py bin/ai_worker.py bin/icon_tool.py bin/fetch_assets.py web/index.html templates/compose/BrandComponents.kt templates/compose/screens/LoginScreen.kt templates/compose/screens/OnboardingScreen.kt templates/compose/screens/StoreHomeScreen.kt templates/compose/screens/ProfileScreen.kt templates/compose/screens/SettingsScreen.kt templates/compose/screens/ChatScreen.kt; do
  if [ -f "$SRC_DIR/install.sh" ] && [ -f "$SRC_DIR/$f" ]; then cp "$SRC_DIR/$f" "$APP/$f"; else curl -fsSL "$RAW/$f" -o "$APP/$f"; fi
done
chmod +x "$APP"/bin/*.py
# Aset desain bebas lisensi (ikon UI, font TTF, palet) untuk generator aset agent — data saja, sekali unduh ±110 MB.
say "Menyiapkan aset desain (ikon Lucide/Tabler/Material, font Google, palet warna)…"
python3 "$APP/bin/fetch_assets.py" "$DATA/assets" 2>&1 | tail -1 | sed 's/^/  /' || echo "  ⚠️  Aset desain belum terunduh (coba lagi: 9runner update)"
docker network inspect 9runner-net >/dev/null 2>&1 || docker network create 9runner-net >/dev/null

NPROC="$(nproc)"; CPUS=$(( NPROC > 8 ? 8 : NPROC ))
MEM_GB=$(( $(awk '/MemTotal/{print $2}' /proc/meminfo) / 1048576 ))
MEM=$(( MEM_GB / 2 )); [ "$MEM" -gt 12 ] && MEM=12; [ "$MEM" -lt 2 ] && MEM=2
if [ ! -f "$ETC/env" ]; then
  cat > "$ETC/env" <<ENV
RUNNER_TOKEN=$(openssl rand -hex 24)
RUNNER_KEY_PASS=$(openssl rand -hex 16)
RUNNER_DATA=$DATA
RUNNER_HOST=127.0.0.1
RUNNER_PORT=8787
RUNNER_CPUS=$CPUS
RUNNER_MEMORY=${MEM}g
RUNNER_IDLE_STOP_MIN=30
# Isi bila repo GitHub kamu private (token fine-grained, izin Contents: Read):
RUNNER_GITHUB_TOKEN=
RUNNER_PUBLIC_URL=
RUNNER_DOMAIN=
ENV
  chmod 600 "$ETC/env"
fi
grep -q '^RUNNER_DOMAIN=' "$ETC/env" || echo 'RUNNER_DOMAIN=' >> "$ETC/env"
sed -i "s|^RUNNER_DOMAIN=.*|RUNNER_DOMAIN=$DOMAIN|" "$ETC/env"
grep -q '^RUNNER_NGROK_DOMAIN=' "$ETC/env" || echo 'RUNNER_NGROK_DOMAIN=' >> "$ETC/env"
sed -i "s|^RUNNER_NGROK_DOMAIN=.*|RUNNER_NGROK_DOMAIN=$NGROK_DOMAIN|" "$ETC/env"
for k in CF_TOKEN CF_HOST SITES_DOMAIN LITE; do grep -q "^RUNNER_$k=" "$ETC/env" || echo "RUNNER_$k=" >> "$ETC/env"; done
sed -i "s|^RUNNER_CF_TOKEN=.*|RUNNER_CF_TOKEN=$CF_TOKEN|" "$ETC/env"
sed -i "s|^RUNNER_CF_HOST=.*|RUNNER_CF_HOST=$CF_HOST|" "$ETC/env"
sed -i "s|^RUNNER_SITES_DOMAIN=.*|RUNNER_SITES_DOMAIN=$SITES_DOMAIN|" "$ETC/env"
sed -i "s|^RUNNER_LITE=.*|RUNNER_LITE=$LITE|" "$ETC/env"
if [ "$LITE" = 1 ]; then
  # Container kerja dibatasi kecil; sisanya untuk sistem, Docker, runner, dan tunnel.
  sed -i "s|^RUNNER_CPUS=.*|RUNNER_CPUS=1|; s|^RUNNER_MEMORY=.*|RUNNER_MEMORY=640m|; s|^RUNNER_IDLE_STOP_MIN=.*|RUNNER_IDLE_STOP_MIN=10|" "$ETC/env"
elif grep -q '^RUNNER_MEMORY=[0-9]*m$' "$ETC/env"; then
  # Pindah dari ringan ke penuh (VPS di-upgrade): kembalikan batas normal.
  sed -i "s|^RUNNER_CPUS=.*|RUNNER_CPUS=$CPUS|; s|^RUNNER_MEMORY=.*|RUNNER_MEMORY=${MEM}g|; s|^RUNNER_IDLE_STOP_MIN=.*|RUNNER_IDLE_STOP_MIN=30|" "$ETC/env"
fi
set -a; . "$ETC/env"; set +a

if [ ! -f "$DATA/cache/gradle/gradle.properties" ]; then
  cat > "$DATA/cache/gradle/gradle.properties" <<'GP'
org.gradle.jvmargs=-Xmx4g -XX:+UseParallelGC -Dfile.encoding=UTF-8
org.gradle.daemon=true
org.gradle.parallel=true
org.gradle.caching=true
GP
fi
# Hemat RAM: daemon Gradle mati sendiri setelah 10 menit menganggur, daemon Kotlin dibatasi.
GPF="$DATA/cache/gradle/gradle.properties"
grep -q '^org.gradle.daemon.idletimeout=' "$GPF" || echo 'org.gradle.daemon.idletimeout=600000' >> "$GPF"
# Configuration cache: lewati tahap "menyusun proyek" di build berikutnya; masalah hanya jadi peringatan (tidak menggagalkan build).
grep -q '^org.gradle.configuration-cache=' "$GPF" || printf 'org.gradle.configuration-cache=true\norg.gradle.configuration-cache.problems=warn\n' >> "$GPF"
# Pengaman memori: zram (RAM terkompresi) supaya build + model AI bersamaan tidak membuat proses dimatikan sistem.
if ! swapon --show 2>/dev/null | grep -q zram; then
  apt-get -o DPkg::Lock::Timeout=900 install -y -qq zram-tools </dev/null >/dev/null 2>&1 \
    && printf 'ALGO=zstd\nPERCENT=25\nPRIORITY=100\n' > /etc/default/zramswap \
    && systemctl restart zramswap >/dev/null 2>&1 || echo "  ⚠️  zram tidak bisa diaktifkan (abaikan bila VPS tidak mendukung)"
fi
grep -q '^kotlin.daemon.jvmargs=' "$GPF" || echo 'kotlin.daemon.jvmargs=-Xmx1536m' >> "$GPF"
# Container workspace yang tidak dipakai 30 menit dimatikan (dulu 120).
sed -i 's/^RUNNER_IDLE_STOP_MIN=120$/RUNNER_IDLE_STOP_MIN=30/' "$ETC/env"

say "Membangun image kerja (JDK, Android SDK, Gradle, Node, Python) — sekitar 5–10 menit pertama kali…"
# Gagal (mis. server paket sedang bermasalah)? Coba lagi sekali dengan log lengkap supaya penyebabnya terlihat.
docker build -q --build-arg LITE="$LITE" -t 9runner-ws -f "$APP/Dockerfile" "$APP" >/dev/null \
  || { warn "Build image gagal — mencoba lagi dengan log lengkap…"; sleep 10; docker build --progress=plain --build-arg LITE="$LITE" -t 9runner-ws -f "$APP/Dockerfile" "$APP"; }
# Mode ringan: buang image lama/sisa build supaya disk 30 GB tetap lega.
[ "$LITE" = 1 ] && { docker image prune -f >/dev/null 2>&1; docker builder prune -af >/dev/null 2>&1; } || true
# Container lama memakai image lama; buat ulang saat dipakai lagi.
docker ps -aq --filter "name=^9r-" | xargs -r docker rm -f >/dev/null

if [ ! -f "$DATA/keys/release.jks" ] && [ "$LITE" != 1 ]; then
  say "Membuat kunci tanda tangan APK (tetap, simpan baik-baik)…"
  docker run --rm -v "$DATA/keys:/keys" -e P="$RUNNER_KEY_PASS" 9runner-ws bash -c \
    'keytool -genkeypair -keystore /keys/release.jks -alias 9runner -keyalg RSA -keysize 4096 -validity 36500 \
       -storepass "$P" -keypass "$P" -dname "CN=9droid Runner" >/dev/null 2>&1'
fi

say "Memasang layanan 9runner…"
cat > /etc/systemd/system/9runner.service <<UNIT
[Unit]
Description=9droid Runner (MCP)
After=docker.service network-online.target
Requires=docker.service

[Service]
EnvironmentFile=$ETC/env
ExecStart=/usr/bin/python3 $APP/server.py
# Saat RAM habis, sistem mematikan proses lain dulu — runner & tunnel tetap hidup supaya VPS tetap bisa dihubungi.
OOMScoreAdjust=-500
Restart=always
RestartSec=3

[Install]
WantedBy=multi-user.target
UNIT

install_cloudflared() {
  if ! command -v cloudflared >/dev/null; then
    curl -fsSL -o /tmp/cloudflared.deb https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64.deb
    dpkg -i /tmp/cloudflared.deb >/dev/null && rm /tmp/cloudflared.deb
  fi
}

if [ -n "$CF_TOKEN" ]; then
  say "Memasang Cloudflare Tunnel dengan domain tetap $CF_HOST…"
  install_cloudflared
  sed -i "s|^RUNNER_PUBLIC_URL=.*|RUNNER_PUBLIC_URL=https://$CF_HOST|" "$ETC/env"
  systemctl disable --now 9runner-tunnel 9runner-ngrok caddy >/dev/null 2>&1 || true
  cat > /etc/systemd/system/9runner-cf.service <<UNIT
[Unit]
Description=9droid Runner tunnel (Cloudflare, domain tetap)
After=network-online.target 9runner.service

[Service]
EnvironmentFile=$ETC/env
ExecStart=/usr/bin/cloudflared tunnel --no-autoupdate --protocol http2 run --token \${RUNNER_CF_TOKEN}
OOMScoreAdjust=-600
Restart=always
RestartSec=5

[Install]
WantedBy=multi-user.target
UNIT
  systemctl daemon-reload
  systemctl enable 9runner-cf >/dev/null && systemctl restart 9runner-cf
elif [ -n "$DOMAIN" ]; then
  systemctl disable --now 9runner-cf >/dev/null 2>&1 || true
  say "Memasang HTTPS untuk $DOMAIN (Caddy)…"
  apt-get -o DPkg::Lock::Timeout=900 install -y -qq caddy </dev/null >/dev/null
  cat > /etc/caddy/Caddyfile <<CADDY
$DOMAIN {
    encode gzip
    reverse_proxy 127.0.0.1:8787 {
        flush_interval -1
    }
}
CADDY
  sed -i "s|^RUNNER_PUBLIC_URL=.*|RUNNER_PUBLIC_URL=https://$DOMAIN|" "$ETC/env"
  systemctl disable --now 9runner-tunnel 9runner-ngrok >/dev/null 2>&1 || true
  systemctl enable caddy >/dev/null && systemctl restart caddy
elif [ -n "$NGROK_DOMAIN" ]; then
  say "Memasang ngrok dengan alamat tetap $NGROK_DOMAIN…"
  if ! command -v ngrok >/dev/null; then
    curl -fsSL https://bin.equinox.io/c/bNyj1mQVY4c/ngrok-v3-stable-linux-amd64.tgz -o /tmp/ngrok.tgz
    tar -xzf /tmp/ngrok.tgz -C /usr/local/bin && rm /tmp/ngrok.tgz
  fi
  if [ -n "$NGROK_AUTHTOKEN" ]; then HOME=/root ngrok config add-authtoken "$NGROK_AUTHTOKEN" --config=/root/.config/ngrok/ngrok.yml >/dev/null; fi
  [ -f /root/.config/ngrok/ngrok.yml ] || warn "Authtoken ngrok belum diisi — jalankan ulang dengan NGROK_AUTHTOKEN=…"
  sed -i "s|^RUNNER_PUBLIC_URL=.*|RUNNER_PUBLIC_URL=https://$NGROK_DOMAIN|" "$ETC/env"
  cat > /etc/systemd/system/9runner-ngrok.service <<UNIT
[Unit]
Description=9droid Runner tunnel (ngrok, alamat tetap)
After=network-online.target 9runner.service

[Service]
# Layanan systemd tidak punya HOME — tanpa ini ngrok tidak menemukan authtoken & langsung keluar.
Environment=HOME=/root
ExecStart=/usr/local/bin/ngrok http 127.0.0.1:8787 --url=https://$NGROK_DOMAIN --config=/root/.config/ngrok/ngrok.yml --log=stdout --log-level=warn
Restart=always
RestartSec=5

[Install]
WantedBy=multi-user.target
UNIT
  systemctl disable --now 9runner-tunnel 9runner-cf >/dev/null 2>&1 || true
  systemctl daemon-reload
  systemctl enable 9runner-ngrok >/dev/null && systemctl restart 9runner-ngrok
else
  say "Memasang Cloudflare Tunnel (HTTPS tanpa domain & tanpa buka port)…"
  if ! command -v cloudflared >/dev/null; then
    curl -fsSL -o /tmp/cloudflared.deb https://github.com/cloudflare/cloudflared/releases/latest/download/cloudflared-linux-amd64.deb
    dpkg -i /tmp/cloudflared.deb >/dev/null && rm /tmp/cloudflared.deb
  fi
  sed -i "s|^RUNNER_PUBLIC_URL=https://.*|RUNNER_PUBLIC_URL=|" "$ETC/env"
  systemctl disable --now 9runner-ngrok 9runner-cf >/dev/null 2>&1 || true
  cat > /etc/systemd/system/9runner-tunnel.service <<UNIT
[Unit]
Description=9droid Runner tunnel (trycloudflare)
After=network-online.target 9runner.service

[Service]
ExecStartPre=/bin/sh -c ': > /var/log/9runner-tunnel.log'
# http2 (TCP) lebih stabil daripada QUIC (UDP) di balik NAT: koneksi UDP sering diputus saat tidak ada lalu lintas.
ExecStart=/usr/bin/cloudflared tunnel --no-autoupdate --protocol http2 --url http://127.0.0.1:8787 --logfile /var/log/9runner-tunnel.log
OOMScoreAdjust=-600
Restart=always
RestartSec=5

[Install]
WantedBy=multi-user.target
UNIT
fi

cat > /usr/local/bin/9runner <<'CLI'
#!/usr/bin/env bash
# Perintah bantu 9droid Runner.
# Butuh root (membaca /etc/9runner/env & mengelola layanan): pengguna biasa otomatis dialihkan lewat sudo.
if [ "$(id -u)" != 0 ]; then exec sudo -E "$0" "$@"; fi
set -a; . /etc/9runner/env; set +a
url() {
  if [ -n "${RUNNER_PUBLIC_URL:-}" ]; then echo "$RUNNER_PUBLIC_URL"; return; fi
  grep -o 'https://[a-z0-9-]*\.trycloudflare\.com' /var/log/9runner-tunnel.log 2>/dev/null | tail -1
}
case "${1:-info}" in
  info|kode)
    U="$(url)"
    if [ -z "$U" ]; then echo "Alamat publik belum siap. Coba lagi beberapa detik: 9runner"; exit 1; fi
    echo
    echo "Kode sambung — di 9droid → Pengaturan → VPS Runner, ketuk \"Pindai QR\" atau salin baris ini:"
    echo
    echo "  $U/mcp#$RUNNER_TOKEN"
    echo
    if command -v qrencode >/dev/null && [ "${2:-}" != "--no-qr" ]; then
      qrencode -t ANSIUTF8 -m 1 "$U/mcp#$RUNNER_TOKEN"
      echo "  (Jangan bagikan screenshot QR/kode ini — isinya kunci VPS-mu. Ganti kunci: 9runner token-baru)"
      echo
    fi
    ;;
  status) systemctl --no-pager status 9runner 9runner-tunnel 9runner-ngrok 9runner-cf caddy 2>/dev/null | grep -E "●|Active" ;;
  logs) journalctl -u 9runner -u 9runner-tunnel -u 9runner-ngrok -u 9runner-cf -n 80 --no-pager; tail -n 15 /var/log/9runner-tunnel.log 2>/dev/null ;;
  restart) systemctl restart 9runner; for u in 9runner-tunnel 9runner-ngrok 9runner-cf caddy; do systemctl try-restart "$u" 2>/dev/null; done; sleep 6; exec "$0" info ;;
  qr) exec "$0" info ;;
  update) curl -fsSL https://raw.githubusercontent.com/edulazycreator-beep/9droid/main/runner/install.sh | bash ;;
  autoupdate)
    # Pembaruan mingguan aman: cadangkan versi sekarang → update → cek sehat → kembalikan bila gagal.
    rm -rf /opt/9runner.bak && cp -a /opt/9runner /opt/9runner.bak
    if curl -fsSL https://raw.githubusercontent.com/edulazycreator-beep/9droid/main/runner/install.sh | bash >/var/log/9runner-update.log 2>&1 \
       && sleep 20 && curl -fsS -m 10 http://127.0.0.1:8787/health >/dev/null; then
      MSG="Runner diperbarui otomatis ke versi terbaru."
    else
      rm -rf /opt/9runner && mv /opt/9runner.bak /opt/9runner && systemctl restart 9runner
      MSG="Pembaruan otomatis gagal — versi sebelumnya dikembalikan. Log: /var/log/9runner-update.log"
    fi
    TOPIC=$(python3 -c "import json;print(json.load(open('/srv/9runner/agent.json')).get('ntfy_topic',''))" 2>/dev/null)
    [ -n "$TOPIC" ] && curl -fsS -m 10 -H "Title: 9droid Runner" -d "$MSG" "https://ntfy.sh/$TOPIC" >/dev/null 2>&1
    echo "$MSG" ;;
  token-baru)
    sed -i "s|^RUNNER_TOKEN=.*|RUNNER_TOKEN=$(openssl rand -hex 24)|" /etc/9runner/env
    systemctl restart 9runner; sleep 1; exec "$0" info ;;
  ringan|penuh)
    V=$([ "$1" = ringan ] && echo 1 || echo 0)
    echo "Mengganti ke mode $1… (beberapa menit)"
    curl -fsSL https://raw.githubusercontent.com/edulazycreator-beep/9droid/main/runner/install.sh | LITE=$V bash ;;
  mode) [ "${RUNNER_LITE:-0}" = 1 ] && echo "Mode ringan (ganti: 9runner penuh)" || echo "Mode penuh (ganti: 9runner ringan)" ;;
  bersihkan) docker ps -aq --filter "name=^9r-" | xargs -r docker rm -f; docker image prune -f >/dev/null; echo "Container dihapus (file di /srv/9runner/ws tetap)." ;;
  *) echo "Pakai: 9runner [info|qr|status|logs|restart|update|token-baru|bersihkan|mode|ringan|penuh]" ;;
esac
CLI
chmod +x /usr/local/bin/9runner

say "Mengatur firewall…"
SSH_PORTS="$( { sshd -T 2>/dev/null | awk '/^port /{print $2}'; ss -tlnpH 2>/dev/null | grep -E 'sshd' | awk '{print $4}' | sed 's/.*://'; } | grep -E '^[0-9]+$' | sort -u | tr '\n' ' ' || true)"
if [ -n "$SSH_PORTS" ]; then
  for p in $SSH_PORTS; do ufw allow "$p/tcp" >/dev/null; done
  if [ -n "$DOMAIN" ]; then ufw allow 80/tcp >/dev/null; ufw allow 443/tcp >/dev/null; fi
  ufw --force enable >/dev/null
  echo "  ufw aktif · port terbuka: $SSH_PORTS$( [ -n "$DOMAIN" ] && echo '80 443')"
else
  warn "Port SSH tidak terdeteksi — firewall dilewati supaya kamu tidak terkunci."
fi

# Pembaruan otomatis mingguan (Minggu 03.30, waktu VPS), aman dengan rollback. Matikan: RUNNER_AUTOUPDATE=0
if [ "${RUNNER_AUTOUPDATE:-1}" != "0" ]; then
  cat > /etc/systemd/system/9runner-autoupdate.service <<'UNIT'
[Unit]
Description=Pembaruan otomatis 9droid Runner

[Service]
Type=oneshot
ExecStart=/usr/local/bin/9runner autoupdate
UNIT
  cat > /etc/systemd/system/9runner-autoupdate.timer <<'UNIT'
[Unit]
Description=Pembaruan mingguan 9droid Runner

[Timer]
OnCalendar=Sun *-*-* 03:30:00
RandomizedDelaySec=900
Persistent=true

[Install]
WantedBy=timers.target
UNIT
fi

systemctl daemon-reload
[ -f /etc/systemd/system/9runner-autoupdate.timer ] && systemctl enable --now 9runner-autoupdate.timer >/dev/null 2>&1 || true
systemctl enable 9runner >/dev/null && systemctl restart 9runner
if [ -z "$DOMAIN" ] && [ -z "$NGROK_DOMAIN" ] && [ -z "$CF_TOKEN" ]; then systemctl enable 9runner-tunnel >/dev/null && systemctl restart 9runner-tunnel; fi

say "Menunggu alamat publik…"
for _ in $(seq 1 30); do
  if 9runner info >/dev/null 2>&1; then break; fi
  sleep 2
done
9runner info || warn "Alamat belum muncul. Cek dengan: 9runner logs"
echo "Perintah lain: 9runner status | logs | restart | update | token-baru"
