package com.ninedroid.app.domain.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Versi jawaban lama (seperti ‹ 1/2 › di Claude): saat jawaban dibuat ulang atau pesan diedit,
 * jawaban sebelumnya disimpan di sini, dikunci per posisi pesan pengguna dalam sesi.
 */
class AnswerVariants(context: Context) {
    data class Variant(val prompt: String, val content: String, val model: String?)

    private val prefs = context.getSharedPreferences("ninedroid_variants", Context.MODE_PRIVATE)

    fun key(sessionId: String, userPosition: Int) = "$sessionId#$userPosition"

    fun list(key: String): List<Variant> = runCatching {
        val arr = JSONArray(prefs.getString(key, "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Variant(o.optString("prompt"), o.optString("content"), o.optString("model").ifBlank { null })
        }
    }.getOrDefault(emptyList())

    fun add(key: String, v: Variant) {
        if (v.content.isBlank()) return
        val arr = JSONArray(prefs.getString(key, "[]"))
        arr.put(JSONObject().put("prompt", v.prompt.take(2000)).put("content", v.content.take(60_000)).put("model", v.model ?: ""))
        // Simpan maksimal 5 versi lama per pesan.
        while (arr.length() > 5) arr.remove(0)
        prefs.edit().putString(key, arr.toString()).apply()
    }

    fun clearSession(sessionId: String) {
        val e = prefs.edit()
        prefs.all.keys.filter { it.startsWith("$sessionId#") }.forEach { e.remove(it) }
        e.apply()
    }
}
