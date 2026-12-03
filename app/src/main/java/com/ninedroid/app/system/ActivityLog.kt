package com.ninedroid.app.system

import org.json.JSONObject
import java.io.File

/**
 * Log aktivitas agent: setiap tindakan penting (tulis/ubah/hapus/push/perintah VPS) dicatat
 * agar bisa ditelusuri bila ada yang berubah. Disimpan lokal sebagai JSON per baris.
 */
object ActivityLog {
    data class Entry(val time: Long, val source: String, val tool: String, val summary: String, val ok: Boolean, val session: String?)

    private var file: File? = null
    private const val MAX_BYTES = 2_000_000L

    fun init(dir: File) {
        file = File(dir, "activity-log.jsonl")
    }

    @Synchronized
    fun record(source: String, tool: String, summary: String, ok: Boolean, session: String? = null) {
        val f = file ?: return
        runCatching {
            if (f.length() > MAX_BYTES) {
                // Simpan separuh terbaru saja.
                val keep = f.readLines().takeLast(4000)
                f.writeText(keep.joinToString("\n", postfix = "\n"))
            }
            val o = JSONObject().put("t", System.currentTimeMillis()).put("src", source).put("tool", tool)
                .put("sum", summary.take(400)).put("ok", ok).put("s", session ?: "")
            f.appendText(o.toString() + "\n")
        }
    }

    fun read(limit: Int = 500): List<Entry> = runCatching {
        file?.takeIf { it.exists() }?.readLines()?.takeLast(limit)?.mapNotNull { l ->
            runCatching {
                val o = JSONObject(l)
                Entry(o.getLong("t"), o.optString("src"), o.optString("tool"), o.optString("sum"), o.optBoolean("ok", true),
                    o.optString("s").ifBlank { null })
            }.getOrNull()
        }?.reversed()
    }.getOrNull().orEmpty()

    fun exportText(): String = read(5000).joinToString("\n") { e ->
        java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date(e.time)) +
            "\t${e.source}\t${e.tool}\t${if (e.ok) "OK" else "GAGAL"}\t${e.summary}"
    }

    /** Tool VPS yang mengubah sesuatu (untuk mencatat langkah dari run di VPS). */
    val VPS_WRITE = setOf("shell", "write_files", "build_android", "publish_preview", "service", "database", "schedule",
        "android_scaffold", "http_request", "delete_file", "github_write_files", "github_edit_file", "github_create_repo")
}
