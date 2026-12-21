package com.ninedroid.app.domain.runner

import com.ninedroid.app.data.repository.ProviderRepository
import com.ninedroid.app.data.repository.ToolsRepository
import com.ninedroid.app.domain.llm.LlmJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.source
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Klien REST API panel VPS Runner (status, file, terminal, jadwal, tugas latar). */
class RunnerApi(baseClient: OkHttpClient, private val tools: ToolsRepository) {

    private val client = baseClient.newBuilder()
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(300, TimeUnit.SECONDS)
        .callTimeout(600, TimeUnit.SECONDS)
        .build()

    /** Klien khusus stream (SSE): tanpa batas total waktu; detak server tiap 10 dtk menjaga koneksi. */
    private val sseClient = client.newBuilder()
        .readTimeout(45, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    data class Conn(val base: String, val token: String)

    /**
     * Server-Sent Events dari runner — teks jawaban mengalir token demi token.
     * false = runner belum mendukung (versi lama); true = stream selesai normal. Putus → IOException.
     */
    suspend fun events(path: String, query: Map<String, String>, onEvent: (String, JsonObject) -> Unit): Boolean =
        withContext(Dispatchers.IO) {
            val c = conn() ?: throw IOException("VPS Runner belum terhubung")
            val url = (c.base + path).toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            val req = Request.Builder().url(url)
                .header("Authorization", "Bearer ${c.token}")
                .header("ngrok-skip-browser-warning", "1")
                .header("Accept", "text/event-stream")
                .header("Cache-Control", "no-cache")
                .build()
            val call = sseClient.newCall(req)
            val handle = coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { call.cancel() }
            try {
                call.execute().use { r ->
                    if (!r.isSuccessful || r.body?.contentType()?.subtype != "event-stream") return@withContext false
                    health.value = Health.OK
                    val src = r.body!!.source()
                    var event = "message"
                    val data = StringBuilder()
                    while (true) {
                        val line = src.readUtf8Line() ?: break
                        when {
                            line.isEmpty() -> {
                                if (data.isNotEmpty()) {
                                    val obj = runCatching { LlmJson.parseToJsonElement(data.toString()) as? JsonObject }.getOrNull()
                                    if (obj != null) onEvent(event, obj)
                                }
                                event = "message"
                                data.clear()
                            }
                            line.startsWith(":") -> Unit
                            line.startsWith("event:") -> event = line.substring(6).trim()
                            line.startsWith("data:") -> {
                                if (data.isNotEmpty()) data.append('\n')
                                data.append(line.substring(5).removePrefix(" "))
                            }
                        }
                    }
                    true
                }
            } finally {
                handle?.dispose()
            }
        }

    /** Kesehatan koneksi dari panggilan terakhir — tanpa permintaan tambahan (hemat kuota tunnel). */
    enum class Health { UNKNOWN, OK, DOWN }
    val health = kotlinx.coroutines.flow.MutableStateFlow(Health.UNKNOWN)

    /** null bila runner belum dihubungkan / dimatikan. */
    suspend fun conn(): Conn? {
        val s = tools.getMcpServer(RunnerConnector.SERVER_ID) ?: return null
        if (!s.enabled) return null
        val token = ProviderRepository.parseHeaderLines(s.headers)["Authorization"]?.removePrefix("Bearer ")?.trim() ?: return null
        return Conn(s.url.trim().removeSuffix("/").removeSuffix("/mcp"), token)
    }

    suspend fun isConnected(): Boolean = conn() != null

    private suspend fun call(method: String, path: String, query: Map<String, String> = emptyMap(), body: RequestBody? = null): JsonObject =
        withContext(Dispatchers.IO) {
            val c = conn() ?: throw IOException("VPS Runner belum terhubung")
            val url = (c.base + path).toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
            val req = Request.Builder().url(url)
                .header("Authorization", "Bearer ${c.token}")
                .header("ngrok-skip-browser-warning", "1")
                .method(method, body ?: if (method == "POST") "{}".toRequestBody(JSON) else null)
                .build()
            val response = try {
                client.newCall(req).execute()
            } catch (e: IOException) {
                health.value = Health.DOWN
                throw e
            }
            response.use { r ->
                val text = r.body?.string().orEmpty()
                val obj = runCatching { LlmJson.parseToJsonElement(text) as? JsonObject }.getOrNull()
                // Tersambung = server runner menjawab (JSON). Halaman error tunnel (HTML) = putus.
                health.value = if (obj != null) Health.OK else Health.DOWN
                if (!r.isSuccessful) {
                    val msg = obj?.str("error") ?: text.take(200)
                    throw IOException(
                        when (r.code) {
                            530, 1033, 502 -> "Runner tidak bisa dihubungi (HTTP ${r.code}). Jalankan 9runner di VPS & tempel kode sambung terbaru."
                            401 -> "Token runner ditolak. Sambungkan ulang di Pengaturan → VPS Runner."
                            404 -> if (msg.contains("endpoint")) "Runner versi lama — jalankan 9runner update di VPS." else msg
                            else -> "HTTP ${r.code}: $msg"
                        }
                    )
                }
                obj ?: JsonObject(emptyMap())
            }
        }

    private fun json(o: Map<String, Any?>): RequestBody = toJson(o).toString().toRequestBody(JSON)

    /** Isi biner dari endpoint runner (kanvas file: /api/render, /api/thumb, /api/raw). */
    suspend fun bytes(path: String, query: Map<String, String>): ByteArray = withContext(Dispatchers.IO) {
        val c = conn() ?: throw IOException("VPS Runner belum terhubung")
        val url = (c.base + path).toHttpUrl().newBuilder().apply { query.forEach { (k, v) -> addQueryParameter(k, v) } }.build()
        val req = Request.Builder().url(url).header("Authorization", "Bearer ${c.token}").build()
        client.newCall(req).execute().use { r ->
            val body = r.body?.bytes() ?: ByteArray(0)
            if (!r.isSuccessful) {
                val msg = runCatching { (LlmJson.parseToJsonElement(String(body)) as? JsonObject)?.str("error") }.getOrNull()
                throw IOException(
                    if (r.code == 404 && (msg == null || msg == "endpoint tidak dikenal"))
                        "Runner di VPS masih versi lama, belum punya kanvas.\nJalankan 9runner update di Termux, lalu ketuk Coba lagi."
                    else msg ?: "HTTP ${r.code}"
                )
            }
            body
        }
    }

    suspend fun rawCall(method: String, path: String, query: Map<String, String>, body: Map<String, Any?>?): JsonObject =
        call(method, path, query, body?.let { json(it) })

    suspend fun info() = call("GET", "/api/info")
    suspend fun job(id: String, tail: Int = 8000) = call("GET", "/api/job", mapOf("id" to id, "tail" to tail.toString()))
    suspend fun live(ws: String) = call("GET", "/api/live", mapOf("ws" to ws))
    suspend fun stopJob(id: String) = call("POST", "/api/job/stop", body = json(mapOf("id" to id)))
    suspend fun action(action: String) = call("POST", "/api/action", body = json(mapOf("action" to action)))
    suspend fun workspaces() = call("GET", "/api/workspaces")
    suspend fun files(ws: String, path: String) = call("GET", "/api/files", mapOf("ws" to ws, "path" to path))
    suspend fun link(ws: String, path: String) = call("GET", "/api/link", mapOf("ws" to ws, "path" to path))
    suspend fun delete(ws: String, path: String) = call("POST", "/api/delete", body = json(mapOf("ws" to ws, "path" to path)))
    suspend fun exec(ws: String, command: String) = call("POST", "/api/exec", body = json(mapOf("ws" to ws, "command" to command, "wait" to 20)))
    suspend fun tasks() = call("GET", "/api/tasks", mapOf("limit" to "40"))
    suspend fun task(id: String) = call("GET", "/api/tasks/$id")
    suspend fun cancelTask(id: String) = call("POST", "/api/tasks/$id/cancel")
    suspend fun schedules() = call("GET", "/api/schedules")
    suspend fun deleteSchedule(id: String) = call("POST", "/api/schedules/delete", body = json(mapOf("id" to id)))
    suspend fun addSchedule(fields: Map<String, Any?>) = call("POST", "/api/schedules", body = json(fields))
    suspend fun pushAgentConfig(fields: Map<String, Any?>) = call("POST", "/api/agent-config", body = json(fields))
    suspend fun telegramStatus() = call("GET", "/api/telegram")
    suspend fun telegramSetup(fields: Map<String, Any?>) = call("POST", "/api/telegram", body = json(fields))
    suspend fun startTask(fields: Map<String, Any?>) = call("POST", "/api/tasks", body = json(fields))

    /** Unggah file ke workspace (ws "_uploads" → /uploads di semua container). Mengembalikan path di container. */
    /** Suara dari VPS dengan nada per ekspresi (rate "+8%", pitch "+10Hz"); voice "clone:<nama>" = suara kloning. */
    suspend fun ttsAudio(text: String, voice: String, rate: String = "", pitch: String = ""): Pair<ByteArray, String>? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val c = conn() ?: return@withContext null
            val json = kotlinx.serialization.json.buildJsonObject {
                put("text", kotlinx.serialization.json.JsonPrimitive(text)); put("voice", kotlinx.serialization.json.JsonPrimitive(voice))
                put("rate", kotlinx.serialization.json.JsonPrimitive(rate)); put("pitch", kotlinx.serialization.json.JsonPrimitive(pitch))
            }.toString()
            val req = okhttp3.Request.Builder().url(c.base + "/api/tts")
                .header("Authorization", "Bearer ${c.token}")
                .post(json.toRequestBody("application/json".toMediaType())).build()
            runCatching {
                client.newCall(req).execute().use { r ->
                    val type = r.header("Content-Type").orEmpty()
                    if (r.isSuccessful && type.startsWith("audio")) r.body?.bytes()?.let { it to type } else null
                }
            }.getOrNull()
        }

    /** Suara natural dari VPS (edge-tts) → MP3, atau null bila VPS belum mendukung. */
    suspend fun ttsMp3(text: String, voice: String): ByteArray? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val c = conn() ?: return@withContext null
        val json = kotlinx.serialization.json.buildJsonObject {
            put("text", kotlinx.serialization.json.JsonPrimitive(text)); put("voice", kotlinx.serialization.json.JsonPrimitive(voice))
        }.toString()
        val req = okhttp3.Request.Builder().url(c.base + "/api/tts")
            .header("Authorization", "Bearer ${c.token}")
            .post(json.toRequestBody("application/json".toMediaType())).build()
        runCatching {
            client.newCall(req).execute().use { r ->
                if (r.isSuccessful && r.header("Content-Type").orEmpty().startsWith("audio")) r.body?.bytes() else null
            }
        }.getOrNull()
    }

    suspend fun upload(file: File, ws: String, path: String): String {
        val body = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = file.length()
            override fun writeTo(sink: BufferedSink) {
                file.source().use { sink.writeAll(it) }
            }
        }
        return call("POST", "/api/upload", mapOf("ws" to ws, "path" to path), body).str("path").orEmpty()
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        fun toJson(v: Any?): JsonElement = when (v) {
            null -> kotlinx.serialization.json.JsonNull
            is JsonElement -> v
            is String -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to toJson(x) })
            is List<*> -> JsonArray(v.map { toJson(it) })
            else -> JsonPrimitive(v.toString())
        }
    }
}

// Pembantu baca JSON longgar untuk UI.
fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
fun JsonObject.num(k: String): Double = (this[k] as? JsonPrimitive)?.let { it.doubleOrNull ?: it.contentOrNull?.toDoubleOrNull() } ?: 0.0
fun JsonObject.long(k: String): Long = (this[k] as? JsonPrimitive)?.longOrNull ?: num(k).toLong()
fun JsonObject.bool(k: String): Boolean = (this[k] as? JsonPrimitive)?.booleanOrNull == true
fun JsonObject.obj(k: String): JsonObject? = this[k] as? JsonObject
fun JsonObject.arr(k: String): List<JsonElement> = (this[k] as? JsonArray).orEmpty()
fun JsonObject.objs(k: String): List<JsonObject> = arr(k).mapNotNull { it as? JsonObject }
