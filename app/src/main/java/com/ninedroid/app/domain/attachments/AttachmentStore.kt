package com.ninedroid.app.domain.attachments

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import com.ninedroid.app.domain.llm.LlmAttachment
import com.ninedroid.app.domain.llm.LlmAttachmentKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.math.max

@Serializable
/** FILE = file lain (video, audio, zip, Excel, …) yang diolah di VPS Runner. */
enum class AttachmentKind { IMAGE, PDF, TEXT, FILE }

@Serializable
data class Attachment(
    val id: String,
    val kind: AttachmentKind,
    val name: String,
    val mime: String,
    val path: String,
    val sizeBytes: Long,
    /** Render halaman PDF (JPEG) untuk provider tanpa dukungan PDF native. */
    val pageImagePaths: List<String> = emptyList(),
    val pageCount: Int = 0
)

object AttachmentJson {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val list = ListSerializer(Attachment.serializer())
    fun encode(items: List<Attachment>): String = json.encodeToString(list, items)
    fun decode(raw: String?): List<Attachment> =
        if (raw.isNullOrBlank() || raw == "[]") emptyList()
        else runCatching { json.decodeFromString(list, raw) }.getOrDefault(emptyList())
}

/**
 * Menyimpan lampiran ke penyimpanan internal aplikasi:
 * gambar diperkecil (maks 1568 px, JPEG), PDF disalin + dirender beberapa halaman,
 * teks/kode dibaca sebagai UTF-8.
 */
class AttachmentStore(context: Context) {

    private val appContext = context.applicationContext
    private val dir: File get() = File(appContext.filesDir, "attachments").apply { mkdirs() }

    suspend fun import(uri: Uri): Attachment = withContext(Dispatchers.IO) {
        val resolver = appContext.contentResolver
        val mime = resolver.getType(uri) ?: "application/octet-stream"
        var name = "lampiran"
        var size = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0) name = c.getString(ni) ?: name
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
        val id = UUID.randomUUID().toString()
        val lower = name.lowercase()
        val readable = mime.startsWith("image/") || mime == "application/pdf" || lower.endsWith(".pdf") || isTextLike(mime, lower)
        if (readable && size > MAX_BYTES) throw IOException("File terlalu besar (maks 20 MB)")
        if (size > MAX_FILE_BYTES) throw IOException("File terlalu besar (maks 300 MB)")
        when {
            mime.startsWith("image/") -> importImage(uri, id, name)
            mime == "application/pdf" || lower.endsWith(".pdf") -> importPdf(uri, id, name)
            isTextLike(mime, lower) -> importText(uri, id, name, mime)
            else -> importFile(uri, id, name, mime)
        }
    }

    /** Simpan gambar hasil generate (bytes asli, tanpa kompresi ulang). */
    suspend fun saveGenerated(bytes: ByteArray, mime: String, prompt: String): Attachment = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val ext = when (mime) {
            "image/jpeg" -> "jpg"
            "image/webp" -> "webp"
            else -> "png"
        }
        val file = File(dir, "$id.$ext")
        file.writeBytes(bytes)
        val name = prompt.take(40).replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifBlank { "gambar" } + ".$ext"
        Attachment(id, AttachmentKind.IMAGE, name, mime, file.absolutePath, file.length())
    }

    /** Audio hasil tool (ElevenLabs): ditampilkan sebagai pemutar di bawah jawaban. */
    suspend fun saveAudio(bytes: ByteArray, name: String, mime: String = "audio/mpeg"): Attachment = withContext(Dispatchers.IO) {
        val id = UUID.randomUUID().toString()
        val ext = if (mime.contains("wav")) "wav" else "mp3"
        val file = File(dir, "$id.$ext")
        file.writeBytes(bytes)
        val clean = name.replace(Regex("[^A-Za-z0-9 _.-]"), "").trim().removeSuffix(".$ext").take(48).ifBlank { "audio" }
        Attachment(id, AttachmentKind.FILE, "$clean.$ext", mime, file.absolutePath, file.length())
    }

    /** File biner apa adanya (diolah agent di VPS Runner). */
    private fun importFile(uri: Uri, id: String, name: String, mime: String): Attachment {
        val ext = name.substringAfterLast('.', "bin").take(8)
        val file = File(dir, "$id.$ext")
        appContext.contentResolver.openInputStream(uri)?.use { input -> file.outputStream().use { input.copyTo(it) } }
            ?: throw IOException("File tidak bisa dibaca")
        return Attachment(id, AttachmentKind.FILE, name, mime, file.absolutePath, file.length())
    }

    private fun isTextLike(mime: String, name: String): Boolean =
        mime.startsWith("text/") || mime in setOf(
            "application/json", "application/xml", "application/javascript", "application/x-yaml",
            "application/x-sh", "application/sql", "application/csv"
        ) || TEXT_EXT.any { name.endsWith(it) }

    private fun importImage(uri: Uri, id: String, name: String): Attachment {
        val resolver = appContext.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_IMAGE_SIDE) sample *= 2
        val decoded = resolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw IOException("Gambar tidak bisa dibaca")
        val scaled = scaleDown(decoded, MAX_IMAGE_SIDE)
        val file = File(dir, "$id.jpg")
        FileOutputStream(file).use { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        if (scaled !== decoded) decoded.recycle()
        scaled.recycle()
        return Attachment(id, AttachmentKind.IMAGE, name, "image/jpeg", file.absolutePath, file.length())
    }

    private fun importPdf(uri: Uri, id: String, name: String): Attachment {
        val file = File(dir, "$id.pdf")
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(file).use { input.copyTo(it) }
        } ?: throw IOException("PDF tidak bisa dibaca")
        if (file.length() > MAX_BYTES) {
            file.delete()
            throw IOException("PDF terlalu besar (maks 20 MB)")
        }
        val pages = mutableListOf<String>()
        var pageCount = 0
        runCatching {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    pageCount = renderer.pageCount
                    for (i in 0 until minOf(renderer.pageCount, MAX_PDF_PAGES)) {
                        renderer.openPage(i).use { page ->
                            val scale = PDF_RENDER_WIDTH.toFloat() / page.width.coerceAtLeast(1)
                            val w = PDF_RENDER_WIDTH
                            val h = (page.height * scale).toInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val out = File(dir, "${id}_p$i.jpg")
                            FileOutputStream(out).use { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }
                            bmp.recycle()
                            pages += out.absolutePath
                        }
                    }
                }
            }
        }
        return Attachment(id, AttachmentKind.PDF, name, "application/pdf", file.absolutePath, file.length(), pages, pageCount)
    }

    private fun importText(uri: Uri, id: String, name: String, mime: String): Attachment {
        val text = appContext.contentResolver.openInputStream(uri)?.use {
            it.readBytes().toString(Charsets.UTF_8)
        } ?: throw IOException("File tidak bisa dibaca")
        val file = File(dir, "$id.txt")
        file.writeText(text.take(MAX_TEXT_CHARS))
        return Attachment(id, AttachmentKind.TEXT, name, mime, file.absolutePath, file.length())
    }

    private fun scaleDown(src: Bitmap, maxSide: Int): Bitmap {
        val longest = max(src.width, src.height)
        if (longest <= maxSide) return src
        val ratio = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(src, (src.width * ratio).toInt(), (src.height * ratio).toInt(), true)
    }

    /** Konversi untuk payload LLM (null untuk TEXT — teks disisipkan ke isi pesan). */
    fun toLlm(a: Attachment): LlmAttachment? {
        val file = File(a.path)
        if (!file.exists()) return null
        return when (a.kind) {
            AttachmentKind.IMAGE -> LlmAttachment(LlmAttachmentKind.IMAGE, a.mime, a.name, b64(file))
            AttachmentKind.PDF -> LlmAttachment(
                LlmAttachmentKind.PDF, a.mime, a.name, b64(file),
                pageImages = a.pageImagePaths.map { File(it) }.filter { it.exists() }.map { b64(it) }
            )
            AttachmentKind.TEXT, AttachmentKind.FILE -> null
        }
    }

    /** Teks lampiran untuk disisipkan ke prompt. */
    fun inlineText(a: Attachment): String? {
        if (a.kind != AttachmentKind.TEXT) return null
        val file = File(a.path)
        if (!file.exists()) return null
        val lang = a.name.substringAfterLast('.', "").lowercase()
        return "Lampiran `${a.name}`:\n```$lang\n${file.readText().take(MAX_TEXT_CHARS)}\n```"
    }

    fun delete(a: Attachment) {
        File(a.path).delete()
        a.pageImagePaths.forEach { File(it).delete() }
    }

    private fun b64(file: File): String = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP)

    companion object {
        private const val MAX_BYTES = 20L * 1024 * 1024
        private const val MAX_FILE_BYTES = 300L * 1024 * 1024
        private const val MAX_IMAGE_SIDE = 1568
        private const val MAX_PDF_PAGES = 6
        private const val PDF_RENDER_WIDTH = 1240
        const val MAX_TEXT_CHARS = 60_000
        private val TEXT_EXT = listOf(
            ".txt", ".md", ".csv", ".json", ".xml", ".yaml", ".yml", ".kt", ".kts", ".java", ".py", ".js",
            ".ts", ".tsx", ".jsx", ".html", ".css", ".sql", ".sh", ".gradle", ".toml", ".ini", ".log", ".go",
            ".rs", ".c", ".cpp", ".h", ".swift", ".dart", ".php", ".rb"
        )
    }
}
