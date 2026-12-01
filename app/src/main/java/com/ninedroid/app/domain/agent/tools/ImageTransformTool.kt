package com.ninedroid.app.domain.agent.tools

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.ninedroid.app.domain.attachments.AttachmentStore
import com.ninedroid.app.domain.llm.Schema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * Olah gambar di HP untuk aset toko aplikasi: ubah ukuran/potong (ikon 512, banner 1024×500)
 * dan bingkai screenshot dengan latar & judul (gaya listing Play Store).
 */
class ImageTransformTool(private val store: AttachmentStore) : AgentTool {

    override val name = NAME
    override val displayName = "Olah Gambar"
    override val description =
        "Olah gambar dari percakapan ini (lampiran pengguna atau hasil generate). action:\n" +
            "- resize: width, height, mode 'crop' (potong tengah, default) atau 'fit' (beri latar 'bg'). Mis. ikon 512×512, banner 1024×500.\n" +
            "- frame: bingkai screenshot aplikasi dalam bentuk HP di atas latar gradien dengan judul 'caption' (1080×1920), untuk screenshot Play Store.\n" +
            "'index' = urutan gambar (1 = pertama; daftar: lampiran pengguna dulu, lalu gambar hasil generate). Hasil ditampilkan & bisa disimpan ke repo dengan github_save_image."

    override val parameters = Schema.obj(
        listOf("action"),
        "action" to Schema.string("Jenis olahan", listOf("resize", "frame")),
        "index" to Schema.number("Opsional. Urutan gambar sumber (default: terakhir)"),
        "width" to Schema.number("Lebar hasil (resize)"),
        "height" to Schema.number("Tinggi hasil (resize)"),
        "mode" to Schema.string("crop atau fit (resize)", listOf("crop", "fit")),
        "bg" to Schema.string("Warna latar hex, mis. #1B5E20 (fit/frame)"),
        "bg2" to Schema.string("Warna kedua gradien (frame)"),
        "caption" to Schema.string("Judul di atas screenshot (frame)")
    )

    override fun risk(args: JsonObject) = ToolRisk(false)

    override suspend fun execute(args: JsonObject): String {
        val run = coroutineContext[RunArtifacts]
        val images = run?.inputImages.orEmpty() + run?.all().orEmpty()
        if (images.isEmpty()) throw IOException("Tidak ada gambar. Minta pengguna melampirkan gambar/screenshot atau buat dengan generate_image.")
        val idx = args.number("index")?.toInt()
        val source = if (idx != null) images.getOrNull(idx - 1) ?: throw IOException("Gambar ke-$idx tidak ada (tersedia ${images.size}).")
        else images.last()
        val action = args.string("action").orEmpty()
        val (bytes, label) = withContext(Dispatchers.Default) {
            val src = BitmapFactory.decodeFile(source.path) ?: throw IOException("Gambar tidak bisa dibaca")
            try {
                when (action) {
                    "resize" -> {
                        val w = (args.number("width")?.toInt() ?: throw IllegalArgumentException("'width' wajib")).coerceIn(16, 4096)
                        val h = (args.number("height")?.toInt() ?: throw IllegalArgumentException("'height' wajib")).coerceIn(16, 4096)
                        val fit = args.string("mode") == "fit"
                        png(resize(src, w, h, fit, parseColor(args.string("bg"), Color.WHITE))) to "${w}x$h"
                    }
                    "frame" -> png(frame(src, args.string("caption").orEmpty(),
                        parseColor(args.string("bg"), Color.parseColor("#4A148C")),
                        parseColor(args.string("bg2"), Color.parseColor("#1A0033")))) to "screenshot berbingkai 1080x1920"
                    else -> throw IllegalArgumentException("action harus 'resize' atau 'frame'")
                }
            } finally {
                src.recycle()
            }
        }
        val out = store.saveGenerated(bytes, "image/png", "${action} ${source.name}")
        run?.add(out)
        val position = (run?.inputImages.orEmpty() + run?.all().orEmpty()).size
        return "Selesai: $label dari '${source.name}' (gambar ke-$position, ${bytes.size / 1024} KB) — sudah ditampilkan ke pengguna. " +
            "Simpan ke repo dengan github_save_image index=$position bila perlu."
    }

    private fun resize(src: Bitmap, w: Int, h: Int, fit: Boolean, bg: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (fit) {
            canvas.drawColor(bg)
            val scale = minOf(w.toFloat() / src.width, h.toFloat() / src.height)
            val dw = src.width * scale
            val dh = src.height * scale
            canvas.drawBitmap(src, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), paint)
        } else {
            val target = w.toFloat() / h
            val srcRatio = src.width.toFloat() / src.height
            val crop = if (srcRatio > target) {
                val cw = (src.height * target).toInt()
                Rect((src.width - cw) / 2, 0, (src.width + cw) / 2, src.height)
            } else {
                val ch = (src.width / target).toInt()
                Rect(0, (src.height - ch) / 2, src.width, (src.height + ch) / 2)
            }
            canvas.drawBitmap(src, crop, Rect(0, 0, w, h), paint)
        }
        return out
    }

    private fun frame(src: Bitmap, caption: String, bg1: Int, bg2: Int): Bitmap {
        val w = 1080
        val h = 1920
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val bgPaint = Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), bg1, bg2, Shader.TileMode.CLAMP) }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        var top = 120f
        if (caption.isNotBlank()) {
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = 72f
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val layout = StaticLayout.Builder.obtain(caption, 0, caption.length, tp, w - 160)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, 1.1f)
                .setMaxLines(3)
                .build()
            canvas.save()
            canvas.translate(80f, top)
            layout.draw(canvas)
            canvas.restore()
            top += layout.height + 70f
        }

        // Bodi HP.
        val maxW = w - 220f
        val maxH = h - top - 100f
        val screenRatio = src.width.toFloat() / src.height
        var sw = maxW
        var sh = sw / screenRatio
        if (sh > maxH) { sh = maxH; sw = sh * screenRatio }
        val left = (w - sw) / 2
        val bezel = 22f
        val body = RectF(left - bezel, top - bezel, left + sw + bezel, top + sh + bezel)
        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(90, 0, 0, 0) }
        canvas.drawRoundRect(RectF(body.left + 10, body.top + 24, body.right + 10, body.bottom + 24), 70f, 70f, shadow)
        canvas.drawRoundRect(body, 70f, 70f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#111111") })

        // Layar (sudut membulat).
        val screen = RectF(left, top, left + sw, top + sh)
        val layer = canvas.saveLayer(screen, null)
        val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        canvas.drawRoundRect(screen, 50f, 50f, mask)
        val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC_IN)
        }
        canvas.drawBitmap(src, null, screen, imgPaint)
        canvas.restoreToCount(layer)
        return out
    }

    private fun png(b: Bitmap): ByteArray = ByteArrayOutputStream().use { os ->
        b.compress(Bitmap.CompressFormat.PNG, 100, os)
        b.recycle()
        os.toByteArray()
    }

    private fun parseColor(hex: String?, fallback: Int): Int =
        hex?.trim()?.let { runCatching { Color.parseColor(if (it.startsWith("#")) it else "#$it") }.getOrNull() } ?: fallback

    companion object {
        const val NAME = "image_transform"
    }
}
