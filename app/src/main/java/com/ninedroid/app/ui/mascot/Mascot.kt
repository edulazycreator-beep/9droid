package com.ninedroid.app.ui.mascot

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ninedroid.app.NineDroidApplication
import kotlinx.coroutines.delay

private val RED = Color(0xFFE5383B)
private val HEAD = Color(0xFF2A2A32)
private val EYE = Color(0xFFFAF8F9)

/**
 * Maskot 9droid (2D, digambar langsung — ringan, tanpa mesin 3D).
 * Ketuk = malu · ketuk 2x = senang · ketuk 5x cepat = pura-pura marah · tahan = pengaturan maskot.
 */
@Composable
fun Mascot(
    mood: MascotMood,
    size: Dp,
    modifier: Modifier = Modifier,
    interactive: Boolean = true,
    level: () -> Float = { 0f },
    talking: Boolean = false,
    listening: Boolean = false,
    /** true = tampilkan [mood] apa adanya (studio ekspresi); false = pakai ekspresi pilihan pengguna. */
    raw: Boolean = false
) {
    val c = (LocalContext.current.applicationContext as NineDroidApplication).container
    val settings by c.settingsRepository.settings.collectAsState()
    @Suppress("NAME_SHADOWING")
    val mood = if (raw) mood else MascotMoods.remap(mood, settings.mascotMoods)
    // Reaksi sentuhan sesaat, lalu kembali ke ekspresi dari keadaan agent.
    var reaction by remember { mutableStateOf<MascotMood?>(null) }
    var taps by remember { mutableIntStateOf(0) }
    LaunchedEffect(reaction) { if (reaction != null) { delay(1_400); reaction = null } }
    LaunchedEffect(taps) { if (taps > 0) { delay(900); taps = 0 } }
    val shown = reaction ?: if (listening) MascotMood.LISTENING else mood
    // Tahan maskot = pengaturan maskot langsung di tempat (tanpa masuk Pengaturan).
    var showSettings by remember { mutableStateOf(false) }
    val touch = if (!interactive) Modifier else Modifier.pointerInput(Unit) {
        detectTapGestures(
            onTap = { taps++; reaction = if (taps >= 5) MascotMood.ANGRY else MascotMood.SHY },
            onDoubleTap = { reaction = MascotMood.HAPPY },
            onLongPress = { showSettings = true }
        )
    }
    Box(modifier.size(size).then(touch), contentAlignment = Alignment.Center) {
        Mascot2D(shown, Modifier.fillMaxSize(), animate = !settings.reduceMotion, level = if (talking) level else { { 0f } })
        MoodOverlay(shown, size)
    }
    if (showSettings) com.ninedroid.app.ui.components.Sheet(
        title = "Maskot", subtitle = "Ketuk = malu · ketuk 2x = senang · ketuk 5x = pura-pura marah", onDismiss = { showSettings = false }
    ) { MascotSettingsRows() }
}

/** Hiasan 2D di atas maskot: tanda tanya, Zzz, bintang, tanda seru. */
@Composable
private fun MoodOverlay(mood: MascotMood, size: Dp) {
    val (text, color) = when (mood) {
        MascotMood.ASKING -> "?" to EYE
        MascotMood.SLEEP -> "z z" to EYE.copy(alpha = 0.8f)
        MascotMood.SUCCESS -> "✦" to Color(0xFFFFD166)
        MascotMood.ANGRY -> "!" to RED
        MascotMood.THINKING -> "…" to EYE.copy(alpha = 0.7f)
        else -> "" to EYE
    }
    val inf = rememberInfiniteTransition(label = "overlay")
    val float by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Reverse), label = "f")
    AnimatedVisibility(text.isNotEmpty(), enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.size(size)) {
            Text(
                text, color = color, fontSize = (size.value * 0.16f).sp,
                modifier = Modifier.align(Alignment.TopEnd).offset(x = -(size * 0.08f), y = size * (0.12f - float * 0.05f))
            )
        }
    }
}

/** Maskot 2D: digambar dengan Canvas, animasi ringan (mati bila "kurangi gerakan" aktif). */
@Composable
fun Mascot2D(mood: MascotMood, modifier: Modifier = Modifier, animate: Boolean = true, level: () -> Float = { 0f }) {
    var talk by remember { mutableStateOf(0f) }
    LaunchedEffect(level) { while (true) { talk = talk * 0.5f + level().coerceIn(0f, 1f) * 0.5f; delay(50) } }
    val inf = rememberInfiniteTransition(label = "m2d")
    val bob by inf.animateFloat(-1f, 1f, infiniteRepeatable(tween(1300), RepeatMode.Reverse), label = "bob")
    val wob by inf.animateFloat(-1f, 1f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "wob")
    Canvas(modifier) {
        val s = this.size.minDimension / 512f
        val dy = if (animate) bob * 6f * s else 0f
        val tilt = when (mood) {
            MascotMood.ASKING -> -9f
            MascotMood.DIZZY -> if (animate) wob * 10f else 8f
            MascotMood.SHY -> 6f
            else -> 0f
        }
        translate(0f, dy + if (mood == MascotMood.SAD) 10f * s else 0f) {
            rotate(tilt, Offset(256f * s, 300f * s)) { drawDroid(s, mood, if (animate) wob else 0f, talk) }
        }
    }
}

private fun DrawScope.drawDroid(s: Float, mood: MascotMood, wob: Float, talk: Float = 0f) {
    fun p(x: Float, y: Float) = Offset(x * s, y * s)
    val ant = Stroke(20f * s, cap = StrokeCap.Round)
    rotate(if (mood == MascotMood.WORKING) wob * 4f else 0f, p(256f, 224f)) {
        drawCircle(RED, 30f * s, p(256f, 138f), style = ant)
        drawPath(Path().apply { moveTo(286f * s, 138f * s); cubicTo(286f * s, 186f * s, 256f * s, 188f * s, 256f * s, 224f * s) }, RED, style = ant)
        if (mood != MascotMood.SLEEP) drawCircle(EYE, 8f * s, p(256f, 138f))
    }
    drawRoundRect(HEAD, p(92f, 220f), Size(328f * s, 196f * s), CornerRadius(98f * s))
    val vh = 82f * (1f + talk * 0.38f)
    drawRoundRect(RED, p(132f, 319f - vh / 2), Size(248f * s, vh * s), CornerRadius(vh / 2 * s))
    val st = Stroke(16f * s, cap = StrokeCap.Round)
    fun arc(cx: Float, lift: Float, y: Float = 329f) =
        drawPath(Path().apply { moveTo((cx - 22f) * s, y * s); quadraticBezierTo(cx * s, (y - lift) * s, (cx + 22f) * s, y * s) }, EYE, style = st)
    fun bar(cx: Float, y: Float = 319f) = drawLine(EYE, p(cx - 20f, y), p(cx + 20f, y), 14f * s, StrokeCap.Round)
    when (mood.eyes) {
        "happy" -> { arc(204f, 28f); arc(308f, 28f) }
        "wink" -> { arc(204f, 28f); bar(308f) }
        "shy" -> { arc(204f, 20f); arc(308f, 20f) }
        "dot" -> { drawCircle(EYE, 15f * s, p(214f, 319f)); drawCircle(EYE, 15f * s, p(318f, 319f)) }
        "ask" -> { drawCircle(EYE, 18f * s, p(204f, 319f)); drawCircle(EYE, 11f * s, p(308f, 319f)) }
        "focus", "sleep" -> { bar(204f); bar(308f) }
        "sad" -> { arc(204f, -24f, 309f); arc(308f, -24f, 309f) }
        "angry" -> {
            drawLine(EYE, p(180f, 300f), p(228f, 318f), 16f * s, StrokeCap.Round); drawLine(EYE, p(332f, 300f), p(284f, 318f), 16f * s, StrokeCap.Round)
            drawCircle(EYE, 10f * s, p(210f, 332f)); drawCircle(EYE, 10f * s, p(302f, 332f))
        }
        "x" -> listOf(204f, 308f).forEach { cx ->
            drawLine(EYE, p(cx - 16f, 303f), p(cx + 16f, 335f), 12f * s, StrokeCap.Round)
            drawLine(EYE, p(cx - 16f, 335f), p(cx + 16f, 303f), 12f * s, StrokeCap.Round)
        }
    }
    if (mood == MascotMood.SAD) { drawOval(Color(0xFF7FB3FF), p(196f, 370f), Size(16f * s, 26f * s)); drawOval(Color(0xFF7FB3FF), p(300f, 370f), Size(16f * s, 26f * s)) }
    if (mood == MascotMood.SHY || mood == MascotMood.WINK) {
        drawOval(Color(0xFFFF8A8F).copy(alpha = 0.6f), p(130f, 378f), Size(40f * s, 20f * s))
        drawOval(Color(0xFFFF8A8F).copy(alpha = 0.6f), p(342f, 378f), Size(40f * s, 20f * s))
    }
}
