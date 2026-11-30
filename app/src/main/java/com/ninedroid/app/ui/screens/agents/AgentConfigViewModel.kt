package com.ninedroid.app.ui.screens.agents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.di.AppContainer
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.UUID

data class ToolInfo(val name: String, val displayName: String, val description: String)

data class AgentConfigState(
    val agents: List<AgentProfileEntity> = emptyList(),
    val groups: List<RouterGroupEntity> = emptyList(),
    val tools: List<ToolInfo> = emptyList()
)

class AgentConfigViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.agentRepository
    private val tools = container.toolRegistry.all.map { ToolInfo(it.name, it.displayName, it.description) }

    val state: StateFlow<AgentConfigState> = combine(
        repo.agents,
        container.providerRepository.groups
    ) { agents, groups ->
        AgentConfigState(agents, groups, tools)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AgentConfigState(tools = tools))

    fun newDraft(): AgentProfileEntity = AgentProfileEntity(
        id = UUID.randomUUID().toString(),
        name = "Agent Baru",
        emoji = "🤖",
        systemPrompt = "Kamu adalah asisten AI yang membantu, jujur, dan ringkas.",
        routerGroupId = state.value.groups.firstOrNull()?.id,
        enabledTools = tools.joinToString(",") { it.name },
        maxIterations = 6,
        temperature = 0.7f
    )

    fun save(profile: AgentProfileEntity) {
        viewModelScope.launch { repo.save(profile) }
    }

    fun delete(id: String) {
        viewModelScope.launch { repo.delete(id) }
    }

    fun setDefault(id: String) {
        viewModelScope.launch { repo.setDefault(id) }
    }

    fun duplicate(profile: AgentProfileEntity) {
        viewModelScope.launch {
            repo.save(
                profile.copy(
                    id = UUID.randomUUID().toString(),
                    name = profile.name + " (salinan)",
                    isDefault = false,
                    createdAt = System.currentTimeMillis()
                )
            )
        }
    }
}
