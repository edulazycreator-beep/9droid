package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.knowledge.KnowledgeStore
import com.ninedroid.app.domain.llm.Schema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Agent yang sedang mengeksekusi tool (dipakai pengetahuan dokumen per agent). */
class AgentScope(val agentId: String) : AbstractCoroutineContextElement(AgentScope) {
    companion object Key : CoroutineContext.Key<AgentScope>
}

/** Sesi chat tempat agent berjalan (untuk mengaitkan proyek dengan percakapannya). */
class ChatSessionScope(val sessionId: String) : AbstractCoroutineContextElement(ChatSessionScope) {
    companion object Key : CoroutineContext.Key<ChatSessionScope>
}

/** Cari di dokumen pengetahuan milik agent (PDF/teks yang diunggah pengguna). */
class SearchKnowledgeTool(private val store: KnowledgeStore) : AgentTool {

    override val name = NAME
    override val displayName = "Cari Dokumen Pengetahuan"
    override val description =
        "Cari potongan paling relevan dari dokumen pengetahuan agent ini (PDF/teks yang diunggah pengguna). " +
            "Pakai SEBELUM menjawab pertanyaan yang mungkin dijawab dokumen. Boleh dipanggil beberapa kali dengan kata kunci berbeda. " +
            "Saat menjawab, sebutkan sumber seperti [Nama dokumen, hal. N]."

    override val parameters = Schema.obj(
        listOf("query"),
        "query" to Schema.string("Kata kunci / pertanyaan (pakai istilah yang mungkin muncul di dokumen)"),
        "k" to Schema.number("Opsional. Jumlah potongan (default 5, maks 10)")
    )

    override fun risk(args: JsonObject): ToolRisk = ToolRisk(false)

    override suspend fun execute(args: JsonObject): String {
        val agentId = coroutineContext[AgentScope]?.agentId ?: throw IllegalStateException("Agent tidak diketahui")
        val query = args.string("query")?.trim().orEmpty()
        require(query.isNotEmpty()) { "Parameter 'query' wajib diisi" }
        val k = (args.number("k")?.toInt() ?: 5).coerceIn(1, 10)
        val hits = withContext(Dispatchers.IO) { store.search(agentId, query, k) }
        if (hits.isEmpty()) {
            val docs = store.list(agentId).joinToString { it.name }
            return "Tidak ada potongan yang cocok untuk \"$query\" di dokumen ($docs). Coba kata kunci lain/sinonim."
        }
        return buildString {
            hits.forEachIndexed { i, h ->
                append("[${i + 1}] ${h.doc}, hal. ${h.page}\n")
                append(h.text.take(1_600))
                append("\n\n")
            }
            append("Kutip sumber sebagai [nama dokumen, hal. N]. Bila jawaban tidak ada di potongan ini, katakan terus terang.")
        }
    }

    companion object {
        const val NAME = "search_knowledge"
    }
}
