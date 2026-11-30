package com.ninedroid.app.domain.llm

import com.ninedroid.app.data.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.sse.EventSource
import okhttp3.sse.EventSourceListener
import okhttp3.sse.EventSources
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/**
 * Klien LLM berbasis Server-Sent Events (okhttp-sse) untuk format
 * OpenAI-compatible, Anthropic native, dan Gemini native.
 */
class StreamingLlmClient(
    private val baseClient: OkHttpClient,
    private val settings: SettingsRepository
) {

    private fun client(): OkHttpClient {
        val timeout = settings.current.requestTimeoutSec.coerceIn(15, 600).toLong()
        return baseClient.newBuilder()
            .readTimeout(timeout, TimeUnit.SECONDS)
            .callTimeout(timeout * 3, TimeUnit.SECONDS)
            .build()
    }

    fun stream(endpoint: ResolvedEndpoint, request: LlmRequest): Flow<StreamEvent> = callbackFlow {
        val adapter = WireAdapter.forFormat(endpoint.providerType.wireFormat)
        val parser = adapter.newParser()
        val httpRequest = adapter.buildStreamRequest(endpoint, request)

        val listener = object : EventSourceListener() {
            override fun onEvent(eventSource: EventSource, id: String?, type: String?, data: String) {
                try {
                    parser.onEvent(type, data).forEach { trySend(it) }
                    if (parser.isDone) {
                        parser.finish().forEach { trySend(it) }
                        close()
                        eventSource.cancel()
                    }
                } catch (e: Exception) {
                    close(e)
                    eventSource.cancel()
                }
            }

            override fun onClosed(eventSource: EventSource) {
                try {
                    parser.finish().forEach { trySend(it) }
                    close()
                } catch (e: Exception) {
                    close(e)
                }
            }

            override fun onFailure(eventSource: EventSource, t: Throwable?, response: Response?) {
                if (response != null && !response.isSuccessful) {
                    val body = runCatching { response.body?.string() }.getOrNull().orEmpty()
                    val retryAfter = response.header("Retry-After")?.trim()?.toLongOrNull()
                        ?: response.header("x-ratelimit-reset-requests")?.let { parseResetHeader(it) }
                    close(LlmHttpException(response.code, body, retryAfter))
                    return
                }
                if (response != null && response.isSuccessful && t is IllegalStateException &&
                    t.message?.contains("content-type", ignoreCase = true) == true
                ) {
                    // Server membalas JSON biasa (non-SSE). Parse sebagai respons lengkap.
                    try {
                        val body = response.body?.string().orEmpty()
                        parser.parseComplete(body).forEach { trySend(it) }
                        close()
                    } catch (e: Exception) {
                        close(e)
                    }
                    return
                }
                close(t ?: IOException("Koneksi stream terputus"))
            }
        }

        val eventSource = EventSources.createFactory(client()).newEventSource(httpRequest, listener)
        awaitClose { eventSource.cancel() }
    }.flowOn(Dispatchers.IO)

    /** Health check ringan (GET /models) tanpa memakan token. */
    suspend fun testKey(endpoint: ResolvedEndpoint): Pair<Int, String> {
        val r = probe(endpoint)
        return r.code to r.message
    }

    /** Hasil probe lengkap, termasuk apakah server membalas halaman web (HTML). */
    data class ProbeResult(val code: Int, val message: String, val html: Boolean) {
        val ok: Boolean get() = code in 200..299 && !html
        /** Tanda kuat bahwa Base URL salah (bukan masalah key). */
        val wrongBaseUrl: Boolean get() = html || code == 404 || code == 405
    }

    suspend fun probe(endpoint: ResolvedEndpoint): ProbeResult = withContext(Dispatchers.IO) {
        val adapter = WireAdapter.forFormat(endpoint.providerType.wireFormat)
        val req = adapter.buildTestRequest(endpoint)
        val testClient = baseClient.newBuilder()
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
        testClient.newCall(req).execute().use { resp ->
            val body = runCatching { resp.body?.string() }.getOrNull().orEmpty()
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            val head = body.trimStart().take(64).lowercase()
            val html = contentType.contains("text/html") || head.startsWith("<!doctype") || head.startsWith("<html")
            val msg = when {
                html -> "Server membalas halaman web (HTML) — Base URL kemungkinan salah"
                resp.isSuccessful -> "OK"
                else -> LlmHttpException.extractMessage(body)
            }
            ProbeResult(resp.code, msg, html)
        }
    }

    /** Daftar model yang tersedia untuk key ini. */
    suspend fun listModels(endpoint: ResolvedEndpoint): List<String> = withContext(Dispatchers.IO) {
        val adapter = WireAdapter.forFormat(endpoint.providerType.wireFormat)
        val testClient = baseClient.newBuilder()
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .build()
        testClient.newCall(adapter.buildModelsRequest(endpoint)).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw LlmHttpException(resp.code, body)
            adapter.parseModels(body).distinct()
        }
    }

    private fun parseResetHeader(value: String): Long? {
        // Format OpenAI: "1s", "6m0s", "20ms"
        val v = value.trim()
        return when {
            v.endsWith("ms") -> 1L
            v.contains("m") -> {
                val min = v.substringBefore("m").toLongOrNull() ?: return null
                val sec = v.substringAfter("m").removeSuffix("s").toDoubleOrNull() ?: 0.0
                min * 60 + sec.toLong()
            }
            v.endsWith("s") -> v.removeSuffix("s").toDoubleOrNull()?.toLong()?.coerceAtLeast(1)
            else -> v.toLongOrNull()
        }
    }

    companion object {
        fun isNetworkError(t: Throwable): Boolean =
            t is SocketTimeoutException || t is ConnectException ||
                t is UnknownHostException || t is InterruptedIOException ||
                (t is IOException && t !is LlmHttpException)
    }
}

/**
 * Retry interceptor tingkat koneksi: mengulang request bila gagal terhubung
 * (bukan setelah respons diterima), dengan backoff singkat.
 */
class RetryInterceptor(private val maxRetries: Int = 2) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        var attempt = 0
        var lastError: IOException? = null
        while (attempt <= maxRetries) {
            try {
                return chain.proceed(chain.request())
            } catch (e: IOException) {
                if (chain.call().isCanceled()) throw e
                val retryable = e is ConnectException || e is UnknownHostException ||
                    (e is SocketTimeoutException && e.message?.contains("connect", true) == true)
                if (!retryable) throw e
                lastError = e
                attempt++
                if (attempt <= maxRetries) {
                    try {
                        Thread.sleep(400L * attempt)
                    } catch (ie: InterruptedException) {
                        Thread.currentThread().interrupt()
                        throw e
                    }
                }
            }
        }
        throw lastError ?: IOException("Retry gagal")
    }
}
