package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.llm.LlmJson
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * Daftar tugas milik satu run agent (seperti checklist Claude).
 * Disimpan di luar riwayat pesan sehingga tetap utuh saat konteks diringkas.
 */
class TodoState : AbstractCoroutineContextElement(TodoState) {
    companion object Key : CoroutineContext.Key<TodoState>

    data class Item(val text: String, val status: String)

    @Volatile
    var items: List<Item> = emptyList()

    fun render(): String = if (items.isEmpty()) "" else items.joinToString("\n") { i ->
        val box = when (i.status) {
            "done" -> "[x]"
            "in_progress" -> "[~]"
            else -> "[ ]"
        }
        "$box ${i.text}"
    }

    val openCount: Int get() = items.count { it.status != "done" }
}

class TodoTool : AgentTool {
    override val name = NAME
    override val displayName = "Daftar tugas"
    override val description =
        "Buat/perbarui daftar tugas untuk pekerjaan multi-langkah (≥3 langkah). Kirim SELURUH daftar setiap kali " +
            "(menggantikan yang lama). Status: pending, in_progress (hanya satu), done. Tandai done segera setelah selesai. " +
            "Daftar ini tetap diingat walau riwayat diringkas. Jangan dipakai untuk pertanyaan sederhana."
    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("todos") {
                put("type", "array")
                put("description", "Seluruh daftar tugas, berurutan")
                putJsonObject("items") {
                    put("type", "object")
                    putJsonObject("properties") {
                        putJsonObject("text") {
                            put("type", "string")
                            put("description", "Tugas, singkat & konkret")
                        }
                        putJsonObject("status") {
                            put("type", "string")
                            putJsonArray("enum") { add(JsonPrimitive("pending")); add(JsonPrimitive("in_progress")); add(JsonPrimitive("done")) }
                        }
                    }
                    putJsonArray("required") { add(JsonPrimitive("text")); add(JsonPrimitive("status")) }
                }
            }
        }
        putJsonArray("required") { add(JsonPrimitive("todos")) }
    }

    override suspend fun execute(args: JsonObject): String {
        val state = currentCoroutineContext()[TodoState] ?: return "Daftar tugas tidak tersedia di sini."
        var raw = args["todos"]
        if (raw is JsonPrimitive && raw.isString) {
            raw = runCatching { LlmJson.parseToJsonElement(raw.content) }.getOrNull() ?: raw
        }
        val items = when (raw) {
            is JsonArray -> raw.mapNotNull { el ->
                when (el) {
                    is JsonObject -> {
                        val text = (el["text"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                        val status = (el["status"] as? JsonPrimitive)?.contentOrNull?.lowercase()?.trim().orEmpty()
                        if (text.isEmpty()) null else TodoState.Item(text, normalize(status))
                    }
                    is JsonPrimitive -> el.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }?.let { TodoState.Item(it, "pending") }
                    else -> null
                }
            }
            is JsonPrimitive -> raw.content.lines().map { it.trim().removePrefix("-").trim() }
                .filter { it.isNotEmpty() }.map { TodoState.Item(it, "pending") }
            else -> emptyList()
        }.take(30)
        state.items = items
        val done = items.count { it.status == "done" }
        return "Daftar tugas ($done/${items.size} selesai):\n" + state.render()
    }

    private fun normalize(s: String): String = when {
        s.startsWith("done") || s == "completed" || s == "selesai" -> "done"
        s.startsWith("in") || s == "doing" || s == "progress" -> "in_progress"
        else -> "pending"
    }

    companion object {
        const val NAME = "update_todos"
    }
}
