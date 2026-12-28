package com.ninedroid.app.domain.story

import com.ninedroid.app.domain.agent.PartialArgs

/** Permintaan cerita yang dikenali dari pesan pengguna. */
data class StoryAsk(val target: Int, val chapters: Int?)

data class StoryPlan(val title: String, val bible: String, val chapters: List<StoryChapter>)

data class StoryChapter(val title: String, val beats: String)

/** Bagian Mode Cerita yang murni teks (tanpa jaringan), supaya mudah diuji. */
object StoryText {
    const val MIN = 5_000
    const val MAX = 500_000
    const val NOTES = "###CATATAN###"

    private val KIND = Regex("(?i)\\b(cerita|cerpen|novel|novelet|dongeng|kisah|fanfic|fanfiction|roman|story)\\w*")
    private val VERB = Regex("(?i)\\b(tulis|tuliskan|buat|buatkan|buatin|bikin|bikinkan|bikinin|karang|karangkan|ceritakan|write)\\b")
    private val OTHER = Regex("(?i)\\b(aplikasi|app|apk|website|web|situs|kode|skrip|script|gambar|video|animasi|ringkas\\w*|rangkum\\w*|terjemah\\w*|analisis|ulasan|resensi|repo)\\b")
    private val LENGTH = Regex("(?i)(\\d+(?:[.,]\\d+)*)\\s*(ribu|rb|k)?\\s*(?:an\\s*)?(karakter|huruf|character|char|kata|word)s?\\b")
    private val COUNT = Regex("(?i)\\b(\\d{1,2})\\s*(bab|chapter|bagian|episode)\\b")
    private val CONTINUE = Regex("(?i)^\\s*(tolong |ayo |coba )?(lanjut|lanjutkan|lanjutin|teruskan|terusin|sambung|tambah|tambahkan)\\b")

    /** Panjang yang disebut pengguna, dalam karakter ("10 ribu karakter", "3.000 kata"). */
    fun length(text: String): Int? {
        val m = LENGTH.find(text) ?: return null
        val (num, unit, what) = m.destructured
        // "10.000" / "10,000" = ribuan; "1,5 ribu" = desimal.
        val n = if (unit.isEmpty() || Regex("[.,]\\d{3}$").containsMatchIn(num)) num.replace(Regex("[.,]"), "").toDoubleOrNull()
            else num.replace(',', '.').toDoubleOrNull()
        val chars = (n ?: return null) * (if (unit.isEmpty()) 1 else 1000) * (if (what.lowercase() in setOf("kata", "word")) 6.5 else 1.0)
        return chars.coerceAtMost(1e9).toInt()
    }

    /** Mode Cerita hanya dipakai bila pengguna jelas meminta cerita DAN menyebut panjang yang besar. */
    fun ask(text: String): StoryAsk? {
        val head = text.take(400)
        if (!KIND.containsMatchIn(head) || !VERB.containsMatchIn(head) || OTHER.containsMatchIn(text.lineSequence().first().take(200))) return null
        val n = length(text)?.takeIf { it >= MIN } ?: return null
        return StoryAsk(n.coerceAtMost(MAX), chapterCount(text))
    }

    fun chapterCount(text: String): Int? = COUNT.find(text)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it in 1..75 }

    /** "lanjutkan" / "lanjutkan cerita, tambah 10 ribu karakter". [unfinished] = cerita terakhir belum selesai. */
    fun isContinue(text: String, unfinished: Boolean): Boolean {
        val t = text.trim()
        val m = CONTINUE.find(t) ?: return false
        if (t.length > 600 || OTHER.containsMatchIn(t.take(120))) return false
        if (unfinished && t.substring(m.range.last + 1).trim(' ', '.', '!', ',', 'y', 'a').isEmpty()) return true
        return KIND.containsMatchIn(t) || Regex("(?i)\\b(bab|chapter)\\b").containsMatchIn(t)
    }

    fun chaptersFor(target: Int): Int {
        val per = when { target <= 20_000 -> 3_500; target <= 80_000 -> 5_000; else -> 6_500 }
        return ((target + per / 2) / per).coerceIn(1, 75)
    }

    /** Baca kerangka berformat baris; tahan terhadap markdown & jawaban yang terpotong. */
    fun parsePlan(raw: String): StoryPlan {
        var title = ""
        val bible = StringBuilder()
        val chapters = mutableListOf<StoryChapter>()
        var inChapters = false
        for (line0 in raw.lines()) {
            val line = line0.trim().trimStart('#', '*', '-', ' ').replace("**", "").trim()
            if (line.isEmpty() || line.startsWith("```")) continue
            val ch = Regex("(?i)^(?:bab|chapter)\\s*(\\d+)\\s*[:.\\-–—]\\s*(.+)$").find(line)
            when {
                ch != null -> {
                    inChapters = true
                    val body = ch.groupValues[2]
                    chapters += StoryChapter(body.substringBefore('|').trim().trim('"').take(90), body.substringAfter('|', "").trim())
                }
                line.startsWith("JUDUL", true) && title.isEmpty() -> title = line.substringAfter(':', "").trim().trim('"').take(80)
                inChapters -> chapters[chapters.lastIndex] = chapters.last().let { it.copy(beats = (it.beats + " " + line).trim()) }
                else -> bible.append(line0.trim().replace("**", "")).append('\n')
            }
        }
        return StoryPlan(title, bible.toString().trim().take(6_000), chapters)
    }

    /** Pisahkan isi bab dari catatan di ujungnya, dan buang judul bab yang ditulis ulang model. */
    fun split(raw: String): Pair<String, String> {
        val at = raw.indexOf(NOTES)
        val body = (if (at >= 0) raw.substring(0, at) else raw.removePartialMarker()).trimEnd()
        return clean(body) to if (at >= 0) raw.substring(at + NOTES.length).trim().take(1_200) else ""
    }

    /** Saat streaming, "###CATA" di ujung jangan sempat terlihat. */
    private fun String.removePartialMarker(): String {
        for (k in minOf(NOTES.length - 1, length) downTo 3) if (endsWith(NOTES.take(k))) return dropLast(k)
        return this
    }

    private fun clean(body: String): String {
        val lines = body.trimStart().lines().toMutableList()
        while (lines.isNotEmpty()) {
            val l = lines.first().trim()
            val heading = l.isEmpty() || l.startsWith("#") || Regex("(?i)^\\W*(bab|chapter)\\s+(\\d+|[ivxlc]+)\\b.{0,90}$").matches(l) || l == "---"
            if (heading) lines.removeAt(0) else break
        }
        return lines.joinToString("\n")
    }

    /** Sambung bagian berikutnya; ulangan di ujung dibuang. Paragraf baru dipisah bila bagian lama sudah tamat kalimatnya. */
    fun join(a: String, b: String): String {
        if (a.isBlank()) return b
        if (b.isBlank()) return a
        val add = b.trimStart('\n')
        val merged = PartialArgs.join(a, add)
        if (merged.length < a.length + add.length) return merged
        val ended = a.trimEnd().lastOrNull()?.let { it in ".!?\"”’…*" } == true
        return if (ended) a.trimEnd() + "\n\n" + add.trimStart()
            else if (a.last().isWhitespace() || add.first().isWhitespace() || add.first() in ".,!?;:") a + add else "$a $add"
    }

    fun fmt(n: Int): String = n.toString().reversed().chunked(3).joinToString(".").reversed()
}
