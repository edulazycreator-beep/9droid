package com.ninedroid.app.ui.screens.keys

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ninedroid.app.data.local.entity.ApiKeyEntity
import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.local.entity.RouterGroupMemberEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.data.model.RoutingStrategy
import com.ninedroid.app.data.repository.ProviderRepository
import com.ninedroid.app.di.AppContainer
import com.ninedroid.app.domain.pricing.PricingCatalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class ProviderWithKeys(val provider: ProviderEntity, val keys: List<ApiKeyEntity>)

data class GroupWithMembers(val group: RouterGroupEntity, val keyIds: List<String>)

data class ModelListState(
    val loading: Boolean = false,
    val models: List<String> = emptyList(),
    val fromApi: Boolean = false,
    val error: String? = null
)

data class KeyPoolState(
    val providers: List<ProviderWithKeys> = emptyList(),
    val groups: List<GroupWithMembers> = emptyList(),
    val allKeys: List<ApiKeyEntity> = emptyList(),
    val providerNames: Map<String, String> = emptyMap(),
    val message: String? = null
)

class KeyPoolViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.providerRepository
    private val message = MutableStateFlow<String?>(null)

    val state: StateFlow<KeyPoolState> = combine(
        repo.providers,
        repo.keys,
        repo.groups,
        repo.members,
        message
    ) { providers: List<ProviderEntity>, keys: List<ApiKeyEntity>, groups: List<RouterGroupEntity>,
        members: List<RouterGroupMemberEntity>, msg: String? ->
        KeyPoolState(
            providers = providers.map { p -> ProviderWithKeys(p, keys.filter { it.providerId == p.id }) },
            groups = groups.map { g ->
                GroupWithMembers(g, members.filter { it.groupId == g.id }.sortedBy { it.position }.map { it.keyId })
            },
            allKeys = keys,
            providerNames = providers.associate { it.id to it.name },
            message = msg
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), KeyPoolState())

    fun consumeMessage() = message.update { null }

    private val _models = MutableStateFlow(ModelListState())
    val models: StateFlow<ModelListState> = _models

    /** Ambil daftar model dari API provider (memakai key yang ada atau secret yang sedang diketik). */
    fun loadModels(providerId: String?, type: ProviderType, overrideSecret: String? = null) {
        val suggestions = PricingCatalog.suggestions(type)
        if (providerId == null) {
            _models.value = ModelListState(models = suggestions, fromApi = false,
                error = "Simpan provider & tambahkan key untuk memuat daftar lengkap dari API")
            return
        }
        _models.value = ModelListState(loading = true, models = suggestions)
        viewModelScope.launch {
            _models.value = try {
                val list = container.routerEngine.listModels(providerId, overrideSecret)
                ModelListState(models = list.ifEmpty { suggestions }, fromApi = list.isNotEmpty())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ModelListState(models = suggestions, fromApi = false, error = e.message ?: "Gagal memuat model")
            }
        }
    }

    fun saveProvider(
        id: String?,
        name: String,
        type: ProviderType,
        baseUrl: String,
        model: String,
        headersText: String,
        enabled: Boolean,
        inputPrice: String = "",
        outputPrice: String = ""
    ) {
        viewModelScope.launch {
            if (type == ProviderType.CUSTOM && baseUrl.isBlank()) {
                message.value = "Base URL wajib diisi untuk provider Custom"
                return@launch
            }
            if (type == ProviderType.CUSTOM && model.isBlank()) {
                message.value = "Model ID wajib diisi untuk provider Custom"
                return@launch
            }
            repo.saveProvider(
                id, name, type, baseUrl, model, ProviderRepository.parseHeaderLines(headersText), enabled,
                inputPricePerM = inputPrice.replace(',', '.').toDoubleOrNull(),
                outputPricePerM = outputPrice.replace(',', '.').toDoubleOrNull()
            )
            message.value = "Provider disimpan"
        }
    }

    fun toggleProvider(p: ProviderEntity) {
        viewModelScope.launch { repo.setProviderEnabled(p.id, !p.enabled) }
    }

    fun deleteProvider(id: String) {
        viewModelScope.launch {
            repo.deleteProvider(id)
            message.value = "Provider & seluruh key-nya dihapus"
        }
    }

    fun saveKey(
        providerId: String,
        keyId: String?,
        alias: String,
        secret: String,
        modelOverride: String,
        priority: Int,
        budgetUsd: String = ""
    ) {
        val budgetMicros = ((budgetUsd.replace(',', '.').toDoubleOrNull() ?: 0.0) * 1_000_000).toLong()
        viewModelScope.launch {
            if (keyId == null) {
                if (secret.isBlank()) {
                    message.value = "API key tidak boleh kosong"
                    return@launch
                }
                val newId = repo.addKey(providerId, alias, secret, modelOverride, priority, budgetMicros)
                // Otomatis masukkan ke Default Router agar langsung bisa dipakai.
                val defaultGroup = repo.getGroups().firstOrNull { it.id == com.ninedroid.app.data.repository.AgentRepository.DEFAULT_GROUP_ID }
                if (defaultGroup != null) {
                    val members = repo.getAllMembers().filter { it.groupId == defaultGroup.id }
                        .sortedBy { it.position }.map { it.keyId }
                    if (members.isNotEmpty()) repo.saveGroup(defaultGroup, members + newId)
                }
                message.value = "API key ditambahkan · mengetes koneksi…"
                // Tes langsung; Base URL yang salah (mis. lupa /v1) diperbaiki otomatis.
                val added = repo.getKeys().firstOrNull { it.id == newId }
                if (added != null) {
                    val r = container.routerEngine.testKey(added)
                    message.value = if (r.ok) "API key ditambahkan · ${r.message} (${r.latencyMs} ms)"
                    else "API key ditambahkan, tapi tes gagal: ${r.message}"
                }
            } else {
                repo.updateKey(keyId, alias, secret.ifBlank { null }, modelOverride, priority, budgetMicros)
                message.value = "API key diperbarui"
            }
        }
    }

    fun toggleKey(key: ApiKeyEntity) {
        viewModelScope.launch { repo.setKeyEnabled(key.id, key.status == KeyStatus.DISABLED) }
    }

    fun deleteKey(id: String) {
        viewModelScope.launch { repo.deleteKey(id) }
    }

    fun testKey(key: ApiKeyEntity) {
        viewModelScope.launch {
            val r = container.routerEngine.testKey(key)
            message.value = "${r.keyAlias}: ${if (r.ok) "OK · ${r.latencyMs} ms" else "Gagal · ${r.message}"}"
        }
    }

    fun saveGroup(
        id: String?,
        name: String,
        strategy: RoutingStrategy,
        maxRetries: Int,
        cooldownSec: Int,
        keyIds: List<String>
    ) {
        viewModelScope.launch {
            val existing = id?.let { gid -> repo.getGroups().firstOrNull { it.id == gid } }
            val group = RouterGroupEntity(
                id = existing?.id ?: UUID.randomUUID().toString(),
                name = name.ifBlank { "Router Group" },
                strategy = strategy,
                maxRetries = maxRetries.coerceIn(0, 20),
                cooldownSeconds = cooldownSec.coerceIn(5, 3600),
                createdAt = existing?.createdAt ?: System.currentTimeMillis()
            )
            repo.saveGroup(group, keyIds)
            message.value = "Router group disimpan"
        }
    }

    fun deleteGroup(id: String) {
        viewModelScope.launch { repo.deleteGroup(id) }
    }
}
