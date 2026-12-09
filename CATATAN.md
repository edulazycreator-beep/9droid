# Catatan proyek: status 9droid

## Tujuan
Redesain `https://status.9droid.my.id/` sebagai halaman status gelap monokrom dengan aksen merah, tanpa mengganti sistem monitoring dan direktori website dinamis.

## Sumber & struktur
- Repo benar: `edulazycreator-beep/9droid` (bukan `9droid-vps-backup`).
- `runner/server.py`: `_status_snapshot()`, `record_status()`, `status_page()`, dan routing subdomain `status` → `/status`.
- `runner/tests/test_status_page.py`: tes renderer terisolasi; `python3 -B runner/tests/test_status_page.py`.
- Status live disajikan langsung oleh server runner di host VPS, bukan GitHub Pages. Website yang tampil diperoleh dari direktori preview dan **tidak** diping HTTP-nya.

## Jalankan/deploy
Perubahan tampilan berlaku setelah host mengambil source terbaru dan merestart runner. Di **host VPS**, bukan dalam container workspace: `sudo 9runner update`. Perintah update menjalankan installer dari `main` lalu me-restart layanan. Jika prosedur host perlu kontrol manual, lakukan sesuai kebijakan pemilik; cek `curl -fsS https://status.9droid.my.id/` setelah itu. Auto-update mingguan di host bukan bukti deployment langsung.

## Keputusan penting
- Refresh tetap 60 detik via meta refresh; snapshot status, uptime, layanan, dan daftar site tetap dihitung pada setiap request.
- URL website tetap dari `SITES_DOMAIN` atau fallback `public_url()`; teks/URL di-escape; kartu diberi label "Terpublikasi" supaya tidak salah mengartikan status HTTP website.
- Preview hanya snapshot situs live yang diberi banner jelas, bukan data monitoring langsung. File preview ada di workspace kerja, bukan commit repo.

## Langkah berikutnya
Jalankan update di host jika belum dilakukan; buka domain live pada mobile dan desktop setelah update; verifikasi uptime dan service sebenarnya serta tautan situs.

## Pelajaran
- Domain status ternyata endpoint dinamis runner, bukan situs Pages/preview → identifikasi routing sebelum mengedit repo atau mengganti backend.
- Kartu website yang diberi status hijau berpotensi dianggap hasil health-check → beri label "Terpublikasi" dan keterangan sumber datanya.
- Path runner selalu relatif ke `/work`, jadi proyek di `/work/situs` harus ditulis `situs/docs/...` → edit dengan path salah gagal tanpa error jelas; cek `list_files` dulu.

## Situs marketing 9droid (`docs/`, GitHub Pages + CNAME 9droid.my.id)
- Gaya bahasa: santai-tapi-rapi, sapaan "kamu", kalimat pendek; istilah teknis (429, Retry-After, tool-calling) dibiarkan.
- Warna WAJIB lewat token CSS: `:root` (gelap) + `html[data-theme="light"]` (terang). Jangan tulis hex langsung di komponen.
- Mode terang: tombol `#theme-btn` di nav (SVG bulan/matahari), simpan di `localStorage['9d-theme']`, fallback ke `prefers-color-scheme`, script anti-kedip di `<head>` sebelum CSS, `meta theme-color` ikut berganti. Dipasang di `index.html` dan `privacy.html` (selaras).
- Verifikasi cepat: jalankan `python3 -m http.server` di `docs/` lalu Playwright (viewport 375 & 1280, `color_scheme` light/dark) — cek scrollWidth==clientWidth, error console kosong, dan screenshot diperiksa mata.
- Kontras terang terukur: teks 17.4:1, muted 6.7:1, brand `#C4172B` 5.8:1 — semua lolos AA.

## Verifikasi redesign
Empat unit test lulus (normal, gangguan/riwayat kosong, escaping/fallback URL, jendela 288 sampel); diff whitespace bersih. Preview dibuka di mobile dan desktop. Browser otomatis 375/1440 px: tidak ada overflow horizontal; 23 kartu dari snapshot live; klik kartu pertama membuka domain tujuan yang benar; tidak ada pageerror JavaScript. QA Reviewer tidak menemukan blocker. Container tidak memiliki `/opt/9runner`, `9runner`, maupun akses SSH host yang dikonfigurasi; push repo tidak sama dengan deploy host.
