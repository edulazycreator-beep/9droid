package com.ninedroid.app.domain.voice

import com.ninedroid.app.core.security.KeyVault
import com.ninedroid.app.domain.llm.LlmJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Error dari ElevenLabs; [status] mis. "quota_exceeded", "missing_permissions", "invalid_api_key". */
class ElevenLabsException(val code: Int, val status: String?, message: String) : IOException(message) {
    /** Kredit habis / key tidak berlaku: percuma dicoba lagi di panggilan yang sama. */
    val fatal: Boolean get() = code == 401 || code == 402 || status == "quota_exceeded"
}

/**
 * Klien REST ElevenLabs memakai API key milik pengguna (disimpan terenkripsi di KeyVault).
 * Dipakai untuk suara panggilan & bacakan jawaban, pengenal suara (Scribe), kloning suara, dan tool agent.
 */
class ElevenLabs(baseClient: OkHttpClient, private val vault: KeyVault) {

    data class Voice(val id: String, val name: String, val category: String, val labels: String, val previewUrl: String?)
    data class Usage(val tier: String, val used: Long, val limit: Long, val resetUnix: Long)

    private val http = baseClient.newBuilder()
        .readTimeout(240, TimeUnit.SECONDS)
        .callTimeout(420, TimeUnit.SECONDS)
        .build()

    fun key(): String? = vault.get(KEY)?.takeIf { it.isNotBlank() }
    fun hasKey(): Boolean = key() != null
    fun setKey(value: String?) = if (value.isNullOrBlank()) vault.remove(KEY) else vault.putSecret(KEY, value)

    suspend fun voices(): List<Voice> = withContext(Dispatchers.IO) {
        val json = getJson("/v2/voices?page_size=100")
        (json["voices"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.map { v ->
            val labels = (v["labels"] as? JsonObject)?.values?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf { s -> s.isNotBlank() } }
                ?.joinToString(" · ").orEmpty()
            Voice(v.s("voice_id").orEmpty(), v.s("name") ?: "?", v.s("category").orEmpty(), labels, v.s("preview_url"))
        }.filter { it.id.isNotBlank() }
    }

    suspend fun usage(): Usage = withContext(Dispatchers.IO) {
        val j = getJson("/v1/user/subscription")
        Usage(j.s("tier") ?: "?", j.l("character_count"), j.l("character_limit"), j.l("next_character_count_reset_unix"))
    }

    /** Teks → MP3. [speed] 0.7–1.2. Tag emosi bawaan 9droid diterjemahkan ke tag audio ElevenLabs. */
    suspend fun tts(text: String, voiceId: String, model: String = MODEL_CALL, speed: Float? = null): ByteArray = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("text", text)
            put("model_id", model)
            if (speed != null) putJsonObject("voice_settings") { put("speed", speed.coerceIn(0.7f, 1.2f)) }
        }
        post("/v1/text-to-speech/$voiceId?output_format=mp3_44100_128", body.toString().toRequestBody(JSON))
    }

    /** Ucapan (WAV/MP3/M4A) → teks dengan Scribe. */
    suspend fun stt(audio: ByteArray, fileName: String = "ucapan.wav", mime: String = "audio/wav", language: String = "id"): String =
        withContext(Dispatchers.IO) {
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model_id", MODEL_STT)
                .addFormDataPart("language_code", language)
                .addFormDataPart("tag_audio_events", "false")
                .addFormDataPart("file", fileName, audio.toRequestBody(mime.toMediaType()))
                .build()
            val json = LlmJson.parseToJsonElement(post("/v1/speech-to-text", body).decodeToString()) as? JsonObject
            json?.s("text")?.trim().orEmpty()
        }

    suspend fun soundEffect(prompt: String, seconds: Float? = null, loop: Boolean = false): ByteArray = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("text", prompt.take(450))
            put("model_id", "eleven_text_to_sound_v3")
            if (seconds != null) put("duration_seconds", seconds.coerceIn(0.5f, 30f))
            if (loop) put("loop", true)
        }
        post("/v1/sound-generation?output_format=mp3_44100_128", body.toString().toRequestBody(JSON))
    }

    suspend fun music(prompt: String, seconds: Int = 30): ByteArray = withContext(Dispatchers.IO) {
        val body = buildJsonObject {
            put("prompt", prompt.take(2000))
            put("music_length_ms", seconds.coerceIn(10, 300) * 1000)
            put("model_id", "music_v2_5")
        }
        post("/v1/music?output_format=mp3_44100_128", body.toString().toRequestBody(JSON))
    }

    /** Kloning instan dari rekaman (butuh paket berbayar ElevenLabs). Mengembalikan voice_id. */
    suspend fun clone(name: String, audio: ByteArray, fileName: String, mime: String): String = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("name", name)
            .addFormDataPart("remove_background_noise", "true")
            .addFormDataPart("description", "Dibuat dari 9droid")
            .addFormDataPart("files", fileName, audio.toRequestBody(mime.toMediaType()))
            .build()
        val json = LlmJson.parseToJsonElement(post("/v1/voices/add", body).decodeToString()) as? JsonObject
        json?.s("voice_id") ?: throw IOException("ElevenLabs tidak mengembalikan voice_id")
    }

    suspend fun deleteVoice(id: String) = withContext(Dispatchers.IO) {
        exec(request("/v1/voices/$id").delete().build())
        Unit
    }

    // ------------------------------------------------------------------ util

    private fun request(path: String): Request.Builder {
        val k = key() ?: throw IOException("API key ElevenLabs belum diisi (Pengaturan → Suara → ElevenLabs)")
        return Request.Builder().url(BASE + path).header("xi-api-key", k).header("Accept", "*/*")
    }

    private fun getJson(path: String): JsonObject =
        LlmJson.parseToJsonElement(exec(request(path).get().build()).decodeToString()) as? JsonObject
            ?: throw IOException("Respons ElevenLabs tidak valid")

    private fun post(path: String, body: RequestBody): ByteArray = exec(request(path).post(body).build())

    private fun exec(req: Request): ByteArray = http.newCall(req).execute().use { r ->
        val bytes = r.body?.bytes() ?: ByteArray(0)
        if (!r.isSuccessful) {
            val j = runCatching { LlmJson.parseToJsonElement(bytes.decodeToString()) as? JsonObject }.getOrNull()
            val detail = j?.get("detail")
            val status = (detail as? JsonObject)?.s("status")
            val msg = (detail as? JsonObject)?.let { it.s("message") ?: it.s("status") } ?: (detail as? JsonPrimitive)?.contentOrNull
                ?: bytes.decodeToString().take(200)
            val text = when {
                status == "quota_exceeded" || msg.contains("quota", true) ->
                    "Kredit ElevenLabs tidak cukup ($msg). Cek sisa kredit akun & batas kredit API key di elevenlabs.io → Developers → API Keys."
                status == "missing_permissions" ->
                    "API key ElevenLabs belum diberi izin untuk fitur ini ($msg). Ubah izin key di elevenlabs.io → Developers → API Keys."
                r.code == 401 -> "API key ElevenLabs salah atau sudah dihapus ($msg)."
                r.code == 402 -> "Fitur ini butuh paket ElevenLabs berbayar ($msg)."
                r.code == 429 -> "ElevenLabs menolak karena terlalu banyak permintaan bersamaan ($msg)."
                else -> "ElevenLabs HTTP ${r.code}: $msg"
            }
            throw ElevenLabsException(r.code, status, text)
        }
        bytes
    }

    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
    private fun JsonObject.l(k: String) = (this[k] as? JsonPrimitive)?.longOrNull ?: 0L

    companion object {
        const val KEY = "elevenlabs_api_key"
        const val BASE = "https://api.elevenlabs.io"
        /** Cepat & ekspresif (±100 ms, mendukung tag audio, 90+ bahasa termasuk Indonesia). */
        const val MODEL_CALL = "eleven_v4_turbo"
        const val MODEL_FLASH = "eleven_flash_v2_5"
        const val MODEL_BEST = "eleven_v4"
        const val MODEL_STT = "scribe_v3"
        private val JSON = "application/json".toMediaType()

        /** Tag emosi 9droid → tag audio ElevenLabs (v4/v3). */
        fun audioTag(tag: String?): String? = when (tag) {
            "senang" -> "[happy]"
            "semangat" -> "[excited]"
            "sedih" -> "[sad]"
            "serius" -> "[serious]"
            "bingung" -> "[curious]"
            "malu" -> "[shy]"
            "tenang" -> "[calm]"
            "marah" -> "[annoyed]"
            "kaget" -> "[surprised]"
            else -> null
        }
    }
}
