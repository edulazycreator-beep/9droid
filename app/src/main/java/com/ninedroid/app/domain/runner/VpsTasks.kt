package com.ninedroid.app.domain.runner

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.data.repository.AgentRepository
import com.ninedroid.app.data.repository.ChatRepository
import com.ninedroid.app.domain.router.ApiRouterEngine
import com.ninedroid.app.system.AgentRunService
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.TimeZone
import java.util.concurrent.TimeUnit

/**
 * Tugas latar yang dikerjakan agent di VPS (tetap jalan walau HP mati / aplikasi ditutup).
 * 9droid mengirim tugas + model, lalu mengambil hasilnya dan menaruhnya di chat asal.
 */
class VpsTasks(
    private val context: Context,
    private val api: RunnerApi,
    private val router: ApiRouterEngine,
    private val chats: ChatRepository,
    private val agents: AgentRepository
) {
    private val prefs = context.getSharedPreferences("ninedroid_vps_tasks", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    fun hasPending(): Boolean = prefs.all.keys.any { it.startsWith("t_") }

    /** Endpoint model (format OpenAI-compatible) dari grup router agent, maks 3 untuk cadangan. */
    suspend fun endpoints(groupId: String?, max: Int = 3, kind: ApiRouterEngine.Kind = ApiRouterEngine.Kind.CHAT, maxTokens: Int = 0): List<Map<String, Any?>> =
        (router.orderedCandidates(groupId, kind).second + fallbackCandidates(groupId, kind)).distinctBy { it.key.id }
            .asSequence().mapNotNull { router.resolve(it) }.take(max).map { ep ->
            val base = when (ep.providerType) {
                ProviderType.GEMINI -> ep.baseUrl.trimEnd('/') + "/openai"
                else -> ep.baseUrl
            }
            val price = com.ninedroid.app.domain.pricing.PricingCatalog.info(ep.model)
            mapOf(
                "base_url" to base, "api_key" to ep.apiKey, "model" to ep.model, "headers" to ep.headers, "max_tokens" to 8000,
                // Runner 1.24+: batas output sesuai model (max_tokens di atas hanya untuk runner lama).
                "max_output" to com.ninedroid.app.domain.pricing.PricingCatalog.outputLimit(ep.model, maxTokens),
                "price_in" to price.inputPerM, "price_out" to price.outputPerM
            )
        }.toList()

    /** Key grup cadangan (Umum) ditaruh di belakang agar agent di VPS tidak macet bila grupnya gagal. */
    private suspend fun fallbackCandidates(groupId: String?, kind: ApiRouterEngine.Kind) =
        if (kind != ApiRouterEngine.Kind.CHAT || groupId == null) emptyList() else
            (context.applicationContext as NineDroidApplication).container.settingsRepository.current.fallbackGroupId
                ?.takeIf { it != groupId }?.let { router.orderedCandidates(it, kind).second.take(2) }.orEmpty()

    /** Kirim model & instruksi agent default ke VPS (dipakai jadwal kind=agent). */
    suspend fun pushDefaultConfig() {
        val agent = agents.getAll().firstOrNull { it.isDefault } ?: agents.getDefault() ?: return
        val eps = endpoints(agent.routerGroupId, maxTokens = agent.maxTokens)
        if (eps.isEmpty()) return
        val template = com.ninedroid.app.domain.agent.tools.AndroidScaffold.files("ZZAPPNAMEZZ", "zzpkg.zzapp.zzname", 26, "")
        api.pushAgentConfig(
            mapOf(
                "endpoints" to eps, "system" to agent.systemPrompt, "tz" to TimeZone.getDefault().id,
                "android_template" to template,
                "image_endpoints" to runCatching { endpoints(null, 3, ApiRouterEngine.Kind.IMAGE) }.getOrDefault(emptyList())
            ) + (context.applicationContext as NineDroidApplication).container.vpsSync.ntfyConfig()
        )
    }

    /** [atMillis] diisi = pesan terjadwal: VPS menjalankannya pada waktu itu (HP boleh mati). */
    suspend fun start(sessionId: String, agent: AgentProfileEntity, prompt: String, atMillis: Long? = null): String {
        val eps = endpoints(agent.routerGroupId, maxTokens = agent.maxTokens)
        require(eps.isNotEmpty()) { "Tidak ada API key aktif untuk agent ini" }
        runCatching { pushDefaultConfig() }
        val res = api.startTask(
            mapOf(
                "prompt" to prompt, "title" to prompt.lineSequence().first().take(60), "session_id" to sessionId,
                "workspace" to "tugas", "endpoints" to eps, "system" to agent.systemPrompt,
                "at" to (atMillis?.let { it / 1000.0 } ?: 0)
            )
        )
        val id = res.str("id") ?: error("Runner tidak mengembalikan id tugas")
        if (atMillis != null) return id
        prefs.edit().putString("t_$id", "$sessionId|${agent.emoji} ${agent.name}").apply()
        Scheduler.apply(context, true)
        return id
    }

    /** Ambil hasil tugas yang selesai & hasil jadwal baru. Mengembalikan jumlah hasil baru. */
    suspend fun sync(): Int = mutex.withLock {
        if (!api.isConnected()) return 0
        var n = 0
        for ((key, value) in prefs.all) {
            if (!key.startsWith("t_")) continue
            val id = key.removePrefix("t_")
            val (sessionId, who) = (value as? String ?: continue).split("|", limit = 2).let { it[0] to it.getOrElse(1) { "Agent" } }
            val t = try {
                api.task(id)
            } catch (e: Exception) {
                if (e.message?.contains("tidak ada") == true) prefs.edit().remove(key).apply()
                continue
            }
            val status = t.str("status")
            if (status == "running") continue
            chats.saveMessage(
                MessageEntity(
                    id = chats.newId(), sessionId = sessionId, role = MessageRole.ASSISTANT,
                    content = render(t), providerName = "VPS Runner", keyAlias = who
                )
            )
            prefs.edit().remove(key).apply()
            AgentRunService.notifyDone(context, "🖥️ Tugas VPS ${if (status == "done") "selesai" else "gagal"}", summary(t))
            n++
        }
        // Hasil jadwal (⏰) masuk ke chat khusus "Jadwal VPS".
        val since = prefs.getLong("sched_seen", System.currentTimeMillis() / 1000 - 3600).toDouble()
        val list = runCatching { api.tasks().objs("tasks") }.getOrDefault(emptyList())
        val fresh = list.filter { it.str("source") == "schedule" && it.str("status") != "running" && it.num("finished") > since }
            .sortedBy { it.num("finished") }
        for (s in fresh) {
            val full = runCatching { api.task(s.str("id").orEmpty()) }.getOrNull() ?: continue
            val session = prefs.getString("sched_session", null)?.let { chats.getSession(it) }
                ?: chats.createSession("⏰ Jadwal VPS", agents.getAll().firstOrNull { it.isDefault }?.id).also { prefs.edit().putString("sched_session", it.id).apply() }
            chats.saveMessage(
                MessageEntity(id = chats.newId(), sessionId = session.id, role = MessageRole.ASSISTANT, content = render(full), providerName = "VPS Runner")
            )
            AgentRunService.notifyDone(context, full.str("title") ?: "Jadwal VPS", summary(full))
            prefs.edit().putLong("sched_seen", s.num("finished").toLong() + 1).apply()
            n++
        }
        if (fresh.isEmpty() && list.isNotEmpty() && !prefs.contains("sched_seen")) {
            prefs.edit().putLong("sched_seen", System.currentTimeMillis() / 1000).apply()
        }
        n
    }

    private fun summary(t: kotlinx.serialization.json.JsonObject): String =
        (t.str("result")?.takeIf { it.isNotBlank() } ?: t.str("error").orEmpty())
            .replace(Regex("[*_`#>]"), "").trim().take(180).ifBlank { "Selesai" }

    private fun render(t: kotlinx.serialization.json.JsonObject): String = buildString {
        val ok = t.str("status") == "done"
        append(if (ok) "🖥️ **Dikerjakan di VPS** · " else "🖥️ **Tugas VPS gagal** · ")
        append(t.str("title").orEmpty()).append("\n\n")
        if (ok) append(t.str("result").orEmpty()) else append("Error: ").append(t.str("error").orEmpty())
        val steps = t.objs("steps").filter { it.str("type") == "tool" }
        if (steps.isNotEmpty()) {
            append("\n\n_Langkah di VPS (${steps.size}):_ ")
            append(steps.takeLast(12).joinToString(" → ") { it.str("name").orEmpty() })
        }
    }

    object Scheduler {
        private const val WORK = "ninedroid-vps-tasks"
        fun apply(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK)
                return
            }
            val req = PeriodicWorkRequestBuilder<VpsTaskWorker>(15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            wm.enqueueUniquePeriodicWork(WORK, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

/** Mengecek tugas VPS & hasil jadwal secara berkala walau aplikasi ditutup. */
class VpsTaskWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as NineDroidApplication).container
        runCatching { container.vpsTasks.sync() }
        runCatching { container.remoteChat.syncPending() }
        runCatching { container.vpsSync.sync() }
        runCatching { refreshVpsWidget(applicationContext, container.runnerApi) }
        return Result.success()
    }
}


/** Perbarui widget "Status VPS" (hanya bila dipasang di layar utama). */
suspend fun refreshVpsWidget(context: Context, api: RunnerApi) {
    if (!com.ninedroid.app.system.VpsStatusWidget.installed(context)) return
    if (api.conn() == null) {
        com.ninedroid.app.system.VpsStatusWidget.save(context, "🖥️ VPS belum tersambung", "Sambungkan di Pengaturan → VPS Runner")
        return
    }
    val info = runCatching { api.info() }.getOrNull()
    if (info == null) {
        com.ninedroid.app.system.VpsStatusWidget.save(context, "🔴 VPS tidak terjangkau", "Cek tunnel: 9runner status")
        return
    }
    val running = runCatching { api.tasks().objs("tasks").count { it.str("status") == "running" } }.getOrDefault(0)
    val mem = info.obj("mem")
    val total = mem?.long("total") ?: 0L
    val ram = if (total > 0) ((total - (mem?.long("available") ?: 0L)) * 100 / total) else 0
    val disk = info.obj("disk")
    val free = (disk?.long("free") ?: 0L) / 1_073_741_824
    val time = java.text.SimpleDateFormat("HH.mm", java.util.Locale("id", "ID")).format(java.util.Date())
    com.ninedroid.app.system.VpsStatusWidget.save(
        context,
        if (running > 0) "🟢 VPS · $running tugas berjalan" else "🟢 VPS online",
        "RAM $ram% · disk kosong $free GB · $time"
    )
}
