package com.ninedroid.app.domain.github

import com.ninedroid.app.core.text.Clean
import com.ninedroid.app.data.local.entity.McpServerEntity
import com.ninedroid.app.data.repository.ProviderRepository
import com.ninedroid.app.data.repository.ToolsRepository
import com.ninedroid.app.domain.llm.LlmJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Klien REST GitHub minimal. Token diambil dari server MCP GitHub yang sudah dihubungkan
 * (header `Authorization: Bearer <PAT>`), jadi pengguna tidak perlu memasukkan token dua kali.
 */
class GitHubApi(baseClient: OkHttpClient, private val toolsRepo: ToolsRepository) {

    private val client = baseClient.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    data class Res(val code: Int, val body: String) {
        val ok: Boolean get() = code in 200..299
        fun json(): JsonObject = runCatching { LlmJson.parseToJsonElement(body) as? JsonObject }.getOrNull()
            ?: JsonObject(emptyMap())
        fun message(): String = json().str("message") ?: body.take(200)
        fun requireOk(prefix: String) {
            if (!ok) throw IOException("$prefix (HTTP $code): ${message()}")
        }
    }

    suspend fun token(): String? = findToken(toolsRepo.getMcpServers())

    suspend fun requireToken(): String = token() ?: throw IOException(
        "Token GitHub tidak ditemukan. Hubungkan server MCP GitHub (header 'Authorization: Bearer <PAT>') " +
            "di menu Agents → Server MCP."
    )

    suspend fun call(
        token: String,
        method: String,
        path: String,
        body: String? = null,
        accept: String = "application/vnd.github+json"
    ): Res =
        withContext(Dispatchers.IO) {
            val reqBody = body?.toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(API + path)
                .header("Authorization", "Bearer ${Clean.secret(token)}")
                .header("Accept", accept)
                .header("X-GitHub-Api-Version", "2022-11-28")
                .method(method, reqBody)
                .build()
            client.newCall(request).execute().use { resp ->
                Res(resp.code, resp.body?.string().orEmpty())
            }
        }

    /** Unduh biner (mis. zip artifact Actions). Redirect ke storage diikuti tanpa header Authorization. */
    suspend fun download(token: String, url: String): ByteArray = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer ${Clean.secret(token)}")
            .header("Accept", "application/vnd.github+json")
            .get()
            .build()
        client.newBuilder().readTimeout(120, TimeUnit.SECONDS).callTimeout(300, TimeUnit.SECONDS).build()
            .newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) throw IOException("Unduhan gagal (HTTP ${resp.code})")
                resp.body?.bytes() ?: throw IOException("Unduhan kosong")
            }
    }

    suspend fun login(token: String): String {
        val r = call(token, "GET", "/user")
        if (r.code == 401) throw IOException("Token GitHub ditolak (401). Token salah atau kedaluwarsa.")
        r.requireOk("Gagal membaca akun GitHub")
        return r.json().str("login") ?: throw IOException("Tidak bisa membaca username dari token")
    }

    companion object {
        const val API = "https://api.github.com"

        fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it != "null" }

        fun isGitHubServer(server: McpServerEntity): Boolean =
            server.url.contains("github", true) || server.name.contains("github", true)

        fun findToken(servers: List<McpServerEntity>): String? {
            for (server in servers.filter { it.enabled && isGitHubServer(it) }) {
                val auth = ProviderRepository.parseHeaderLines(server.headers)
                    .entries.firstOrNull { it.key.equals("Authorization", true) }?.value?.trim() ?: continue
                val token = auth.replaceFirst(Regex("^(?i)(bearer|token)\\s+"), "").trim()
                if (token.isNotBlank()) return token
            }
            return null
        }
    }
}
