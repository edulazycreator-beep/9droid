package com.ninedroid.app.ui.mascot

import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.system.VoiceCall
import com.ninedroid.app.ui.screens.chat.ChatUiState
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons

/**
 * Layar panggilan suara dengan maskot besar: dengar → kenali → agent menjawab → dibacakan per kalimat,
 * bisa dipotong kapan saja, lalu mendengar lagi tanpa disentuh.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceCallScreen(
    state: ChatUiState,
    onSend: (text: String, interrupt: Boolean) -> Unit,
    onClose: () -> Unit,
    onAnswer: (String?) -> Unit = {},
    onApproval: (Boolean) -> Unit = {}
) {
    var showVoiceSettings by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val context = LocalContext.current
    val c = (context.applicationContext as NineDroidApplication).container
    val call = remember {
        VoiceCall(
            context = context.applicationContext,
            api = c.runnerApi,
            voiceName = { c.settingsRepository.current.voiceName },
            naturalVoice = { c.settingsRepository.current.naturalVoice },
            bargeIn = { c.settingsRepository.current.bargeIn },
            vocab = { c.settingsRepository.current.sttVocab.split(',').map { it.trim() }.filter { it.isNotEmpty() } },
            onUserText = onSend,
            onAnswer = { onAnswer(it) },
            onApproval = onApproval,
            eleven = c.elevenLabs,
            elevenModel = { c.settingsRepository.current.elevenModel },
            elevenStt = { c.settingsRepository.current.elevenStt }
        )
    }
    // Pertanyaan & permintaan izin agent dibacakan; jawabannya lewat suara (atau tombol di bawah).
    val pendingQ = state.question?.question
    val pendingA = state.approval?.request
    LaunchedEffect(pendingQ) { if (pendingQ != null) call.askQuestion(pendingQ.question, pendingQ.options) else if (pendingA == null) call.clearAsk() }
    LaunchedEffect(pendingA) { if (pendingA != null) call.askApproval(pendingA.summary) else if (pendingQ == null) call.clearAsk() }
    DisposableEffect(Unit) {
        c.tts.stop()
        call.start()
        onDispose { call.end() }
    }
    val cs by call.state.collectAsState()

    // Alirkan jawaban agent ke mesin suara: per kalimat selagi ditulis, lalu teks final.
    LaunchedEffect(state.streaming.text) { if (state.streaming.active) call.onAgentText(state.streaming.text, false) }
    var wasActive by remember { mutableStateOf(false) }
    LaunchedEffect(state.streaming.active) {
        if (state.streaming.active) { wasActive = true; return@LaunchedEffect }
        if (!wasActive) return@LaunchedEffect
        wasActive = false
        val last = state.messages.lastOrNull()
        when {
            last == null -> call.onAgentText("", true)
            last.isError -> call.onAgentText("[sedih] Maaf, ada kendala: ${last.content.take(160)}", true)
            last.role == MessageRole.ASSISTANT -> call.onAgentText(last.content, true)
            else -> call.onAgentText("", true)
        }
    }

    val mood = when (cs.phase) {
        VoiceCall.Phase.LISTENING, VoiceCall.Phase.HEARING -> MascotMood.LISTENING
        VoiceCall.Phase.TRANSCRIBING -> MascotMood.THINKING
        VoiceCall.Phase.WAITING -> MascotMood.from(state).let { if (it == MascotMood.HAPPY) MascotMood.THINKING else it }
        VoiceCall.Phase.SPEAKING -> cs.mood ?: MascotMood.HAPPY
        VoiceCall.Phase.MUTED -> MascotMood.SLEEP
        VoiceCall.Phase.ERROR -> MascotMood.SAD
        else -> MascotMood.HAPPY
    }
    val status = when (cs.phase) {
        VoiceCall.Phase.STARTING -> "Menyambung…"
        VoiceCall.Phase.LISTENING -> "Mendengarkan — silakan bicara"
        VoiceCall.Phase.HEARING -> "Mendengar…"
        VoiceCall.Phase.TRANSCRIBING -> "Memahami ucapanmu…"
        VoiceCall.Phase.WAITING -> if (MascotMood.from(state) == MascotMood.WORKING) "Sedang bekerja…" else "Berpikir…"
        VoiceCall.Phase.SPEAKING -> "Bicara — potong kapan saja"
        VoiceCall.Phase.MUTED -> "Mikrofon dibisukan"
        VoiceCall.Phase.ERROR -> cs.error ?: "Ada masalah"
        VoiceCall.Phase.ENDED -> "Panggilan selesai"
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
            .clickable(remember { MutableInteractionSource() }, null) {}
            .systemBarsPadding()
    ) {
        Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(state.selectedAgent?.let { "${it.emoji} ${it.name}" } ?: "9droid", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
            Text(cs.engine, style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
            Spacer(Modifier.weight(1f))
            Mascot(
                mood, 250.dp,
                level = { call.level },
                talking = cs.phase == VoiceCall.Phase.SPEAKING,
                listening = cs.phase == VoiceCall.Phase.LISTENING || cs.phase == VoiceCall.Phase.HEARING
            )
            Spacer(Modifier.height(18.dp))
            Text(status, style = MaterialTheme.typography.labelLarge, color = NineColors.SecondaryText)
            Spacer(Modifier.height(14.dp))
            if (cs.userText.isNotBlank()) Text(
                "“${cs.userText}”", style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText,
                textAlign = TextAlign.Center, maxLines = 3
            )
            if (cs.sentence.isNotBlank() && cs.phase == VoiceCall.Phase.SPEAKING) Text(
                cs.sentence, style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText,
                textAlign = TextAlign.Center, maxLines = 4, modifier = Modifier.padding(top = 8.dp)
            )
            if (pendingQ != null) {
                Text(pendingQ.question, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    pendingQ.options.take(6).forEachIndexed { i, o ->
                        Text("${i + 1}. $o", style = MaterialTheme.typography.labelMedium, color = NineColors.PrimaryText,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(NineColors.Elevated)
                                .clickable { call.clearAsk(); onAnswer(o) }.padding(horizontal = 12.dp, vertical = 7.dp))
                    }
                }
            }
            if (pendingA != null) {
                Text("Izin: ${pendingA.summary}", style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText,
                    textAlign = TextAlign.Center, modifier = Modifier.padding(top = 10.dp))
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf("Boleh" to true, "Jangan" to false).forEach { (label, ok) ->
                        Text(label, style = MaterialTheme.typography.labelLarge, color = NineColors.PrimaryText,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(NineColors.Elevated)
                                .clickable { call.clearAsk(); onApproval(ok) }.padding(horizontal = 18.dp, vertical = 8.dp))
                    }
                }
            }
            cs.error?.takeIf { cs.phase != VoiceCall.Phase.ERROR }?.let {
                Text(it, style = MaterialTheme.typography.labelSmall, color = NineColors.StatusError, textAlign = TextAlign.Center)
            }
            Spacer(Modifier.weight(1f))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                CallButton(if (cs.phase == VoiceCall.Phase.MUTED) "Nyalakan mic" else "Bisukan", NineIcons.Mic, NineColors.Surface) { call.toggleMute() }
                CallButton("Akhiri", NineIcons.Close, Color(0xFFE5383B)) { call.end(); onClose() }
                CallButton("Potong", NineIcons.Stop, NineColors.Surface) { call.stopSpeaking() }
                CallButton("Suara", NineIcons.Settings, NineColors.Surface) { showVoiceSettings = true }
            }
            // Pengaturan suara langsung dari layar panggilan.
            if (showVoiceSettings) com.ninedroid.app.ui.components.Sheet(title = "Suara", onDismiss = { showVoiceSettings = false }) {
                com.ninedroid.app.ui.screens.settings.VoiceQuickSettings()
            }
        }
    }
}

@Composable
private fun CallButton(label: String, icon: ImageVector, bg: Color, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(64.dp).background(bg, CircleShape).clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) { Icon(icon, label, tint = NineColors.PrimaryText, modifier = Modifier.size(26.dp)) }
        Text(label, style = MaterialTheme.typography.labelSmall, color = NineColors.SecondaryText)
    }
}
