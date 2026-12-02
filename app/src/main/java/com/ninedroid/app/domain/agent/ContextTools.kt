package com.ninedroid.app.domain.agent

import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.domain.llm.LlmMessage
import com.ninedroid.app.domain.llm.LlmRequest
import com.ninedroid.app.domain.llm.StreamEvent
import com.ninedroid.app.domain.router.ApiRouterEngine

/** Estimasi token kasar (~3.6 karakter/token) — cukup untuk indikator & ambang ringkasan. */
object TokenEstimator {
    fun estimate(text: String?): Int = if (text.isNullOrEmpty()) 0 else (text.length / 3.6).toInt() + 1

    fun estimate(messages: List<MessageEntity>): Int = messages.sumOf { estimate(it.content) + 4 }

    fun format(tokens: Int): String = when {
        tokens >= 1000 -> String.format(java.util.Locale.US, "%.1fk", tokens / 1000.0)
        else -> tokens.toString()
    }
}

/**
 * Klasifikasi tugas ringan vs berat untuk routing per-tugas.
 * Ringan = pendek, tanpa lampiran, tanpa kode/URL, dan bukan permintaan analisis panjang.
 */
object TaskClassifier {
    private val heavyHints = listOf(
        "kode", "code", "coding", "debug", "error", "bug", "refactor", "implement", "arsitektur", "architecture",
        "analisis", "analisa", "analyze", "analyse", "riset", "research", "bandingkan", "compare", "jelaskan detail",
        "step by step", "langkah demi langkah", "artikel", "essay", "esai", "laporan", "report", "rencana", "plan",
        "algoritma", "sql", "regex", "kotlin", "python", "javascript", "android", "buatkan aplikasi", "terjemahkan dokumen"
    )

    private val bigTaskHints = listOf(
        "buat aplikasi", "buatkan aplikasi", "bikin aplikasi", "buat app", "debug", "error", "bug", "refactor",
        "arsitektur", "perbaiki", "fix ", "build gagal", "crash", "implementasi", "implement", "website lengkap", "backend"
    )

    /** Tugas besar yang layak "berpikir dalam" otomatis. */
    fun isHeavy(input: String): Boolean {
        val lower = input.lowercase()
        return input.length > 400 || bigTaskHints.any { lower.contains(it) }
    }

    fun isLight(input: String, hasAttachments: Boolean): Boolean {
        if (hasAttachments) return false
        val t = input.trim()
        if (t.length > 220 || t.lines().size > 4) return false
        if (t.contains("```") || t.contains("http://") || t.contains("https://")) return false
        val lower = t.lowercase()
        return heavyHints.none { lower.contains(it) }
    }
}

/** Meringkas pesan-pesan lama agar konteks tetap ringkas. */
class ConversationSummarizer(private val router: ApiRouterEngine) {

    suspend fun summarize(groupId: String?, previousSummary: String?, messages: List<MessageEntity>): String {
        val transcript = buildString {
            messages.forEach { m ->
                val who = if (m.role == MessageRole.USER) "Pengguna" else "Asisten"
                append(who).append(": ").append(m.content.take(4000)).append("\n\n")
            }
        }
        val prompt = buildString {
            if (!previousSummary.isNullOrBlank()) {
                append("Ringkasan sebelumnya:\n").append(previousSummary).append("\n\n")
            }
            append("Percakapan lanjutan:\n").append(transcript)
            append(
                "\nPerbarui ringkasan percakapan di atas menjadi catatan padat (maks ~250 kata) berbahasa sama " +
                    "dengan percakapan. Pertahankan fakta, keputusan, angka, nama file/kode penting, preferensi " +
                    "pengguna, dan pertanyaan yang belum terjawab. Tulis hanya ringkasannya."
            )
        }
        val out = StringBuilder()
        router.stream(
            groupId = groupId,
            request = LlmRequest(
                messages = listOf(
                    LlmMessage.System("Kamu adalah perangkum percakapan yang teliti dan ringkas."),
                    LlmMessage.User(prompt)
                ),
                temperature = 0.2f,
                maxTokens = 900
            ),
            listener = object : ApiRouterEngine.Listener {
                override suspend fun onEvent(event: StreamEvent) {
                    if (event is StreamEvent.TextDelta) out.append(event.text)
                }
            }
        )
        return out.toString().trim()
    }

    companion object {
        /** Ambang estimasi token riwayat sebelum diringkas. */
        const val THRESHOLD_TOKENS = 12_000
        /** Jumlah pesan terbaru yang selalu dikirim utuh. */
        const val KEEP_RECENT = 6
    }
}
