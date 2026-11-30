package com.ninedroid.app.data.repository

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/** Daftar proyek (repo) yang dibuat agent, disimpan ringan di SharedPreferences. */
class ProjectsRepository(context: Context) {

    @Serializable
    data class Project(val repo: String, val appName: String = "", val packageName: String = "", val createdAt: Long = 0L)

    private val prefs = context.getSharedPreferences("ninedroid_projects", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(Project.serializer())

    fun all(): List<Project> = runCatching {
        json.decodeFromString(serializer, prefs.getString(KEY, "[]") ?: "[]")
    }.getOrDefault(emptyList()).sortedByDescending { it.createdAt }

    @Synchronized
    fun record(repo: String, appName: String = "", packageName: String = "") {
        val list = all().toMutableList()
        val idx = list.indexOfFirst { it.repo.equals(repo, true) }
        if (idx >= 0) {
            val p = list[idx]
            list[idx] = p.copy(appName = appName.ifBlank { p.appName }, packageName = packageName.ifBlank { p.packageName })
        } else {
            list += Project(repo, appName, packageName, System.currentTimeMillis())
        }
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
