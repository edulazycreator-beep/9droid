package com.ninedroid.app.domain.agent.mcp

import com.ninedroid.app.BuildConfig
import com.ninedroid.app.data.local.entity.McpServerEntity
import com.ninedroid.app.data.repository.McpToolInfo
import com.ninedroid.app.data.repository.ProviderRepository
import com.ninedroid.app.domain.agent.tools.AgentTool
import com.ninedroid.app.domain.agent.tools.ToolRisk
import com.ninedroid.app.domain.agent.tools.ToolProgress
import com.ninedroid.app.domain.agent.tools.RunArtifacts
import com.ninedroid.app.domain.agent.AgentStep
import com.ninedroid.app.domain.agent.StepStatus
import com.ninedroid.app.domain.agent.StepType
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.ninedroid.app.domain.llm.LlmHttpException
import com.ninedroid.app.domain.llm.LlmJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Klien MCP minimal (JSON-RPC 2.0) via transport Streamable HTTP:
 * initialize → notifications/initialized → tools/list → tools/call.
 * Respons bisa berupa application/json atau text/event-stream.
 */
class McpClient(baseClient: OkHttpClient) {

    private val client = baseClient.newBuilder()
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .build()

    /** Diset AppContainer; menyediakan token OAuth bila server login via OAuth. */
    @Volatile
    var oauth: McpOAuth? = null

    private val sessions = ConcurrentHashMap<String, String>()
    private val nextId = AtomicLong(1)

    private class SessionExpired : IOException("Sesi MCP kedaluwarsa")

    suspend fun listTools(server: McpServerEntity): List<McpToolInfo> = withContext(Dispatchers.IO) {
        withSession(server) {
            val out = mutableListOf<McpToolInfo>()
            var cursor: String? = null
            var pages = 0
            do {
                val params = buildJsonObject { cursor?.let { put("cursor", it) } }
                val result = rpc(server, "tools/list", params)
                (result["tools"] as? JsonArray)?.forEach { el ->
                    val t = el as? JsonObject ?: return@forEach
                    val name = (t["name"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                    val annotations = t["annotations"] as? JsonObject
                    out += McpToolInfo(
                        name = name,
                        description = (t["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                        inputSchema = t["inputSchema"] as? JsonObject ?: JsonObject(mapOf("type" to JsonPrimitive("object"))),
                        readOnly = (annotations?.get("readOnlyHint") as? JsonPrimitive)?.booleanOrNull == true
                    )
                }
                cursor = (result["nextCursor"] as? JsonPrimitive)?.contentOrNull
                pages++
            } while (cursor != null && pages < 10)
            out
        }
    }

    /** Hasil tools/call: teks, status error, dan gambar (mime, base64) bila ada. */
    data class CallResult(val text: String, val isError: Boolean, val images: List<Pair<String, String>> = emptyList())

    suspend fun callTool(server: McpServerEntity, name: String, args: JsonObject): CallResult =
        withContext(Dispatchers.IO) {
            withSession(server) {
                val result = rpc(server, "tools/call", buildJsonObject {
                    put("name", name)
                    put("arguments", args)
                })
                val isError = (result["isError"] as? JsonPrimitive)?.booleanOrNull == true
                val images = mutableListOf<Pair<String, String>>()
                val text = buildString {
                    (result["content"] as? JsonArray)?.forEach { el ->
                        val c = el as? JsonObject ?: return@forEach
                        when ((c["type"] as? JsonPrimitive)?.contentOrNull) {
                            "text" -> appendLine((c["text"] as? JsonPrimitive)?.contentOrNull.orEmpty())
                            "resource" -> {
                                val r = c["resource"] as? JsonObject
                                appendLine((r?.get("text") as? JsonPrimitive)?.contentOrNull ?: "[resource ${r?.get("uri")}]")
                            }
                            "image" -> {
                                val data = (c["data"] as? JsonPrimitive)?.contentOrNull
                                val mime = (c["mimeType"] as? JsonPrimitive)?.contentOrNull ?: "image/png"
                                if (data != null && images.size < 4) images += mime to data
                                appendLine("[gambar terlampir untuk dilihat]")
                            }
                            else -> appendLine(c.toString())
                        }
                    }
                    if (isEmpty()) result["structuredContent"]?.let { append(it.toString()) }
                }
                CallResult(text.trim(), isError, images)
            }
        }

    /** Hapus sesi tersimpan (mis. setelah konfigurasi server diubah). */
    fun reset(serverId: String) {
        sessions.remove(serverId)
    }

    private fun <T> withSession(server: McpServerEntity, block: () -> T): T {
        ensureInitialized(server)
        return try {
            block()
        } catch (e: SessionExpired) {
            sessions.remove(server.id)
            ensureInitialized(server)
            block()
        }
    }

    private fun ensureInitialized(server: McpServerEntity) {
        if (sessions.containsKey(server.id)) return
        val (_, sessionId) = rpcRaw(server, "initialize", buildJsonObject {
            put("protocolVersion", PROTOCOL_VERSION)
            putJsonObject("capabilities") {}
            putJsonObject("clientInfo") {
                put("name", "9droid")
                put("version", BuildConfig.VERSION_NAME)
            }
        }, includeSession = false)
        sessions[server.id] = sessionId.orEmpty()
        notify(server, "notifications/initialized")
    }

    private fun rpc(server: McpServerEntity, method: String, params: JsonObject): JsonObject =
        rpcRaw(server, method, params, includeSession = true).first

    private fun rpcRaw(
        server: McpServerEntity,
        method: String,
        params: JsonObject,
        includeSession: Boolean,
        allowRefresh: Boolean = true,
        tunnelRetry: Int = 0
    ): Pair<JsonObject, String?> {
        val id = nextId.getAndIncrement()
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }
        val request = baseRequest(server, includeSession)
            .post(payload.toString().toRequestBody(JSON))
            .build()
        client.newCall(request).execute().use { resp ->
            if (resp.code == 404 && includeSession && !sessions[server.id].isNullOrEmpty()) throw SessionExpired()
            if (resp.code == 401) {
                val auth = oauth
                if (allowRefresh && auth != null && auth.refresh(server.id)) {
                    resp.close()
                    return rpcRaw(server, method, params, includeSession, allowRefresh = false)
                }
                val hasHeaderAuth = ProviderRepository.parseHeaderLines(server.headers).keys.any { it.equals("Authorization", true) }
                throw IOException(
                    if (auth?.hasToken(server.id) == true) "Sesi OAuth kedaluwarsa. Login ulang lewat tombol 'Login OAuth'."
                    else if (hasHeaderAuth) "Token di header ditolak (401). Periksa token atau izinnya."
                    else "Server ini butuh login. Tekan 'Login OAuth', atau isi token di kolom Header."
                )
            }
            if (resp.code in TUNNEL_DOWN) {
                // Cloudflare: tunnel tidak tersambung ke server — permintaan belum sampai, aman diulang.
                if (tunnelRetry < 2) {
                    resp.close()
                    Thread.sleep(if (tunnelRetry == 0) 3_000L else 8_000L)
                    return rpcRaw(server, method, params, includeSession, allowRefresh, tunnelRetry + 1)
                }
                throw IOException(
                    "${server.name} tidak bisa dihubungi (HTTP ${resp.code}: tunnel ke server putus atau alamatnya berubah). " +
                        "Bila ini VPS Runner: jalankan perintah 9runner di VPS, lalu tempel kode sambung terbaru di Pengaturan → VPS Runner."
                )
            }
            if (!resp.isSuccessful) {
                val body = runCatching { resp.body?.string() }.getOrNull().orEmpty()
                throw LlmHttpException(resp.code, body.take(300))
            }
            val sessionId = resp.header("Mcp-Session-Id")
            val message = readResponse(resp, id)
            (message["error"] as? JsonObject)?.let { err ->
                val msg = (err["message"] as? JsonPrimitive)?.contentOrNull ?: err.toString()
                throw IOException("MCP error: $msg")
            }
            val result = message["result"] as? JsonObject ?: JsonObject(emptyMap())
            return result to sessionId
        }
    }

    private fun notify(server: McpServerEntity, method: String) {
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", method)
        }
        runCatching {
            client.newCall(baseRequest(server, true).post(payload.toString().toRequestBody(JSON)).build())
                .execute().close()
        }
    }

    private fun baseRequest(server: McpServerEntity, includeSession: Boolean): Request.Builder {
        val b = Request.Builder()
            .url(server.url.trim())
            .header("Accept", "application/json, text/event-stream")
            .header("Content-Type", "application/json")
            // ngrok gratis menampilkan halaman peringatan tanpa header ini.
            .header("ngrok-skip-browser-warning", "1")
        if (includeSession) {
            b.header("MCP-Protocol-Version", PROTOCOL_VERSION)
            sessions[server.id]?.takeIf { it.isNotEmpty() }?.let { b.header("Mcp-Session-Id", it) }
        }
        ProviderRepository.parseHeaderLines(server.headers).forEach { (k, v) -> b.header(k, v) }
        oauth?.authorizationHeader(server.id)?.let { b.header("Authorization", it) }
        return b
    }

    /** Baca JSON-RPC response dengan id cocok, baik dari JSON biasa maupun SSE. */
    private fun readResponse(resp: Response, id: Long): JsonObject {
        val body = resp.body ?: throw IOException("Respons MCP kosong")
        val contentType = resp.header("Content-Type").orEmpty()
        if (!contentType.contains("event-stream")) {
            val el = LlmJson.parseToJsonElement(body.string())
            return pickMessage(el, id) ?: throw IOException("Respons MCP tidak valid")
        }
        val source = body.source()
        val data = StringBuilder()
        while (!source.exhausted()) {
            val line = source.readUtf8Line() ?: break
            when {
                line.startsWith("data:") -> data.append(line.removePrefix("data:").trimStart()).append('\n')
                line.isBlank() && data.isNotEmpty() -> {
                    val parsed = runCatching { LlmJson.parseToJsonElement(data.toString().trim()) }.getOrNull()
                    data.clear()
                    if (parsed != null) pickMessage(parsed, id)?.let { return it }
                }
            }
        }
        if (data.isNotEmpty()) {
            val parsed = runCatching { LlmJson.parseToJsonElement(data.toString().trim()) }.getOrNull()
            if (parsed != null) pickMessage(parsed, id)?.let { return it }
        }
        throw IOException("Stream MCP berakhir tanpa respons")
    }

    private fun pickMessage(el: JsonElement, id: Long): JsonObject? = when (el) {
        is JsonObject -> el.takeIf { matches(it, id) }
        is JsonArray -> el.firstOrNull { it is JsonObject && matches(it, id) } as? JsonObject
        else -> null
    }

    private fun matches(o: JsonObject, id: Long): Boolean {
        val v = o["id"] ?: return false
        if (v is JsonNull) return false
        return (v as? JsonPrimitive)?.contentOrNull == id.toString()
    }

    companion object {
        const val PROTOCOL_VERSION = "2025-06-18"
        /** 530/1033 Cloudflare & 502/503/504 dari proxy saat origin tidak terjangkau. */
        private val TUNNEL_DOWN = setOf(530, 1033)
        private val JSON = "application/json".toMediaType()
    }
}

/** Satu tool MCP yang diekspos ke LLM dengan nama `<server>__<tool>`. */
class McpTool(
    private val server: McpServerEntity,
    private val info: McpToolInfo,
    private val client: McpClient
) : AgentTool {

    override val name: String = exposedName(server.name, info.name)
    override val displayName: String = "${server.name} · ${info.name}"
    override val description: String = info.description.ifBlank { "Tool MCP ${info.name} dari ${server.name}" }
    override val parameters: JsonObject = info.inputSchema.let { schema ->
        if (schema["type"] == null) JsonObject(schema + ("type" to JsonPrimitive("object"))) else schema
    }

    override fun risk(args: JsonObject): ToolRisk =
        ToolRisk(!info.readOnly, "${server.name}: ${info.name}", scope = "mcp:${server.name}")

    override suspend fun execute(rawArgs: JsonObject): String = coroutineScope {
        // Tool VPS dari HP: workspace selalu milik proyek/chat ini (agent tidak bisa salah folder).
        val args = if (server.id == com.ninedroid.app.domain.runner.RunnerConnector.SERVER_ID && "workspace" in parameters.properties()) {
            val sid = currentCoroutineContext()[com.ninedroid.app.domain.agent.tools.ChatSessionScope]?.sessionId
            val asked = (rawArgs["workspace"] as? JsonPrimitive)?.contentOrNull
            if (sid != null && asked != "_uploads") JsonObject(rawArgs + ("workspace" to JsonPrimitive(com.ninedroid.app.domain.runner.Workspaces.forSession(sid)))) else rawArgs
        } else rawArgs
        // Log langsung untuk tool runner yang berjalan lama (build, npm install, transkripsi…).
        val live = liveLog
        val progress = currentCoroutineContext()[ToolProgress]
        val poller = if (live != null && progress != null && info.name in LIVE_TOOLS) launch {
            val ws = (args["workspace"] as? JsonPrimitive)?.contentOrNull ?: "default"
            delay(3_000)
            while (isActive) {
                runCatching { live(server.id, ws) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { tail ->
                    progress.onChildren(
                        listOf(AgentStep(type = StepType.TOOL_CALL, title = "Log VPS", output = tail.takeLast(1500), status = StepStatus.RUNNING))
                    )
                }
                delay(2_500)
            }
        } else null
        try {
            val res = client.callTool(server, info.name, coerceArgs(args, parameters))
            if (res.isError) throw IOException(res.text.ifBlank { "Tool MCP mengembalikan error" })
            // Gambar (mis. screenshot) dikirim ke model untuk dilihat di langkah berikutnya.
            if (res.images.isNotEmpty()) currentCoroutineContext()[RunArtifacts]?.addVision(res.images)
            res.text.ifBlank { "(tool selesai tanpa output teks)" }
        } finally {
            poller?.cancel()
            if (poller != null) progress?.onChildren(emptyList())
        }
    }

    companion object {
        /** Diset AppContainer: ambil potongan log job terbaru di workspace (khusus VPS Runner). */
        @Volatile
        var liveLog: (suspend (serverId: String, workspace: String) -> String?)? = null
        private val LIVE_TOOLS = setOf("shell", "build_android", "job_status", "transcribe", "service")

        /**
         * Banyak model mengirim argumen array/object sebagai string JSON (mis. "files": "[{...}]").
         * Server MCP memvalidasi ketat, jadi string seperti itu di-parse ulang sesuai schema.
         */
        fun coerceArgs(args: JsonObject, schema: JsonObject): JsonObject {
            val props = schema["properties"] as? JsonObject ?: return args
            return JsonObject(args.mapValues { (key, value) ->
                val prop = props[key] as? JsonObject ?: return@mapValues value
                coerceValue(value, prop)
            })
        }

        private fun schemaType(schema: JsonObject): String? = when (val t = schema["type"]) {
            is JsonPrimitive -> t.contentOrNull
            is JsonArray -> t.firstOrNull { (it as? JsonPrimitive)?.contentOrNull != "null" }
                ?.let { (it as? JsonPrimitive)?.contentOrNull }
            else -> null
        }

        private fun coerceValue(value: JsonElement, schema: JsonObject): JsonElement {
            val type = schemaType(schema)
            var v = value
            if (v is JsonPrimitive && v.isString && (type == "array" || type == "object")) {
                val raw = v.content.trim()
                v = runCatching { LlmJson.parseToJsonElement(raw) }.getOrNull() ?: return value
            }
            if (v is JsonPrimitive && v.isString) {
                when (type) {
                    "integer" -> v.content.trim().toLongOrNull()?.let { return JsonPrimitive(it) }
                    "number" -> v.content.trim().toDoubleOrNull()?.let { return JsonPrimitive(it) }
                    "boolean" -> v.content.trim().lowercase().toBooleanStrictOrNull()?.let { return JsonPrimitive(it) }
                }
            }
            return when {
                type == "array" && v is JsonObject -> JsonArray(listOf(v))
                type == "array" && v is JsonArray -> {
                    val items = schema["items"] as? JsonObject
                    if (items == null) v else JsonArray(v.map { coerceValue(it, items) })
                }
                type == "object" && v is JsonObject -> coerceArgs(v, schema)
                else -> v
            }
        }

        fun exposedName(serverName: String, toolName: String): String {
            val slug = serverName.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').take(16).ifBlank { "mcp" }
            val tool = toolName.replace(Regex("[^a-zA-Z0-9_-]"), "_")
            return "${slug}__$tool".take(64)
        }
    }
}

private fun JsonObject.properties(): Set<String> = ((this["properties"] as? JsonObject)?.keys) ?: emptySet()
