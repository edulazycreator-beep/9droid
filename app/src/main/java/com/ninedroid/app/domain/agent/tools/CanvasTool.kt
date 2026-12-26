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
            "window.Chart, tanpa import pustaka lain — langsung jalan di aplikasi), atau kode lengkap satu file (type=code + language). action=create untuk baru; action=edit untuk mengubah sebagian " +
            "(old_text → new_text, atau banyak sekaligus lewat edits); action=append menyambung isi di akhir; action=read membaca isi " +
            "(start_line/end_line atau query); action=update hanya bila SELURUH isi memang harus diganti. " +
            "Satu permintaan = satu kanvas: jangan membuat versi/opsi lain kecuali pengguna memintanya. Jawaban di chat cukup ringkasan singkat. " +
            "type=playground: alat interaktif di aplikasi (kontrol + pratinjau + tombol Kirim ke agent); content = JSON " +
            "{\"template\": studio|design|palette|regex|concept|review-doc|diff|codemap|icon|easing|schedule|chart|flow|wireframe|responsive|form|chatfmt|custom, " +
            "\"data\": {...}} — concept {topic,nodes:[{id,label,desc,group}],edges:[[a,b,label]]}; review-doc {path,suggestions:[{id,before,after,reason}]}; " +
            "diff {diff}; chart {name,csv}; responsive {url}; custom {html} (satu file, panggil PG.send(teks))."
    override val parameters = Schema.obj(
        listOf("action"),
        "action" to Schema.string("create, edit, append, read, atau update", listOf("create", "edit", "append", "read", "update")),
        "id" to Schema.string("id kanvas (untuk edit/append/read/update)"),
        "title" to Schema.string("Judul singkat"),
        "type" to Schema.string("Jenis isi", listOf("markdown", "html", "react", "code", "playground")),
        "language" to Schema.string("Bahasa pemrograman bila type=code"),
        "content" to Schema.string("Isi lengkap (create/update) atau sambungannya saja (append)"),
        "old_text" to Schema.string("Teks persis yang diganti (edit)"),
        "new_text" to Schema.string("Teks pengganti (edit)"),
        "edits" to kotlinx.serialization.json.buildJsonObject {
            put("type", kotlinx.serialization.json.JsonPrimitive("array"))
            put("description", kotlinx.serialization.json.JsonPrimitive("Beberapa perubahan sekaligus (edit)"))
            put("items", Schema.obj(listOf("old_text", "new_text"), "old_text" to Schema.string("Teks persis"), "new_text" to Schema.string("Pengganti")))
        },
        "query" to Schema.string("read: tampilkan baris di sekitar teks ini"),
        "start_line" to Schema.string("read: baris awal"),
        "end_line" to Schema.string("read: baris akhir")
    )

    override suspend fun execute(args: JsonObject): String {
        val ctx = currentCoroutineContext()
        val session = ctx[ChatSessionScope]?.sessionId.orEmpty()
        val art = ctx[RunArtifacts]
        val action = args.string("action")?.lowercase() ?: "create"
        if (action == "read") return read(args)
        // Permintaan ini sudah pernah mengubah kanvas itu → timpa versi yang sama, bukan menambah versi.
        fun fresh(id: String) = art?.canvasTouched(id) != true
        val meta = when (action) {
            "create" -> {
                val content = args.string("content") ?: throw IllegalArgumentException("content wajib")
                com.ninedroid.app.domain.agent.SavedMarker.reject(content)
                // Isi Playground ({"template": …, "data": …}) selalu disimpan sebagai playground walau type terlupa.
                val type = if (CanvasStore.looksLikePlayground(content.take(120))) "playground" else args.string("type") ?: "markdown"
                val title = args.string("title") ?: "Kanvas"
                // Kanvas yang sama dibuat ulang → jadi versi berikutnya, bukan kartu baru.
                createOrRevise(store, art, title, type, args.string("language").orEmpty(), content, session)
            }
            "update" -> {
                val id = args.string("id") ?: throw IllegalArgumentException("id wajib")
                val content = args.string("content") ?: throw IllegalArgumentException("content wajib")
                com.ninedroid.app.domain.agent.SavedMarker.reject(content)
                store.modify(id, fresh(id), args.string("title")) { content } ?: throw IllegalArgumentException("Kanvas $id tidak ditemukan")
            }
            "append" -> {
                val id = args.string("id") ?: throw IllegalArgumentException("id wajib")
                val content = (args["content"] as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty()
                require(content.isNotEmpty()) { "content wajib" }
                com.ninedroid.app.domain.agent.SavedMarker.reject(content)
                store.modify(id, fresh(id)) { com.ninedroid.app.domain.agent.PartialArgs.join(it, content) }
                    ?: throw IllegalArgumentException("Kanvas $id tidak ditemukan")
            }
            "edit" -> {
                val id = args.string("id") ?: throw IllegalArgumentException("id wajib")
                val list = edits(args)
                require(list.isNotEmpty()) { "old_text wajib" }
                store.modify(id, fresh(id), args.string("title")) { cur ->
                    list.fold(cur) { text, (old, new) ->
                        com.ninedroid.app.domain.agent.SavedMarker.reject(new)
                        val n = text.split(old).size - 1
                        require(n == 1) {
                            if (n == 0) "old_text tidak ditemukan persis di kanvas (tidak ada yang diubah).\n" + nearest(text, old)
                            else "old_text muncul $n kali; tambah konteks agar unik (tidak ada yang diubah)"
                        }
                        text.replace(old, new)
                    }
                } ?: throw IllegalArgumentException("Kanvas $id tidak ditemukan")
            }
            else -> throw IllegalArgumentException("action tidak dikenal")
        }
        art?.touchCanvas(meta.id)
        showCard(store, art, meta)
        return "Kanvas \"${meta.title}\" (id=${meta.id}, versi ${meta.versions}, ${meta.type}) tampil untuk pengguna. " +
            "Perubahan berikutnya: action=edit (jangan menulis ulang seluruhnya). Di chat cukup ringkas apa isinya; jangan ulangi isi kanvas."
    }

    private fun edits(args: JsonObject): List<Pair<String, String>> {
        fun JsonObject.raw(k: String) = (this[k] as? kotlinx.serialization.json.JsonPrimitive)?.content
        val many = (args["edits"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        return (many + args).mapNotNull { o -> o.raw("old_text")?.takeIf { it.isNotEmpty() }?.let { it to o.raw("new_text").orEmpty() } }
    }

    /** Isi kanvas untuk agent: semuanya bila muat, atau bagian tertentu. */
    private fun read(args: JsonObject): String {
        val id = args.string("id") ?: throw IllegalArgumentException("id wajib")
        val text = store.content(id) ?: throw IllegalArgumentException("Kanvas $id tidak ditemukan")
        val lines = text.lines()
        args.string("query")?.let { q ->
            val hits = lines.indices.filter { lines[it].contains(q, true) }
            if (hits.isEmpty()) return "\"$q\" tidak ada di kanvas $id (${lines.size} baris)."
            val show = hits.take(8).flatMap { (it - 6)..(it + 6) }.filter { it in lines.indices }.toSortedSet()
            var prev = -1
            return clip(buildString {
                append("Kanvas $id — ${hits.size} baris cocok (dari ${lines.size} baris):\n")
                for (i in show) {
                    if (i != prev + 1) append("── baris ${i + 1} ──\n")
                    append(lines[i]).append('\n')
                    prev = i
                }
            })
        }
        val from = (args.number("start_line")?.toInt() ?: 1).coerceIn(1, lines.size)
        val to = (args.number("end_line")?.toInt() ?: lines.size).coerceIn(from, lines.size)
        var end = from - 1
        var size = 0
        while (end < to && (size == 0 || size + lines[end].length < READ_MAX)) { size += lines[end].length + 1; end++ }
        return "Kanvas $id — baris $from–$end dari ${lines.size}:\n" + clip(lines.subList(from - 1, end).joinToString("\n")) +
            if (end < to) "\n…lanjutkan dengan start_line=${end + 1}" else ""
    }

    private fun clip(t: String) = if (t.length <= READ_MAX + 500) t else t.take(READ_MAX) + "\n…[baris sangat panjang dipotong; pakai query untuk bagian lain]"

    /** Potongan yang paling mirip dengan [old], supaya model bisa memperbaiki old_text tanpa membaca semuanya. */
    private fun nearest(text: String, old: String): String {
        val lines = text.lines()
        for (key in old.lines().map { it.trim() }.filter { it.length >= 6 }.sortedByDescending { it.length }) {
            val at = lines.indexOfFirst { key in it }
            if (at >= 0) return "Bagian termirip (baris ${at + 1}):\n" +
                lines.subList((at - 5).coerceAtLeast(0), (at + 8).coerceAtMost(lines.size)).joinToString("\n").take(3_000)
        }
        return "Baca bagiannya dulu dengan action=read."
    }

    companion object {
        const val NAME = "canvas"
        private const val READ_MAX = 28_000
        private val NOISE = setOf("versi", "version", "revisi", "final", "baru", "new", "update", "perbaikan", "ulang", "lengkap")
        const val SUFFIX = ".canvas"
        /** Kanvas yang sama dibuat ulang → isinya diperbarui, bukan jadi kartu baru. */
        fun createOrRevise(store: CanvasStore, art: RunArtifacts?, title: String, type: String, language: String, content: String, session: String): CanvasStore.Meta {
            val same = if (session.isEmpty() || type == "playground" || title == "Kanvas") null else store.forSession(session).lastOrNull {
                it.type == CanvasStore.normType(type) && sameTitle(it.title, title)
            }
            return same?.let { store.modify(it.id, newVersion = art?.canvasTouched(it.id) != true, title = title) { content } }
                ?: store.create(title, type, language, content, session)
        }

        /** Tampilkan kartu kanvas di bawah jawaban. */
        fun showCard(store: CanvasStore, art: RunArtifacts?, meta: CanvasStore.Meta) {
            if (art == null || meta.sessionId == CanvasStore.DRAFT_SESSION || art.all().any { it.id == "canvas-${meta.id}" }) return
            art.add(
                Attachment(
                    id = "canvas-${meta.id}", kind = AttachmentKind.TEXT, name = "${meta.title}$SUFFIX",
                    mime = "application/x-9droid-canvas", path = store.metaFile(meta.id).absolutePath, sizeBytes = 0
                )
            )
        }

        /** "Landing Kopi v2 (revisi)" dianggap sama dengan "Landing Kopi". */
        private fun sameTitle(a: String, b: String): Boolean {
            fun norm(t: String) = t.lowercase().split(Regex("[^\\p{L}\\p{N}]+"))
                .filter { it.isNotEmpty() && it !in NOISE && !it.matches(Regex("v\\d+")) }.toSet()
            val x = norm(a)
            return x.isNotEmpty() && x == norm(b)
        }

        fun idFrom(a: Attachment): String? = if (a.mime == "application/x-9droid-canvas") a.id.removePrefix("canvas-") else null
    }
}
