package com.ninedroid.app.domain.router

import com.ninedroid.app.domain.llm.LlmHttpException
import com.ninedroid.app.domain.llm.StreamingLlmClient

enum class FailureKind(val label: String) {
    RATE_LIMIT("Rate limit (429)"),
    AUTH("Unauthorized"),
    QUOTA("Kuota habis (402)"),
    SERVER("Server error"),
    NETWORK("Timeout / jaringan"),
    BAD_REQUEST("Request ditolak"),
    UNKNOWN("Error tidak dikenal")
}

data class Failure(
    val kind: FailureKind,
    val httpCode: Int?,
    val message: String,
    val retryAfterSeconds: Long?
) {
    /** Kegagalan yang disebabkan key/provider -> pantas di-fallback dengan penalti. */
    val penalizesKey: Boolean
        get() = kind != FailureKind.BAD_REQUEST && kind != FailureKind.UNKNOWN
}

object FailureClassifier {

    fun classify(t: Throwable): Failure {
        if (t is LlmHttpException) {
            val lower = t.body.lowercase()
            val isHtml = lower.trimStart().let { it.startsWith("<!doctype") || it.startsWith("<html") }
            if (isHtml) {
                val hint = "Server membalas halaman web (HTML), bukan API. Base URL provider kemungkinan salah — " +
                    "pastikan mengarah ke endpoint API (biasanya diakhiri /v1), bukan alamat website."
                val kind = if (t.code >= 500) FailureKind.SERVER else FailureKind.BAD_REQUEST
                return Failure(kind, t.code, "HTTP ${t.code}. $hint", t.retryAfterSeconds)
            }
            val msg = LlmHttpException.extractMessage(t.body).ifBlank { "HTTP ${t.code}" }
            val kind = when {
                t.code == 429 && (lower.contains("insufficient_quota") || lower.contains("quota exceeded") ||
                    lower.contains("billing")) -> FailureKind.QUOTA
                t.code == 429 -> FailureKind.RATE_LIMIT
                t.code == 401 || t.code == 403 -> FailureKind.AUTH
                t.code == 402 -> FailureKind.QUOTA
                t.code == 408 || t.code == 425 -> FailureKind.NETWORK
                t.code >= 500 -> FailureKind.SERVER
                t.code == 400 && (lower.contains("credit") || lower.contains("balance")) -> FailureKind.QUOTA
                t.code in 400..499 -> FailureKind.BAD_REQUEST
                else -> FailureKind.UNKNOWN
            }
            return Failure(kind, t.code, msg, t.retryAfterSeconds)
        }
        if (t is kotlinx.serialization.SerializationException ||
            (t.message ?: "").let { it.contains("<!DOCTYPE", true) || it.contains("<html", true) }) {
            return Failure(FailureKind.BAD_REQUEST, null,
                "Respons bukan JSON/SSE yang valid. Periksa Base URL provider (biasanya diakhiri /v1).", null)
        }
        if (StreamingLlmClient.isNetworkError(t)) {
            return Failure(FailureKind.NETWORK, null, t.message ?: t.javaClass.simpleName, null)
        }
        return Failure(FailureKind.UNKNOWN, null, t.message ?: t.javaClass.simpleName, null)
    }
}
