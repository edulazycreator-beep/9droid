package com.ninedroid.app.domain.router

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Provider + model yang dipilih pengguna untuk satu chat. Dikirim ke router sebagai id grup semu ("pick:…"). */
data class ModelPick(val providerId: String, val model: String) {
    val groupId: String get() = "$PREFIX$providerId|$model"
    /** "deepseek/deepseek-chat:free" → "deepseek-chat:free". */
    val shortName: String get() = model.substringAfterLast('/')

    companion object {
        private const val PREFIX = "pick:"
        fun parse(groupId: String?): ModelPick? {
            val body = groupId?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX) ?: return null
            val provider = body.substringBefore('|', "")
            val model = body.substringAfter('|', "")
            return if (provider.isEmpty() || model.isEmpty()) null else ModelPick(provider, model)
        }
    }
}

/** Menyimpan pilihan model per chat. Chat tanpa pilihan memakai model agent seperti biasa ("Otomatis"). */
class ModelPicks(context: Context) {
    private val prefs = context.getSharedPreferences("ninedroid_model_picks", Context.MODE_PRIVATE)

    private val _picks = MutableStateFlow(
        prefs.all.filterKeys { it.startsWith("s_") }.mapNotNull { (k, v) -> ModelPick.parse(v as? String)?.let { k.drop(2) to it } }.toMap()
    )
    val picks: StateFlow<Map<String, ModelPick>> = _picks.asStateFlow()

    private val _recent = MutableStateFlow(
        prefs.getString("recent", "").orEmpty().lines().mapNotNull { ModelPick.parse(it) }
    )
    val recent: StateFlow<List<ModelPick>> = _recent.asStateFlow()

    fun get(sessionId: String?): ModelPick? = _picks.value[sessionId ?: NEW]

    /** [sessionId] null = chat baru yang belum punya pesan. [pick] null = kembali ke Otomatis. */
    @Synchronized
    fun set(sessionId: String?, pick: ModelPick?) {
        val id = sessionId ?: NEW
        _picks.value = if (pick == null) _picks.value - id else _picks.value + (id to pick)
        val edit = prefs.edit()
        if (id != NEW) { if (pick == null) edit.remove("s_$id") else edit.putString("s_$id", pick.groupId) }
        if (pick != null) {
            _recent.value = (listOf(pick) + _recent.value.filter { it != pick }).take(5)
            edit.putString("recent", _recent.value.joinToString("\n") { it.groupId })
        }
        edit.apply()
    }

    /** Pesan pertama terkirim: pilihan "chat baru" menjadi milik chat itu. */
    fun adopt(sessionId: String) {
        val pick = get(null) ?: return
        set(sessionId, pick)
        set(null, null)
    }

    companion object { const val NEW = "" }
}
