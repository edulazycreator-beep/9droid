package com.ninedroid.app.domain.design

import com.ninedroid.app.data.repository.SkillStore

/**
 * Skill desain siap pakai (Android & web) beserta pratinjaunya.
 * Instruksi berisi token lengkap (warna, huruf, jarak, sudut, komponen) supaya agent
 * menghasilkan tampilan yang konsisten. Pratinjau berupa HTML mandiri yang ditampilkan di aplikasi.
 */
object DesignSkills {

    data class Design(val skill: SkillStore.Skill, val kind: String, val previewHtml: String)

    fun preview(name: String): String? = ALL.firstOrNull { it.skill.name.equals(name, true) }?.previewHtml
    fun kindOf(name: String): String? = ALL.firstOrNull { it.skill.name.equals(name, true) }?.kind
    val skills: List<SkillStore.Skill> get() = ALL.map { it.skill }

    internal const val COMMON_ANDROID = """
CARA MENERAPKAN (Jetpack Compose):
- Buat ui/theme/Color.kt (object berisi semua warna di atas), Type.kt (Typography lengkap), Shape.kt (radius) dan Theme.kt yang memasang MaterialTheme dengan token tersebut. Jangan menulis warna/ukuran langsung di layar — selalu lewat token.
- Komponen dasar dibuat sekali di ui/components (tombol, kartu, field, baris daftar, chip, bottom bar) lalu dipakai ulang.
- Status bar & navigation bar mengikuti warna latar (enableEdgeToEdge), hormati insets.
- Sentuhan minimal 48dp, kontras teks ≥ 4.5:1, dukung font besar (jangan potong teks penting).
- Sebelum build, cek ulang setiap layar: jarak konsisten, tidak ada warna di luar palet.

PILIHAN VISUAL: bila gaya/warna/tata letak belum jelas, buat 2–3 pratinjau kecil (kanvas type=html, satu per opsi, beri judul "Opsi A/B/C"), lalu tanyakan dengan ask_user pilihan "Opsi A", "Opsi B", "Opsi C" sebelum membangun penuh.

AUDIT DESAIN SEBELUM SELESAI (wajib, tulis hasilnya singkat di jawaban akhir):
1. Cari warna/ukuran yang ditulis langsung di layar (grep "Color(0x", ".sp", ".dp" di luar folder theme) — pindahkan ke token.
2. Pastikan hanya memakai warna palet skill ini; aksen dipakai sesuai aturannya.
3. Skala huruf sesuai tabel (tidak ada ukuran acak), jarak mengikuti skala.
4. Setiap layar punya status kosong, memuat, dan error yang rapi.
5. Sentuhan ≥ 48dp, kontras cukup, teks tidak terpotong.
Bila ada yang melanggar, perbaiki dulu baru build."""

    internal const val COMMON_WEB = """
CARA MENERAPKAN (web):
- Satu index.html dengan CSS di <style>; semua token sebagai CSS variable di :root. Jangan menulis warna/ukuran langsung di komponen.
- Mobile-first: rancang 375px dulu, lalu breakpoint 768px & 1120px. Lebar konten maks 1120px.
- Semantik: header/nav/main/section/footer, alt di gambar, fokus keyboard terlihat, kontras ≥ 4.5:1.
- Gerak halus 150–250ms, hormati prefers-reduced-motion.
- Tampilkan dulu di kanvas (type=html) untuk dicek, baru publikasikan.

AUDIT DESAIN SEBELUM SELESAI (wajib, tulis hasilnya singkat di jawaban akhir):
1. Semua warna/ukuran lewat CSS variable — tidak ada hex di luar :root.
2. Hanya warna palet skill ini; aksen dipakai sesuai aturannya.
3. Cek di lebar 375px dan 1280px: tidak ada scroll horizontal, teks tidak terpotong, gambar proporsional.
4. Fokus keyboard terlihat, kontras ≥ 4.5:1, semua gambar punya alt.
5. Tombol & link punya state hover/active.
Bila ada yang melanggar, perbaiki dulu baru publikasikan."""

    private val ALL: List<Design> by lazy { BASE + DesignSkillsExtra.designs }

    /** Skill desain gelombang 2 (20 gaya) — untuk menambahkannya ke pengguna lama. */
    val extraSkills: List<SkillStore.Skill> get() = DesignSkillsExtra.designs.map { it.skill }

    private val BASE = listOf(
        // ------------------------------------------------------------------ Android
        Design(
            SkillStore.Skill(
                "desain-9droid",
                "Desain Android gelap monokrom ala 9droid dengan aksen glow merah",
                """Terapkan gaya "Architectural Dark Monochrome" (gaya aplikasi 9droid) ke aplikasi Android yang dibuat.

KARAKTER: gelap, tenang, rapi, premium. Hampir semua netral monokrom; warna hanya untuk titik status kecil dan satu cahaya ambient merah.

WARNA:
- Latar halaman #0A0A0C · Permukaan/kartu #121315 · Elevated #18191C · Field #141518 · Garis tipis #222325
- Teks utama #FAF8F9 · sekunder #E5E5E4 · tersier #8C8C91 · samar #5E5E63
- Aksi utama (pill terbalik): isi #EFEDEF, label #040404
- Aksen glow #C8303A — HANYA sebagai radial gradient lembut (opasitas 0.14–0.22) di belakang hero/kartu penting. Dilarang untuk teks, tombol, atau header.
- Status: aktif #3DD68C · peringatan #F2B84B · error #FF5A5F · nonaktif #6B6C70 (titik 7dp saja)

HURUF: Host Grotesk (bundel di res/font, variable). Display 34/40 Medium tracking -0.02em · Headline 26/32 Medium · Title 17/24 Medium · Body 15/22 · Small 13/19 · Label 12/16. Angka berubah pakai tabular (tnum).

BENTUK & JARAK: radius 6/10/14/20/28dp, pill untuk tombol & chip. Padding layar 22dp, jarak antar bagian 28dp, antar item 12dp. Tanpa bayangan; pemisah cukup garis #222325 atau beda permukaan.

KOMPONEN:
- Header layar: judul besar (displaySmall) + subjudul tersier, banyak ruang di atas.
- Grup pengaturan: kotak #121315 radius 20dp, baris 14dp vertikal, ikon dalam lingkaran #18191C 40dp.
- Tombol utama pill terbalik (terang di atas gelap), sekunder pill #121315, ghost tanpa latar.
- Bottom bar mengambang: pill gelap, tab aktif pill terang berisi ikon+label.
- Kartu hero: glow merah dari pojok, judul besar putih.
- Ikon garis 1.7 stroke, ujung membulat, 24dp.
$COMMON_ANDROID"""
            ),
            "Android",
            previewAndroid(
                bg = "#0A0A0C", surface = "#121315", text = "#FAF8F9", muted = "#8C8C91", primary = "#EFEDEF", onPrimary = "#040404",
                accent = "#3DD68C", radius = 20, font = "'Host Grotesk', 'Inter', system-ui, sans-serif",
                fontLink = "Host+Grotesk:wght@400;500;600", glow = "radial-gradient(120% 70% at 90% 0%, rgba(200,48,58,.22), transparent 60%)",
                title = "Mau buat apa hari ini?", appName = "9droid", border = "#222325"
            )
        ),
        Design(
            SkillStore.Skill(
                "android-material",
                "Desain Android Material You yang cerah, bersih, dan modern",
                """Terapkan gaya Material 3 (Material You) yang cerah dan bersih.

KARAKTER: ramah, jelas, modern, mudah dipakai semua orang.

WARNA (terang):
- Primer #6750A4 · on-primer #FFFFFF · primer container #EADDFF · on-container #21005D
- Sekunder #625B71 · container #E8DEF8 · Tersier #7D5260 · container #FFD8E4
- Latar #FFFBFE · permukaan #F7F2FA · surface container #F3EDF7 · outline #79747E · outline varian #CAC4D0
- Teks utama #1D1B20 · sekunder #49454F · Error #B3261E
- Sediakan juga skema gelap (latar #141218, permukaan #1D1B20, primer #D0BCFF) dan dukung dynamic color di Android 12+.

HURUF: Roboto Flex / Inter. Display 36/44 · Headline 28/36 · Title Large 22/28 Medium · Title 16/24 Medium · Body 16/24 · Body small 14/20 · Label 14/20 Medium.

BENTUK & JARAK: radius kartu 16dp, dialog 28dp, field 4dp (outlined) atau 16dp (filled), tombol pill. Grid 8dp; padding layar 16dp, antar kartu 12dp.

KOMPONEN:
- Top app bar besar (LargeTopAppBar) yang mengecil saat scroll.
- Kartu tonal (surface container), FAB besar 16dp radius dengan warna primer container.
- Navigation bar bawah dengan indikator pill primer container.
- Chip filter, segmented button, switch Material 3, snackbar.
- Elevasi tonal (bukan bayangan tebal).
$COMMON_ANDROID"""
            ),
            "Android",
            previewAndroid(
                bg = "#FFFBFE", surface = "#F3EDF7", text = "#1D1B20", muted = "#49454F", primary = "#6750A4", onPrimary = "#FFFFFF",
                accent = "#7D5260", radius = 16, font = "'Roboto Flex', 'Inter', system-ui, sans-serif",
                fontLink = "Roboto+Flex:wght@400;500;600", glow = "none",
                title = "Selamat datang kembali", appName = "Catatanku", border = "#CAC4D0"
            )
        ),
        Design(
            SkillStore.Skill(
                "android-pastel",
                "Desain Android lembut & ceria (pastel), cocok untuk aplikasi gaya hidup",
                """Terapkan gaya lembut, hangat, dan ceria dengan warna pastel.

KARAKTER: bersahabat, santai, sedikit playful — cocok untuk aplikasi kebiasaan, keuangan pribadi, resep, anak, komunitas.

WARNA:
- Latar krem #FFF8F1 · permukaan #FFFFFF · permukaan lembut #FFEFE3 · garis #F1E4D8
- Utama coral #FF7A59 (on-primer #FFFFFF) · mint #3BB59A · lavender #9B8CFF · kuning mentega #FFD66B
- Teks utama #2B2118 · sekunder #6E5E52 · samar #A89888
- Mode gelap: latar #1E1915, permukaan #2A231D, teks #FFF3E8.

HURUF: Plus Jakarta Sans. Display 32/40 ExtraBold · Headline 24/32 Bold · Title 18/26 SemiBold · Body 16/24 · Small 14/20 · Label 13/18 SemiBold.

BENTUK & JARAK: sudut besar — kartu 24dp, tombol pill, chip pill, field 18dp. Padding layar 20dp, antar kartu 14dp. Bayangan sangat lembut (y=6, blur 20, warna #2B2118 opasitas 6%).

KOMPONEN:
- Kartu berwarna pastel berbeda per kategori (coral/mint/lavender/kuning muda) dengan ikon emoji atau ilustrasi sederhana.
- Tombol utama coral pill tebal; sekunder pill putih bergaris.
- Progress berbentuk cincin/pill membulat, badge angka bulat.
- Bottom bar putih membulat mengambang dengan ikon berwarna saat aktif.
- Mikro-animasi memantul ringan (spring) saat menekan.
$COMMON_ANDROID"""
            ),
            "Android",
            previewAndroid(
                bg = "#FFF8F1", surface = "#FFFFFF", text = "#2B2118", muted = "#6E5E52", primary = "#FF7A59", onPrimary = "#FFFFFF",
                accent = "#3BB59A", radius = 24, font = "'Plus Jakarta Sans', system-ui, sans-serif",
                fontLink = "Plus+Jakarta+Sans:wght@400;600;800", glow = "none",
                title = "Hai! Siap mulai hari ini?", appName = "Kebiasaan", border = "#F1E4D8"
            )
        ),
        // ------------------------------------------------------------------ Web
        Design(
            SkillStore.Skill(
                "web-minimal",
                "Desain website minimalis bersih (gaya Swiss) dengan satu warna aksen",
                """Terapkan gaya minimalis Swiss: putih, hitam, grid tegas, satu aksen biru.

KARAKTER: jernih, profesional, fokus pada isi — cocok untuk portofolio, SaaS, perusahaan, dokumentasi.

TOKEN (:root):
--bg #FFFFFF · --surface #F6F6F4 · --line #E6E6E3 · --text #0B0B0C · --muted #5F5F66 · --accent #2F5BFF · --accent-ink #FFFFFF

HURUF: Inter (atau Inter Tight untuk judul). H1 clamp(40px, 7vw, 84px)/1.0 weight 600 letter-spacing -0.04em · H2 clamp(28px, 4vw, 44px)/1.1 · body 17px/1.6 · kecil 14px · label huruf kapital 12px tracking 0.08em.

BENTUK & JARAK: radius 10px (kartu 14px, tombol 999px). Skala jarak 8/16/24/40/64/96px; jarak antar section 96px desktop, 64px mobile. Grid 12 kolom, gutter 24px.

KOMPONEN:
- Nav tipis: logo kata kiri, 3–4 link, tombol aksen kecil kanan; garis bawah 1px saat scroll.
- Hero: judul sangat besar rata kiri, 1 kalimat penjelas, 2 tombol (aksen penuh + garis), info kecil (angka/logo klien) di bawah.
- Kartu fitur: latar --surface, tanpa bayangan, ikon garis 24px, judul 20px.
- Bagian harga/testimoni dengan garis pemisah 1px, banyak ruang putih.
- Footer sederhana 2–4 kolom teks kecil.
$COMMON_WEB"""
            ),
            "Web",
            previewWeb(
                bg = "#FFFFFF", surface = "#F6F6F4", text = "#0B0B0C", muted = "#5F5F66", accent = "#2F5BFF", accentInk = "#FFFFFF",
                font = "'Inter', system-ui, sans-serif", headFont = "'Inter Tight', 'Inter', system-ui, sans-serif",
                fontLink = "Inter:wght@400;500;600&family=Inter+Tight:wght@600", line = "#E6E6E3",
                glow = "none", radius = 14, brand = "Arkana", headline = "Kerja tim lebih jernih."
            )
        ),
        Design(
            SkillStore.Skill(
                "web-gelap-merah",
                "Desain website gelap premium dengan glow merah (senada dengan 9droid)",
                """Terapkan gaya gelap premium dengan cahaya ambient merah — senada dengan aplikasi 9droid.

KARAKTER: misterius, mahal, teknologi — cocok untuk landing produk/aplikasi, startup AI, event, portofolio kreatif.

TOKEN (:root):
--bg #0A0A0C · --surface #121315 · --elevated #18191C · --line #222325 · --text #FAF8F9 · --muted #8C8C91 · --faint #5E5E63 · --glow #C8303A · --cta #EFEDEF · --cta-ink #040404

ATURAN AKSEN: merah HANYA sebagai radial-gradient lembut (opasitas 0.18–0.35) di belakang hero dan 1–2 kartu penting, plus garis tipis gradient. Teks & tombol tetap monokrom (tombol utama terang di atas gelap).

HURUF: Host Grotesk atau Space Grotesk. H1 clamp(44px, 8vw, 96px)/0.98 weight 500 tracking -0.035em · H2 clamp(30px, 4.5vw, 52px) · body 17px/1.6 warna --muted · label kapital 12px tracking 0.1em.

BENTUK & JARAK: radius 20px kartu, 999px tombol & chip. Section 112px desktop / 72px mobile. Kartu bergaris 1px --line, sedikit noise/grain opsional.

KOMPONEN:
- Nav kaca gelap (backdrop-filter blur 12px, latar rgba(10,10,12,.7)).
- Hero tengah: chip kecil "Baru", judul besar, subjudul abu, 2 tombol (pill terang + pill garis), glow merah besar di belakang, mockup aplikasi di bawah.
- Grid fitur bento (kartu beda ukuran), angka besar tabular untuk metrik.
- FAQ akordeon bergaris, CTA akhir dengan glow kedua.
$COMMON_WEB"""
            ),
            "Web",
            previewWeb(
                bg = "#0A0A0C", surface = "#121315", text = "#FAF8F9", muted = "#8C8C91", accent = "#EFEDEF", accentInk = "#040404",
                font = "'Host Grotesk', 'Space Grotesk', system-ui, sans-serif", headFont = "'Host Grotesk', 'Space Grotesk', system-ui, sans-serif",
                fontLink = "Host+Grotesk:wght@400;500", line = "#222325",
                glow = "radial-gradient(60% 55% at 50% 0%, rgba(200,48,58,.35), transparent 70%)", radius = 20,
                brand = "Nova", headline = "AI yang bekerja saat kamu istirahat."
            )
        ),
        Design(
            SkillStore.Skill(
                "web-editorial",
                "Desain website hangat ala majalah (editorial) dengan judul serif",
                """Terapkan gaya editorial hangat seperti majalah: kertas krem, tinta gelap, judul serif besar.

KARAKTER: berkelas, hangat, enak dibaca — cocok untuk blog, kafe/restoran, brand lokal, toko kerajinan, undangan, profil pribadi.

TOKEN (:root):
--bg #F4EFE6 · --paper #FBF8F2 · --line #DDD3C4 · --ink #1B1A17 · --muted #6B6358 · --accent #C0532B (terakota) · --accent-2 #2F4A3A (hijau tua)

HURUF: Fraunces (serif) untuk judul, Inter untuk isi. H1 clamp(44px, 7.5vw, 92px)/1.02 weight 500, sesekali kata miring (italic) untuk penekanan · H2 clamp(30px, 4vw, 48px) · body 18px/1.7 · kecil 14px · label kapital 12px tracking 0.12em warna --accent.

BENTUK & JARAK: radius kecil 4–8px (kesan cetak), gambar persegi atau lengkung atas (border-radius 999px 999px 8px 8px). Kolom teks maks 68 karakter. Section 104px desktop / 64px mobile. Garis horizontal 1px --line sebagai pemisah antarbagian.

KOMPONEN:
- Nav: nama brand serif di tengah/kiri, link kecil kapital.
- Hero: judul serif besar + foto berbingkai, keterangan kecil miring di bawah foto.
- Daftar artikel/menu bergaya kolom majalah dengan nomor besar (01, 02, …).
- Tombol: teks kapital dengan garis bawah atau pill --ink dengan teks --paper.
- Kutipan besar serif miring dengan tanda kutip berwarna --accent.
$COMMON_WEB"""
            ),
            "Web",
            previewWeb(
                bg = "#F4EFE6", surface = "#FBF8F2", text = "#1B1A17", muted = "#6B6358", accent = "#1B1A17", accentInk = "#FBF8F2",
                font = "'Inter', system-ui, sans-serif", headFont = "'Fraunces', Georgia, serif",
                fontLink = "Fraunces:ital,wght@0,500;1,500&family=Inter:wght@400;500", line = "#DDD3C4",
                glow = "none", radius = 8, brand = "Kopi Senja", headline = "Cerita di setiap <em style=\"color:#C0532B\">cangkir</em>."
            )
        )
    )

    // ------------------------------------------------------------------ pratinjau

    internal fun previewAndroid(
        bg: String, surface: String, text: String, muted: String, primary: String, onPrimary: String, accent: String,
        radius: Int, font: String, fontLink: String, glow: String, title: String, appName: String, border: String
    ): String = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=$fontLink&display=swap">
<style>
*{box-sizing:border-box;margin:0;padding:0}
body{background:#2a2a2e;font-family:$font;display:flex;justify-content:center;padding:20px 0}
.phone{width:340px;min-height:700px;background:$bg;border-radius:40px;overflow:hidden;position:relative;border:8px solid #111;color:$text}
.hero{padding:44px 22px 24px;background:$glow}
.status{display:flex;justify-content:space-between;font-size:12px;color:$muted;padding:12px 24px 0}
.hi{color:$muted;font-size:14px}
h1{font-size:30px;line-height:1.15;font-weight:600;letter-spacing:-.02em;margin-top:6px}
.grid{display:grid;grid-template-columns:1fr 1fr;gap:10px;padding:0 18px}
.card{background:$surface;border-radius:${radius}px;padding:16px;border:1px solid $border}
.card b{display:block;font-size:15px;margin-top:8px}
.card span{font-size:12px;color:$muted}
.emo{font-size:22px}
.list{margin:16px 18px;background:$surface;border-radius:${radius}px;border:1px solid $border}
.row{display:flex;align-items:center;gap:12px;padding:14px 16px;border-bottom:1px solid $border;font-size:14px}
.row:last-child{border:0}
.dot{width:8px;height:8px;border-radius:50%;background:$accent}
.row small{margin-left:auto;color:$muted}
.btn{margin:4px 18px;display:block;text-align:center;background:$primary;color:$onPrimary;border-radius:999px;padding:14px;font-weight:600;font-size:15px}
.nav{position:absolute;bottom:14px;left:18px;right:18px;background:$surface;border:1px solid $border;border-radius:999px;display:flex;justify-content:space-around;padding:8px}
.nav i{font-style:normal;font-size:13px;padding:8px 14px;border-radius:999px;color:$muted}
.nav i.on{background:$primary;color:$onPrimary}
</style></head><body><div class="phone">
<div class="status"><span>9:41</span><span>$appName</span></div>
<div class="hero"><div class="hi">Selamat pagi</div><h1>$title</h1></div>
<div class="grid">
<div class="card"><div class="emo">📱</div><b>Aplikasi</b><span>Dibuat & siap pasang</span></div>
<div class="card"><div class="emo">🌐</div><b>Website</b><span>Online dalam menit</span></div>
</div>
<div class="list">
<div class="row"><span class="dot"></span>Sinkron selesai<small>2 mnt</small></div>
<div class="row"><span class="dot" style="background:$primary"></span>3 tugas aktif<small>Hari ini</small></div>
<div class="row"><span class="dot" style="background:$muted"></span>Cadangan otomatis<small>Mati</small></div>
</div>
<a class="btn">Mulai sekarang</a>
<div class="nav"><i class="on">Beranda</i><i>Proyek</i><i>Profil</i></div>
</div></body></html>"""

    internal fun previewWeb(
        bg: String, surface: String, text: String, muted: String, accent: String, accentInk: String,
        font: String, headFont: String, fontLink: String, line: String, glow: String, radius: Int, brand: String, headline: String
    ): String = """<!DOCTYPE html><html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<link rel="stylesheet" href="https://fonts.googleapis.com/css2?family=$fontLink&display=swap">
<style>
*{box-sizing:border-box;margin:0;padding:0}
body{background:$bg;color:$text;font-family:$font;line-height:1.6}
nav{display:flex;align-items:center;justify-content:space-between;padding:18px 22px;border-bottom:1px solid $line}
nav b{font-family:$headFont;font-size:20px;letter-spacing:-.02em}
nav a{font-size:13px;color:$muted;margin-left:16px;text-decoration:none}
.hero{padding:72px 22px 56px;background:$glow;text-align:left}
.chip{display:inline-block;font-size:11px;letter-spacing:.1em;text-transform:uppercase;color:$muted;border:1px solid $line;border-radius:999px;padding:5px 12px;margin-bottom:18px}
h1{font-family:$headFont;font-size:clamp(40px,10vw,72px);line-height:1.02;letter-spacing:-.035em;font-weight:500;max-width:12ch}
p.lead{color:$muted;font-size:17px;margin:18px 0 26px;max-width:36ch}
.btns a{display:inline-block;padding:13px 22px;border-radius:999px;font-weight:500;font-size:15px;text-decoration:none;margin:0 8px 8px 0}
.b1{background:$accent;color:$accentInk}.b2{border:1px solid $line;color:$text}
.feat{display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr));gap:12px;padding:8px 22px 56px}
.card{background:$surface;border:1px solid $line;border-radius:${radius}px;padding:22px}
.card .n{font-family:$headFont;font-size:34px;letter-spacing:-.03em}
.card h3{font-size:17px;margin:10px 0 4px;font-weight:600}
.card p{font-size:14px;color:$muted}
.quote{margin:0 22px 56px;padding:28px 0;border-top:1px solid $line;border-bottom:1px solid $line;font-family:$headFont;font-size:24px;line-height:1.3}
footer{padding:22px;color:$muted;font-size:13px}
</style></head><body>
<nav><b>$brand</b><div><a>Fitur</a><a>Harga</a><a>Masuk</a></div></nav>
<section class="hero"><span class="chip">Baru · Versi 2.0</span><h1>$headline</h1>
<p class="lead">Contoh tampilan gaya ini: judul, tombol, kartu fitur, kutipan, dan footer.</p>
<div class="btns"><a class="b1">Coba gratis</a><a class="b2">Lihat demo</a></div></section>
<section class="feat">
<div class="card"><div class="n">01</div><h3>Cepat dipakai</h3><p>Mulai dalam hitungan menit tanpa pengaturan rumit.</p></div>
<div class="card"><div class="n">02</div><h3>Rapi di semua layar</h3><p>Tampil konsisten di HP, tablet, dan desktop.</p></div>
<div class="card"><div class="n">03</div><h3>Aman</h3><p>Data terenkripsi dan bisa diekspor kapan saja.</p></div>
</section>
<div class="quote">“Desain yang tenang membuat isi terasa lebih penting.”</div>
<footer>© $brand · Dibuat dengan 9droid</footer>
</body></html>"""
}
