package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.attachments.Attachment
import com.ninedroid.app.domain.attachments.AttachmentStore
import com.ninedroid.app.domain.llm.Schema
import com.ninedroid.app.domain.router.ApiRouterEngine
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Wadah hasil non-teks (mis. gambar) selama satu run agent; ikut terbawa ke sub-agent. */
class RunArtifacts(val groupId: String?) : AbstractCoroutineContextElement(RunArtifacts) {
    companion object Key : CoroutineContext.Key<RunArtifacts>

    private val items = mutableListOf<Attachment>()
    private val seen = mutableSetOf<String>()

    /** Semua lampiran pengguna di pesan ini (untuk run_javascript, dll.). */
    @Volatile
    var inputFiles: List<Attachment> = emptyList()

    /** ID agent yang sedang berjalan (untuk pengetahuan dokumen). */
    @Volatile
    var agentId: String? = null

    /** Gambar acuan dari pengguna (untuk edit gambar). */
    @Volatile
    var inputImages: List<Attachment> = emptyList()

    /** true hanya pada kunjungan pertama ke [key] dalam run ini. */
    fun firstVisit(key: String): Boolean = synchronized(seen) { seen.add(key) }
    /** Kanvas yang sudah disentuh dalam permintaan ini (satu permintaan = satu versi). */
    private val canvases = mutableSetOf<String>()
    fun canvasTouched(id: String): Boolean = synchronized(canvases) { id in canvases }
    fun touchCanvas(id: String) { synchronized(canvases) { canvases.add(id) } }
    fun touchedCanvases(): Set<String> = synchronized(canvases) { canvases.toSet() }

    fun add(a: Attachment) = synchronized(items) { items += a }

    /** Gambar dari tool (mis. screenshot browser) yang perlu DILIHAT model: (mime, base64). */
    private val vision = mutableListOf<Pair<String, String>>()
    fun addVision(images: List<Pair<String, String>>) = synchronized(vision) { vision += images }
    fun drainVision(): List<Pair<String, String>> = synchronized(vision) { vision.toList().also { vision.clear() } }
    fun all(): List<Attachment> = synchronized(items) { items.toList() }
}

/**
 * Membuat gambar dengan model gambar (gpt-image, dall-e, qwen-image, flux, …) lewat
 * endpoint /images/generations. Gambar ditampilkan di bawah jawaban agent.
 */
class GenerateImageTool(
    private val router: ApiRouterEngine,
    private val store: AttachmentStore
) : AgentTool {

    override val name = NAME
    override val displayName = "Buat Gambar"
    override val description =
        "Buat gambar dari deskripsi teks memakai model gambar yang terpasang. Tulis 'prompt' yang detail dalam " +
            "bahasa Inggris (subjek, gaya, pencahayaan, komposisi, warna). Gambar otomatis ditampilkan ke pengguna, " +
            "jadi cukup jelaskan singkat hasilnya; jangan menulis ulang gambar sebagai teks/ASCII/SVG."

    override val parameters = Schema.obj(
        listOf("prompt"),
        "prompt" to Schema.string("Deskripsi gambar yang detail (disarankan bahasa Inggris)"),
        "size" to Schema.string("Opsional. Ukuran gambar", listOf("1024x1024", "1024x1536", "1536x1024", "1792x1024", "1024x1792"))
    )

    override fun risk(args: JsonObject): ToolRisk = ToolRisk(false)

    override suspend fun execute(args: JsonObject): String {
        val prompt = args.string("prompt")?.trim().orEmpty()
        require(prompt.isNotEmpty()) { "Parameter 'prompt' wajib diisi" }
        val artifacts = coroutineContext[RunArtifacts]
        val image = router.generateImage(artifacts?.groupId, prompt, args.string("size"))
        val attachment = store.saveGenerated(image.bytes, image.mime, prompt)
        artifacts?.add(attachment)
        return buildString {
            append("Gambar berhasil dibuat dengan ${image.route.model} (${image.route.providerName} · ${image.route.keyAlias}) ")
            append("dan sudah ditampilkan ke pengguna.")
            image.revisedPrompt?.let { append("\nPrompt yang dipakai model: ").append(it.take(400)) }
        }
    }

    companion object {
        const val NAME = "generate_image"
    }
}
