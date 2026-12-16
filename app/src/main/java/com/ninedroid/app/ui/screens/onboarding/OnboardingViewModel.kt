package com.ninedroid.app.ui.screens.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.di.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.ninedroid.app.core.text.Clean
import com.ninedroid.app.data.local.entity.McpServerEntity
import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.system.SharedInbox
import com.ninedroid.app.ui.screens.chat.StartGoal
import java.util.UUID

data class OnboardingState(
    val step: Int = 0,
    val type: ProviderType = ProviderType.OPENAI,
    val secret: String = "",
    val customUrl: String = "",
    val customModel: String = "",
    val testing: Boolean = false,
    val testOk: Boolean? = null,
    val testMessage: String? = null,
    val githubToken: String = "",
    val githubBusy: Boolean = false,
    val githubMessage: String? = null
)

class OnboardingViewModel(private val container: AppContainer) : ViewModel() {

    private val _state = MutableStateFlow(OnboardingState())
    val state: StateFlow<OnboardingState> = _state.asStateFlow()

    init {
        // Sudah punya API key (mis. "Ulangi panduan awal"): mulai dari langkah "Atur cara kerja".
        viewModelScope.launch {
            if (container.providerRepository.getKeys().isNotEmpty()) _state.update { it.copy(step = 1) }
        }
    }

    fun selectType(type: ProviderType) = _state.update { it.copy(type = type, testOk = null, testMessage = null) }
    fun setSecret(v: String) = _state.update { it.copy(secret = v, testOk = null, testMessage = null) }
    fun setCustomUrl(v: String) = _state.update { it.copy(customUrl = v) }
    fun setCustomModel(v: String) = _state.update { it.copy(customModel = v) }
    fun goTo(step: Int) = _state.update { it.copy(step = step.coerceIn(0, 2)) }

    /** Simpan provider + key, lalu uji koneksi. Lanjut ke langkah akhir bila berhasil. */
    fun saveAndTest() {
        val s = _state.value
        if (s.secret.isBlank() || s.testing) return
        viewModelScope.launch {
            _state.update { it.copy(testing = true, testOk = null, testMessage = null) }
            try {
                val repo = container.providerRepository
                val providerId = repo.saveProvider(
                    id = null,
                    name = s.type.displayName,
                    type = s.type,
                    baseUrl = if (s.type == ProviderType.CUSTOM) s.customUrl else s.type.defaultBaseUrl,
                    defaultModel = if (s.type == ProviderType.CUSTOM) s.customModel else s.type.defaultModel,
                    headers = emptyMap()
                )
                val keyId = repo.addKey(providerId, "utama", s.secret, null, 0)
                val key = repo.getKeys().first { it.id == keyId }
                val result = container.routerEngine.testKey(key)
                // Hindari provider ganda saat pengguna mencoba ulang dengan key lain.
                if (!result.ok) repo.deleteProvider(providerId)
                _state.update {
                    it.copy(
                        testing = false,
                        testOk = result.ok,
                        testMessage = if (result.ok) "Terhubung dalam ${result.latencyMs} ms" else result.message,
                        step = if (result.ok) 1 else it.step
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(testing = false, testOk = false, testMessage = e.message ?: "Gagal menyimpan") }
            }
        }
    }

    fun setGitHubToken(v: String) = _state.update { it.copy(githubToken = v, githubMessage = null) }

    /** Simpan server MCP GitHub dengan token, verifikasi akun, sinkronkan tool. */
    fun connectGitHub() {
        val token = Clean.secret(_state.value.githubToken)
        if (token.isBlank() || _state.value.githubBusy) return
        viewModelScope.launch {
            _state.update { it.copy(githubBusy = true, githubMessage = null) }
            try {
                val existing = container.toolsRepository.getMcpServers().firstOrNull { GitHubApi.isGitHubServer(it) }
                val server = (existing ?: McpServerEntity(
                    id = UUID.randomUUID().toString(),
                    name = "GitHub",
                    url = "https://api.githubcopilot.com/mcp/",
                    headers = ""
                )).copy(headers = "Authorization: Bearer $token", enabled = true)
                container.toolsRepository.saveMcpServer(server)
                val login = container.gitHubApi.login(token)
                runCatching {
                    container.mcpClient.reset(server.id)
                    val tools = container.mcpClient.listTools(server)
                    container.toolsRepository.updateMcpSync(server.id, tools, null)
                }
                _state.update { it.copy(githubBusy = false, githubMessage = "Terhubung sebagai @$login") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(githubBusy = false, githubMessage = e.message ?: "Gagal terhubung") }
            }
        }
    }

    fun finish() = container.settingsRepository.update { it.copy(onboardingDone = true) }

    /** Selesai onboarding lalu buka chat dengan tujuan pertama. */
    fun finishWithGoal(goal: StartGoal) {
        finish()
        container.sharedInbox.post(SharedInbox.Payload(text = goal.prompt, newChat = true, agentName = goal.agentName))
    }
}
