package com.ninedroid.app.domain.story

import kotlinx.serialization.Serializable

@Serializable
data class SavedChapter(val title: String, val beats: String = "", val notes: String = "", val chars: Int = 0)

/** Keadaan cerita yang disimpan setelah tiap bagian, supaya bisa dilanjutkan kapan saja. */
@Serializable
data class StoryState(
    val canvasId: String,
    val sessionId: String,
    val brief: String,
    val title: String,
    val bible: String,
    val target: Int,
    val chapters: List<SavedChapter>,
    /** Jumlah bab yang sudah selesai & tersimpan di kanvas. */
    val done: Int = 0,
    val written: Int = 0,
    /** Bab yang sedang ditulis (belum masuk kanvas). */
    val partial: String = "",
    val updatedAt: Long = 0L
) {
    val finished: Boolean get() = done >= chapters.size
}

/** Hubungan ke dunia luar: model, penyimpanan, dan tampilan. */
interface StoryIo {
    class Reply(val text: String, val cut: Boolean)

    /** Panggil model. [live] menerima teks yang sudah terkumpul. Putus di tengah → [Reply.cut] = true dengan teks yang ada. */
    suspend fun ask(system: String, user: String, live: (String) -> Unit): Reply
    /** Buat kanvas kosong untuk cerita baru; mengembalikan id-nya. */
    suspend fun createCanvas(title: String): String
    /** Tambahkan satu bab ke akhir kanvas. */
    suspend fun append(canvasId: String, text: String)
    suspend fun ending(canvasId: String): String
    fun save(state: StoryState)
    fun planning(text: String)
    fun chapter(state: StoryState, index: Int, body: String, goal: Int)
    fun chapterDone(state: StoryState, index: Int)
}

/**
 * Mode Cerita: kerangka dulu, lalu bab demi bab ke satu kanvas. Aplikasi (bukan model) yang menghitung panjang:
 * bab yang kependekan disuruh dilanjutkan, dan sisa target dibagi ulang ke bab berikutnya.
 */
class StoryEngine(private val io: StoryIo) {

    suspend fun start(sessionId: String, brief: String, ask: StoryAsk): StoryState {
        val count = ask.chapters ?: StoryText.chaptersFor(ask.target)
        io.planning("Menyusun kerangka $count bab…")
        val plan = plan(brief, count, ask.target, null)
        val title = plan.title.ifBlank { "Cerita" }
        val state = StoryState(
            canvasId = io.createCanvas(title), sessionId = sessionId, brief = brief, title = title, bible = plan.bible,
            target = ask.target, chapters = plan.chapters.map { SavedChapter(it.title, it.beats) }
        )
        io.save(state)
        return write(state, "")
    }

    suspend fun resume(state: StoryState, note: String): StoryState = write(state, note)

    /** Cerita sudah selesai → tambah bab baru sepanjang [extra] karakter. */
    suspend fun extend(state: StoryState, note: String, extra: Int, chapters: Int?): StoryState {
        val count = chapters ?: StoryText.chaptersFor(extra)
        io.planning("Menyusun $count bab lanjutan…")
        val plan = plan(state.brief, count, extra, state to note)
        val next = state.copy(
            target = state.written + extra,
            chapters = state.chapters + plan.chapters.map { SavedChapter(it.title, it.beats) },
            partial = ""
        )
        io.save(next)
        return write(next, note)
    }

    private suspend fun plan(brief: String, count: Int, target: Int, before: Pair<StoryState, String>?): StoryPlan {
        val first = (before?.first?.chapters?.size ?: 0) + 1
        val last = first + count - 1
        val got = mutableListOf<StoryChapter>()
        var head: StoryPlan? = null
        var tries = 0
        while (got.size < count && tries < 4) {
            tries++
            val from = first + got.size
            val prompt = buildString {
                append("Permintaan pengguna:\n").append(brief).append("\n\n")
                before?.let { (s, note) ->
                    append("Cerita \"${s.title}\" sudah selesai ${s.chapters.size} bab. Data cerita:\n${s.bible}\n\nYang sudah terjadi:\n")
                    append(history(s, s.chapters.size)).append("\n\nPermintaan lanjutan pengguna: ").append(note).append("\n\n")
                }
                if (got.isNotEmpty()) {
                    append("Data cerita:\n").append(head?.bible.orEmpty()).append("\n\nKerangka sejauh ini:\n")
                    got.forEachIndexed { i, c -> append("BAB ${first + i}: ${c.title} | ${c.beats}\n") }
                    append("\nLanjutkan kerangka itu: tulis HANYA baris BAB $from sampai BAB $last dengan format yang sama.")
                } else {
                    append("Susun kerangka untuk ${if (before == null) "cerita" else "bab-bab lanjutan"} sepanjang sekitar ${StoryText.fmt(target)} karakter, ")
                    append("tepat $count bab (BAB $first sampai BAB $last). Tulis persis dengan format baris ini, tanpa kata pembuka:\n")
                    append("JUDUL: judul cerita\nBAHASA: bahasa yang dipakai cerita\nLATAR: tempat dan waktu\nGAYA: sudut pandang, kala, nada\n")
                    append("TOKOH:\n- nama — peran, umur, sifat, keinginan, ciri bicara\nALUR: konflik utama, titik balik, akhir cerita\n")
                    append("BAB $first: judul bab | kejadian penting dalam bab ini (1–3 kalimat) dan bagaimana bab berakhir\n(teruskan sampai BAB $last)")
                }
            }
            val p = StoryText.parsePlan(io.ask(PLANNER, prompt) { io.planning("Menyusun kerangka… ${StoryText.parsePlan(it).chapters.size + got.size} dari $count bab") }.text)
            if (head == null) head = p
            if (p.chapters.isEmpty()) continue
            got += p.chapters
        }
        // Model tidak menulis kerangka yang terbaca: tetap jalan, tiap bab ditentukan model saat menulis.
        while (got.size < count && got.isEmpty()) repeat(count) { got += StoryChapter("Bagian ${first + it}", "") }
        return StoryPlan(before?.first?.title ?: head?.title.orEmpty(), before?.first?.bible ?: head?.bible.orEmpty(), got.take(count))
    }

    private fun history(s: StoryState, upTo: Int): String = s.chapters.take(upTo).mapIndexed { i, c ->
        // Bab lama cukup garis besarnya; bab terbaru lengkap.
        "Bab ${i + 1} (${c.title}): " + c.notes.ifBlank { c.beats }.replace('\n', ' ').take(if (upTo - i <= 8) 1_000 else 260)
    }.joinToString("\n").takeLast(16_000)

    private suspend fun write(start: StoryState, note: String): StoryState {
        var s = start
        while (!s.finished) {
            val i = s.done
            val c = s.chapters[i]
            val lastChapter = i == s.chapters.lastIndex
            // Sisa target dibagi rata: bab yang kependekan ditebus bab berikutnya.
            val goal = ((s.target - s.written) / (s.chapters.size - i)).coerceIn(1_500, 14_000)
            val before = if (i == 0) "" else io.ending(s.canvasId).takeLast(1_800)
            val context = buildString {
                append("Permintaan pengguna:\n").append(s.brief)
                if (note.isNotBlank()) append("\n\nArahan tambahan: ").append(note)
                append("\n\nJudul: ").append(s.title).append("\n\nData cerita:\n").append(s.bible)
                append("\n\nKerangka:\n")
                s.chapters.forEachIndexed { k, x ->
                    append("Bab ${k + 1}: ${x.title}")
                    if (k in i..(i + 2) && x.beats.isNotBlank()) append(" — ${x.beats}")
                    append('\n')
                }
                if (i > 0) append("\nYang sudah terjadi (jangan bertentangan dengan ini):\n").append(history(s, i))
                if (before.isNotBlank()) append("\n\nAkhir bab sebelumnya:\n…").append(before)
            }
            var body = s.partial
            var notes = ""
            var rounds = 0
            var stuck = 0
            var closing = 0
            // Kependekan → lanjutkan bab yang sama. Dua kali tanpa kemajuan berarti = model memang mentok.
            while (rounds < 7 && stuck < 2 && (rounds == 0 || body.length < goal * 0.85 || (notes == CUT && closing < 2))) {
                if (rounds == 0 && body.length >= goal * 0.85) break
                rounds++
                val have = body
                val close = have.length >= goal * 0.85
                if (close) closing++
                val left = (goal - have.length).coerceAtLeast(800)
                val task = buildString {
                    append(context)
                    if (have.isEmpty()) {
                        append("\n\nTUGAS: tulis isi Bab ${i + 1} \"${c.title}\" sepanjang sekitar ${StoryText.fmt(goal)} karakter (kira-kira ${StoryText.fmt(goal * 2 / 13)} kata). ")
                        append("Jangan menutup bab sebelum panjangnya tercapai; kembangkan adegan, dialog, dan suasana, bukan mengulang.")
                    } else if (close) {
                        append("\n\nBab ${i + 1} \"${c.title}\" sudah cukup panjang tetapi terpotong. Ujungnya:\n…${have.takeLast(2_500)}\n\n")
                        append("TUGAS: lanjutkan tepat setelah teks itu dan tutup bab ini dalam paling banyak 800 karakter.")
                    } else {
                        append("\n\nBab ${i + 1} \"${c.title}\" baru ditulis ${StoryText.fmt(have.length)} dari ${StoryText.fmt(goal)} karakter. Ujungnya:\n…${have.takeLast(2_500)}\n\n")
                        append("TUGAS: lanjutkan bab ini tepat setelah teks itu, sekitar ${StoryText.fmt(left)} karakter lagi. Jangan mengulang yang sudah ada. ")
                        append("Bila adegannya terasa sudah selesai, buka adegan berikutnya yang masih dalam bab ini.")
                    }
                    append(if (lastChapter) " Ini bab TERAKHIR: selesaikan konfliknya dan beri penutup yang utuh." else " Ini bukan bab terakhir: jangan mengakhiri cerita.")
                    append("\nSetelah isi bab, tulis baris ${StoryText.NOTES} lalu 3–6 butir singkat fakta penting bab ini (kejadian, keadaan tokoh, benda, janji, rahasia).")
                }
                val reply = io.ask(WRITER, task) { live -> io.chapter(s, i, StoryText.join(have, StoryText.split(live).first), goal) }
                val (part, n) = StoryText.split(reply.text)
                body = StoryText.join(have, part)
                notes = if (reply.cut && n.isEmpty()) CUT else n
                stuck = if (body.length - have.length < 200) stuck + 1 else 0
                s = s.copy(partial = body)
                io.save(s)
            }
            // Tetap terpotong: akhiri di kalimat utuh terakhir.
            if (notes == CUT) body.lastIndexOfAny(charArrayOf('.', '!', '?', '"', '”')).takeIf { it > body.length * 0.8 }?.let { body = body.substring(0, it + 1) }
            if (body.length < 200) throw IllegalStateException("Model tidak menulis isi Bab ${i + 1}. Coba model lain.")
            if (notes == CUT || notes.isBlank()) notes = if (lastChapter) c.beats else summarize(s, i, body)
            io.append(s.canvasId, "\n\n## Bab ${i + 1}: ${c.title}\n\n${body.trim()}")
            s = s.copy(
                chapters = s.chapters.toMutableList().also { it[i] = c.copy(notes = notes, chars = body.length) },
                done = i + 1, written = s.written + body.length, partial = ""
            )
            io.save(s)
            io.chapterDone(s, i)
        }
        return s
    }

    /** Catatan tidak ikut ditulis model → minta terpisah supaya bab berikutnya tetap konsisten. */
    private suspend fun summarize(s: StoryState, i: Int, body: String): String {
        val r = io.ask("Kamu editor novel yang teliti.", "Catat 3–6 butir singkat fakta penting dari bab ini (kejadian, keadaan tokoh, benda, janji, rahasia). Tulis butirnya saja.\n\n$body") {}
        return r.text.trim().take(1_200).ifBlank { s.chapters[i].beats }
    }

    companion object {
        private const val CUT = "\u0000terpotong"
        private const val PLANNER = "Kamu penulis fiksi berpengalaman yang merancang cerita panjang. Buat alur yang padu: konflik jelas, sebab-akibat masuk akal, " +
            "tokoh punya keinginan, dan setiap bab mengubah keadaan. Pakai bahasa yang diminta pengguna (bawaan: bahasa pesan pengguna)."
        private const val WRITER = "Kamu penulis fiksi berpengalaman. Tulis isi bab langsung sebagai prosa: tanpa judul bab, tanpa pembuka atau komentar, tanpa ringkasan. " +
            "Pakai bahasa, sudut pandang, dan gaya dari data cerita. Tunjukkan lewat adegan dan dialog, beri detail yang spesifik, variasikan panjang kalimat, " +
            "dan hindari frasa klise serta pengulangan. Nama, umur, tempat, dan kejadian harus konsisten dengan catatan. " +
            "Jangan pernah menulis konten seksual yang melibatkan anak di bawah umur."
    }
}
