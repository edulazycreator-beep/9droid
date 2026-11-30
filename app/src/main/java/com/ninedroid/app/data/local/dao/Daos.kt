package com.ninedroid.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.ApiKeyEntity
import com.ninedroid.app.data.local.entity.ChatSessionEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.local.entity.NoteEntity
import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.local.entity.RouterGroupMemberEntity
import com.ninedroid.app.data.local.entity.RoutingLogEntity
import com.ninedroid.app.data.model.KeyStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface ProviderDao {
    @Query("SELECT * FROM providers ORDER BY createdAt ASC")
    fun observeAll(): Flow<List<ProviderEntity>>

    @Query("SELECT * FROM providers ORDER BY createdAt ASC")
    suspend fun getAll(): List<ProviderEntity>

    @Query("SELECT * FROM providers WHERE id = :id")
    suspend fun getById(id: String): ProviderEntity?

    @Upsert
    suspend fun upsert(provider: ProviderEntity)

    @Query("DELETE FROM providers WHERE id = :id")
    suspend fun delete(id: String)
}

@Dao
interface ApiKeyDao {
    @Query("SELECT * FROM api_keys ORDER BY priority ASC, createdAt ASC")
    fun observeAll(): Flow<List<ApiKeyEntity>>

    @Query("SELECT * FROM api_keys ORDER BY priority ASC, createdAt ASC")
    suspend fun getAll(): List<ApiKeyEntity>

    @Query("SELECT * FROM api_keys WHERE id = :id")
    suspend fun getById(id: String): ApiKeyEntity?

    @Query("SELECT * FROM api_keys WHERE providerId = :providerId ORDER BY priority ASC")
    suspend fun getByProvider(providerId: String): List<ApiKeyEntity>

    @Upsert
    suspend fun upsert(key: ApiKeyEntity)

    @Query("DELETE FROM api_keys WHERE id = :id")
    suspend fun delete(id: String)

    @Query(
        """UPDATE api_keys SET status = :status, cooldownUntil = :cooldownUntil,
           lastError = :error, lastHttpCode = :httpCode, failureCount = failureCount + 1
           WHERE id = :id"""
    )
    suspend fun markFailure(
        id: String,
        status: KeyStatus,
        cooldownUntil: Long,
        error: String?,
        httpCode: Int?
    )

    @Query(
        """UPDATE api_keys SET status = 'ACTIVE', cooldownUntil = 0, lastError = NULL,
           lastHttpCode = 200, failureCount = 0, requestCount = requestCount + 1,
           tokenCount = tokenCount + :tokens, lastUsedAt = :now, lastLatencyMs = :latency
           WHERE id = :id"""
    )
    suspend fun markSuccess(id: String, tokens: Long, now: Long, latency: Long)

    @Query(
        """UPDATE api_keys SET status = :status, cooldownUntil = :cooldownUntil,
           lastError = :error, lastHttpCode = :httpCode, lastLatencyMs = :latency
           WHERE id = :id"""
    )
    suspend fun setHealth(
        id: String,
        status: KeyStatus,
        cooldownUntil: Long,
        error: String?,
        httpCode: Int?,
        latency: Long
    )

    @Query(
        """UPDATE api_keys SET status = 'ACTIVE', cooldownUntil = 0, failureCount = 0
           WHERE status = 'COOLDOWN' AND cooldownUntil <= :now"""
    )
    suspend fun reactivateExpired(now: Long): Int

    @Query("SELECT * FROM api_keys WHERE status = 'COOLDOWN' AND cooldownUntil <= :now")
    suspend fun getExpiredCooldowns(now: Long): List<ApiKeyEntity>

    @Query("UPDATE api_keys SET requestCount = 0, tokenCount = 0")
    suspend fun resetStats()
}

@Dao
abstract class RouterGroupDao {
    @Query("SELECT * FROM router_groups ORDER BY createdAt ASC")
    abstract fun observeAll(): Flow<List<RouterGroupEntity>>

    @Query("SELECT * FROM router_groups ORDER BY createdAt ASC")
    abstract suspend fun getAll(): List<RouterGroupEntity>

    @Query("SELECT * FROM router_groups WHERE id = :id")
    abstract suspend fun getById(id: String): RouterGroupEntity?

    @Upsert
    abstract suspend fun upsert(group: RouterGroupEntity)

    @Query("DELETE FROM router_groups WHERE id = :id")
    abstract suspend fun delete(id: String)

    @Query("SELECT * FROM router_group_members ORDER BY position ASC")
    abstract fun observeAllMembers(): Flow<List<RouterGroupMemberEntity>>

    @Query("SELECT * FROM router_group_members ORDER BY position ASC")
    abstract suspend fun getAllMembers(): List<RouterGroupMemberEntity>

    @Query("SELECT * FROM router_group_members WHERE groupId = :groupId ORDER BY position ASC")
    abstract suspend fun getMembers(groupId: String): List<RouterGroupMemberEntity>

    @Query("DELETE FROM router_group_members WHERE groupId = :groupId")
    abstract suspend fun clearMembers(groupId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun insertMembers(members: List<RouterGroupMemberEntity>)

    @Transaction
    open suspend fun replaceMembers(groupId: String, keyIds: List<String>) {
        clearMembers(groupId)
        insertMembers(keyIds.mapIndexed { i, k -> RouterGroupMemberEntity(groupId, k, i) })
    }
}

@Dao
interface AgentProfileDao {
    @Query("SELECT * FROM agent_profiles ORDER BY isDefault DESC, createdAt ASC")
    fun observeAll(): Flow<List<AgentProfileEntity>>

    @Query("SELECT * FROM agent_profiles ORDER BY isDefault DESC, createdAt ASC")
    suspend fun getAll(): List<AgentProfileEntity>

    @Query("SELECT * FROM agent_profiles WHERE id = :id")
    suspend fun getById(id: String): AgentProfileEntity?

    @Query("SELECT COUNT(*) FROM agent_profiles")
    suspend fun count(): Int

    @Upsert
    suspend fun upsert(profile: AgentProfileEntity)

    @Query("DELETE FROM agent_profiles WHERE id = :id")
    suspend fun delete(id: String)

    @Query("UPDATE agent_profiles SET isDefault = (id = :id)")
    suspend fun setDefault(id: String)
}

@Dao
interface ChatDao {
    @Query("SELECT * FROM chat_sessions ORDER BY updatedAt DESC")
    fun observeSessions(): Flow<List<ChatSessionEntity>>

    @Query("SELECT * FROM chat_sessions WHERE id = :id")
    suspend fun getSession(id: String): ChatSessionEntity?

    @Upsert
    suspend fun upsertSession(session: ChatSessionEntity)

    @Query("UPDATE chat_sessions SET updatedAt = :time WHERE id = :id")
    suspend fun touchSession(id: String, time: Long)

    @Query("DELETE FROM chat_sessions WHERE id = :id")
    suspend fun deleteSession(id: String)

    @Query("DELETE FROM chat_sessions")
    suspend fun deleteAllSessions()

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    fun observeMessages(sessionId: String): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE sessionId = :sessionId ORDER BY createdAt ASC")
    suspend fun getMessages(sessionId: String): List<MessageEntity>

    @Upsert
    suspend fun upsertMessage(message: MessageEntity)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteMessage(id: String)
}

@Dao
interface RoutingLogDao {
    @Query("SELECT * FROM routing_logs ORDER BY timestamp DESC, id DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<RoutingLogEntity>>

    @Insert
    suspend fun insert(log: RoutingLogEntity)

    @Query("DELETE FROM routing_logs")
    suspend fun clear()

    @Query("DELETE FROM routing_logs WHERE id NOT IN (SELECT id FROM routing_logs ORDER BY timestamp DESC, id DESC LIMIT :keep)")
    suspend fun trim(keep: Int)
}

@Dao
interface NoteDao {
    @Query("SELECT * FROM notes ORDER BY updatedAt DESC")
    suspend fun getAll(): List<NoteEntity>

    @Query("SELECT * FROM notes WHERE title = :title LIMIT 1")
    suspend fun getByTitle(title: String): NoteEntity?

    @Query("SELECT * FROM notes WHERE title LIKE '%' || :q || '%' OR content LIKE '%' || :q || '%' ORDER BY updatedAt DESC LIMIT 20")
    suspend fun search(q: String): List<NoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(note: NoteEntity): Long

    @Query("DELETE FROM notes WHERE title = :title")
    suspend fun deleteByTitle(title: String): Int
}
