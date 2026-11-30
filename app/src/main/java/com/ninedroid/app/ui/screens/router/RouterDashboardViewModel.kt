package com.ninedroid.app.ui.screens.router

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ninedroid.app.data.local.entity.ApiKeyEntity
import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.local.entity.RouterGroupMemberEntity
import com.ninedroid.app.data.local.entity.RoutingLogEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.di.AppContainer
import com.ninedroid.app.domain.pricing.PricingCatalog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class KeyRow(
    val key: ApiKeyEntity,
    val provider: ProviderEntity?,
    val groups: List<String>
)

data class RouterDashboardState(
    val rows: List<KeyRow> = emptyList(),
    val groups: List<RouterGroupEntity> = emptyList(),
    val logs: List<RoutingLogEntity> = emptyList(),
    val active: Int = 0,
    val cooldown: Int = 0,
    val error: Int = 0,
    val disabled: Int = 0,
    val totalRequests: Long = 0,
    val totalTokens: Long = 0,
    val monthCostMicros: Long = 0,
    val currentMonth: Int = 0,
    val testing: Boolean = false,
    val message: String? = null
)

private data class DashUi(val testing: Boolean = false, val message: String? = null)

class RouterDashboardViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.providerRepository
    private val ui = MutableStateFlow(DashUi())

    private val data = combine(
        repo.keys,
        repo.providers,
        repo.groups,
        repo.members
    ) { keys: List<ApiKeyEntity>, providers: List<ProviderEntity>, groups: List<RouterGroupEntity>, members: List<RouterGroupMemberEntity> ->
        val pMap = providers.associateBy { it.id }
        val gName = groups.associate { it.id to it.name }
        val rows = keys.map { k ->
            KeyRow(
                key = k,
                provider = pMap[k.providerId],
                groups = members.filter { it.keyId == k.id }.mapNotNull { gName[it.groupId] }
            )
        }
        rows to groups
    }

    val state: StateFlow<RouterDashboardState> = combine(
        data,
        container.routingLogRepository.recent(150),
        ui
    ) { (rows, groups), logs, u ->
        RouterDashboardState(
            rows = rows,
            groups = groups,
            logs = logs,
            active = rows.count { it.key.status == KeyStatus.ACTIVE },
            cooldown = rows.count { it.key.status == KeyStatus.COOLDOWN },
            error = rows.count { it.key.status == KeyStatus.ERROR },
            disabled = rows.count { it.key.status == KeyStatus.DISABLED },
            totalRequests = rows.sumOf { it.key.requestCount },
            totalTokens = rows.sumOf { it.key.tokenCount },
            monthCostMicros = rows.sumOf { it.key.costThisMonth(PricingCatalog.currentMonth()) },
            currentMonth = PricingCatalog.currentMonth(),
            testing = u.testing,
            message = u.message
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RouterDashboardState())

    fun testAll() {
        if (ui.value.testing) return
        viewModelScope.launch {
            ui.update { it.copy(testing = true) }
            val results = runCatching { container.routerEngine.testAllKeys() }.getOrElse { emptyList() }
            val ok = results.count { it.ok }
            ui.update {
                it.copy(
                    testing = false,
                    message = if (results.isEmpty()) "Tidak ada key untuk dites"
                    else "Health check selesai: $ok/${results.size} key OK"
                )
            }
        }
    }

    fun testKey(key: ApiKeyEntity) {
        viewModelScope.launch {
            val r = container.routerEngine.testKey(key)
            ui.update { it.copy(message = "${r.keyAlias}: ${if (r.ok) "OK (${r.latencyMs} ms)" else r.message}") }
        }
    }

    fun resetKey(id: String) {
        viewModelScope.launch { repo.resetKey(id) }
    }

    fun clearLogs() {
        viewModelScope.launch { container.routingLogRepository.clear() }
    }

    fun resetStats() {
        viewModelScope.launch { repo.resetStats() }
    }

    fun consumeMessage() = ui.update { it.copy(message = null) }
}
