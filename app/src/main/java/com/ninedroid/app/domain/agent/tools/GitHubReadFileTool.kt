package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.domain.github.GitHubFiles
import com.ninedroid.app.domain.llm.Schema
import kotlinx.serialization.json.JsonObject

/**
 * Membaca file GitHub per rentang baris, supaya file besar bisa dibaca bertahap
 * tanpa terpotong batas hasil tool. Token diambil dari server MCP GitHub.
 */
class GitHubReadFileTool(private val files: GitHubFiles) : AgentTool {

    override val name = NAME
    override val displayName = "Baca File GitHub (per bagian)"
    override val description =
        "Baca isi file di repo GitHub per rentang baris, lengkap dengan nomor baris dan jumlah total baris. " +
            "Pakai untuk file besar: baca baris 1–400, lalu lanjutkan dari baris berikutnya sampai selesai. " +
            "Lebih hemat & andal daripada get_file_contents. Cari dulu letaknya dengan github_grep, lalu baca bagian itu saja."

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

    override suspend fun execute(args: JsonObject): String {
        val token = files.token()
        val repo = files.resolveRepo(token, args.string("repo") ?: throw IllegalArgumentException("Parameter 'repo' wajib diisi"))
        val rules = ProjectRules.prefix(files, token, repo)
        val owner = repo.owner
        val repoName = repo.name
        val path = (args.string("path") ?: throw IllegalArgumentException("Parameter 'path' wajib diisi"))
            .trim().trimStart('/')
        val ref = args.string("ref")?.trim().orEmpty()
        val lines = files.lines(token, repo, path, ref)

        val total = lines.size
        if (total == 0) return "$owner/$repoName/$path kosong."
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
            append(rules)
            appendLine("$owner/$repoName/$path${if (ref.isNotBlank()) " @$ref" else ""} — baris $start–$end dari $total")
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

    companion object {
        const val NAME = "github_read_file"
        private const val DEFAULT_SPAN = 400
    }
}
