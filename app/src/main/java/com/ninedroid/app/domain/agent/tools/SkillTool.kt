package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.data.repository.SkillStore
import com.ninedroid.app.domain.llm.Schema
import kotlinx.serialization.json.JsonObject

/** Memuat instruksi skill saat tugas cocok dengan deskripsinya. */
class LoadSkillTool(private val store: SkillStore) : AgentTool {
    override val name = NAME
    override val displayName = "Muat skill"
    override val description = "Muat instruksi lengkap sebuah skill (lihat daftar skill di instruksi sistem) sebelum mengerjakan tugas yang cocok."
    override val parameters = Schema.obj(listOf("name"), "name" to Schema.string("Nama skill"))

    override suspend fun execute(args: JsonObject): String {
        val name = args.string("name") ?: throw IllegalArgumentException("name wajib")
        val s = store.find(name) ?: return "Skill \"$name\" tidak ada. Skill tersedia: " + store.all().joinToString { it.name }
        return "Instruksi skill /${s.name}:\n${s.instructions}"
    }

    companion object {
        const val NAME = "load_skill"
    }
}
