package com.ninedroid.app.data.repository

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Folder proyek untuk chat (mirip Projects di Claude): tiap folder punya instruksi & dokumen sendiri
 * yang otomatis dipakai agent di semua chat dalam folder itu.
 */
class FolderStore(context: Context) {
    data class Folder(val id: String, val name: String, val emoji: String, val instructions: String)

    private val prefs = context.getSharedPreferences("ninedroid_folders", Context.MODE_PRIVATE)
    private val _folders = MutableStateFlow(loadFolders())
    val folders: StateFlow<List<Folder>> = _folders.asStateFlow()
    private val _links = MutableStateFlow(loadLinks())
    /** sessionId → folderId */
    val links: StateFlow<Map<String, String>> = _links.asStateFlow()

    private fun loadFolders(): List<Folder> = runCatching {
        val arr = JSONArray(prefs.getString("folders", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Folder(o.getString("id"), o.optString("name"), o.optString("emoji", "📁"), o.optString("instructions"))
        }
    }.getOrDefault(emptyList())

    private fun loadLinks(): Map<String, String> = runCatching {
        val o = JSONObject(prefs.getString("links", "{}") ?: "{}")
        o.keys().asSequence().associateWith { o.getString(it) }
    }.getOrDefault(emptyMap())

    private fun saveFolders(list: List<Folder>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("emoji", it.emoji).put("instructions", it.instructions)) }
        prefs.edit().putString("folders", arr.toString()).apply()
        _folders.value = list
    }

    private fun saveLinks(map: Map<String, String>) {
        prefs.edit().putString("links", JSONObject(map).toString()).apply()
        _links.value = map
    }

    fun upsert(f: Folder): Folder {
        val folder = if (f.id.isBlank()) f.copy(id = UUID.randomUUID().toString().take(8)) else f
        saveFolders(_folders.value.filterNot { it.id == folder.id } + folder)
        return folder
    }

    fun delete(id: String) {
        saveFolders(_folders.value.filterNot { it.id == id })
        saveLinks(_links.value.filterValues { it != id })
    }

    fun folderOf(sessionId: String?): Folder? = sessionId?.let { _links.value[it] }?.let { fid -> _folders.value.firstOrNull { it.id == fid } }

    fun move(sessionId: String, folderId: String?) =
        saveLinks(if (folderId == null) _links.value - sessionId else _links.value + (sessionId to folderId))

    // --- Arsip: chat disembunyikan dari daftar tanpa dihapus ---
    private val _archived = MutableStateFlow(prefs.getStringSet("archived", emptySet()).orEmpty().toSet())
    val archived: StateFlow<Set<String>> = _archived.asStateFlow()

    fun setArchived(sessionIds: Collection<String>, on: Boolean) {
        val next = if (on) _archived.value + sessionIds else _archived.value - sessionIds.toSet()
        prefs.edit().putStringSet("archived", next).apply()
        _archived.value = next
    }

    // --- Chat samaran: tidak tampil di riwayat, tidak disinkron, tidak mengisi ingatan; dihapus saat ditinggal ---
    private val _incognito = MutableStateFlow(prefs.getStringSet("incognito", emptySet()).orEmpty().toSet().also { incognitoNow = it })
    val incognito: StateFlow<Set<String>> = _incognito.asStateFlow()

    fun setIncognito(sessionId: String, on: Boolean) {
        val next = if (on) _incognito.value + sessionId else _incognito.value - sessionId
        prefs.edit().putStringSet("incognito", next).commit()
        _incognito.value = next
        incognitoNow = next
    }

    companion object {
        /** Salinan cepat id chat samaran untuk tool & sinkron (tanpa perlu akses ke store). */
        @Volatile var incognitoNow: Set<String> = emptySet()
        fun isIncognito(sessionId: String?): Boolean = sessionId != null && sessionId in incognitoNow

        /** Id pengetahuan (dokumen) milik folder di KnowledgeStore. */
        fun knowledgeId(folderId: String) = "folder-$folderId"
    }
}
