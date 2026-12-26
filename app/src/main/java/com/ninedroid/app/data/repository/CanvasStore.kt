package com.ninedroid.app.data.repository

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Kanvas (seperti Artifacts): dokumen/website/kode yang tampil di layar terpisah,
 * bisa diedit dan punya riwayat versi. Disimpan sebagai file di penyimpanan aplikasi.
 */
class CanvasStore(context: Context) {

    @Serializable
    data class Meta(
        val id: String,
        val title: String,
        /** markdown | html | react | code | playground */
        val type: String,
        val language: String = "",
        val sessionId: String = "",
        val versions: Int = 1,
        val updatedAt: Long = System.currentTimeMillis()
    )

    private val root = File(context.filesDir, "canvas").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    fun dir(id: String) = File(root, id.filter { it.isLetterOrDigit() || it == '-' })
    fun metaFile(id: String) = File(dir(id), "meta.json")

    fun get(id: String): Meta? = runCatching { json.decodeFromString(Meta.serializer(), metaFile(id).readText()) }.getOrNull()
        ?.let { m ->
            // Kanvas lama yang tersimpan sebagai "markdown" padahal isinya Playground ({"template": …, "data": …})
            // — akibat bug normType sebelumnya — tetap dibuka sebagai Playground.
            if (m.type == "markdown" && looksLikePlayground(runCatching { File(dir(id), "v${m.versions}.txt").bufferedReader().use { r ->
                    val buf = CharArray(120); val n = r.read(buf); if (n > 0) String(buf, 0, n) else "" } }.getOrDefault(""))) m.copy(type = "playground")
            else m
        }

    fun content(id: String, version: Int? = null): String? {
        val m = get(id) ?: return null
        val v = (version ?: m.versions).coerceIn(1, m.versions)
        return runCatching { File(dir(id), "v$v.txt").readText() }.getOrNull()
    }

    @Synchronized
    fun create(title: String, type: String, language: String, content: String, sessionId: String): Meta {
        val id = UUID.randomUUID().toString().take(8)
        dir(id).mkdirs()
        File(dir(id), "v1.txt").writeText(content)
        val meta = Meta(id, title.trim().ifBlank { "Kanvas" }.take(80), normType(type), language, sessionId, 1)
        metaFile(id).writeText(json.encodeToString(Meta.serializer(), meta))
        return meta
    }

    @Synchronized
    fun addVersion(id: String, content: String, title: String? = null): Meta? {
        val m = get(id) ?: return null
        val next = m.copy(versions = m.versions + 1, title = title?.takeIf { it.isNotBlank() } ?: m.title, updatedAt = System.currentTimeMillis())
        File(dir(id), "v${next.versions}.txt").writeText(content)
        metaFile(id).writeText(json.encodeToString(Meta.serializer(), next))
        return next
    }

    /**
     * Ubah isi secara aman (beberapa edit bersamaan tidak saling menimpa). [newVersion] = false menimpa versi terbaru:
     * dipakai agar satu permintaan pengguna = satu versi, walau agent mengubahnya berkali-kali.
     */
    @Synchronized
    fun modify(id: String, newVersion: Boolean, title: String? = null, change: (String) -> String): Meta? {
        val m = get(id) ?: return null
        val next = change(content(id).orEmpty())
        if (newVersion) return addVersion(id, next, title)
        val meta = m.copy(title = title?.takeIf { it.isNotBlank() }?.take(80) ?: m.title, updatedAt = System.currentTimeMillis())
        File(dir(id), "v${m.versions}.txt").writeText(next)
        metaFile(id).writeText(json.encodeToString(Meta.serializer(), meta))
        return meta
    }

    /** Buat dengan id tertentu (dari VPS) atau tambah versi bila sudah ada. */
    @Synchronized
    fun upsert(id: String, title: String, type: String, language: String, content: String, sessionId: String): Meta {
        get(id)?.let { return addVersion(id, content, title)!! }
        dir(id).mkdirs()
        File(dir(id), "v1.txt").writeText(content)
        val meta = Meta(id, title.trim().ifBlank { "Kanvas" }.take(80), normType(type), language, sessionId, 1)
        metaFile(id).writeText(json.encodeToString(Meta.serializer(), meta))
        return meta
    }

    fun all(): List<Meta> = root.listFiles().orEmpty().mapNotNull { get(it.name) }

    fun forSession(sessionId: String): List<Meta> =
        root.listFiles().orEmpty().mapNotNull { get(it.name) }.filter { it.sessionId == sessionId }.sortedBy { it.updatedAt }

    fun fileExtension(m: Meta): String = when (m.type) {
        "html" -> "html"
        "code" -> m.language.lowercase().let {
            when (it) {
                "kotlin" -> "kt"; "python" -> "py"; "javascript", "js" -> "js"; "typescript", "ts" -> "ts"
                "java" -> "java"; "json" -> "json"; "css" -> "css"; "bash", "sh" -> "sh"; "sql" -> "sql"
                else -> it.ifBlank { "txt" }.take(6)
            }
        }
        else -> "md"
    }

    companion object {
        /** Potongan file yang terpotong saat ditulis (belum tampil ke pengguna, tidak ikut sinkron). */
        const val DRAFT_SESSION = "_draft"

        fun normType(t: String): String = when (t.lowercase().trim()) {
            "html", "web", "website" -> "html"
            "code", "kode" -> "code"
            "react", "jsx", "artifact" -> "react"
            "playground", "pg" -> "playground"
            else -> "markdown"
        }

        /** Awal isi berbentuk {"template": "…", …} → Playground. */
        fun looksLikePlayground(head: String): Boolean =
            Regex("""^\s*\{\s*"template"\s*:\s*"[a-z0-9-]+"""").containsMatchIn(head)
    }
}
