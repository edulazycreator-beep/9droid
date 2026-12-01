package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.domain.github.GitHubApi.Companion.str
import com.ninedroid.app.domain.github.GitHubFiles
import com.ninedroid.app.domain.llm.Schema
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException

/** Tampilkan diff commit (atau beberapa commit terakhir) untuk ditinjau. */
class GitHubCommitDiffTool(private val files: GitHubFiles, private val github: GitHubApi) : AgentTool {

    override val name = NAME
    override val displayName = "Diff Commit GitHub"
    override val description =
        "Ambil perubahan (diff/patch per file) dari commit di repo GitHub. Tanpa 'sha' = commit terakhir; " +
            "'count' = gabungan N commit terakhir. Pakai untuk meninjau kode sebelum build (QA)."

    override val parameters = Schema.obj(
        listOf("repo"),
        "repo" to Schema.string("'owner/repo' atau nama repo milik pemilik token"),
        "sha" to Schema.string("Opsional. SHA commit"),
        "count" to Schema.number("Opsional. Jumlah commit terakhir yang digabung (1–10, default 1)")
    )

    override fun risk(args: JsonObject) = ToolRisk(false)
    override fun targetUrl(args: JsonObject) = GitHubApi.API

    override suspend fun execute(args: JsonObject): String {
        val token = files.token()
        val repo = files.resolveRepo(token, args.string("repo") ?: throw IllegalArgumentException("Parameter 'repo' wajib diisi"))
        val sha = args.string("sha")?.trim()?.takeIf { it.isNotBlank() }
        val count = (args.number("count")?.toInt() ?: 1).coerceIn(1, 10)
        val path = if (sha != null || count == 1) {
            "/repos/$repo/commits/${sha ?: files.defaultBranch(token, repo)}"
        } else {
            val list = github.call(token, "GET", "/repos/$repo/commits?per_page=${count + 1}")
            list.requireOk("Gagal membaca daftar commit")
            val shas = runCatching { com.ninedroid.app.domain.llm.LlmJson.parseToJsonElement(list.body) as JsonArray }.getOrNull()
                ?.mapNotNull { (it as? JsonObject)?.str("sha") }.orEmpty()
            if (shas.size < 2) "/repos/$repo/commits/${shas.firstOrNull() ?: "HEAD"}"
            else "/repos/$repo/compare/${shas[minOf(count, shas.lastIndex)]}...${shas.first()}"
        }
        val r = github.call(token, "GET", path)
        if (r.code == 404) throw IOException("Commit tidak ditemukan di $repo.")
        r.requireOk("Gagal membaca diff")
        val json = r.json()
        val message = (json["commit"] as? JsonObject)?.str("message")
        val changed = (json["files"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        if (changed.isEmpty()) return "Tidak ada perubahan file pada commit ini."
        return ToolLimits.clip(buildString {
            message?.let { appendLine("Commit: ${it.lineSequence().first()}") }
            appendLine("${changed.size} file berubah:")
            changed.forEach { f ->
                val name = f.str("filename") ?: "?"
                val status = f.str("status") ?: ""
                val add = (f["additions"] as? JsonPrimitive)?.contentOrNull ?: "0"
                val del = (f["deletions"] as? JsonPrimitive)?.contentOrNull ?: "0"
                appendLine()
                appendLine("=== $name ($status, +$add −$del)")
                val patch = f.str("patch")
                if (patch != null) appendLine(patch) else appendLine("(diff tidak tersedia — file biner atau terlalu besar)")
            }
        })
    }

    companion object {
        const val NAME = "github_commit_diff"
    }
}
