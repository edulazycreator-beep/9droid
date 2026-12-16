package com.ninedroid.app.domain.agent.mcp

import com.ninedroid.app.core.security.KeyVault
import com.ninedroid.app.data.local.entity.McpServerEntity
import com.ninedroid.app.domain.llm.LlmJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * OAuth 2.1 untuk server MCP (spesifikasi Authorization MCP):
 * discovery Protected Resource Metadata → Authorization Server Metadata →
 * Dynamic Client Registration → Authorization Code + PKCE lewat browser →
 * tukar token → refresh otomatis.
 *
 * Token disimpan terenkripsi di [KeyVault], terpisah dari header server.
 */
class McpOAuth(
    baseClient: OkHttpClient,
    private val vault: KeyVault,
    /** Alamat publik VPS Runner (https) — dipakai sebagai identitas klien CIMD bila server tidak mendukung pendaftaran otomatis. */
    private val runnerBase: suspend () -> String? = { null }
) {

    private val client = baseClient.newBuilder()
        .readTimeout(30, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    @Serializable
    data class TokenState(
        val clientId: String,
        val clientSecret: String? = null,
        val tokenEndpoint: String,
        val resource: String,
        val accessToken: String,
        val refreshToken: String? = null,
        val expiresAt: Long = 0L,
        val scope: String? = null,
        /** "basic" = client_secret lewat header Authorization (mis. Canva); "post" = di body form. */
        val authMethod: String = "post"
    )

    /** Client OAuth yang didaftarkan sendiri oleh pengguna (mis. app Canva di Developer Portal). */
    @Serializable
    data class ManualClient(val clientId: String, val clientSecret: String? = null, val redirectUri: String = REDIRECT_URI)

    @Serializable
    private data class Pending(
        val serverId: String,
        val state: String,
        val verifier: String,
        val clientId: String,
        val clientSecret: String? = null,
        val tokenEndpoint: String,
        val resource: String,
        val createdAt: Long = System.currentTimeMillis(),
        val redirectUri: String = REDIRECT_URI,
        val authMethod: String = "post"
    )

    fun manualClient(serverId: String): ManualClient? = vault.get(MANUAL_PREFIX + serverId)?.let {
        runCatching { LlmJson.decodeFromString(ManualClient.serializer(), it) }.getOrNull()
    }

    fun setManualClient(serverId: String, c: ManualClient?) {
        if (c == null || c.clientId.isBlank()) vault.remove(MANUAL_PREFIX + serverId)
        else vault.put(MANUAL_PREFIX + serverId, LlmJson.encodeToString(ManualClient.serializer(), c.copy(clientId = c.clientId.trim(), clientSecret = c.clientSecret?.trim()?.ifBlank { null })))
    }

    /** Alamat redirect yang bisa didaftarkan di portal developer penyedia (https lewat VPS Runner bila ada). */
    suspend fun redirectOptions(): List<String> {
        val https = runCatching { runnerBase() }.getOrNull()?.trimEnd('/')?.takeIf { it.startsWith("https://") }?.let { "$it/oauth/callback" }
        return listOfNotNull(https, REDIRECT_URI)
    }

    // -------------------------------------------------------------- token

    fun hasToken(serverId: String): Boolean = load(serverId) != null

    fun logout(serverId: String) = vault.remove(KEY_PREFIX + serverId)

    /** Header Authorization siap pakai; refresh otomatis bila hampir kedaluwarsa. Blocking (panggil di IO). */
    fun authorizationHeader(serverId: String): String? {
        var t = load(serverId) ?: return null
        if (t.expiresAt > 0 && System.currentTimeMillis() > t.expiresAt - 60_000 && t.refreshToken != null) {
            t = refreshBlocking(t, serverId) ?: t
        }
        return "Bearer ${t.accessToken}"
    }

    /** Paksa refresh (mis. setelah 401). Blocking. */
    fun refresh(serverId: String): Boolean {
        val t = load(serverId) ?: return false
        if (t.refreshToken == null) return false
        return refreshBlocking(t, serverId) != null
    }

    private fun refreshBlocking(t: TokenState, serverId: String): TokenState? = runCatching {
        val basic = t.authMethod == "basic" && t.clientSecret != null
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", t.refreshToken!!)
            .add("resource", t.resource)
        if (!basic) {
            form.add("client_id", t.clientId)
            t.clientSecret?.let { form.add("client_secret", it) }
        }
        val json = postForm(t.tokenEndpoint, form.build(), if (basic) okhttp3.Credentials.basic(t.clientId, t.clientSecret!!) else null)
        val next = t.copy(
            accessToken = json.str("access_token") ?: throw IOException("Refresh tanpa access_token"),
            refreshToken = json.str("refresh_token") ?: t.refreshToken,
            expiresAt = json.expiry(),
            scope = json.str("scope") ?: t.scope
        )
        save(serverId, next)
        next
    }.getOrNull()

    // -------------------------------------------------------------- flow

    /** Mulai login: kembalikan URL otorisasi untuk dibuka di browser. */
    suspend fun begin(server: McpServerEntity): String = withContext(Dispatchers.IO) {
        val resourceUrl = server.url.trim()
        val prm = discoverProtectedResource(resourceUrl)
        val resource = prm?.str("resource") ?: resourceUrl
        val issuer = (prm?.get("authorization_servers") as? JsonArray)
            ?.firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull }
            ?: origin(resourceUrl)
        val asMeta = discoverAuthServer(issuer)
        val authorizeEndpoint = asMeta?.str("authorization_endpoint") ?: "${origin(issuer)}/authorize"
        val tokenEndpoint = asMeta?.str("token_endpoint") ?: "${origin(issuer)}/token"
        val registration = asMeta?.str("registration_endpoint")
        val cimdSupported = (asMeta?.get("client_id_metadata_document_supported") as? JsonPrimitive)?.contentOrNull == "true"

        // Identitas klien: pendaftaran otomatis (DCR) bila ada; bila tidak (mis. ElevenLabs), dokumen identitas klien
        // (CIMD) yang disajikan VPS Runner di https://<runner>/oauth/client.json.
        var redirectUri = REDIRECT_URI
        val manual = manualClient(server.id)
        val (clientId, clientSecret) = if (manual != null) {
            redirectUri = manual.redirectUri
            manual.clientId to manual.clientSecret
        } else if (cimdSupported && registration == null) {
            cimd().also { redirectUri = it.third }.let { it.first to null }
        } else {
            try {
                register(registration ?: "${origin(issuer)}/register")
            } catch (e: IOException) {
                val c = runCatching { cimd() }.getOrElse { ce ->
                    throw IOException(
                        "${e.message} ${ce.message} Server ini mungkin butuh Client ID sendiri: buat app di portal developer " +
                            "penyedianya, lalu isi bagian \"Client OAuth sendiri\" di pengaturan server MCP ini."
                    )
                }
                redirectUri = c.third
                c.first to null
            }
        }
        // Cara kirim client_secret yang didukung server token (Canva: header Basic).
        val methods = (asMeta?.get("token_endpoint_auth_methods_supported") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val authMethod = if (clientSecret != null && "client_secret_basic" in methods &&
            ("client_secret_post" !in methods || manual != null)) "basic" else "post"

        val verifier = randomToken(48)
        val challenge = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))
        val state = randomToken(24)
        val scopes = (prm?.get("scopes_supported") as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
            ?.joinToString(" ")
            ?.takeIf { it.isNotBlank() }

        val pending = Pending(server.id, state, verifier, clientId, clientSecret, tokenEndpoint, resource, redirectUri = redirectUri, authMethod = authMethod)
        vault.put(PENDING_KEY, LlmJson.encodeToString(Pending.serializer(), pending))

        val url = authorizeEndpoint.toHttpUrl().newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", clientId)
            .addQueryParameter("redirect_uri", redirectUri)
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("state", state)
            .addQueryParameter("resource", resource)
        scopes?.let { url.addQueryParameter("scope", it) }
        url.build().toString()
    }

    /** Selesaikan login dari redirect `com.ninedroid.app://oauth/callback?...`. Mengembalikan id server. */
    suspend fun complete(callback: String): String = withContext(Dispatchers.IO) {
        val uri = URI(callback)
        val params = (uri.rawQuery ?: "").split('&').filter { it.contains('=') }.associate {
            val (k, v) = it.split('=', limit = 2)
            java.net.URLDecoder.decode(k, "UTF-8") to java.net.URLDecoder.decode(v, "UTF-8")
        }
        params["error"]?.let { err ->
            vault.remove(PENDING_KEY)
            throw IOException("Login ditolak: ${params["error_description"] ?: err}")
        }
        val raw = vault.get(PENDING_KEY) ?: throw IOException("Tidak ada proses login yang sedang berjalan")
        val pending = LlmJson.decodeFromString(Pending.serializer(), raw)
        if (params["state"] != pending.state) throw IOException("State OAuth tidak cocok. Ulangi login.")
        val code = params["code"] ?: throw IOException("Kode otorisasi tidak ada")

        val basic = pending.authMethod == "basic" && pending.clientSecret != null
        val form = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", pending.redirectUri)
            .add("code_verifier", pending.verifier)
            .add("resource", pending.resource)
        if (!basic) {
            form.add("client_id", pending.clientId)
            pending.clientSecret?.let { form.add("client_secret", it) }
        }
        val json = postForm(pending.tokenEndpoint, form.build(), if (basic) okhttp3.Credentials.basic(pending.clientId, pending.clientSecret!!) else null)
        val token = TokenState(
            clientId = pending.clientId,
            clientSecret = pending.clientSecret,
            tokenEndpoint = pending.tokenEndpoint,
            resource = pending.resource,
            accessToken = json.str("access_token") ?: throw IOException("Server tidak mengirim access_token"),
            refreshToken = json.str("refresh_token"),
            expiresAt = json.expiry(),
            scope = json.str("scope"),
            authMethod = pending.authMethod
        )
        save(pending.serverId, token)
        vault.remove(PENDING_KEY)
        pending.serverId
    }

    // -------------------------------------------------------------- discovery

    private fun discoverProtectedResource(resourceUrl: String): JsonObject? {
        // 1) Header WWW-Authenticate dari request tanpa token.
        val fromHeader = runCatching {
            val probe = Request.Builder()
                .url(resourceUrl)
                .header("Accept", "application/json, text/event-stream")
                .post(
                    """{"jsonrpc":"2.0","id":0,"method":"initialize","params":{"protocolVersion":"2025-06-18","capabilities":{},"clientInfo":{"name":"9droid","version":"1"}}}"""
                        .toRequestBody("application/json".toMediaType())
                )
                .build()
            client.newCall(probe).execute().use { resp ->
                val header = resp.headers("WWW-Authenticate").joinToString(",")
                Regex("resource_metadata=\"([^\"]+)\"").find(header)?.groupValues?.get(1)
            }
        }.getOrNull()
        val candidates = buildList {
            fromHeader?.let { add(it) }
            val u = URI(resourceUrl)
            val path = u.rawPath.orEmpty().trimEnd('/')
            if (path.isNotEmpty()) add("${origin(resourceUrl)}/.well-known/oauth-protected-resource$path")
            add("${origin(resourceUrl)}/.well-known/oauth-protected-resource")
        }
        return candidates.firstNotNullOfOrNull { getJson(it) }
    }

    private fun discoverAuthServer(issuer: String): JsonObject? {
        val o = origin(issuer)
        val path = runCatching { URI(issuer).rawPath.orEmpty().trimEnd('/') }.getOrDefault("")
        val candidates = buildList {
            if (path.isNotEmpty()) {
                add("$o/.well-known/oauth-authorization-server$path")
                add("$o/.well-known/openid-configuration$path")
                add("$o$path/.well-known/openid-configuration")
            }
            add("$o/.well-known/oauth-authorization-server")
            add("$o/.well-known/openid-configuration")
        }
        return candidates.firstNotNullOfOrNull { getJson(it) }
    }

    /** (client_id, -, redirect_uri) dari dokumen identitas klien di VPS Runner. */
    private suspend fun cimd(): Triple<String, String?, String> {
        val base = runnerBase()?.trimEnd('/')?.takeIf { it.startsWith("https://") }
            ?: throw IOException("Server ini butuh identitas klien dari VPS Runner — hubungkan VPS Runner (alamat https) dulu, lalu login lagi.")
        val id = "$base/oauth/client.json"
        val doc = getJson(id)
        if (doc?.str("client_id") != id) throw IOException("VPS Runner belum mendukung login ini — jalankan 9runner update di VPS, lalu login lagi.")
        return Triple(id, null, "$base/oauth/callback")
    }

    private fun register(endpoint: String): Pair<String, String?> {
        val body = buildJsonObject {
            put("client_name", "9droid")
            putJsonArray("redirect_uris") { add(REDIRECT_URI) }
            putJsonArray("grant_types") {
                add("authorization_code")
                add("refresh_token")
            }
            putJsonArray("response_types") { add("code") }
            put("token_endpoint_auth_method", "none")
            put("application_type", "native")
        }
        val req = Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val why = runCatching { (LlmJson.parseToJsonElement(text) as? JsonObject)?.let { it.str("error_description") ?: it.str("error") } }
                    .getOrNull() ?: text.take(160).ifBlank { null }
                throw IOException(
                    "Server tidak mendukung pendaftaran klien otomatis (HTTP ${resp.code}${why?.let { ": $it" } ?: ""})."
                )
            }
            val json = LlmJson.parseToJsonElement(text) as? JsonObject ?: throw IOException("Respons registrasi tidak valid")
            val id = json.str("client_id") ?: throw IOException("Registrasi tanpa client_id")
            return id to json.str("client_secret")
        }
    }

    // -------------------------------------------------------------- utils

    private fun getJson(url: String): JsonObject? = runCatching {
        client.newCall(Request.Builder().url(url).header("Accept", "application/json").get().build()).execute().use { r ->
            if (!r.isSuccessful) return@use null
            LlmJson.parseToJsonElement(r.body?.string().orEmpty()) as? JsonObject
        }
    }.getOrNull()

    private fun postForm(url: String, form: FormBody, basicAuth: String? = null): JsonObject {
        val req = Request.Builder().url(url).header("Accept", "application/json").post(form)
            .apply { basicAuth?.let { header("Authorization", it) } }.build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val json = runCatching { LlmJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
            if (!resp.isSuccessful || json == null) {
                val msg = json?.str("error_description") ?: json?.str("error") ?: text.take(200)
                throw IOException("Token endpoint menolak (HTTP ${resp.code}): $msg")
            }
            return json
        }
    }

    private fun load(serverId: String): TokenState? = vault.get(KEY_PREFIX + serverId)?.let {
        runCatching { LlmJson.decodeFromString(TokenState.serializer(), it) }.getOrNull()
    }

    private fun save(serverId: String, t: TokenState) =
        vault.put(KEY_PREFIX + serverId, LlmJson.encodeToString(TokenState.serializer(), t))

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.expiry(): Long {
        val sec = (this["expires_in"] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }
        return if (sec != null && sec > 0) System.currentTimeMillis() + sec * 1000 else 0L
    }

    private fun origin(url: String): String {
        val u = URI(url.trim())
        return "${u.scheme}://${u.rawAuthority}"
    }

    private fun randomToken(bytes: Int): String {
        val b = ByteArray(bytes)
        SecureRandom().nextBytes(b)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b)
    }

    companion object {
        const val REDIRECT_URI = "com.ninedroid.app://oauth/callback"
        private const val MANUAL_PREFIX = "mcp_manual_client_"
        private const val KEY_PREFIX = "mcp_oauth:"
        private const val PENDING_KEY = "mcp_oauth_pending"

        fun isCallback(uri: String?): Boolean = uri?.startsWith(REDIRECT_URI) == true
    }
}
