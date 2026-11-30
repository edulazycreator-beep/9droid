package com.ninedroid.app.domain.agent.tools

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import com.ninedroid.app.domain.attachments.AttachmentStore
import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.domain.github.GitHubFiles
import com.ninedroid.app.domain.llm.Schema
import com.ninedroid.app.domain.router.ApiRouterEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/**
 * Pasang ikon launcher ke proyek Android di GitHub: buat gambar ikon (atau pakai gambar terakhir),
 * lalu tulis PNG mipmap semua densitas + perbarui AndroidManifest dalam satu commit.
 */
class AndroidIconTool(
    private val router: ApiRouterEngine,
    private val files: GitHubFiles,
    private val store: AttachmentStore
) : AgentTool {

    override val name = NAME
    override val displayName = "Ikon Aplikasi Android"
    override val description =
        "Buat & pasang ikon launcher untuk proyek Android di GitHub. Isi 'prompt' untuk membuat ikon baru dengan model gambar, " +
            "atau kosongkan untuk memakai gambar terakhir di percakapan ini (hasil generate_image atau lampiran pengguna). " +
            "Menulis mipmap-*/ic_launcher.png & ic_launcher_round.png dan memperbarui AndroidManifest dalam satu commit."

    override val parameters = Schema.obj(
        listOf("repo"),
        "repo" to Schema.string("'owner/repo' atau nama repo milik pemilik token"),
        "prompt" to Schema.string("Opsional. Deskripsi ikon (bahasa Inggris), mis. 'a green wallet with a coin, flat minimal'")
    )

    override fun risk(args: JsonObject) = ToolRisk(
        true, "Pasang ikon aplikasi di ${args.string("repo") ?: "?"}",
        scope = GitHubFiles.scopeOf(args.string("repo"))
    )

    override fun targetUrl(args: JsonObject) = GitHubApi.API

    override suspend fun execute(args: JsonObject): String {
        val token = files.token()
        val repo = files.resolveRepo(token, args.string("repo") ?: throw IllegalArgumentException("Parameter 'repo' wajib diisi"))
        val run = coroutineContext[RunArtifacts]
        val prompt = args.string("prompt")?.trim().orEmpty()

        val sourceBytes: ByteArray = if (prompt.isNotEmpty()) {
            val img = router.generateImage(
                run?.groupId,
                "App launcher icon: $prompt. Centered single symbol, bold simple shapes, flat vector style, " +
                    "solid background filling the whole square, no text, no letters, no border, no rounded frame.",
                "1024x1024"
            )
            val att = store.saveGenerated(img.bytes, img.mime, "ikon $prompt")
            run?.add(att)
            img.bytes
        } else {
            val last = (run?.all().orEmpty() + run?.inputImages.orEmpty()).lastOrNull()
                ?: throw IOException("Tidak ada gambar di percakapan ini. Isi 'prompt' untuk membuat ikon baru.")
            withContext(Dispatchers.IO) { File(last.path).readBytes() }
        }

        val binaries = withContext(Dispatchers.IO) { renderMipmaps(sourceBytes) }
        val branch = files.defaultBranch(token, repo)
        val manifestPath = "app/src/main/AndroidManifest.xml"
        val manifest = files.getForEdit(token, repo, manifestPath, branch)?.text
            ?: throw IOException("$manifestPath tidak ditemukan di $repo.")
        val newManifest = patchManifest(manifest)
        val texts = if (newManifest != manifest) mapOf(manifestPath to newManifest) else emptyMap()
        val sha = files.writeFiles(token, repo, branch, texts, "Ikon aplikasi baru", binary = binaries)
        return "Ikon dipasang di $repo @$branch (commit $sha): ${binaries.size} PNG mipmap" +
            (if (texts.isNotEmpty()) " + AndroidManifest diperbarui" else "") +
            ". Cek build dengan github_actions_status."
    }

    private fun renderMipmaps(bytes: ByteArray): Map<String, ByteArray> {
        val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: throw IOException("Gambar ikon tidak bisa dibaca")
        val side = minOf(src.width, src.height)
        val square = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val out = LinkedHashMap<String, ByteArray>()
        DENSITIES.forEach { (folder, px) ->
            val scaled = Bitmap.createScaledBitmap(square, px, px, true)
            out["app/src/main/res/$folder/ic_launcher.png"] = png(rounded(scaled, px * 0.22f))
            out["app/src/main/res/$folder/ic_launcher_round.png"] = png(rounded(scaled, px / 2f))
            scaled.recycle()
        }
        if (square !== src) square.recycle()
        src.recycle()
        return out
    }

    private fun rounded(src: Bitmap, radius: Float): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val path = Path().apply { addRoundRect(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), radius, radius, Path.Direction.CW) }
        canvas.clipPath(path)
        canvas.drawBitmap(src, null, Rect(0, 0, src.width, src.height), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun png(b: Bitmap): ByteArray = ByteArrayOutputStream().use { os ->
        b.compress(Bitmap.CompressFormat.PNG, 100, os)
        b.recycle()
        os.toByteArray()
    }

    /** Arahkan android:icon / roundIcon ke mipmap baru. */
    private fun patchManifest(xml: String): String {
        var s = xml
        s = if (Regex("android:icon=\"[^\"]*\"").containsMatchIn(s)) {
            s.replace(Regex("android:icon=\"[^\"]*\""), "android:icon=\"@mipmap/ic_launcher\"")
        } else s.replaceFirst("<application", "<application\n        android:icon=\"@mipmap/ic_launcher\"")
        s = if (Regex("android:roundIcon=\"[^\"]*\"").containsMatchIn(s)) {
            s.replace(Regex("android:roundIcon=\"[^\"]*\""), "android:roundIcon=\"@mipmap/ic_launcher_round\"")
        } else s.replaceFirst("<application", "<application\n        android:roundIcon=\"@mipmap/ic_launcher_round\"")
        return s
    }

    companion object {
        const val NAME = "android_set_icon"
        private val DENSITIES = listOf(
            "mipmap-mdpi" to 48, "mipmap-hdpi" to 72, "mipmap-xhdpi" to 96, "mipmap-xxhdpi" to 144, "mipmap-xxxhdpi" to 192
        )
    }
}
