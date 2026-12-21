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

/**
 * Jalur cepat: sapaan, ucapan terima kasih, dan pertanyaan pengetahuan ringan ("apa itu…", "kenapa…") dijawab
 * langsung tanpa tool & konteks berat — jauh lebih cepat. Sengaja konservatif: apa pun yang bisa butuh tool,
 * data terbaru, atau melanjutkan pekerjaan TIDAK lewat jalur cepat.
 */
object FastPath {
    private val greet = Regex("(?i)^\\s*(hai|halo|hallo|hi|hello|hey|assalamu'?alaikum|selamat (pagi|siang|sore|malam)|pagi|terima ?kasih|makasih|thanks|thank you|thx)\\b")
    private val explain = Regex("(?i)^\\s*(apa (itu|arti|artinya|maksud|bedanya|perbedaan)|arti(nya)? |jelaskan|kenapa|mengapa|bagaimana cara kerja|gimana cara kerja|apa yang dimaksud|definisi)\\b")
    private val action = Regex("(?i)\\b(buat|bikin|buatkan|tulis|tuliskan|ubah|ganti|edit|hapus|perbaiki|jalankan|install|pasang|deploy|build|cari|carikan|search|cek|periksa|lihat|buka|kirim|unduh|download|upload|commit|push|jadwal\\w*|ingat|simpan|file|folder|repo|github|vps|website|aplikasi|app|apk|gambar|foto|kode|code|script|terbaru|hari ini|sekarang|saat ini|berita|harga|cuaca|kurs|lanjut\\w*|teruskan|gagal|error|ini|itu tadi|tadi|di atas)\\b")

    fun isSimple(input: String, hasAttachments: Boolean, lastAssistant: String? = null): Boolean {
        if (hasAttachments) return false
        // Abaikan arahan mode yang ditempel otomatis (mis. [MODE PANGGILAN SUARA]) — yang dinilai ucapan pengguna saja.
        val t = input.substringBefore("\n\n[").trim()
        if (t.isEmpty() || t.length > 160 || t.lines().size > 2 || t.contains("```") || t.contains("://")) return false
        // Agent baru saja bertanya → jawaban pengguna melanjutkan pekerjaan, bukan obrolan ringan.
        if (lastAssistant?.trimEnd()?.endsWith("?") == true) return false
        if (greet.containsMatchIn(t) && t.length <= 40) return true
        return explain.containsMatchIn(t) && !action.containsMatchIn(t) && TaskClassifier.isLight(t, false)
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

    /** Judul pendek (2–6 kata) dari isi percakapan — seperti judul otomatis di Claude. */
    suspend fun title(groupId: String?, messages: List<MessageEntity>): String {
        val transcript = buildString {
            messages.take(6).forEach { m ->
                append(if (m.role == MessageRole.USER) "Pengguna" else "Asisten").append(": ").append(m.content.take(800)).append("\n\n")
            }
        }
        val out = StringBuilder()
        router.stream(
            groupId = groupId,
            request = LlmRequest(
                messages = listOf(
                    LlmMessage.System("Kamu memberi judul percakapan. Balas HANYA judulnya: 2–6 kata, bahasa sama dengan percakapan, tanpa tanda kutip, tanpa titik di akhir, tanpa emoji."),
                    LlmMessage.User(transcript + "Judul percakapan ini:")
                ),
                temperature = 0.2f,
                maxTokens = 40
            ),
            listener = object : ApiRouterEngine.Listener {
                override suspend fun onEvent(event: StreamEvent) {
                    if (event is StreamEvent.TextDelta) out.append(event.text)
                }
            }
        )
        return out.toString().lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
            .removePrefix("Judul:").removePrefix("judul:").trim()
            .trim('"', '\'', '*', '“', '”', '`', '#', ' ').trimEnd('.').take(60)
    }

    /** Perbarui profil pengguna dari cuplikan pesan-pesan terbarunya (pemodelan pengguna ala Hermes). */
    suspend fun userProfile(groupId: String?, previous: String, samples: List<String>): String {
        val out = StringBuilder()
        router.stream(
            groupId = groupId,
            request = LlmRequest(
                messages = listOf(
                    LlmMessage.System(
                        "Kamu menyusun PROFIL PENGGUNA singkat untuk asisten AI pribadinya. Tulis 5–10 poin pendek (\"- …\") tentang: " +
                            "peran/pekerjaan, proyek yang sedang berjalan, tujuan, keahlian teknis, gaya jawaban yang ia suka, bahasa, " +
                            "kebiasaan kerja, dan hal yang ia tidak suka. HANYA hal yang tersirat kuat atau dinyatakan di pesan-pesannya; " +
                            "jangan menebak. Jangan cantumkan data sensitif (kesehatan, keuangan pribadi, password, nomor identitas, " +
                            "agama, politik, orientasi). Pertahankan poin lama yang masih benar, perbarui yang berubah, buang yang usang. " +
                            "Maksimal 900 karakter. Balas HANYA daftar poinnya."
                    ),
                    LlmMessage.User(
                        "Profil sebelumnya:\n" + previous.ifBlank { "(belum ada)" } +
                            "\n\nPesan-pesan terbaru pengguna:\n" + samples.joinToString("\n") { "• " + it } + "\n\nProfil baru:"
                    )
                ),
                temperature = 0.2f,
                maxTokens = 500
            ),
            listener = object : ApiRouterEngine.Listener {
                override suspend fun onEvent(event: StreamEvent) {
                    if (event is StreamEvent.TextDelta) out.append(event.text)
                }
            }
        )
        return out.toString().trim()
    }

    /** 2–3 saran pesan lanjutan yang pendek untuk diketuk pengguna (seperti saran lanjutan di Claude). */
    suspend fun followUps(groupId: String?, question: String, answer: String): List<String> {
        val out = StringBuilder()
        router.stream(
            groupId = groupId,
            request = LlmRequest(
                messages = listOf(
                    LlmMessage.System(
                        "Kamu menulis saran pesan lanjutan yang mungkin ingin dikirim PENGGUNA setelah membaca jawaban asisten. " +
                            "Balas HANYA 3 baris, satu saran per baris, masing-masing 2–7 kata, ditulis dari sudut pengguna " +
                            "(mis. \"Buatkan versi lebih singkat\"), bahasa sama dengan percakapan, spesifik pada isi jawaban, " +
                            "tanpa nomor, tanpa tanda kutip, tanpa emoji. Jika jawaban hanya sapaan atau sudah tuntas tanpa tindak lanjut, balas: -"
                    ),
                    LlmMessage.User("Pengguna: ${question.take(1500)}\n\nAsisten: ${answer.take(3000)}\n\nSaran lanjutan:")
                ),
                temperature = 0.4f,
                maxTokens = 80
            ),
            listener = object : ApiRouterEngine.Listener {
                override suspend fun onEvent(event: StreamEvent) {
                    if (event is StreamEvent.TextDelta) out.append(event.text)
                }
            }
        )
        return out.toString().lineSequence()
            .map { it.trim().trimStart('-', '•', '*', ' ').replace(Regex("^\\d+[.)]\\s*"), "").trim('"', '\'', '“', '”', '`', ' ') }
            .filter { it.length in 3..60 && it != "-" }
            .distinct().take(3).toList()
    }

    companion object {
        /** Ambang estimasi token riwayat sebelum diringkas. */
        const val THRESHOLD_TOKENS = 12_000
        /** Jumlah pesan terbaru yang selalu dikirim utuh. */
        const val KEEP_RECENT = 6
    }
}
