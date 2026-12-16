package com.ninedroid.app.data.repository

import android.content.Context
import android.content.SharedPreferences

/**
 * Statistik hemat per chat: token prompt yang dibaca dari cache penyedia (lebih murah & cepat).
 * Disimpan ringan di SharedPreferences (tanpa migrasi database).
 */
object UsageStats {
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        prefs = context.getSharedPreferences("usage_stats", Context.MODE_PRIVATE)
    }

    fun addCached(sessionId: String, tokens: Int) {
        if (tokens <= 0) return
        val p = prefs ?: return
        p.edit().putLong("cached_$sessionId", p.getLong("cached_$sessionId", 0) + tokens).apply()
    }

    fun cached(sessionId: String): Long = prefs?.getLong("cached_$sessionId", 0) ?: 0

    fun clear(sessionId: String) {
        prefs?.edit()?.remove("cached_$sessionId")?.apply()
    }
}
