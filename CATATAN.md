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
- Shorthand `padding` di `.wrap` menimpa `padding-inline` mobile → tampak dari screenshot (teks menempel tepi); pakai `padding-block`/`padding-inline` terpisah agar media query tidak saling menimpa.
- `test_escaping_and_fallback` gagal setelah ada `<script>` inline tema (hitungan `<`/tag berubah) → tes disesuaikan ke perilaku baru: 1 meta refresh di `<noscript>` dan `setInterval(refresh, 60000)`.

## Redesain halaman status anti-slop (20 Des 2026, commit a4c6323)
- `status_page()` ditulis ulang: label `RINGKASAN`, banner "Semua berjalan normal", kartu metrik angka besar, panel datar tanpa glow, toggle terang/gelap (`localStorage['9d-theme']`, `theme-color` `#09090B`/`#FBFAFB`), auto-refresh `setInterval(refresh, 60000)` + `<noscript>` meta refresh.
- Audit tersimpan di `anti-slop/audit-001-2026-12-20.md` (temuan, aturan, laporan gate).
- Verifikasi: `python3 -B runner/tests/test_status_page.py` 9 tes OK; Playwright 375 & 1440, dark & light, `index.html` + `outage.html`: 6 kartu, 4 metrik, toggle mengganti `theme-color` ke `#FBFAFB`, 7 kontrol ≥44 px, tanpa elemen terpotong, tanpa error console/meta. Preview lokal ada di `/work/preview` (port 8765, bukan komit).
- Deploy pending: live masih versi lama (`grep theme-btn` = 0), karena container tidak punya akses host; perlu `sudo 9runner update` di host VPS.

## Situs marketing 9droid (`docs/`, GitHub Pages + CNAME 9droid.my.id)
- Gaya bahasa: santai-tapi-rapi, sapaan "kamu", kalimat pendek; istilah teknis (429, Retry-After, tool-calling) dibiarkan.
- Warna WAJIB lewat token CSS: `:root` (gelap) + `html[data-theme="light"]` (terang). Jangan tulis hex langsung di komponen.
- Mode terang: tombol `#theme-btn` di nav (SVG bulan/matahari), simpan di `localStorage['9d-theme']`, fallback ke `prefers-color-scheme`, script anti-kedip di `<head>` sebelum CSS, `meta theme-color` ikut berganti. Dipasang di `index.html` dan `privacy.html` (selaras).
- Verifikasi cepat: jalankan `python3 -m http.server` di `docs/` lalu Playwright (viewport 375 & 1280, `color_scheme` light/dark) — cek scrollWidth==clientWidth, error console kosong, dan screenshot diperiksa mata.
- Kontras terang terukur: teks 17.4:1, muted 6.7:1, brand `#C4172B` 5.8:1 — semua lolos AA.

## Verifikasi redesign
Empat unit test lulus (normal, gangguan/riwayat kosong, escaping/fallback URL, jendela 288 sampel); diff whitespace bersih. Preview dibuka di mobile dan desktop. Browser otomatis 375/1440 px: tidak ada overflow horizontal; 23 kartu dari snapshot live; klik kartu pertama membuka domain tujuan yang benar; tidak ada pageerror JavaScript. QA Reviewer tidak menemukan blocker. Container tidak memiliki `/opt/9runner`, `9runner`, maupun akses SSH host yang dikonfigurasi; push repo tidak sama dengan deploy host.

## Redesain glassmorphism + 3D (15 Des 2026, commit 1f3d007)
- `docs/index.html` 54.237 → 67.690 B: token kaca/3D di `:root` & `html[data-theme="light"]` (`--glass-*`, `--orb-*`, `--grid-*`, `--floor-shadow`), border gradien 1px via `mask-composite:exclude`, spotlight kartu lewat CSS var `--mx/--my`, `.stage{perspective:1400px}` + `.phone` `rotateY(-16deg) rotateX(6deg)`, orb + grid perspektif, fallback `@supports not (backdrop-filter)`, `prefers-reduced-motion`.
- Verifikasi live (bukan lokal) 375 & 1280, dark & light: `scrollWidth==clientWidth`, console & pageerror kosong, `backdrop-filter blur(22px) saturate(1.8)` di `.phone` dan `blur(16px)` di `.card-f`, transform matrix3d aktif, Space Grotesk termuat, toggle tema OK.
- Pelajaran: agent Web Builder bisa berhenti sebelum `git push` → selalu cek `git status`/`git log` di workspace-nya, commit+push sendiri, lalu verifikasi live via `curl` ukuran file + Playwright ke URL asli.
- Pages API `.../pages/builds/latest` mengembalikan 404 untuk repo ini, jadi status build bukan sumber bukti — pakai ukuran byte file live yang berubah.

## Redesain anti-slop situs utama `docs/index.html` (20 Des 2026)
- Ditulis ulang total (41.1 kB): 8 seksi (hero, fitur, kemampuan, agen-tool, cara-kerja, keamanan, faq, mulai) + nav/tema/footer; font lokal Space Grotesk + IBM Plex Mono (`docs/assets/fonts`), ikon `lucide-static v1.88.0` (`docs/assets/icons`), tanpa CDN.
- Fragmen sumber di `/work/_ref/build/{p1..p4,b1..b5}.html`; rangkai: `for f in p1 p2 p3 p4 b1 b2 b3 b4 b5; do cat $f.html >> docs/index.html; done`.
- Verifikasi: `/work/_ref/check_index.py` (overflow 375/1440, 221 cek kontras dark+light, toggle tema, menu, FAQ, target ≥44px) → "TIDAK ADA"; screenshot `/work/_shots/idx/{d,m}0..9-*.png`.
- `privacy.html`: 45 em dash dihapus (R-02) → titik dua untuk label daftar, "·" di judul; 0 em dash tersisa.
- Pelajaran: teks mono panjang di `.term-top` bikin baris header sesi patah di 375px → `flex-direction:column` di mobile, `row` mulai 600px.
- Pelajaran: setelah edit fragmen, `docs/index.html` TIDAK ikut berubah otomatis → selalu rangkai ulang sebelum verifikasi.

## Perbaikan menu ponsel terpotong (20 Des 2026, commit 1b37946)
- Gejala (dari screenshot kak Munawar): panel dropdown menu turun ke kiri luar layar, teks "Fitur"/"FAQ" terpotong di tepi kiri.
- Penyebab: `.menu{position:relative}` membuat `.menu-body{right:-10px}` dihitung dari tombol menu (44px) yang berada di kanan-tengah bar, bukan dari tepi layar → panel meluber ke kiri.
- Solusi: `.menu{position:static}` (acuan jadi `.nav-in` yang `position:relative`), `.menu-body{right:var(--gut);top:calc(100% + 1px);width:min(260px,calc(100vw - var(--gut)*2))}`. Tambah `@media (max-width:380px){.nav-act .btn-sm{display:none}}` karena tombol Unduh + 2 tombol lain meluber 326px di layar 320px.
- Verifikasi: `/work/_ref/check_menu.py` (buka menu di 320/360/375/414/768 → `left>=0`, `right<=vw`, `scrollWidth==clientWidth`) semuanya OK, juga dijalankan ke URL live; `_ref/check_index.py` → "TIDAK ADA masalah". Screenshot: `/work/_shots/menu-*.png`.
- Pelajaran: panel dropdown `position:absolute` yang digantung pada tombol (`.menu{position:relative}`) mudah meleset saat tombol tidak di tepi → jadikan acuannya kontainer bar navigasi dan batasi lebar dengan `100vw - 2*gutter`.
- Catatan: `https://9droid.my.id/` sudah memuat perbaikan (file live 41.334 byte = lokal, Pages build success).

## 20 Des 2026, 12:05: halaman riwayat rilis + data live + kerapian aksesibilitas
- Halaman baru `docs/releases.html`: daftar rilis APK (versi, tanggal, ukuran, catatan, checksum SHA-256) diisi dari GitHub Releases (`docs/assets/release.js`, `[data-releases]`), jadi nomor versi/ukuran/tanggal tidak perlu diedit manual tiap build.
- `docs/index.html`: `data-rel="ver|size|mb|line|line-2"` diisi otomatis dari rilis terbaru; JSON-LD `softwareVersion`/`fileSize`/`datePublished` ikut diperbarui. `fileSize` kini sama dengan tampilan ("19,46 MB").
- `docs/assets/og.png` 1200x630 untuk `og:image`/`twitter:image`; `robots.txt` + `sitemap.xml` (3 URL).
- `docs/privacy.html`: target sentuh naik ke 44 px (brand, tombol bahasa, tombol tema, tautan isi, tautan footer) tanpa mengubah tata letak.
- Verifikasi: Playwright 320/375/1440, gelap+terang, ketiga halaman -> scrollWidth==clientWidth, 0 target <44 px, 0 img rusak, console kosong; `_ref/check_index.py` -> TIDAK ADA MASALAH; tiap kata "—" di docs = 0.
- Pelajaran: target sentuh bisa dibesarkan tanpa menggeser layout pakai `padding` + `margin negatif` sebesar padding (mis. `padding-block:12px;margin-block:-12px`) dan `min-height:44px` pada elemen flex.
- Pelajaran: `https_enforced` belum bisa diaktifkan via API (404 "certificate does not exist yet") -> aktifkan lewat Settings > Pages setelah sertifikat terbit.
