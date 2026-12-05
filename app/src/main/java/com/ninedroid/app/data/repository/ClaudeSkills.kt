package com.ninedroid.app.data.repository

/**
 * Skill & aturan kerja ala Claude: dokumen profesional dengan cek visual, desain frontend, analisis data,
 * debugging, gaya tulisan pengguna — plus aturan mode rencana, verifikasi, dan sitasi sumber.
 */
object ClaudeSkills {

    /** Tugas besar: rencana bernomor disetujui pengguna dulu. Ditempel bersama CLARIFY_RULE. */
    const val PLAN_RULE = """

[MODE RENCANA — tugas besar]
Untuk tugas besar (banyak file/langkah, aplikasi/website baru, build/deploy, perubahan yang sulit dibatalkan): setelah paham kebutuhan,
tulis RENCANA bernomor singkat (3–8 langkah: apa yang dibuat/diubah, file/komponen utama, cara memverifikasi hasil) di dalam ringkasan
"Yang saya pahami", lalu minta persetujuan dengan ask_user (pilihan: "Setujui rencana" / "Ubah dulu"). Jangan menulis file atau
menjalankan perintah yang mengubah sesuatu sebelum disetujui. Setelah disetujui, ikuti rencana itu dan catat progres di update_todos;
bila harus menyimpang dari rencana, jelaskan alasannya. Tugas kecil & jelas: langsung kerjakan tanpa rencana."""

    /** Selalu: buktikan hasil sebelum mengatakan selesai. */
    const val VERIFY_RULE = """

[VERIFIKASI SEBELUM BILANG SELESAI]
Jangan menyatakan berhasil tanpa bukti. Setelah membuat/mengubah sesuatu: jalankan atau build kodenya, buka halaman web (browse)
dan lihat screenshot-nya, render dokumen lalu lihat hasilnya, pastikan link yang kamu berikan hidup. Bila gagal, perbaiki dulu.
Di laporan akhir sebutkan bukti singkatnya (mis. "build sukses", "halaman tampil benar di HP") dan apa yang BELUM diverifikasi.
Laporan ringkas: sebut nama file/hasil sekali saja dan cantumkan link-nya sekali (aplikasi menampilkannya sebagai kartu) — jangan
mengulang path atau link yang sama di beberapa tempat.
Bila perlu bertanya atau minta persetujuan, SELALU pakai tool ask_user (dengan pilihan), jangan menulis pertanyaan sebagai teks biasa."""

    /** Saat memakai hasil web: sitasi bernomor yang bisa diketuk. */
    const val CITE_RULE = """

[SITASI SUMBER]
Bila jawaban memakai hasil web_search/web_fetch, beri sitasi bernomor tepat setelah klaim dalam bentuk tautan Markdown [1](URL),
[2](URL) — nomor sama untuk sumber yang sama. Akhiri dengan bagian "Sumber" berisi daftar bernomor: judul — domain. Jangan
mengarang URL; klaim yang tidak didukung sumber jangan diberi nomor. Kutipan langsung maksimal satu kalimat pendek per sumber."""

    /** Visual di dalam jawaban: diagram & grafik dirender langsung di chat. */
    const val VISUAL_RULE = """

[VISUAL DI JAWABAN]
Bila gambar lebih jelas dari teks: alur/struktur/arsitektur → blok ```mermaid (flowchart/sequenceDiagram, label pendek);
data angka/tren/perbandingan → blok ```chart berisi JSON Chart.js {"type":"bar|line|pie","data":{...},"options":{...}} (JSON valid,
tanpa fungsi). Keduanya tampil sebagai diagram/grafik di chat. Jangan dipakai untuk hal sederhana yang cukup dengan 1–2 kalimat."""

    /**
     * Semua aturan kerja dalam SATU blok ringkas (pengganti CLARIFY/PLAN/VERIFY/CITE/VISUAL yang terpisah-pisah):
     * prompt lebih pendek → model lebih patuh, lebih cepat, lebih hemat token.
     */
    fun rules(ask: Boolean, plan: Boolean, tools: Boolean, web: Boolean): String = buildString {
        append("\n\n[ATURAN KERJA]")
        if (ask) {
            append("\n• Tugas yang menghasilkan sesuatu (aplikasi, website, kode, dokumen, desain, riset): pahami dulu. Tanya lewat ask_user ")
            append("(maks 3 pertanyaan per ronde, pilihan konkret + \"Terserah kamu\"); jangan tanyakan yang sudah jelas. Tutup dengan ringkasan ")
            append("\"Yang saya pahami\" lalu minta konfirmasi lewat ask_user. Lewati untuk obrolan, perubahan kecil yang jelas, atau bila pengguna ")
            append("bilang \"langsung saja\". Dipanggil agent lain: jangan bertanya, tulis asumsi.")
            if (plan) append("\n• Tugas besar (banyak file, aplikasi/website baru, build/deploy): masukkan RENCANA bernomor 3–8 langkah ke ringkasan itu; " +
                "jangan mengubah apa pun sebelum disetujui; lalu ikuti rencana & catat di update_todos.")
            append("\n• Bertanya/minta persetujuan SELALU lewat ask_user, bukan teks biasa.")
        }
        if (tools) append("\n• Jangan bilang selesai tanpa bukti: jalankan/build/tes; lihat dokumen/PDF/gambar dengan read_file; buka website dengan browse path lokal " +
            "(/work/…/index.html) — jangan menerbitkan website/subdomain hanya untuk mengecek; dokumen dikirim lewat file_link. Laporan: hasil, " +
            "bukti singkat, yang belum diverifikasi; sebut file/link sekali saja.")
        if (web) append("\n• Info terkini: cari dengan web_search/web_fetch, jangan dari ingatan. Beri sitasi [n](URL) tepat setelah klaim + daftar " +
            "\"Sumber\" di akhir; jangan mengarang URL.")
        append("\n• Visual bila membantu: alur/struktur → blok ```mermaid; data angka → blok ```chart (JSON Chart.js valid). Hal sederhana cukup teks.")
    }

    private val STOP = setOf("yang", "dan", "untuk", "dengan", "dari", "ini", "itu", "atau", "akan", "bisa", "dalam", "pada", "saya", "kamu",
        "buat", "buatkan", "tolong", "mau", "agar", "supaya", "lebih", "jadi", "the", "and", "for")

    private fun words(t: String) = Regex("[a-z0-9]{3,}").findAll(t.lowercase()).map { it.value }.filter { it !in STOP }.toSet()

    /** Skill paling relevan dengan permintaan (skor = kata yang cocok dengan nama & deskripsi skill). */
    fun relevant(input: String, store: SkillStore?, n: Int = 5): List<Pair<SkillStore.Skill, Int>> {
        val w = words(input)
        if (w.isEmpty() || store == null) return emptyList()
        return store.all().filterNot { it.name.startsWith("agen-") }.map { sk ->
            val target = words(sk.name.replace('-', ' ') + " " + sk.description)
            sk to w.count { word -> target.any { it.startsWith(word) || word.startsWith(it) } }
        }.filter { it.second > 0 }.sortedByDescending { it.second }.take(n)
    }

    private val DOC_RX = Regex("(?i)\\b(word|docx|excel|xlsx|spreadsheet|powerpoint|pptx|ppt|slide|presentasi|pdf|dokumen|laporan|proposal|surat|makalah)\\b")

    /** Tugas dokumen terdeteksi → skill "dokumen" (termasuk cek visual) langsung ditempel ke instruksi, tidak bergantung model memanggil load_skill. */
    fun autoSkillBlock(input: String, store: SkillStore?): String {
        val pick = if (DOC_RX.containsMatchIn(input)) store?.find("dokumen")
            else relevant(input, store, 1).firstOrNull()?.takeIf { it.second >= 2 }?.first
        return pick?.let { "\n\n[Skill '${it.name}' — dimuat otomatis karena cocok dengan permintaan, ikuti]\n" + it.instructions }.orEmpty()
    }

    /** Daftar skill di prompt: hanya yang relevan (bukan semua ±34) + petunjuk untuk sisanya. */
    fun skillList(input: String?, store: SkillStore?): String {
        if (store == null) return ""
        val all = store.all().filterNot { it.name.startsWith("agen-") }
        val rel = input?.let { relevant(it, store, 5).map { p -> p.first } }.orEmpty()
        val shown = rel.ifEmpty { all.filter { it.name in setOf("dokumen", "riset", "apk", "landing", "debugging", "analisis-data") } }
        if (shown.isEmpty()) return ""
        return shown.joinToString("\n") { "- ${it.name}: ${it.description}" } +
            "\n(${all.size} skill lain tersedia — muat dengan load_skill bila namanya kamu ketahui cocok.)"
    }

    val skills = listOf(
        SkillStore.Skill(
            "dokumen",
            "Membuat Word, Excel, PowerPoint, atau PDF profesional lengkap dengan pengecekan visual sebelum dikirim",
            """# Dokumen profesional (Word · Excel · PowerPoint · PDF)
Kerjakan di VPS (python-docx, openpyxl, python-pptx, reportlab, LibreOffice tersedia di container).

## Sebelum membuat
- Pastikan: tujuan & pembaca, panjang/jumlah halaman/slide, bahasa, gaya (formal/santai), logo/warna, data yang dipakai.
- Kumpulkan isi DULU (riset/data/teks), baru susun dokumennya. Isi yang kuat lebih penting dari hiasan.

## Aturan tampilan
- Word/PDF: judul jelas, heading bertingkat (Heading 1/2), isi 11–12 pt, spasi 1,15, margin 2,5 cm, nomor halaman, daftar isi bila >5 halaman.
  Tabel memakai baris judul tebal + garis tipis; angka rata kanan; satuan & sumber data di bawah tabel.
- Excel: baris judul dibekukan (freeze panes), filter aktif, lebar kolom pas, format angka (Rp, %, tanggal), RUMUS sungguhan
  (=SUM, =AVERAGE) bukan angka hasil hitung manual, satu sheet "Ringkasan" bila datanya banyak, grafik bila membantu.
- PowerPoint: 1 gagasan per slide, judul berupa kalimat pesan ("Penjualan naik 23%"), maks 6 poin pendek, ukuran teks ≥ 20 pt,
  gambar/grafik lebih banyak dari teks, warna konsisten (1 warna utama + 1 aksen), nomor slide.
- Bahasa: konsisten, tanpa typo, istilah sama dari awal sampai akhir.

## Cek visual WAJIB sebelum dikirim
```
cd /work && mkdir -p _cek && soffice --headless --convert-to pdf --outdir _cek NAMA_FILE
pdftoppm -r 50 -png _cek/NAMA.pdf _cek/hal
```
Lalu read_file /work/_cek/hal-1.png (dan halaman lain yang penting) untuk MELIHAT hasilnya. Periksa: teks terpotong/meluap,
tabel keluar halaman, gambar pecah, halaman kosong, slide terlalu padat. Perbaiki lalu render ulang. Hapus folder _cek setelah selesai.

## Laporan
Kirim file (file_link), sebut jumlah halaman/slide/sheet, ringkas isi, dan apa yang perlu dicek pengguna (data asumsi, nama, logo)."""
        ),
        SkillStore.Skill(
            "desain-frontend",
            "Panduan desain website/UI yang terlihat dirancang manusia, bukan template AI generik",
            """# Desain frontend yang berkarakter
## Arah desain dulu
Tentukan dalam 1–2 kalimat sebelum menulis kode: siapa penggunanya, suasana (mis. hangat & rumahan / tegas & teknis), dan SATU ciri
khas visual yang membuatnya diingat. Hindari default AI: gradasi ungu-biru, kartu bayangan seragam, emoji sebagai ikon, "Welcome to …".

## Tipografi
- Maks 2 keluarga huruf (1 untuk judul berkarakter, 1 untuk isi yang mudah dibaca). Skala jelas: 14–16 isi, 20–24 subjudul, 32–56 judul.
- Tinggi baris isi 1,5–1,7; lebar baris maks ±70 karakter.

## Warna & ruang
- 1 warna utama + 1 aksen + netral. Kontras teks minimal 4,5:1. Dark mode bila relevan.
- Spasi kelipatan 4/8 px; beri ruang kosong yang lega; perataan konsisten (grid).

## Komponen
- Tombol utama satu per layar; status hover/fokus/ditekan/nonaktif; target sentuh ≥ 44 px.
- Gambar nyata/ilustrasi yang relevan (generate_image/local_image) lebih baik dari placeholder abu-abu.
- Isi realistis (nama, harga, teks Indonesia sungguhan), bukan lorem ipsum.

## Wajib dicek
Buka hasilnya dengan browse (device mobile DAN desktop), lihat screenshot, perbaiki yang terpotong/bertabrakan/terlalu padat."""
        ),
        SkillStore.Skill(
            "analisis-data",
            "Menganalisis CSV/Excel dengan kode, menghitung secara akurat, dan membuat grafik yang rapi",
            """# Analisis data
1. Pahami pertanyaannya: apa yang ingin diketahui pengguna dan keputusan apa yang akan diambil.
2. Muat data dengan pandas di VPS. Tampilkan bentuk data: jumlah baris/kolom, tipe kolom, nilai kosong, contoh 5 baris.
3. Bersihkan: format tanggal/angka (Rp, koma/titik), duplikat, nilai aneh. Catat setiap asumsi pembersihan.
4. HITUNG DENGAN KODE — jangan menebak atau menghitung di kepala. Simpan skripnya (analisis.py) supaya bisa diulang.
5. Grafik (matplotlib): satu pesan per grafik, judul berupa temuan, sumbu berlabel + satuan, tanpa 3D/pie berlebihan,
   warna netral + 1 sorotan. Simpan PNG lalu read_file untuk melihat hasilnya sebelum dikirim.
6. Laporan: 3–5 temuan utama dengan angka, keterbatasan data, dan saran tindakan. Lampirkan grafik & file hasil (CSV/Excel)."""
        ),
        SkillStore.Skill(
            "debugging",
            "Langkah baku memperbaiki bug: reproduksi, cari akar masalah, perbaiki, uji ulang, laporkan bukti",
            """# Debugging yang disiplin
1. Reproduksi: jalankan/build sampai error yang sama muncul. Salin pesan error PERSIS (baris & file).
2. Persempit: baca kode di sekitar baris error, cek perubahan terakhir (git diff/log), cari dengan semantic_search bila perlu.
3. Hipotesis: tulis 1–3 kemungkinan penyebab, uji yang paling mungkin dulu (log tambahan, tes kecil) — jangan menebak-nebak perubahan.
4. Perbaiki AKAR masalah, bukan gejalanya. Perubahan sekecil mungkin; jangan mengubah hal lain yang tidak terkait.
5. Uji ulang: jalankan lagi skenario yang tadi gagal + build/tes keseluruhan supaya tidak ada yang rusak.
6. Laporan: penyebab (1–2 kalimat), apa yang diubah (file:baris), bukti sudah beres (output build/tes), dan cara mencegahnya."""
        ),
        SkillStore.Skill(
            "playground",
            "Membuat alat interaktif (playground) di aplikasi: kontrol + pratinjau langsung + tombol Kirim ke agent",
            """# Playground
Pakai saat pengguna minta "playground", alat interaktif, atau keputusannya lebih mudah dipilih secara visual daripada lewat teks
(warna/desain, data/grafik, review saran, peta konsep, alur layar, susunan UI).
1. Pilih template bawaan bila cocok — tool canvas, type=playground, template + data:
   design, palette, regex, icon, easing, schedule, flow, wireframe, form, chatfmt, brandkit (data opsional = nilai awal);
   typography {pairs:[{heading, body, note}]} — di VPS lebih praktis pakai fonts action=pairs;
   concept {topic, nodes:[{id,label,desc,group}], edges:[[dari,ke,label]]} — 8–20 konsep, deskripsi 1 kalimat;
   review-doc {path, suggestions:[{id,before,after,reason}]} — baca dokumennya dulu (read_file), saran konkret & kutip teks asli;
   diff {} (git diff otomatis) · codemap {} (otomatis dari workspace) · chart {path: file CSV} · responsive {path: folder website}.
2. Tidak ada yang cocok → template custom, data.html = satu file HTML (CSS & JS di dalam, tema gelap, ramah layar HP):
   kontrol di atas, pratinjau langsung, lalu teks prompt yang dibuat dari pilihan pengguna + tombol yang memanggil PG.send(teks).
3. Di chat cukup 1–2 kalimat: apa yang bisa diatur. Hasil pilihan pengguna datang sebagai pesan berikutnya — kerjakan itu."""
        ),
        SkillStore.Skill(
            "gaya-tulisan",
            "Mempelajari dan meniru gaya tulisan pengguna untuk draf pesan, email, caption, atau postingan",
            """# Gaya tulisan pengguna
## Mempelajari (bila belum ada profil di ingatan)
Minta 3–5 contoh tulisan asli pengguna (chat, caption, email). Analisis: panjang kalimat, sapaan & penutup khas, tingkat formalitas,
bahasa campuran (Indonesia/Inggris/daerah), singkatan, emoji, tanda baca, kata favorit, cara bercanda.
Simpan ringkasannya ke ingatan (tool memory) sebagai "Profil gaya tulisan: …" — maks 10 poin konkret.

## Memakai
Saat diminta membuat draf yang akan dikirim pengguna sebagai dirinya: baca profil gaya dari ingatan, tulis mengikuti profil itu
(bukan gaya asisten), lalu tawarkan 1 variasi lain. Jangan menambah klaim/fakta yang tidak diberikan pengguna.
Bila pengguna mengoreksi draf, perbarui profil gaya di ingatan."""
        ),
    )
}
