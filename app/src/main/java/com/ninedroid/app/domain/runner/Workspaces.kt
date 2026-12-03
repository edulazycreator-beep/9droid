package com.ninedroid.app.domain.runner

import android.content.Context
import android.content.SharedPreferences

/**
 * Workspace VPS untuk tiap chat (tempat file agent disimpan).
 * Urutan: pilihan manual → folder/proyek chat → repo proyek → `chat-<id>`.
 * Satu folder/proyek = satu workspace, jadi semua chat di dalamnya melihat file yang sama.
 */
object Workspaces {
    private var prefs: SharedPreferences? = null
    private var folderOf: ((String) -> Pair<String, String>?)? = null
    private var repoOf: ((String) -> String?)? = null

    fun init(context: Context, folderOf: (String) -> Pair<String, String>?, repoOf: (String) -> String?) {
        prefs = context.getSharedPreferences("ninedroid_workspaces", Context.MODE_PRIVATE)
        this.folderOf = folderOf
        this.repoOf = repoOf
    }

    fun slug(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9-]+"), "-").trim('-').take(32).ifBlank { "proyek" }

    /** Workspace default lama (sebelum per proyek) — tetap dipakai untuk chat tanpa folder/proyek. */
    fun legacy(sessionId: String) = "chat-" + sessionId.take(8)

    fun forSession(sessionId: String?): String {
        if (sessionId.isNullOrBlank()) return "default"
        val p = prefs
        p?.getString("s_$sessionId", null)?.let { return it }
        folderOf?.invoke(sessionId)?.let { (id, name) ->
            // Nama dikunci saat pertama dipakai, jadi ganti nama folder tidak memindahkan file.
            val key = "f_$id"
            p?.getString(key, null)?.let { return it }
            // Dua folder bernama mirip ("Kasir" & "kasir!") tidak boleh berbagi workspace: beri akhiran -2, -3, …
            val taken = p?.all?.filterKeys { it.startsWith("f_") }?.values?.filterIsInstance<String>()?.toSet().orEmpty()
            val base = "proj-" + slug(name)
            val ws = generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in taken }
            p?.edit()?.putString(key, ws)?.apply()
            return ws
        }
        repoOf?.invoke(sessionId)?.let { repo -> return "proj-" + slug(repo.substringAfter('/')) }
        return legacy(sessionId)
    }

    /** Pilih workspace untuk chat ini secara manual (null = otomatis). */
    fun setManual(sessionId: String, workspace: String?) {
        val e = prefs?.edit() ?: return
        if (workspace.isNullOrBlank()) e.remove("s_$sessionId") else e.putString("s_$sessionId", slug(workspace))
        e.apply()
    }

    fun isManual(sessionId: String) = prefs?.contains("s_$sessionId") == true
}
