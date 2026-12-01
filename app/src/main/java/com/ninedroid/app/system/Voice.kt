package com.ninedroid.app.system

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/** Text-to-speech untuk membacakan balasan agent. */
class TtsController(context: Context) {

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
            pending?.let { (id, text) -> speak(id, text) }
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
        if (!ready) {
            pending = id to markdown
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
        _speakingId.value = null
    }

    fun toggle(id: String, markdown: String) {
        if (_speakingId.value == id) stop() else speak(id, markdown)
    }

    companion object {
        /** Bersihkan markdown agar enak dibacakan. */
        fun plain(md: String): String = md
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
