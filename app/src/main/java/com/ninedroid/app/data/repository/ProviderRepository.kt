package com.ninedroid.app.data.repository

import com.ninedroid.app.core.text.Clean
import com.ninedroid.app.core.security.KeyVault
import com.ninedroid.app.data.local.dao.ApiKeyDao
import com.ninedroid.app.data.local.dao.ProviderDao
import com.ninedroid.app.data.local.dao.RouterGroupDao
import com.ninedroid.app.data.local.entity.ApiKeyEntity
import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.local.entity.RouterGroupMemberEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.ProviderType
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID

/**
 * Repository untuk Provider, API Key (Key Pool) dan Router Group.
 */
class ProviderRepository(
    private val providerDao: ProviderDao,
    private val apiKeyDao: ApiKeyDao,
    private val groupDao: RouterGroupDao,
    private val vault: KeyVault
) {
    val providers: Flow<List<ProviderEntity>> = providerDao.observeAll()
    val keys: Flow<List<ApiKeyEntity>> = apiKeyDao.observeAll()
    val groups: Flow<List<RouterGroupEntity>> = groupDao.observeAll()
    val members: Flow<List<RouterGroupMemberEntity>> = groupDao.observeAllMembers()

    suspend fun getProviders(): List<ProviderEntity> = providerDao.getAll()
    suspend fun getKeys(): List<ApiKeyEntity> = apiKeyDao.getAll()
    suspend fun getGroups(): List<RouterGroupEntity> = groupDao.getAll()
    suspend fun getAllMembers(): List<RouterGroupMemberEntity> = groupDao.getAllMembers()

    // ---------- Provider ----------

    suspend fun saveProvider(
        id: String?,
        name: String,
        type: ProviderType,
        baseUrl: String,
        defaultModel: String,
        headers: Map<String, String>,
        enabled: Boolean = true,
        inputPricePerM: Double? = null,
        outputPricePerM: Double? = null
    ): String {
        val existing = id?.let { providerDao.getById(it) }
        val entity = ProviderEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            name = name.ifBlank { type.displayName },
            type = type,
            baseUrl = Clean.secret(baseUrl).trimEnd('/').ifBlank { type.defaultBaseUrl },
            defaultModel = defaultModel.trim().ifBlank { type.defaultModel },
            customHeadersJson = encodeHeaders(headers),
            enabled = enabled,
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
            inputPricePerM = inputPricePerM,
            outputPricePerM = outputPricePerM
        )
        providerDao.upsert(entity)
        return entity.id
    }

    suspend fun upsertProviderRaw(provider: ProviderEntity) = providerDao.upsert(provider)

    suspend fun setProviderEnabled(id: String, enabled: Boolean) {
        val p = providerDao.getById(id) ?: return
        providerDao.upsert(p.copy(enabled = enabled))
    }

    suspend fun deleteProvider(id: String) {
        apiKeyDao.getByProvider(id).forEach { vault.remove(it.id) }
        providerDao.delete(id)
    }

    // ---------- API Keys ----------

    suspend fun addKey(
        providerId: String,
        alias: String,
        secret: String,
        modelOverride: String?,
        priority: Int,
        budgetMicros: Long = 0L
    ): String {
        val id = UUID.randomUUID().toString()
        vault.putSecret(id, secret)
        val count = apiKeyDao.getByProvider(providerId).size
        apiKeyDao.upsert(
            ApiKeyEntity(
                id = id,
                providerId = providerId,
                alias = alias.ifBlank { "key-${count + 1}" },
                maskedKey = KeyVault.mask(secret),
                modelOverride = modelOverride?.trim()?.ifBlank { null },
                priority = priority,
                budgetMicros = budgetMicros.coerceAtLeast(0)
            )
        )
        return id
    }

    suspend fun updateKey(
        keyId: String,
        alias: String,
        newSecret: String?,
        modelOverride: String?,
        priority: Int,
        budgetMicros: Long = 0L
    ) {
        val existing = apiKeyDao.getById(keyId) ?: return
        var masked = existing.maskedKey
        var status = existing.status
        if (!newSecret.isNullOrBlank()) {
            vault.putSecret(keyId, newSecret)
            masked = KeyVault.mask(newSecret)
            status = KeyStatus.ACTIVE
        }
        apiKeyDao.upsert(
            existing.copy(
                alias = alias.ifBlank { existing.alias },
                maskedKey = masked,
                modelOverride = modelOverride?.trim()?.ifBlank { null },
                priority = priority,
                budgetMicros = budgetMicros.coerceAtLeast(0),
                status = status,
                lastError = if (status == KeyStatus.ACTIVE && existing.status != KeyStatus.ACTIVE) null else existing.lastError
            )
        )
    }

    suspend fun upsertKeyRaw(key: ApiKeyEntity, secret: String?) {
        if (!secret.isNullOrBlank()) vault.putSecret(key.id, secret)
        apiKeyDao.upsert(key)
    }

    suspend fun setKeyEnabled(keyId: String, enabled: Boolean) {
        val k = apiKeyDao.getById(keyId) ?: return
        apiKeyDao.upsert(
            k.copy(
                status = if (enabled) KeyStatus.ACTIVE else KeyStatus.DISABLED,
                cooldownUntil = 0L,
                failureCount = 0
            )
        )
    }

    suspend fun resetKey(keyId: String) {
        val k = apiKeyDao.getById(keyId) ?: return
        apiKeyDao.upsert(
            k.copy(
                status = if (k.status == KeyStatus.DISABLED) KeyStatus.DISABLED else KeyStatus.ACTIVE,
                cooldownUntil = 0L,
                failureCount = 0,
                lastError = null
            )
        )
    }

    suspend fun deleteKey(keyId: String) {
        vault.remove(keyId)
        apiKeyDao.delete(keyId)
    }

    suspend fun resetStats() = apiKeyDao.resetStats()

    fun getSecret(keyId: String): String? = vault.get(keyId)

    fun hasSecret(keyId: String): Boolean = vault.has(keyId)

    // ---------- Router Groups ----------

    suspend fun saveGroup(group: RouterGroupEntity, keyIds: List<String>) {
        groupDao.upsert(group)
        groupDao.replaceMembers(group.id, keyIds)
    }

    suspend fun deleteGroup(id: String) = groupDao.delete(id)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun encodeHeaders(headers: Map<String, String>): String =
            JsonObject(headers.filterKeys { it.isNotBlank() }.mapValues { JsonPrimitive(it.value) }).toString()

        fun decodeHeaders(raw: String?): Map<String, String> {
            if (raw.isNullOrBlank()) return emptyMap()
            return try {
                json.parseToJsonElement(raw).jsonObject.mapValues { it.value.jsonPrimitive.content }
            } catch (e: Exception) {
                emptyMap()
            }
        }

        /** Parsing teks "Header: value" per baris menjadi map. */
        fun parseHeaderLines(text: String): Map<String, String> =
            text.lines()
                .mapNotNull { line ->
                    val idx = line.indexOf(':')
                    if (idx <= 0) null
                    else Clean.headerName(line.substring(0, idx)) to Clean.headerValue(line.substring(idx + 1))
                }
                .filter { it.first.isNotEmpty() }
                .toMap()

        fun headersToLines(map: Map<String, String>): String =
            map.entries.joinToString("\n") { "${it.key}: ${it.value}" }
    }
}
