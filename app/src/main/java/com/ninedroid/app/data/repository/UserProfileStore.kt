package com.ninedroid.app.data.repository

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Profil pengguna otomatis (ala pemodelan pengguna di Hermes): ringkasan singkat cara kerja, proyek, dan
 * preferensi pengguna yang disusun dari chat-chat terbaru. Dipakai di prompt agent; bisa dilihat, diubah,
 * dimatikan, atau dihapus pengguna.
 */
class UserProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("ninedroid_user_profile", Context.MODE_PRIVATE)
    private val _text = MutableStateFlow(prefs.getString("text", "").orEmpty())
    val text: StateFlow<String> = _text.asStateFlow()
    private val _enabled = MutableStateFlow(prefs.getBoolean("enabled", true))
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    val updatedAt: Long get() = prefs.getLong("updated", 0L)
    /** Jumlah pesan pengguna (lintas chat) saat profil terakhir diperbarui. */
    val seenCount: Int get() = prefs.getInt("seen", 0)

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean("enabled", on).apply()
        _enabled.value = on
    }

    fun set(text: String, seen: Int = seenCount, auto: Boolean = false) {
        val t = text.trim().take(MAX_CHARS)
        prefs.edit().putString("text", t).putInt("seen", seen).putLong("updated", if (auto) System.currentTimeMillis() else updatedAt.coerceAtLeast(1))
            .apply()
        _text.value = t
    }

    fun clear() {
        prefs.edit().remove("text").putLong("updated", System.currentTimeMillis()).apply()
        _text.value = ""
    }

    /** Teks untuk prompt agent (kosong bila mati / belum ada). */
    fun promptText(): String = if (_enabled.value) _text.value else ""

    companion object {
        const val MAX_CHARS = 1500
    }
}
