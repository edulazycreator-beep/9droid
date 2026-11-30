package com.ninedroid.app.data.repository

import android.content.Context
import com.ninedroid.app.data.model.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val showRouteBadge: Boolean = true,
    val requestTimeoutSec: Int = 120,
    /** Batas atas global iterasi tool-calling untuk semua agent. */
    val maxAgentIterations: Int = 12,
    val lastAgentId: String? = null
)

class SettingsRepository(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences("ninedroid_settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    val current: AppSettings get() = _settings.value

    private fun load(): AppSettings = AppSettings(
        themeMode = runCatching { ThemeMode.valueOf(prefs.getString(K_THEME, ThemeMode.SYSTEM.name)!!) }
            .getOrDefault(ThemeMode.SYSTEM),
        dynamicColor = prefs.getBoolean(K_DYNAMIC, true),
        showRouteBadge = prefs.getBoolean(K_BADGE, true),
        requestTimeoutSec = prefs.getInt(K_TIMEOUT, 120),
        maxAgentIterations = prefs.getInt(K_MAX_ITER, 12),
        lastAgentId = prefs.getString(K_LAST_AGENT, null)
    )

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        prefs.edit()
            .putString(K_THEME, next.themeMode.name)
            .putBoolean(K_DYNAMIC, next.dynamicColor)
            .putBoolean(K_BADGE, next.showRouteBadge)
            .putInt(K_TIMEOUT, next.requestTimeoutSec)
            .putInt(K_MAX_ITER, next.maxAgentIterations)
            .putString(K_LAST_AGENT, next.lastAgentId)
            .apply()
        _settings.value = next
    }

    companion object {
        private const val K_THEME = "theme_mode"
        private const val K_DYNAMIC = "dynamic_color"
        private const val K_BADGE = "show_route_badge"
        private const val K_TIMEOUT = "request_timeout"
        private const val K_MAX_ITER = "max_agent_iterations"
        private const val K_LAST_AGENT = "last_agent"
    }
}
