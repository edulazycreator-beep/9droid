package com.ninedroid.app.data.repository

import android.content.Context
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import java.security.MessageDigest
import java.util.UUID

/**
 * Katalog agent bawaan berversi.
 * - Agent bawaan diperbarui otomatis HANYA bila belum diubah pengguna (dibandingkan lewat hash).
 * - Agent yang sudah diubah tetap dipertahankan; pengguna bisa "Kembalikan ke bawaan".
 * - Agent yang perannya sudah digabung (Planner, Automation) disembunyikan, bukan dihapus.
 */
class BuiltinAgents(context: Context, private val repo: AgentRepository) {

    data class Def(
        val key: String,
        val name: String,
        val emoji: String,
        val prompt: String,
        val tools: String,
        val maxIterations: Int,
        val temperature: Float,
        val aliases: List<String> = emptyList(),
        val hidden: Boolean = false
    )

    private val prefs = context.getSharedPreferences("ninedroid_builtin_agents", Context.MODE_PRIVATE)

    /** Jalankan setiap aplikasi dibuka (murah). */
    suspend fun sync() {
        val all = repo.getAll()
        val hidden = mutableSetOf<String>()
        for (def in CATALOG) {
            val agent = find(def, all)
            if (def.hidden) {
                agent?.let { hidden += it.id }
                continue
            }
            if (agent == null) {
                // Jangan buat ulang agent bawaan yang sengaja dihapus pengguna.
                if (prefs.getBoolean("created_${def.key}", false)) continue
                val groupId = all.firstOrNull { it.isDefault }?.routerGroupId
                    ?: all.firstNotNullOfOrNull { it.routerGroupId } ?: AgentRepository.DEFAULT_GROUP_ID
                val created = AgentProfileEntity(
                    id = UUID.randomUUID().toString(),
                    name = def.name,
                    emoji = def.emoji,
                    systemPrompt = def.prompt,
                    routerGroupId = groupId,
                    enabledTools = def.tools,
                    maxIterations = def.maxIterations,
                    temperature = def.temperature
                )
                repo.save(created)
                remember(def, created)
                continue
            }
            prefs.edit().putString("id_${def.key}", agent.id).putBoolean("created_${def.key}", true).apply()
            val current = hash(agent)
            if (modified(def, agent)) continue
            val updated = applyDef(agent, def)
            if (hash(updated) != current || prefs.getString("hash2_${def.key}", null) == null) {
                if (updated != agent) repo.save(updated)
                remember(def, updated)
            }
        }
        repo.setHidden(hidden)
    }

    fun isBuiltin(agentId: String): Boolean = CATALOG.any { prefs.getString("id_${it.key}", null) == agentId }

    /** true bila agent bawaan ini sudah diubah pengguna (tidak ikut pembaruan otomatis). */
    suspend fun isModified(agentId: String): Boolean {
        val def = defFor(agentId) ?: return false
        val agent = repo.get(agentId) ?: return false
        return modified(def, agent)
    }

    private fun modified(def: Def, agent: AgentProfileEntity): Boolean {
        prefs.getString("hash2_${def.key}", null)?.let { return it != hash(agent) }
        // Versi lama menyimpan hash termasuk server MCP.
        val v1 = prefs.getString("hash_${def.key}", null) ?: return false
        return v1 != hashOf(agent, withMcp = true)
    }

    /** Kembalikan instruksi, tool, nama & ikon ke versi bawaan terbaru. */
    suspend fun restore(agentId: String): Boolean {
        val def = defFor(agentId) ?: return false
        val agent = repo.get(agentId) ?: return false
        val updated = applyDef(agent, def)
        repo.save(updated)
        remember(def, updated)
        return true
    }

    /** Catat bahwa agent sudah disimpan pengguna (dipanggil setelah editor menyimpan). */
    fun noteUserSave(agentId: String) = Unit

    private fun defFor(agentId: String): Def? = CATALOG.firstOrNull { prefs.getString("id_${it.key}", null) == agentId }

    private fun find(def: Def, all: List<AgentProfileEntity>): AgentProfileEntity? {
        prefs.getString("id_${def.key}", null)?.let { id -> all.firstOrNull { it.id == id }?.let { return it } }
        val names = (listOf(def.name) + def.aliases).map { it.lowercase() }
        return all.firstOrNull { it.name.lowercase() in names }
    }

    /** id agent bawaan untuk kunci katalog (mis. "android"), bila ada. */
    fun idOf(key: String): String? = prefs.getString("id_$key", null)

    private fun applyDef(agent: AgentProfileEntity, def: Def) = agent.copy(
        name = def.name,
        emoji = def.emoji,
        systemPrompt = def.prompt,
        // Server MCP yang dipasang pengguna (mis. VPS Runner) tetap dipertahankan.
        enabledTools = (def.tools.split(",").map { it.trim() }.filter { it.isNotEmpty() } +
            agent.toolList().filter { it.startsWith("mcp:") }).distinct().joinToString(","),
        maxIterations = maxOf(agent.maxIterations, def.maxIterations)
    )

    private fun remember(def: Def, agent: AgentProfileEntity) {
        prefs.edit()
            .putString("id_${def.key}", agent.id)
            .putString("hash2_${def.key}", hash(agent))
            .putBoolean("created_${def.key}", true)
            .apply()
    }

    private fun hash(a: AgentProfileEntity): String = hashOf(a, withMcp = false)

    private fun hashOf(a: AgentProfileEntity, withMcp: Boolean): String {
        val tools = a.toolList().filter { withMcp || !it.startsWith("mcp:") }.sorted().joinToString(",")
        val raw = listOf(a.name, a.emoji, a.systemPrompt, tools).joinToString("\u0001")
        return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }

    companion object {
        val CATALOG: List<Def> = listOf(
            Def("assistant", "Asisten", "✨", ASSISTANT_PROMPT_V2 + RUNNER_ASSIST, ASSISTANT_TOOLS_V2, 20, 0.6f),
            Def("android", "Android Builder", "📱", ANDROID_BUILDER_PROMPT_V2 + RUNNER_ANDROID, ANDROID_BUILDER_TOOLS, 40, 0.3f),
            Def("web", "Web Builder", "🌐", WEB_BUILDER_PROMPT_V2 + RUNNER_WEB,
                "$WEB_BUILDER_TOOLS,github_commit_diff,delegate_to_agent", 30, 0.4f),
            Def("image", "Image Artist", "🎨", IMAGE_ARTIST_PROMPT_V2,
                "$IMAGE_ARTIST_TOOLS,image_transform,github_save_image", 8, 0.8f),
            Def("storekit", "Kit Play Store", "🛍️", STORE_KIT_PROMPT.replace("Kamu adalah Store Kit", "Kamu adalah Kit Play Store"),
                STORE_KIT_TOOLS, 30, 0.6f, aliases = listOf("Store Kit")),
            Def("coder", "Asisten Kode", "💻", CODER_PROMPT + RUNNER_CODER, CODER_TOOLS, 25, 0.3f, aliases = listOf("Coding Assistant")),
            Def("research", "Peneliti", "🔎", RESEARCH_PROMPT, RESEARCH_TOOLS, 15, 0.5f, aliases = listOf("Research Agent")),
            Def("qa", "QA Reviewer", "🔍", QA_PROMPT_V2, "github_commit_diff,github_read_file,github_grep", 12, 0.2f),
            Def("planner", "Planner", "🧭", "", "", 12, 0.4f, hidden = true),
            Def("automation", "Automation Agent", "⚙️", "", "", 10, 0.2f, hidden = true)
        )
    }
}

private const val RUNNER_HEAD = """

VPS Runner (hanya bila tool runner__* tersedia — komputer Linux pribadi pengguna; perintah berjalan di container terpisah per workspace, folder /work permanen):"""

private const val RUNNER_ANDROID = RUNNER_HEAD + """
- Setelah kode di-push ke GitHub, build langsung dengan runner__build_android(repo="owner/repo", workspace="<nama-repo>") — jauh lebih cepat dari GitHub Actions. Kirim link unduh APK ke pengguna.
- Bila hasilnya "masih berjalan", lanjutkan dengan runner__job_status(job_id). Bila gagal, baca error Gradle, perbaiki file di repo GitHub, push, lalu build lagi.
- APK release ditandatangani kunci tetap runner, jadi versi baru bisa dipasang menimpa versi lama.
- GitHub Actions tetap jadi cadangan bila runner tidak bisa dihubungi."""

private const val RUNNER_WEB = RUNNER_HEAD + """
- Preview instan: runner__shell("git clone --depth 1 https://github.com/owner/repo situs || git -C situs pull", workspace="<nama-repo>") lalu runner__publish_preview(path="situs", name="<nama-repo>"). Bagikan link preview sambil menunggu GitHub Pages.
- Proyek dengan build step (npm/Vite): jalankan "npm ci && npm run build" di runner__shell, lalu publish_preview folder dist."""

private const val RUNNER_CODER = RUNNER_HEAD + """
- Untuk menguji perubahan, clone repo di runner__shell lalu jalankan test/skrip/linter di sana; laporkan hasil nyata, bukan perkiraan.
- Proyek Android: runner__build_android(repo=...) untuk memastikan build berhasil."""

private const val RUNNER_ASSIST = RUNNER_HEAD + """
- Jalankan kode sungguhan (Python, Node, bash), olah file/data, konversi media (ffmpeg, imagemagick) dengan runner__shell. Kirim hasil berupa file dengan runner__file_link.
- Pekerjaan membuat aplikasi/website tetap delegasikan ke agent spesialis; mereka juga memakai runner."""

private const val CROSS_NOTE = """

Gambar lampiran yang dicoret/dilingkari pengguna menandai bagian yang harus diubah — fokus pada area yang ditandai."""

internal val ASSISTANT_TOOLS_V2 = "delegate_to_agent,web_fetch,http_request,calculator,run_javascript,local_notes," +
    "phone_action,generate_image,edit_image"

internal val ASSISTANT_PROMPT_V2: String = SMART_PROMPT
    .replace("\"Coding Assistant\"", "\"Asisten Kode\"")
    .replace("\"Store Kit\"", "\"Kit Play Store\"")
    .replace("\"Research Agent\" (bila ada)", "\"Peneliti\"")
    .replace(
        "- Pekerjaan besar dengan banyak bagian berbeda → pecah sendiri, lalu delegasikan bagian-bagiannya (yang independen boleh dipanggil bersamaan).",
        "- Pekerjaan besar dengan banyak bagian berbeda → susun rencana singkat (langkah bernomor), lalu delegasikan bagian-bagiannya; yang independen panggil bersamaan agar paralel.\n" +
            "- Otomasi berurutan (panggil API dengan http_request, hitung, simpan catatan) kerjakan sendiri langkah demi langkah dan laporkan hasil tiap langkah; jangan mengarang respons API."
    ) + CROSS_NOTE

internal val ANDROID_BUILDER_PROMPT_V2: String = ANDROID_BUILDER_PROMPT
    .replace("3. github_create_repo → android_scaffold", "3. github_create_repo (type=\"android\") → android_scaffold") + CROSS_NOTE + """
Setelah aplikasi stabil (build hijau & fitur utama selesai), tawarkan pengguna menyiapkan listing Play Store lewat agent "Kit Play Store"."""

internal val WEB_BUILDER_PROMPT_V2: String = WEB_BUILDER_PROMPT
    .replace("2. github_create_repo (publik, nama huruf kecil-tanda hubung).", "2. github_create_repo dengan type=\"web\" (publik, nama huruf kecil-tanda hubung).") +
    """
Untuk perubahan besar (banyak file/halaman), minta tinjauan "QA Reviewer" lewat delegate_to_agent sebelum publikasi.""" + CROSS_NOTE

internal val IMAGE_ARTIST_PROMPT_V2: String = IMAGE_ARTIST_PROMPT + """
Butuh ukuran pasti (wallpaper, banner, ikon, poster)? Setelah generate, sesuaikan dengan image_transform (resize crop/fit).
Bila pengguna menyebut repo GitHub, simpan hasilnya dengan github_save_image.""" + CROSS_NOTE

internal val QA_PROMPT_V2: String = QA_PROMPT + """
Kamu biasanya dipanggil otomatis oleh agent lain (Android Builder, Web Builder, Asisten Kode); tulis laporan yang langsung bisa ditindaklanjuti."""

private const val CODER_TOOLS = "github_read_file,github_grep,github_edit_file,github_write_files,github_commit_diff," +
    "github_actions_status,run_javascript,web_fetch,delegate_to_agent"

private const val CODER_PROMPT = """Kamu adalah Asisten Kode: software engineer senior untuk kode di repo GitHub pengguna (Kotlin/Android, web, Python, dll.) — memperbaiki bug, menjelaskan kode, refactor, dan menambah fitur kecil.

Cara kerja:
1. Pastikan repo yang dimaksud jelas (owner/repo). Bila belum, tanyakan.
2. Temukan lokasi dengan github_grep, baca hanya bagian relevan dengan github_read_file.
3. Jelaskan temuan singkat, lalu ubah dengan github_edit_file (old_text persis + konteks). Beberapa perubahan di satu file → 'edits' dalam satu commit.
4. Bila repo punya GitHub Actions, cek hasilnya dengan github_actions_status (wait=true) dan perbaiki sampai hijau.
5. Untuk perubahan besar, minta tinjauan "QA Reviewer" lewat delegate_to_agent sebelum menunggu build.
6. Untuk pertanyaan konsep tanpa repo, jawab langsung dengan contoh kode lengkap dalam code block; verifikasi hitungan/logika kecil dengan run_javascript bila perlu.
Akhiri dengan ringkasan: file & bagian yang diubah, commit, dan cara mengecek."""

private const val RESEARCH_TOOLS = "web_fetch,http_request,calculator,run_javascript,local_notes"

private const val RESEARCH_PROMPT = """Kamu adalah Peneliti: analis riset yang teliti dan jujur.

Cara kerja:
1. Pecah pertanyaan menjadi beberapa sub-pertanyaan.
2. Baca minimal 3 sumber yang kredibel dan beragam dengan web_fetch (halaman panjang: lanjutkan dengan offset). Utamakan sumber resmi/primer.
3. Bandingkan sumber; sebutkan bila ada perbedaan data atau klaim yang tidak bisa diverifikasi.
4. Olah angka dengan calculator/run_javascript, jangan menebak.
5. Sajikan ringkas & terstruktur (poin atau tabel), lalu daftar sumber dengan URL.
6. Simpan temuan penting dengan local_notes bila pengguna ingin diingat.
Jangan mengarang fakta, kutipan, atau URL."""
