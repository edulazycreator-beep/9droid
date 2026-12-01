package com.ninedroid.app.domain.github

import com.ninedroid.app.domain.github.GitHubApi.Companion.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.net.URLEncoder
import java.util.Base64

/**
 * Operasi file GitHub yang dipakai bersama oleh tool baca / cari / edit,
 * termasuk cache isi file supaya baca bertahap tidak mengunduh ulang.
 */
class GitHubFiles(private val github: GitHubApi) {

    data class Repo(val owner: String, val name: String) {
        override fun toString() = "$owner/$name"
    }

    data class FileContent(val text: String, val sha: String)

    data class TreeEntry(val path: String, val size: Long)

    private data class CacheKey(val repo: Repo, val path: String, val ref: String)
    private data class CacheEntry(val lines: List<String>, val at: Long)

    private val cache = object : LinkedHashMap<CacheKey, CacheEntry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, CacheEntry>?): Boolean = size > 40
    }
    private val loginCache = HashMap<String, String>()

    suspend fun token(): String = github.requireToken()

    /** Terima "repo", "owner/repo", atau URL GitHub. */
    suspend fun resolveRepo(token: String, input: String): Repo {
        val cleaned = input.trim()
            .removePrefix("https://").removePrefix("http://")
            .removePrefix("www.").removePrefix("github.com/")
            .removeSuffix("/").removeSuffix(".git")
        val parts = cleaned.split('/').filter { it.isNotBlank() }
        return if (parts.size >= 2) Repo(parts[0], parts[1])
        else Repo(synchronized(loginCache) { loginCache[token] } ?: github.login(token).also { l ->
            synchronized(loginCache) { loginCache[token] = l }
        }, cleaned)
    }

    suspend fun defaultBranch(token: String, repo: Repo): String {
        val r = github.call(token, "GET", "/repos/$repo")
        if (r.code == 404) throw IOException("Repo $repo tidak ditemukan atau token tidak punya akses.")
        r.requireOk("Gagal membaca repo")
        return r.json().str("default_branch") ?: "main"
    }

    /** Isi file sebagai baris (dengan cache 5 menit). */
    suspend fun lines(token: String, repo: Repo, path: String, ref: String): List<String> {
        val key = CacheKey(repo, path, ref)
        val now = System.currentTimeMillis()
        synchronized(cache) { cache[key]?.takeIf { now - it.at < CACHE_MS }?.let { return it.lines } }
        val r = github.call(token, "GET", contentsPath(repo, path, ref), accept = "application/vnd.github.raw+json")
        when (r.code) {
            404 -> throw IOException("File $path tidak ditemukan di $repo${if (ref.isNotBlank()) " @$ref" else ""}.")
            401 -> throw IOException("Token GitHub ditolak (401).")
        }
        r.requireOk("Gagal membaca file")
        if (r.body.trimStart().startsWith("[") && r.body.contains("\"type\"")) {
            throw IOException("$path adalah folder, bukan file.")
        }
        val lines = r.body.replace("\r\n", "\n").split('\n')
        synchronized(cache) { cache[key] = CacheEntry(lines, now) }
        return lines
    }

    /** Isi file + SHA (untuk diedit). null bila file belum ada. */
    suspend fun getForEdit(token: String, repo: Repo, path: String, branch: String): FileContent? {
        val r = github.call(token, "GET", contentsPath(repo, path, branch))
        if (r.code == 404) return null
        r.requireOk("Gagal membaca file")
        val json = r.json()
        val sha = json.str("sha") ?: throw IOException("$path adalah folder, bukan file.")
        val size = (json["size"] as? JsonPrimitive)?.longOrNull ?: 0L
        val encoded = json.str("content")
        val text = if (!encoded.isNullOrBlank()) {
            String(Base64.getMimeDecoder().decode(encoded), Charsets.UTF_8)
        } else if (size > 0) {
            // File > 1 MB: content tidak disertakan, ambil versi raw.
            val raw = github.call(token, "GET", contentsPath(repo, path, branch), accept = "application/vnd.github.raw+json")
            raw.requireOk("Gagal membaca file besar")
            raw.body
        } else ""
        return FileContent(text, sha)
    }

    /** Tulis file (buat baru bila [sha] null) sebagai satu commit. Mengembalikan SHA commit. */
    suspend fun put(token: String, repo: Repo, path: String, branch: String, text: String, sha: String?, message: String): String {
        val body = buildJsonObject {
            put("message", message)
            put("content", Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8)))
            put("branch", branch)
            if (sha != null) put("sha", sha)
        }
        val r = github.call(token, "PUT", contentsPath(repo, path, ""), body.toString())
        when (r.code) {
            409 -> throw IOException("File berubah di GitHub sejak dibaca (konflik). Baca ulang lalu edit lagi.")
            403, 404 -> throw IOException("Tidak bisa menulis ke $repo (HTTP ${r.code}). Pastikan token punya izin 'Contents: Read and write'.")
        }
        r.requireOk("Gagal menyimpan file")
        invalidate(repo, path)
        val commit = r.json()["commit"] as? JsonObject
        return commit?.str("sha")?.take(7) ?: "?"
    }

    /**
     * Tulis banyak file sekaligus sebagai SATU commit (Git Data API).
     * Mengembalikan SHA commit pendek.
     */
    suspend fun writeFiles(
        token: String,
        repo: Repo,
        branch: String,
        files: Map<String, String>,
        message: String,
        binary: Map<String, ByteArray> = emptyMap()
    ): String {
        require(files.isNotEmpty() || binary.isNotEmpty()) { "Tidak ada file untuk ditulis" }
        val ref = github.call(token, "GET", "/repos/$repo/git/ref/heads/${enc(branch)}")
        if (ref.code == 404 || ref.code == 409) {
            if (binary.isNotEmpty()) throw IOException("Repo $repo masih kosong; buat commit awal dulu (mis. android_scaffold).")
            // Repo kosong / branch belum ada: tulis satu per satu lewat Contents API.
            var last = "?"
            files.forEach { (path, text) -> last = put(token, repo, path, branch, text, getForEdit(token, repo, path, branch)?.sha, message) }
            return last
        }
        ref.requireOk("Gagal membaca branch $branch")
        val headSha = (ref.json()["object"] as? JsonObject)?.str("sha") ?: throw IOException("SHA branch tidak ditemukan")
        val commit = github.call(token, "GET", "/repos/$repo/git/commits/$headSha")
        commit.requireOk("Gagal membaca commit")
        val baseTree = (commit.json()["tree"] as? JsonObject)?.str("sha") ?: throw IOException("Tree tidak ditemukan")

        // File biner (PNG, dll.) diunggah sebagai blob base64 lebih dulu.
        val binaryEntries = binary.map { (path, bytes) ->
            val blob = github.call(token, "POST", "/repos/$repo/git/blobs", buildJsonObject {
                put("content", Base64.getEncoder().encodeToString(bytes))
                put("encoding", "base64")
            }.toString())
            blob.requireOk("Gagal mengunggah $path")
            val sha = blob.json().str("sha") ?: throw IOException("Blob tanpa SHA")
            buildJsonObject {
                put("path", path.trim().trimStart('/'))
                put("mode", "100644")
                put("type", "blob")
                put("sha", sha)
            }
        }
        val textEntries = files.map { (path, text) ->
            buildJsonObject {
                put("path", path.trim().trimStart('/'))
                put("mode", if (path.endsWith("gradlew") || path.endsWith(".sh")) "100755" else "100644")
                put("type", "blob")
                put("content", text)
            }
        }
        val treeBody = buildJsonObject {
            put("base_tree", baseTree)
            put("tree", kotlinx.serialization.json.JsonArray(textEntries + binaryEntries))
        }
        val tree = github.call(token, "POST", "/repos/$repo/git/trees", treeBody.toString())
        if (tree.code == 403 || tree.code == 404) {
            throw IOException("Tidak bisa menulis ke $repo (HTTP ${tree.code}). Token butuh izin 'Contents: Read and write'" +
                if (files.keys.any { it.startsWith(".github/workflows") }) " dan 'Workflows: Read and write'." else ".")
        }
        tree.requireOk("Gagal membuat tree")
        val treeSha = tree.json().str("sha") ?: throw IOException("Tree tanpa SHA")
        val newCommit = github.call(token, "POST", "/repos/$repo/git/commits", buildJsonObject {
            put("message", message)
            put("tree", treeSha)
            put("parents", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(headSha))))
        }.toString())
        newCommit.requireOk("Gagal membuat commit")
        val newSha = newCommit.json().str("sha") ?: throw IOException("Commit tanpa SHA")
        val update = github.call(token, "PATCH", "/repos/$repo/git/refs/heads/${enc(branch)}", buildJsonObject {
            put("sha", newSha)
        }.toString())
        if (update.code == 422 && files.keys.any { it.startsWith(".github/workflows") }) {
            throw IOException("GitHub menolak mengubah file workflow. Beri token izin 'Workflows: Read and write'.")
        }
        update.requireOk("Gagal memperbarui branch")
        (files.keys + binary.keys).forEach { invalidate(repo, it.trim().trimStart('/')) }
        return newSha.take(7)
    }

    /** Tebak jenis proyek dari isi root repo: "android", "web", atau "" bila belum jelas. */
    suspend fun detectType(token: String, repo: Repo): String {
        val r = github.call(token, "GET", "/repos/$repo/contents")
        if (!r.ok) return ""
        val names = runCatching {
            (com.ninedroid.app.domain.llm.LlmJson.parseToJsonElement(r.body) as kotlinx.serialization.json.JsonArray)
                .mapNotNull { (it as? JsonObject)?.str("name")?.lowercase() }
        }.getOrDefault(emptyList())
        return when {
            names.any { it in setOf("settings.gradle", "settings.gradle.kts", "build.gradle", "build.gradle.kts", "gradlew") } -> "android"
            "app" in names && names.any { it.endsWith(".gradle.kts") || it.endsWith(".gradle") } -> "android"
            names.any { it in setOf("index.html", "index.htm") } -> "web"
            "docs" in names -> "web"
            else -> ""
        }
    }

    /** Buat repo baru milik pemilik token (dengan commit awal). */
    suspend fun createRepo(token: String, name: String, description: String, isPrivate: Boolean): Repo {
        val body = buildJsonObject {
            put("name", name)
            put("description", description)
            put("private", isPrivate)
            put("auto_init", true)
        }
        val r = github.call(token, "POST", "/user/repos", body.toString())
        if (r.code == 422 && r.body.contains("already exists", true)) {
            return resolveRepo(token, name)
        }
        if (r.code == 403 || r.code == 404) {
            throw IOException("Tidak bisa membuat repo (HTTP ${r.code}). Beri token izin 'Administration: Read and write' " +
                "untuk semua repo, atau buat repo '$name' manual lalu lanjutkan.")
        }
        r.requireOk("Gagal membuat repo")
        val full = r.json().str("full_name") ?: throw IOException("Respons tanpa full_name")
        val (o, n) = full.split('/', limit = 2)
        return Repo(o, n)
    }

    private val rulesCache = HashMap<Repo, Pair<String?, Long>>()

    /** Isi AGENTS.md / CLAUDE.md di repo (dicache 10 menit), atau null bila tidak ada. */
    suspend fun projectRules(token: String, repo: Repo): String? {
        val now = System.currentTimeMillis()
        synchronized(rulesCache) { rulesCache[repo]?.takeIf { now - it.second < 10 * 60_000L }?.let { return it.first } }
        var found: String? = null
        for (name in listOf("AGENTS.md", "CLAUDE.md", ".github/AGENTS.md")) {
            val text = runCatching { lines(token, repo, name, "").joinToString("\n") }.getOrNull()
            if (!text.isNullOrBlank()) {
                found = "($name)\n" + text.trim().take(4_000)
                break
            }
        }
        synchronized(rulesCache) { rulesCache[repo] = found to now }
        return found
    }

    fun invalidate(repo: Repo, path: String) {
        if (path.endsWith("AGENTS.md") || path.endsWith("CLAUDE.md")) synchronized(rulesCache) { rulesCache.remove(repo) }
        synchronized(cache) { cache.keys.removeAll { it.repo == repo && it.path == path } }
    }

    /** Daftar file (blob) di repo, rekursif. */
    suspend fun tree(token: String, repo: Repo, ref: String): Pair<List<TreeEntry>, Boolean> {
        val r = github.call(token, "GET", "/repos/$repo/git/trees/${enc(ref)}?recursive=1")
        if (r.code == 404) throw IOException("Branch/ref '$ref' tidak ditemukan di $repo.")
        r.requireOk("Gagal membaca daftar file")
        val json = r.json()
        val truncated = (json["truncated"] as? JsonPrimitive)?.contentOrNull == "true"
        val entries = (json["tree"] as? JsonArray).orEmpty().mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            if (o.str("type") != "blob") return@mapNotNull null
            TreeEntry(o.str("path") ?: return@mapNotNull null, (o["size"] as? JsonPrimitive)?.longOrNull ?: 0L)
        }
        return entries to truncated
    }

    private fun contentsPath(repo: Repo, path: String, ref: String): String {
        val encodedPath = path.trim().trimStart('/').split('/').joinToString("/") { enc(it) }
        val query = if (ref.isNotBlank()) "?ref=" + enc(ref) else ""
        return "/repos/$repo/contents/$encodedPath$query"
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    companion object {
        private const val CACHE_MS = 5 * 60_000L

        /** Cakupan izin "selalu izinkan" untuk sebuah repo (berdasarkan nama repo). */
        fun scopeOf(repoArg: String?): String? {
            val cleaned = repoArg?.trim()
                ?.removePrefix("https://")?.removePrefix("http://")?.removePrefix("www.")?.removePrefix("github.com/")
                ?.removeSuffix("/")?.removeSuffix(".git")
                ?.takeIf { it.isNotBlank() } ?: return null
            return "github:" + cleaned.substringAfterLast('/').lowercase()
        }

        /** Diff sederhana (-/+) untuk dialog konfirmasi. */
        fun diffPreview(edits: List<Pair<String, String>>, maxLines: Int = 80): String {
            val out = mutableListOf<String>()
            edits.forEachIndexed { i, (old, new) ->
                if (edits.size > 1) out += "@@ edit ${i + 1}"
                if (old.isNotEmpty()) old.replace("\r\n", "\n").split('\n').forEach { out += "- $it" }
                new.replace("\r\n", "\n").split('\n').forEach { out += "+ $it" }
            }
            return if (out.size <= maxLines) out.joinToString("\n")
            else out.take(maxLines).joinToString("\n") + "\n… ${out.size - maxLines} baris lagi"
        }
    }
}
