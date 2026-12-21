package com.ninedroid.app.ui.screens.settings

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.domain.runner.bool
import com.ninedroid.app.domain.runner.objs
import com.ninedroid.app.domain.runner.rpc
import com.ninedroid.app.domain.runner.str
import com.ninedroid.app.system.AudioDecode
import com.ninedroid.app.system.VoiceCall
import com.ninedroid.app.ui.components.Divider
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.PillSegmented
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.SwitchRow
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

private const val SCRIPT = "Halo, ini suara saya untuk 9droid. Hari ini saya ingin membuat aplikasi yang keren dan bermanfaat. " +
    "Apakah kamu bisa membantu saya? Tentu saja! Kita mulai dari desain, lalu fitur utama, lalu uji coba. " +
    "Kalau ada masalah, kita perbaiki bersama dengan tenang. Wah, hasilnya bagus sekali, terima kasih ya!"

/** Suara mode panggilan: pilihan suara, rekam/unggah suaraku (kloning di VPS), kamus kata, potong bicara. */
@Composable
fun VoiceProfileRows() {
    val context = LocalContext.current
    val c = (context.applicationContext as NineDroidApplication).container
    val s by c.settingsRepository.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<JsonObject?>(null) }
    var vpsProblem by remember { mutableStateOf<String?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var base by remember { mutableStateOf("id-ID-ArdiNeural") }
    var recording by remember { mutableStateOf(false) }
    var vocab by remember(s.sttVocab) { mutableStateOf(s.sttVocab) }

    LaunchedEffect(reload) {
        vpsProblem = null
        if (!c.runnerApi.isConnected()) {
            status = null
            vpsProblem = "VPS belum tersambung di aplikasi (Pengaturan → VPS Runner)."
            return@LaunchedEffect
        }
        val r = runCatching { c.runnerApi.rpc("GET", "/api/voice") }
        status = r.getOrNull()
        r.exceptionOrNull()?.let { e ->
            val m = e.message.orEmpty()
            vpsProblem = if (m.contains("versi lama", true) || m.contains("tidak dikenal", true) || m.contains("not found", true))
                "VPS tersambung, tapi runner-nya versi lama. Jalankan 9runner update di VPS, tunggu ±5 menit, lalu ketuk Cek lagi."
            else "VPS tersambung, tapi status suara gagal dibaca: ${m.take(120)}"
        }
    }

    fun upload(label: String, wav: ByteArray) {
        busy = true; msg = "Mengunggah & memproses suara…"
        scope.launch {
            msg = runCatching {
                val r = c.runnerApi.rpc(
                    "POST", "/api/voice/profiles",
                    mapOf("label" to label, "audio" to Base64.encodeToString(wav, Base64.NO_WRAP), "base" to base)
                )
                val name = r.str("name") ?: error(r.str("error") ?: "gagal")
                c.settingsRepository.update { it.copy(voiceName = "clone:$name", naturalVoice = true) }
                "Profil suara \"$label\" siap dan dipakai untuk mode panggilan."
            }.getOrElse { "Gagal: ${it.message}" }
            busy = false; reload++
        }
    }

    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true; msg = "Membaca file audio…"
            val r = runCatching { withContext(Dispatchers.IO) { AudioDecode.toWav(context, uri, 90) } }
            busy = false
            r.onSuccess { res ->
                if (res.seconds < 10f) msg = "Audio terlalu pendek (${res.seconds.toInt()} detik). Minimal 10 detik, ideal 30–90 detik."
                else upload("Suaraku", res.wav)
            }.onFailure { msg = "File tidak bisa dibaca: ${it.message}" }
        }
    }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) recording = true else msg = "Izin mikrofon ditolak" }

    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Suara mode panggilan", style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
        val st = status
        vpsProblem?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.StatusError)
            GhostButton("Cek lagi", icon = NineIcons.Refresh, color = NineColors.SecondaryText, onClick = { reload++ })
        }
        Text(
            if (st == null) "Whisper (pengenal suara akurat) & kloning suara berjalan di VPS. Tanpa itu, mode panggilan memakai suara & pengenal bawaan HP."
            else "Suara natural ${if (st.bool("tts")) "✓" else "✗ (edge-tts belum terpasang)"} · Whisper ${if (st.bool("stt")) "✓ ${st.str("stt_model")}${if (st.bool("stt_loaded")) "" else " (memuat…)"}" else "belum terpasang"} · " +
                "kloning suara ${if (st.bool("clone")) "✓" else "menyiapkan…"} · jalankan 9runner update bila belum",
            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
        )
        var playing by remember { mutableStateOf<String?>(null) }
        val profiles = st?.objs("profiles").orEmpty()
        // Tingkat suara: Gratis → Suaraku (kloning gratis di VPS) → Premium (ElevenLabs, di bawah). Cadangan otomatis ke tingkat gratis.
        val options = listOf("id-ID-GadisNeural" to "Gadis (wanita) · gratis", "id-ID-ArdiNeural" to "Ardi (pria) · gratis") +
            profiles.map { "clone:${it.str("name")}" to "🎙 ${it.str("label")} · suaraku, gratis (${it.str("seconds")?.substringBefore('.')} dtk)" }
        options.forEach { (id, label) ->
            Row(Modifier.fillMaxWidth().clickable { c.settingsRepository.update { it.copy(voiceName = id, naturalVoice = true) } }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(if (s.voiceName == id) "●" else "○", color = if (s.voiceName == id) NineColors.PrimaryText else NineColors.FaintText)
                Text("  $label", style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText, modifier = Modifier.weight(1f))
                // Dengar contoh: uji suara (termasuk hasil kloning) sebelum dipakai di panggilan.
                GhostButton(if (playing == id) "…" else "Dengar", icon = NineIcons.Speaker, color = NineColors.TertiaryText, onClick = {
                    if (playing != null) return@GhostButton
                    playing = id
                    scope.launch {
                        val audio = runCatching {
                            c.runnerApi.ttsAudio("Halo! Ini contoh suara 9droid. Apakah terdengar jelas dan natural?", id)
                        }.getOrNull()
                        if (audio == null) { msg = "Gagal membuat contoh suara — cek status di atas."; playing = null; return@launch }
                        val f = java.io.File(context.cacheDir, "voice-test." + if (audio.second.contains("wav")) "wav" else "mp3")
                        f.writeBytes(audio.first)
                        runCatching {
                            android.media.MediaPlayer().apply {
                                setDataSource(f.absolutePath)
                                setOnCompletionListener { it.release(); playing = null }
                                setOnErrorListener { mp, _, _ -> mp.release(); playing = null; true }
                                prepare(); start()
                            }
                        }.onFailure { playing = null; msg = "Tidak bisa memutar contoh: ${it.message}" }
                    }
                })
                if (id.startsWith("clone:")) GhostButton("Hapus", icon = NineIcons.Trash, color = NineColors.TertiaryText, onClick = {
                    scope.launch {
                        runCatching { c.runnerApi.rpc("DELETE", "/api/voice/profiles/${id.removePrefix("clone:")}") }
                        if (s.voiceName == id) c.settingsRepository.update { it.copy(voiceName = "id-ID-GadisNeural") }
                        reload++
                    }
                })
            }
        }
        Text("Kloning suaraku (hanya suaramu sendiri atau orang yang sudah mengizinkan)", style = MaterialTheme.typography.labelMedium, color = NineColors.SecondaryText)
        PillSegmented(
            options = listOf("id-ID-ArdiNeural", "id-ID-GadisNeural"), selected = base, onSelect = { base = it },
            label = { if (it.contains("Ardi")) "Suara dasar pria" else "Suara dasar wanita" }
        )
        com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Rekam suaraku", icon = NineIcons.Mic, loading = busy, onClick = {
                if (st == null) { msg = vpsProblem ?: "Status VPS belum terbaca"; return@SecondaryButton }
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) recording = true
                else micPerm.launch(Manifest.permission.RECORD_AUDIO)
            })
            SecondaryButton("Unggah audio", icon = NineIcons.Upload, loading = busy, onClick = {
                if (st == null) { msg = vpsProblem ?: "Status VPS belum terbaca"; return@SecondaryButton }
                pickAudio.launch("audio/*")
            })
        }
        Text("Unggah: MP3, M4A, WAV, OGG, atau voice note — 30–90 detik, satu orang, tanpa musik.",
            style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText) }
    }
    Divider(inset = 18.dp)
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Kamus kata", style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
        Text("Nama & istilah yang sering kamu ucapkan supaya tidak salah dengar (pisahkan dengan koma).",
            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
        SoftTextField(value = vocab, onValueChange = { vocab = it }, label = "mis. YukLive, Kirimly, Compose, build APK")
        if (vocab != s.sttVocab) SecondaryButton("Simpan kamus", onClick = {
            c.settingsRepository.update { it.copy(sttVocab = vocab) }
            scope.launch {
                runCatching { c.runnerApi.rpc("POST", "/api/voice/vocab", mapOf("words" to vocab.split(',').map { it.trim() }.filter { it.isNotEmpty() })) }
            }
        })
    }
    Divider(inset = 18.dp)
    SwitchRow(
        "Bisa dipotong saat bicara",
        "Di mode panggilan, langsung bicara saja untuk memotong 9droid — ia berhenti dan mendengarkan.",
        s.bargeIn, { v -> c.settingsRepository.update { it.copy(bargeIn = v) } }, horizontalPadding = 18.dp
    )

    if (recording) RecordVoiceDialog(onDismiss = { recording = false }) { wav -> recording = false; upload("Suaraku", wav) }
}

@SuppressLint("MissingPermission")
@Composable
private fun RecordVoiceDialog(onDismiss: () -> Unit, onDone: (ByteArray) -> Unit) {
    var seconds by remember { mutableIntStateOf(0) }
    var running by remember { mutableStateOf(false) }
    val chunks = remember { ArrayList<ShortArray>() }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            val sr = 22_050
            val rec = AudioRecord(MediaRecorder.AudioSource.MIC, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), sr))
            rec.startRecording()
            val buf = ShortArray(sr / 10)
            var total = 0
            try {
                while (isActive && running && total < sr * 90) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n > 0) { chunks.add(buf.copyOf(n)); total += n; seconds = total / sr }
                }
            } finally { rec.stop(); rec.release() }
        }
    }
    AlertDialog(
        onDismissRequest = { running = false; onDismiss() },
        title = { Text("Rekam suaramu") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Di ruangan sunyi, HP ±20 cm dari mulut. Bacakan dengan santai & ekspresif (ulangi bila habis):",
                    style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                Text(SCRIPT, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText)
                Text(if (running) "● Merekam… $seconds dtk (minimal 20, ideal 45–90)" else if (seconds > 0) "Terekam $seconds dtk" else "Siap merekam",
                    style = MaterialTheme.typography.labelLarge, color = if (running) NineColors.StatusError else NineColors.SecondaryText)
            }
        },
        confirmButton = {
            if (!running && seconds == 0) TextButton(onClick = { chunks.clear(); running = true }) { Text("Mulai rekam") }
            else if (running) TextButton(onClick = { running = false }) { Text("Selesai") }
            else Row {
                TextButton(onClick = { chunks.clear(); seconds = 0; running = true }) { Text("Ulangi") }
                TextButton(enabled = seconds >= 20, onClick = { onDone(VoiceCall.wavBytes(chunks.toList(), 22_050)) }) { Text("Pakai") }
            }
        },
        dismissButton = { TextButton(onClick = { running = false; onDismiss() }) { Text("Batal") } },
        containerColor = NineColors.Elevated
    )
}

private fun playBytes(context: android.content.Context, bytes: ByteArray, onDone: () -> Unit) {
    val f = java.io.File(context.cacheDir, "el-sample.mp3").apply { writeBytes(bytes) }
    runCatching {
        android.media.MediaPlayer().apply {
            setDataSource(f.absolutePath)
            setOnCompletionListener { it.release(); onDone() }
            setOnErrorListener { mp, _, _ -> mp.release(); onDone(); true }
            prepare(); start()
        }
    }.onFailure { onDone() }
}

/** ElevenLabs dengan API key pengguna: suara panggilan/bacakan, Scribe, kloning, dan tool agent. */
@Composable
fun ElevenLabsRows() {
    val context = LocalContext.current
    val c = (context.applicationContext as NineDroidApplication).container
    val el = c.elevenLabs
    val s by c.settingsRepository.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var hasKey by remember { mutableStateOf(el.hasKey()) }
    var keyInput by remember { mutableStateOf("") }
    var usage by remember { mutableStateOf<com.ninedroid.app.domain.voice.ElevenLabs.Usage?>(null) }
    var voices by remember { mutableStateOf<List<com.ninedroid.app.domain.voice.ElevenLabs.Voice>>(emptyList()) }
    var msg by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf<String?>(null) }
    var showAll by remember { mutableStateOf(false) }
    var recording by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(hasKey, reload) {
        if (!hasKey) return@LaunchedEffect
        runCatching { el.usage() }.onSuccess { usage = it }.onFailure { msg = it.message }
        runCatching { el.voices() }.onSuccess { voices = it }.onFailure { msg = it.message }
    }

    fun cloneFrom(wav: ByteArray) {
        busy = true; msg = "Mengunggah ke ElevenLabs…"
        scope.launch {
            msg = runCatching {
                val id = el.clone("Suaraku 9droid", wav, "suaraku.wav", "audio/wav")
                c.settingsRepository.update { it.copy(voiceName = "el:$id", naturalVoice = true, elevenVoiceLabel = "Suaraku 9droid") }
                reload++
                "Suara kloning siap dan sudah dipilih. Coba tekan Dengar."
            }.getOrElse { "Kloning gagal: ${it.message}" }
            busy = false
        }
    }
    val pickAudio = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val r = runCatching { withContext(Dispatchers.IO) { AudioDecode.toWav(context, uri, 120) } }
            r.onSuccess { res ->
                if (res.seconds < 10f) msg = "Audio terlalu pendek (${res.seconds.toInt()} detik). Ideal 1–2 menit."
                else cloneFrom(res.wav)
            }.onFailure { msg = "File tidak bisa dibaca: ${it.message}" }
        }
    }
    val micPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) recording = true else msg = "Izin mikrofon ditolak" }

    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Suara premium · ElevenLabs (opsional)", style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
        Text(
            "Suara paling natural untuk panggilan & bacakan jawaban, pengenal suara Scribe, kloning suara, dan tool agent " +
                "(buat suara, efek suara, musik). Memakai kredit akun ElevenLabs-mu.",
            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
        )
        if (!hasKey) {
            SoftTextField(
                keyInput, { keyInput = it }, "API key ElevenLabs", placeholder = "sk_…", isSecret = true, monospace = true,
                supportingText = "Buat di elevenlabs.io → Developers → API Keys. Disimpan terenkripsi di HP ini; dikirim ke VPS hanya saat agent memakainya."
            )
            SecondaryButton("Simpan & cek", icon = NineIcons.Key, loading = busy, enabled = keyInput.isNotBlank() && !busy, onClick = {
                busy = true; msg = null
                scope.launch {
                    el.setKey(keyInput)
                    runCatching { el.usage() }
                        .onSuccess { usage = it; hasKey = true; keyInput = ""; msg = "Terhubung." }
                        .onFailure { el.setKey(null); msg = "Key ditolak: ${it.message}" }
                    busy = false
                }
            })
        } else {
            usage?.let { u ->
                Text("Terhubung · paket ${u.tier} · kredit terpakai ${u.used} dari ${u.limit}",
                    style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText)
                val left = u.limit - u.used
                if (u.limit > 0 && left < u.limit / 20) {
                    val reset = if (u.resetUnix > 0) java.text.SimpleDateFormat("d MMM", java.util.Locale("id", "ID"))
                        .format(java.util.Date(u.resetUnix * 1000)) else "bulan depan"
                    Text(
                        "Sisa kredit tinggal $left — suara & pengenal ElevenLabs akan gagal dan 9droid memakai suara cadangan. " +
                            "Kredit direset $reset. Cek juga batas kredit API key di elevenlabs.io → Developers → API Keys.",
                        style = MaterialTheme.typography.bodySmall, color = NineColors.StatusError
                    )
                }
            }
            Text("Model suara", style = MaterialTheme.typography.labelMedium, color = NineColors.SecondaryText)
            PillSegmented(
                options = listOf(
                    com.ninedroid.app.domain.voice.ElevenLabs.MODEL_CALL,
                    com.ninedroid.app.domain.voice.ElevenLabs.MODEL_FLASH,
                    com.ninedroid.app.domain.voice.ElevenLabs.MODEL_BEST
                ),
                selected = s.elevenModel, onSelect = { m -> c.settingsRepository.update { it.copy(elevenModel = m) } },
                label = {
                    when (it) {
                        com.ninedroid.app.domain.voice.ElevenLabs.MODEL_FLASH -> "Hemat"
                        com.ninedroid.app.domain.voice.ElevenLabs.MODEL_BEST -> "Terbaik"
                        else -> "Ekspresif"
                    }
                }
            )
            Text(
                when (s.elevenModel) {
                    com.ninedroid.app.domain.voice.ElevenLabs.MODEL_FLASH -> "Flash v2.5: paling murah & cepat, tanpa ekspresi emosi."
                    com.ninedroid.app.domain.voice.ElevenLabs.MODEL_BEST -> "v4: kualitas tertinggi, sedikit lebih lambat — cocok untuk bacakan jawaban panjang."
                    else -> "v4 Turbo: cepat (±100 ms) dan mengikuti emosi maskot (senang, sedih, kaget, …). Disarankan untuk panggilan."
                },
                style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText
            )
            Text("Pilih suara (${voices.size})", style = MaterialTheme.typography.labelMedium, color = NineColors.SecondaryText)
            voices.take(if (showAll) 100 else 8).forEach { v ->
                val id = "el:${v.id}"
                Row(
                    Modifier.fillMaxWidth().clickable {
                        c.settingsRepository.update { it.copy(voiceName = id, naturalVoice = true, elevenVoiceLabel = v.name) }
                    }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (s.voiceName == id) "●" else "○", color = if (s.voiceName == id) NineColors.PrimaryText else NineColors.FaintText)
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(v.name, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText)
                        if (v.labels.isNotBlank() || v.category.isNotBlank())
                            Text(listOf(v.category, v.labels).filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText, maxLines = 1)
                    }
                    GhostButton(if (playing == id) "…" else "Dengar", icon = NineIcons.Speaker, color = NineColors.TertiaryText, onClick = {
                        if (playing != null) return@GhostButton
                        playing = id
                        scope.launch {
                            runCatching { el.tts("Halo! Ini contoh suara ElevenLabs di 9droid. Terdengar natural, kan?", v.id, s.elevenModel) }
                                .onSuccess { playBytes(context, it) { playing = null } }
                                .onFailure { msg = it.message; playing = null }
                        }
                    })
                    if (v.category == "cloned") GhostButton("Hapus", icon = NineIcons.Trash, color = NineColors.TertiaryText, onClick = {
                        scope.launch {
                            runCatching { el.deleteVoice(v.id) }.onFailure { msg = it.message }
                            if (s.voiceName == id) c.settingsRepository.update { it.copy(voiceName = "id-ID-GadisNeural", elevenVoiceLabel = "") }
                            reload++
                        }
                    })
                }
            }
            if (voices.size > 8) GhostButton(if (showAll) "Tampilkan lebih sedikit" else "Lihat semua suara", onClick = { showAll = !showAll })
            SwitchRow(
                "Pengenal suara ElevenLabs Scribe",
                "Ucapanmu di panggilan dikenali ElevenLabs (akurat, tanpa VPS). Memakai kredit per menit audio.",
                s.elevenStt, { v -> c.settingsRepository.update { it.copy(elevenStt = v) } }, horizontalPadding = 0.dp
            )
            Text("Kloning suaramu di ElevenLabs (butuh paket berbayar; hanya suaramu sendiri atau orang yang mengizinkan)",
                style = MaterialTheme.typography.labelMedium, color = NineColors.SecondaryText)
            com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Rekam suaraku", icon = NineIcons.Mic, loading = busy, onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) recording = true
                    else micPerm.launch(Manifest.permission.RECORD_AUDIO)
                })
                SecondaryButton("Unggah audio", icon = NineIcons.Upload, loading = busy, onClick = { pickAudio.launch("audio/*") })
            }
            GhostButton("Hapus API key", icon = NineIcons.Trash, color = NineColors.TertiaryText, onClick = {
                el.setKey(null); hasKey = false; usage = null; voices = emptyList()
                if (s.voiceName.startsWith("el:")) c.settingsRepository.update { it.copy(voiceName = "id-ID-GadisNeural", elevenVoiceLabel = "", elevenStt = false) }
                msg = "API key dihapus."
            })
        }
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText) }
    }
    if (recording) RecordVoiceDialog(onDismiss = { recording = false }) { wav -> recording = false; cloneFrom(wav) }
}
