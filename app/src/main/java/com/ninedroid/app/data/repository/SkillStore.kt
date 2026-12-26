package com.ninedroid.app.data.repository

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Skills: paket instruksi yang bisa dipanggil dengan "/nama" di chat,
 * atau dimuat sendiri oleh agent saat tugasnya cocok dengan deskripsi skill.
 */
class SkillStore(context: Context) {

    @Serializable
    data class Skill(val name: String, val description: String, val instructions: String)

    private val prefs = context.getSharedPreferences("ninedroid_skills", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Skill.serializer())
    private val _skills = MutableStateFlow(load())
    val skills: StateFlow<List<Skill>> = _skills.asStateFlow()

    // Catatan: dipanggil saat _skills diinisialisasi, jadi JANGAN menyentuh _skills di sini.
    private fun load(): List<Skill> {
        val raw = prefs.getString(KEY, null)
        if (raw == null) {
            prefs.edit().putString(KEY, json.encodeToString(serializer, DEFAULTS)).apply()
            return DEFAULTS
        }
        val list = runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(DEFAULTS)
        // Pengguna lama: tambahkan skill baru per gelombang (sekali saja; bila dihapus, tidak muncul lagi).
        var merged = list
        val edit = prefs.edit()
        var changed = false
        for ((flag, added) in listOf(K_DESIGN to com.ninedroid.app.domain.design.DesignSkills.skills, K_V2 to SKILLS_V2, K_V3 to SKILLS_V3,
                K_DESIGN2 to com.ninedroid.app.domain.design.DesignSkills.extraSkills, K_V4 to AgentPlaybooks.skills,
                K_V5 to ClaudeSkills.skills, K_V6 to ClaudeSkills.skills.filter { it.name == "playground" })) {
            if (prefs.getBoolean(flag, false)) continue
            val have = merged.map { it.name.lowercase() }.toSet()
            merged = (merged + added.filter { it.name !in have }).sortedBy { it.name }
            edit.putBoolean(flag, true)
            changed = true
        }
        // Satu desain per permintaan: ganti aturan lama "buat 2–3 opsi" di skill yang sudah tersimpan (sekali).
        if (!prefs.getBoolean(K_ONE_DESIGN, false)) {
            merged = merged.map { sk ->
                sk.copy(instructions = sk.instructions
                    .replace(Regex("\\(tawarkan 2–3 opsi pratinjau( di kanvas)?\\)"), "(pilih sendiri yang paling cocok; opsi lain hanya bila pengguna meminta)")
                    .replace(Regex("PILIHAN VISUAL: bila gaya/warna/tata letak belum jelas, buat 2–3[^\\n]*"),
                        "PILIHAN VISUAL: bila gaya/warna belum jelas, pilih sendiri yang paling cocok dan sebutkan alasannya. Buat beberapa opsi hanya bila pengguna memintanya."))
            }
            edit.putBoolean(K_ONE_DESIGN, true)
            changed = true
        }
        if (changed) edit.putString(KEY, json.encodeToString(serializer, merged)).apply()
        return merged
    }

    private fun save(list: List<Skill>) {
        prefs.edit().putString(KEY, json.encodeToString(serializer, list)).apply()
        _skills.value = list
    }

    fun all(): List<Skill> = _skills.value

    fun find(name: String): Skill? = all().firstOrNull { it.name.equals(norm(name), true) }

    @Synchronized
    fun upsert(original: String?, skill: Skill) {
        val s = skill.copy(name = norm(skill.name))
        require(s.name.isNotEmpty()) { "Nama skill kosong" }
        val rest = all().filterNot { it.name.equals(original ?: s.name, true) || it.name.equals(s.name, true) }
        save((rest + s).sortedBy { it.name })
    }

    @Synchronized
    fun delete(name: String) = save(all().filterNot { it.name.equals(name, true) })

    fun resetDefaults() = save(DEFAULTS)

    /** "/nama sisa teks" → instruksi skill + permintaan. null bila bukan perintah skill. */
    fun expand(input: String): String? {
        if (!input.startsWith("/")) return null
        val name = input.drop(1).takeWhile { !it.isWhitespace() }
        val skill = find(name) ?: return null
        val rest = input.drop(1 + name.length).trim()
        return "[Skill /${skill.name}]\n${skill.instructions.trim()}\n\n" +
            "Permintaan pengguna: " + rest.ifBlank { "(tidak ada tambahan — jalankan skill dengan asumsi wajar, tanyakan bila benar-benar perlu)" }
    }

    fun promptList(): String = all().filterNot { it.name.startsWith("agen-") }.joinToString("\n") { "- ${it.name}: ${it.description}" }

    /** Skill standar kerja milik agent ini ("agen-<nama>"), dipasang otomatis ke instruksinya. */
    fun forAgent(agentName: String): Skill? = find(AgentPlaybooks.skillName(agentName))

    /** Blok instruksi standar kerja untuk ditempel ke system prompt agent (kosong bila tidak ada). */
    /** Ala Hermes: standar kerja agent tidak ditempel penuh — cukup penunjuk, isinya dimuat lewat load_skill saat tugas besar. */
    fun playbookPointer(agentName: String): String =
        forAgent(agentName)?.let {
            "\n\n[STANDAR KERJA] Agent ini punya standar kerja di skill '${it.name}' (${it.description.take(100)}). " +
                "Untuk tugas besar, muat dengan load_skill('${it.name}') di awal lalu ikuti urutannya."
        }.orEmpty()

    fun playbookBlock(agentName: String): String =
        forAgent(agentName)?.let { "\n\n[STANDAR KERJA — skill /${it.name}; ikuti urutannya]\n" + it.instructions.trim() }.orEmpty()

    companion object {
        private const val KEY = "skills"
        fun norm(n: String) = n.trim().removePrefix("/").lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-').take(30)

        private const val K_DESIGN = "design_skills_v1"
        private const val K_V2 = "skills_v2"
        private const val K_V3 = "skills_v3"
        private const val K_DESIGN2 = "design_skills_v2"
        private const val K_V4 = "skills_v4_agents"
        private const val K_V5 = "skills_v5_claude"
        private const val K_ONE_DESIGN = "skills_one_design"
        private const val K_V6 = "skills_wave_v6_playground"

        /** Gelombang 3: riset mendalam, gaya tulisan, desain dari gambar, diskusi, video, subtitle, produksi live. */
        private val SKILLS_V3 = listOf(
            Skill(
                "riset-mendalam", "Riset mendalam dari banyak sumber, hasilnya laporan lengkap bersumber",
                """Lakukan riset mendalam:
1. Pecah pertanyaan jadi 4–8 sub-pertanyaan (update_todos). Bila VPS Runner tersambung, jalankan pencarian berat di sana.
2. Untuk tiap sub-pertanyaan, panggil web_search/web_fetch SEKALIGUS (paralel) — minimal 10 sumber berbeda total; utamakan sumber primer (situs resmi, jurnal, data pemerintah) dan yang terbaru.
3. Catat fakta penting beserta URL-nya. Bila sumber saling bertentangan, tulis keduanya dan jelaskan mana yang lebih kuat.
4. Tulis laporan ke kanvas (type=markdown): Ringkasan (5 poin), Temuan per bagian, Perbandingan (tabel bila cocok), Kesimpulan & rekomendasi, Batasan, dan Daftar sumber bernomor. Setiap klaim penting diberi nomor sumber [1].
5. Di chat cukup ringkasan 3–5 kalimat + ajakan membuka kanvas."""
            ),
            Skill(
                "gaya-tulisan", "Pelajari gaya tulisanmu dari contoh, lalu tulis caption/email/deskripsi seperti kamu",
                """Dua mode:
A) BELAJAR — bila pengguna memberi contoh tulisannya (teks/berkas): analisis panjang kalimat, sapaan, pilihan kata, campuran bahasa (Indonesia/daerah/Inggris), emoji, tanda baca, nada (santai/formal), struktur (poin/paragraf), kata khas. Simpan ringkasan profil ke memori (tool memory, action=add) dengan awalan "Gaya tulisan pengguna:" (maks 8 poin padat). Tampilkan profilnya & minta koreksi.
B) MENULIS — saat diminta menulis atas nama pengguna, cari dulu profil "Gaya tulisan pengguna" di memori lalu tulis persis dengan gaya itu (bukan gaya AI umum). Beri 2 variasi pendek bila cocok. Bila profil belum ada, minta 3–5 contoh tulisan dulu."""
            ),
            Skill(
                "desain-dari-gambar", "Buat layar aplikasi/halaman web dari screenshot atau sketsa",
                """Pengguna melampirkan screenshot/sketsa. Lakukan:
1. Uraikan yang terlihat: tata letak (header, kartu, daftar, navigasi), hierarki teks, warna dominan (perkirakan hex), sudut, jarak, ikon, keadaan (kosong/terisi).
2. Tanyakan singkat (ask_user) bila perlu: tiru persis, atau padukan dengan skill desain tertentu (desain-9droid, android-material, web-minimal, dll.)? Jangan meniru logo/merek/aset milik pihak lain — ganti dengan milik pengguna atau placeholder netral.
3. Buat hasilnya: Android → Composable Jetpack Compose dengan token tema; Web → satu file HTML/CSS. Tampilkan dulu di kanvas (HTML) untuk pratinjau.
4. Sebutkan perbedaan yang disengaja dan tawarkan penyesuaian."""
            ),
            Skill(
                "diskusi", "Dua agent dengan sudut pandang berbeda mendiskusikan idemu, lalu beri kesimpulan",
                """Adakan diskusi untuk ide/keputusan pengguna:
1. Pilih 2 peran yang saling melengkapi sesuai topik (mis. Developer vs Desainer, Pebisnis vs Pengguna, Optimis vs Skeptis). Umumkan perannya.
2. Panggil delegate_to_agent untuk keduanya SEKALIGUS (paralel) dengan task: beri pendapat dari sudut peranmu (kelebihan, risiko, saran konkret, maks 200 kata).
3. Ronde 2: kirim pendapat masing-masing ke pihak lain (paralel) untuk ditanggapi singkat (setuju/tidak + alasan).
4. Tulis hasil: ringkasan tiap pihak, titik sepakat, titik beda, dan REKOMENDASI akhir yang jelas + langkah berikutnya. Netral; jangan mengulang panjang."""
            ),
            Skill(
                "video", "Buat video pendek (promosi aplikasi/konten) dari teks atau gambar, lengkap suara & subtitle",
                """Buat video pendek di VPS Runner (butuh VPS):
1. Tulis naskah singkat (15–60 detik) dibagi per adegan: teks layar + narasi. Tanyakan rasio (9:16 untuk Reels/TikTok, 16:9 untuk YouTube) bila belum jelas.
2. Visual per adegan: generate_image (atau gambar/screenshot dari pengguna). Simpan berurutan di folder video/.
3. Narasi suara Indonesia natural: pip install edge-tts (sekali), lalu edge-tts --voice id-ID-GadisNeural (wanita) atau id-ID-ArdiNeural (pria) --text "…" --write-media adegan1.mp3 --write-subtitles adegan1.vtt.
4. Rangkai dengan ffmpeg: tiap gambar tampil sepanjang audionya (efek zoom halus zoompan opsional), gabungkan audio, tempel subtitle (subtitles=…:force_style='FontName=DejaVu Sans,FontSize=14,Outline=2'), musik latar pelan bila ada. Output mp4 H.264 (-preset veryfast -crf 23), 1080x1920 atau 1920x1080.
5. Kirim lewat runner file_link + ringkasan; tawarkan revisi (teks, suara, durasi)."""
            ),
            Skill(
                "subtitle", "Buat subtitle otomatis untuk video/audio (bahasa Indonesia + terjemahan)",
                """Pengguna melampirkan video/audio (atau link). Di VPS Runner:
1. Transkrip: python3 /opt/9r-bin/transcribe.py '{"path":"video.mp4","language":"id"}' → menghasilkan video.srt & video.txt di samping file (faster-whisper; hapus "language" untuk deteksi otomatis, tambah "model":"medium" bila butuh lebih akurat).
2. Rapikan teks: perbaiki ejaan & tanda baca tanpa mengubah waktu; pecah baris > 42 karakter; maks 2 baris per teks.
3. Bila diminta terjemahan: terjemahkan tiap baris (pertahankan nomor & waktu) → video.en.srt (atau bahasa lain). Bisa juga dua bahasa dalam satu baris.
4. Bila diminta "bakar" ke video: ffmpeg -i video -vf "subtitles=video.srt:force_style='FontName=DejaVu Sans,FontSize=16,Outline=2,MarginV=40'" -c:a copy -preset veryfast -crf 23 out.mp4
5. Kirim file_link untuk .srt dan video hasil."""
            ),
            Skill(
                "produksi-live", "Asisten produksi live/video: judul, deskripsi, thumbnail, jadwal, dan klip pendek",
                """Bantu produksi konten live/video:
1. Tanyakan topik, platform (YouTube/TikTok/Instagram/Facebook), dan tanggal bila belum ada.
2. Buat: 5 pilihan judul (≤ 60 karakter, menarik tanpa clickbait menyesatkan), deskripsi dengan poin & tagar relevan, daftar tag, dan jadwal unggah/tayang yang disarankan.
3. Thumbnail: generate_image 1280x720 dengan teks besar singkat (3–5 kata), kontras tinggi; beri 2 variasi.
4. Bila ada rekaman panjang di VPS: transkrip (python3 /opt/9r-bin/transcribe.py '{"path":"rekaman.mp4","language":"id"}' → rekaman.srt), pilih 3–5 momen terbaik (dengan alasan & waktu), potong jadi klip vertikal 9:16 dengan ffmpeg (crop tengah, subtitle terbakar), kirim file_link tiap klip.
5. Checklist sebelum live: audio, cahaya, overlay, koneksi, judul & thumbnail terpasang."""
            )
        )

        val DEFAULTS get() = BASE_DEFAULTS + SKILLS_V2 + SKILLS_V3 + com.ninedroid.app.domain.design.DesignSkills.skills + AgentPlaybooks.skills

        /** Skill tambahan gelombang 2: jadwal, tim paralel, pratinjau Android, aplikasi lengkap, rencana. */
        private val SKILLS_V2 = listOf(
            Skill(
                "jadwal", "Buat tugas berulang otomatis di VPS (laporan pagi, cek repo, ringkas berita)",
                """Ubah permintaan pengguna menjadi jadwal di VPS dengan tool runner__schedule (action=add, kind=agent, prompt lengkap & mandiri karena agent terjadwal tidak melihat percakapan ini). Terjemahkan waktu ke format: 'every 30m', 'hourly', 'daily 07:00', 'weekly senin 08:00' (zona waktu VPS). Bila waktunya belum jelas, tanyakan dengan ask_user (pilihan: tiap pagi 07:00 / tiap jam / tiap Senin). Setelah dibuat, konfirmasi: nama, kapan berjalan, apa yang dikerjakan, dan cara menghapusnya (Panel VPS → Jadwal). Untuk melihat/menghapus jadwal pakai action=list/delete. Bila VPS Runner tidak tersambung, jelaskan bahwa fitur ini butuh VPS."""
            ),
            Skill(
                "tim", "Kerjakan tugas besar dengan beberapa agent sekaligus (paralel), lalu gabungkan",
                """Pecah tugas menjadi 2–5 bagian yang TIDAK saling bergantung (mis. UI, logika/data, backend, dokumentasi, riset). Tulis rencana singkat dulu (update_todos). Lalu panggil beberapa delegate_to_agent SEKALIGUS dalam SATU respons agar berjalan paralel — tiap task lengkap & mandiri (konteks, file/repo, format hasil, batasan). Pilih agent yang paling cocok per bagian. Setelah semua selesai: periksa hasilnya saling cocok (nama, API, gaya), perbaiki konflik, gabungkan, lalu verifikasi (build/test bila kode). Laporkan: siapa mengerjakan apa, hasil akhir, dan hal yang perlu dicek pengguna."""
            ),
            Skill(
                "pratinjau-android", "Lihat tampilan aplikasi Android (screenshot layar) tanpa memasang APK",
                """Buat screenshot layar aplikasi Compose di VPS Runner TANPA emulator (VPS tidak punya virtualisasi), memakai Roborazzi + Robolectric:
1. Di app/build.gradle(.kts): plugin io.github.takahirom.roborazzi (versi stabil terbaru), testOptions.unitTests.isIncludeAndroidResources = true, dependensi testImplementation: junit, robolectric, androidx.compose.ui:ui-test-junit4, io.github.takahirom.roborazzi:roborazzi, roborazzi-compose.
2. Buat app/src/test/.../ScreenshotTest.kt (@RunWith(AndroidJUnit4::class), @GraphicsMode(NATIVE), @Config(sdk=[34], qualifiers="w411dp-h891dp-xxhdpi")) yang merender tiap layar utama dengan data contoh (bukan data asli/jaringan) memakai captureRoboImage("screens/<nama>.png").
3. Jalankan di runner: ./gradlew recordRoborazziDebug --console=plain (perbaiki error sampai berhasil).
4. Kirim gambarnya: runner__file_link untuk tiap PNG di app/screens/ (atau build/outputs/roborazzi), tampilkan ke pengguna, dan jelaskan singkat tiap layar.
Bila pengguna minta perubahan tampilan, ubah kode lalu ulangi langkah 3–4 untuk membandingkan sebelum/sesudah."""
            ),
            Skill(
                "aplikasi-lengkap", "Buat aplikasi lengkap dengan login & database (backend di VPS)",
                """Bangun aplikasi utuh: database + backend + tampilan (Android atau web), memakai VPS Runner.
1. Pahami dulu: tanyakan dengan ask_user sampai jelas (data, pengguna, fitur, tampilan), konfirmasi ringkasannya, lalu tulis rencana (update_todos): tabel data, endpoint API, layar.
2. Database: runner__database (PostgreSQL permanen) — buat skema dengan migrasi SQL yang bisa diulang.
3. Backend: Node (Express/Fastify) atau Python (FastAPI) di workspace, baca DATABASE_URL dari env. Wajib: daftar/masuk dengan password di-hash (bcrypt/argon2), token sesi/JWT, validasi input, CORS, error JSON yang jelas, endpoint /health.
4. Jalankan sebagai layanan permanen: runner__service (dapat URL publik). Uji tiap endpoint dengan curl.
5. Tampilan: Android (Compose + Retrofit/OkHttp) atau web (satu index.html/fetch) yang memanggil URL layanan; tangani memuat/error/kosong. Pakai skill desain bila pengguna memilih gaya.
6. Laporkan: URL API, akun contoh untuk mencoba, cara menjalankan ulang, dan batasan (mis. URL berubah bila tunnel berubah)."""
            )
        )

        private val BASE_DEFAULTS = listOf(
            Skill(
                "apk", "Buat aplikasi Android lengkap sampai APK siap pasang",
                """Delegasikan ke agent "Android Builder" (bila kamu bukan Android Builder). Alur: pahami dulu (tanya dengan ask_user sampai jelas, lalu konfirmasi ringkasan) → susun daftar tugas → buat repo (type=android) → scaffold → tulis fitur → build (VPS Runner bila tersedia, kalau tidak GitHub Actions) sampai hijau → kirim link APK + ringkasan fitur."""
            ),
            Skill(
                "landing", "Buat landing page/website satu halaman yang rapi lalu publikasikan",
                """Delegasikan ke agent "Web Builder" (bila kamu bukan Web Builder). Desain modern & responsif (mobile-first), satu file index.html dengan CSS/JS di dalamnya, teks dalam bahasa pengguna. Tampilkan dulu di kanvas (type=html) untuk dicek, lalu publikasikan dari kanvas itu (github_write_files dengan canvas_id) dan beri link."""
            ),
            Skill(
                "riset", "Riset mendalam multi-sumber dengan laporan & daftar sumber",
                """Delegasikan ke agent "Peneliti" dengan instruksi riset mendalam: pecah menjadi 3-5 sub-pertanyaan, cari tiap sub-pertanyaan secara paralel, baca sumber primer, bandingkan, lalu tulis laporan terstruktur (ringkasan eksekutif, temuan per bagian, tabel perbandingan bila cocok, kesimpulan) di kanvas (type=markdown) dengan daftar sumber ber-URL."""
            ),
            Skill(
                "dokumen", "Buat file Word/Excel/PDF/PowerPoint yang bisa diunduh",
                """Buat file sungguhan dengan VPS Runner (runner__shell + Python: python-docx untuk Word, openpyxl untuk Excel dengan rumus asli, python-pptx untuk PowerPoint, reportlab untuk PDF). Simpan di /work/hasil/, lalu beri link unduh dengan runner__file_link. Bila runner tidak tersedia, tulis isinya di kanvas (type=markdown) dan jelaskan cara menyimpannya."""
            ),
            Skill(
                "rapikan", "Rapikan & perbaiki tulisan tanpa mengubah maknanya",
                """Perbaiki ejaan, tata bahasa, dan alur teks pengguna; pertahankan makna, gaya, dan bahasanya. Tampilkan hasil akhir saja, lalu daftar singkat perubahan penting (maks 5 poin)."""
            ),
            Skill(
                "ringkas", "Ringkas teks, dokumen, atau halaman web",
                """Ringkas isi yang diberikan (teks, lampiran, atau URL — baca dengan web_fetch) menjadi: 1 kalimat inti, 3-7 poin utama, dan hal yang perlu ditindaklanjuti bila ada. Pakai bahasa pengguna."""
            ),
            Skill(
                "debug", "Cari & perbaiki bug di repo GitHub",
                """Delegasikan ke "Asisten Kode" (bila kamu bukan Asisten Kode). Reproduksi/pahami error dulu (baca log/stack trace), temukan penyebab dengan github_grep & github_read_file, perbaiki seminimal mungkin, verifikasi dengan build/test (runner atau GitHub Actions), lalu jelaskan penyebab & perbaikannya."""
            )
        )
    }
}
