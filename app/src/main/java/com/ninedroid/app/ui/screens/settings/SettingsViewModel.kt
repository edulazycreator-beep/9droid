package com.ninedroid.app.ui.screens.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ninedroid.app.data.model.ThemeMode
import com.ninedroid.app.data.repository.AppSettings
import com.ninedroid.app.di.AppContainer
import com.ninedroid.app.system.BackupScheduler
import com.ninedroid.app.system.HealthScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsViewModel(private val container: AppContainer) : ViewModel() {

    val settings: StateFlow<AppSettings> = container.settingsRepository.settings

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun setTheme(mode: ThemeMode) = container.settingsRepository.update { it.copy(themeMode = mode) }

    fun setDynamicColor(enabled: Boolean) = container.settingsRepository.update { it.copy(dynamicColor = enabled) }

    fun setShowBadge(enabled: Boolean) = container.settingsRepository.update { it.copy(showRouteBadge = enabled) }

    fun setMaxIterations(n: Int) = container.settingsRepository.update { it.copy(maxAgentIterations = n.coerceIn(1, 50)) }

    fun clearAllowedScopes() = container.settingsRepository.update { it.copy(allowedScopes = emptySet()) }

    fun setToolOutputK(k: Int) = container.settingsRepository.update { it.copy(toolOutputK = k.coerceIn(8, 128)) }

    fun setHealthInterval(min: Int) {
        container.settingsRepository.update { it.copy(healthIntervalMin = min) }
        HealthScheduler.apply(container.appContext, min)
    }

    fun setNotifyKeyErrors(enabled: Boolean) = container.settingsRepository.update { it.copy(notifyKeyErrors = enabled) }

    fun setTtsAutoRead(enabled: Boolean) = container.settingsRepository.update { it.copy(ttsAutoRead = enabled) }

    fun replayOnboarding() = container.settingsRepository.update { it.copy(onboardingDone = false, introSeen = false) }

    fun setTimeout(sec: Int) = container.settingsRepository.update { it.copy(requestTimeoutSec = sec.coerceIn(15, 600)) }

    fun setCrossProviderFallback(enabled: Boolean) =
        container.settingsRepository.update { it.copy(crossProviderFallback = enabled) }

    fun setBackupRepo(name: String) = container.settingsRepository.update { it.copy(backupRepo = name.trim()) }

    fun setAutoBackup(enabled: Boolean) {
        container.settingsRepository.update { it.copy(autoBackup = enabled) }
        BackupScheduler.apply(container.appContext, enabled)
    }

    fun backupToGitHub() {
        viewModelScope.launch {
            _busy.value = true
            try {
                _message.value = container.gitHubBackup.backup()
            } catch (e: Exception) {
                _message.value = "Backup gagal: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    fun restoreFromGitHub() {
        viewModelScope.launch {
            _busy.value = true
            try {
                val r = container.gitHubBackup.restore()
                _message.value = buildString {
                    append("Dipulihkan: ${r.providers} provider, ${r.groups} group, ${r.agents} agent, ")
                    append("${r.customTools} tool kustom, ${r.mcpServers} server MCP.")
                    if (r.keysWithoutSecret > 0) append(" ${r.keysWithoutSecret} key perlu diisi ulang di tab Keys.")
                }
            } catch (e: Exception) {
                _message.value = "Pemulihan gagal: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    fun exportTo(uri: Uri, includeSecrets: Boolean) {
        viewModelScope.launch {
            _busy.value = true
            try {
                val json = container.configTransferRepository.export(includeSecrets)
                withContext(Dispatchers.IO) {
                    container.appContext.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: error("Tidak bisa membuka file tujuan")
                }
                _message.value = if (includeSecrets)
                    "Konfigurasi diekspor (TERMASUK API key — simpan file dengan aman)"
                else "Konfigurasi diekspor tanpa API key"
            } catch (e: Exception) {
                _message.value = "Ekspor gagal: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    fun importFrom(uri: Uri) {
        viewModelScope.launch {
            _busy.value = true
            try {
                val raw = withContext(Dispatchers.IO) {
                    container.appContext.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                        ?: error("Tidak bisa membaca file")
                }
                val r = container.configTransferRepository.import(raw)
                _message.value = buildString {
                    append("Impor selesai: ${r.providers} provider, ${r.keys} key, ${r.groups} group, ${r.agents} agent.")
                    if (r.keysWithoutSecret > 0) append(" ${r.keysWithoutSecret} key tanpa secret dinonaktifkan — isi ulang di tab Keys.")
                }
            } catch (e: Exception) {
                _message.value = "Impor gagal: ${e.message}"
            } finally {
                _busy.value = false
            }
        }
    }

    fun clearChats() {
        viewModelScope.launch {
            container.chatRepository.clearAll()
            _message.value = "Seluruh riwayat chat dihapus"
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            container.routingLogRepository.clear()
            _message.value = "Log routing dihapus"
        }
    }
}
