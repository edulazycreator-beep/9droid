package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.attachments.AttachmentStore
import com.ninedroid.app.domain.llm.Schema
import com.ninedroid.app.domain.router.ApiRouterEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext

/** Edit gambar acuan (lampiran pengguna atau gambar terakhir) lewat /images/edits. */
class EditImageTool(
    private val router: ApiRouterEngine,
    private val store: AttachmentStore
) : AgentTool {

    override val name = NAME
    override val displayName = "Edit Gambar"
    override val description =
        "Edit/ubah gambar acuan berdasarkan instruksi, mis. 'ubah jadi gaya anime', 'ganti latar jadi pantai', " +
            "'tambahkan topi'. Gambar acuan = lampiran pengguna terbaru, atau gambar terakhir yang dibuat di percakapan ini. " +
            "Tulis 'prompt' bahasa Inggris yang menjelaskan hasil akhir yang diinginkan."

    override val parameters = Schema.obj(
        listOf("prompt"),
        "prompt" to Schema.string("Instruksi edit / deskripsi hasil akhir (bahasa Inggris)"),
        "size" to Schema.string("Opsional. Ukuran hasil", listOf("1024x1024", "1024x1536", "1536x1024"))
    )

    override fun risk(args: JsonObject): ToolRisk = ToolRisk(false)

    override suspend fun execute(args: JsonObject): String {
        val prompt = args.string("prompt")?.trim().orEmpty()
        require(prompt.isNotEmpty()) { "Parameter 'prompt' wajib diisi" }
        val run = coroutineContext[RunArtifacts]
        val source = (run?.inputImages.orEmpty() + run?.all().orEmpty()).lastOrNull()
            ?: throw IOException("Tidak ada gambar acuan. Minta pengguna melampirkan gambar, atau buat dulu dengan generate_image.")
        val bytes = withContext(Dispatchers.IO) { File(source.path).readBytes() }
        val image = router.editImage(run?.groupId, bytes, source.mime, prompt, args.string("size"))
        val attachment = store.saveGenerated(image.bytes, image.mime, prompt)
        run?.add(attachment)
        return "Gambar berhasil diedit dengan ${image.route.model} (${image.route.providerName} · ${image.route.keyAlias}) " +
            "dari acuan '${source.name}', dan sudah ditampilkan ke pengguna."
    }

    companion object {
        const val NAME = "edit_image"
    }
}
