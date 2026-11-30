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

    fun invalidate(repo: Repo, path: String) {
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
    }
}
