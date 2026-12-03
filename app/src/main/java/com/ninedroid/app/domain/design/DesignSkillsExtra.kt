package com.ninedroid.app.domain.design

import com.ninedroid.app.data.repository.SkillStore

/** 20 gaya desain tambahan (10 Android, 10 web), masing-masing dengan token lengkap & pratinjau. */
internal object DesignSkillsExtra {

    private class A(
        val name: String, val desc: String, val label: String, val character: String,
        val bg: String, val surface: String, val text: String, val muted: String, val primary: String, val onPrimary: String,
        val accent: String, val border: String, val radius: Int, val font: String, val fontLink: String,
        val components: String, val title: String, val app: String, val glow: String = "none", val dark: Boolean = false
    )

    private class W(
        val name: String, val desc: String, val label: String, val character: String,
        val bg: String, val surface: String, val text: String, val muted: String, val accent: String, val ink: String,
        val line: String, val radius: Int, val body: String, val head: String, val fontLink: String,
        val components: String, val brand: String, val headline: String, val glow: String = "none"
    )

    private fun android(a: A) = DesignSkills.Design(
        SkillStore.Skill(
            a.name, a.desc,
            """Terapkan gaya "${a.label}" ke aplikasi Android yang dibuat.

KARAKTER: ${a.character}

WARNA (${if (a.dark) "gelap" else "terang"}):
- Latar ${a.bg} · permukaan/kartu ${a.surface} · garis ${a.border}
- Teks utama ${a.text} · teks sekunder ${a.muted}
- Primer ${a.primary} (teks di atasnya ${a.onPrimary}) · aksen ${a.accent} — aksen hanya untuk sorotan kecil (badge, status, angka penting)
- Error #D93838 · sukses #1E9E5A (sesuaikan kecerahan dengan latar)

HURUF: ${a.font}. Display 34/40 SemiBold · Headline 26/32 · Title 18/24 Medium · Body 16/24 · Kecil 13/18 · Label 13/16 Medium.

BENTUK & JARAK: radius kartu ${a.radius}dp, tombol ${if (a.radius >= 12) "pill" else "${a.radius}dp"}, field ${maxOf(a.radius - 4, 2)}dp. Grid 8dp; padding layar 20dp, jarak antar kartu 12dp, antar bagian 24dp.

KOMPONEN:
${a.components}
${DesignSkills.COMMON_ANDROID}"""
        ),
        "Android",
        DesignSkills.previewAndroid(
            bg = a.bg, surface = a.surface, text = a.text, muted = a.muted, primary = a.primary, onPrimary = a.onPrimary,
            accent = a.accent, radius = a.radius, font = a.font.substringBefore(" (").let { "'$it', system-ui, sans-serif" },
            fontLink = a.fontLink, glow = a.glow, title = a.title, appName = a.app, border = a.border
        )
    )

    private fun web(w: W) = DesignSkills.Design(
        SkillStore.Skill(
            w.name, w.desc,
            """Terapkan gaya "${w.label}" ke website yang dibuat.

KARAKTER: ${w.character}

TOKEN (:root):
--bg ${w.bg} · --surface ${w.surface} · --line ${w.line} · --text ${w.text} · --muted ${w.muted} · --accent ${w.accent} · --accent-ink ${w.ink}

HURUF: ${w.head} untuk judul, ${w.body} untuk isi. H1 clamp(40px, 8vw, 80px)/1.05 · H2 clamp(28px, 4vw, 44px) · body 17px/1.65 · kecil 14px · label 12px kapital tracking 0.1em.

BENTUK & JARAK: radius ${w.radius}px untuk kartu & tombol${if (w.radius >= 16) " (tombol pill)" else ""}. Section 96px desktop / 64px mobile, kolom teks maks 68 karakter, grid 12 kolom dengan gap 24px.

KOMPONEN:
${w.components}
${DesignSkills.COMMON_WEB}"""
        ),
        "Web",
        DesignSkills.previewWeb(
            bg = w.bg, surface = w.surface, text = w.text, muted = w.muted, accent = w.accent, accentInk = w.ink,
            font = "'${w.body}', system-ui, sans-serif", headFont = "'${w.head}', Georgia, serif",
            fontLink = w.fontLink, line = w.line, glow = w.glow, radius = w.radius, brand = w.brand, headline = w.headline
        )
    )

    val designs: List<DesignSkills.Design> by lazy {
        listOf(
            // ------------------------------------------------------------ Android
            android(A(
                "android-neobrutal", "Desain Android neo-brutalism: garis tebal hitam, bayangan keras, warna berani",
                "Neo-Brutalism", "berani, jujur, playful — cocok untuk aplikasi kreatif, catatan, to-do, komunitas anak muda.",
                "#FFF4E0", "#FFFFFF", "#111111", "#444444", "#FF5C00", "#111111", "#2D6BFF", "#111111", 6,
                "Space Grotesk", "Space+Grotesk:wght@400;500;700",
                "- Semua kartu & tombol: border 2dp #111 + bayangan keras offset 4dp,4dp warna #111 (tanpa blur).\n- Tombol primer oranye teks hitam tebal; saat ditekan bayangan hilang & tombol bergeser 4dp.\n- Chip warna-warni (kuning #FFD23F, hijau #3BCEAC, biru aksen) dengan border hitam.\n- Judul besar huruf tebal, kadang di atas blok warna.",
                "Ide gila hari ini", "Coret"
            )),
            android(A(
                "android-glass", "Desain Android glassmorphism gelap: kartu kaca buram di atas gradien",
                "Glassmorphism Gelap", "futuristis, mewah, lembut — cocok untuk musik, cuaca, crypto, smart home.",
                "#0B1020", "rgba(255,255,255,.08)", "#F4F6FF", "#A3ABC8", "#7C9CFF", "#0B1020", "#5EEAD4", "rgba(255,255,255,.16)", 22,
                "Plus Jakarta Sans", "Plus+Jakarta+Sans:wght@400;500;600",
                "- Latar gradien gelap ungu-biru dengan 2–3 bola cahaya blur (Modifier.blur 80dp).\n- Kartu kaca: warna putih 8% + border putih 16% + blur latar (RenderEffect di Android 12+, fallback warna solid #161C33).\n- Tombol primer pill biru lembut; ikon garis tipis.\n- Angka besar ringan (Light) untuk data utama.",
                "Suhu ruang 24°", "Rumahku", glow = "radial-gradient(70% 60% at 20% 0%, rgba(124,156,255,.45), transparent 70%), radial-gradient(60% 50% at 100% 30%, rgba(94,234,212,.25), transparent 70%)", dark = true
            )),
            android(A(
                "android-fintech", "Desain Android fintech/bank: terpercaya, rapi, angka jelas",
                "Fintech Terpercaya", "tenang, profesional, aman — cocok untuk dompet digital, keuangan, kasbon, tabungan.",
                "#F5F7FB", "#FFFFFF", "#0F172A", "#64748B", "#0F4C81", "#FFFFFF", "#16A34A", "#E2E8F0", 14,
                "Inter", "Inter:wght@400;500;600",
                "- Kartu saldo besar warna primer dengan angka tabular (fontFeatureSettings \"tnum\").\n- Riwayat transaksi: ikon bulat, nama, waktu, nominal rata kanan (hijau masuk, merah keluar).\n- Aksi cepat 4 ikon dalam grid (Kirim, Terima, Bayar, Isi).\n- Konfirmasi transaksi selalu lewat bottom sheet + PIN; jangan sembunyikan biaya.",
                "Saldo Rp 2.450.000", "Dompetku"
            )),
            android(A(
                "android-kesehatan", "Desain Android kesehatan & wellness: hijau menenangkan, lembut",
                "Wellness Tenang", "menenangkan, peduli, tidak menghakimi — cocok untuk kesehatan, olahraga, meditasi, pengingat obat.",
                "#F2F8F6", "#FFFFFF", "#12322B", "#5B7A72", "#1F8A70", "#FFFFFF", "#F2A65A", "#D8E9E3", 20,
                "Nunito", "Nunito:wght@400;600;700",
                "- Kartu ringkasan harian dengan cincin progres (langkah, air, tidur).\n- Grafik garis lembut tanpa grid tebal; warna primer & aksen jingga hangat.\n- Pengingat sebagai kartu dengan tombol besar \"Sudah\".\n- Bahasa ramah, hindari warna merah kecuali bahaya nyata.",
                "Hari yang baik!", "Sehatku"
            )),
            android(A(
                "android-anak", "Desain Android anak & edukasi: ceria, bulat, tombol besar",
                "Ceria Anak", "riang, aman, mudah dipahami — cocok untuk belajar membaca, berhitung, kuis anak.",
                "#FFF9E8", "#FFFFFF", "#2B2B52", "#6B6B9A", "#FF6B6B", "#FFFFFF", "#4ECDC4", "#FFE3A3", 24,
                "Baloo 2", "Baloo+2:wght@500;600;700",
                "- Tombol sangat besar (tinggi 64dp), bulat penuh, bayangan bawah lembut berwarna.\n- Kartu pelajaran warna-warni (merah, toska, kuning, ungu) dengan ilustrasi/emoji besar.\n- Bintang & lencana untuk hadiah; animasi memantul singkat saat benar.\n- Teks pendek, huruf besar; area sentuh ≥ 56dp; tanpa iklan/tautan keluar.",
                "Ayo belajar huruf!", "Pintar"
            )),
            android(A(
                "android-gaming", "Desain Android gaming neon: gelap, cyan & magenta menyala",
                "Neon Gaming", "energik, kompetitif, futuristis — cocok untuk game, turnamen, top-up, komunitas gamer.",
                "#07070D", "#12121F", "#F5F5FF", "#8A8AB5", "#00F0FF", "#07070D", "#FF2BD6", "#24243A", 12,
                "Rajdhani", "Rajdhani:wght@500;600;700",
                "- Judul huruf kapital tebal; angka statistik besar dengan glow cyan (shadow berwarna).\n- Kartu dengan sudut terpotong (CutCornerShape 12dp) dan garis tepi neon tipis.\n- Peringkat/leaderboard dengan medali; badge magenta untuk \"LIVE\".\n- Animasi cepat 120ms; getaran halus (haptic) saat menang.",
                "SEASON 7 DIMULAI", "ARENA", glow = "radial-gradient(60% 55% at 80% 0%, rgba(255,43,214,.35), transparent 70%), radial-gradient(60% 55% at 0% 20%, rgba(0,240,255,.25), transparent 70%)", dark = true
            )),
            android(A(
                "android-kasir", "Desain Android kasir/UMKM: praktis, tombol besar, cepat dipakai",
                "Kasir UMKM", "praktis, jelas, cepat — cocok untuk kasir warung, stok barang, pencatatan penjualan.",
                "#F7F7F5", "#FFFFFF", "#1C1C1A", "#6E6E68", "#E85D04", "#FFFFFF", "#2B9348", "#E6E6E1", 12,
                "Inter", "Inter:wght@400;500;700",
                "- Grid produk 3 kolom: foto/ikon, nama, harga besar; ketuk = tambah ke keranjang.\n- Bar total menempel di bawah dengan tombol BAYAR besar (tinggi 56dp).\n- Keypad angka besar untuk nominal & jumlah; format Rupiah otomatis (Rp 12.500).\n- Mode cetak/bagikan struk; bekerja offline dulu, sinkron belakangan.",
                "Penjualan hari ini", "Warungku"
            )),
            android(A(
                "android-islami", "Desain Android islami elegan: hijau tua, emas, krem",
                "Islami Elegan", "teduh, elegan, khusyuk — cocok untuk jadwal salat, Al-Qur'an, doa harian, kajian.",
                "#F7F3EA", "#FFFDF7", "#1E2B24", "#6B7A6F", "#0E5E4E", "#FFFFFF", "#C9A227", "#E8DFC9", 18,
                "Plus Jakarta Sans (teks Arab: Amiri)", "Plus+Jakarta+Sans:wght@400;500;600",
                "- Kartu waktu salat berikutnya besar (hijau tua) dengan hitung mundur & ornamen geometris tipis emas.\n- Teks Arab font Amiri, ukuran 24–28sp, rata kanan, line height lega; terjemahan di bawahnya.\n- Penanda bacaan/bookmark warna emas.\n- Mode malam krem-gelap yang nyaman dibaca.",
                "Ashar · 15:12", "Teduh"
            )),
            android(A(
                "android-amoled", "Desain Android AMOLED hitam murni: hemat baterai, kontras tinggi",
                "AMOLED Hitam Murni", "minimal, tajam, hemat baterai — cocok untuk utilitas, pemutar musik, catatan malam.",
                "#000000", "#0E0E0E", "#FFFFFF", "#9A9A9A", "#FFFFFF", "#000000", "#FFD60A", "#1F1F1F", 16,
                "Inter", "Inter:wght@400;500;600",
                "- Latar #000 murni di semua layar (piksel mati = hemat baterai).\n- Kartu sangat gelap dengan garis 1dp; tanpa bayangan.\n- Tombol primer putih teks hitam; aksen kuning hanya untuk satu hal penting per layar.\n- Ikon garis 1.5dp putih/abu.",
                "Fokus malam ini", "Senyap", dark = true
            )),
            android(A(
                "android-retro", "Desain Android retro 90-an: kertas krem, garis tegas, huruf mesin ketik",
                "Retro 90-an", "nostalgia, unik, hangat — cocok untuk jurnal, koleksi, kuis, aplikasi hobi.",
                "#E8E3D3", "#F6F2E6", "#2E2A24", "#6E665A", "#3A6EA5", "#FFFFFF", "#D1495B", "#2E2A24", 2,
                "Space Mono", "Space+Mono:wght@400;700",
                "- Jendela bergaya OS lama: bilah judul bergaris dengan tombol kotak kecil.\n- Border 2dp gelap, sudut hampir siku, bayangan keras 3dp.\n- Huruf monospace untuk semua teks; judul kapital.\n- Ikon piksel sederhana; suara klik opsional.",
                "SELAMAT DATANG", "Jurnal.exe"
            )),
            // ------------------------------------------------------------ Web
            web(W(
                "web-saas", "Desain website SaaS modern: bersih, gradien lembut, fokus konversi",
                "SaaS Modern", "profesional, segar, meyakinkan — cocok untuk produk digital, aplikasi, startup.",
                "#FFFFFF", "#F7F7FB", "#0E0E2C", "#5B5B7A", "#5B5BF7", "#FFFFFF", "#E7E7F2", 16,
                "Inter", "Plus Jakarta Sans", "Plus+Jakarta+Sans:wght@500;700&family=Inter:wght@400;500",
                "- Hero: judul besar + subjudul + 2 tombol (utama & sekunder) + mockup produk dalam bingkai berbayang.\n- Baris logo pelanggan abu-abu.\n- Grid fitur 3 kolom dengan ikon dalam kotak lembut.\n- Tabel harga 3 paket (tengah disorot), FAQ akordeon, CTA penutup dengan latar gradien.",
                "Alurly", "Kerja tim jadi <em style=\"color:#5B5BF7;font-style:normal\">lebih ringan</em>.",
                glow = "radial-gradient(60% 50% at 70% 0%, rgba(91,91,247,.18), transparent 70%)"
            )),
            web(W(
                "web-neobrutal", "Desain website neo-brutalism: border tebal, bayangan keras, warna mencolok",
                "Neo-Brutalism", "berani, lucu, beda — cocok untuk brand anak muda, event, portofolio kreatif.",
                "#FFF4E0", "#FFFFFF", "#111111", "#444444", "#FF5C00", "#111111", "#111111", 6,
                "Space Grotesk", "Space Grotesk", "Space+Grotesk:wght@400;500;700",
                "- Semua kartu & tombol: border 2px #111 + box-shadow 5px 5px 0 #111; hover bergeser.\n- Blok warna penuh (kuning #FFD23F, biru #2D6BFF, hijau #3BCEAC) per section.\n- Marquee teks berjalan; stiker miring (rotate -3deg).\n- Judul sangat tebal, kadang di atas sorotan warna.",
                "BOLD.", "Bikin brand yang <em style=\"background:#FFD23F;font-style:normal\">nggak biasa</em>."
            )),
            web(W(
                "web-portofolio", "Desain website portofolio kreatif: hitam-putih, tipografi raksasa",
                "Portofolio Tipografi", "percaya diri, artistik, minimal — cocok untuk desainer, fotografer, developer, arsitek.",
                "#F2F2F0", "#FFFFFF", "#0A0A0A", "#6B6B6B", "#0A0A0A", "#F2F2F0", "#D9D9D6", 0,
                "Inter", "Syne", "Syne:wght@600;800&family=Inter:wght@400;500",
                "- Nama/judul raksasa memenuhi lebar layar (clamp hingga 160px).\n- Daftar proyek: baris bernomor, hover menampilkan gambar pratinjau mengikuti kursor.\n- Studi kasus: gambar lebar penuh + teks kolom sempit.\n- Kontak: email besar yang bisa diklik; tanpa warna selain hitam-putih.",
                "R. Pratama", "Desainer produk & <em>pembuat hal-hal kecil</em>."
            )),
            web(W(
                "web-restoran", "Desain website restoran/kuliner: gelap hangat, emas, foto makanan",
                "Kuliner Hangat", "menggugah selera, hangat, berkelas — cocok untuk restoran, kafe, katering, bakery.",
                "#1A1410", "#241C16", "#F5EBDD", "#B8A58C", "#E0A458", "#1A1410", "#3A2E24", 10,
                "Inter", "Playfair Display", "Playfair+Display:ital,wght@0,500;1,500&family=Inter:wght@400;500",
                "- Hero foto makanan gelap dengan judul serif + tombol Reservasi & WhatsApp.\n- Menu per kategori: nama, deskripsi singkat, harga rata kanan dengan garis titik-titik.\n- Galeri grid foto, jam buka & peta, ulasan pelanggan.\n- Tombol pesan mengambang (WhatsApp) di HP.",
                "Dapur Rempah", "Rasa rumahan, <em style=\"color:#E0A458\">sajian istimewa</em>.",
                glow = "radial-gradient(60% 55% at 50% 0%, rgba(224,164,88,.22), transparent 70%)"
            )),
            web(W(
                "web-undangan", "Desain website undangan pernikahan: elegan, krem, serif halus",
                "Undangan Elegan", "romantis, anggun, personal — cocok untuk undangan nikah, lamaran, ulang tahun, syukuran.",
                "#FBF7F2", "#FFFFFF", "#3B2F2F", "#8C7B75", "#B08968", "#FFFFFF", "#EADBD0", 12,
                "Inter", "Cormorant Garamond", "Cormorant+Garamond:ital,wght@0,500;1,500&family=Inter:wght@400;500",
                "- Sampul: nama mempelai serif besar + tanggal + tombol \"Buka Undangan\" (memutar musik).\n- Hitung mundur, detail akad & resepsi dengan tombol Google Maps & simpan ke kalender.\n- Galeri foto, cerita singkat, RSVP form, amplop digital (salin nomor rekening).\n- Ornamen bunga garis tipis; animasi muncul halus saat scroll.",
                "Rina & Dimas", "Kami mengundang <em>dengan bahagia</em>."
            )),
            web(W(
                "web-toko", "Desain website toko online: bersih, fokus produk, mudah checkout",
                "Toko Online Bersih", "terpercaya, rapi, fokus produk — cocok untuk fashion, kerajinan, skincare, toko UMKM.",
                "#FFFFFF", "#F6F6F6", "#111111", "#6F6F6F", "#111111", "#FFFFFF", "#EAEAEA", 12,
                "Inter", "Inter", "Inter:wght@400;500;700",
                "- Grid produk: foto rasio 4:5, nama, harga, label diskon merah #E11D48.\n- Halaman produk: galeri geser, pilihan ukuran/warna sebagai chip, tombol \"Tambah ke keranjang\" & \"Beli via WhatsApp\".\n- Keranjang samping (drawer), ongkir & total jelas.\n- Ulasan bintang, badge \"Gratis ongkir\" / \"Stok terbatas\".",
                "Lokalan", "Produk lokal, <em style=\"font-style:normal;color:#E11D48\">kualitas juara</em>."
            )),
            web(W(
                "web-startup-gelap", "Desain website startup teknologi gelap: biru elektrik, grid halus",
                "Startup Tech Gelap", "canggih, cepat, meyakinkan — cocok untuk AI, developer tools, API, produk teknis.",
                "#05060A", "#0D1017", "#EEF1F8", "#8C93A6", "#3B82F6", "#FFFFFF", "#1B2030", 14,
                "Inter", "Space Grotesk", "Space+Grotesk:wght@500;700&family=Inter:wght@400;500",
                "- Latar grid garis tipis memudar + cahaya biru di atas hero.\n- Potongan kode (code block) dengan tab bahasa & tombol salin.\n- Kartu fitur dengan border bercahaya saat hover; statistik besar (uptime, kecepatan).\n- Changelog & dokumentasi link di nav.",
                "Lumen API", "Bangun lebih cepat dengan <em style=\"color:#3B82F6;font-style:normal\">satu API</em>.",
                glow = "radial-gradient(60% 55% at 50% 0%, rgba(59,130,246,.30), transparent 70%)"
            )),
            web(W(
                "web-sekolah", "Desain website sekolah/lembaga resmi: biru tua, rapi, informatif",
                "Lembaga Resmi", "resmi, terpercaya, mudah dicari — cocok untuk sekolah, kampus, instansi, yayasan, organisasi.",
                "#F7F9FC", "#FFFFFF", "#0B2545", "#5C6B80", "#13315C", "#FFFFFF", "#DCE3EC", 10,
                "Inter", "Merriweather", "Merriweather:wght@700&family=Inter:wght@400;500;600",
                "- Header dengan logo, nama lembaga, menu jelas (Profil, Akademik, Berita, PPDB, Kontak).\n- Pengumuman penting di pita atas; berita terbaru dalam kartu bertanggal.\n- Statistik (siswa, guru, prestasi), galeri kegiatan, peta lokasi.\n- Footer lengkap: alamat, telepon, jam layanan, media sosial.",
                "SMA Harapan", "Mendidik generasi <em>cerdas & berakhlak</em>."
            )),
            web(W(
                "web-pastel-lucu", "Desain website pastel lucu: merah muda lembut, bulat, ramah",
                "Pastel Lucu", "manis, ramah, menyenangkan — cocok untuk toko kue, produk anak, hampers, brand lucu.",
                "#FFF5F7", "#FFFFFF", "#3D2C3E", "#8A7489", "#FF8FAB", "#FFFFFF", "#FAD4DE", 24,
                "Nunito", "Fredoka", "Fredoka:wght@500;600&family=Nunito:wght@400;600",
                "- Bentuk blob/gelombang sebagai pemisah section.\n- Kartu produk bulat dengan bayangan merah muda lembut.\n- Stiker & emoji dekoratif kecil; tombol pill gemuk.\n- Testimoni dalam gelembung chat.",
                "Kue Mimi", "Manisnya <em style=\"color:#FF8FAB;font-style:normal\">pas di hati</em>."
            )),
            web(W(
                "web-dashboard", "Desain dasbor/admin web: data jelas, tabel rapi, kartu statistik",
                "Dasbor Data", "fungsional, jelas, efisien — cocok untuk panel admin, laporan penjualan, monitoring.",
                "#F4F5F7", "#FFFFFF", "#111827", "#6B7280", "#2563EB", "#FFFFFF", "#E5E7EB", 10,
                "Inter", "Inter", "Inter:wght@400;500;600",
                "- Sidebar kiri (ikon + label), top bar dengan pencarian & profil.\n- Baris kartu statistik (angka besar, perubahan % hijau/merah, sparkline).\n- Grafik garis/batang (Chart.js) dengan warna tenang, tabel dengan filter, urut, paginasi.\n- Status pakai badge kecil; angka tabular; responsif: sidebar jadi menu di HP.",
                "Panelku", "Semua angka bisnismu <em style=\"color:#2563EB;font-style:normal\">di satu layar</em>."
            ))
        )
    }
}
