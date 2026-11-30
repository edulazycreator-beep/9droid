package com.ninedroid.app.data.local.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.data.model.RoutingEvent
import com.ninedroid.app.data.model.RoutingStrategy

@Entity(tableName = "providers")
data class ProviderEntity(
    @PrimaryKey val id: String,
    val name: String,
    val type: ProviderType,
    val baseUrl: String,
    val defaultModel: String,
    /** JSON object string: {"Header-Name":"value"} */
    val customHeadersJson: String = "{}",
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    /** Override harga USD per 1 juta token (null = pakai katalog bawaan). */
    val inputPricePerM: Double? = null,
    val outputPricePerM: Double? = null
)

@Entity(
    tableName = "api_keys",
    foreignKeys = [
        ForeignKey(
            entity = ProviderEntity::class,
            parentColumns = ["id"],
            childColumns = ["providerId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("providerId")]
)
data class ApiKeyEntity(
    @PrimaryKey val id: String,
    val providerId: String,
    val alias: String,
    /** Hanya tampilan ter-mask. Nilai asli disimpan di KeyVault. */
    val maskedKey: String,
    val modelOverride: String? = null,
    val priority: Int = 0,
    val status: KeyStatus = KeyStatus.ACTIVE,
    val cooldownUntil: Long = 0L,
    val lastError: String? = null,
    val lastHttpCode: Int? = null,
    val requestCount: Long = 0L,
    val tokenCount: Long = 0L,
    val failureCount: Int = 0,
    val lastUsedAt: Long = 0L,
    val lastLatencyMs: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    /** Rata-rata latensi (EMA) untuk strategi FASTEST. */
    val avgLatencyMs: Long = 0L,
    /** Biaya bulan berjalan dalam micro-USD (1e-6 USD). */
    val monthCostMicros: Long = 0L,
    /** Bulan biaya dihitung, format yyyyMM. */
    val costMonth: Int = 0,
    /** Batas biaya bulanan micro-USD, 0 = tanpa batas. */
    val budgetMicros: Long = 0L
) {
    fun budgetExceeded(currentMonth: Int): Boolean =
        budgetMicros > 0 && costMonth == currentMonth && monthCostMicros >= budgetMicros

    fun costThisMonth(currentMonth: Int): Long = if (costMonth == currentMonth) monthCostMicros else 0L
}

@Entity(tableName = "router_groups")
data class RouterGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val strategy: RoutingStrategy = RoutingStrategy.PRIORITY,
    val maxRetries: Int = 3,
    val cooldownSeconds: Int = 60,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "router_group_members",
    primaryKeys = ["groupId", "keyId"],
    foreignKeys = [
        ForeignKey(
            entity = RouterGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["groupId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = ApiKeyEntity::class,
            parentColumns = ["id"],
            childColumns = ["keyId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("keyId")]
)
data class RouterGroupMemberEntity(
    val groupId: String,
    val keyId: String,
    val position: Int
)

@Entity(tableName = "agent_profiles")
data class AgentProfileEntity(
    @PrimaryKey val id: String,
    val name: String,
    val emoji: String = "🤖",
    val systemPrompt: String,
    val routerGroupId: String? = null,
    /** Daftar nama tool dipisah koma. */
    val enabledTools: String = "",
    val maxIterations: Int = 6,
    val temperature: Float = 0.7f,
    /** 0 = otomatis mengikuti batas model. */
    val maxTokens: Int = 0,
    val isDefault: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    /** Router group untuk tugas ringan (null = selalu pakai routerGroupId). */
    val lightRouterGroupId: String? = null,
    /** Minta konfirmasi sebelum tool berisiko (POST/PUT/DELETE, MCP non read-only). */
    val confirmRiskyTools: Boolean = true,
    /** Domain yang diizinkan untuk tool jaringan, dipisah koma. Kosong = semua. */
    val allowedDomains: String = "",
    /** Ringkas riwayat lama otomatis saat konteks membesar. */
    val autoSummarize: Boolean = true
) {
    fun domainList(): List<String> =
        allowedDomains.split(",", "\n", " ").map { it.trim().lowercase().removePrefix("*.") }.filter { it.isNotEmpty() }

    fun toolList(): List<String> =
        enabledTools.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

@Entity(tableName = "chat_sessions")
data class ChatSessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val agentProfileId: String?,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val pinned: Boolean = false,
    /** Ringkasan pesan-pesan lama (dibuat otomatis). */
    val summary: String? = null,
    /** Jumlah pesan awal yang sudah tercakup dalam [summary]. */
    val summarizedCount: Int = 0
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = ChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("sessionId")]
)
data class MessageEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val role: MessageRole,
    val content: String,
    /** JSON array AgentStep untuk kartu Reasoning & Tool Execution. */
    val stepsJson: String = "[]",
    val providerName: String? = null,
    val keyAlias: String? = null,
    val model: String? = null,
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val isError: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    /** JSON array [com.ninedroid.app.domain.attachments.Attachment]. */
    val attachmentsJson: String = "[]",
    val costMicros: Long = 0L
)

@Entity(tableName = "routing_logs", indices = [Index("timestamp")])
data class RoutingLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val groupId: String?,
    val keyId: String?,
    val keyAlias: String?,
    val providerName: String?,
    val event: RoutingEvent,
    val httpCode: Int? = null,
    val message: String,
    val latencyMs: Long = 0L
)

@Entity(tableName = "notes", indices = [Index(value = ["title"], unique = true)])
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val content: String,
    val updatedAt: Long = System.currentTimeMillis()
)

/** Tool HTTP buatan pengguna tanpa coding. */
@Entity(tableName = "custom_tools", indices = [Index(value = ["name"], unique = true)])
data class CustomToolEntity(
    @PrimaryKey val id: String,
    /** Nama fungsi untuk LLM: huruf/angka/underscore. */
    val name: String,
    val description: String,
    val method: String = "GET",
    /** URL dengan placeholder {{param}}. */
    val urlTemplate: String,
    /** "Header: nilai" per baris, boleh berisi {{param}}. */
    val headersTemplate: String = "",
    /** Body dengan placeholder {{param}} (untuk POST/PUT/PATCH). */
    val bodyTemplate: String = "",
    /** JSON array ToolParam. */
    val paramsJson: String = "[]",
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

/** Server MCP (Model Context Protocol) via Streamable HTTP. */
@Entity(tableName = "mcp_servers")
data class McpServerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val url: String,
    /** "Header: nilai" per baris (mis. Authorization). */
    val headers: String = "",
    val enabled: Boolean = true,
    /** JSON array McpToolInfo hasil tools/list terakhir. */
    val toolsJson: String = "[]",
    val lastSyncAt: Long = 0L,
    val lastError: String? = null,
    val createdAt: Long = System.currentTimeMillis()
)
