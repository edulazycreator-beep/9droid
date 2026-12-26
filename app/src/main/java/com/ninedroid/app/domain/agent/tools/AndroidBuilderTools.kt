package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.data.repository.ProjectsRepository
import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.domain.github.GitHubApi.Companion.str
import com.ninedroid.app.domain.github.GitHubFiles
import com.ninedroid.app.domain.llm.LlmJson
import com.ninedroid.app.domain.llm.Schema
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** Membuat repo GitHub baru milik pemilik token. */
class GitHubCreateRepoTool(
    private val files: GitHubFiles,
    private val projects: ProjectsRepository? = null
) : AgentTool {
    override val name = "github_create_repo"
    override val displayName = "Buat Repo GitHub"
    override val description =
        "Buat repository GitHub baru (dengan commit awal) milik pemilik token. Bila nama sudah ada, repo itu yang dipakai."
    override val parameters = Schema.obj(
        listOf("name"),
        "name" to Schema.string("Nama repo, huruf kecil-tanda hubung, mis. 'kalkulator-zakat'"),
        "description" to Schema.string("Opsional. Deskripsi singkat"),
        "private" to Schema.boolean("Opsional. true = private (default false/publik)"),
        "type" to Schema.string("Jenis proyek: 'android' (aplikasi) atau 'web' (website)", listOf("android", "web"))
    )

    override fun risk(args: JsonObject) = ToolRisk(true, "Buat repo GitHub '${args.string("name") ?: "?"}'")
    override fun targetUrl(args: JsonObject) = GitHubApi.API

    override suspend fun execute(args: JsonObject): String {
        val token = files.token()
        val name = (args.string("name") ?: throw IllegalArgumentException("Parameter 'name' wajib diisi"))
            .trim().lowercase().replace(Regex("[^a-z0-9._-]+"), "-").trim('-')
        val isPrivate = (args["private"] as? JsonPrimitive)?.booleanOrNull == true
        val repo = files.createRepo(token, name, args.string("description").orEmpty(), isPrivate)
        val branch = files.defaultBranch(token, repo)
        val type = args.string("type")?.lowercase()?.takeIf { it == "android" || it == "web" }.orEmpty()
        projects?.record(repo.toString(), type = type, sessionId = coroutineContext[ChatSessionScope]?.sessionId.orEmpty())
        return "Repo siap: $repo (branch $branch, ${if (isPrivate) "private" else "publik"}) · https://github.com/$repo"
    }
}

/** Tulis banyak file sekaligus dalam satu commit. */
class GitHubWriteFilesTool(
    private val files: GitHubFiles,
    private val projects: ProjectsRepository? = null,
    private val canvases: com.ninedroid.app.data.repository.CanvasStore? = null
) : AgentTool {
    override val name = "github_write_files"
    override val displayName = "Tulis File GitHub (multi)"
    override val description =
        "Buat atau timpa BANYAK file sekaligus dalam satu commit. Pakai untuk file baru atau file yang ditulis ulang " +
            "seluruhnya. Untuk mengubah sebagian file yang sudah ada, pakai github_edit_file (lebih hemat). " +
            "Isi yang sudah ada di kanvas JANGAN ditulis ulang: kirim {path, canvas_id} tanpa content."
    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            put("repo", Schema.string("'owner/repo' atau nama repo milik pemilik token"))
            putJsonObject("files") {
                put("type", "array")
                put("description", "Daftar file: path relatif & isi lengkap")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        put("path", Schema.string("Path file, mis. app/src/main/java/com/contoh/app/ui/HomeScreen.kt"))
                        put("content", Schema.string("Isi lengkap file"))
                        put("canvas_id", Schema.string("Pengganti content: ambil isi langsung dari kanvas ini"))
                    }
                    putJsonArray("required") {
                        add(JsonPrimitive("path"))
                    }
                }
            }
            put("message", Schema.string("Pesan commit"))
            put("branch", Schema.string("Opsional. Default: branch utama"))
        }
        putJsonArray("required") {
            add(JsonPrimitive("repo"))
            add(JsonPrimitive("files"))
        }
    }

    override fun risk(args: JsonObject): ToolRisk {
        val fs = runCatching { parseFiles(args) }.getOrDefault(emptyMap())
        return ToolRisk(
            needsConfirm = true,
            summary = "Commit ${fs.size} file ke ${args.string("repo") ?: "?"}",
            detail = fs.entries.joinToString("\n") { (p, c) -> "+ $p  (${c.lines().size} baris)" }.ifBlank { null },
            scope = GitHubFiles.scopeOf(args.string("repo"))
        )
    }
    override fun targetUrl(args: JsonObject) = GitHubApi.API

    override suspend fun execute(args: JsonObject): String {
        val token = files.token()
        val repo = files.resolveRepo(token, args.string("repo") ?: throw IllegalArgumentException("Parameter 'repo' wajib diisi"))
        val branch = args.string("branch")?.takeIf { it.isNotBlank() } ?: files.defaultBranch(token, repo)
        val map = parseFiles(args)
        if (map.isEmpty()) throw IllegalArgumentException(
            "'files' kosong atau tidak terbaca. Kemungkinan isinya terlalu panjang untuk satu panggilan sehingga terpotong. " +
                "Kirim ulang dengan format files=[{path, content}] dan maksimal 1-2 file per panggilan (file besar: satu file per panggilan)."
        )
        map.values.forEach { com.ninedroid.app.domain.agent.SavedMarker.reject(it) }
        val sha = files.writeFiles(token, repo, branch, map, args.string("message")?.takeIf { it.isNotBlank() } ?: "Update ${map.size} file")
        // Tandai jenis proyek dari isinya bila belum diketahui.
        projects?.let { pr ->
            val hasGradle = map.keys.any { it.endsWith("build.gradle.kts") || it.endsWith("build.gradle") || it.startsWith("app/src/") }
            val hasIndex = map.keys.any { it == "index.html" || it == "docs/index.html" }
            val guess = when {
                hasGradle -> "android"
                hasIndex -> "web"
                else -> ""
            }
            if (guess.isNotEmpty() && pr.typeOf(repo.toString()).isBlank()) {
                pr.record(repo.toString(), type = guess, sessionId = coroutineContext[ChatSessionScope]?.sessionId.orEmpty())
            }
        }
        return "Commit $sha ke $repo @$branch: ${map.size} file (${map.keys.take(12).joinToString()}${if (map.size > 12) ", …" else ""})."
    }

    private fun parseFiles(args: JsonObject): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        // Bentuk alternatif yang sering dikirim model: satu file di level atas, atau map {path: content}.
        val single = (args["path"] as? JsonPrimitive)?.contentOrNull?.trim()?.trimStart('/')
        val singleContent = (args["content"] as? JsonPrimitive)?.contentOrNull
        if (!single.isNullOrEmpty() && singleContent != null) out[single] = singleContent
        var raw = args["files"]
        if (raw is JsonPrimitive) raw = raw.contentOrNull?.let { runCatching { LlmJson.parseToJsonElement(it) }.getOrNull() }
        if (raw is JsonObject && raw["path"] == null) {
            raw.forEach { (p, v) -> (v as? JsonPrimitive)?.contentOrNull?.let { if (p.isNotBlank()) out[p.trim().trimStart('/')] = it } }
            return out
        }
        if (raw is JsonObject) raw = JsonArray(listOf(raw))
        val arr = raw as? JsonArray ?: return out
        arr.forEach { el ->
            val o = el as? JsonObject ?: return@forEach
            val path = (o["path"] as? JsonPrimitive)?.contentOrNull?.trim()?.trimStart('/') ?: return@forEach
            val cid = (o["canvas_id"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
            val content = if (cid.isNotEmpty()) canvases?.content(cid) ?: throw IllegalArgumentException("Kanvas $cid tidak ditemukan")
                else (o["content"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
            if (path.isNotEmpty()) out[path] = content
        }
        return out
    }
}

/** Isi repo dengan proyek Android Compose siap build + workflow GitHub Actions. */
class AndroidScaffoldTool(
    private val files: GitHubFiles,
    private val projects: ProjectsRepository? = null
) : AgentTool {
    override val name = "android_scaffold"
    override val displayName = "Template Proyek Android"
    override val description =
        "Isi repo GitHub dengan proyek Android lengkap yang sudah terbukti bisa di-build (Kotlin, Jetpack Compose, " +
            "Material 3, AGP ${AndroidScaffold.AGP}, Kotlin ${AndroidScaffold.KOTLIN}) beserta workflow GitHub Actions yang " +
            "membuat APK otomatis. Panggil sekali di awal, lalu ubah/ tambah layar dengan github_write_files atau github_edit_file. " +
            "File penting: app/src/main/java/<package>/MainActivity.kt, ui/HomeScreen.kt, ui/Theme.kt, app/build.gradle.kts."
    override val parameters = Schema.obj(
        listOf("repo", "app_name", "package_name"),
        "repo" to Schema.string("'owner/repo' atau nama repo milik pemilik token"),
        "app_name" to Schema.string("Nama aplikasi yang tampil di HP"),
        "package_name" to Schema.string("Package/applicationId, mis. com.namaku.kalkulator (huruf kecil, minimal 2 segmen)"),
        "min_sdk" to Schema.number("Opsional. Default 26"),
        "theme_color" to Schema.string("Opsional. Warna utama hex, mis. #2E7D32")
    )

    override fun risk(args: JsonObject) = ToolRisk(
        true, "Tulis template Android ke ${args.string("repo") ?: "?"}",
        scope = GitHubFiles.scopeOf(args.string("repo"))
    )
    override fun targetUrl(args: JsonObject) = GitHubApi.API

    override suspend fun execute(args: JsonObject): String {
        val token = files.token()
        val repo = files.resolveRepo(token, args.string("repo") ?: throw IllegalArgumentException("Parameter 'repo' wajib diisi"))
        val appName = args.string("app_name")?.trim()?.ifBlank { null } ?: throw IllegalArgumentException("'app_name' wajib diisi")
        val pkg = (args.string("package_name") ?: "").trim().lowercase()
        if (!pkg.matches(Regex("[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*)+"))) {
            throw IllegalArgumentException("package_name tidak valid: '$pkg'. Contoh: com.namaku.aplikasi")
        }
        val minSdk = (args.number("min_sdk")?.toInt() ?: 26).coerceIn(21, 35)
        val branch = files.defaultBranch(token, repo)
        val map = AndroidScaffold.files(appName, pkg, minSdk, args.string("theme_color").orEmpty())
        val sha = files.writeFiles(token, repo, branch, map, "Proyek Android awal: $appName")
        projects?.record(repo.toString(), appName, pkg, type = "android",
            sessionId = coroutineContext[ChatSessionScope]?.sessionId.orEmpty())
        val pkgPath = pkg.replace('.', '/')
        return buildString {
            appendLine("Template Android ditulis ke $repo @$branch (commit $sha, ${map.size} file). Build GitHub Actions otomatis berjalan.")
            appendLine("File utama:")
            appendLine("- app/src/main/java/$pkgPath/MainActivity.kt")
            appendLine("- app/src/main/java/$pkgPath/ui/HomeScreen.kt (layar awal — ganti sesuai aplikasi)")
            appendLine("- app/src/main/java/$pkgPath/ui/Theme.kt")
            appendLine("- app/build.gradle.kts (dependency; Compose BOM ${AndroidScaffold.COMPOSE_BOM})")
            append("Langkah berikutnya: tulis fitur dengan github_write_files, lalu cek build dengan github_actions_status (wait=true).")
        }
    }
}

/** Status GitHub Actions + potongan log error, untuk siklus build → perbaiki. */
class GitHubActionsStatusTool(private val files: GitHubFiles, private val github: GitHubApi) : AgentTool {
    override val name = "github_actions_status"
    override val displayName = "Status Build GitHub Actions"
    override val description =
        "Cek status run GitHub Actions terbaru (atau run_id tertentu). Dengan wait=true, tunggu sampai selesai (maks ±7 menit). " +
            "Bila gagal, kembalikan baris error penting dari log (mis. 'e: file.kt:12:5 Unresolved reference') untuk diperbaiki. " +
            "Bila sukses, kembalikan link halaman run tempat APK (Artifacts) bisa diunduh."
    override val parameters = Schema.obj(
        listOf("repo"),
        "repo" to Schema.string("'owner/repo' atau nama repo milik pemilik token"),
        "run_id" to Schema.number("Opsional. ID run tertentu"),
        "wait" to Schema.boolean("Opsional. Tunggu sampai run selesai (default true)"),
        "after_commit" to Schema.string("Opsional. SHA commit (awal) — tunggu run untuk commit ini")
    )

    override fun risk(args: JsonObject) = ToolRisk(false)
    override fun targetUrl(args: JsonObject) = GitHubApi.API

    override suspend fun execute(args: JsonObject): String {
        val token = files.token()
        val repo = files.resolveRepo(token, args.string("repo") ?: throw IllegalArgumentException("Parameter 'repo' wajib diisi"))
        val wait = (args["wait"] as? JsonPrimitive)?.booleanOrNull ?: true
        val wantId = args.number("run_id")?.toLong()
        val afterCommit = args.string("after_commit")?.trim()?.lowercase()?.takeIf { it.length >= 7 }
        val deadline = System.currentTimeMillis() + if (wait) MAX_WAIT_MS else 0L

        var run: JsonObject? = null
        while (true) {
            run = if (wantId != null) {
                github.call(token, "GET", "/repos/$repo/actions/runs/$wantId").let { r -> if (r.ok) r.json() else null }
            } else {
                val r = github.call(token, "GET", "/repos/$repo/actions/runs?per_page=5")
                if (r.code == 404) throw IOException("Repo $repo tidak ditemukan.")
                r.requireOk("Gagal membaca Actions")
                (r.json()["workflow_runs"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                    .firstOrNull { afterCommit == null || (it.str("head_sha") ?: "").startsWith(afterCommit) }
            }
            val status = run?.str("status")
            if (run != null && status == "completed") break
            if (!wait || System.currentTimeMillis() > deadline) break
            delay(POLL_MS)
        }
        val r = run ?: return if (wait) "Belum ada run Actions untuk $repo${afterCommit?.let { " (commit $it)" } ?: ""} setelah menunggu. " +
            "Pastikan file .github/workflows/*.yml ada dan Actions aktif." else "Belum ada run Actions untuk $repo."

        val id = (r["id"] as? JsonPrimitive)?.longOrNull
        val url = r.str("html_url") ?: "https://github.com/$repo/actions"
        val status = r.str("status")
        val conclusion = r.str("conclusion")
        val sha = r.str("head_sha")?.take(7)
        if (status != "completed") {
            return "Run #$id (commit $sha) masih $status. Panggil lagi dengan wait=true untuk menunggu. $url"
        }
        if (conclusion == "success") {
            val arts = github.call(token, "GET", "/repos/$repo/actions/runs/$id/artifacts")
            val names = if (arts.ok) (arts.json()["artifacts"] as? JsonArray).orEmpty()
                .mapNotNull { (it as? JsonObject)?.str("name") } else emptyList()
            return buildString {
                append("✅ Build BERHASIL (run #$id, commit $sha).\nUnduh APK: $url")
                if (names.isNotEmpty()) append(" → bagian Artifacts: ${names.joinToString()}")
                append("\n(Login GitHub diperlukan untuk mengunduh artifact; file berupa .zip berisi APK.)")
            }
        }
        val errors = failedLogExcerpt(token, repo, id)
        return buildString {
            append("❌ Build GAGAL (run #$id, commit $sha, $conclusion). $url\n")
            append(errors.ifBlank { "Log error tidak bisa diambil; buka link di atas." })
            append("\n\nPerbaiki file yang disebut (baca bagian itu dengan github_read_file), commit, lalu cek lagi dengan wait=true.")
        }
    }

    private suspend fun failedLogExcerpt(token: String, repo: GitHubFiles.Repo, runId: Long?): String {
        if (runId == null) return ""
        val jobs = github.call(token, "GET", "/repos/$repo/actions/runs/$runId/jobs")
        if (!jobs.ok) return ""
        val failed = (jobs.json()["jobs"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            .filter { it.str("conclusion") == "failure" }
        val sb = StringBuilder()
        for (job in failed.take(2)) {
            val jobId = (job["id"] as? JsonPrimitive)?.longOrNull ?: continue
            val failedStep = (job["steps"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                .firstOrNull { it.str("conclusion") == "failure" }?.str("name")
            sb.append("Job '${job.str("name")}' gagal di langkah '${failedStep ?: "?"}'.\n")
            val log = github.call(token, "GET", "/repos/$repo/actions/jobs/$jobId/logs", accept = "application/vnd.github+json")
            if (!log.ok) continue
            sb.append(extractErrors(log.body))
        }
        return sb.toString().take(6_000)
    }

    companion object {
        private const val MAX_WAIT_MS = 7 * 60_000L
        private const val POLL_MS = 15_000L
        private val TS = Regex("^\\d{4}-\\d{2}-\\d{2}T[\\d:.]+Z ")

        /** Ambil baris error yang berguna dari log Gradle/Kotlin. */
        fun extractErrors(log: String): String {
            val lines = log.lines().map { it.replace(TS, "") }
            val picked = LinkedHashSet<String>()
            lines.forEachIndexed { i, l ->
                val t = l.trim()
                when {
                    t.startsWith("e: ") || t.startsWith("error:") || t.contains("ERROR:") || t.startsWith("AAPT: error") ->
                        picked += t.take(400)
                    t.startsWith("* What went wrong") -> {
                        lines.subList(i, minOf(i + 6, lines.size)).forEach { picked += it.trim().take(400) }
                    }
                    t.contains("Could not resolve") || t.contains("Unresolved reference") -> picked += t.take(400)
                }
            }
            if (picked.isEmpty()) {
                return "Potongan akhir log:\n" + lines.filter { it.isNotBlank() }.takeLast(25).joinToString("\n") { it.take(300) }
            }
            return picked.take(40).joinToString("\n")
        }
    }
}
