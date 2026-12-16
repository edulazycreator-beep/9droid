package com.ninedroid.app.ui.screens.agents

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.CustomToolEntity
import com.ninedroid.app.data.local.entity.McpServerEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.repository.ToolJson
import com.ninedroid.app.data.repository.ToolParam
import com.ninedroid.app.data.repository.ToolsRepository
import com.ninedroid.app.di.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class ToolInfo(val name: String, val displayName: String, val description: String)

data class AgentConfigState(
    val agents: List<AgentProfileEntity> = emptyList(),
    val groups: List<RouterGroupEntity> = emptyList(),
    val tools: List<ToolInfo> = emptyList(),
    val customTools: List<CustomToolEntity> = emptyList(),
    val mcpServers: List<McpServerEntity> = emptyList(),
    val syncingServerId: String? = null,
    val message: String? = null
)

private data class AgentUi(val syncing: String? = null, val message: String? = null)

class AgentConfigViewModel(private val container: AppContainer) : ViewModel() {

    private val repo = container.agentRepository
    private val toolsRepo = container.toolsRepository
    // Tool yang otomatis tersedia untuk agent (checklist, ingatan, kanvas, dll.) tidak perlu dipilih manual.
    private val tools = container.toolRegistry.all
        .filterNot { it.name in AUTO_TOOLS }
        .map { ToolInfo(it.name, it.displayName, it.description) }
    private val ui = MutableStateFlow(AgentUi())

    val state: StateFlow<AgentConfigState> = combine(
        repo.agents,
        container.providerRepository.groups,
        toolsRepo.customTools,
        toolsRepo.mcpServers,
        ui
    ) { agents, groups, custom, mcp, u ->
        AgentConfigState(agents, groups, tools, custom, mcp, u.syncing, u.message)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AgentConfigState(tools = tools))

    fun consumeMessage() = ui.update { it.copy(message = null) }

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

    // ----------------------- Custom tools -----------------------

    fun saveCustomTool(
        id: String?,
        name: String,
        description: String,
        method: String,
        url: String,
        headers: String,
        body: String,
        params: List<ToolParam>
    ) {
        val clean = name.trim()
        if (!ToolsRepository.isValidToolName(clean)) {
            ui.update { it.copy(message = "Nama tool: huruf/angka/underscore, diawali huruf, dan bukan nama tool bawaan") }
            return
        }
        if (!url.trim().startsWith("http://") && !url.trim().startsWith("https://")) {
            ui.update { it.copy(message = "URL harus diawali http:// atau https://") }
            return
        }
        viewModelScope.launch {
            val existing = id?.let { tid -> toolsRepo.getCustomTools().firstOrNull { it.id == tid } }
            if (toolsRepo.getCustomTools().any { it.name == clean && it.id != id }) {
                ui.update { it.copy(message = "Nama tool '$clean' sudah dipakai") }
                return@launch
            }
            toolsRepo.saveCustomTool(
                CustomToolEntity(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    name = clean,
                    description = description.trim(),
                    method = method.uppercase(),
                    urlTemplate = url.trim(),
                    headersTemplate = headers,
                    bodyTemplate = body,
                    paramsJson = ToolJson.encodeParams(params.filter { it.name.isNotBlank() }),
                    enabled = existing?.enabled ?: true,
                    createdAt = existing?.createdAt ?: System.currentTimeMillis()
                )
            )
            // Ganti nama → perbarui referensi di profil agent.
            if (existing != null && existing.name != clean) {
                repo.getAll().filter { existing.name in it.toolList() }.forEach { a ->
                    repo.save(a.copy(enabledTools = a.toolList().map { t -> if (t == existing.name) clean else t }.joinToString(",")))
                }
            }
            ui.update { it.copy(message = "Tool '$clean' disimpan") }
        }
    }

    fun deleteCustomTool(tool: CustomToolEntity) {
        viewModelScope.launch {
            toolsRepo.deleteCustomTool(tool.id)
            repo.getAll().filter { tool.name in it.toolList() }.forEach { a ->
                repo.save(a.copy(enabledTools = a.toolList().filterNot { it == tool.name }.joinToString(",")))
            }
        }
    }

    // ----------------------- MCP -----------------------

    fun saveMcpServer(id: String?, name: String, url: String, headers: String) {
        if (!url.trim().startsWith("http://") && !url.trim().startsWith("https://")) {
            ui.update { it.copy(message = "URL server MCP harus http(s)") }
            return
        }
        viewModelScope.launch {
            val existing = id?.let { toolsRepo.getMcpServer(it) }
            val server = McpServerEntity(
                id = existing?.id ?: UUID.randomUUID().toString(),
                name = name.trim().ifBlank { "MCP" },
                url = url.trim(),
                headers = headers,
                enabled = existing?.enabled ?: true,
                toolsJson = existing?.toolsJson ?: "[]",
                lastSyncAt = existing?.lastSyncAt ?: 0L,
                lastError = existing?.lastError,
                createdAt = existing?.createdAt ?: System.currentTimeMillis()
            )
            toolsRepo.saveMcpServer(server)
            container.mcpClient.reset(server.id)
            sync(server)
        }
    }

    fun hasOAuth(id: String): Boolean = container.mcpOAuth.hasToken(id)

    fun manualClient(id: String): com.ninedroid.app.domain.agent.mcp.McpOAuth.ManualClient? = container.mcpOAuth.manualClient(id)

    fun redirectOptions(cb: (List<String>) -> Unit) {
        viewModelScope.launch { cb(container.mcpOAuth.redirectOptions()) }
    }

    /** Client OAuth sendiri (mis. app Canva di Developer Portal) disimpan terenkripsi, lalu login. */
    private var nextManual: com.ninedroid.app.domain.agent.mcp.McpOAuth.ManualClient? = null
    private var nextManualSet = false

    fun prepareManualClient(c: com.ninedroid.app.domain.agent.mcp.McpOAuth.ManualClient?) {
        nextManual = c
        nextManualSet = true
    }

    /** Simpan server (tanpa sinkron) lalu mulai login OAuth; [onUrl] membuka browser. */
    fun loginMcpOAuth(id: String?, name: String, url: String, headers: String, onUrl: (String) -> Unit) {
        if (!url.trim().startsWith("https://") && !url.trim().startsWith("http://")) {
            ui.update { it.copy(message = "URL server MCP harus http(s)") }
            return
        }
        viewModelScope.launch {
            val existing = id?.let { toolsRepo.getMcpServer(it) }
            val server = (existing ?: McpServerEntity(
                id = UUID.randomUUID().toString(),
                name = name.trim().ifBlank { "MCP" },
                url = url.trim(),
                headers = headers
            )).copy(name = name.trim().ifBlank { "MCP" }, url = url.trim(), headers = headers)
            toolsRepo.saveMcpServer(server)
            container.mcpClient.reset(server.id)
            if (nextManualSet) {
                container.mcpOAuth.setManualClient(server.id, nextManual)
                nextManualSet = false
                nextManual = null
            }
            ui.update { it.copy(syncing = server.id, message = "Menyiapkan login ${server.name}…") }
            try {
                val authUrl = container.mcpOAuth.begin(server)
                onUrl(authUrl)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ui.update { it.copy(message = "Login OAuth gagal: ${e.message}") }
            } finally {
                ui.update { it.copy(syncing = null) }
            }
        }
    }

    fun logoutMcpOAuth(id: String) {
        container.mcpOAuth.logout(id)
        container.mcpClient.reset(id)
        ui.update { it.copy(message = "Logout OAuth berhasil") }
    }

    fun syncMcp(id: String) {
        viewModelScope.launch {
            toolsRepo.getMcpServer(id)?.let {
                container.mcpClient.reset(id)
                sync(it)
            }
        }
    }

    private suspend fun sync(server: McpServerEntity) {
        ui.update { it.copy(syncing = server.id) }
        try {
            val list = container.mcpClient.listTools(server)
            toolsRepo.updateMcpSync(server.id, list, null)
            ui.update { it.copy(message = "${server.name}: ${list.size} tool tersedia") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.message ?: e.javaClass.simpleName
            toolsRepo.updateMcpSync(server.id, ToolJson.decodeMcpTools(server.toolsJson), msg)
            ui.update { it.copy(message = "Gagal terhubung ke ${server.name}: $msg") }
        } finally {
            ui.update { it.copy(syncing = null) }
        }
    }

    fun toggleMcp(server: McpServerEntity) {
        viewModelScope.launch { toolsRepo.saveMcpServer(server.copy(enabled = !server.enabled)) }
    }

    fun deleteMcp(server: McpServerEntity) {
        viewModelScope.launch {
            toolsRepo.deleteMcpServer(server.id)
            val token = ToolsRepository.mcpToken(server.id)
            repo.getAll().filter { token in it.toolList() }.forEach { a ->
                repo.save(a.copy(enabledTools = a.toolList().filterNot { it == token }.joinToString(",")))
            }
        }
    }
}

private val AUTO_TOOLS = setOf("update_todos", "ask_user", "memory", "search_past_chats", "canvas", "load_skill")
