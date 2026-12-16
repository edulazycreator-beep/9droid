package com.ninedroid.app.domain.llm

import com.ninedroid.app.data.model.ProviderType
import kotlinx.serialization.json.JsonObject
import java.io.IOException

data class ToolCall(
    val id: String,
    val name: String,
    val arguments: String,
    /** Gemini: thoughtSignature yang wajib dikembalikan bersama functionCall. */
    val thoughtSignature: String? = null
)

sealed interface LlmMessage {
    data class System(val content: String) : LlmMessage
    data class User(val content: String, val attachments: List<LlmAttachment> = emptyList()) : LlmMessage
    data class Assistant(val content: String, val toolCalls: List<ToolCall> = emptyList()) : LlmMessage
    data class ToolResult(val toolCallId: String, val toolName: String, val content: String) : LlmMessage
}

enum class LlmAttachmentKind { IMAGE, PDF }

/** Lampiran siap kirim (base64). [pageImages] = render halaman PDF untuk provider tanpa dukungan PDF native. */
data class LlmAttachment(
    val kind: LlmAttachmentKind,
    val mime: String,
    val name: String,
    val base64: String,
    val pageImages: List<String> = emptyList()
)

data class ToolSpec(
    val name: String,
    val description: String,
    val parameters: JsonObject
)

data class LlmRequest(
    val messages: List<LlmMessage>,
    val tools: List<ToolSpec> = emptyList(),
    val temperature: Float = 0.7f,
    val maxTokens: Int = 4096,
    /** Mode "Berpikir dalam": minta penalaran panjang pada model yang mendukung. */
    val deepThink: Boolean = false
)

/** Endpoint siap pakai hasil resolusi Router (key + provider + model). */
data class ResolvedEndpoint(
    val keyId: String,
    val keyAlias: String,
    val providerId: String,
    val providerName: String,
    val providerType: ProviderType,
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val headers: Map<String, String>
)

sealed interface StreamEvent {
    data class TextDelta(val text: String) : StreamEvent
    data class ReasoningDelta(val text: String) : StreamEvent
    data class ToolCalls(val calls: List<ToolCall>) : StreamEvent
    /** [cachedTokens] = token prompt yang dibaca dari cache penyedia (lebih murah & cepat). */
    data class Usage(val promptTokens: Int, val completionTokens: Int, val cachedTokens: Int = 0) : StreamEvent
    data class Finished(val reason: String?) : StreamEvent
}

class LlmHttpException(
    val code: Int,
    val body: String,
    val retryAfterSeconds: Long? = null
) : IOException("HTTP $code: ${extractMessage(body)}") {
    companion object {
        private val messageRegex = Regex("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

        fun extractMessage(body: String): String {
            val m = messageRegex.find(body)?.groupValues?.getOrNull(1)
            return (m ?: body).replace("\\n", " ").replace("\\\"", "\"").take(240)
        }
    }
}

data class KeyTestResult(
    val keyId: String,
    val keyAlias: String,
    val providerName: String,
    val httpCode: Int?,
    val ok: Boolean,
    val latencyMs: Long,
    val message: String
)
