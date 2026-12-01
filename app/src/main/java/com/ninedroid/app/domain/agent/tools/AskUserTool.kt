package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.llm.LlmJson
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Pertanyaan pilihan dari agent ke pengguna. */
data class UserQuestion(val question: String, val options: List<String>, val multiple: Boolean)

interface UserAsker {
    /** null = pengguna tidak menjawab / dibatalkan. */
    suspend fun ask(q: UserQuestion): String?
}

/** Tersedia hanya bila ada layar chat yang bisa menampilkan pertanyaan. */
class UserAskScope(val asker: UserAsker) : AbstractCoroutineContextElement(UserAskScope) {
    companion object Key : CoroutineContext.Key<UserAskScope>
}

class AskUserTool : AgentTool {
    override val name = NAME
    override val displayName = "Tanya pengguna"
    override val description =
        "Tanyakan SATU hal penting ke pengguna dengan 2-4 pilihan jawaban (pengguna juga bisa mengetik jawaban sendiri). " +
            "Pakai sebelum pekerjaan besar/mahal yang ambigu (mis. jenis aplikasi, gaya desain, cakupan) — bukan untuk hal " +
            "yang bisa kamu putuskan sendiri dengan wajar. Maksimal 2 kali per tugas."
    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("question") {
                put("type", "string")
                put("description", "Pertanyaan singkat & jelas")
            }
            putJsonObject("options") {
                put("type", "array")
                put("description", "2-4 pilihan jawaban singkat; taruh rekomendasimu di urutan pertama")
                putJsonObject("items") { put("type", "string") }
            }
            putJsonObject("multiple") {
                put("type", "boolean")
                put("description", "true = boleh pilih lebih dari satu")
            }
        }
        putJsonArray("required") { add(JsonPrimitive("question")); add(JsonPrimitive("options")) }
    }

    override suspend fun execute(args: JsonObject): String {
        val asker = currentCoroutineContext()[UserAskScope]?.asker
            ?: return "Tidak bisa bertanya sekarang. Ambil asumsi paling masuk akal, sebutkan asumsinya, lalu lanjutkan."
        val question = args.string("question") ?: throw IllegalArgumentException("question wajib")
        var raw = args["options"]
        if (raw is JsonPrimitive && raw.isString) raw = runCatching { LlmJson.parseToJsonElement(raw.content) }.getOrNull() ?: raw
        val options = when (raw) {
            is JsonArray -> raw.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } }
            is JsonPrimitive -> raw.content.split('\n', ';', '|').map { it.trim() }.filter { it.isNotEmpty() }
            else -> emptyList()
        }.take(6)
        val multiple = (args["multiple"] as? JsonPrimitive)?.booleanOrNull == true
        val answer = asker.ask(UserQuestion(question, options, multiple))
            ?: return "Pengguna tidak menjawab. Ambil asumsi paling masuk akal, sebutkan asumsinya, lalu lanjutkan."
        return "Jawaban pengguna: $answer"
    }

    companion object {
        const val NAME = "ask_user"
    }
}
