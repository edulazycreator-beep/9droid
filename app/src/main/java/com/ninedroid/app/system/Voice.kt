package com.ninedroid.app.system

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** Text-to-speech untuk membacakan balasan agent. */
class TtsController(private val context: Context) {

    /** Suara natural dari VPS (edge-tts): mengembalikan MP3, atau null bila tidak tersedia. Diisi oleh AppContainer. */
    var natural: (suspend (String) -> ByteArray?)? = null
    var naturalEnabled: () -> Boolean = { false }
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main)
    private var player: android.media.MediaPlayer? = null
    private var naturalJob: kotlinx.coroutines.Job? = null

    private val _speakingId = MutableStateFlow<String?>(null)
    /** ID pesan yang sedang dibacakan (null = diam). */
    val speakingId: StateFlow<String?> = _speakingId.asStateFlow()

    private var ready = false
    private var pending: Pair<String, String>? = null

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) {
            val locale = Locale.getDefault()
            if (tts.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) tts.language = locale
            pending?.let { (id, text) -> speakLocal(id, text) }
            pending = null
        }
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                _speakingId.value = utteranceId
            }

            override fun onDone(utteranceId: String?) {
                if (_speakingId.value == utteranceId) _speakingId.value = null
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                _speakingId.value = null
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                _speakingId.value = null
            }
        })
    }

    fun speak(id: String, markdown: String) {
        val text = plain(markdown)
        if (text.isBlank()) return
        val fetch = natural
        if (fetch != null && naturalEnabled()) {
            stop()
            _speakingId.value = id
            naturalJob = scope.launch {
                val mp3 = runCatching { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { fetch(text.take(4000)) } }.getOrNull()
                if (_speakingId.value != id) return@launch
                if (mp3 == null || mp3.isEmpty()) {
                    _speakingId.value = null
                    speakLocal(id, text)
                    return@launch
                }
                val f = java.io.File(context.cacheDir, "tts.mp3").apply { writeBytes(mp3) }
                player = android.media.MediaPlayer().apply {
                    setDataSource(f.absolutePath)
                    setOnCompletionListener { if (_speakingId.value == id) _speakingId.value = null; release(); player = null }
                    setOnErrorListener { _, _, _ -> _speakingId.value = null; true }
                    prepare()
                    start()
                }
            }
            return
        }
        speakLocal(id, text)
    }

    private fun speakLocal(id: String, text: String) {
        if (!ready) {
            pending = id to text
            return
        }
        tts.stop()
        // Batas panjang per utterance; pecah per paragraf.
        val chunks = text.split(Regex("\\n{2,}")).flatMap { it.chunked(TextToSpeech.getMaxSpeechInputLength() - 1) }
        chunks.forEachIndexed { i, chunk ->
            tts.speak(chunk, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
        }
        _speakingId.value = id
    }

    fun stop() {
        tts.stop()
        naturalJob?.cancel()
        runCatching { player?.stop(); player?.release() }
        player = null
        _speakingId.value = null
    }

    fun toggle(id: String, markdown: String) {
        if (_speakingId.value == id) stop() else speak(id, markdown)
    }

    companion object {
        /** Bersihkan markdown agar enak dibacakan. */
        fun plain(md: String): String = VoiceTags.strip(md)
            .replace(Regex("```[\\s\\S]*?```"), " (blok kode) ")
            .replace(Regex("`([^`]*)`"), "$1")
            .replace(Regex("!?\\[([^\\]]*)]\\([^)]*\\)"), "$1")
            .replace(Regex("^#{1,6}\\s*", RegexOption.MULTILINE), "")
            .replace(Regex("^\\s*[-*+]\\s+", RegexOption.MULTILINE), "")
            .replace(Regex("^\\|?[-:| ]+\\|?$", RegexOption.MULTILINE), "")
            .replace("|", ", ")
            .replace(Regex("[*_~>]"), "")
            .trim()
    }
}

/** Kotak masuk konten yang dibagikan dari aplikasi lain / tile / widget. */
class SharedInbox {
    data class Payload(
        val text: String? = null,
        val uris: List<android.net.Uri> = emptyList(),
        val newChat: Boolean = false,
        val startVoice: Boolean = false,
        val openRouter: Boolean = false,
        /** Pilih agent berdasarkan nama (mis. dari tab Proyek / layar tujuan). */
        val agentName: String? = null,
        /** Buka sesi chat tertentu (mis. chat proyek). */
        val sessionId: String? = null
    )

    private val _payload = MutableStateFlow<Payload?>(null)
    val payload: StateFlow<Payload?> = _payload.asStateFlow()

    fun post(p: Payload) {
        _payload.value = p
    }

    fun consume() {
        _payload.value = null
    }
}
