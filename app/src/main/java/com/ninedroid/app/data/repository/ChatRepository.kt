package com.ninedroid.app.data.repository

import com.ninedroid.app.data.local.dao.ChatDao
import com.ninedroid.app.data.local.entity.ChatSessionEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class ChatRepository(private val dao: ChatDao) {

    val sessions: Flow<List<ChatSessionEntity>> = dao.observeSessions()

    fun messages(sessionId: String): Flow<List<MessageEntity>> = dao.observeMessages(sessionId)

    suspend fun getMessages(sessionId: String): List<MessageEntity> = dao.getMessages(sessionId)

    /** Pesan asisten yang membawa gambar hasil generate (untuk galeri). */
    suspend fun generatedImageMessages(): List<MessageEntity> = dao.messagesWithAttachments()

    suspend fun getSession(id: String): ChatSessionEntity? = dao.getSession(id)

    suspend fun createSession(title: String, agentId: String?): ChatSessionEntity {
        val session = ChatSessionEntity(
            id = UUID.randomUUID().toString(),
            title = title.take(60).ifBlank { "Chat baru" },
            agentProfileId = agentId
        )
        dao.upsertSession(session)
        return session
    }

    suspend fun updateSession(session: ChatSessionEntity) = dao.upsertSession(session)

    suspend fun saveMessage(message: MessageEntity) {
        dao.upsertMessage(compact(message))
        dao.touchSession(message.sessionId, System.currentTimeMillis())
    }

    suspend fun deleteMessage(id: String) = dao.deleteMessage(id)

    suspend fun deleteSession(id: String) = dao.deleteSession(id)

    suspend fun clearAll() = dao.deleteAllSessions()

    suspend fun searchSessionIds(query: String): Set<String> {
        if (query.isBlank()) return emptySet()
        ftsQuery(query)?.let { m ->
            runCatching {
                dao.rawSessionIds(androidx.sqlite.db.SimpleSQLiteQuery(
                    "SELECT DISTINCT m.sessionId FROM messages m JOIN messages_fts f ON f.docid = m.rowid WHERE messages_fts MATCH ?", arrayOf(m)
                ))
            }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it.toSet() }
        }
        // Cadangan: potongan di tengah kata (mis. "otlin") atau FTS tidak tersedia.
        return dao.searchSessionIds(query.trim()).toSet()
    }

    /** "kotlin api" → "kotlin* api*" (awalan kata, semua kata wajib ada). null bila tak ada kata yang layak. */
    private fun ftsQuery(query: String): String? =
        Regex("[\\p{L}\\p{N}]{2,}").findAll(query).map { it.value + "*" }.take(8).joinToString(" ").ifBlank { null }

    suspend fun searchMessages(query: String, limit: Int): List<MessageEntity> {
        if (query.isBlank()) return emptyList()
        ftsQuery(query)?.let { m ->
            runCatching {
                dao.rawMessages(androidx.sqlite.db.SimpleSQLiteQuery(
                    "SELECT " + com.ninedroid.app.data.local.dao.SAFE_MESSAGE_COLS + " FROM messages WHERE rowid IN (" +
                        "SELECT m.rowid FROM messages m JOIN messages_fts f ON f.docid = m.rowid WHERE messages_fts MATCH ?) " +
                        "AND isError = 0 ORDER BY createdAt DESC LIMIT ?", arrayOf<Any>(m, limit)
                ))
            }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return dao.searchMessages(query.trim(), limit)
    }

    suspend fun setPinned(id: String, pinned: Boolean) = dao.setPinned(id, pinned)

    suspend fun setSummary(id: String, summary: String?, count: Int) = dao.setSummary(id, summary, count)

    fun newId(): String = UUID.randomUUID().toString()

    /**
     * Jaga satu baris pesan tetap jauh di bawah batas CursorWindow (2 MB): keluaran tool yang sangat
     * panjang di langkah agent diringkas, isi pesan raksasa dipotong. Pesan biasa tidak berubah.
     */
    private fun compact(m: MessageEntity): MessageEntity {
        var out = m
        if (m.stepsJson.length > STEPS_MAX) {
            val steps = com.ninedroid.app.domain.agent.AgentSteps.decode(m.stepsJson)
            fun shrink(list: List<com.ninedroid.app.domain.agent.AgentStep>, limit: Int): List<com.ninedroid.app.domain.agent.AgentStep> =
                list.map { st ->
                    st.copy(
                        input = cut(st.input, limit), output = cut(st.output, limit),
                        children = shrink(st.children, limit / 2)
                    )
                }
            var limit = 6000
            var enc = com.ninedroid.app.domain.agent.AgentSteps.encode(shrink(steps, limit))
            while (enc.length > STEPS_MAX && limit > 300) {
                limit /= 3
                enc = com.ninedroid.app.domain.agent.AgentSteps.encode(shrink(steps, limit))
            }
            if (enc.length > STEPS_MAX) enc = com.ninedroid.app.domain.agent.AgentSteps.encode(shrink(steps.takeLast(80), 300))
            out = out.copy(stepsJson = enc)
        }
        if (m.content.length > CONTENT_MAX) {
            out = out.copy(content = m.content.take(CONTENT_MAX) + "\n\n[… dipotong: pesan terlalu panjang untuk disimpan utuh (${m.content.length} karakter)]")
        }
        return out
    }

    private fun cut(s: String, limit: Int) = if (s.length <= limit) s else s.take(limit) + "\n… (+${s.length - limit} karakter)"

    private companion object {
        const val STEPS_MAX = 300_000
        const val CONTENT_MAX = 400_000
    }

    suspend fun costByAgent(since: Long) = dao.costByAgent(since)
}
