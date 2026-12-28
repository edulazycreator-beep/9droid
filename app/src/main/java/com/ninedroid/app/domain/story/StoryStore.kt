package com.ninedroid.app.domain.story

import android.content.Context
import kotlinx.serialization.json.Json
import java.io.File

/** Keadaan cerita per kanvas (kerangka, catatan, kemajuan) di penyimpanan privat aplikasi. */
class StoryStore(context: Context) {
    private val dir = File(context.filesDir, "stories").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Synchronized
    fun save(s: StoryState) {
        val f = File(dir, "${s.canvasId}.json")
        val tmp = File(dir, "${s.canvasId}.tmp")
        tmp.writeText(json.encodeToString(StoryState.serializer(), s.copy(updatedAt = System.currentTimeMillis())))
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    fun get(canvasId: String): StoryState? = read(File(dir, "$canvasId.json"))

    /** Cerita terakhir di chat ini. */
    fun latest(sessionId: String): StoryState? =
        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().mapNotNull { read(it) }
            .filter { it.sessionId == sessionId }.maxByOrNull { it.updatedAt }

    fun clearSession(sessionId: String) {
        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().forEach { f -> if (read(f)?.sessionId == sessionId) f.delete() }
    }

    private fun read(f: File): StoryState? =
        runCatching { json.decodeFromString(StoryState.serializer(), f.readText()) }.getOrNull()
}
