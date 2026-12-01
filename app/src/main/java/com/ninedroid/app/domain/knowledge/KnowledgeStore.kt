package com.ninedroid.app.domain.knowledge

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlin.math.ln

/**
 * Pengetahuan dokumen per agent, disimpan & dicari sepenuhnya di HP.
 * Dokumen dipotong per halaman/bagian, lalu dicari dengan BM25 (tanpa API embedding).
 */
class KnowledgeStore(private val context: Context) {

    @Serializable
    data class Chunk(val page: Int, val text: String)

    @Serializable
    data class Doc(val id: String, val name: String, val addedAt: Long, val pages: Int, val chunks: List<Chunk>)

    @Serializable
    data class DocInfo(val id: String, val name: String, val addedAt: Long, val pages: Int, val chunks: Int, val chars: Long)

    data class Hit(val doc: String, val page: Int, val text: String, val score: Double)

    private val json = Json { ignoreUnknownKeys = true }
    private val root = File(context.filesDir, "knowledge")
    private val cache = HashMap<String, List<Doc>>()
    @Volatile
    private var pdfReady = false

    private fun dir(agentId: String) = File(root, agentId.replace(Regex("[^A-Za-z0-9_-]"), "_")).apply { mkdirs() }
    private fun indexFile(agentId: String) = File(dir(agentId), "index.json")

    fun list(agentId: String): List<DocInfo> = runCatching {
        json.decodeFromString(ListSerializer(DocInfo.serializer()), indexFile(agentId).readText())
    }.getOrDefault(emptyList()).sortedByDescending { it.addedAt }

    fun hasDocs(agentId: String): Boolean = list(agentId).isNotEmpty()

    suspend fun import(agentId: String, uri: Uri): DocInfo = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: uri.lastPathSegment ?: "dokumen"
        val mime = resolver.getType(uri).orEmpty()
        val pages: List<String> = if (mime == "application/pdf" || name.endsWith(".pdf", true)) {
            if (!pdfReady) {
                PDFBoxResourceLoader.init(context.applicationContext)
                pdfReady = true
            }
            resolver.openInputStream(uri)?.use { input ->
                PDDocument.load(input).use { pdf ->
                    val stripper = PDFTextStripper()
                    (1..pdf.numberOfPages).map { p ->
                        stripper.startPage = p
                        stripper.endPage = p
                        stripper.getText(pdf)
                    }
                }
            } ?: throw IOException("File tidak bisa dibuka")
        } else {
            val raw = resolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                ?: throw IOException("File tidak bisa dibuka")
            val text = if (name.endsWith(".html", true) || name.endsWith(".htm", true)) {
                raw.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ").replace(Regex("<[^>]+>"), " ")
            } else raw
            // Dokumen teks: anggap tiap ±3000 karakter satu "halaman".
            text.chunked(3_000)
        }
        val chunks = pages.flatMapIndexed { i, page -> chunk(page).map { Chunk(i + 1, it) } }
        if (chunks.isEmpty()) {
            throw IOException("Tidak ada teks yang bisa dibaca. PDF hasil scan (gambar) belum didukung.")
        }
        val doc = Doc(UUID.randomUUID().toString(), name, System.currentTimeMillis(), pages.size, chunks)
        File(dir(agentId), "${doc.id}.json").writeText(json.encodeToString(Doc.serializer(), doc))
        val info = DocInfo(doc.id, name, doc.addedAt, pages.size, chunks.size, chunks.sumOf { it.text.length.toLong() })
        writeIndex(agentId, list(agentId) + info)
        synchronized(cache) { cache.remove(agentId) }
        info
    }

    fun delete(agentId: String, docId: String) {
        File(dir(agentId), "$docId.json").delete()
        writeIndex(agentId, list(agentId).filterNot { it.id == docId })
        synchronized(cache) { cache.remove(agentId) }
    }

    private fun writeIndex(agentId: String, items: List<DocInfo>) {
        indexFile(agentId).writeText(json.encodeToString(ListSerializer(DocInfo.serializer()), items))
    }

    private fun docs(agentId: String): List<Doc> {
        synchronized(cache) { cache[agentId]?.let { return it } }
        val loaded = list(agentId).mapNotNull { info ->
            runCatching { json.decodeFromString(Doc.serializer(), File(dir(agentId), "${info.id}.json").readText()) }.getOrNull()
        }
        synchronized(cache) { cache[agentId] = loaded }
        return loaded
    }

    /** Semua potongan dokumen (untuk Mode VPS), dibatasi total karakter. */
    fun exportChunks(agentId: String, maxChars: Int = 1_500_000): List<Map<String, Any>> {
        var total = 0
        val out = mutableListOf<Map<String, Any>>()
        for (d in docs(agentId)) for (c in d.chunks) {
            if (total + c.text.length > maxChars) return out
            total += c.text.length
            out += mapOf("doc" to d.name, "page" to c.page, "text" to c.text)
        }
        return out
    }

    /** Cari potongan paling relevan dengan BM25. */
    fun search(agentId: String, query: String, k: Int = 5): List<Hit> {
        val all = docs(agentId).flatMap { d -> d.chunks.map { d.name to it } }
        if (all.isEmpty()) return emptyList()
        val q = tokens(query).distinct()
        if (q.isEmpty()) return emptyList()
        val docTokens = all.map { tokens(it.second.text) }
        val avgLen = docTokens.sumOf { it.size }.toDouble() / docTokens.size
        val df = HashMap<String, Int>()
        docTokens.forEach { t -> t.toSet().forEach { w -> if (w in q) df[w] = (df[w] ?: 0) + 1 } }
        val n = all.size.toDouble()
        val scored = all.indices.map { i ->
            val tf = docTokens[i].groupingBy { it }.eachCount()
            val len = docTokens[i].size.coerceAtLeast(1)
            var score = 0.0
            for (w in q) {
                val f = tf[w] ?: continue
                val idf = ln(1 + (n - (df[w] ?: 0) + 0.5) / ((df[w] ?: 0) + 0.5))
                score += idf * (f * (K1 + 1)) / (f + K1 * (1 - B + B * len / avgLen))
            }
            // Bonus frasa utuh.
            if (query.length > 6 && all[i].second.text.contains(query.trim(), ignoreCase = true)) score += 3.0
            i to score
        }.filter { it.second > 0 }.sortedByDescending { it.second }.take(k)
        return scored.map { (i, s) -> Hit(all[i].first, all[i].second.page, all[i].second.text, s) }
    }

    private fun chunk(text: String): List<String> {
        val clean = text.replace("\r", "").replace(Regex("[ \t]+"), " ").replace(Regex("\n{3,}"), "\n\n").trim()
        if (clean.isBlank()) return emptyList()
        if (clean.length <= CHUNK) return listOf(clean)
        val out = mutableListOf<String>()
        var start = 0
        while (start < clean.length) {
            var end = (start + CHUNK).coerceAtMost(clean.length)
            if (end < clean.length) {
                val para = clean.lastIndexOf("\n\n", end)
                val sentence = clean.lastIndexOf(". ", end)
                val cut = maxOf(para, sentence)
                if (cut > start + CHUNK / 2) end = cut + 1
            }
            out += clean.substring(start, end).trim()
            if (end >= clean.length) break
            start = (end - OVERLAP).coerceAtLeast(start + 1)
        }
        return out.filter { it.isNotBlank() }
    }

    private fun tokens(s: String): List<String> =
        s.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 && it !in STOP }

    companion object {
        private const val CHUNK = 1_200
        private const val OVERLAP = 150
        private const val K1 = 1.4
        private const val B = 0.75
        private val STOP = setOf(
            "yang", "dan", "di", "ke", "dari", "untuk", "dengan", "ini", "itu", "pada", "adalah", "dalam", "atau",
            "juga", "akan", "tidak", "ada", "oleh", "sebagai", "the", "of", "and", "to", "in", "is", "for", "on",
            "that", "with", "as", "are", "be", "by", "an", "or", "it", "at", "this"
        )
    }
}
