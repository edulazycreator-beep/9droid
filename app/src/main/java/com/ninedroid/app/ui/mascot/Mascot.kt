package com.ninedroid.app.ui.mascot

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.TextureView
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
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.ninedroid.app.NineDroidApplication
import kotlinx.coroutines.delay
import kotlin.math.sqrt

private val RED = Color(0xFFE5383B)
private val HEAD = Color(0xFF2A2A32)
private val EYE = Color(0xFFFAF8F9)

/**
 * Maskot 9droid. 3D (Filament) bila diaktifkan & didukung perangkat; selain itu versi 2D.
 * Ketuk = kedip/malu · ketuk 5x = pura-pura marah · tekan lama = dielus · geser = memutar kepala ·
 * miringkan HP = kepala mengikuti · goyangkan HP = pusing.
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
    var failed by remember { mutableStateOf(false) }
    val use3d = settings.mascot3d && !failed && size >= 64.dp && MascotRenderer.available
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        if (use3d) {
            Mascot3D(mood, interactive, settings.mascotGyro, settings.reduceMotion, level, talking, listening) { failed = true }
        } else {
            Mascot2D(mood, Modifier.fillMaxSize(), animate = !settings.reduceMotion, level = if (talking) level else { { 0f } })
        }
        MoodOverlay(mood, size)
    }
}

@Composable
private fun Mascot3D(
    mood: MascotMood, interactive: Boolean, gyro: Boolean, reduceMotion: Boolean,
    level: () -> Float, talking: Boolean, listening: Boolean, onFail: () -> Unit
) {
    val context = LocalContext.current
    var renderer by remember { mutableStateOf<MascotRenderer?>(null) }
    var taps by remember { mutableIntStateOf(0) }

    LaunchedEffect(mood, renderer) { renderer?.mood = mood }
    LaunchedEffect(reduceMotion, renderer) { renderer?.reduceMotion = reduceMotion }
    LaunchedEffect(talking, listening, renderer) {
        renderer?.let { it.talking = talking; it.listening = listening; it.levelProvider = level }
    }
    LaunchedEffect(taps) { if (taps > 0) { delay(1200); taps = 0 } }

    // Jeda saat aplikasi tidak terlihat (hemat baterai).
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, renderer) {
        val r = renderer
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> r?.start()
                Lifecycle.Event.ON_PAUSE -> r?.stop()
                else -> Unit
            }
        }
        lifecycle.addObserver(obs)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) r?.start()
        onDispose { lifecycle.removeObserver(obs); r?.stop() }
    }

    // Giroskop/akselerometer: kepala mengikuti kemiringan HP; goyang → pusing.
    DisposableEffect(gyro, interactive, renderer) {
        val r = renderer
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val acc = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        var lastShake = 0L
        val listener = object : SensorEventListener {
            override fun onSensorChanged(ev: SensorEvent) {
                val (x, y, z) = Triple(ev.values[0], ev.values[1], ev.values[2])
                val g = sqrt(x * x + y * y + z * z)
                val now = System.currentTimeMillis()
                if (g > 22f && now - lastShake > 2500) { lastShake = now; r?.flash(MascotMood.DIZZY, 2500) }
                if (gyro) { r?.lookX = (-x / 6f).coerceIn(-1f, 1f); r?.lookY = ((y - 6f) / 6f).coerceIn(-1f, 1f) * -0.6f }
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) = Unit
        }
        if (r != null && interactive && acc != null) sm.registerListener(listener, acc, SensorManager.SENSOR_DELAY_UI)
        onDispose { sm.unregisterListener(listener) }
    }

    AndroidView(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (!interactive) Modifier else Modifier
                    .pointerInput(renderer) {
                        detectTapGestures(
                            onTap = {
                                taps++
                                if (taps >= 5) { taps = 0; renderer?.flash(MascotMood.ANGRY, 1800) } else renderer?.poke()
                            },
                            onLongPress = { renderer?.pet() }
                        )
                    }
                    .pointerInput(renderer) {
                        detectDragGestures(
                            onDragEnd = { renderer?.lookX = 0f; renderer?.lookY = 0f },
                            onDragCancel = { renderer?.lookX = 0f; renderer?.lookY = 0f }
                        ) { change, _ ->
                            val r = renderer ?: return@detectDragGestures
                            r.lookX = ((change.position.x / size.width) * 2f - 1f).coerceIn(-1f, 1f)
                            r.lookY = ((change.position.y / size.height) * 2f - 1f).coerceIn(-1f, 1f)
                        }
                    }
            ),
        factory = { ctx ->
            TextureView(ctx).also { tv ->
                runCatching { MascotRenderer(ctx, tv) }
                    .onSuccess { renderer = it }
                    .onFailure { onFail() }
            }
        },
        onRelease = { renderer?.destroy(); renderer = null }
    )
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

/** Versi 2D ringan (ukuran kecil, perangkat tanpa 3D, atau 3D dimatikan). */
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
