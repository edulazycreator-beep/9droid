package com.ninedroid.app.domain.router

import com.ninedroid.app.data.local.entity.ApiKeyEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.RoutingStrategy
import com.ninedroid.app.data.repository.AgentRepository
import com.ninedroid.app.data.repository.BuiltinAgents
import com.ninedroid.app.data.repository.ProviderRepository
import com.ninedroid.app.data.repository.SettingsRepository
import com.ninedroid.app.domain.pricing.PricingCatalog
import java.util.UUID

/**
 * "Atur 3 grup otomatis": kelompokkan API key menjadi Berat / Umum / Ringan menurut kekuatan modelnya,
 * pasang ke tiap agent sesuai perannya, dan jadikan Umum sebagai cadangan bila grup agent gagal.
 */
class AgentGroupSetup(
    private val providers: ProviderRepository,
    private val agents: AgentRepository,
    private val builtin: BuiltinAgents,
    private val settings: SettingsRepository
) {
    enum class Tier { HEAVY, GENERAL, LIGHT }

    data class Result(val heavy: Int, val general: Int, val light: Int, val agents: Int)

    suspend fun run(): Result {
        val provs = providers.getProviders().filter { it.enabled }.associateBy { it.id }
        val keys = providers.getKeys().filter { k ->
            val p = provs[k.providerId] ?: return@filter false
            k.status != KeyStatus.DISABLED && !PricingCatalog.isImageModel(modelOf(k, p))
        }
        require(keys.isNotEmpty()) { "Belum ada API key chat yang aktif" }
        val byTier = keys.groupBy { tierOf(modelOf(it, provs.getValue(it.providerId))) }
        val heavy = byTier[Tier.HEAVY].orEmpty().sortedBy { it.priority }
        val general = byTier[Tier.GENERAL].orEmpty().sortedBy { it.priority }
        val light = byTier[Tier.LIGHT].orEmpty().sortedBy { it.priority }

        // Tiap grup: tingkat utamanya dulu, lalu tingkat terdekat sebagai cadangan di dalam grup.
        val heavyId = upsert("Berat", heavy + general + light)
        val generalId = upsert("Umum", general + heavy + light)
        val lightId = upsert("Ringan", light + general + heavy)

        val role = mapOf(
            "android" to heavyId, "web" to heavyId, "coder" to heavyId,
            "assistant" to generalId, "research" to generalId, "storekit" to generalId, "image" to generalId,
            "searcher" to lightId, "qa" to lightId
        )
        val roleById = role.mapNotNull { (key, gid) -> builtin.idFor(key)?.let { it to gid } }.toMap()
        var n = 0
        for (a in agents.getAll()) {
            val target = roleById[a.id] ?: generalId
            if (a.routerGroupId != target || a.lightRouterGroupId != lightId) {
                agents.save(a.copy(routerGroupId = target, lightRouterGroupId = lightId))
            }
            n++
        }
        settings.update { it.copy(utilityGroupId = lightId, fallbackGroupId = generalId) }
        return Result(heavy.size, general.size, light.size, n)
    }

    private suspend fun upsert(name: String, members: List<ApiKeyEntity>): String {
        val existing = providers.getGroups().firstOrNull { it.name.equals(name, true) }
        val group = existing?.copy(strategy = RoutingStrategy.PRIORITY)
            ?: RouterGroupEntity(id = UUID.randomUUID().toString(), name = name, strategy = RoutingStrategy.PRIORITY, maxRetries = 3)
        providers.saveGroup(group, members.map { it.id }.distinct())
        return group.id
    }

    private fun modelOf(k: ApiKeyEntity, p: com.ninedroid.app.data.local.entity.ProviderEntity): String =
        (k.modelOverride?.takeIf { it.isNotBlank() } ?: p.defaultModel.ifBlank { p.type.defaultModel }).lowercase()

    companion object {
        private val LIGHT = Regex("(?<![a-z])mini|nano|flash|haiku|lite|small|tiny|instant|turbo|(^|[^0-9])([1-9]|1[0-4])(\\.\\d)?b\\b|gemma|phi-")
        private val HEAVY = Regex("opus|sonnet|claude-(3-7|4|5)|gpt-5(?!.*(mini|nano))|gpt-4\\.1(?!-mini|-nano)|\\bo[134](-pro)?\\b|gemini-(2\\.5|[3-9]|[1-9]\\d)[^ ]*pro|" +
            "deepseek-(r1|reasoner|v3)|qwen3?-?(coder|max|235b)|kimi-k2|glm-4\\.[5-9]|grok-[34](?!.*mini)|devstral|codestral|mistral-large|llama-?4.*maverick|405b")

        /** Gemini Flash generasi 3 ke atas (bukan lite) sudah setara model umum yang kuat — bukan model ringan. */
        private val MODERN_FLASH = Regex("gemini-([3-9]|[1-9]\\d)(\\.\\d+)?-flash(?!-lite|-8b)")

        fun tierOf(model: String): Tier = when {
            MODERN_FLASH.containsMatchIn(model) -> Tier.GENERAL
            HEAVY.containsMatchIn(model) && !LIGHT.containsMatchIn(model) -> Tier.HEAVY
            LIGHT.containsMatchIn(model) -> Tier.LIGHT
            else -> Tier.GENERAL
        }
    }
}
