package com.ninedroid.app.ui.screens.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.ChatSessionEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.di.AppContainer
import com.ninedroid.app.domain.agent.AgentListener
import com.ninedroid.app.domain.agent.AgentStep
import com.ninedroid.app.domain.agent.AgentSteps
import com.ninedroid.app.domain.router.RouteInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class StreamingState(
    val active: Boolean = false,
    val text: String = "",
    val reasoning: String = "",
    val steps: List<AgentStep> = emptyList(),
    val route: RouteInfo? = null,
    val iteration: Int = 0
)

private data class LocalState(
    val sessionId: String? = null,
    val selectedAgentId: String? = null,
    val streaming: StreamingState = StreamingState(),
    val error: String? = null
)

data class ChatUiState(
    val sessions: List<ChatSessionEntity> = emptyList(),
    val currentSession: ChatSessionEntity? = null,
    val messages: List<MessageEntity> = emptyList(),
    val agents: List<AgentProfileEntity> = emptyList(),
    val selectedAgent: AgentProfileEntity? = null,
    val streaming: StreamingState = StreamingState(),
    val error: String? = null,
    val showRouteBadge: Boolean = true,
    val hasKeys: Boolean = true,
    val routerGroupName: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(private val container: AppContainer) : ViewModel() {

    private val chatRepo = container.chatRepository
    private val agentRepo = container.agentRepository
    private val local = MutableStateFlow(LocalState(selectedAgentId = container.settingsRepository.current.lastAgentId))
    private var job: Job? = null

    private val messagesFlow = local
        .map { it.sessionId }
        .distinctUntilChanged()
        .flatMapLatest { id -> id?.let { chatRepo.messages(it) } ?: flowOf(emptyList()) }

    val state: StateFlow<ChatUiState> = combine(
        chatRepo.sessions,
        messagesFlow,
        agentRepo.agents,
        local,
        combine(
            container.settingsRepository.settings,
            container.providerRepository.keys,
            container.providerRepository.groups
        ) { s, k, g -> Triple(s, k.isNotEmpty(), g) }
    ) { sessions, messages, agents, st, extra ->
        val selected = agents.firstOrNull { it.id == st.selectedAgentId }
            ?: agents.firstOrNull { it.isDefault }
            ?: agents.firstOrNull()
        ChatUiState(
            sessions = sessions,
            currentSession = sessions.firstOrNull { it.id == st.sessionId },
            messages = messages,
            agents = agents,
            selectedAgent = selected,
            streaming = st.streaming,
            error = st.error,
            showRouteBadge = extra.first.showRouteBadge,
            hasKeys = extra.second,
            routerGroupName = selected?.routerGroupId?.let { gid -> extra.third.firstOrNull { it.id == gid }?.name }
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatUiState())

    fun openSession(id: String?) {
        if (local.value.streaming.active) return
        viewModelScope.launch {
            val session = id?.let { chatRepo.getSession(it) }
            local.update {
                it.copy(
                    sessionId = session?.id,
                    selectedAgentId = session?.agentProfileId ?: it.selectedAgentId,
                    error = null
                )
            }
        }
    }

    fun newChat() = openSession(null)

    fun selectAgent(agentId: String) {
        local.update { it.copy(selectedAgentId = agentId) }
        container.settingsRepository.update { it.copy(lastAgentId = agentId) }
        val sessionId = local.value.sessionId ?: return
        viewModelScope.launch {
            chatRepo.getSession(sessionId)?.let { chatRepo.updateSession(it.copy(agentProfileId = agentId)) }
        }
    }

    fun deleteSession(id: String) {
        viewModelScope.launch {
            chatRepo.deleteSession(id)
            if (local.value.sessionId == id) local.update { it.copy(sessionId = null) }
        }
    }

    fun renameSession(id: String, title: String) {
        viewModelScope.launch {
            chatRepo.getSession(id)?.let { chatRepo.updateSession(it.copy(title = title.take(60))) }
        }
    }

    fun dismissError() = local.update { it.copy(error = null) }

    fun stop() {
        job?.cancel()
    }

    fun send(text: String) {
        val input = text.trim()
        if (input.isEmpty() || local.value.streaming.active) return
        job = viewModelScope.launch {
            val agent = state.value.selectedAgent ?: agentRepo.getDefault()
            if (agent == null) {
                local.update { it.copy(error = "Belum ada profil agent. Buat di tab Agents.") }
                return@launch
            }
            val session = local.value.sessionId?.let { chatRepo.getSession(it) }
                ?: chatRepo.createSession(input.lineSequence().first().take(48), agent.id).also { s ->
                    local.update { it.copy(sessionId = s.id) }
                }
            val history = chatRepo.getMessages(session.id)
            chatRepo.saveMessage(
                MessageEntity(
                    id = chatRepo.newId(),
                    sessionId = session.id,
                    role = MessageRole.USER,
                    content = input
                )
            )
            runAgent(session.id, agent, history, input)
        }
    }

    /** Ulangi jawaban terakhir (menghapus balasan error/terakhir). */
    fun retryLast() {
        if (local.value.streaming.active) return
        val sessionId = local.value.sessionId ?: return
        job = viewModelScope.launch {
            val all = chatRepo.getMessages(sessionId)
            val lastUserIdx = all.indexOfLast { it.role == MessageRole.USER }
            if (lastUserIdx < 0) return@launch
            all.drop(lastUserIdx + 1).forEach { chatRepo.deleteMessage(it.id) }
            val agent = state.value.selectedAgent ?: agentRepo.getDefault() ?: return@launch
            runAgent(sessionId, agent, all.take(lastUserIdx), all[lastUserIdx].content)
        }
    }

    fun deleteMessage(id: String) {
        viewModelScope.launch { chatRepo.deleteMessage(id) }
    }

    private suspend fun runAgent(
        sessionId: String,
        agent: AgentProfileEntity,
        history: List<MessageEntity>,
        input: String
    ) {
        local.update { it.copy(streaming = StreamingState(active = true), error = null) }
        val listener = object : AgentListener {
            override fun onRoute(route: RouteInfo) =
                local.update { it.copy(streaming = it.streaming.copy(route = route)) }

            override fun onTextDelta(fullText: String) =
                local.update { it.copy(streaming = it.streaming.copy(text = fullText)) }

            override fun onReasoningDelta(fullReasoning: String) =
                local.update { it.copy(streaming = it.streaming.copy(reasoning = fullReasoning)) }

            override fun onStepsChanged(steps: List<AgentStep>) =
                local.update { it.copy(streaming = it.streaming.copy(steps = steps)) }

            override fun onIterationStart(iteration: Int) =
                local.update { it.copy(streaming = it.streaming.copy(iteration = iteration)) }
        }
        try {
            val result = container.agentOrchestrator.run(agent, history, input, listener)
            chatRepo.saveMessage(
                MessageEntity(
                    id = chatRepo.newId(),
                    sessionId = sessionId,
                    role = MessageRole.ASSISTANT,
                    content = result.text.ifBlank { "_(Model tidak mengembalikan teks)_" },
                    stepsJson = AgentSteps.encode(result.steps),
                    providerName = result.route?.providerName,
                    keyAlias = result.route?.keyAlias,
                    model = result.route?.model,
                    promptTokens = result.promptTokens,
                    completionTokens = result.completionTokens
                )
            )
        } catch (e: CancellationException) {
            val snapshot = local.value.streaming
            withContext(NonCancellable) {
                chatRepo.saveMessage(
                    MessageEntity(
                        id = chatRepo.newId(),
                        sessionId = sessionId,
                        role = MessageRole.ASSISTANT,
                        content = (snapshot.text.trim() + "\n\n_⏹ Dihentikan oleh pengguna._").trim(),
                        stepsJson = AgentSteps.encode(snapshot.steps),
                        providerName = snapshot.route?.providerName,
                        keyAlias = snapshot.route?.keyAlias,
                        model = snapshot.route?.model
                    )
                )
            }
            throw e
        } catch (e: Exception) {
            val snapshot = local.value.streaming
            chatRepo.saveMessage(
                MessageEntity(
                    id = chatRepo.newId(),
                    sessionId = sessionId,
                    role = MessageRole.ASSISTANT,
                    content = e.message ?: e.javaClass.simpleName,
                    stepsJson = AgentSteps.encode(snapshot.steps),
                    providerName = snapshot.route?.providerName,
                    keyAlias = snapshot.route?.keyAlias,
                    model = snapshot.route?.model,
                    isError = true
                )
            )
        } finally {
            local.update { it.copy(streaming = StreamingState()) }
        }
    }
}
