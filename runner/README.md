# 9droid Runner

Komputer Linux pribadi untuk agent 9droid, dipasang di VPS-mu sendiri.

| Kemampuan | Tool MCP |
|---|---|
| Jalankan perintah bash (Python, Node, Java, git, ffmpeg, imagemagick) di container terpisah per workspace | `shell`, `job_status` |
| Baca/tulis file dan buat link unduhan | `write_files`, `read_file`, `list_files`, `file_link` |
| Build APK Android (Gradle 8.10.2, SDK 35, JDK 17). APK release ditandatangani kunci tetap, jadi bisa dipasang menimpa versi lama | `build_android` |
| Preview website statis dengan URL publik instan | `publish_preview` |
| Info CPU/RAM/disk, workspace, dan job | `runner_info` |

## Pasang

Di VPS (Ubuntu 22.04/24.04, minimal 4 GB RAM):

```bash
curl -fsSL https://raw.githubusercontent.com/edulazycreator-beep/9droid/main/runner/install.sh | sudo bash
```

Di akhir pemasangan muncul **kode sambung**:

```
https://xxxx.trycloudflare.com/mcp#TOKEN
```

Tempel kode itu di **9droid → Pengaturan → Integrasi → VPS Runner → Hubungkan**. Setelah itu Asisten, Android Builder, Web Builder, dan Asisten Kode bisa langsung memakainya.

### Pakai domain sendiri (alamat tetap)

Alamat `trycloudflare.com` berubah setiap kali VPS atau tunnel restart. Kalau punya domain, arahkan record A ke IP VPS, lalu pasang ulang:

```bash
curl -fsSL https://raw.githubusercontent.com/edulazycreator-beep/9droid/main/runner/install.sh | sudo DOMAIN=runner.domainmu.com bash
```

Tanpa domain, kamu bisa memakai `DOMAIN=<ip-dengan-tanda-hubung>.sslip.io` (misalnya `203-0-113-5.sslip.io`). Port 80/443 harus terbuka di panel provider.

## Perintah di VPS

| Perintah | Fungsi |
|---|---|
| `9runner` | Tampilkan kode sambung |
| `9runner status` | Status layanan |
| `9runner logs` | Log terakhir |
| `9runner restart` | Restart, lalu tampilkan kode baru |
| `9runner update` | Ambil versi terbaru (token dan kunci APK tetap) |
| `9runner token-baru` | Ganti token. 9droid perlu disambungkan ulang |
| `9runner bersihkan` | Hapus semua container. File di `/srv/9runner/ws` tetap ada |
| `9runner mode` | Lihat mode sekarang (ringan/penuh) |
| `9runner ringan` / `9runner penuh` | Ganti mode |

## Mode ringan (VPS kecil, mis. 1 core · RAM 1 GB · disk 30 GB)

Dipakai otomatis bila RAM VPS di bawah ±2,4 GB. Bisa juga dipaksa saat memasang: `curl -fsSL …/install.sh | sudo LITE=1 bash`.

- Yang tetap jalan: chat agent di VPS (lanjut saat aplikasi ditutup), shell, file, edit kode, git/GitHub, Node/Python, preview website, layanan & database kecil, jadwal, dokumen Word/Excel/PowerPoint/PDF (dibuat dengan Python), pencarian web, suara agent (edge-tts).
- Yang dimatikan: build APK di VPS (pakai GitHub Actions), browser Chromium, LibreOffice, AI lokal (OCR, hapus latar, gambar lokal), Whisper.
- Pengaman: swap file 2 GB, container dibatasi 1 CPU / 640 MB, tugas agent bergiliran satu per satu, log dibatasi 200 MB, runner & tunnel dilindungi dari OOM supaya VPS tetap bisa dihubungi.

## Chat lewat Telegram (ala Hermes)

Di 9droid → Pengaturan → VPS Runner → **Telegram**: buat bot di @BotFather, tempel tokennya, lalu kirim kode 6 angka
yang tampil ke bot itu. Hanya akun yang mengirim kode tersebut yang dilayani. Agent memakai model, ingatan, dan skill
yang sama; percakapan ikut masuk Riwayat aplikasi saat sinkron aktif. Di Telegram: `/baru` percakapan baru, `/stop`
hentikan, balas `ya` / `tidak` saat diminta izin.

## Konteks panjang (ala Hermes)

Konteks dipadatkan saat mencapai 50% jendela model utama (minimal 75% untuk model < 512K). Bagian tengah selalu
diringkas dari hasil aslinya (tujuan, progres, keputusan, file, perintah yang sudah jalan, log sesi, semua pesan
pengguna apa adanya, indeks jangkar). Hasil tool lama diarsipkan ke `/work/.9droid/pruned/` (dihapus setelah 7 hari)
dan diganti jejak satu baris, jadi agent tidak perlu menjalankan ulang perintah. File yang dibuat lewat shell ikut
dicatat, dan nama seperti `nama2.py` / `nama_new.py` memunculkan peringatan file duplikat.

## Studio desain (ala Claude)

Tool `design_studio`: agent menulis 1–3 variasi desain HTML, runner menyimpannya di `/work/desain/<id>/`, merender versi HP
(dan desktop untuk web), menjalankan audit otomatis (luapan, teks terpotong, kontras, target sentuh), lalu screenshot-nya
dikirim ke agent untuk diperiksa dan diperbaiki. Hasilnya tampil di Playground "Desain dari teks": pilih variasi, ketuk
elemen untuk diubah, atau ekspor ke Compose / halaman web / PNG.

## Keamanan

- Server hanya mendengarkan di `127.0.0.1`. Akses dari luar lewat HTTPS (Cloudflare Tunnel atau Caddy) dan wajib memakai token.
- Perintah agent berjalan **di dalam container Docker**, bukan di sistem VPS. Batas default per container: 8 CPU dan RAM 12 GB (atur di `/etc/9runner/env`).
- Firewall (ufw) diaktifkan dengan port SSH tetap terbuka.
- Link unduhan memakai tanda tangan HMAC. Preview website bersifat publik.
- Container yang menganggur lebih dari 2 jam dihentikan otomatis.
- **Backup** `/srv/9runner/keys/release.jks` dan `/etc/9runner/env`. Tanpa keduanya, update APK tidak bisa dipasang menimpa versi lama.

## Repo private

Isi `RUNNER_GITHUB_TOKEN=` di `/etc/9runner/env` dengan token GitHub (fine-grained, izin *Contents: Read*), lalu jalankan `9runner bersihkan && 9runner restart`.

## Lokasi file

```
/opt/9runner/        server.py, Dockerfile
/etc/9runner/env     token & konfigurasi
/srv/9runner/ws/     folder kerja per workspace (/work di container)
/srv/9runner/preview situs preview
/srv/9runner/keys    kunci tanda tangan APK
/srv/9runner/cache   cache Gradle/npm/pip (build berikutnya lebih cepat)
```


## Domain sendiri lewat Cloudflare Tunnel (disarankan untuk VPS di balik NAT)

Tidak perlu membuka port 80/443. Di Cloudflare Zero Trust → Networks → Tunnels, buat tunnel (Cloudflared),
salin tokennya, lalu tambahkan Public Hostname `runner.domainmu.com` → `HTTP` → `localhost:8787`. Setelah itu:

```bash
curl -fsSL https://raw.githubusercontent.com/edulazycreator-beep/9droid/main/runner/install.sh | sudo CF_TOKEN=eyJ... CF_HOST=runner.domainmu.com bash
```

## Website buatan agent di subdomain sendiri

Dengan Cloudflare Tunnel bernama: di tunnel, tambahkan Public Hostname `*.domainmu.com` → `HTTP` → `localhost:8787`
(dan DNS CNAME `*` → `<id-tunnel>.cfargotunnel.com` bila belum dibuat otomatis). Lalu pasang ulang dengan `SITES_DOMAIN`:

```bash
curl -fsSL https://raw.githubusercontent.com/edulazycreator-beep/9droid/main/runner/install.sh | sudo SITES_DOMAIN=domainmu.com bash
```

Website statis (`publish_preview`, nama `toko`) tampil di `https://toko.domainmu.com`, layanan backend (`service`, nama `api`) di `https://api.domainmu.com`.
