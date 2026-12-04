package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.domain.attachments.AttachmentStore
import com.ninedroid.app.domain.llm.Schema
import com.ninedroid.app.domain.voice.ElevenLabs
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.floatOrNull
import kotlin.coroutines.coroutineContext

/** Audio dari ElevenLabs (API key pengguna): bacakan teks, efek suara, musik, daftar suara, sisa kredit. */
class ElevenLabsTool(
    private val el: ElevenLabs,
    private val store: AttachmentStore,
    private val defaultVoice: () -> String?
) : AgentTool {

    override val name = NAME
    override val displayName = "ElevenLabs"
    override val description =
        "Buat audio dengan ElevenLabs (memakai kredit akun pengguna). action=speak: teks → suara (boleh tag emosi seperti " +
            "[excited], [whispers], [laughs]; voice = nama atau voice_id; model default eleven_v4). action=sound_effect: prompt → " +
            "efek suara (duration 0.5–30 detik, loop). action=music: prompt → musik (duration detik). action=voices: daftar suara. " +
            "action=credits: sisa kredit. Audio otomatis tampil di chat sebagai pemutar. Jangan mengulang pembuatan tanpa diminta."

    override val parameters = Schema.obj(
        listOf("action"),
        "action" to Schema.string("Aksi", listOf("speak", "sound_effect", "music", "voices", "credits")),
        "text" to Schema.string("Teks yang dibacakan (speak)"),
        "prompt" to Schema.string("Deskripsi efek suara / musik"),
        "voice" to Schema.string("Nama atau voice_id suara (opsional)"),
        "model" to Schema.string("Model TTS (opsional): eleven_v4, eleven_v4_turbo, eleven_flash_v2_5"),
        "speed" to Schema.number("Kecepatan bicara 0.7–1.2 (opsional)"),
        "duration" to Schema.number("Durasi detik (efek suara/musik)"),
        "loop" to Schema.boolean("Efek suara bisa diulang tanpa jeda")
    )

    override fun risk(args: JsonObject): ToolRisk = ToolRisk(false)

    override suspend fun execute(args: JsonObject): String {
        val action = args.string("action") ?: "speak"
        if (action == "voices") {
            return "Suara di akun ElevenLabs:\n" + el.voices().take(60).joinToString("\n") { v ->
                "- ${v.name} (voice_id ${v.id})" + listOf(v.category, v.labels).filter { it.isNotBlank() }.joinToString(" · ", " · ")
            }
        }
        if (action == "credits") {
            val u = el.usage()
            return "Paket ${u.tier}: terpakai ${u.used} dari ${u.limit} kredit."
        }
        val text = (args.string("text") ?: args.string("prompt"))?.trim().orEmpty()
        require(text.isNotEmpty()) { "Isi 'text' (speak) atau 'prompt' (sound_effect/music)" }
        val duration = (args["duration"] as? JsonPrimitive)?.floatOrNull
        val audio = when (action) {
            "speak" -> {
                var voice = args.string("voice") ?: defaultVoice()?.removePrefix("el:")?.takeIf { it.isNotBlank() } ?: DEFAULT_VOICE
                if (!Regex("[A-Za-z0-9]{16,40}").matches(voice)) {
                    voice = el.voices().firstOrNull { it.name.contains(voice, true) }?.id
                        ?: throw IllegalArgumentException("Suara '$voice' tidak ditemukan. Pakai action=voices.")
                }
                val speed = (args["speed"] as? JsonPrimitive)?.floatOrNull
                el.tts(text.take(9500), voice, args.string("model") ?: ElevenLabs.MODEL_BEST, speed)
            }
            "sound_effect" -> el.soundEffect(text, duration, (args["loop"] as? JsonPrimitive)?.booleanOrNull == true)
            "music" -> el.music(text, (duration ?: 30f).toInt())
            else -> throw IllegalArgumentException("action harus speak, sound_effect, music, voices, atau credits")
        }
        val att = store.saveAudio(audio, text.take(40).ifBlank { action })
        coroutineContext[RunArtifacts]?.add(att)
        return "Audio dibuat (${audio.size / 1024} KB) dan sudah tampil di chat sebagai pemutar."
    }

    companion object {
        const val NAME = "elevenlabs"
        private const val DEFAULT_VOICE = "JBFqnCBsd6RMkjVDRZzb"
    }
}
