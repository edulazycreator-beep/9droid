package com.ninedroid.app.data.repository

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.util.UUID

/** Ingatan jangka panjang lintas chat (fakta & preferensi pengguna). */
class MemoryStore(context: Context) {

    @Serializable
    data class Item(val id: String, val text: String, val createdAt: Long = System.currentTimeMillis())

    private val prefs = context.getSharedPreferences("ninedroid_memory", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(Item.serializer())
    private val _items = MutableStateFlow(load())
    val items: StateFlow<List<Item>> = _items.asStateFlow()

    private fun load(): List<Item> =
        runCatching { json.decodeFromString(serializer, prefs.getString(KEY, "[]") ?: "[]") }.getOrDefault(emptyList())

    private fun persist(list: List<Item>) {
        prefs.edit().putString(KEY, json.encodeToString(serializer, list)).apply()
        _items.value = list
    }

    fun all(): List<Item> = _items.value

    @Synchronized
    fun add(text: String): Item {
        val clean = text.trim().take(400)
        require(clean.isNotEmpty()) { "Teks kosong" }
        all().firstOrNull { it.text.equals(clean, true) }?.let { return it }
        val item = Item(UUID.randomUUID().toString().take(8), clean)
        persist((all() + item).takeLast(MAX_ITEMS))
        return item
    }

    @Synchronized
    fun update(id: String, text: String): Boolean {
        if (all().none { it.id == id }) return false
        persist(all().map { if (it.id == id) it.copy(text = text.trim().take(400)) else it })
        return true
    }

    @Synchronized
    fun remove(id: String): Boolean {
        val next = all().filterNot { it.id == id }
        if (next.size == all().size) return false
        persist(next)
        return true
    }

    fun clear() = persist(emptyList())

    /** Blok untuk system prompt (dibatasi agar hemat token). */
    fun promptBlock(maxChars: Int = 3_000): String {
        val list = all()
        if (list.isEmpty()) return ""
        val sb = StringBuilder()
        for (i in list.asReversed()) {
            val line = "- [${i.id}] ${i.text}\n"
            if (sb.length + line.length > maxChars) break
            sb.insert(0, line)
        }
        return sb.toString().trimEnd()
    }

    companion object {
        private const val KEY = "items"
        private const val MAX_ITEMS = 150
    }
}
