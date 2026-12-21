package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.data.repository.CanvasStore
import com.ninedroid.app.domain.attachments.Attachment
import com.ninedroid.app.domain.attachments.AttachmentKind
import com.ninedroid.app.domain.llm.Schema
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonObject

/** Buat / perbarui kanvas (dokumen, halaman HTML, atau kode) yang tampil di layar terpisah. */
class CanvasTool(private val store: CanvasStore) : AgentTool {
    override val name = NAME
    override val displayName = "Kanvas"
    override val description =
        "Tampilkan hasil yang akan disimpan/diedit/dibagikan pengguna di layar Kanvas terpisah (bukan di chat): dokumen panjang " +
            "(artikel, proposal, surat, laporan → type=markdown), halaman/website/game HTML satu file (type=html, CSS & JS di dalam " +
            "file), artifact interaktif React (type=react: satu file `export default function App()`, boleh Tailwind & Chart.js via " +
            "window.Chart, tanpa import pustaka lain — langsung jalan di aplikasi), atau kode lengkap satu file (type=code + language). action=create untuk baru; action=update untuk mengganti " +
            "seluruh isi (versi baru); action=edit untuk mengganti potongan old_text → new_text. Jawaban di chat cukup ringkasan singkat. " +
            "type=playground: alat interaktif di aplikasi (kontrol + pratinjau + tombol Kirim ke agent); content = JSON " +
            "{\"template\": studio|design|palette|regex|concept|review-doc|diff|codemap|icon|easing|schedule|chart|flow|wireframe|responsive|form|chatfmt|custom, " +
            "\"data\": {...}} — concept {topic,nodes:[{id,label,desc,group}],edges:[[a,b,label]]}; review-doc {path,suggestions:[{id,before,after,reason}]}; " +
            "diff {diff}; chart {name,csv}; responsive {url}; custom {html} (satu file, panggil PG.send(teks))."
    override val parameters = Schema.obj(
        listOf("action"),
        "action" to Schema.string("create, update, atau edit", listOf("create", "update", "edit")),
        "id" to Schema.string("id kanvas (untuk update/edit)"),
        "title" to Schema.string("Judul singkat"),
        "type" to Schema.string("Jenis isi", listOf("markdown", "html", "react", "code", "playground")),
        "language" to Schema.string("Bahasa pemrograman bila type=code"),
        "content" to Schema.string("Isi lengkap (create/update)"),
        "old_text" to Schema.string("Teks persis yang diganti (edit)"),
        "new_text" to Schema.string("Teks pengganti (edit)")
    )

    override suspend fun execute(args: JsonObject): String {
        val ctx = currentCoroutineContext()
        val session = ctx[ChatSessionScope]?.sessionId.orEmpty()
        val meta = when (args.string("action")?.lowercase()) {
            "create", null -> {
                val content = args.string("content") ?: throw IllegalArgumentException("content wajib")
                // Isi Playground ({"template": …, "data": …}) selalu disimpan sebagai playground walau type terlupa.
                val type = if (CanvasStore.looksLikePlayground(content.take(120))) "playground" else args.string("type") ?: "markdown"
                store.create(args.string("title") ?: "Kanvas", type, args.string("language").orEmpty(), content, session)
            }
            "update" -> {
                val id = args.string("id") ?: throw IllegalArgumentException("id wajib")
                val content = args.string("content") ?: throw IllegalArgumentException("content wajib")
                store.addVersion(id, content, args.string("title")) ?: throw IllegalArgumentException("Kanvas $id tidak ditemukan")
            }
            "edit" -> {
                val id = args.string("id") ?: throw IllegalArgumentException("id wajib")
                val old = args.string("old_text") ?: throw IllegalArgumentException("old_text wajib")
                val new = (args["new_text"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                val current = store.content(id) ?: throw IllegalArgumentException("Kanvas $id tidak ditemukan")
                val n = current.split(old).size - 1
                require(n == 1) { if (n == 0) "old_text tidak ditemukan persis di kanvas" else "old_text muncul $n kali; tambah konteks agar unik" }
                store.addVersion(id, current.replace(old, new), args.string("title"))!!
            }
            else -> throw IllegalArgumentException("action tidak dikenal")
        }
        // Tampilkan kartu kanvas di bawah jawaban.
        ctx[RunArtifacts]?.let { art ->
            if (art.all().none { it.id == "canvas-${meta.id}" }) {
                art.add(
                    Attachment(
                        id = "canvas-${meta.id}", kind = AttachmentKind.TEXT, name = "${meta.title}$SUFFIX",
                        mime = "application/x-9droid-canvas", path = store.metaFile(meta.id).absolutePath, sizeBytes = 0
                    )
                )
            }
        }
        return "Kanvas \"${meta.title}\" (id=${meta.id}, versi ${meta.versions}, ${meta.type}) tampil untuk pengguna. " +
            "Di chat cukup ringkas apa isinya; jangan ulangi isi kanvas."
    }

    companion object {
        const val NAME = "canvas"
        const val SUFFIX = ".canvas"
        fun idFrom(a: Attachment): String? = if (a.mime == "application/x-9droid-canvas") a.id.removePrefix("canvas-") else null
    }
}
