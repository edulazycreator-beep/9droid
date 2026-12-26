package com.ninedroid.app.domain.runner

import android.content.Context
import com.ninedroid.app.data.local.dao.ChatDao
import com.ninedroid.app.data.local.entity.ChatSessionEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.data.repository.CanvasStore
import com.ninedroid.app.data.repository.MemoryStore
import com.ninedroid.app.data.repository.SkillStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.UUID

/**
 * Sinkron riwayat chat, memori, skill, dan kanvas ke VPS.
 * - Tiap perangkat mengirim perubahan sejak sinkron terakhir, lalu mengambil perubahan perangkat lain.
 * - HP baru cukup "Pulihkan dari VPS" untuk menarik semuanya (sekaligus berfungsi sebagai backup).
 * - Notifikasi instan dari VPS memakai ntfy dengan topik acak milik perangkat ini.
 */
class VpsSync(
    private val context: Context,
    private val api: RunnerApi,
    private val dao: ChatDao,
    private val memory: MemoryStore,
    private val skills: SkillStore,
    private val canvases: CanvasStore
) {
    private val prefs = context.getSharedPreferences("ninedroid_vps_sync", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(v) { prefs.edit().putBoolean("enabled", v).apply() }

    val lastSync: Long get() = prefs.getLong("last_sync_ms", 0L)

    val deviceId: String
        get() = prefs.getString("device", null) ?: UUID.randomUUID().toString().take(12).also {
            prefs.edit().putString("device", it).apply()
        }

    // ---------------------------------------------------------------- ntfy

    var notifyEnabled: Boolean
        get() = prefs.getBoolean("ntfy_on", false)
        set(v) { prefs.edit().putBoolean("ntfy_on", v).apply() }

    /** Topik acak (sulit ditebak) supaya notifikasi hanya sampai ke perangkat ini. */
    val ntfyTopic: String
        get() = prefs.getString("ntfy_topic", null) ?: ("9droid-" + UUID.randomUUID().toString().replace("-", "").take(20)).also {
            prefs.edit().putString("ntfy_topic", it).apply()
        }

    fun ntfyConfig(): Map<String, Any?> = mapOf("ntfy_topic" to if (notifyEnabled) ntfyTopic else "")

    suspend fun pushNotifyConfig() = api.pushAgentConfig(ntfyConfig())
    suspend fun testNotify() = api.rawCall("POST", "/api/notify/test", emptyMap(), emptyMap())

    // ---------------------------------------------------------------- hapus

    /** Catat sesi yang dihapus agar ikut terhapus di perangkat lain. */
    fun noteDeleted(sessionId: String) {
        val set = prefs.getStringSet("deleted", emptySet()).orEmpty() + sessionId
        prefs.edit().putStringSet("deleted", set).apply()
    }

    // ---------------------------------------------------------------- sinkron

    data class Result(val sent: Int, val received: Int)

    /** Kirim perubahan lokal lalu ambil perubahan dari perangkat lain. [full] = tarik semuanya (pemulihan). */
    suspend fun sync(full: Boolean = false): Result? = mutex.withLock {
        if (!enabled && !full) return null
        if (api.conn() == null) return null
        withContext(Dispatchers.IO) {
            val since = if (full) 0L else prefs.getLong("last_push_ms", 0L)
            val startedAt = System.currentTimeMillis()

            // 1) Kirim
            val sessions = dao.allSessions().filter { (it.updatedAt > since || full) && !com.ninedroid.app.data.repository.FolderStore.isIncognito(it.id) }
            val messages = sessions.flatMap { s -> dao.getMessages(s.id) }.filter { !it.isError || it.content.isNotBlank() }
            val canvasList = canvases.all().filter { (it.updatedAt > since || full) && it.sessionId != CanvasStore.DRAFT_SESSION }
            uploadAttachments(messages)
            val deleted = prefs.getStringSet("deleted", emptySet()).orEmpty()
            val payload = mapOf(
                "device" to deviceId,
                "sessions" to sessions.map { sessionMap(it) },
                "messages" to messages.map { messageMap(it) },
                "memory" to memory.all().map { mapOf("id" to it.id, "text" to it.text, "createdAt" to it.createdAt) },
                "skills" to skills.all().map { mapOf("name" to it.name, "description" to it.description, "instructions" to it.instructions) },
                "canvases" to canvasList.mapNotNull { m ->
                    val content = canvases.content(m.id) ?: return@mapNotNull null
                    mapOf(
                        "id" to m.id, "title" to m.title, "type" to m.type, "language" to m.language,
                        "sessionId" to m.sessionId, "updatedAt" to m.updatedAt, "content" to content
                    )
                },
                "deleted_sessions" to deleted.toList()
            )
            api.rawCall("POST", "/api/sync/push", emptyMap(), payload)
            prefs.edit().putLong("last_push_ms", startedAt).putStringSet("deleted", emptySet()).apply()

            // 2) Ambil
            val pullSince = if (full) 0.0 else (prefs.getString("last_pull_server", null)?.toDoubleOrNull() ?: 0.0)
            val res = api.rawCall("GET", "/api/sync/pull", mapOf("since" to pullSince.toString(), "device" to deviceId), null)
            var received = 0

            res.arr("deleted_sessions").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.forEach { id ->
                if (dao.getSession(id) != null) { dao.deleteSession(id); received++ }
            }
            for (o in res.objs("sessions")) {
                val id = o.str("id") ?: continue
                val local = dao.getSession(id)
                val updated = o.long("updatedAt")
                if (local == null || updated > local.updatedAt) {
                    dao.upsertSession(
                        ChatSessionEntity(
                            id = id, title = o.str("title") ?: "Chat", agentProfileId = o.str("agentProfileId"),
                            createdAt = o.long("createdAt"), updatedAt = updated, pinned = o.bool("pinned"),
                            summary = o.str("summary"), summarizedCount = o.long("summarizedCount").toInt()
                        )
                    )
                    received++
                }
            }
            for (o in res.objs("messages")) {
                val id = o.str("id") ?: continue
                val sid = o.str("sessionId") ?: continue
                if (dao.getSession(sid) == null) continue
                dao.upsertMessage(
                    MessageEntity(
                        id = id, sessionId = sid,
                        role = runCatching { MessageRole.valueOf(o.str("role") ?: "USER") }.getOrDefault(MessageRole.USER),
                        content = o.str("content").orEmpty(), stepsJson = o.str("stepsJson") ?: "[]",
                        providerName = o.str("providerName"), keyAlias = o.str("keyAlias"), model = o.str("model"),
                        promptTokens = o.long("promptTokens").toInt(), completionTokens = o.long("completionTokens").toInt(),
                        isError = o.bool("isError"), createdAt = o.long("createdAt"),
                        // Lampiran: file diunduh dari VPS lalu path-nya diarahkan ke folder lokal.
                        attachmentsJson = localAttachments(o.str("attachmentsJson")), costMicros = o.long("costMicros")
                    )
                )
                received++
            }
            val known = memory.all().map { it.text.lowercase() }.toSet()
            for (o in res.objs("memory")) {
                val text = o.str("text") ?: continue
                if (text.lowercase() !in known) runCatching { memory.add(text); received++ }
            }
            for (o in res.objs("skills")) {
                val name = o.str("name") ?: continue
                if (skills.find(name) == null) {
                    skills.upsert(null, SkillStore.Skill(name, o.str("description").orEmpty(), o.str("instructions").orEmpty()))
                    received++
                }
            }
            for (o in res.objs("canvases")) {
                val id = o.str("id") ?: continue
                val local = canvases.get(id)
                if (local == null || o.long("updatedAt") > local.updatedAt) {
                    canvases.upsert(
                        id, o.str("title").orEmpty(), o.str("type") ?: "markdown", o.str("language").orEmpty(),
                        o.str("content").orEmpty(), o.str("sessionId").orEmpty()
                    )
                    received++
                }
            }
            prefs.edit()
                .putString("last_pull_server", res.num("server_time").toString())
                .putLong("last_sync_ms", System.currentTimeMillis())
                .apply()
            Result(sessions.size, received)
        }
    }

    private fun sessionMap(s: ChatSessionEntity) = mapOf(
        "id" to s.id, "title" to s.title, "agentProfileId" to s.agentProfileId, "createdAt" to s.createdAt,
        "updatedAt" to s.updatedAt, "pinned" to s.pinned, "summary" to s.summary, "summarizedCount" to s.summarizedCount
    )

    private fun messageMap(m: MessageEntity) = mapOf(
        "id" to m.id, "sessionId" to m.sessionId, "role" to m.role.name, "content" to m.content, "stepsJson" to m.stepsJson,
        "providerName" to m.providerName, "keyAlias" to m.keyAlias, "model" to m.model,
        "promptTokens" to m.promptTokens, "completionTokens" to m.completionTokens, "isError" to m.isError,
        "createdAt" to m.createdAt, "costMicros" to m.costMicros, "attachmentsJson" to m.attachmentsJson
    )

    // ---------------------------------------------------------------- lampiran

    private val attDir get() = java.io.File(context.filesDir, "attachments").apply { mkdirs() }

    private fun filesOf(a: com.ninedroid.app.domain.attachments.Attachment) = listOf(a.path) + a.pageImagePaths

    /** Unggah file lampiran yang belum ada di VPS (ws "sync-files"), maks 25 MB per file. */
    private suspend fun uploadAttachments(messages: List<MessageEntity>) {
        val done = prefs.getStringSet("uploaded", emptySet()).orEmpty().toMutableSet()
        val before = done.size
        for (m in messages) {
            if (m.attachmentsJson == "[]") continue
            for (a in com.ninedroid.app.domain.attachments.AttachmentJson.decode(m.attachmentsJson)) {
                for (p in filesOf(a)) {
                    val f = java.io.File(p)
                    if (!f.isFile || f.length() > 25L * 1024 * 1024 || f.name in done) continue
                    runCatching { api.upload(f, "sync-files", f.name) }.onSuccess { done.add(f.name) }
                }
            }
        }
        if (done.size != before) prefs.edit().putStringSet("uploaded", done).apply()
    }

    /** Arahkan path lampiran ke folder lokal; unduh dari VPS file yang belum ada di HP ini. */
    private suspend fun localAttachments(raw: String?): String {
        val list = com.ninedroid.app.domain.attachments.AttachmentJson.decode(raw)
        if (list.isEmpty()) return "[]"
        suspend fun local(p: String): String {
            val target = java.io.File(attDir, java.io.File(p).name)
            if (!target.exists()) {
                runCatching {
                    val url = api.link("sync-files", target.name).str("url") ?: error("tanpa url")
                    val tmp = java.io.File(attDir, target.name + ".part")
                    java.net.URL(url).openStream().use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    tmp.renameTo(target)
                }
            }
            return target.absolutePath
        }
        val mapped = list.map { a -> a.copy(path = local(a.path), pageImagePaths = a.pageImagePaths.map { local(it) }) }
        return com.ninedroid.app.domain.attachments.AttachmentJson.encode(mapped)
    }
}
