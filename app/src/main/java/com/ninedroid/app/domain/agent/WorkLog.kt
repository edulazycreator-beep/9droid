package com.ninedroid.app.domain.agent

import com.ninedroid.app.data.local.entity.MessageEntity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Catatan singkat langkah jawaban sebelumnya, supaya agent melanjutkan dan tidak mengulang dari awal. */
object WorkLog {

    private const val NO_ANSWER = "Model tidak memberi jawaban akhir"
    private val KEYS = listOf("command", "path", "repo", "query", "url", "title", "id", "action")

    fun unfinished(m: MessageEntity) = m.isError || NO_ANSWER in m.content || ITERATION_LIMIT_MARKER in m.content

    /** null bila jawaban itu tidak memakai tool secara berarti. */
    fun note(m: MessageEntity): String? {
        val tools = AgentSteps.decode(m.stepsJson).filter { it.type == StepType.TOOL_CALL && it.title != "update_todos" && it.title != "ask_user" }
        if (tools.isEmpty() || (tools.size < 2 && !unfinished(m))) return null
        val rows = tools.takeLast(12).joinToString("\n") { s ->
            val args = runCatching { com.ninedroid.app.domain.llm.LlmJson.parseToJsonElement(s.input) as? JsonObject }.getOrNull()
            val what = KEYS.mapNotNull { k -> (args?.get(k) as? JsonPrimitive)?.contentOrNull?.replace(Regex("\\s+"), " ")?.take(70) }.take(2).joinToString(", ")
            val out = s.output.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(140).orEmpty()
            "- " + (if (s.status == StepStatus.ERROR) "GAGAL " else "") + s.title + (if (what.isEmpty()) "" else "($what)") + " → " + out
        }
        return "\n\n[Catatan sistem — langkah yang sudah dijalankan pada jawaban sebelumnya" +
            (if (unfinished(m)) ", yang berhenti sebelum selesai" else "") + ". Lanjutkan dari sini, jangan mengulang yang berhasil:]\n" + rows
    }
}
