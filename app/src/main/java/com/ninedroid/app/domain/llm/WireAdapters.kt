package com.ninedroid.app.domain.llm

import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.data.model.WireFormat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID

internal val LlmJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    explicitNulls = false
}

private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

/** Adapter yang menerjemahkan request generik ke format wire masing-masing provider. */
interface WireAdapter {
    fun buildStreamRequest(endpoint: ResolvedEndpoint, request: LlmRequest): Request
    fun buildTestRequest(endpoint: ResolvedEndpoint): Request
    fun buildModelsRequest(endpoint: ResolvedEndpoint): Request
    fun parseModels(body: String): List<String>
    fun newParser(): StreamParser

    companion object {
        fun forFormat(format: WireFormat): WireAdapter = when (format) {
            WireFormat.OPENAI -> OpenAiAdapter
            WireFormat.ANTHROPIC -> AnthropicAdapter
            WireFormat.GEMINI -> GeminiAdapter
        }
    }
}

/** Parser stateful untuk event SSE. */
interface StreamParser {
    val isDone: Boolean
    fun onEvent(type: String?, data: String): List<StreamEvent>
    fun finish(): List<StreamEvent>
    /** Fallback bila server membalas JSON biasa (non-stream). */
    fun parseComplete(body: String): List<StreamEvent>
}

private fun JsonElement?.obj(): JsonObject? = this as? JsonObject
private fun JsonElement?.arr(): JsonArray? = this as? JsonArray
private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
private fun JsonElement?.int(): Int? = (this as? JsonPrimitive)?.intOrNull

private fun parseArgsObject(arguments: String): JsonObject =
    try {
        LlmJson.parseToJsonElement(arguments.ifBlank { "{}" }) as? JsonObject ?: JsonObject(emptyMap())
    } catch (e: Exception) {
        JsonObject(emptyMap())
    }

private fun Request.Builder.applyHeaders(map: Map<String, String>): Request.Builder {
    map.forEach { (k, v) -> if (k.isNotBlank()) header(k, v) }
    return this
}

private fun throwIfError(obj: JsonObject) {
    val err = obj["error"] ?: return
    if (err is JsonNull) return
    val e = err.obj()
    val code = e?.get("code").int() ?: when (e?.get("type").str() ?: e?.get("status").str()) {
        "rate_limit_error", "RESOURCE_EXHAUSTED" -> 429
        "overloaded_error", "UNAVAILABLE" -> 529
        "authentication_error", "UNAUTHENTICATED" -> 401
        "permission_error", "PERMISSION_DENIED" -> 403
        else -> 500
    }
    throw LlmHttpException(code, obj.toString())
}

// =====================================================================
// OpenAI-compatible (OpenAI, DeepSeek, Groq, OpenRouter, Custom)
// =====================================================================

object OpenAiAdapter : WireAdapter {

    private fun isOpenAiReasoningModel(model: String): Boolean {
        val m = model.lowercase()
        return m.startsWith("o1") || m.startsWith("o3") || m.startsWith("o4") || m.startsWith("gpt-5")
    }

    private fun chatUrl(base: String): String {
        val b = base.trimEnd('/')
        return if (b.endsWith("/chat/completions")) b else "$b/chat/completions"
    }

    private fun modelsUrl(base: String): String {
        val b = base.trimEnd('/').removeSuffix("/chat/completions")
        return "$b/models"
    }

    private fun Request.Builder.auth(endpoint: ResolvedEndpoint): Request.Builder {
        header("Authorization", "Bearer ${endpoint.apiKey}")
        if (endpoint.providerType == ProviderType.OPENROUTER) {
            header("HTTP-Referer", "https://github.com/ninedroid/9droid")
            header("X-Title", "9droid")
        }
        return applyHeaders(endpoint.headers)
    }

    override fun buildStreamRequest(endpoint: ResolvedEndpoint, request: LlmRequest): Request {
        val body = buildJsonObject {
            put("model", endpoint.model)
            put("stream", true)
            if (endpoint.providerType == ProviderType.OPENAI) {
                // Model OpenAI terbaru (o-series, gpt-5) hanya menerima max_completion_tokens
                // dan menolak temperature non-default.
                put("max_completion_tokens", request.maxTokens)
                if (!isOpenAiReasoningModel(endpoint.model)) put("temperature", request.temperature)
                if (request.deepThink && isOpenAiReasoningModel(endpoint.model)) put("reasoning_effort", "high")
            } else {
                put("max_tokens", request.maxTokens)
                put("temperature", request.temperature)
            }
            if (endpoint.providerType.supportsStreamUsage) {
                putJsonObject("stream_options") { put("include_usage", true) }
            }
            if (request.deepThink && endpoint.providerType == ProviderType.OPENROUTER) {
                // OpenRouter menormalkan parameter ini untuk semua model penalaran & mengabaikannya untuk yang lain.
                putJsonObject("reasoning") { put("effort", "high") }
            }
            putJsonArray("messages") {
                request.messages.forEach { m ->
                    when (m) {
                        is LlmMessage.System -> addJsonObject {
                            put("role", "system"); put("content", m.content)
                        }
                        is LlmMessage.User -> addJsonObject {
                            put("role", "user")
                            if (m.attachments.isEmpty()) {
                                put("content", m.content)
                            } else {
                                val nativePdf = endpoint.providerType == ProviderType.OPENAI ||
                                    endpoint.providerType == ProviderType.OPENROUTER
                                putJsonArray("content") {
                                    m.attachments.forEach { a ->
                                        when {
                                            a.kind == LlmAttachmentKind.IMAGE -> addJsonObject {
                                                put("type", "image_url")
                                                putJsonObject("image_url") { put("url", "data:${a.mime};base64,${a.base64}") }
                                            }
                                            nativePdf -> addJsonObject {
                                                put("type", "file")
                                                putJsonObject("file") {
                                                    put("filename", a.name)
                                                    put("file_data", "data:application/pdf;base64,${a.base64}")
                                                }
                                            }
                                            else -> a.pageImages.forEach { page ->
                                                addJsonObject {
                                                    put("type", "image_url")
                                                    putJsonObject("image_url") { put("url", "data:image/jpeg;base64,$page") }
                                                }
                                            }
                                        }
                                    }
                                    addJsonObject { put("type", "text"); put("text", m.content.ifBlank { " " }) }
                                }
                            }
                        }
                        is LlmMessage.Assistant -> addJsonObject {
                            put("role", "assistant")
                            if (m.toolCalls.isEmpty()) {
                                put("content", m.content)
                            } else {
                                if (m.content.isBlank()) put("content", JsonNull) else put("content", m.content)
                                putJsonArray("tool_calls") {
                                    m.toolCalls.forEach { tc ->
                                        addJsonObject {
                                            put("id", tc.id)
                                            put("type", "function")
                                            putJsonObject("function") {
                                                put("name", tc.name)
                                                put("arguments", tc.arguments.ifBlank { "{}" })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        is LlmMessage.ToolResult -> addJsonObject {
                            put("role", "tool")
                            put("tool_call_id", m.toolCallId)
                            put("content", m.content)
                        }
                    }
                }
            }
            if (request.tools.isNotEmpty()) {
                putJsonArray("tools") {
                    request.tools.forEach { t ->
                        addJsonObject {
                            put("type", "function")
                            putJsonObject("function") {
                                put("name", t.name)
                                put("description", t.description)
                                put("parameters", t.parameters)
                            }
                        }
                    }
                }
                put("tool_choice", "auto")
            }
        }
        return Request.Builder()
            .url(chatUrl(endpoint.baseUrl))
            .header("Accept", "text/event-stream")
            .auth(endpoint)
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
    }

    override fun buildTestRequest(endpoint: ResolvedEndpoint): Request =
        Request.Builder().url(modelsUrl(endpoint.baseUrl)).auth(endpoint).get().build()

    override fun buildModelsRequest(endpoint: ResolvedEndpoint): Request = buildTestRequest(endpoint)

    override fun parseModels(body: String): List<String> =
        (LlmJson.parseToJsonElement(body).obj()?.get("data").arr() ?: JsonArray(emptyList()))
            .mapNotNull { it.obj()?.let { o -> o["id"].str()?.also { id -> learnLimits(id, o) } } }
            .sorted()

    override fun newParser(): StreamParser = Parser()

    private class ToolBuilder(var id: String?, var name: String?, val args: StringBuilder = StringBuilder())

    private class Parser : StreamParser {
        private val tools = LinkedHashMap<Int, ToolBuilder>()
        private var finishReason: String? = null
        private var usage: StreamEvent.Usage? = null
        private var finished = false
        override var isDone: Boolean = false
            private set

        override fun onEvent(type: String?, data: String): List<StreamEvent> {
            val trimmed = data.trim()
            if (trimmed.isEmpty()) return emptyList()
            if (trimmed == "[DONE]") {
                isDone = true
                return emptyList()
            }
            val obj = LlmJson.parseToJsonElement(trimmed).obj() ?: return emptyList()
            throwIfError(obj)
            val out = mutableListOf<StreamEvent>()
            obj["usage"].obj()?.let { u ->
                usage = StreamEvent.Usage(
                    u["prompt_tokens"].int() ?: 0,
                    u["completion_tokens"].int() ?: 0,
                    u["prompt_tokens_details"].obj()?.get("cached_tokens").int() ?: u["prompt_cache_hit_tokens"].int() ?: 0
                )
            }
            val choice = obj["choices"].arr()?.firstOrNull().obj() ?: return out
            val delta = choice["delta"].obj() ?: choice["message"].obj()
            if (delta != null) {
                (delta["reasoning_content"].str() ?: delta["reasoning"].str())
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { out += StreamEvent.ReasoningDelta(it) }
                delta["content"].str()?.takeIf { it.isNotEmpty() }?.let { out += StreamEvent.TextDelta(it) }
                delta["tool_calls"].arr()?.forEach { el ->
                    val tc = el.obj() ?: return@forEach
                    val fn = tc["function"].obj()
                    val id = tc["id"].str()
                    val index = tc["index"].int() ?: run {
                        if (id != null && tools.values.none { it.id == id }) tools.size
                        else (tools.keys.maxOrNull() ?: 0)
                    }
                    val b = tools.getOrPut(index) { ToolBuilder(null, null) }
                    if (id != null && b.id == null) b.id = id
                    fn?.get("name").str()?.let { if (b.name.isNullOrEmpty()) b.name = it }
                    fn?.get("arguments")?.let { a ->
                        when (a) {
                            is JsonPrimitive -> a.contentOrNull?.let { b.args.append(it) }
                            is JsonObject -> b.args.append(a.toString())
                            else -> Unit
                        }
                    }
                }
            }
            choice["finish_reason"].str()?.let { finishReason = it }
            return out
        }

        override fun finish(): List<StreamEvent> {
            if (finished) return emptyList()
            finished = true
            val out = mutableListOf<StreamEvent>()
            val calls = tools.values.filter { !it.name.isNullOrBlank() }.map {
                ToolCall(
                    id = it.id ?: "call_${UUID.randomUUID().toString().take(12)}",
                    name = it.name!!,
                    arguments = it.args.toString().ifBlank { "{}" }
                )
            }
            if (calls.isNotEmpty()) out += StreamEvent.ToolCalls(calls)
            usage?.let { out += it }
            out += StreamEvent.Finished(finishReason)
            return out
        }

        override fun parseComplete(body: String): List<StreamEvent> {
            val out = onEvent(null, body).toMutableList()
            isDone = true
            out += finish()
            return out
        }
    }
}

// =====================================================================
// Anthropic Messages API (native)
// =====================================================================

object AnthropicAdapter : WireAdapter {

    private fun url(base: String, path: String): String {
        val b = base.trimEnd('/')
        val withVersion = if (b.endsWith("/v1")) b else "$b/v1"
        return withVersion + path
    }

    private fun Request.Builder.auth(endpoint: ResolvedEndpoint): Request.Builder {
        header("x-api-key", endpoint.apiKey)
        header("anthropic-version", "2023-06-01")
        return applyHeaders(endpoint.headers)
    }

    override fun buildStreamRequest(endpoint: ResolvedEndpoint, request: LlmRequest): Request {
        val system = request.messages.filterIsInstance<LlmMessage.System>().joinToString("\n\n") { it.content }

        // Bangun daftar (role, blocks) lalu gabungkan role yang berurutan.
        val turns = mutableListOf<Pair<String, MutableList<JsonObject>>>()
        fun push(role: String, block: JsonObject) {
            val last = turns.lastOrNull()
            if (last != null && last.first == role) last.second += block
            else turns += role to mutableListOf(block)
        }
        request.messages.forEach { m ->
            when (m) {
                is LlmMessage.System -> Unit
                is LlmMessage.User -> {
                    m.attachments.forEach { a ->
                        push("user", buildJsonObject {
                            put("type", if (a.kind == LlmAttachmentKind.IMAGE) "image" else "document")
                            putJsonObject("source") {
                                put("type", "base64")
                                put("media_type", if (a.kind == LlmAttachmentKind.IMAGE) a.mime else "application/pdf")
                                put("data", a.base64)
                            }
                        })
                    }
                    push("user", buildJsonObject {
                        put("type", "text"); put("text", m.content.ifBlank { " " })
                    })
                }
                is LlmMessage.Assistant -> {
                    if (m.content.isNotBlank()) push("assistant", buildJsonObject {
                        put("type", "text"); put("text", m.content)
                    })
                    m.toolCalls.forEach { tc ->
                        push("assistant", buildJsonObject {
                            put("type", "tool_use")
                            put("id", tc.id)
                            put("name", tc.name)
                            put("input", parseArgsObject(tc.arguments))
                        })
                    }
                    if (m.content.isBlank() && m.toolCalls.isEmpty()) push("assistant", buildJsonObject {
                        put("type", "text"); put("text", " ")
                    })
                }
                is LlmMessage.ToolResult -> push("user", buildJsonObject {
                    put("type", "tool_result")
                    put("tool_use_id", m.toolCallId)
                    put("content", m.content)
                })
            }
        }

        val body = buildJsonObject {
            put("model", endpoint.model)
            put("max_tokens", request.maxTokens)
            put("temperature", request.temperature.coerceIn(0f, 1f))
            put("stream", true)
            // Prompt caching: instruksi sistem, daftar tool, dan percakapan sejauh ini ditandai agar
            // langkah berikutnya tidak memproses ulang awalan yang sama (lebih cepat & ±90% lebih murah).
            val ephemeral = buildJsonObject { put("type", "ephemeral") }
            if (system.isNotBlank()) putJsonArray("system") {
                addJsonObject { put("type", "text"); put("text", system); put("cache_control", ephemeral) }
            }
            putJsonArray("messages") {
                turns.forEachIndexed { ti, (role, blocks) ->
                    val marked = if (ti == turns.lastIndex && blocks.isNotEmpty()) {
                        blocks.dropLast(1) + JsonObject(blocks.last() + ("cache_control" to ephemeral))
                    } else blocks
                    addJsonObject {
                        put("role", role)
                        put("content", JsonArray(marked))
                    }
                }
            }
            if (request.tools.isNotEmpty()) {
                putJsonArray("tools") {
                    request.tools.forEachIndexed { i, t ->
                        addJsonObject {
                            put("name", t.name)
                            put("description", t.description)
                            put("input_schema", t.parameters)
                            if (i == request.tools.lastIndex) put("cache_control", ephemeral)
                        }
                    }
                }
            }
        }
        return Request.Builder()
            .url(url(endpoint.baseUrl, "/messages"))
            .header("Accept", "text/event-stream")
            .auth(endpoint)
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
    }

    override fun buildTestRequest(endpoint: ResolvedEndpoint): Request =
        Request.Builder().url(url(endpoint.baseUrl, "/models")).auth(endpoint).get().build()

    override fun buildModelsRequest(endpoint: ResolvedEndpoint): Request =
        Request.Builder().url(url(endpoint.baseUrl, "/models?limit=100")).auth(endpoint).get().build()

    override fun parseModels(body: String): List<String> =
        (LlmJson.parseToJsonElement(body).obj()?.get("data").arr() ?: JsonArray(emptyList()))
            .mapNotNull { it.obj()?.let { o -> o["id"].str()?.also { id -> learnLimits(id, o) } } }

    override fun newParser(): StreamParser = Parser()

    private class Block(val type: String, val id: String?, val name: String?, val json: StringBuilder = StringBuilder())

    private class Parser : StreamParser {
        private val blocks = HashMap<Int, Block>()
        private val order = mutableListOf<Int>()
        private var inputTokens = 0
        private var outputTokens = 0
        private var cacheRead = 0
        private var stopReason: String? = null
        private var finished = false
        override var isDone: Boolean = false
            private set

        override fun onEvent(type: String?, data: String): List<StreamEvent> {
            if (data.isBlank()) return emptyList()
            val obj = LlmJson.parseToJsonElement(data).obj() ?: return emptyList()
            val out = mutableListOf<StreamEvent>()
            when (obj["type"].str() ?: type) {
                "error" -> throwIfError(obj)
                "message_start" -> {
                    val usage = obj["message"].obj()?.get("usage").obj()
                    // Token setara tagihan: tulis cache ×1,25, baca cache ×0,1.
                    inputTokens = (usage?.get("input_tokens").int() ?: 0) +
                        ((usage?.get("cache_creation_input_tokens").int() ?: 0) * 5 / 4) +
                        ((usage?.get("cache_read_input_tokens").int() ?: 0) / 10)
                    cacheRead = usage?.get("cache_read_input_tokens").int() ?: 0
                    outputTokens = usage?.get("output_tokens").int() ?: outputTokens
                }
                "content_block_start" -> {
                    val idx = obj["index"].int() ?: 0
                    val cb = obj["content_block"].obj()
                    val t = cb?.get("type").str() ?: "text"
                    blocks[idx] = Block(t, cb?.get("id").str(), cb?.get("name").str())
                    order += idx
                    cb?.get("text").str()?.takeIf { it.isNotEmpty() }?.let { out += StreamEvent.TextDelta(it) }
                }
                "content_block_delta" -> {
                    val idx = obj["index"].int() ?: 0
                    val d = obj["delta"].obj()
                    when (d?.get("type").str()) {
                        "text_delta" -> d?.get("text").str()?.let { out += StreamEvent.TextDelta(it) }
                        "thinking_delta" -> d?.get("thinking").str()?.let { out += StreamEvent.ReasoningDelta(it) }
                        "input_json_delta" -> d?.get("partial_json").str()?.let { blocks[idx]?.json?.append(it) }
                    }
                }
                "message_delta" -> {
                    obj["delta"].obj()?.get("stop_reason").str()?.let { stopReason = it }
                    obj["usage"].obj()?.get("output_tokens").int()?.let { outputTokens = it }
                }
                "message_stop" -> isDone = true
            }
            return out
        }

        override fun finish(): List<StreamEvent> {
            if (finished) return emptyList()
            finished = true
            val out = mutableListOf<StreamEvent>()
            val calls = order.mapNotNull { blocks[it] }
                .filter { it.type == "tool_use" && !it.name.isNullOrBlank() }
                .map {
                    ToolCall(
                        id = it.id ?: "toolu_${UUID.randomUUID().toString().take(12)}",
                        name = it.name!!,
                        arguments = it.json.toString().ifBlank { "{}" }
                    )
                }
            if (calls.isNotEmpty()) out += StreamEvent.ToolCalls(calls)
            out += StreamEvent.Usage(inputTokens, outputTokens, cacheRead)
            out += StreamEvent.Finished(stopReason)
            return out
        }

        override fun parseComplete(body: String): List<StreamEvent> {
            val obj = LlmJson.parseToJsonElement(body).obj() ?: return finish()
            throwIfError(obj)
            val out = mutableListOf<StreamEvent>()
            obj["content"].arr()?.forEachIndexed { i, el ->
                val cb = el.obj() ?: return@forEachIndexed
                when (cb["type"].str()) {
                    "text" -> cb["text"].str()?.let { out += StreamEvent.TextDelta(it) }
                    "thinking" -> cb["thinking"].str()?.let { out += StreamEvent.ReasoningDelta(it) }
                    "tool_use" -> {
                        blocks[i] = Block("tool_use", cb["id"].str(), cb["name"].str(),
                            StringBuilder(cb["input"]?.toString() ?: "{}"))
                        order += i
                    }
                }
            }
            val usage = obj["usage"].obj()
            inputTokens = usage?.get("input_tokens").int() ?: 0
            outputTokens = usage?.get("output_tokens").int() ?: 0
            stopReason = obj["stop_reason"].str()
            isDone = true
            out += finish()
            return out
        }
    }
}

// =====================================================================
// Google Gemini (native generateContent)
// =====================================================================

object GeminiAdapter : WireAdapter {

    private fun Request.Builder.auth(endpoint: ResolvedEndpoint): Request.Builder {
        header("x-goog-api-key", endpoint.apiKey)
        return applyHeaders(endpoint.headers)
    }

    override fun buildStreamRequest(endpoint: ResolvedEndpoint, request: LlmRequest): Request {
        val system = request.messages.filterIsInstance<LlmMessage.System>().joinToString("\n\n") { it.content }
        val turns = mutableListOf<Pair<String, MutableList<JsonObject>>>()
        fun push(role: String, part: JsonObject) {
            val last = turns.lastOrNull()
            if (last != null && last.first == role) last.second += part
            else turns += role to mutableListOf(part)
        }
        request.messages.forEach { m ->
            when (m) {
                is LlmMessage.System -> Unit
                is LlmMessage.User -> {
                    m.attachments.forEach { a ->
                        push("user", buildJsonObject {
                            putJsonObject("inlineData") {
                                put("mimeType", if (a.kind == LlmAttachmentKind.IMAGE) a.mime else "application/pdf")
                                put("data", a.base64)
                            }
                        })
                    }
                    push("user", buildJsonObject { put("text", m.content.ifBlank { " " }) })
                }
                is LlmMessage.Assistant -> {
                    if (m.content.isNotBlank()) push("model", buildJsonObject { put("text", m.content) })
                    m.toolCalls.forEach { tc ->
                        push("model", buildJsonObject {
                            putJsonObject("functionCall") {
                                put("name", tc.name)
                                put("args", parseArgsObject(tc.arguments))
                            }
                            tc.thoughtSignature?.let { put("thoughtSignature", it) }
                        })
                    }
                    if (m.content.isBlank() && m.toolCalls.isEmpty()) push("model", buildJsonObject { put("text", " ") })
                }
                is LlmMessage.ToolResult -> push("user", buildJsonObject {
                    putJsonObject("functionResponse") {
                        put("name", m.toolName)
                        putJsonObject("response") { put("result", m.content) }
                    }
                })
            }
        }
        val body = buildJsonObject {
            putJsonArray("contents") {
                turns.forEach { (role, parts) ->
                    addJsonObject {
                        put("role", role)
                        put("parts", JsonArray(parts))
                    }
                }
            }
            if (system.isNotBlank()) {
                putJsonObject("systemInstruction") {
                    putJsonArray("parts") { addJsonObject { put("text", system) } }
                }
            }
            if (request.tools.isNotEmpty()) {
                putJsonArray("tools") {
                    addJsonObject {
                        putJsonArray("functionDeclarations") {
                            request.tools.forEach { t ->
                                addJsonObject {
                                    put("name", t.name)
                                    put("description", t.description)
                                    put("parameters", Schema.forGemini(t.parameters))
                                }
                            }
                        }
                    }
                }
            }
            putJsonObject("generationConfig") {
                put("temperature", request.temperature)
                put("maxOutputTokens", request.maxTokens)
                val m = endpoint.model.lowercase()
                if (request.deepThink && (m.contains("2.5") || m.contains("gemini-3"))) {
                    putJsonObject("thinkingConfig") { put("thinkingBudget", 12_000) }
                }
            }
        }
        val base = endpoint.baseUrl.trimEnd('/')
        val model = endpoint.model.removePrefix("models/")
        return Request.Builder()
            .url("$base/models/$model:streamGenerateContent?alt=sse")
            .header("Accept", "text/event-stream")
            .auth(endpoint)
            .post(body.toString().toRequestBody(JSON_MEDIA))
            .build()
    }

    override fun buildTestRequest(endpoint: ResolvedEndpoint): Request =
        Request.Builder().url(endpoint.baseUrl.trimEnd('/') + "/models?pageSize=1").auth(endpoint).get().build()

    override fun buildModelsRequest(endpoint: ResolvedEndpoint): Request =
        Request.Builder().url(endpoint.baseUrl.trimEnd('/') + "/models?pageSize=200").auth(endpoint).get().build()

    override fun parseModels(body: String): List<String> =
        (LlmJson.parseToJsonElement(body).obj()?.get("models").arr() ?: JsonArray(emptyList()))
            .mapNotNull { el ->
                val o = el.obj() ?: return@mapNotNull null
                val methods = o["supportedGenerationMethods"].arr()?.mapNotNull { it.str() }.orEmpty()
                if (methods.isNotEmpty() && "generateContent" !in methods) null
                else o["name"].str()?.removePrefix("models/")?.also { learnLimits(it, o) }
            }

    override fun newParser(): StreamParser = Parser()

    private class Parser : StreamParser {
        private val calls = mutableListOf<ToolCall>()
        private var usage: StreamEvent.Usage? = null
        private var finishReason: String? = null
        private var finished = false
        override var isDone: Boolean = false
            private set

        private fun handleChunk(obj: JsonObject, out: MutableList<StreamEvent>) {
            throwIfError(obj)
            obj["usageMetadata"].obj()?.let { u ->
                usage = StreamEvent.Usage(
                    u["promptTokenCount"].int() ?: 0,
                    (u["candidatesTokenCount"].int() ?: 0) + (u["thoughtsTokenCount"].int() ?: 0),
                    u["cachedContentTokenCount"].int() ?: 0
                )
            }
            val cand = obj["candidates"].arr()?.firstOrNull().obj() ?: return
            cand["finishReason"].str()?.let { finishReason = it }
            cand["content"].obj()?.get("parts").arr()?.forEach { el ->
                val part = el.obj() ?: return@forEach
                val isThought = (part["thought"] as? JsonPrimitive)?.contentOrNull == "true"
                part["text"].str()?.takeIf { it.isNotEmpty() }?.let {
                    out += if (isThought) StreamEvent.ReasoningDelta(it) else StreamEvent.TextDelta(it)
                }
                part["functionCall"].obj()?.let { fc ->
                    calls += ToolCall(
                        id = "gem_${UUID.randomUUID().toString().take(12)}",
                        name = fc["name"].str() ?: "unknown",
                        arguments = fc["args"]?.toString() ?: "{}",
                        thoughtSignature = part["thoughtSignature"].str()
                    )
                }
            }
        }

        override fun onEvent(type: String?, data: String): List<StreamEvent> {
            if (data.isBlank()) return emptyList()
            val el = LlmJson.parseToJsonElement(data)
            val out = mutableListOf<StreamEvent>()
            when (el) {
                is JsonObject -> handleChunk(el, out)
                is JsonArray -> el.forEach { it.obj()?.let { o -> handleChunk(o, out) } }
                else -> Unit
            }
            return out
        }

        override fun finish(): List<StreamEvent> {
            if (finished) return emptyList()
            finished = true
            val out = mutableListOf<StreamEvent>()
            if (calls.isNotEmpty()) out += StreamEvent.ToolCalls(calls.toList())
            usage?.let { out += it }
            out += StreamEvent.Finished(finishReason)
            return out
        }

        override fun parseComplete(body: String): List<StreamEvent> {
            val out = onEvent(null, body).toMutableList()
            isDone = true
            out += finish()
            return out
        }
    }
}

/** Helper builder JSON Schema sederhana (kompatibel OpenAI, Anthropic & Gemini). */
object Schema {
    fun obj(required: List<String>, vararg props: Pair<String, JsonObject>): JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") { props.forEach { (k, v) -> put(k, v) } }
        if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(it) } }
    }

    fun string(description: String, enum: List<String>? = null): JsonObject = buildJsonObject {
        put("type", "string")
        put("description", description)
        if (enum != null) put("enum", buildJsonArray { enum.forEach { add(it) } })
    }

    fun number(description: String): JsonObject = buildJsonObject {
        put("type", "number")
        put("description", description)
    }

    fun boolean(description: String): JsonObject = buildJsonObject {
        put("type", "boolean")
        put("description", description)
    }

    private val geminiKeys = setOf(
        "type", "description", "properties", "required", "items", "enum", "format",
        "nullable", "minimum", "maximum", "minItems", "maxItems", "title"
    )

    /** Gemini hanya menerima subset OpenAPI schema — buang kunci yang tidak didukung (mis. dari MCP). */
    fun forGemini(schema: JsonObject): JsonObject {
        fun clean(el: JsonElement): JsonElement = when (el) {
            is JsonObject -> JsonObject(
                el.filterKeys { it in geminiKeys }.mapValues { (k, v) ->
                    when (k) {
                        "properties" -> (v as? JsonObject)?.let { props -> JsonObject(props.mapValues { clean(it.value) }) } ?: v
                        "items" -> clean(v)
                        "type" -> if (v is JsonArray) (v.firstOrNull { it.str() != "null" } ?: JsonPrimitive("string")) else v
                        else -> v
                    }
                }
            )
            else -> el
        }
        val cleaned = clean(schema) as JsonObject
        val props = cleaned["properties"] as? JsonObject
        return if (cleaned["type"].str() == "object" && (props == null || props.isEmpty())) {
            // Gemini menolak object tanpa properti.
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") { put("input", string("Input opsional (JSON)")) }
            }
        } else cleaned
    }
}

/** Banyak penyedia menyertakan batas konteks & output di daftar modelnya (nama kolomnya berbeda-beda). */
private fun learnLimits(id: String, o: JsonObject) {
    val top = o["top_provider"].obj()
    fun pick(vararg keys: String) = keys.firstNotNullOfOrNull { k -> o[k].int() ?: top?.get(k).int() }
    com.ninedroid.app.domain.pricing.PricingCatalog.learn(
        id,
        context = pick("context_length", "context_window", "max_context_length", "max_model_len", "max_input_tokens", "inputTokenLimit"),
        output = pick("max_completion_tokens", "max_output_tokens", "outputTokenLimit")
    )
}
