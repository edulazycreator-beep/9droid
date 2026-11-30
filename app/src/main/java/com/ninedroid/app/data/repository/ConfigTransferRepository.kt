package com.ninedroid.app.data.repository

import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.ApiKeyEntity
import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.data.model.RoutingStrategy
import com.ninedroid.app.core.security.KeyVault
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ConfigBundle(
    val format: String = "9droid-config",
    val version: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val includesSecrets: Boolean = false,
    val providers: List<ProviderDto> = emptyList(),
    val keys: List<KeyDto> = emptyList(),
    val groups: List<GroupDto> = emptyList(),
    val agents: List<AgentDto> = emptyList()
)

@Serializable
data class ProviderDto(
    val id: String,
    val name: String,
    val type: String,
    val baseUrl: String,
    val defaultModel: String,
    val headers: Map<String, String> = emptyMap(),
    val enabled: Boolean = true
)

@Serializable
data class KeyDto(
    val id: String,
    val providerId: String,
    val alias: String,
    val modelOverride: String? = null,
    val priority: Int = 0,
    val enabled: Boolean = true,
    val secret: String? = null
)

@Serializable
data class GroupDto(
    val id: String,
    val name: String,
    val strategy: String,
    val maxRetries: Int = 3,
    val cooldownSeconds: Int = 60,
    val memberKeyIds: List<String> = emptyList()
)

@Serializable
data class AgentDto(
    val id: String,
    val name: String,
    val emoji: String = "🤖",
    val systemPrompt: String,
    val routerGroupId: String? = null,
    val enabledTools: List<String> = emptyList(),
    val maxIterations: Int = 6,
    val temperature: Float = 0.7f,
    val maxTokens: Int = 4096,
    val isDefault: Boolean = false
)

data class ImportResult(
    val providers: Int,
    val keys: Int,
    val keysWithoutSecret: Int,
    val groups: Int,
    val agents: Int
)

class ConfigTransferRepository(
    private val providerRepo: ProviderRepository,
    private val agentRepo: AgentRepository
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    suspend fun export(includeSecrets: Boolean): String {
        val providers = providerRepo.getProviders()
        val keys = providerRepo.getKeys()
        val groups = providerRepo.getGroups()
        val members = providerRepo.getAllMembers()
        val agents = agentRepo.getAll()

        val bundle = ConfigBundle(
            includesSecrets = includeSecrets,
            providers = providers.map {
                ProviderDto(
                    id = it.id,
                    name = it.name,
                    type = it.type.name,
                    baseUrl = it.baseUrl,
                    defaultModel = it.defaultModel,
                    headers = ProviderRepository.decodeHeaders(it.customHeadersJson),
                    enabled = it.enabled
                )
            },
            keys = keys.map {
                KeyDto(
                    id = it.id,
                    providerId = it.providerId,
                    alias = it.alias,
                    modelOverride = it.modelOverride,
                    priority = it.priority,
                    enabled = it.status != KeyStatus.DISABLED,
                    secret = if (includeSecrets) providerRepo.getSecret(it.id) else null
                )
            },
            groups = groups.map { g ->
                GroupDto(
                    id = g.id,
                    name = g.name,
                    strategy = g.strategy.name,
                    maxRetries = g.maxRetries,
                    cooldownSeconds = g.cooldownSeconds,
                    memberKeyIds = members.filter { it.groupId == g.id }
                        .sortedBy { it.position }
                        .map { it.keyId }
                )
            },
            agents = agents.map {
                AgentDto(
                    id = it.id,
                    name = it.name,
                    emoji = it.emoji,
                    systemPrompt = it.systemPrompt,
                    routerGroupId = it.routerGroupId,
                    enabledTools = it.toolList(),
                    maxIterations = it.maxIterations,
                    temperature = it.temperature,
                    maxTokens = it.maxTokens,
                    isDefault = it.isDefault
                )
            }
        )
        return json.encodeToString(bundle)
    }

    suspend fun import(raw: String): ImportResult {
        val bundle = json.decodeFromString<ConfigBundle>(raw)
        require(bundle.format == "9droid-config") { "Format file bukan konfigurasi 9droid" }

        bundle.providers.forEach { p ->
            val type = runCatching { ProviderType.valueOf(p.type) }.getOrDefault(ProviderType.CUSTOM)
            providerRepo.upsertProviderRaw(
                ProviderEntity(
                    id = p.id,
                    name = p.name,
                    type = type,
                    baseUrl = p.baseUrl,
                    defaultModel = p.defaultModel,
                    customHeadersJson = ProviderRepository.encodeHeaders(p.headers),
                    enabled = p.enabled
                )
            )
        }

        val providerIds = providerRepo.getProviders().map { it.id }.toSet()
        val existingKeys = providerRepo.getKeys().associateBy { it.id }
        var missingSecret = 0
        var importedKeys = 0
        bundle.keys.filter { it.providerId in providerIds }.forEach { k ->
            val hasSecret = !k.secret.isNullOrBlank() || providerRepo.hasSecret(k.id)
            if (!hasSecret) missingSecret++
            val prev = existingKeys[k.id]
            val status = when {
                !hasSecret -> KeyStatus.DISABLED
                !k.enabled -> KeyStatus.DISABLED
                else -> KeyStatus.ACTIVE
            }
            val masked = when {
                !k.secret.isNullOrBlank() -> KeyVault.mask(k.secret)
                prev != null -> prev.maskedKey
                else -> "(belum ada key)"
            }
            providerRepo.upsertKeyRaw(
                ApiKeyEntity(
                    id = k.id,
                    providerId = k.providerId,
                    alias = k.alias,
                    maskedKey = masked,
                    modelOverride = k.modelOverride,
                    priority = k.priority,
                    status = status,
                    lastError = if (!hasSecret) "Secret tidak disertakan di file impor" else null,
                    requestCount = prev?.requestCount ?: 0,
                    tokenCount = prev?.tokenCount ?: 0
                ),
                k.secret
            )
            importedKeys++
        }

        val keyIds = providerRepo.getKeys().map { it.id }.toSet()
        bundle.groups.forEach { g ->
            providerRepo.saveGroup(
                RouterGroupEntity(
                    id = g.id,
                    name = g.name,
                    strategy = runCatching { RoutingStrategy.valueOf(g.strategy) }
                        .getOrDefault(RoutingStrategy.PRIORITY),
                    maxRetries = g.maxRetries,
                    cooldownSeconds = g.cooldownSeconds
                ),
                g.memberKeyIds.filter { it in keyIds }
            )
        }

        val groupIds = providerRepo.getGroups().map { it.id }.toSet()
        bundle.agents.forEach { a ->
            agentRepo.save(
                AgentProfileEntity(
                    id = a.id,
                    name = a.name,
                    emoji = a.emoji,
                    systemPrompt = a.systemPrompt,
                    routerGroupId = a.routerGroupId?.takeIf { it in groupIds },
                    enabledTools = a.enabledTools.joinToString(","),
                    maxIterations = a.maxIterations,
                    temperature = a.temperature,
                    maxTokens = a.maxTokens,
                    isDefault = a.isDefault
                )
            )
        }

        return ImportResult(
            providers = bundle.providers.size,
            keys = importedKeys,
            keysWithoutSecret = missingSecret,
            groups = bundle.groups.size,
            agents = bundle.agents.size
        )
    }
}
