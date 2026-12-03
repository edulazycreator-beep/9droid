package com.ninedroid.app.domain.offline

import android.content.Context
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

/**
 * Mode offline: model bahasa kecil yang berjalan langsung di HP (MediaPipe LLM Inference).
 * Diunduh terpisah sesuai permintaan, dipakai saat tidak ada internet / semua API key gagal.
 */
class OfflineLlm(private val context: Context, private val client: OkHttpClient) {

    data class State(val downloaded: Boolean, val downloading: Boolean = false, val progress: Float = 0f, val error: String? = null)

    private val dir = File(context.filesDir, "models").apply { mkdirs() }
    val file = File(dir, "offline.task")
    private val _state = MutableStateFlow(State(file.exists() && file.length() > 0))
    val state: StateFlow<State> = _state.asStateFlow()
    val ready: Boolean get() = _state.value.downloaded

    private var engine: LlmInference? = null
    private val mutex = Mutex()

    /** Unduh model (±1,5 GB). [url] bisa diganti model .task lain dari LiteRT Community. */
    suspend fun download(url: String = DEFAULT_URL) = withContext(Dispatchers.IO) {
        if (_state.value.downloading) return@withContext
        _state.value = _state.value.copy(downloading = true, progress = 0f, error = null)
        val tmp = File(dir, "offline.task.part")
        try {
            client.newBuilder().readTimeout(120, java.util.concurrent.TimeUnit.SECONDS).build()
                .newCall(Request.Builder().url(url).build()).execute().use { r ->
                    if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                    val body = r.body ?: throw IOException("Respons kosong")
                    val total = body.contentLength().coerceAtLeast(1)
                    body.byteStream().use { input ->
                        tmp.outputStream().use { out ->
                            val buf = ByteArray(256 * 1024)
                            var read = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                read += n
                                _state.value = _state.value.copy(progress = (read.toFloat() / total).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            close()
            file.delete()
            tmp.renameTo(file)
            _state.value = State(downloaded = true)
        } catch (e: Exception) {
            tmp.delete()
            _state.value = State(downloaded = file.exists(), error = e.message ?: "Gagal mengunduh")
        }
    }

    fun delete() {
        close()
        file.delete()
        _state.value = State(downloaded = false)
    }

    private fun close() {
        runCatching { engine?.close() }
        engine = null
    }

    /** Jawab satu prompt (tanpa tool). Model dimuat saat pertama dipakai. */
    suspend fun generate(prompt: String): String = mutex.withLock {
        withContext(Dispatchers.Default) {
            val llm = engine ?: LlmInference.createFromOptions(
                context,
                LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(file.absolutePath)
                    .setMaxTokens(1280)
                    .build()
            ).also { engine = it }
            llm.generateResponse(prompt).trim()
        }
    }

    companion object {
        const val DEFAULT_URL =
            "https://huggingface.co/litert-community/Qwen2.5-1.5B-Instruct/resolve/main/Qwen2.5-1.5B-Instruct_multi-prefill-seq_q8_ekv1280.task"

        /** Prompt chat format Qwen (ChatML) dari beberapa pesan terakhir. */
        fun chatPrompt(system: String, turns: List<Pair<String, String>>): String = buildString {
            append("<|im_start|>system\n").append(system.take(1500)).append("<|im_end|>\n")
            turns.takeLast(6).forEach { (role, text) ->
                append("<|im_start|>").append(role).append('\n').append(text.take(2000)).append("<|im_end|>\n")
            }
            append("<|im_start|>assistant\n")
        }
    }
}
