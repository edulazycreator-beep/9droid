package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.data.repository.ProviderRepository
import com.ninedroid.app.data.repository.ToolsRepository
import com.ninedroid.app.domain.llm.LlmJson
import com.ninedroid.app.domain.llm.Schema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Mengaktifkan GitHub Pages untuk sebuah repo.
 * Token diambil otomatis dari server MCP GitHub yang sudah dihubungkan, dan owner
 * dideteksi dari token bila tidak disebut, jadi agent cukup tahu nama repo.
 */
class GitHubPagesTool(
    baseClient: OkHttpClient,
    private val toolsRepo: ToolsRepository
) : AgentTool {

    private val client = baseClient.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    override val name = "github_pages"
    override val displayName = "GitHub Pages"
    override val description =
        "Aktifkan GitHub Pages untuk repo GitHub dan kembalikan URL website-nya. Panggil setelah file " +
            "website (index.html) di-push ke repo. Cukup isi 'repo' (nama repo, 'owner/repo', atau URL GitHub); " +
            "owner dan branch terdeteksi otomatis. Aman dipanggil ulang: bila Pages sudah aktif, URL-nya saja yang dikembalikan."
    override val parameters = Schema.obj(
        listOf("repo"),
        "repo" to Schema.string("Nama repo, 'owner/repo', atau URL https://github.com/owner/repo"),
        "owner" to Schema.string("Opsional. Username/organisasi pemilik repo. Kosongkan untuk akun pemilik token."),
        "branch" to Schema.string("Opsional. Branch sumber. Default: branch utama repo."),
        "path" to Schema.string("Opsional. Folder sumber", listOf("/", "/docs"))
    )

    override fun risk(args: JsonObject): ToolRisk =
        ToolRisk(true, "Aktifkan GitHub Pages: ${args.string("repo") ?: "?"}")

    override fun targetUrl(args: JsonObject): String = API

    override suspend fun execute(args: JsonObject): String = withContext(Dispatchers.IO) {
        val token = findToken() ?: throw IOException(
            "Token GitHub tidak ditemukan. Hubungkan server MCP GitHub (header 'Authorization: Bearer <PAT>') " +
                "di menu Agents → Server MCP."
        )
        val (ownerArg, repo) = parseRepo(
            args.string("repo") ?: throw IllegalArgumentException("Parameter 'repo' wajib diisi"),
            args.string("owner")
        )
        val owner = ownerArg ?: currentLogin(token)

        val repoInfo = call(token, "GET", "/repos/$owner/$repo")
        if (repoInfo.code == 404) throw IOException("Repo $owner/$repo tidak ditemukan atau token tidak punya akses.")
        repoInfo.requireOk("Gagal membaca repo")
        val repoJson = repoInfo.json()
        val branch = args.string("branch") ?: repoJson.str("default_branch") ?: "main"
        val isPrivate = (repoJson["private"] as? JsonPrimitive)?.contentOrNull == "true"
        val path = args.string("path")?.takeIf { it == "/" || it == "/docs" } ?: "/"

        val existing = call(token, "GET", "/repos/$owner/$repo/pages")
        if (existing.code == 200) {
            val url = existing.json().str("html_url") ?: defaultUrl(owner, repo)
            return@withContext "GitHub Pages sudah aktif untuk $owner/$repo.\nURL: $url\n" +
                "Setiap push ke branch sumber akan memperbarui website dalam 1–2 menit."
        }

        val body = buildJsonObject {
            putJsonObject("source") {
                put("branch", branch)
                put("path", path)
            }
        }
        val created = call(token, "POST", "/repos/$owner/$repo/pages", body.toString())
        when (created.code) {
            201, 200 -> {
                val url = created.json().str("html_url") ?: defaultUrl(owner, repo)
                "GitHub Pages berhasil diaktifkan untuk $owner/$repo (branch $branch, folder $path).\n" +
                    "URL: $url\nBuild pertama butuh sekitar 1–2 menit sebelum website bisa dibuka."
            }
            409 -> "GitHub Pages sudah aktif untuk $owner/$repo.\nURL: ${defaultUrl(owner, repo)}"
            401 -> throw IOException("Token GitHub ditolak (401). Token mungkin salah atau kedaluwarsa.")
            403 -> throw IOException(
                "Akses ditolak (403). Tambahkan izin 'Pages: Read and write' (dan 'Administration: Read and write' " +
                    "bila perlu) pada token GitHub." + if (isPrivate) " Repo ini private: Pages di akun gratis hanya untuk repo publik." else ""
            )
            422 -> throw IOException(
                "GitHub menolak (422): ${created.message()}." +
                    if (isPrivate) " Repo private butuh GitHub Pro untuk Pages — jadikan repo publik." else
                        " Pastikan branch '$branch' ada dan berisi file website."
            )
            else -> throw IOException("Gagal mengaktifkan Pages (HTTP ${created.code}): ${created.message()}")
        }
    }

    // -----------------------------------------------------------------

    private suspend fun findToken(): String? {
        val servers = toolsRepo.getMcpServers().filter { it.enabled }
        val ordered = servers.sortedByDescending {
            it.url.contains("githubcopilot.com", true) || it.url.contains("github", true) || it.name.contains("github", true)
        }
        for (server in ordered) {
            val isGithub = server.url.contains("github", true) || server.name.contains("github", true)
            if (!isGithub) continue
            val auth = ProviderRepository.parseHeaderLines(server.headers)
                .entries.firstOrNull { it.key.equals("Authorization", true) }?.value?.trim() ?: continue
            val token = auth.removePrefix("Bearer").removePrefix("bearer").removePrefix("token").trim()
            if (token.isNotBlank()) return token
        }
        return null
    }

    private fun currentLogin(token: String): String {
        val r = call(token, "GET", "/user")
        r.requireOk("Gagal mendeteksi pemilik token")
        return r.json().str("login") ?: throw IOException("Tidak bisa membaca username dari token")
    }

    private data class Res(val code: Int, val body: String) {
        fun json(): JsonObject = runCatching { LlmJson.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: JsonObject(emptyMap())
        fun message(): String = json().str("message") ?: body.take(200)
        fun requireOk(prefix: String) {
            if (code !in 200..299) throw IOException("$prefix (HTTP $code): ${message()}")
        }
    }

    private fun call(token: String, method: String, path: String, body: String? = null): Res {
        val reqBody = body?.toRequestBody("application/json".toMediaType())
        val request = Request.Builder()
            .url(API + path)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .method(method, reqBody)
            .build()
        client.newCall(request).execute().use { resp ->
            return Res(resp.code, resp.body?.string().orEmpty())
        }
    }

    companion object {
        private const val API = "https://api.github.com"

        private fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

        private fun defaultUrl(owner: String, repo: String): String =
            if (repo.equals("$owner.github.io", true)) "https://$owner.github.io/"
            else "https://$owner.github.io/$repo/"

        /** Menerima "repo", "owner/repo", atau URL GitHub. */
        fun parseRepo(input: String, ownerArg: String?): Pair<String?, String> {
            val cleaned = input.trim()
                .removePrefix("https://").removePrefix("http://")
                .removePrefix("www.").removePrefix("github.com/")
                .removeSuffix("/").removeSuffix(".git")
            val parts = cleaned.split('/').filter { it.isNotBlank() }
            return when {
                parts.size >= 2 -> parts[0] to parts[1]
                else -> ownerArg?.trim()?.takeIf { it.isNotBlank() } to cleaned
            }
        }
    }
}
