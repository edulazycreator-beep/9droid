package com.ninedroid.app.ui.components

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/** Satu goresan: titik-titik dalam koordinat gambar asli (0..width, 0..height). */
private data class Stroke2(val color: Color, val width: Float, val points: List<Offset>)

/**
 * Editor coretan untuk lampiran gambar: lingkari/tandai bagian yang mau diubah,
 * lalu hasilnya (PNG) dikirim ke agent. [onSave] menerima bytes PNG.
 */
@Composable
fun AnnotateImageDialog(path: String, onDismiss: () -> Unit, onSave: (ByteArray) -> Unit) {
    val bitmap by produceState<Bitmap?>(initialValue = null, path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                var sample = 1
                while (bounds.outWidth / sample > 1800 || bounds.outHeight / sample > 1800) sample *= 2
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
        }
    }
    val strokes = remember { mutableStateListOf<Stroke2>() }
    val current = remember { mutableStateListOf<Offset>() }
    var color by remember { mutableStateOf(Color(0xFFFF3B30)) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var saving by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(NineColors.PageGround)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconCircleButton(icon = NineIcons.Close, contentDescription = "Batal", onClick = onDismiss)
                Text("Coret bagian yang mau diubah", style = MaterialTheme.typography.titleSmall,
                    color = NineColors.PrimaryText, modifier = Modifier.weight(1f))
                IconCircleButton(icon = NineIcons.Refresh, contentDescription = "Urungkan", onClick = {
                    if (strokes.isNotEmpty()) strokes.removeAt(strokes.lastIndex)
                }, enabled = strokes.isNotEmpty())
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val bmp = bitmap
                if (bmp != null) {
                    val image = remember(bmp) { bmp.asImageBitmap() }
                    val scale = if (viewSize.width > 0) viewSize.width.toFloat() / bmp.width else 1f
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1))
                            .onSizeChanged { viewSize = it }
                    ) {
                        Image(image, null, contentScale = ContentScale.FillBounds, modifier = Modifier.fillMaxSize())
                        ComposeCanvas(
                            Modifier
                                .fillMaxSize()
                                .pointerInput(bmp) {
                                    detectDragGestures(
                                        onDragStart = { o -> current.clear(); current += o / scale },
                                        onDrag = { change, _ -> current += change.position / scale },
                                        onDragEnd = {
                                            if (current.size > 1) strokes += Stroke2(color, bmp.width / 140f, current.toList())
                                            current.clear()
                                        },
                                        onDragCancel = { current.clear() }
                                    )
                                }
                        ) {
                            fun draw(points: List<Offset>, c: Color, w: Float) {
                                if (points.size < 2) return
                                val p = Path().apply {
                                    moveTo(points[0].x * scale, points[0].y * scale)
                                    points.drop(1).forEach { lineTo(it.x * scale, it.y * scale) }
                                }
                                drawPath(p, c, style = Stroke(width = w * scale, cap = StrokeCap.Round, join = StrokeJoin.Round))
                            }
                            strokes.forEach { draw(it.points, it.color, it.width) }
                            draw(current.toList(), color, bmp.width / 140f)
                        }
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                listOf(Color(0xFFFF3B30), Color(0xFFFFCC00), Color(0xFF34C759), Color.White).forEach { c ->
                    Box(
                        Modifier
                            .size(30.dp)
                            .background(c, CircleShape)
                            .border(if (c == color) 3.dp else 0.dp, NineColors.PrimaryText, CircleShape)
                            .pressable(scaleTo = 0.9f) { color = c }
                    )
                }
                Box(Modifier.weight(1f))
                PrimaryButton(
                    "Pakai",
                    enabled = bitmap != null && !saving,
                    loading = saving,
                    icon = NineIcons.Check,
                    onClick = {
                        val bmp = bitmap ?: return@PrimaryButton
                        saving = true
                        onSave(render(bmp, strokes.toList()))
                    }
                )
            }
        }
    }
}

private fun render(src: Bitmap, strokes: List<Stroke2>): ByteArray {
    val out = src.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = Canvas(out)
    strokes.forEach { s ->
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = s.color.toArgb()
            style = Paint.Style.STROKE
            strokeWidth = s.width
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val path = android.graphics.Path()
        path.moveTo(s.points[0].x, s.points[0].y)
        s.points.drop(1).forEach { path.lineTo(it.x, it.y) }
        canvas.drawPath(path, paint)
    }
    return ByteArrayOutputStream().use { os ->
        out.compress(Bitmap.CompressFormat.PNG, 100, os)
        out.recycle()
        os.toByteArray()
    }
}
