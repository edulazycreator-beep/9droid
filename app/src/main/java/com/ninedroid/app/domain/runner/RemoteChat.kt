package com.ninedroid.app.domain.runner

import android.content.Context
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.ChatSessionEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.data.repository.AgentRepository
import com.ninedroid.app.data.repository.CanvasStore
import com.ninedroid.app.data.repository.ChatRepository
import com.ninedroid.app.data.repository.MemoryStore
import com.ninedroid.app.data.repository.SettingsRepository
import com.ninedroid.app.data.repository.SkillStore
import com.ninedroid.app.domain.agent.AgentOrchestrator
import com.ninedroid.app.domain.agent.AgentStep
import com.ninedroid.app.domain.agent.AgentSteps
import com.ninedroid.app.domain.agent.tools.CanvasTool
import com.ninedroid.app.domain.attachments.Attachment
import com.ninedroid.app.domain.attachments.AttachmentJson
import com.ninedroid.app.domain.attachments.AttachmentKind
import com.ninedroid.app.domain.attachments.AttachmentStore
import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.system.AgentRunService
import com.ninedroid.app.system.AppVisibility
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Mode VPS: seluruh pekerjaan chat dijalankan agent di VPS Runner.
 * HP hanya mengirim pesan, menampilkan progres, menjawab izin/pertanyaan, lalu menyimpan hasil.
 * Pekerjaan tetap berjalan walau aplikasi ditutup; hasilnya diambil saat aplikasi dibuka / oleh worker.
 */
class RemoteChat(
    private val context: Context,
    private val api: RunnerApi,
    private val http: OkHttpClient,
    private val chats: ChatRepository,
    private val agents: AgentRepository,
    private val settings: SettingsRepository,
    private val orchestrator: AgentOrchestrator,
    private val vps: VpsTasks,
    private val skills: SkillStore,
    private val memory: MemoryStore,
    private val canvases: CanvasStore,
    private val attachments: AttachmentStore,
    private val github: GitHubApi,
    private val tools: com.ninedroid.app.data.repository.ToolsRepository,
    private val oauth: com.ninedroid.app.domain.agent.mcp.McpOAuth,
    private val knowledge: com.ninedroid.app.domain.knowledge.KnowledgeStore,
    private val elevenKey: () -> String? = { null }
) {
    private val prefs = context.getSharedPreferences("ninedroid_remote_chat", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    suspend fun enabled(): Boolean = settings.current.vpsMode && api.isConnected()

    /** Run yang sedang berjalan untuk sesi ini (bila ada). */
    fun pendingFor(sessionId: String): String? =
        prefs.all.entries.firstOrNull { it.key.startsWith("r_") && it.value == sessionId }?.key?.removePrefix("r_")

    fun hasPending(): Boolean = prefs.all.keys.any { it.startsWith("r_") }

    suspend fun start(
        session: ChatSessionEntity,
        agent: AgentProfileEntity,
        history: List<MessageEntity>,
        input: String,
        deepThinkRequested: Boolean,
        resume: Boolean = false
    ): String {
        // Berpikir dalam otomatis untuk tugas besar (sama seperti di HP).
        val deepThink = deepThinkRequested || com.ninedroid.app.domain.agent.TaskClassifier.isHeavy(input)
        // Jendela konteks tiap endpoint ikut dikirim: runner memakai jendela model yang benar-benar melayani (ala Hermes).
        val eps = vps.endpoints(agent.routerGroupId, max = 5, maxTokens = agent.maxTokens).map { ep ->
            val w = (ep["model"] as? String)?.takeIf { com.ninedroid.app.domain.pricing.PricingCatalog.isKnown(it) }
                ?.let { com.ninedroid.app.domain.pricing.PricingCatalog.contextWindow(it) } ?: 0
            if (w > 0) ep + ("context_window" to w) else ep
        }
        require(eps.isNotEmpty()) { "Tidak ada API key aktif untuk agent ini" }
        val visible = agents.getVisible()
        val s = settings.current
        val mode = if (session.id in s.autoApproveSessions) "full" else s.approvalMode
        val body = mapOf(
            "session_id" to session.id,
            "input" to input,
            "resume" to resume,
            "workspace" to Workspaces.forSession(session.id),
            "legacy_workspace" to Workspaces.legacy(session.id),
            "agent" to mapOf(
                "name" to agent.name, "emoji" to agent.emoji,
                // Skill tidak lagi ditempel penuh: hanya daftar di instruksi, isi dimuat agent lewat load_skill (ala Hermes).
                "system" to orchestrator.remoteSystemPrompt(agent, session.summary, session.id, deepThink, input),
                "max_iterations" to agent.maxIterations.coerceIn(1, s.maxAgentIterations.coerceIn(1, 50)),
                "temperature" to agent.temperature
            ),
            "agents" to visible.map {
                mapOf(
                    "name" to it.name, "emoji" to it.emoji, "system" to it.systemPrompt + skills.playbookPointer(it.name),
                    "role" to it.systemPrompt.substringBefore('\n').take(140),
                    "max_iterations" to it.maxIterations, "temperature" to it.temperature
                )
            },
            "history" to history.filter { !it.isError && it.content.isNotBlank() && it.role != MessageRole.SYSTEM }
                .takeLast(30)
                .map { mapOf("role" to if (it.role == MessageRole.USER) "user" else "assistant", "content" to it.content.take(20_000)) },
            "endpoints" to eps,
            "image_endpoints" to runCatching { vps.endpoints(null, 3, com.ninedroid.app.domain.router.ApiRouterEngine.Kind.IMAGE) }.getOrDefault(emptyList()),
            // Model cepat (grup Ringan) untuk sub-agent Penjelajah & pemadatan konteks; kosong = runner memilih endpoint tercepat.
            "explore_endpoints" to (agent.lightRouterGroupId ?: s.utilityGroupId)?.let { gid ->
                runCatching { vps.endpoints(gid, 3) }.getOrDefault(emptyList())
            }.orEmpty(),
            "github_token" to runCatching { github.requireToken() }.getOrNull(),
            "approval_mode" to mode,
            "auto_rounds" to s.autoContinueRounds,
            "budget_usd" to s.budgetPerReplyUsd,
            "deep_think" to deepThink,
            // Jalur cepat (pertanyaan ringan tanpa tool) & utamakan penyedia tercepat.
            "fast" to (!deepThink && !resume && s.fastPath && com.ninedroid.app.domain.agent.FastPath.isSimple(
                input, false, history.lastOrNull { it.role == MessageRole.ASSISTANT && !it.isError }?.content
            )),
            "prefer_fast" to s.preferFast,
            // Verifikasi: Langsung = pintar (hanya bila kode diubah & belum dibuktikan), Hati-hati = penuh, Cepat = mati.
            "verify" to when (s.workMode) { "fast" -> "off"; "thorough" -> "full"; else -> "smart" },
            "unlimited" to (s.unlimitedSteps && s.workMode != "thorough"),
            "context_window" to contextWindowFor(eps),
            // Gambar: tanpa model gambar di router → SD lokal gratis di VPS (otomatis).
            "image_prefer" to if (s.workMode == "fast") "local" else "auto",
            // Tool ElevenLabs di VPS (key hanya disimpan di memori run, tidak ditulis ke disk).
            "elevenlabs_key" to elevenKey(),
            "elevenlabs_voice" to s.voiceName.takeIf { it.startsWith("el:") }?.removePrefix("el:"),
            "memory_enabled" to (s.memoryEnabled && !com.ninedroid.app.data.repository.FolderStore.isIncognito(session.id)),
            "skills" to skills.all().map { mapOf("name" to it.name, "instructions" to it.instructions) },
            "mcp_servers" to withContext(Dispatchers.IO) { runCatching { mcpServersFor(agent) }.getOrDefault(emptyList()) },
            "knowledge" to withContext(Dispatchers.IO) { runCatching { knowledge.exportChunks(agent.id) }.getOrDefault(emptyList()) },
            "canvases" to canvases.forSession(session.id).takeLast(6).map {
                mapOf("id" to it.id, "title" to it.title, "type" to it.type, "language" to it.language,
                    "content" to canvases.content(it.id).orEmpty().take(400_000))
            }
        )
        val id = api.rpc("POST", "/api/chat/run", body).str("id") ?: error("Runner tidak mengembalikan id")
        prefs.edit().putString("r_$id", session.id).apply()
        VpsTasks.Scheduler.apply(context, true)
        return id
    }

    /** Server MCP milik agent (selain VPS Runner) beserta header login & daftar tool-nya. */
    /** Jendela konteks terkecil dari model yang mungkin dipakai (0 = tidak diketahui → runner memakai 128 rb token). */
    private fun contextWindowFor(eps: List<Map<String, Any?>>): Int =
        eps.mapNotNull { ep ->
            (ep["model"] as? String)?.takeIf { com.ninedroid.app.domain.pricing.PricingCatalog.isKnown(it) }
                ?.let { com.ninedroid.app.domain.pricing.PricingCatalog.contextWindow(it) }
        }.firstOrNull() ?: 0

    private suspend fun mcpServersFor(agent: AgentProfileEntity): List<Map<String, Any?>> {
        val wanted = agent.toolList().filter { it.startsWith("mcp:") }.map { it.removePrefix("mcp:") }.toSet()
        return tools.getMcpServers().filter { it.enabled && it.id in wanted && it.id != RunnerConnector.SERVER_ID }.map { s ->
            val headers = com.ninedroid.app.data.repository.ProviderRepository.parseHeaderLines(s.headers).toMutableMap()
            oauth.authorizationHeader(s.id)?.let { headers["Authorization"] = it }
            mapOf(
                "name" to s.name, "url" to s.url.trim(), "headers" to headers,
                "tools" to com.ninedroid.app.data.repository.ToolJson.decodeMcpTools(s.toolsJson).map {
                    mapOf("name" to it.name, "description" to it.description, "inputSchema" to it.inputSchema, "readOnly" to it.readOnly)
                }
            )
        }
    }

    /** Buang run (mis. sebelum dikerjakan ulang di HP). */
    suspend fun discard(runId: String) {
        prefs.edit().remove("r_$runId").remove("n_$runId").apply()
        runCatching { api.rpc("POST", "/api/chat/runs/$runId/ack", emptyMap<String, Any?>()) }
    }

    /** null = tidak berubah sejak [rev]. */
    suspend fun poll(runId: String, rev: Long?, textLen: Int? = null, textWake: Boolean = true): JsonObject? {
        // wait=20: server menahan permintaan sampai ada perubahan (long-poll) — jauh lebih hemat kuota tunnel.
        // tl: minta hanya potongan teks baru sejak posisi ini; textwake=0: teks sudah datang lewat stream.
        val q = rev?.let {
            buildMap {
                put("rev", it.toString()); put("wait", "20")
                textLen?.let { n -> put("tl", n.toString()) }
                if (!textWake) put("textwake", "0")
            }
        } ?: emptyMap()
        val r = api.rpc("GET", "/api/chat/runs/$runId", query = q)
        return if (r.bool("unchanged")) null else r
    }

    /** Stream teks live (SSE). false = runner lama tanpa stream. */
    suspend fun stream(runId: String, fromText: Int, fromThink: Int, onEvent: (String, JsonObject) -> Unit): Boolean =
        api.events("/api/chat/runs/$runId/stream", mapOf("from" to fromText.toString(), "tfrom" to fromThink.toString()), onEvent)

    suspend fun respond(runId: String, answer: String?) {
        api.rpc("POST", "/api/chat/runs/$runId/respond", mapOf("answer" to answer))
    }

    /** Kirim arahan ke agent VPS yang sedang bekerja (dibaca di langkah berikutnya). */
    suspend fun steer(runId: String, text: String) {
        api.rpc("POST", "/api/chat/runs/$runId/steer", body = mapOf("text" to text))
    }

    suspend fun cancel(runId: String) {
        runCatching { api.rpc("POST", "/api/chat/runs/$runId/cancel", emptyMap<String, Any?>()) }
    }

    fun steps(run: JsonObject): List<AgentStep> =
        runCatching { AgentSteps.decode(run["steps"].toString()) }.getOrDefault(emptyList())

    fun isFinished(run: JsonObject) = run.str("status") in setOf("done", "error", "cancelled")

    /** Simpan hasil run ke chat (pesan, gambar, kanvas, ingatan). Aman dipanggil berkali-kali. */
    suspend fun finalize(runId: String, run: JsonObject): Boolean = mutex.withLock {
        val sessionId = prefs.getString("r_$runId", null) ?: return false
        val status = run.str("status")
        // Log aktivitas: langkah VPS yang mengubah sesuatu.
        runCatching {
            steps(run).filter { it.type == com.ninedroid.app.domain.agent.StepType.TOOL_CALL && it.title in com.ninedroid.app.system.ActivityLog.VPS_WRITE }
                .forEach { st ->
                    com.ninedroid.app.system.ActivityLog.record(
                        "VPS", st.title, (st.input ?: "").replace(Regex("\\s+"), " ").take(300),
                        st.status != com.ninedroid.app.domain.agent.StepStatus.ERROR, sessionId
                    )
                }
        }
        val atts = mutableListOf<Attachment>()
        // Gambar hasil generate_image di VPS.
        for (im in run.objs("images")) {
            runCatching {
                val url = api.rpc("GET", "/api/link", query = mapOf("ws" to im.str("ws").orEmpty(), "path" to im.str("path").orEmpty())).str("url")!!
                val bytes = withContext(Dispatchers.IO) {
                    http.newCall(Request.Builder().url(url).header("ngrok-skip-browser-warning", "1").build()).execute().use { it.body!!.bytes() }
                }
                atts += attachments.saveGenerated(bytes, "image/png", im.str("prompt") ?: "gambar")
            }
        }
        // Audio hasil tool elevenlabs di VPS.
        for (au in run.objs("audio")) {
            runCatching {
                val url = api.rpc("GET", "/api/link", query = mapOf("ws" to au.str("ws").orEmpty(), "path" to au.str("path").orEmpty())).str("url")!!
                val bytes = withContext(Dispatchers.IO) {
                    http.newCall(Request.Builder().url(url).header("ngrok-skip-browser-warning", "1").build()).execute().use { it.body!!.bytes() }
                }
                atts += attachments.saveAudio(bytes, au.str("name") ?: "audio")
            }
        }
        // Kanvas.
        for (c in run.objs("canvas_ops")) {
            val meta = canvases.upsert(
                c.str("id").orEmpty(), c.str("title").orEmpty(),
                c.str("type")?.takeIf { it != "markdown" } ?: if (CanvasStore.looksLikePlayground(c.str("content").orEmpty().take(120))) "playground" else "markdown",
                c.str("language").orEmpty(), c.str("content").orEmpty(), sessionId
            )
            atts += Attachment(
                id = "canvas-${meta.id}", kind = AttachmentKind.TEXT, name = "${meta.title}${CanvasTool.SUFFIX}",
                mime = "application/x-9droid-canvas", path = canvases.metaFile(meta.id).absolutePath, sizeBytes = 0
            )
        }
        // Ingatan.
        // Skill yang dibuat/diperbarui agent (sudah disetujui pengguna di VPS).
        for (op in run.objs("skill_ops")) {
            runCatching {
                val name = op.str("name").orEmpty()
                when (op.str("action")) {
                    "create" -> skills.upsert(null, com.ninedroid.app.data.repository.SkillStore.Skill(
                        name, op.str("description").orEmpty(), op.str("instructions").orEmpty()))
                    "patch" -> skills.find(name)?.let { cur ->
                        skills.upsert(cur.name, cur.copy(instructions = cur.instructions.replaceFirst(op.str("old_text").orEmpty(), op.str("new_text").orEmpty())))
                    }
                }
            }
        }
        if (!com.ninedroid.app.data.repository.FolderStore.isIncognito(sessionId)) for (m in run.objs("memory_ops")) {
            runCatching {
                when (m.str("action")) {
                    "save" -> memory.add(m.str("text").orEmpty())
                    "update" -> memory.update(m.str("id").orEmpty(), m.str("text").orEmpty())
                    "delete" -> memory.remove(m.str("id").orEmpty())
                }
            }
        }
        // Terputus (runner restart / semua model sempat gagal): lanjut otomatis dari checkpoint, maks 2x berturut-turut.
        val tries = prefs.getInt("auto_$sessionId", 0)
        val autoResume = status == "error" && run.bool("auto_resume") && tries < 2
        val usage = run.obj("usage")
        val text = if (autoResume) (run.str("text").orEmpty() + "\n\n_🔁 Terputus (${run.str("error").orEmpty().take(90)}). Melanjutkan otomatis dari checkpoint…_").trim()
        else when (status) {
            "done" -> run.str("text").orEmpty()
            "cancelled" -> (run.str("text").orEmpty() + "\n\n_⏹ Dihentikan oleh pengguna._").trim()
            else -> run.str("error") ?: "Gagal di VPS"
        }
        chats.saveMessage(
            MessageEntity(
                id = chats.newId(), sessionId = sessionId, role = MessageRole.ASSISTANT,
                content = text.ifBlank { "_(Model tidak mengembalikan teks)_" },
                stepsJson = run["steps"]?.toString() ?: "[]",
                providerName = "VPS",
                keyAlias = run.str("model"),
                model = run.str("model"),
                costMicros = (run.num("cost_usd") * 1_000_000).toLong(),
                promptTokens = usage?.long("prompt")?.toInt() ?: 0,
                completionTokens = usage?.long("completion")?.toInt() ?: 0,
                attachmentsJson = AttachmentJson.encode(atts),
                isError = status == "error" && !autoResume
            )
        )
        prefs.edit().remove("r_$runId").remove("n_$runId").apply()
        if (autoResume) {
            val next = runCatching {
                val session = chats.getSession(sessionId)!!
                val agent = session.agentProfileId?.let { agents.get(it) } ?: agents.getDefault()!!
                val history = chats.getMessages(sessionId).filter { !it.isError }
                start(session, agent, history.drop(session.summarizedCount.coerceAtMost(history.size)), "lanjutkan", false, resume = true)
            }.getOrNull()
            if (next != null) {
                prefs.edit().putInt("auto_$sessionId", tries + 1).putString("next_$runId", next).apply()
                runCatching { api.rpc("POST", "/api/chat/runs/$runId/ack", emptyMap<String, Any?>()) }
                return@withLock true
            }
        } else prefs.edit().remove("auto_$sessionId").apply()
        runCatching { api.rpc("POST", "/api/chat/runs/$runId/ack", emptyMap<String, Any?>()) }
        if (!AppVisibility.foreground) {
            AgentRunService.notifyDone(
                context, if (status == "done") "🖥️ Agent selesai di VPS" else "🖥️ Pekerjaan VPS berhenti",
                text.replace(Regex("[*_`#>]"), "").trim().take(180).ifBlank { "Selesai" }
            )
        }
        true
    }

    /** Run lanjutan yang otomatis dibuat setelah [runId] terputus (sekali baca). */
    fun resumedRun(runId: String): String? =
        prefs.getString("next_$runId", null)?.also { prefs.edit().remove("next_$runId").apply() }

    /** Dipanggil worker / saat aplikasi dibuka: ambil hasil yang selesai & beri tahu bila butuh izin. */
    suspend fun syncPending(skip: String? = null): Int {
        if (!hasPending() || !api.isConnected()) return 0
        var n = 0
        for (key in prefs.all.keys.filter { it.startsWith("r_") }) {
            val id = key.removePrefix("r_")
            if (id == skip) continue
            val run = try {
                poll(id, null)
            } catch (e: Exception) {
                if (e.message?.contains("tidak ada") == true) prefs.edit().remove(key).apply()
                continue
            } ?: continue
            if (isFinished(run)) {
                if (finalize(id, run)) n++
            } else if (run.str("status")?.startsWith("waiting") == true) {
                val since = run.obj("pending")?.num("since")?.toLong() ?: 0
                if (prefs.getLong("n_$id", 0) != since && !AppVisibility.foreground) {
                    prefs.edit().putLong("n_$id", since).apply()
                    val p = run.obj("pending")
                    AgentRunService.notifyDone(
                        context,
                        if (p?.str("kind") == "approval") "🖥️ Agent VPS butuh izin" else "🖥️ Agent VPS bertanya",
                        (p?.str("summary") ?: p?.str("question") ?: "Buka 9droid untuk menjawab").take(180)
                    )
                }
            }
        }
        return n
    }
}

/** Akses generik ke API runner untuk kelas di paket yang sama. */
internal suspend fun RunnerApi.rpc(method: String, path: String, body: Map<String, Any?>? = null, query: Map<String, String> = emptyMap()): JsonObject =
    rawCall(method, path, query, body)
