package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.data.repository.ChatRepository
import com.ninedroid.app.data.repository.MemoryStore
import com.ninedroid.app.domain.llm.Schema
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Simpan/ubah/hapus ingatan jangka panjang tentang pengguna. */
class MemoryTool(private val store: MemoryStore) : AgentTool {
    override val name = NAME
    override val displayName = "Ingatan"
    override val description =
        "Kelola ingatan jangka panjang tentang pengguna (berlaku di semua chat). action=save untuk fakta/preferensi yang " +
            "tahan lama dan dinyatakan pengguna (nama, pekerjaan, proyek, gaya yang disukai, keputusan penting); " +
            "action=update/delete dengan id untuk koreksi atau bila pengguna minta melupakan. Jangan simpan hal sesaat, " +
            "tebakanmu sendiri, password/API key/nomor kartu, atau data sensitif tanpa diminta."
    override val parameters = Schema.obj(
        listOf("action"),
        "action" to Schema.string("save, update, delete, atau list", listOf("save", "update", "delete", "list")),
        "text" to Schema.string("Isi ingatan (untuk save/update), satu fakta per entri, singkat"),
        "id" to Schema.string("id ingatan (untuk update/delete)")
    )

    override suspend fun execute(args: JsonObject): String {
        val action = args.string("action")?.lowercase()
        // Chat samaran tidak boleh mengisi atau mengubah ingatan.
        if (action != "list" && com.ninedroid.app.data.repository.FolderStore.isIncognito(currentCoroutineContext()[ChatSessionScope]?.sessionId)) {
            return "Ini chat samaran — ingatan tidak diubah. Beri tahu pengguna bila ia meminta sesuatu diingat."
        }
        return act(action, args)
    }

    private suspend fun act(action: String?, args: JsonObject): String = when (action) {
        "save" -> {
            val text = args.string("text") ?: throw IllegalArgumentException("text wajib")
            val item = store.add(text)
            "Tersimpan di ingatan [${item.id}]: ${item.text}"
        }
        "update" -> {
            val id = args.string("id") ?: throw IllegalArgumentException("id wajib")
            val text = args.string("text") ?: throw IllegalArgumentException("text wajib")
            if (store.update(id, text)) "Ingatan [$id] diperbarui." else "id [$id] tidak ditemukan."
        }
        "delete" -> {
            val id = args.string("id") ?: throw IllegalArgumentException("id wajib")
            if (store.remove(id)) "Ingatan [$id] dihapus." else "id [$id] tidak ditemukan."
        }
        else -> store.promptBlock(20_000).ifBlank { "Ingatan masih kosong." }
    }

    companion object {
        const val NAME = "memory"
    }
}

/** Cari isi chat-chat sebelumnya. */
class SearchPastChatsTool(private val chats: ChatRepository) : AgentTool {
    override val name = NAME
    override val displayName = "Cari chat lama"
    override val description =
        "Cari di riwayat chat-chat sebelumnya dengan kata kunci (mis. nama proyek, topik). Pakai saat pengguna merujuk " +
            "percakapan lama (\"kemarin kita bahas…\", \"yang waktu itu…\") atau butuh konteks dari chat lain."
    override val parameters = Schema.obj(
        listOf("query"),
        "query" to Schema.string("Kata kunci (1-3 kata paling khas)"),
        "limit" to Schema.number("Jumlah cuplikan (default 8, maks 20)")
    )

    override suspend fun execute(args: JsonObject): String {
        val q = args.string("query") ?: throw IllegalArgumentException("query wajib")
        val limit = (args.number("limit")?.toInt() ?: 8).coerceIn(1, 20)
        val current = currentCoroutineContext()[ChatSessionScope]?.sessionId
        val words = q.split(Regex("\\s+")).filter { it.length >= 2 }.take(3).ifEmpty { listOf(q) }
        val hits = linkedMapOf<String, MessageEntity>()
        for (w in words) {
            chats.searchMessages(w, 60).filter { it.sessionId != current && !com.ninedroid.app.data.repository.FolderStore.isIncognito(it.sessionId) }.forEach { hits.putIfAbsent(it.id, it) }
        }
        if (hits.isEmpty()) return "Tidak ada chat lama yang memuat \"$q\"."
        // Utamakan pesan yang memuat lebih banyak kata kunci, lalu yang terbaru.
        val ranked = hits.values.sortedWith(
            compareByDescending<MessageEntity> { m -> words.count { m.content.contains(it, true) } }.thenByDescending { it.createdAt }
        ).take(limit)
        val fmt = SimpleDateFormat("dd MMM yyyy", Locale("id", "ID"))
        val titles = mutableMapOf<String, String>()
        return buildString {
            append("Cuplikan chat lama untuk \"").append(q).append("\":\n\n")
            ranked.forEach { m ->
                val title = titles.getOrPut(m.sessionId) { chats.getSession(m.sessionId)?.title ?: "Chat" }
                val who = if (m.role == MessageRole.USER) "Pengguna" else "Asisten"
                append("• [").append(fmt.format(Date(m.createdAt))).append(" · ").append(title).append("] ")
                append(who).append(": ").append(snippet(m.content, words)).append("\n\n")
            }
        }.trim()
    }

    private fun snippet(text: String, words: List<String>): String {
        val idx = words.map { text.indexOf(it, ignoreCase = true) }.filter { it >= 0 }.minOrNull() ?: 0
        val start = (idx - 160).coerceAtLeast(0)
        val end = (idx + 340).coerceAtMost(text.length)
        return (if (start > 0) "…" else "") + text.substring(start, end).replace(Regex("\\s+"), " ") + (if (end < text.length) "…" else "")
    }

    companion object {
        const val NAME = "search_past_chats"
    }
}
