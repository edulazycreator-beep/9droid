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
    private val onUserText: (String, Boolean) -> Unit
) {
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

    // Antrean bicara
    private val queue = Channel<Pair<String, String?>>(Channel.UNLIMITED)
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
            vpsStt = runCatching { api.isConnected() && api.rpc("GET", "/api/voice")["stt"]?.jsonPrimitive?.content == "true" }.getOrDefault(false)
            _state.update { it.copy(engine = if (vpsStt) "Whisper (VPS)" else "Pengenal suara HP") }
            startSpeaker()
            listen()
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
        if (!speaking && agentDone) _state.update { it.copy(phase = Phase.LISTENING, error = null) }
        if (vpsStt) { if (recordJob?.isActive != true) recordJob = scope.launch(Dispatchers.IO) { recordLoop() } }
        else if (!speaking && agentDone) listenWithRecognizer()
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
            while (scope.isActive && _state.value.phase != Phase.ENDED) {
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
                    val th = if (talkingOver) max(floor * 5f, 0.06f) else max(floor * 3f, 0.015f)
                    loud = if (rms > th) loud + 1 else 0
                    if (loud >= (if (talkingOver) 14 else 4)) {
                        inSpeech = true; quiet = 0
                        utter.clear(); utter.addAll(pre); pre.clear()
                        if (talkingOver) withContext(Dispatchers.Main) { stopSpeaking() } // dipotong pengguna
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
            api.rpc(
                "POST", "/api/stt",
                mapOf("audio" to Base64.encodeToString(wav, Base64.NO_WRAP), "lang" to "id", "words" to vocab())
            ).str("text").orEmpty().trim()
        }.getOrElse { e ->
            _state.update { it.copy(phase = Phase.LISTENING, error = "Gagal mengenali suara: ${e.message}") }
            return
        }
        if (text.length < 2) { _state.update { it.copy(phase = Phase.LISTENING) }; return }
        withContext(Dispatchers.Main) { deliver(text) }
    }

    private fun deliver(text: String) {
        val interrupted = !agentDone
        _state.update { it.copy(phase = Phase.WAITING, userText = text, sentence = "") }
        fullText = ""; spoken = 0; agentDone = false
        onUserText(text, interrupted)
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
        if (done && !text.startsWith(fullText.take(spoken))) {
            // Jawaban final berbeda dari aliran: lanjutkan dari posisi setara.
            spoken = min(spoken, text.length)
        }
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
        queue.trySend(text to tag)
    }

    private fun startSpeaker() {
        speakJob = scope.launch {
            for ((text, tag) in queue) {
                val audio = fetchAudio(text, tag)
                speaking = true
                _state.update { it.copy(phase = Phase.SPEAKING, sentence = text, mood = VoiceTags.mood(tag)) }
                if (audio != null) playAudio(audio) else speakLocal(text, tag)
                pendingSentences = max(0, pendingSentences - 1)
                if (pendingSentences == 0) {
                    speaking = false; level = 0f
                    if (agentDone) afterSpeaking() else _state.update { it.copy(phase = Phase.WAITING) }
                }
            }
        }
    }

    private fun afterSpeaking() {
        if (_state.value.phase == Phase.ENDED) return
        _state.update { it.copy(phase = if (muted) Phase.MUTED else Phase.LISTENING, mood = null) }
        listen()
    }

    private var warnedFallback = false

    private suspend fun fetchAudio(text: String, tag: String?): Pair<ByteArray, String>? {
        if (!naturalVoice()) return null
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
        _state.update { it.copy(error = "Memakai suara HP: $why") }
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
        while (queue.tryReceive().isSuccess) Unit
        pendingSentences = 0
        runCatching { player?.stop() }
        player?.let { p -> runCatching { p.release() } }; player = null
        runCatching { localTts?.stop() }
        speaking = false; level = 0f
        speakJob?.cancel(); startSpeaker()
        if (agentDone && _state.value.phase == Phase.SPEAKING) afterSpeaking()
    }

    companion object {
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
