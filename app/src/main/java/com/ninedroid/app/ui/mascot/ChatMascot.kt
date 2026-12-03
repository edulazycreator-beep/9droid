package com.ninedroid.app.ui.mascot

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.ui.screens.chat.ChatUiState
import com.ninedroid.app.ui.theme.NineColors
import kotlinx.coroutines.delay

/** Maskot kecil di pojok chat: ekspresinya mengikuti kerja agent. */
@Composable
fun ChatMascot(state: ChatUiState, modifier: Modifier = Modifier, hidden: Boolean = false) {
    val c = (LocalContext.current.applicationContext as NineDroidApplication).container
    val s by c.settingsRepository.settings.collectAsState()
    if (!s.mascotInChat || (state.messages.isEmpty() && !state.streaming.active)) return
    var justFinished by remember { mutableStateOf(false) }
    var wasActive by remember { mutableStateOf(state.streaming.active) }
    LaunchedEffect(state.streaming.active) {
        val was = wasActive
        wasActive = state.streaming.active
        if (was && !state.streaming.active && state.messages.lastOrNull()?.isError != true) {
            justFinished = true; delay(3500); justFinished = false
        }
    }
    val mood = MascotMood.from(state, offline = s.offlineOnly && c.offlineLlm.ready, justFinished = justFinished)
    val alpha by androidx.compose.animation.core.animateFloatAsState(if (hidden) 0f else 1f, tween(200), label = "mascotHide")
    Column(modifier.padding(end = 10.dp, bottom = 6.dp).graphicsLayer { this.alpha = alpha }, horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        AnimatedVisibility(mood != MascotMood.HAPPY, enter = scaleIn(tween(160)), exit = fadeOut()) {
            Text(
                when (mood) {
                    MascotMood.THINKING -> "Berpikir…"
                    MascotMood.WORKING -> "Bekerja…"
                    MascotMood.ASKING -> "Menunggu jawabanmu"
                    MascotMood.SUCCESS -> "Selesai!"
                    MascotMood.SAD -> "Ada yang gagal"
                    MascotMood.ANGRY -> "Cek API key"
                    MascotMood.SLEEP -> "Mode offline"
                    MascotMood.DIZZY -> "Pusing…"
                    else -> mood.label
                },
                style = MaterialTheme.typography.labelSmall,
                color = NineColors.SecondaryText,
                modifier = Modifier.background(NineColors.Surface, com.ninedroid.app.ui.theme.Radius.Pill).padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
        Mascot(mood, 76.dp)
    }
}

/** Intro pembuka: maskot muncul, melompat, lalu memudar (bisa diketuk untuk lewati). */
@Composable
fun MascotIntro() {
    val c = (LocalContext.current.applicationContext as NineDroidApplication).container
    val context = LocalContext.current
    val s = remember { c.settingsRepository.current }
    // Sekali sehari saja (bukan tiap aplikasi dibuka), dan bisa dimatikan di Pengaturan → Maskot.
    var show by remember {
        val prefs = context.getSharedPreferences("mascot", android.content.Context.MODE_PRIVATE)
        val today = java.time.LocalDate.now().toString()
        val ok = s.mascotIntro && !s.reduceMotion && prefs.getString("intro_day", "") != today
        if (ok) prefs.edit().putString("intro_day", today).apply()
        mutableStateOf(ok)
    }
    var mood by remember { mutableStateOf(MascotMood.SLEEP) }
    LaunchedEffect(Unit) {
        if (!show) return@LaunchedEffect
        delay(350); mood = MascotMood.WINK
        delay(450); mood = MascotMood.SUCCESS
        delay(900); show = false
    }
    AnimatedVisibility(show, exit = fadeOut(tween(260))) {
        Box(
            Modifier
                .fillMaxSize()
                .background(NineColors.PageGround)
                .clickable(remember { MutableInteractionSource() }, null) { show = false },
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Mascot(mood, 200.dp, interactive = false)
                Text("9droid", style = MaterialTheme.typography.headlineSmall, color = NineColors.PrimaryText)
            }
        }
    }
}
