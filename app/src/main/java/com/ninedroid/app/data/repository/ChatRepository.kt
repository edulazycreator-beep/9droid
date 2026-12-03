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
        dao.upsertMessage(message)
        dao.touchSession(message.sessionId, System.currentTimeMillis())
    }

    suspend fun deleteMessage(id: String) = dao.deleteMessage(id)

    suspend fun deleteSession(id: String) = dao.deleteSession(id)

    suspend fun clearAll() = dao.deleteAllSessions()

    suspend fun searchSessionIds(query: String): Set<String> =
        if (query.isBlank()) emptySet() else dao.searchSessionIds(query.trim()).toSet()

    suspend fun searchMessages(query: String, limit: Int): List<MessageEntity> =
        if (query.isBlank()) emptyList() else dao.searchMessages(query.trim(), limit)

    suspend fun setPinned(id: String, pinned: Boolean) = dao.setPinned(id, pinned)

    suspend fun setSummary(id: String, summary: String?, count: Int) = dao.setSummary(id, summary, count)

    fun newId(): String = UUID.randomUUID().toString()

    suspend fun costByAgent(since: Long) = dao.costByAgent(since)
}
