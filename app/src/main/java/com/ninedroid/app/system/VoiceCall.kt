package com.ninedroid.app.system

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.media.audiofx.Visualizer
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import com.ninedroid.app.domain.runner.RunnerApi
import com.ninedroid.app.domain.runner.rpc
import com.ninedroid.app.domain.runner.str
import com.ninedroid.app.ui.mascot.MascotMood
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Tanda emosi per kalimat yang disisipkan agent di mode panggilan: [senang] Kalimat… */
object VoiceTags {
    val RX = Regex("\\[(senang|semangat|sedih|serius|bingung|malu|tenang|marah|kaget)]\\s*", RegexOption.IGNORE_CASE)
    fun strip(text: String): String = if (text.contains('[')) RX.replace(text, "") else text

    fun mood(tag: String?): MascotMood = when (tag?.lowercase()) {
        "senang", "tenang" -> MascotMood.HAPPY
        "semangat" -> MascotMood.SUCCESS
        "sedih" -> MascotMood.SAD
        "serius" -> MascotMood.WORKING
        "bingung", "kaget" -> MascotMood.ASKING
        "malu" -> MascotMood.SHY
        "marah" -> MascotMood.ANGRY
        else -> MascotMood.HAPPY
    }

    /** Nada suara per emosi (edge-tts rate/pitch). */
    fun prosody(tag: String?): Pair<String, String> = when (tag?.lowercase()) {
        "semangat" -> "+10%" to "+15Hz"
        "senang" -> "+4%" to "+8Hz"
        "sedih" -> "-12%" to "-15Hz"
        "serius" -> "-4%" to "-5Hz"
        "bingung", "kaget" -> "+0%" to "+12Hz"
        "malu" -> "-6%" to "+5Hz"
        "marah" -> "+6%" to "-10Hz"
        else -> "" to ""
    }
}

/**
 * Mode panggilan suara: mendengar (deteksi suara sendiri), mengenali ucapan (Whisper di VPS, cadangan pengenal HP),
 * menjawab per kalimat sambil agent masih menulis, bisa dipotong saat bicara, lalu otomatis mendengar lagi.
 */
class VoiceCall(
    private val context: Context,
    private val api: RunnerApi,
    private val voiceName: () -> String,
    private val naturalVoice: () -> Boolean,
    private val bargeIn: () -> Boolean,
    private val vocab: () -> List<String>,
    private val onUserText: (String, Boolean) -> Unit,
    private val onAnswer: (String) -> Unit = {},
    private val onApproval: (Boolean) -> Unit = {},
    /** ElevenLabs (API key pengguna): suara "el:<voice_id>" dan pengenal suara Scribe. */
    private val eleven: com.ninedroid.app.domain.voice.ElevenLabs? = null,
    private val elevenModel: () -> String = { com.ninedroid.app.domain.voice.ElevenLabs.MODEL_CALL },
    private val elevenStt: () -> Boolean = { false }
) {
    private var scribe = false
    /** Alasan ElevenLabs dimatikan untuk sisa panggilan (kredit habis / key tidak berlaku). */
    private var elevenOff: String? = null
    /** Agent sedang menunggu jawaban (pertanyaan atau izin) — ucapan berikutnya menjadi jawabannya. */
    private sealed class Ask {
        data class Question(val options: List<String>) : Ask()
        data object Approval : Ask()
    }
    private var ask: Ask? = null
    private var askedKey: String? = null
    /** Ucapan saat agent masih bekerja: dikirim setelah selesai (kecuali berisi perintah berhenti). */
    private var queued: String? = null
    private var sttPoll: Job? = null
    enum class Phase { STARTING, LISTENING, HEARING, TRANSCRIBING, WAITING, SPEAKING, MUTED, ERROR, ENDED }

    data class State(
        val phase: Phase = Phase.STARTING,
        val userText: String = "",
        val sentence: String = "",
        val mood: MascotMood? = null,
        val error: String? = null,
        val engine: String = ""
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Volume suara (mic saat mendengar, suara 9droid saat bicara) 0..1 — untuk maskot. */
    @Volatile var level = 0f; private set

    private var vpsStt = false
    private var recordJob: Job? = null
    private var recognizer: SpeechRecognizer? = null
    private var muted = false

    // Antrean bicara: audio tiap kalimat mulai diambil saat kalimat masuk antrean (prefetch), diputar berurutan.
    private class Item(val text: String, val tag: String?, val audio: kotlinx.coroutines.Deferred<Pair<ByteArray, String>?>)
    private val queue = Channel<Item>(Channel.UNLIMITED)
    private val fetchLimit = kotlinx.coroutines.sync.Semaphore(2)
    private var speakJob: Job? = null
    private var player: MediaPlayer? = null
    private var visualizer: Visualizer? = null
    private var localTts: TextToSpeech? = null
    private var localReady = CompletableDeferred<Boolean>()
    @Volatile private var speaking = false
    private var pendingSentences = 0

    // Teks agent yang sudah dibacakan
    private var spoken = 0
    private var fullText = ""
    private var agentDone = true

    fun start() {
        scope.launch {
            if (elevenStt() && eleven?.hasKey() == true) {
                // Pengenal suara ElevenLabs Scribe: rekam di HP, kirim langsung ke ElevenLabs (tanpa VPS).
                scribe = true
                vpsStt = true
                _state.update { it.copy(engine = "ElevenLabs Scribe") }
                startSpeaker()
                listen()
                return@launch
            }
            val st = runCatching { if (api.isConnected()) api.rpc("GET", "/api/voice") else null }.getOrNull()
            val has = st?.get("stt")?.jsonPrimitive?.content == "true"
            val loaded = st?.get("stt_loaded")?.jsonPrimitive?.content == "true"
            vpsStt = has && loaded
            if (has && !loaded) waitForWhisper()
            _state.update { it.copy(engine = if (vpsStt) "Whisper (VPS)" else if (has) "Pengenal suara HP (Whisper sedang dimuat…)" else "Pengenal suara HP") }
            startSpeaker()
            listen()
        }
    }

    /** Whisper di VPS masih dimuat: pakai pengenal HP dulu, pindah otomatis begitu siap. */
    private fun waitForWhisper() {
        if (sttPoll?.isActive == true) return
        sttPoll = scope.launch {
            while (isActive) {
                delay(20_000)
                val ok = runCatching { api.rpc("GET", "/api/voice")["stt_loaded"]?.jsonPrimitive?.content == "true" }.getOrDefault(false)
                if (ok) {
                    vpsStt = true
                    recognizer?.cancel()
                    _state.update { it.copy(engine = "Whisper (VPS)") }
                    listen()
                    break
                }
            }
        }
    }

    fun end() {
        _state.update { it.copy(phase = Phase.ENDED) }
        stopSpeaking()
        recordJob?.cancel()
        recognizer?.destroy(); recognizer = null
        runCatching { localTts?.shutdown() }
        scope.cancel()
    }

    fun toggleMute() {
        muted = !muted
        if (muted) {
            recognizer?.cancel()
            _state.update { it.copy(phase = Phase.MUTED) }
        } else listen()
    }

    // ------------------------------------------------------------------ Mendengar
    private fun listen() {
        if (muted || _state.value.phase == Phase.ENDED) return
        val canTalk = agentDone || ask != null
        if (!speaking && canTalk) _state.update { it.copy(phase = Phase.LISTENING, error = null) }
        if (vpsStt) { if (recordJob?.isActive != true) recordJob = scope.launch(Dispatchers.IO) { recordLoop() } }
        else if (!speaking && canTalk) listenWithRecognizer()
    }

    @SuppressLint("MissingPermission")
    private suspend fun recordLoop() {
        val sr = 16_000
        val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = runCatching {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, sr))
        }.getOrNull()
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            withContext(Dispatchers.Main) { vpsStt = false; listenWithRecognizer() }
            return
        }
        val aec = runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true } else null }.getOrNull()
        val ns = runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.apply { enabled = true } else null }.getOrNull()
        rec.startRecording()
        val frame = ShortArray(320) // 20 ms
        val pre = ArrayDeque<ShortArray>()
        val utter = ArrayList<ShortArray>()
        var floor = 0.01f
        var inSpeech = false
        var loud = 0
        var quiet = 0
        try {
            while (scope.isActive && vpsStt && _state.value.phase != Phase.ENDED) {
                val n = rec.read(frame, 0, frame.size)
                if (n <= 0) continue
                var sum = 0.0
                for (i in 0 until n) { val v = frame[i] / 32768f; sum += v * v }
                val rms = sqrt(sum / n).toFloat()
                if (!speaking) level = level * 0.6f + min(1f, rms * 12f) * 0.4f
                if (muted) { inSpeech = false; utter.clear(); continue }
                val chunk = frame.copyOf(n)
                if (!inSpeech) {
                    if (rms < floor * 2f) floor = floor * 0.97f + rms * 0.03f
                    pre.addLast(chunk); if (pre.size > 20) pre.removeFirst()
                    val talkingOver = speaking
                    if (talkingOver && !bargeIn()) { loud = 0; continue }
                    // Saat 9droid bicara, ambang jauh lebih tinggi & lebih lama supaya suara speaker tidak dianggap ucapanmu.
                    val th = if (talkingOver) max(floor * 6f, 0.08f) else max(floor * 3f, 0.015f)
                    loud = if (rms > th) loud + 1 else 0
                    if (loud >= (if (talkingOver) 16 else 4)) {
                        inSpeech = true; quiet = 0
                        utter.clear(); utter.addAll(pre); pre.clear()
                        // Dipotong pengguna. Saat agent masih bekerja, suara baru dihentikan bila ucapannya berisi "stop/berhenti" (lihat deliver).
                        if (talkingOver && (agentDone || ask != null)) withContext(Dispatchers.Main) { stopSpeaking() }
                        _state.update { it.copy(phase = Phase.HEARING) }
                    }
                } else {
                    utter.add(chunk)
                    quiet = if (rms < max(floor * 1.8f, 0.01f)) quiet + 1 else 0
                    if (quiet >= 45 || utter.size >= 1500) { // 0,9 s hening atau 30 s
                        inSpeech = false; loud = 0
                        val pcm = utter.toList(); utter.clear()
                        if (pcm.size > 25) transcribe(pcm, sr)
                        else _state.update { it.copy(phase = Phase.LISTENING) }
                    }
                }
            }
        } finally {
            runCatching { rec.stop() }; rec.release(); aec?.release(); ns?.release()
        }
    }

    private suspend fun transcribe(pcm: List<ShortArray>, sr: Int) {
        _state.update { it.copy(phase = Phase.TRANSCRIBING) }
        val wav = wavBytes(pcm, sr)
        val text = runCatching {
            if (scribe) return@runCatching eleven!!.stt(wav).trim()
            api.rpc(
                "POST", "/api/stt",
                mapOf("audio" to Base64.encodeToString(wav, Base64.NO_WRAP), "lang" to "id", "words" to vocab())
            ).str("text").orEmpty().trim()
        }.getOrElse { e ->
            if (e.message.orEmpty().contains("dimuat", true)) {
                // Whisper belum siap: pindah ke pengenal HP sampai siap.
                vpsStt = false
                withContext(Dispatchers.Main) {
                    _state.update { it.copy(phase = Phase.LISTENING, engine = "Pengenal suara HP (Whisper sedang dimuat…)", error = "Ulangi ucapanmu — Whisper sedang dimuat") }
                    waitForWhisper()
                    if (!speaking) listenWithRecognizer()
                }
            } else if (scribe && (e as? com.ninedroid.app.domain.voice.ElevenLabsException)?.fatal == true) {
                // Kredit/key ElevenLabs bermasalah: pakai pengenal suara HP untuk sisa panggilan.
                scribe = false; vpsStt = false
                elevenOff = e.message
                withContext(Dispatchers.Main) {
                    _state.update { it.copy(phase = Phase.LISTENING, engine = "Pengenal suara HP", error = "Pengenal suara ElevenLabs dimatikan untuk panggilan ini — ${e.message}") }
                    if (!speaking) listenWithRecognizer()
                }
            } else _state.update { it.copy(phase = Phase.LISTENING, error = "Gagal mengenali suara: ${e.message}") }
            return
        }
        if (text.length < 2) { _state.update { it.copy(phase = Phase.LISTENING) }; return }
        withContext(Dispatchers.Main) { deliver(text) }
    }

    private fun deliver(text: String) {
        _state.update { it.copy(userText = text) }
        when (val a = ask) {
            is Ask.Question -> { ask = null; onAnswer(matchOption(text, a.options)); _state.update { it.copy(phase = Phase.WAITING) }; return }
            Ask.Approval -> {
                when {
                    YES_RX.containsMatchIn(text) -> { ask = null; onApproval(true) }
                    NO_RX.containsMatchIn(text) -> { ask = null; onApproval(false) }
                    else -> { say("[bingung] Jawab ya atau tidak, ya."); return }
                }
                _state.update { it.copy(phase = Phase.WAITING) }
                return
            }
            null -> Unit
        }
        if (!agentDone) {
            // Agent masih bekerja: hanya perintah berhenti yang memotong; ucapan lain dikirim setelah selesai.
            if (!STOP_RX.containsMatchIn(text)) {
                queued = listOfNotNull(queued, text).joinToString(" ")
                _state.update { it.copy(phase = if (speaking) Phase.SPEAKING else Phase.WAITING, error = "Dicatat — dikirim setelah 9droid selesai (ucapkan \"stop\" untuk menghentikan)") }
                return
            }
        }
        send(text, interrupt = !agentDone)
    }

    private fun send(text: String, interrupt: Boolean) {
        if (interrupt) stopSpeaking()
        _state.update { it.copy(phase = Phase.WAITING, userText = text, sentence = "", error = null) }
        fullText = ""; spoken = 0; agentDone = false
        onUserText(text, interrupt)
    }

    /** Agent bertanya (ask_user): dibacakan, ucapan berikutnya menjadi jawabannya. */
    fun askQuestion(question: String, options: List<String>) {
        val key = "q:$question"
        if (askedKey == key) return
        askedKey = key
        ask = Ask.Question(options)
        val opts = options.take(6).mapIndexed { i, o -> "${NUMBERS.getOrElse(i) { "${i + 1}" }}, $o" }.joinToString(". ")
        say("[bingung] $question" + if (opts.isNotEmpty()) ". Pilihannya: $opts." else "")
    }

    /** Agent butuh izin: dibacakan, jawab "ya/boleh" atau "tidak/jangan". */
    fun askApproval(summary: String) {
        val key = "a:$summary"
        if (askedKey == key) return
        askedKey = key
        ask = Ask.Approval
        say("[serius] Saya perlu izin: $summary. Boleh?")
    }

    /** Pertanyaan/izin sudah dijawab dari layar. */
    fun clearAsk() { ask = null }

    private fun say(text: String) {
        enqueue(text)
        listen()
    }

    private fun matchOption(text: String, options: List<String>): String {
        if (options.isEmpty()) return text
        val t = text.lowercase()
        NUMBERS.forEachIndexed { i, w ->
            if (i < options.size && Regex("\\b($w|${i + 1}|${ORDINALS[i]})\\b").containsMatchIn(t)) return options[i]
        }
        return options.firstOrNull { o -> o.lowercase().split(Regex("\\W+")).filter { it.length > 3 }.any { it in t } } ?: text
    }

    private fun listenWithRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            _state.update { it.copy(phase = Phase.ERROR, error = "Pengenal suara tidak tersedia. Sambungkan VPS untuk Whisper.") }
            return
        }
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also { recognizer = it }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(p: Bundle?) { _state.update { it.copy(phase = Phase.LISTENING) } }
            override fun onBeginningOfSpeech() { _state.update { it.copy(phase = Phase.HEARING) } }
            override fun onRmsChanged(db: Float) { level = ((db + 2f) / 12f).coerceIn(0f, 1f) }
            override fun onBufferReceived(b: ByteArray?) = Unit
            override fun onEndOfSpeech() { _state.update { it.copy(phase = Phase.TRANSCRIBING) } }
            override fun onError(error: Int) {
                if (_state.value.phase == Phase.ENDED || muted) return
                scope.launch { delay(400); if (agentDone && !speaking) listenWithRecognizer() }
            }
            override fun onResults(b: Bundle?) {
                val text = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isBlank()) listenWithRecognizer() else deliver(text)
            }
            override fun onPartialResults(b: Bundle?) {
                b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { t -> _state.update { it.copy(userText = t) } }
            }
            override fun onEvent(t: Int, b: Bundle?) = Unit
        })
        r.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "id-ID")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        })
    }

    // ------------------------------------------------------------------ Jawaban agent → kalimat → suara
    /** Dipanggil saat teks jawaban agent bertambah ([done] = jawaban final). */
    fun onAgentText(text: String, done: Boolean) {
        if (_state.value.phase == Phase.ENDED) return
        if (agentDone && !done) return
        // Teks agent bisa MEMENDEK atau berganti (narasi sebelum tool dipindah jadi "Pemikiran", atau jawaban final berbeda):
        // lanjutkan dari awalan yang sama, jangan pernah melewati panjang teks.
        val prev = fullText.take(spoken)
        if (!text.startsWith(prev)) spoken = text.commonPrefixWith(prev).length
        spoken = spoken.coerceIn(0, text.length)
        fullText = text
        var start = spoken
        while (true) {
            val fences = Regex("```").findAll(fullText.substring(0, start)).count()
            if (fences % 2 == 1) { // di dalam blok kode: lewati
                val close = fullText.indexOf("```", start)
                if (close < 0) break
                start = close + 3; spoken = start; continue
            }
            val m = Regex("(?<=[.!?…])\\s+|\\n+|```").find(fullText, start) ?: break
            val sentence = fullText.substring(start, m.range.first)
            start = if (m.value == "```") m.range.first else m.range.last + 1
            spoken = start
            enqueue(sentence)
            if (m.value == "```") { start = m.range.first + 3; spoken = start }
        }
        if (done) {
            agentDone = true
            if (spoken < fullText.length) enqueue(fullText.substring(spoken))
            spoken = fullText.length
            if (pendingSentences == 0 && !speaking) afterSpeaking()
        }
    }

    private fun enqueue(raw: String) {
        val tag = VoiceTags.RX.find(raw)?.groupValues?.get(1)
        val text = TtsController.plain(VoiceTags.strip(raw)).replace(Regex("\\s+"), " ").trim()
        if (text.length < 2 || text.all { !it.isLetterOrDigit() }) return
        pendingSentences++
        queue.trySend(Item(text, tag, prefetch(text, tag)))
    }

    private fun prefetch(text: String, tag: String?) = scope.async(Dispatchers.IO) {
        fetchLimit.acquire()
        try { fetchAudio(text, tag) } finally { fetchLimit.release() }
    }

    private fun startSpeaker() {
        speakJob = scope.launch {
            for (item in queue) {
                val text = item.text
                val tag = item.tag
                val audio = runCatching { item.audio.await() }.getOrNull()
                if (!isActive) break
                speaking = true
                _state.update { it.copy(phase = Phase.SPEAKING, sentence = text, mood = VoiceTags.mood(tag)) }
                if (audio != null) playAudio(audio) else speakLocal(text, tag)
                pendingSentences = max(0, pendingSentences - 1)
                if (pendingSentences == 0) {
                    speaking = false; level = 0f
                    if (agentDone || ask != null) afterSpeaking() else _state.update { it.copy(phase = Phase.WAITING) }
                }
            }
        }
    }

    private fun afterSpeaking() {
        if (_state.value.phase == Phase.ENDED) return
        if (agentDone && ask == null) queued?.let { q -> queued = null; send(q, interrupt = false); return }
        _state.update { it.copy(phase = if (muted) Phase.MUTED else if (agentDone || ask != null) Phase.LISTENING else Phase.WAITING, mood = null) }
        listen()
    }

    private var warnedFallback = false

    private suspend fun fetchAudio(text: String, tag: String?): Pair<ByteArray, String>? {
        if (!naturalVoice()) return null
        val v = voiceName()
        if (v.startsWith("el:")) {
            val el = eleven
            if (elevenOff != null) {
                // Sudah gagal karena kredit/key: langsung pakai cadangan tanpa menunggu ElevenLabs lagi.
            } else if (el != null && el.hasKey()) {
                val model = elevenModel()
                // Model v4/v3 mengerti tag audio ([happy], [sad], …); Flash memakai kecepatan saja.
                val spoken = if (model == com.ninedroid.app.domain.voice.ElevenLabs.MODEL_FLASH) text
                    else listOfNotNull(com.ninedroid.app.domain.voice.ElevenLabs.audioTag(tag), text).joinToString(" ")
                val speed = VoiceTags.prosody(tag).first.removeSuffix("%").toFloatOrNull()?.let { 1f + it / 100f }
                runCatching { return el.tts(spoken, v.removePrefix("el:"), model, speed) to "audio/mpeg" }
                    .onFailure { e ->
                        if ((e as? com.ninedroid.app.domain.voice.ElevenLabsException)?.fatal == true) elevenOff = e.message
                        warnFallback("suara ElevenLabs gagal — ${e.message?.take(220)}")
                    }
            } else warnFallback("API key ElevenLabs belum diisi")
            // Cadangan: suara natural VPS, lalu suara HP.
            return if (api.isConnected()) api.ttsAudio(text, "id-ID-GadisNeural", "", "") else null
        }
        if (!api.isConnected()) { warnFallback("VPS tidak tersambung"); return null }
        val (rate, pitch) = VoiceTags.prosody(tag)
        val audio = api.ttsAudio(text, voiceName(), rate, pitch)
        if (audio == null) {
            // Coba suara natural biasa bila suara kloning gagal, baru terakhir suara HP.
            if (voiceName().startsWith("clone:")) api.ttsAudio(text, "id-ID-ArdiNeural", rate, pitch)?.let {
                warnFallback("suara kloning gagal, memakai Ardi"); return it
            }
            warnFallback("suara natural VPS gagal (cek edge-tts di VPS)")
        }
        return audio
    }

    private fun warnFallback(why: String) {
        if (warnedFallback) return
        warnedFallback = true
        _state.update { it.copy(error = "Memakai suara cadangan: $why") }
    }

    private suspend fun playAudio(audio: Pair<ByteArray, String>) {
        val ext = if (audio.second.contains("wav")) "wav" else "mp3"
        val f = File(context.cacheDir, "call_${System.nanoTime()}.$ext").apply { writeBytes(audio.first) }
        val done = CompletableDeferred<Unit>()
        val p = MediaPlayer()
        player = p
        try {
            p.setDataSource(f.absolutePath)
            p.setOnCompletionListener { done.complete(Unit) }
            p.setOnErrorListener { _, _, _ -> done.complete(Unit); true }
            p.prepare()
            attachVisualizer(p.audioSessionId)
            p.start()
            val pulse = scope.launch { var t = 0f; while (isActive) { if (visualizer == null) level = 0.35f + 0.3f * kotlin.math.abs(sin(t)); t += 0.5f; delay(60) } }
            done.await()
            pulse.cancel()
        } catch (_: Exception) {
        } finally {
            runCatching { visualizer?.release() }; visualizer = null
            runCatching { p.release() }; if (player === p) player = null
            f.delete()
        }
    }

    private fun attachVisualizer(session: Int) {
        visualizer = runCatching {
            Visualizer(session).apply {
                captureSize = Visualizer.getCaptureSizeRange()[0].coerceAtLeast(128)
                setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                    override fun onWaveFormDataCapture(v: Visualizer?, wave: ByteArray?, rate: Int) {
                        if (wave == null) return
                        var sum = 0.0
                        for (b in wave) { val x = ((b.toInt() and 0xFF) - 128) / 128f; sum += x * x }
                        level = level * 0.5f + min(1f, sqrt(sum / wave.size).toFloat() * 4f) * 0.5f
                    }
                    override fun onFftDataCapture(v: Visualizer?, fft: ByteArray?, rate: Int) = Unit
                }, Visualizer.getMaxCaptureRate() / 2, true, false)
                enabled = true
            }
        }.getOrNull()
    }

    private suspend fun speakLocal(text: String, tag: String?) {
        val tts = localTts ?: TextToSpeech(context) { st ->
            localReady.complete(st == TextToSpeech.SUCCESS)
        }.also { localTts = it }
        if (!localReady.await()) return
        tts.language = Locale("id", "ID")
        val (rate, pitch) = VoiceTags.prosody(tag)
        tts.setSpeechRate(1f + (rate.trim('%', '+').toFloatOrNull() ?: 0f) / 100f)
        tts.setPitch(1f + (pitch.removeSuffix("Hz").trim('+').toFloatOrNull() ?: 0f) / 100f)
        val done = CompletableDeferred<Unit>()
        val id = "s${System.nanoTime()}"
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(u: String?) = Unit
            override fun onDone(u: String?) { if (u == id) done.complete(Unit) }
            @Deprecated("Deprecated in Java") override fun onError(u: String?) { done.complete(Unit) }
        })
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
        val pulse = scope.launch { var t = 0f; while (isActive) { level = 0.3f + 0.3f * kotlin.math.abs(sin(t)); t += 0.6f; delay(60) } }
        done.await()
        pulse.cancel()
    }

    /** Hentikan suara 9droid (tombol "Potong" atau pengguna mulai bicara). */
    fun stopSpeaking() {
        while (true) { val it = queue.tryReceive().getOrNull() ?: break; it.audio.cancel() }
        pendingSentences = 0
        runCatching { player?.stop() }
        player?.let { p -> runCatching { p.release() } }; player = null
        runCatching { localTts?.stop() }
        speaking = false; level = 0f
        speakJob?.cancel(); startSpeaker()
        if (agentDone && _state.value.phase == Phase.SPEAKING) afterSpeaking()
    }

    companion object {
        private val NUMBERS = listOf("satu", "dua", "tiga", "empat", "lima", "enam")
        private val ORDINALS = listOf("pertama", "kedua", "ketiga", "keempat", "kelima", "keenam")
        private val YES_RX = Regex("(?i)\\b(ya|iya|iyah|boleh|oke|ok|okay|lanjut|silakan|setuju|gas|yes|bisa)\\b")
        private val NO_RX = Regex("(?i)\\b(tidak|nggak|gak|enggak|jangan|batal|tolak|no|stop)\\b")
        private val STOP_RX = Regex("(?i)\\b(stop|berhenti|batal|batalkan|tunggu|hentikan|cukup)\\b")

        fun wavBytes(pcm: List<ShortArray>, sr: Int): ByteArray {
            val samples = pcm.sumOf { it.size }
            val data = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
            pcm.forEach { c -> c.forEach { data.putShort(it) } }
            val out = ByteArrayOutputStream()
            val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt(36 + samples * 2).put("WAVE".toByteArray()).put("fmt ".toByteArray())
            h.putInt(16).putShort(1).putShort(1).putInt(sr).putInt(sr * 2).putShort(2).putShort(16)
            h.put("data".toByteArray()).putInt(samples * 2)
            out.write(h.array()); out.write(data.array())
            return out.toByteArray()
        }
    }
}
