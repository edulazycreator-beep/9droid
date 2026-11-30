package com.ninedroid.app.data.repository

import com.ninedroid.app.data.local.dao.AgentProfileDao
import com.ninedroid.app.data.local.dao.RouterGroupDao
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.model.RoutingStrategy
import kotlinx.coroutines.flow.Flow
import java.util.UUID

class AgentRepository(
    private val dao: AgentProfileDao,
    private val groupDao: RouterGroupDao
) {
    val agents: Flow<List<AgentProfileEntity>> = dao.observeAll()

    suspend fun getAll(): List<AgentProfileEntity> = dao.getAll()

    suspend fun get(id: String): AgentProfileEntity? = dao.getById(id)

    suspend fun save(profile: AgentProfileEntity) {
        dao.upsert(profile)
        if (profile.isDefault) dao.setDefault(profile.id)
    }

    suspend fun delete(id: String) = dao.delete(id)

    suspend fun setDefault(id: String) = dao.setDefault(id)

    suspend fun getDefault(): AgentProfileEntity? = dao.getAll().firstOrNull()

    /** Seed profil default & router group default saat instalasi pertama. */
    suspend fun seedIfEmpty() {
        if (dao.count() > 0) return
        val groupId = DEFAULT_GROUP_ID
        if (groupDao.getById(groupId) == null) {
            groupDao.upsert(
                RouterGroupEntity(
                    id = groupId,
                    name = "Default Router",
                    strategy = RoutingStrategy.PRIORITY,
                    maxRetries = 3,
                    cooldownSeconds = 60
                )
            )
        }
        val allTools = "http_request,web_fetch,calculator,local_notes"
        dao.upsert(
            AgentProfileEntity(
                id = UUID.randomUUID().toString(),
                name = "Coding Assistant",
                emoji = "💻",
                systemPrompt = "Kamu adalah Coding Assistant senior. Berikan jawaban teknis yang akurat, " +
                    "sertakan contoh kode lengkap dalam code block dengan bahasa yang tepat, jelaskan trade-off, " +
                    "dan gunakan tool calculator atau http_request bila perlu memverifikasi sesuatu.",
                routerGroupId = groupId,
                enabledTools = "calculator,http_request,local_notes",
                maxIterations = 6,
                temperature = 0.3f,
                isDefault = true
            )
        )
        dao.upsert(
            AgentProfileEntity(
                id = UUID.randomUUID().toString(),
                name = "Research Agent",
                emoji = "🔎",
                systemPrompt = "Kamu adalah Research Agent. Gunakan web_fetch untuk membaca sumber, " +
                    "rangkum temuan secara terstruktur dengan tabel atau poin, dan sebutkan URL sumber. " +
                    "Simpan temuan penting dengan local_notes agar bisa diingat di sesi berikutnya.",
                routerGroupId = groupId,
                enabledTools = allTools,
                maxIterations = 8,
                temperature = 0.5f
            )
        )
        dao.upsert(
            AgentProfileEntity(
                id = UUID.randomUUID().toString(),
                name = "Automation Agent",
                emoji = "⚙️",
                systemPrompt = "Kamu adalah Automation Agent. Pecah tugas menjadi langkah-langkah, " +
                    "panggil API eksternal dengan http_request, hitung dengan calculator, dan laporkan " +
                    "hasil setiap langkah secara ringkas. Jangan mengarang respons API.",
                routerGroupId = groupId,
                enabledTools = allTools,
                maxIterations = 10,
                temperature = 0.2f
            )
        )
    }

    companion object {
        const val DEFAULT_GROUP_ID = "default-router-group"
    }
}
