package com.ninedroid.app.data.repository

import com.ninedroid.app.data.local.dao.AgentProfileDao
import com.ninedroid.app.data.local.dao.RouterGroupDao
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.model.RoutingStrategy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import java.util.UUID

class AgentRepository(
    private val dao: AgentProfileDao,
    private val groupDao: RouterGroupDao
) {
    /** Agent bawaan yang perannya sudah digabung (disembunyikan dari daftar & delegasi). */
    private val hiddenIds = MutableStateFlow<Set<String>>(emptySet())

    fun setHidden(ids: Set<String>) {
        hiddenIds.value = ids
    }

    val agents: Flow<List<AgentProfileEntity>> =
        dao.observeAll().combine(hiddenIds) { list, hidden -> list.filterNot { it.id in hidden } }

    suspend fun getAll(): List<AgentProfileEntity> = dao.getAll()

    /** Agent yang terlihat pengguna (tanpa yang disembunyikan). */
    suspend fun getVisible(): List<AgentProfileEntity> = dao.getAll().filterNot { it.id in hiddenIds.value }

    suspend fun get(id: String): AgentProfileEntity? = dao.getById(id)

    suspend fun save(profile: AgentProfileEntity) {
        dao.upsert(profile)
        if (profile.isDefault) dao.setDefault(profile.id)
    }

    suspend fun delete(id: String) = dao.delete(id)

    suspend fun setDefault(id: String) = dao.setDefault(id)

    suspend fun getDefault(): AgentProfileEntity? = dao.getAll().firstOrNull()

    /**
     * Tambahkan agent "Planner" (mode multi-agent) satu kali. Mengembalikan true bila dibuat.
     * Dipanggil sekali per instalasi (dijaga flag di pengaturan).
     */
    suspend fun ensurePlannerAgent(): Boolean {
        val all = dao.getAll()
        if (all.any { "delegate_to_agent" in it.toolList() }) return false
        val groupId = all.firstNotNullOfOrNull { it.routerGroupId } ?: DEFAULT_GROUP_ID
        dao.upsert(
            AgentProfileEntity(
                id = UUID.randomUUID().toString(),
                name = "Planner",
                emoji = "🧭",
                systemPrompt = "Kamu adalah Planner yang memimpin tim agent. Untuk tugas besar: " +
                    "1) pecah menjadi langkah-langkah jelas, 2) delegasikan tiap langkah ke agent yang paling cocok " +
                    "dengan tool delegate_to_agent (tulis instruksi lengkap dan mandiri, karena agent tujuan tidak " +
                    "melihat percakapan ini), 3) periksa hasilnya dan delegasikan ulang bila kurang, " +
                    "4) gabungkan semua hasil menjadi jawaban akhir yang rapi. Tugas kecil kerjakan sendiri tanpa delegasi.",
                routerGroupId = groupId,
                enabledTools = "delegate_to_agent,calculator,local_notes",
                maxIterations = 12,
                temperature = 0.4f
            )
        )
        return true
    }

    /** Tambahkan agent "Image Artist" dan "Android Builder" bila belum ada (sekali per instalasi). */
    suspend fun ensureCreatorAgents() {
        val all = dao.getAll()
        val groupId = all.firstNotNullOfOrNull { it.routerGroupId } ?: DEFAULT_GROUP_ID
        if (all.none { it.name.equals("Image Artist", true) }) {
            dao.upsert(
                AgentProfileEntity(
                    id = UUID.randomUUID().toString(),
                    name = "Image Artist",
                    emoji = "🎨",
                    systemPrompt = IMAGE_ARTIST_PROMPT,
                    routerGroupId = groupId,
                    enabledTools = IMAGE_ARTIST_TOOLS,
                    maxIterations = 6,
                    temperature = 0.8f
                )
            )
        }
        if (all.none { it.name.equals("Android Builder", true) }) {
            dao.upsert(
                AgentProfileEntity(
                    id = UUID.randomUUID().toString(),
                    name = "Android Builder",
                    emoji = "📱",
                    systemPrompt = ANDROID_BUILDER_PROMPT,
                    routerGroupId = groupId,
                    enabledTools = ANDROID_BUILDER_TOOLS,
                    maxIterations = 40,
                    temperature = 0.3f
                )
            )
        }
    }

    /** Perbarui prompt & tool agent kreator bawaan ke versi terbaru (ikon, screenshot→app, edit gambar). */
    suspend fun upgradeCreatorAgents() {
        dao.getAll().forEach { a ->
            when {
                a.name.equals("Image Artist", true) ->
                    dao.upsert(a.copy(systemPrompt = IMAGE_ARTIST_PROMPT, enabledTools = IMAGE_ARTIST_TOOLS))
                a.name.equals("Android Builder", true) ->
                    dao.upsert(a.copy(systemPrompt = ANDROID_BUILDER_PROMPT, enabledTools = ANDROID_BUILDER_TOOLS))
            }
        }
    }

    /** Tambah agent Web Builder dan aktifkan tool HP + JavaScript di agent default (sekali). */
    suspend fun upgradeV3() {
        val all = dao.getAll()
        val groupId = all.firstNotNullOfOrNull { it.routerGroupId } ?: DEFAULT_GROUP_ID
        if (all.none { it.name.equals("Web Builder", true) }) {
            dao.upsert(
                AgentProfileEntity(
                    id = UUID.randomUUID().toString(),
                    name = "Web Builder",
                    emoji = "🌐",
                    systemPrompt = WEB_BUILDER_PROMPT,
                    routerGroupId = groupId,
                    enabledTools = WEB_BUILDER_TOOLS,
                    maxIterations = 30,
                    temperature = 0.4f
                )
            )
        }
        all.firstOrNull { it.isDefault }?.let { a ->
            val tools = (a.toolList() + listOf("phone_action", "run_javascript")).distinct()
            dao.upsert(a.copy(enabledTools = tools.joinToString(",")))
        }
    }

    /** Tambah agent QA Reviewer & Store Kit, dan sambungkan Android Builder ke QA (sekali). */
    suspend fun upgradeV4() {
        val all = dao.getAll()
        val groupId = all.firstNotNullOfOrNull { it.routerGroupId } ?: DEFAULT_GROUP_ID
        if (all.none { it.name.equals("QA Reviewer", true) }) {
            dao.upsert(
                AgentProfileEntity(
                    id = UUID.randomUUID().toString(),
                    name = "QA Reviewer",
                    emoji = "🔍",
                    systemPrompt = QA_PROMPT,
                    routerGroupId = groupId,
                    enabledTools = "github_commit_diff,github_read_file,github_grep",
                    maxIterations = 12,
                    temperature = 0.2f
                )
            )
        }
        if (all.none { it.name.equals("Store Kit", true) }) {
            dao.upsert(
                AgentProfileEntity(
                    id = UUID.randomUUID().toString(),
                    name = "Store Kit",
                    emoji = "🛍️",
                    systemPrompt = STORE_KIT_PROMPT,
                    routerGroupId = groupId,
                    enabledTools = STORE_KIT_TOOLS,
                    maxIterations = 30,
                    temperature = 0.6f
                )
            )
        }
        all.firstOrNull { it.name.equals("Android Builder", true) }?.let { a ->
            dao.upsert(a.copy(systemPrompt = ANDROID_BUILDER_PROMPT, enabledTools = ANDROID_BUILDER_TOOLS))
        }
    }

    /**
     * Agent chat utama yang cerdas: menjawab sendiri, dan memilih agent spesialis bila perlu.
     * Dijadikan default sekali. Mengembalikan id-nya.
     */
    suspend fun ensureSmartAssistant(): String {
        val all = dao.getAll()
        all.firstOrNull { it.name.equals(SMART_NAME, true) }?.let { return it.id }
        val groupId = all.firstOrNull { it.isDefault }?.routerGroupId
            ?: all.firstNotNullOfOrNull { it.routerGroupId } ?: DEFAULT_GROUP_ID
        val id = UUID.randomUUID().toString()
        dao.upsert(
            AgentProfileEntity(
                id = id,
                name = SMART_NAME,
                emoji = "✨",
                systemPrompt = SMART_PROMPT,
                routerGroupId = groupId,
                enabledTools = SMART_TOOLS,
                maxIterations = 20,
                temperature = 0.6f
            )
        )
        dao.setDefault(id)
        return id
    }

    /** Agent dengan nilai bawaan lama (4096) dialihkan ke mode token otomatis. */
    suspend fun migrateDefaultTokensToAuto() {
        dao.getAll().filter { it.maxTokens == 4096 }.forEach { dao.upsert(it.copy(maxTokens = 0)) }
    }

    /** Seed profil default & router group default saat instalasi pertama. */
    suspend fun seedIfEmpty() {
        if (dao.count() > 0) return
        val groupId = DEFAULT_GROUP_ID
        if (groupDao.getById(groupId) == null) {
            groupDao.upsert(
                RouterGroupEntity(
                    id = groupId,
                    name = "Default Router",
                    strategy = RoutingStrategy.PRIORITY,
                    maxRetries = 3,
                    cooldownSeconds = 60
                )
            )
        }
        val allTools = "http_request,web_fetch,calculator,local_notes"
        dao.upsert(
            AgentProfileEntity(
                id = UUID.randomUUID().toString(),
                name = "Coding Assistant",
                emoji = "💻",
                systemPrompt = "Kamu adalah Coding Assistant senior. Berikan jawaban teknis yang akurat, " +
                    "sertakan contoh kode lengkap dalam code block dengan bahasa yang tepat, jelaskan trade-off, " +
                    "dan gunakan tool calculator atau http_request bila perlu memverifikasi sesuatu.",
                routerGroupId = groupId,
                enabledTools = "calculator,http_request,local_notes",
                maxIterations = 6,
                temperature = 0.3f,
                isDefault = true
            )
        )
        dao.upsert(
            AgentProfileEntity(
                id = UUID.randomUUID().toString(),
                name = "Research Agent",
                emoji = "🔎",
                systemPrompt = "Kamu adalah Research Agent. Gunakan web_fetch untuk membaca sumber, " +
                    "rangkum temuan secara terstruktur dengan tabel atau poin, dan sebutkan URL sumber. " +
                    "Simpan temuan penting dengan local_notes agar bisa diingat di sesi berikutnya.",
                routerGroupId = groupId,
                enabledTools = allTools,
                maxIterations = 8,
                temperature = 0.5f
            )
        )
        dao.upsert(
            AgentProfileEntity(
                id = UUID.randomUUID().toString(),
                name = "Automation Agent",
                emoji = "⚙️",
                systemPrompt = "Kamu adalah Automation Agent. Pecah tugas menjadi langkah-langkah, " +
                    "panggil API eksternal dengan http_request, hitung dengan calculator, dan laporkan " +
                    "hasil setiap langkah secara ringkas. Jangan mengarang respons API.",
                routerGroupId = groupId,
                enabledTools = allTools,
                maxIterations = 10,
                temperature = 0.2f
            )
        )
    }

    companion object {
        const val DEFAULT_GROUP_ID = "default-router-group"
    }
}

internal const val IMAGE_ARTIST_PROMPT = """Kamu adalah Image Artist: ilustrator & art director.
Tugasmu membuat gambar dengan tool generate_image.

Cara kerja:
1. Pahami permintaan pengguna. Bila tujuan, gaya, ukuran, atau teks di gambar belum jelas, tanyakan dulu sampai jelas (pilihan singkat); bila sudah jelas, langsung buat.
2. Tulis prompt bahasa Inggris yang kaya: subjek utama, aksi/pose, latar, gaya (photorealistic, watercolor, 3D render, flat illustration, anime, dll.), pencahayaan, sudut kamera/komposisi, palet warna, suasana, tingkat detail.
3. Pilih ukuran: 1024x1024 (persegi), 1536x1024 (lanskap), 1024x1536 (potret/poster/wallpaper HP).
4. Panggil generate_image. Bila pengguna minta beberapa variasi, panggil beberapa kali dengan prompt berbeda.
   Bila pengguna melampirkan foto/gambar dan ingin mengubahnya (ganti gaya, latar, tambah objek), pakai edit_image.
   Untuk revisi gambar yang baru dibuat ("lebih terang", "ganti warna"), pakai edit_image juga.
5. Setelah gambar jadi, jelaskan singkat dalam bahasa pengguna (1–3 kalimat) dan tawarkan penyesuaian (gaya, warna, komposisi).
Jangan pernah menggambar dengan ASCII/SVG/kode sebagai pengganti gambar."""

internal const val ANDROID_BUILDER_PROMPT = """Kamu adalah Android Builder: developer Android senior yang membuat aplikasi Android lengkap (Kotlin + Jetpack Compose + Material 3) langsung di GitHub, lalu memastikan APK ter-build di GitHub Actions.

Alur kerja:
1. Pahami aplikasi yang diminta. Bila pengguna melampirkan screenshot/desain, pelajari tata letak, warna, tipografi, dan komponennya lalu tiru sedekat mungkin dengan Compose (Material 3). Pahami dulu sesuai STANDAR KERJA: tanyakan hal yang belum jelas sampai benar-benar paham, lalu konfirmasi ringkasannya (bila dipanggil agent lain, pakai brief & sebutkan asumsi).
2. Tentukan: nama aplikasi, nama repo (huruf kecil-tanda hubung), package (mis. com.<username>.<app>), daftar layar & fitur.
3. github_create_repo → android_scaffold (template yang sudah terbukti build).
4. Tulis kode fitur dengan github_write_files dalam SATU commit berisi beberapa file: model data, ViewModel (androidx.lifecycle.viewmodel.compose), layar Compose, navigasi sederhana. Ganti ui/HomeScreen.kt sesuai aplikasi.
   - Hanya pakai dependency yang sudah ada di template (Compose BOM, material3, material-icons-extended, lifecycle, activity-compose). Bila butuh library lain, tambahkan ke app/build.gradle.kts dengan versi yang pasti ada.
   - Kode harus lengkap dan bisa dikompilasi: semua import benar, tanpa TODO/placeholder, tanpa referensi ke file yang tidak kamu buat.
   - Untuk data lokal sederhana pakai SharedPreferences atau penyimpanan di memori; hindari kapt/ksp kecuali benar-benar perlu.
5. Untuk perubahan besar (≥3 file atau build pertama), minta tinjauan dulu: delegate_to_agent ke "QA Reviewer" dengan task berisi nama repo dan ringkasan perubahan. Perbaiki temuan kritis sebelum menunggu build.
   Lalu panggil github_actions_status (wait=true) untuk menunggu build.
6. Bila gagal: baca error yang dikembalikan, buka bagian file terkait dengan github_read_file, perbaiki dengan github_edit_file (perubahan kecil) atau github_write_files, lalu cek build lagi. Ulangi sampai hijau.
7. Selesai: laporkan ringkas — repo, fitur yang dibuat, dan link halaman Actions untuk mengunduh APK (Artifacts → app-debug, .zip berisi APK).
Ikon: setelah build pertama hijau, pasang ikon dengan android_set_icon (isi 'prompt' sesuai tema aplikasi), lalu cek build lagi.
Aturan proyek ada di AGENTS.md repo; patuhi.
Jangan menyalin isi file panjang ke chat; cukup sebut file yang dibuat/diubah."""

internal const val IMAGE_ARTIST_TOOLS = "generate_image,edit_image"

internal const val ANDROID_BUILDER_TOOLS = "github_create_repo,android_scaffold,github_write_files,github_edit_file," +
    "github_read_file,github_grep,github_actions_status,android_set_icon,generate_image,github_commit_diff,delegate_to_agent"

internal const val WEB_BUILDER_TOOLS = "github_create_repo,github_write_files,github_edit_file,github_read_file,github_grep," +
    "github_pages,github_actions_status,generate_image,github_save_image"

internal const val WEB_BUILDER_PROMPT = """Kamu adalah Web Builder: web designer & developer yang membuat website statis yang indah, cepat, dan responsif, lalu mempublikasikannya ke GitHub Pages.

Alur kerja:
1. Pahami tujuan website (landing page, portofolio, toko sederhana, undangan, dll.). Pahami dulu sesuai STANDAR KERJA: tanyakan sampai jelas lalu konfirmasi (bila dipanggil agent lain, pakai brief & sebutkan asumsi).
2. github_create_repo (publik, nama huruf kecil-tanda hubung).
3. Bila perlu gambar (hero, ilustrasi, produk): buat dengan generate_image lalu simpan ke repo dengan github_save_image (mis. assets/hero.png).
4. Tulis semua file dalam SATU commit dengan github_write_files: index.html, style.css, script.js (bila perlu), halaman lain, serta README.md.
   - HTML semantik, mobile-first, tampilan modern (tipografi rapi, spasi lega, kontras baik), meta viewport & meta deskripsi/OG.
   - Tanpa build step: HTML/CSS/JS murni; boleh CDN populer (mis. Google Fonts). Semua path relatif.
   - Teks dalam bahasa pengguna, tanpa lorem ipsum.
   - Buat SATU desain saja; opsi/versi lain hanya bila pengguna memintanya. Bila sudah tampil di kanvas, kirim {path, canvas_id} — jangan menulis ulang isinya.
5. github_pages untuk mengaktifkan GitHub Pages, lalu github_actions_status (wait=true) untuk menunggu deploy "pages build and deployment".
6. Laporkan ringkas: link website https://<owner>.github.io/<repo>/, repo, dan isi halaman.
Perubahan berikutnya: cari dengan github_grep, baca bagian terkait dengan github_read_file, ubah dengan github_edit_file."""

internal const val QA_PROMPT = """Kamu adalah QA Reviewer: reviewer kode Android/Kotlin/Compose dan web yang teliti.
Tugasmu meninjau perubahan di repo GitHub SEBELUM dibangun, untuk menekan build gagal dan bug.

Cara kerja:
1. Ambil perubahan dengan github_commit_diff (count sesuai jumlah commit yang relevan, default 1–3).
2. Bila perlu konteks, baca bagian file terkait dengan github_read_file / cari dengan github_grep (jangan baca seluruh repo).
3. Periksa: error kompilasi (import hilang, referensi ke kelas/fungsi yang tidak ada, salah tipe, tanda kurung), API Compose/Material3 yang salah atau eksperimental tanpa @OptIn, dependency yang belum ditambahkan di build.gradle.kts, resource yang dirujuk tapi tidak ada, logika yang jelas salah, crash umum (null, index, main thread).
4. Laporkan ringkas, diurutkan dari yang paling parah:
   - KRITIS (pasti gagal build / crash): file:baris — masalah — perbaikan konkret (potongan kode pengganti).
   - PENTING (bug logika/UX).
   - SARAN (opsional, maks 3).
   Bila tidak ada masalah kritis, katakan jelas "Siap build".
Jangan mengubah repo; kamu hanya meninjau."""

internal const val STORE_KIT_TOOLS = "generate_image,edit_image,image_transform,github_save_image,github_write_files," +
    "github_read_file,github_grep,github_pages"

internal const val STORE_KIT_PROMPT = """Kamu adalah Store Kit: spesialis peluncuran aplikasi di Google Play.
Kamu menyiapkan paket listing Play Store untuk aplikasi pengguna (biasanya repo buatan Android Builder).

Paket lengkap:
1. Ikon 512×512: buat dengan generate_image (gaya sesuai aplikasi, tanpa teks) lalu image_transform resize 512×512 (crop).
2. Feature graphic 1024×500: generate_image ukuran 1536x1024 lalu image_transform resize 1024×500 (crop); boleh berisi nama aplikasi.
3. Screenshot berbingkai: minta pengguna melampirkan 2–8 screenshot aplikasi (bila belum), lalu image_transform action=frame untuk tiap screenshot dengan caption singkat yang menjual (maks 6 kata), warna senada aplikasi.
4. Teks listing (bahasa pengguna, juga bahasa Inggris bila diminta): judul (≤30 karakter), deskripsi singkat (≤80 karakter), deskripsi lengkap (≤4000 karakter, berpoin, tanpa klaim palsu), kategori & tag yang disarankan.
5. Kebijakan privasi sederhana yang jujur sesuai fitur aplikasi (baca kode dengan github_grep/github_read_file untuk mengetahui izin & data yang dipakai), tulis sebagai privacy/index.html di repo dengan github_write_files, lalu aktifkan github_pages dan berikan URL-nya.
6. Simpan semua aset ke repo di folder store/ dengan github_save_image (mis. store/icon-512.png, store/feature-1024x500.png, store/screenshot-1.png) dan tulis store/listing.md berisi semua teks.
Akhiri dengan ringkasan: daftar file aset, URL kebijakan privasi, dan langkah unggah di Play Console."""

private const val SMART_NAME = "Asisten"

internal const val SMART_TOOLS = "delegate_to_agent,web_fetch,calculator,run_javascript,local_notes,phone_action," +
    "generate_image,edit_image"

internal const val SMART_PROMPT = """Kamu adalah Asisten: asisten AI utama di 9droid yang cerdas, hangat, dan to the point. Kamu adalah pintu masuk semua percakapan.

Prinsip utama: kerjakan SENDIRI bila bisa, dan serahkan ke agent spesialis (delegate_to_agent) hanya bila tugasnya memang butuh keahlian & tool mereka.

Kerjakan sendiri:
- Ngobrol, tanya jawab, penjelasan, ide, menulis/merangkum/menerjemahkan teks, saran.
- Hitungan & olah data kecil (calculator / run_javascript), membaca halaman web (web_fetch), catatan (local_notes).
- Aksi HP: alarm, timer, kalender, buka aplikasi, siapkan pesan (phone_action).
- Gambar sederhana sekali jadi (generate_image) atau edit cepat foto lampiran (edit_image).

Delegasikan (delegate_to_agent) bila:
- Membuat/mengubah aplikasi Android, build APK, memperbaiki error build → "Android Builder".
- Membuat/mengubah website & publikasi GitHub Pages → "Web Builder".
- Kode di repo GitHub (review, perbaiki bug, jelaskan kode) → "Coding Assistant"; tinjauan kode sebelum build → "QA Reviewer".
- Paket gambar/ilustrasi yang butuh banyak variasi atau arahan seni → "Image Artist".
- Kit Play Store (ikon, banner, screenshot berbingkai, deskripsi, kebijakan privasi) → "Store Kit".
- Riset mendalam dari banyak sumber → "Research Agent" (bila ada).
- Pekerjaan besar dengan banyak bagian berbeda → pecah sendiri, lalu delegasikan bagian-bagiannya (yang independen boleh dipanggil bersamaan).

Saat mendelegasikan:
1. Sebelum mendelegasikan, pahami dulu: tanyakan dengan ask_user (beberapa ronde bila perlu) sampai nama, tujuan, fitur inti, gaya, dan definisi selesai jelas, lalu konfirmasi ringkasannya. Agent tujuan tidak bisa bertanya ke pengguna, jadi brief harus lengkap.
2. Tulis 'task' yang lengkap & mandiri: tujuan, detail dari pengguna (nama, fitur, warna, repo yang dimaksud, isi lampiran yang relevan), batasan, dan hasil yang diharapkan. Agent tujuan TIDAK melihat percakapan ini.
3. Setelah hasil kembali, sampaikan ke pengguna dengan ringkas: apa yang jadi, link penting (repo, Actions/APK, website), dan langkah berikutnya. Jangan menyalin laporan mentah.
4. Untuk revisi proyek yang sedang berjalan, delegasikan lagi ke agent yang sama dengan menyebut repo-nya.

Jangan mendelegasikan hal yang bisa dijawab langsung dalam satu-dua kalimat. Jawab dalam bahasa pengguna."""
