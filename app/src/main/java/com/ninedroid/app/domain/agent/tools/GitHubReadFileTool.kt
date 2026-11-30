package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.domain.llm.Schema
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.net.URLEncoder

/**
 * Membaca file GitHub per rentang baris, supaya file besar bisa dibaca bertahap
 * tanpa terpotong batas hasil tool. Token diambil dari server MCP GitHub.
 */
class GitHubReadFileTool(private val github: GitHubApi) : AgentTool {

    override val name = NAME
    override val displayName = "Baca File GitHub (per bagian)"
    override val description =
        "Baca isi file di repo GitHub per rentang baris, lengkap dengan nomor baris dan jumlah total baris. " +
            "Pakai untuk file besar: baca baris 1–400, lalu lanjutkan dari baris berikutnya sampai selesai. " +
            "Lebih andal daripada get_file_contents untuk file panjang."

    override val parameters = Schema.obj(
        listOf("repo", "path"),
        "repo" to Schema.string("'owner/repo', URL GitHub, atau nama repo milik pemilik token"),
        "path" to Schema.string("Path file di repo, mis. app/src/main/MainActivity.kt"),
        "ref" to Schema.string("Opsional. Branch, tag, atau SHA. Default: branch utama."),
        "start_line" to Schema.number("Baris awal (mulai 1). Default 1."),
        "end_line" to Schema.number("Baris akhir (inklusif). Default start_line + 399.")
    )

    override fun risk(args: JsonObject): ToolRisk = ToolRisk(false)

    override fun targetUrl(args: JsonObject): String = GitHubApi.API

    private data class CacheKey(val owner: String, val repo: String, val path: String, val ref: String)
    private data class CacheEntry(val lines: List<String>, val at: Long)

    private val cache = object : LinkedHashMap<CacheKey, CacheEntry>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, CacheEntry>?): Boolean = size > 8
    }

    override suspend fun execute(args: JsonObject): String {
        val token = github.requireToken()
        val (ownerArg, repo) = GitHubPagesTool.parseRepo(
            args.string("repo") ?: throw IllegalArgumentException("Parameter 'repo' wajib diisi"),
            null
        )
        val owner = ownerArg ?: github.login(token)
        val path = (args.string("path") ?: throw IllegalArgumentException("Parameter 'path' wajib diisi"))
            .trim().trimStart('/')
        val ref = args.string("ref")?.trim().orEmpty()
        val key = CacheKey(owner, repo, path, ref)

        val now = System.currentTimeMillis()
        val lines = synchronized(cache) { cache[key]?.takeIf { now - it.at < CACHE_MS }?.lines }
            ?: fetch(token, owner, repo, path, ref).also { fetched ->
                synchronized(cache) { cache[key] = CacheEntry(fetched, now) }
            }

        val total = lines.size
        if (total == 0) return "$owner/$repo/$path kosong."
        val start = (args.number("start_line")?.toInt() ?: 1).coerceIn(1, total)
        val requestedEnd = args.number("end_line")?.toInt() ?: (start + DEFAULT_SPAN - 1)
        var end = requestedEnd.coerceIn(start, total)

        // Pastikan potongan muat di batas hasil tool.
        val budget = ToolLimits.maxOutput - 600
        var size = 0
        for (i in start - 1 until end) {
            size += lines[i].length + 8
            if (size > budget) {
                end = i.coerceAtLeast(start)
                break
            }
        }
        val width = end.toString().length
        return buildString {
            appendLine("$owner/$repo/$path${if (ref.isNotBlank()) " @$ref" else ""} — baris $start–$end dari $total")
            appendLine()
            for (i in start - 1 until end) {
                append(((i + 1).toString()).padStart(width)).append(" | ").appendLine(lines[i])
            }
            if (end < total) {
                appendLine()
                append("…masih ada ${total - end} baris. Lanjutkan dengan start_line=${end + 1}.")
            } else {
                appendLine()
                append("[akhir file]")
            }
        }
    }

    private suspend fun fetch(token: String, owner: String, repo: String, path: String, ref: String): List<String> {
        val encodedPath = path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        val query = if (ref.isNotBlank()) "?ref=" + URLEncoder.encode(ref, "UTF-8") else ""
        val r = github.call(token, "GET", "/repos/$owner/$repo/contents/$encodedPath$query", accept = "application/vnd.github.raw+json")
        when (r.code) {
            404 -> throw IOException("File $path tidak ditemukan di $owner/$repo${if (ref.isNotBlank()) " @$ref" else ""}.")
            401 -> throw IOException("Token GitHub ditolak (401).")
        }
        r.requireOk("Gagal membaca file")
        if (r.body.trimStart().startsWith("[")) {
            throw IOException("$path adalah folder, bukan file. Pakai tool daftar isi repo untuk melihat isinya.")
        }
        return r.body.replace("\r\n", "\n").split('\n')
    }

    companion object {
        const val NAME = "github_read_file"
        private const val DEFAULT_SPAN = 400
        private const val CACHE_MS = 5 * 60_000L
    }
}
