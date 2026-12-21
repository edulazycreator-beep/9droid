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

/**
 * Ala Hermes: agent menyimpan cara kerja yang berhasil sebagai skill (create) atau memperbaikinya (patch).
 * Selalu meminta persetujuan pengguna, apa pun mode izinnya.
 */
class SkillManageTool(private val store: SkillStore) : AgentTool {
    override val name = NAME
    override val displayName = "Simpan skill"
    override val description = "Simpan cara kerja sebagai skill agar dipakai lagi: action=create (name, description, instructions) " +
        "setelah alur kerja rumit (≥5 langkah) berhasil atau setelah dikoreksi pengguna; action=patch (name, old_text, new_text). " +
        "Pengguna menyetujui dulu."
    override val parameters = Schema.obj(
        listOf("action", "name"),
        "action" to Schema.string("create atau patch"),
        "name" to Schema.string("Nama skill (huruf kecil-strip)"),
        "description" to Schema.string("Kapan skill dipakai (create)"),
        "instructions" to Schema.string("Langkah kerja lengkap (create)"),
        "old_text" to Schema.string("Potongan persis yang diganti (patch)"),
        "new_text" to Schema.string("Penggantinya (patch)")
    )

    override fun risk(args: JsonObject): ToolRisk {
        val n = SkillStore.norm(args.string("name").orEmpty())
        return if (args.string("action") == "patch") {
            ToolRisk(true, "Perbarui skill /$n", "- ${args.string("old_text").orEmpty().take(1400)}\n+ ${args.string("new_text").orEmpty().take(1400)}")
        } else {
            ToolRisk(true, "Simpan skill baru /$n: ${args.string("description").orEmpty().take(200)}", args.string("instructions").orEmpty().take(3000))
        }
    }

    override suspend fun execute(args: JsonObject): String {
        val n = SkillStore.norm(args.string("name") ?: throw IllegalArgumentException("name wajib"))
        require(n.isNotBlank()) { "name wajib" }
        return when (args.string("action")) {
            "create" -> {
                val d = args.string("description").orEmpty().trim()
                val i = args.string("instructions").orEmpty().trim()
                require(d.isNotEmpty() && i.isNotEmpty()) { "description & instructions wajib" }
                store.upsert(store.find(n)?.name, SkillStore.Skill(n, d.take(300), i.take(60_000)))
                "Skill /$n disimpan — bisa dipanggil lagi lewat load_skill atau /$n."
            }
            "patch" -> {
                val cur = store.find(n) ?: return "Skill /$n tidak ada. Pakai action=create."
                val old = args.string("old_text").orEmpty()
                require(old.isNotEmpty() && cur.instructions.contains(old)) { "old_text tidak ditemukan persis di instruksi skill" }
                store.upsert(cur.name, cur.copy(instructions = cur.instructions.replaceFirst(old, args.string("new_text").orEmpty())))
                "Skill /$n diperbarui."
            }
            else -> throw IllegalArgumentException("action harus create atau patch")
        }
    }

    companion object {
        const val NAME = "skill_manage"
    }
}
