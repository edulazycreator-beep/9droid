package com.ninedroid.app.data.repository

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Daftar proyek (repo) yang dibuat agent, disimpan ringan di SharedPreferences. */
class ProjectsRepository(context: Context) {

    @Serializable
    data class Project(
        val repo: String,
        val appName: String = "",
        val packageName: String = "",
        val createdAt: Long = 0L,
        /** "android", "web", atau "" (belum diketahui). */
        val type: String = "",
        val siteUrl: String = "",
        /** Sesi chat proyek ini (riwayat percakapannya). */
        val sessionId: String = ""
    )

    private val prefs = context.getSharedPreferences("ninedroid_projects", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(Project.serializer())

    fun all(): List<Project> = runCatching {
        json.decodeFromString(serializer, prefs.getString(KEY, "[]") ?: "[]")
    }.getOrDefault(emptyList()).sortedByDescending { it.createdAt }

    @Synchronized
    fun record(
        repo: String,
        appName: String = "",
        packageName: String = "",
        type: String = "",
        siteUrl: String = "",
        sessionId: String = ""
    ) {
        val list = all().toMutableList()
        val idx = list.indexOfFirst { it.repo.equals(repo, true) }
        if (idx >= 0) {
            val p = list[idx]
            list[idx] = p.copy(
                appName = appName.ifBlank { p.appName },
                packageName = packageName.ifBlank { p.packageName },
                type = type.ifBlank { p.type },
                siteUrl = siteUrl.ifBlank { p.siteUrl },
                sessionId = sessionId.ifBlank { p.sessionId }
            )
        } else {
            list += Project(repo, appName, packageName, System.currentTimeMillis(), type, siteUrl, sessionId)
        }
        prefs.edit().putString(KEY, json.encodeToString(serializer, list)).apply()
    }

    @Synchronized
    fun setSession(repo: String, sessionId: String) = record(repo, sessionId = sessionId)

    fun typeOf(repo: String): String = all().firstOrNull { it.repo.equals(repo, true) }?.type.orEmpty()

    /** Ubah jenis proyek (koreksi manual atau hasil deteksi). */
    @Synchronized
    fun setType(repo: String, type: String) {
        val list = all().map { if (it.repo.equals(repo, true)) it.copy(type = type) else it }
        prefs.edit().putString(KEY, json.encodeToString(serializer, list)).apply()
    }

    @Synchronized
    fun remove(repo: String) {
        val list = all().filterNot { it.repo.equals(repo, true) }
        prefs.edit().putString(KEY, json.encodeToString(serializer, list)).apply()
    }

    private companion object {
        const val KEY = "projects"
    }
}
