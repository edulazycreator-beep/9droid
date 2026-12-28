package com.ninedroid.app.ui.screens.chat

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.ChatSessionEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.di.AppContainer
import com.ninedroid.app.domain.agent.AgentListener
import com.ninedroid.app.domain.agent.AgentStep
import com.ninedroid.app.domain.agent.StepStatus
import com.ninedroid.app.domain.agent.StepType
import com.ninedroid.app.system.AgentRunService
import com.ninedroid.app.domain.agent.tools.ChatSessionScope
import com.ninedroid.app.domain.agent.AgentSteps
import com.ninedroid.app.domain.agent.ConversationSummarizer
import com.ninedroid.app.data.repository.SkillStore
import com.ninedroid.app.domain.agent.tools.UserAsker
import com.ninedroid.app.domain.agent.tools.UserAskScope
import com.ninedroid.app.domain.agent.tools.UserQuestion
import com.ninedroid.app.domain.agent.TokenEstimator
import com.ninedroid.app.domain.agent.tools.ApprovalRequest
import com.ninedroid.app.domain.agent.tools.ToolApprover
import com.ninedroid.app.domain.attachments.Attachment
import com.ninedroid.app.domain.attachments.AttachmentKind
import com.ninedroid.app.domain.attachments.AttachmentJson
import com.ninedroid.app.domain.router.RouteInfo
import com.ninedroid.app.domain.runner.bool
import com.ninedroid.app.domain.runner.rpc
import com.ninedroid.app.domain.runner.arr
import com.ninedroid.app.domain.runner.obj
import com.ninedroid.app.domain.runner.str
import com.ninedroid.app.domain.runner.num
import com.ninedroid.app.domain.runner.long
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class StreamingState(
    val active: Boolean = false,
    val text: String = "",
    val reasoning: String = "",
    val steps: List<AgentStep> = emptyList(),
    val route: RouteInfo? = null,
    val iteration: Int = 0,
    /** Status tambahan, mis. "Meringkas riwayat…". */
    val status: String? = null,
    /** Tool yang sedang "diketik" model (mis. isi file yang ditulis) — tampil live seperti Claude Code. */
    val liveTool: LiveTool? = null
)

data class LiveTool(val name: String, val path: String?, val preview: String, val chars: Int)

private fun JsonObjectLive(o: kotlinx.serialization.json.JsonObject?): LiveTool? =
    o?.str("name")?.takeIf { it.isNotBlank() }?.let { LiveTool(it, o.str("path"), o.str("preview").orEmpty(), o.num("chars").toInt()) }

/** Gabungkan potongan stream ke teks: offset dari server menjamin urutan tetap benar walau ada potongan terlambat. */
private fun spliceAt(cur: String, offset: Int, delta: String): String =
    if (offset <= 0) delta else cur.take(offset.coerceAtMost(cur.length)) + delta

/** Permintaan persetujuan tool yang sedang menunggu jawaban pengguna. */
data class PendingApproval(val request: ApprovalRequest)

enum class ApprovalChoice { ALLOW_ONCE, ALLOW_SESSION, ALLOW_SCOPE, DENY }

/** Pertanyaan pilihan dari agent yang menunggu jawaban pengguna. */
data class PendingQuestion(val question: UserQuestion)

private data class LocalState(
    val sessionId: String? = null,
    val selectedAgentId: String? = null,
    val streaming: StreamingState = StreamingState(),
    val error: String? = null,
    val attachments: List<Attachment> = emptyList(),
    val importing: Boolean = false,
    val approval: PendingApproval? = null,
    val searchQuery: String = "",
    val searchHits: Set<String>? = null,
    val notice: String? = null,
    val question: PendingQuestion? = null,
    val deepThink: Boolean = false,
    val planFirst: Boolean = false,
    /** Chat yang baru dihapus dan masih bisa diurungkan (disembunyikan dulu, dihapus permanen setelah jeda). */
    val pendingDelete: Set<String> = emptySet(),
    val undoSessionId: String? = null,
    /** Chat baru berikutnya dibuat sebagai chat samaran. */
    val incognitoNext: Boolean = false
)

/** Penanda akhir jawaban "mode rencana" — memunculkan tombol Jalankan / Ubah rencana. */
const val PLAN_MARKER = "⟦RENCANA⟧"

/** Keadaan satu pekerjaan agent (per chat) yang ditampilkan saat chat itu dibuka. */
data class SlotState(
    val streaming: StreamingState = StreamingState(),
    val approval: PendingApproval? = null,
    val question: PendingQuestion? = null
)

/**
 * Satu pekerjaan agent untuk satu chat. Beberapa chat bisa bekerja bersamaan; pindah chat tidak menghentikan
 * pekerjaan. Dibawa di coroutine context supaya kode agent tahu sedang menulis ke chat yang mana.
 */
class RunSlot(val sessionId: String) : kotlin.coroutines.AbstractCoroutineContextElement(RunSlot) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<RunSlot>

    val flow = MutableStateFlow(SlotState())
    val value: SlotState get() = flow.value
    fun update(f: (SlotState) -> SlotState) = flow.update(f)

    @Volatile var job: Job? = null
    @Volatile var approvalDeferred: CompletableDeferred<ApprovalChoice>? = null
    @Volatile var questionDeferred: CompletableDeferred<String?>? = null
    @Volatile var userStopped = false
    @Volatile var steerInbox: com.ninedroid.app.domain.agent.SteerInbox? = null
    @Volatile var remoteRun: String? = null
    /** Dikerjakan di HP (dihitung dalam batas tugas bersamaan). */
    @Volatile var onDevice = false
    @Volatile var running = false
    val startedAt = System.currentTimeMillis()
}

/** Ringkasan pekerjaan yang sedang berjalan (untuk Riwayat & panel "Sedang berjalan"). */
data class ActiveRun(
    val sessionId: String,
    val status: String,
    val steps: Int,
    val waiting: Boolean,
    val remote: Boolean,
    val startedAt: Long
)

data class ChatUiState(
    val activeRuns: Map<String, ActiveRun> = emptyMap(),
    val unseen: Set<String> = emptySet(),
    val sessions: List<ChatSessionEntity> = emptyList(),
    val pendingDelete: Set<String> = emptySet(),
    val currentSession: ChatSessionEntity? = null,
    val messages: List<MessageEntity> = emptyList(),
    val agents: List<AgentProfileEntity> = emptyList(),
    val selectedAgent: AgentProfileEntity? = null,
    val streaming: StreamingState = StreamingState(),
    val error: String? = null,
    val showRouteBadge: Boolean = true,
    val hasKeys: Boolean = true,
    val routerGroupName: String? = null,
    val attachments: List<Attachment> = emptyList(),
    val importingAttachment: Boolean = false,
    val approval: PendingApproval? = null,
    /** Estimasi token konteks yang akan dikirim (riwayat + ringkasan). */
    val contextTokens: Int = 0,
    val searchQuery: String = "",
    /** Sesi yang cocok dengan pencarian (judul atau isi pesan). */
    val filteredSessions: List<ChatSessionEntity> = emptyList(),
    val speakingMessageId: String? = null,
    /** id -> nama router group, untuk "Buat ulang dengan…". */
    val routerGroups: Map<String, String> = emptyMap(),
    val notice: String? = null,
    val question: PendingQuestion? = null,
    val deepThink: Boolean = false,
    val planFirst: Boolean = false,
    /** Untuk saran perintah "/" di kolom chat. */
    val skills: List<SkillStore.Skill> = emptyList(),
    /** Mode VPS aktif (runner terhubung & Mode VPS menyala). */
    val vpsActive: Boolean = false,
    /** Kesehatan koneksi VPS dari panggilan terakhir (hijau/merah/abu di bawah kolom input). */
    val vpsHealth: com.ninedroid.app.domain.runner.RunnerApi.Health = com.ninedroid.app.domain.runner.RunnerApi.Health.UNKNOWN,
    /** Chat yang diarsipkan (disembunyikan dari Riwayat, tidak dihapus). */
    val archived: Set<String> = emptySet(),
    /** Chat yang dibuka (atau chat baru berikutnya) adalah chat samaran. */
    val incognito: Boolean = false,
    /** Saran pesan lanjutan untuk jawaban terakhir. */
    val followUps: List<String> = emptyList()
)

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(private val container: AppContainer) : ViewModel() {

    private val chatRepo = container.chatRepository
    private val agentRepo = container.agentRepository
    private val local = MutableStateFlow(LocalState(selectedAgentId = container.settingsRepository.current.lastAgentId))
    /** Pekerjaan pra-run (sebelum chat punya slot), mis. membuat sesi & memilih agent. */
    private var job: Job? = null
    private val slots = MutableStateFlow<Map<String, RunSlot>>(emptyMap())
    /** Chat yang selesai dikerjakan saat tidak dibuka → titik "jawaban baru" di Riwayat. */
    private val unseen = MutableStateFlow<Set<String>>(emptySet())

    private fun currentSlot(): RunSlot? = local.value.sessionId?.let { slots.value[it] }
    private fun isBusy(): Boolean = currentSlot() != null

    private val currentSlotState = combine(local.map { it.sessionId }.distinctUntilChanged(), slots) { sid, m -> sid?.let { m[it] } }
        .distinctUntilChanged()
        .flatMapLatest { it?.flow ?: flowOf(SlotState()) }

    private val activeRunsFlow = slots.flatMapLatest { m ->
        if (m.isEmpty()) flowOf(emptyMap())
        else combine(m.values.map { slot ->
            slot.flow.map { st ->
                ActiveRun(
                    sessionId = slot.sessionId,
                    status = when {
                        st.approval != null -> "Menunggu izinmu"
                        st.question != null -> "Menunggu jawabanmu"
                        else -> st.streaming.status?.takeIf { it.isNotBlank() } ?: if (st.streaming.text.isNotEmpty()) "Menulis jawaban" else "Mengerjakan"
                    },
                    steps = st.streaming.steps.size,
                    waiting = st.approval != null || st.question != null,
                    remote = !slot.onDevice,
                    startedAt = slot.startedAt
                )
            }.distinctUntilChanged()
        }) { arr -> arr.associateBy { it.sessionId } }
    }.distinctUntilChanged()

    /** Keadaan lokal + pekerjaan chat yang sedang dibuka (streaming/izin/pertanyaan). */
    private val viewLocal = combine(local, currentSlotState) { st, slot ->
        st.copy(streaming = slot.streaming, approval = slot.approval, question = slot.question)
    }
    private val sessionAllowedTools = mutableSetOf<String>()

    private val messagesFlow = local
        .map { it.sessionId }
        .distinctUntilChanged()
        .flatMapLatest { id -> id?.let { chatRepo.messages(it) } ?: flowOf(emptyList()) }

    private val flags = combine(container.folderStore.archived, container.folderStore.incognito) { a, i -> a to i }

    /** id pesan jawaban → saran lanjutan. */
    private val followUpsFlow = MutableStateFlow<Pair<String, List<String>>?>(null)
    private val followAsked = mutableSetOf<String>()

    private data class ViewBits(
        val local: LocalState,
        val runs: Map<String, ActiveRun>,
        val unseen: Set<String>,
        val flags: Pair<Set<String>, Set<String>>,
        val followUps: Pair<String, List<String>>?
    )

    private val extras = combine(
        container.settingsRepository.settings,
        container.providerRepository.keys,
        container.providerRepository.groups,
        container.tts.speakingId,
        combine(container.skillStore.skills, container.toolsRepository.mcpServers, container.runnerApi.health) { sk, servers, h ->
            Triple(sk, servers.any { it.id == com.ninedroid.app.domain.runner.RunnerConnector.SERVER_ID && it.enabled }, h)
        }
    ) { s, k, g, speaking, skv ->
        Extras(s.showRouteBadge, k.isNotEmpty(), g.associate { it.id to it.name }, speaking, skv.first, s.vpsMode && skv.second && !s.guestMode && !(s.offlineOnly && container.offlineLlm.ready), skv.third)
    }

    private data class Extras(
        val showBadge: Boolean,
        val hasKeys: Boolean,
        val groupNames: Map<String, String>,
        val speakingId: String?,
        val skills: List<SkillStore.Skill>,
        val vpsActive: Boolean,
        val vpsHealth: com.ninedroid.app.domain.runner.RunnerApi.Health
    )

    val state: StateFlow<ChatUiState> = combine(
        chatRepo.sessions,
        messagesFlow,
        agentRepo.agents,
        combine(viewLocal, activeRunsFlow, unseen, flags, followUpsFlow) { a, b, c, d, e -> ViewBits(a, b, c, d, e) },
        extras
    ) { allSessions0, messages, agents, bits, extra ->
        val st = bits.local
        val runs = bits.runs
        val unseenIds = bits.unseen
        val (archivedIds, incognitoIds) = bits.flags
        val allSessions = if (st.pendingDelete.isEmpty()) allSessions0 else allSessions0.filter { it.id !in st.pendingDelete }
        // Chat samaran tidak pernah tampil di Riwayat.
        val sessions = if (incognitoIds.isEmpty()) allSessions else allSessions.filter { it.id !in incognitoIds }
        // Kunci daftar harus unik: pesan ganda (mis. hasil sinkron VPS) membuat LazyColumn crash.
        @Suppress("NAME_SHADOWING") val messages = messages.distinctBy { it.id }
        val selected = agents.firstOrNull { it.id == st.selectedAgentId }
            ?: agents.firstOrNull { it.isDefault }
            ?: agents.firstOrNull()
        val session = allSessions.firstOrNull { it.id == st.sessionId }
        val pending = messages.drop(session?.summarizedCount ?: 0)
        val q = st.searchQuery.trim().lowercase()
        ChatUiState(
            activeRuns = runs,
            unseen = unseenIds,
            sessions = sessions,
            pendingDelete = st.pendingDelete,
            currentSession = session,
            messages = messages,
            agents = agents,
            selectedAgent = selected,
            streaming = st.streaming,
            error = st.error,
            showRouteBadge = extra.showBadge,
            hasKeys = extra.hasKeys,
            routerGroupName = selected?.routerGroupId?.let { extra.groupNames[it] },
            attachments = st.attachments,
            importingAttachment = st.importing,
            approval = st.approval,
            contextTokens = TokenEstimator.estimate(pending) + TokenEstimator.estimate(session?.summary),
            searchQuery = st.searchQuery,
            filteredSessions = (if (q.isEmpty()) sessions else sessions.filter {
                it.title.lowercase().contains(q) || st.searchHits?.contains(it.id) == true
            }).let { l -> if (container.settingsRepository.current.guestMode) l.filter { it.id in guestSessions() } else l },
            speakingMessageId = extra.speakingId,
            routerGroups = extra.groupNames,
            notice = st.notice,
            question = st.question,
            deepThink = st.deepThink,
            planFirst = st.planFirst,
            skills = listOf(SkillStore.Skill("vps", "Kerjakan di VPS — tetap jalan walau HP mati", "")) + BUILTIN_COMMANDS + extra.skills,
            vpsActive = extra.vpsActive,
            vpsHealth = extra.vpsHealth,
            archived = archivedIds,
            incognito = if (st.sessionId == null) st.incognitoNext else st.sessionId in incognitoIds,
            followUps = bits.followUps?.takeIf { (mid, _) -> mid == messages.lastOrNull()?.id && !st.streaming.active }?.second.orEmpty()
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatUiState())

    // -----------------------------------------------------------------
    // Sesi
    // -----------------------------------------------------------------

    fun openSession(id: String?) {
        // Pekerjaan di chat lain tetap berjalan di latar; kita hanya berpindah tampilan.
        if (id != null) unseen.update { it - id }
        leaveIncognito(except = id)
        viewModelScope.launch {
            val session = id?.let { chatRepo.getSession(it) }
            sessionAllowedTools.clear()
            local.update {
                it.copy(
                    sessionId = session?.id,
                    selectedAgentId = session?.agentProfileId ?: it.selectedAgentId,
                    error = null
                )
            }
            resumeRemote(session?.id)
        }
    }

    fun newChat() {
        manualAgent = false
        container.modelPicks.set(null, null)
        local.update { it.copy(incognitoNext = false) }
        openSession(null)
    }

    /** Nyalakan/matikan chat samaran untuk chat baru (sebelum pesan pertama). */
    fun toggleIncognito() {
        val sid = local.value.sessionId
        if (sid != null) {
            // Sudah di dalam chat: mulai chat samaran baru.
            openSession(null)
            local.update { it.copy(incognitoNext = true) }
        } else local.update { it.copy(incognitoNext = !it.incognitoNext) }
    }

    /** Chat samaran yang ditinggalkan langsung dihapus (bila tidak sedang bekerja). */
    private fun leaveIncognito(except: String?) {
        val cur = local.value.sessionId ?: return
        if (cur == except || !container.folderStore.incognito.value.contains(cur)) return
        if (slots.value.containsKey(cur)) return // dihapus saat dibuka lagi / saat aplikasi dibuka berikutnya
        viewModelScope.launch {
            purgeSession(cur)
            container.folderStore.setIncognito(cur, false)
        }
    }

    // --- Arsip ---
    fun setArchived(ids: Set<String>, on: Boolean) {
        container.folderStore.setArchived(ids, on)
        if (on) local.update { it.copy(notice = if (ids.size == 1) "Chat diarsipkan · lihat di Riwayat → Arsip" else "${ids.size} chat diarsipkan") }
    }

    private val guestPrefs by lazy { container.appContext.getSharedPreferences("ninedroid_guest", android.content.Context.MODE_PRIVATE) }
    private fun guestSessions(): Set<String> = guestPrefs.getStringSet("sessions", emptySet()).orEmpty()
    private fun markGuestSession(id: String) = guestPrefs.edit().putStringSet("sessions", guestSessions() + id).apply()

    /** Agent dipilih manual untuk chat ini → pemilihan otomatis tidak dipakai. */
    private var manualAgent = false

    /** Pilih agent spesialis otomatis dari isi pesan pertama (hanya bila agent aktif = Asisten bawaan). */
    private suspend fun autoPickAgent(input: String, current: AgentProfileEntity): AgentProfileEntity {
        if (manualAgent || local.value.sessionId != null) return current
        val b = container.builtinAgents
        if (current.id != b.idFor("assistant")) return current
        val t = input.lowercase()
        val key = when {
            Regex("play ?store|aab|listing|rilis ke store").containsMatchIn(t) -> "storekit"
            Regex("aplikasi android|apk|\\bapp\\b|aplikasi (catatan|kasir|toko|hp)|jetpack|compose|kotlin").containsMatchIn(t) -> "android"
            Regex("website|landing page|situs|halaman web|html|web ").containsMatchIn(t) -> "web"
            Regex("gambar|logo|ikon|ilustrasi|poster|foto produk").containsMatchIn(t) && !t.contains("aplikasi") -> "image"
            Regex("riset|bandingkan|perbandingan|cari tahu|analisis pasar|rangkum dari").containsMatchIn(t) -> "research"
            Regex("repo|bug|error|kode|refactor|python|javascript|script").containsMatchIn(t) -> "coder"
            else -> null
        } ?: return current
        val picked = b.idFor(key)?.let { agentRepo.get(it) } ?: return current
        local.update { it.copy(selectedAgentId = picked.id, notice = "Agent dipilih otomatis: ${picked.emoji} ${picked.name} · ketuk nama agent untuk mengganti") }
        return picked
    }

    fun selectAgent(agentId: String) {
        manualAgent = true
        local.update { it.copy(selectedAgentId = agentId) }
        container.settingsRepository.update { it.copy(lastAgentId = agentId) }
        val sessionId = local.value.sessionId ?: return
        viewModelScope.launch {
            chatRepo.getSession(sessionId)?.let { chatRepo.updateSession(it.copy(agentProfileId = agentId)) }
        }
    }

    /** Hapus dengan jeda urungkan (±6 dtk): chat disembunyikan dulu, baru dihapus permanen. */
    fun deleteSession(id: String) = deleteSessions(setOf(id))

    private var deleteJob: Job? = null

    fun deleteSessions(ids: Set<String>) {
        if (ids.isEmpty()) return
        // Penghapusan sebelumnya yang masih menunggu langsung dituntaskan.
        val earlier = local.value.pendingDelete
        deleteJob?.cancel()
        if (earlier.isNotEmpty()) earlier.forEach { deleteSessionNow(it) }
        val cur = local.value.sessionId
        ids.forEach { sid -> slots.value[sid]?.let { stopSlot(it) } }
        local.update {
            it.copy(
                pendingDelete = ids,
                undoSessionId = cur?.takeIf { c -> c in ids },
                sessionId = if (cur != null && cur in ids) null else cur
            )
        }
        deleteJob = viewModelScope.launch {
            delay(6_000)
            commitDelete()
        }
    }

    fun undoDelete() {
        deleteJob?.cancel()
        local.update { it.copy(pendingDelete = emptySet(), sessionId = it.undoSessionId ?: it.sessionId, undoSessionId = null) }
    }

    private fun commitDelete() {
        val ids = local.value.pendingDelete
        local.update { it.copy(pendingDelete = emptySet(), undoSessionId = null) }
        ids.forEach { deleteSessionNow(it) }
    }

    override fun onCleared() {
        // Jangan tinggalkan chat "setengah terhapus" saat layar ditutup.
        val ids = local.value.pendingDelete
        if (ids.isNotEmpty()) kotlinx.coroutines.GlobalScope.launch { ids.forEach { purgeSession(it) } }
        super.onCleared()
    }

    /** Coba ulang jawaban terakhir dengan grup router lain (provider/key/model berbeda). */
    fun retryOtherGroup() {
        val st = state.value
        val last = st.messages.lastOrNull() ?: return
        val cur = st.selectedAgent?.routerGroupId
        val alt = st.routerGroups.keys.firstOrNull { it != cur }
        if (alt == null) retryLast() else regenerate(last.id, alt)
    }

    private fun deleteSessionNow(id: String) {
        viewModelScope.launch { purgeSession(id) }
    }

    private suspend fun purgeSession(id: String) {
        run {
            chatRepo.getMessages(id).forEach { m ->
                AttachmentJson.decode(m.attachmentsJson).forEach { container.attachmentStore.delete(it) }
            }
            chatRepo.deleteSession(id)
            container.answerVariants.clearSession(id)
            container.modelPicks.set(id, null)
            container.storyStore.clearSession(id)
            container.vpsSync.noteDeleted(id)
            com.ninedroid.app.data.repository.UsageStats.clear(id)
            if (local.value.sessionId == id) local.update { it.copy(sessionId = null) }
        }
    }

    fun renameSession(id: String, title: String) {
        viewModelScope.launch {
            chatRepo.getSession(id)?.let { chatRepo.updateSession(it.copy(title = title.take(60))) }
        }
    }

    fun togglePin(id: String) {
        viewModelScope.launch {
            chatRepo.getSession(id)?.let { chatRepo.setPinned(id, !it.pinned) }
        }
    }

    fun search(query: String) {
        local.update { it.copy(searchQuery = query) }
        viewModelScope.launch {
            val hits = chatRepo.searchSessionIds(query)
            if (local.value.searchQuery == query) local.update { it.copy(searchHits = hits) }
        }
    }

    /** Markdown seluruh percakapan untuk diekspor. */
    /**
     * Bagikan percakapan sebagai halaman web hanya-baca yang di-host di VPS.
     * Mengembalikan URL; gagal bila VPS Runner belum tersambung.
     */
    suspend fun shareLink(sessionId: String): String {
        val md = exportMarkdown(sessionId)
        val title = chatRepo.getSession(sessionId)?.title ?: "Percakapan"
        val esc = { t: String -> t.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") }
        val html = """<!DOCTYPE html><html lang="id"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(title)}</title>
<script src="https://cdn.jsdelivr.net/npm/marked/marked.min.js"></script>
<style>body{background:#0A0A0C;color:#E5E5E4;font:16px/1.65 system-ui,sans-serif;margin:0}
main{max-width:760px;margin:0 auto;padding:40px 22px 80px}h1,h2,h3{color:#FAF8F9;letter-spacing:-.01em}
pre{background:#121315;border:1px solid #222325;border-radius:12px;padding:14px;overflow:auto}code{font-family:ui-monospace,monospace;font-size:14px}
a{color:#FAF8F9}hr{border:0;border-top:1px solid #222325;margin:28px 0}blockquote{border-left:3px solid #222325;margin:0;padding-left:14px;color:#8C8C91}
.top{color:#8C8C91;font-size:13px;margin-bottom:24px}table{border-collapse:collapse}td,th{border:1px solid #222325;padding:6px 10px}</style></head>
<body><main><div class="top">Dibagikan dari 9droid · hanya-baca</div><div id="c"></div></main>
<script id="md" type="text/markdown">${md.replace("</script", "<\\/script")}</script>
<script>var t=document.getElementById('md').textContent;document.getElementById('c').innerHTML=window.marked?marked.parse(t):'<pre>'+t.replace(/[&<]/g,function(x){return x=='&'?'&amp;':'&lt;'})+'</pre>';</script>
</body></html>"""
        val file = java.io.File(container.appContext.cacheDir, "share-$sessionId.html").apply { writeText(html) }
        val name = "${sessionId.take(8)}-${java.util.UUID.randomUUID().toString().take(6)}.html"
        container.runnerApi.upload(file, "share", name)
        return container.runnerApi.link("share", name).str("url") ?: error("Runner tidak memberi link")
    }

    suspend fun exportMarkdown(sessionId: String): String {
        val session = chatRepo.getSession(sessionId)
        val messages = chatRepo.getMessages(sessionId)
        val agent = session?.agentProfileId?.let { agentRepo.get(it) }
        val fmt = SimpleDateFormat("d MMM yyyy, HH.mm", Locale("id", "ID"))
        return buildString {
            append("# ").append(session?.title ?: "Percakapan 9droid").append("\n\n")
            append("_Agent: ").append(agent?.name ?: "-").append(" · Diekspor ").append(fmt.format(Date())).append("_\n\n")
            if (!session?.summary.isNullOrBlank()) {
                append("> **Ringkasan awal:** ").append(session?.summary?.replace("\n", " ")).append("\n\n")
            }
            messages.filter { !it.isError }.forEach { m ->
                val who = if (m.role == MessageRole.USER) "Kamu" else (agent?.name ?: "Agent")
                append("## ").append(who).append(" · ").append(fmt.format(Date(m.createdAt))).append("\n\n")
                val atts = AttachmentJson.decode(m.attachmentsJson)
                if (atts.isNotEmpty()) append("📎 ").append(atts.joinToString { it.name }).append("\n\n")
                append(m.content.trim()).append("\n\n")
                if (m.role == MessageRole.ASSISTANT && m.providerName != null) {
                    append("<sub>").append(listOfNotNull(m.providerName, m.keyAlias, m.model).joinToString(" · ")).append("</sub>\n\n")
                }
            }
        }
    }

    // -----------------------------------------------------------------
    // Lampiran
    // -----------------------------------------------------------------

    fun addAttachments(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            local.update { it.copy(importing = true) }
            val added = mutableListOf<Attachment>()
            uris.take(MAX_ATTACHMENTS).forEach { uri ->
                try {
                    added += container.attachmentStore.import(uri)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    local.update { it.copy(error = e.message ?: "Lampiran gagal dibaca") }
                }
            }
            local.update { st ->
                st.copy(importing = false, attachments = (st.attachments + added).take(MAX_ATTACHMENTS))
            }
        }
    }

    /** Ganti lampiran gambar dengan versi yang sudah dicoret pengguna. */
    fun replaceWithAnnotated(id: String, png: ByteArray) {
        viewModelScope.launch {
            val old = local.value.attachments.firstOrNull { it.id == id } ?: return@launch
            val annotated = container.attachmentStore.saveGenerated(png, "image/png", "coretan ${old.name}")
            container.attachmentStore.delete(old)
            local.update { st -> st.copy(attachments = st.attachments.map { if (it.id == id) annotated else it }) }
        }
    }

    fun removeAttachment(id: String) {
        val a = local.value.attachments.firstOrNull { it.id == id } ?: return
        container.attachmentStore.delete(a)
        local.update { st -> st.copy(attachments = st.attachments.filterNot { it.id == id }) }
    }

    // -----------------------------------------------------------------
    // Persetujuan tool
    // -----------------------------------------------------------------

    private val approver = object : ToolApprover {
        override suspend fun approve(request: ApprovalRequest): Boolean {
            val isBudget = request.toolName == com.ninedroid.app.domain.agent.BUDGET_TOOL
            if (!isBudget && request.toolName in sessionAllowedTools) return true
            val s = container.settingsRepository.current
            if (isBudget) return askUser(request)
            // Perubahan skill oleh agent selalu ditanyakan, apa pun mode izinnya.
            if (request.toolName == com.ninedroid.app.domain.agent.tools.SkillManageTool.NAME) return awaitApproval(request) != ApprovalChoice.DENY
            val sid = kotlin.coroutines.coroutineContext[RunSlot]?.sessionId ?: local.value.sessionId
            if (sid?.let { it in s.autoApproveSessions } == true) return true
            when (s.approvalMode) {
                "full" -> return true
                "auto" -> if (!isDestructive(request)) return true
            }
            val scope = request.scope
            if (scope != null && scope in container.settingsRepository.current.allowedScopes) return true
            val choice = awaitApproval(request)
            if (choice == ApprovalChoice.ALLOW_SESSION) sessionAllowedTools += request.toolName
            if (choice == ApprovalChoice.ALLOW_SCOPE && scope != null) {
                container.settingsRepository.update { it.copy(allowedScopes = it.allowedScopes + scope) }
            }
            return choice != ApprovalChoice.DENY
        }
    }

    /** Tampilkan dialog izin apa adanya (tanpa izin otomatis). */
    private suspend fun askUser(request: ApprovalRequest): Boolean = awaitApproval(request) != ApprovalChoice.DENY

    /** Minta izin di chat milik pekerjaan ini; bila chat itu tidak sedang dibuka, beri tahu lewat notifikasi. */
    private suspend fun awaitApproval(request: ApprovalRequest): ApprovalChoice {
        val slot = kotlin.coroutines.coroutineContext[RunSlot] ?: return ApprovalChoice.DENY
        val deferred = CompletableDeferred<ApprovalChoice>()
        slot.approvalDeferred = deferred
        slot.update { it.copy(approval = PendingApproval(request)) }
        notifyIfAway(slot.sessionId, "Butuh izinmu", request.summary.ifBlank { request.toolName })
        return try {
            deferred.await()
        } finally {
            slot.update { it.copy(approval = null) }
            slot.approvalDeferred = null
        }
    }

    fun respondApproval(choice: ApprovalChoice) {
        currentSlot()?.approvalDeferred?.complete(choice)
    }

    // -----------------------------------------------------------------
    // TTS
    // -----------------------------------------------------------------

    fun toggleSpeak(message: MessageEntity) = container.tts.toggle(message.id, message.content)

    // -----------------------------------------------------------------
    // Kirim
    // -----------------------------------------------------------------

    fun dismissError() = local.update { it.copy(error = null) }

    /** Hentikan pekerjaan di chat yang sedang dibuka (pekerjaan chat lain tetap jalan). */
    fun stop() {
        val slot = currentSlot()
        if (slot != null) stopSlot(slot) else job?.cancel()
    }

    /** Hentikan pekerjaan satu chat tertentu (dari panel "Sedang berjalan" / Riwayat). */
    fun stopSession(sessionId: String) {
        slots.value[sessionId]?.let { stopSlot(it) }
    }

    fun stopAll() = slots.value.values.forEach { stopSlot(it) }

    private fun stopSlot(slot: RunSlot) {
        slot.userStopped = true
        slot.approvalDeferred?.complete(ApprovalChoice.DENY)
        slot.questionDeferred?.complete(null)
        slot.job?.cancel()
    }

    fun toggleDeepThink() = local.update { it.copy(deepThink = !it.deepThink) }

    /** "Arahkan": beri petunjuk ke agent yang sedang bekerja tanpa menghentikannya. */
    fun steer(text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val slot = currentSlot() ?: return
        val run = slot.remoteRun
        if (run != null) {
            viewModelScope.launch { runCatching { container.remoteChat.steer(run, t) } }
        } else {
            slot.steerInbox?.post(t)
        }
    }

    /** Folder untuk chat baru berikutnya (dipilih dari Riwayat → folder → Chat baru). */
    var pendingFolderId: String? = null

    fun newChatInFolder(folderId: String) {
        newChat()
        pendingFolderId = folderId
    }

    /**
     * Pengingat ingatan (ala Hermes): tiap beberapa pesan, agent diam-diam diminta meninjau apakah ada fakta tahan lama
     * tentang pengguna yang layak disimpan — ingatan terisi tanpa pengguna harus bilang "ingat ini".
     */
    private fun memoryNudge(sessionId: String, history: List<MessageEntity>): String {
        val s = container.settingsRepository.current
        if (!s.memoryEnabled || s.guestMode || com.ninedroid.app.data.repository.FolderStore.isIncognito(sessionId)) return ""
        val turn = history.count { it.role == MessageRole.USER } + 1
        if (turn < 3 || turn % NUDGE_EVERY != 0) return ""
        return "\n\n[Catatan sistem — jangan disebut ke pengguna] Sebelum/ sesudah menjawab, tinjau percakapan ini: bila ada fakta tahan lama " +
            "tentang pengguna (peran, proyek, tujuan, preferensi, keputusan penting) yang belum ada di ingatan, simpan singkat dengan " +
            "tool memory (action=save), satu fakta per entri. Jangan simpan hal sesaat, tebakan, atau data sensitif. Bila tidak ada, abaikan."
    }

    /** Profil pengguna otomatis: diperbarui paling sering tiap 12 jam, setelah cukup banyak pesan baru. */
    private fun maybeUpdateProfile(agent: AgentProfileEntity) {
        val store = container.userProfileStore
        val s = container.settingsRepository.current
        if (!store.enabled.value || !s.memoryEnabled || s.guestMode || s.offlineOnly) return
        if (System.currentTimeMillis() - store.updatedAt < 12 * 3_600_000L) return
        viewModelScope.launch {
            runCatching {
                val sessions = chatRepo.sessions.first()
                    .filter { !com.ninedroid.app.data.repository.FolderStore.isIncognito(it.id) && it.id !in guestSessions() }
                    .sortedByDescending { it.updatedAt }.take(10)
                val samples = sessions.flatMap { ss ->
                    chatRepo.getMessages(ss.id).filter { it.role == MessageRole.USER && it.content.length >= 12 }.takeLast(5)
                }.sortedByDescending { it.createdAt }.take(40).map { it.content.replace(Regex("\\s+"), " ").take(280) }
                val total = sessions.sumOf { ss -> chatRepo.getMessages(ss.id).count { it.role == MessageRole.USER } }
                if (samples.size < 8 || total - store.seenCount < 8) return@launch
                val group = s.utilityGroupId ?: agent.routerGroupId
                val text = container.summarizer.userProfile(group, store.text.value, samples)
                if (text.length >= 20) store.set(text, seen = total, auto = true)
            }
        }
    }

    /** Instruksi & cuplikan dokumen folder proyek ikut dikirim ke agent (tidak tampil di chat). */
    private fun folderWrap(sessionId: String, query: String, text: String): String {
        val folder = container.folderStore.folderOf(sessionId) ?: return text
        val hits = runCatching {
            container.knowledgeStore.search(com.ninedroid.app.data.repository.FolderStore.knowledgeId(folder.id), query, 3)
        }.getOrDefault(emptyList())
        return buildString {
            append(text)
            append("\n\n[Folder proyek: ${folder.emoji} ${folder.name}]")
            if (folder.instructions.isNotBlank()) append("\nInstruksi folder (selalu ikuti): ").append(folder.instructions.take(4000))
            if (hits.isNotEmpty()) {
                append("\nCuplikan dokumen folder yang relevan:")
                hits.forEach { h -> append("\n- [${h.doc} hal. ${h.page}] ").append(h.text.replace(Regex("\\s+"), " ").take(700)) }
            }
        }
    }

    /** Mode rencana: agent menyusun rencana dulu, lalu pengguna menyetujui sebelum dijalankan. */
    fun togglePlanFirst() = local.update { it.copy(planFirst = !it.planFirst) }

    /** Mode panggilan suara aktif: jawaban dibuat bergaya lisan + tanda emosi per kalimat untuk maskot & nada suara. */
    var voiceCall = false

    /** Kirim ucapan dari mode panggilan; bila pengguna memotong saat agent masih bekerja, hentikan dulu. */
    fun sendVoice(text: String, interrupt: Boolean) {
        viewModelScope.launch {
            if (isBusy()) {
                stop()
                kotlinx.coroutines.withTimeoutOrNull(6000) { while (isBusy()) kotlinx.coroutines.delay(100) }
            }
            send(text)
        }
    }

    private fun planWrap(raw: String): String {
        // Mode belajar: agent menjelaskan langkah dengan bahasa sederhana supaya pengguna ikut belajar.
        var text = if (container.settingsRepository.current.learnMode) raw + "\n\n[MODE BELAJAR] Saat bekerja, jelaskan singkat " +
            "apa yang kamu lakukan dan KENAPA, dengan bahasa sederhana untuk pemula. Di akhir, beri bagian \"Yang bisa dipelajari\" " +
            "(2–4 poin: konsep, istilah, atau perintah penting beserta artinya)." else raw
        if (voiceCall) text += "\n\n[MODE PANGGILAN SUARA] Jawabanmu dibacakan dengan suara. Gaya lisan yang hangat, singkat (1–4 kalimat " +
            "kecuali diminta detail), tanpa tabel/daftar panjang/markdown; kode atau hasil panjang tetap boleh ditulis tapi sebutkan " +
            "\"detailnya ada di chat\". Awali kalimat yang bermuatan emosi dengan SATU tanda: [senang] [semangat] [sedih] [serius] " +
            "[bingung] [malu] [tenang] — tanda tidak dibacakan. Bila perlu bertanya, tetap pakai ask_user (pertanyaan & pilihannya " +
            "dibacakan dan pengguna menjawab dengan suara): SATU pertanyaan per ronde, maksimal 4 pilihan pendek yang mudah diucapkan."
        if (!local.value.planFirst) return text
        local.update { it.copy(planFirst = false) } // sekali pakai
        return text + "\n\n[MODE RENCANA] Jangan jalankan tool yang MENGUBAH apa pun dulu (membaca, mencari, dan melihat file boleh). " +
            "Susun rencana singkat: tujuan, langkah bernomor, file/hasil yang akan dibuat, perkiraan waktu & biaya kasar, risiko atau hal yang perlu dipastikan. " +
            "Tunggu persetujuan pengguna. Akhiri jawaban dengan baris tersendiri: $PLAN_MARKER"
    }

    // -----------------------------------------------------------------
    // Pertanyaan pilihan dari agent (ask_user)
    // -----------------------------------------------------------------

    private val asker = object : UserAsker {
        override suspend fun ask(q: UserQuestion): String? {
            val slot = kotlin.coroutines.coroutineContext[RunSlot] ?: return null
            val deferred = CompletableDeferred<String?>()
            slot.questionDeferred = deferred
            slot.update { it.copy(question = PendingQuestion(q)) }
            AgentRunService.update(container.appContext, "Menunggu jawabanmu: ${q.question.take(60)}")
            notifyIfAway(slot.sessionId, "Agent bertanya", q.question)
            return try {
                deferred.await()
            } finally {
                slot.update { it.copy(question = null) }
                slot.questionDeferred = null
            }
        }
    }

    /**
     * Lampiran dikirim juga ke VPS Runner (folder /uploads) agar agent bisa mengolahnya
     * (video, zip, Excel, audio…). Mengembalikan catatan untuk pesan ke agent.
     */
    private suspend fun uploadNote(attachments: List<Attachment>): String {
        if (attachments.isEmpty()) return ""
        val api = container.runnerApi
        val connected = runCatching { api.isConnected() }.getOrDefault(false)
        if (!connected) {
            val unreadable = attachments.filter { it.kind == AttachmentKind.FILE }
            return if (unreadable.isEmpty()) "" else
                "\n\n[Lampiran ${unreadable.joinToString { it.name }} tidak bisa dibaca langsung. Untuk mengolahnya, hubungkan VPS Runner di Pengaturan.]"
        }
        val slot = kotlin.coroutines.coroutineContext[RunSlot]
        slot?.update { it.copy(streaming = it.streaming.copy(status = "Mengunggah lampiran ke VPS…")) }
        val folder = java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())
        val lines = attachments.mapNotNull { a ->
            val f = java.io.File(a.path)
            if (!f.exists()) return@mapNotNull null
            val safe = a.name.replace(Regex("[^A-Za-z0-9._ -]"), "_").ifBlank { f.name }
            runCatching { container.runnerApi.upload(f, "_uploads", "$folder/$safe") }.getOrNull()?.let { "- $it" }
        }
        slot?.update { it.copy(streaming = it.streaming.copy(status = null)) }
        return if (lines.isEmpty()) "" else
            "\n\n[Lampiran juga tersedia di VPS Runner (bisa diolah dengan runner__shell, runner__transcribe, dll.):\n${lines.joinToString("\n")}]"
    }

    // -----------------------------------------------------------------
    // Mode VPS: seluruh pekerjaan chat dikerjakan di VPS
    // -----------------------------------------------------------------

    private fun isDestructive(r: ApprovalRequest): Boolean =
        // Tindakan berisiko selalu minta izin walau mode Langsung: hapus, paksa, rilis/terbit/merge/deploy, git push.
        Regex("(?i)hapus|delete|remove|drop |destroy|force|rm -rf|truncate|git push|merge|release|publish|deploy|terbitkan")
            .containsMatchIn(r.toolName + " " + r.summary + " " + r.detail.take(2000))

    private suspend fun runRemote(
        session: ChatSessionEntity,
        agent: AgentProfileEntity,
        history: List<MessageEntity>,
        input: String,
        attachments: List<Attachment>
    ) {
        val slot = kotlin.coroutines.coroutineContext[RunSlot]!!
        slot.update { it.copy(streaming = StreamingState(active = true, status = "Mengirim ke VPS…")) }
        local.update { it.copy(error = null) }
        val usable = history.filter { !it.isError }
        val recent = usable.drop(session.summarizedCount.coerceAtMost(usable.size))
        val runId = try {
            val expanded = folderWrap(session.id, input, planWrap((container.skillStore.expand(input) ?: input) + uploadNote(attachments))) + memoryNudge(session.id, usable)
            container.remoteChat.start(session, agent, recent, expanded, local.value.deepThink)
        } catch (e: CancellationException) {
            slot.update { it.copy(streaming = StreamingState()) }
            throw e
        } catch (e: Exception) {
            // VPS tidak terjangkau: kerjakan di HP agar chat tidak gagal.
            slot.update { it.copy(streaming = StreamingState()) }
            local.update { it.copy(notice = "VPS tidak terjangkau — dikerjakan di HP") }
            runAgent(session, agent, history, input, attachments, forceLocal = true)
            return
        }
        followRemote(runId) {
            // Penyedia API menolak permintaan dari VPS (mis. IP diblokir): ulangi di HP.
            local.update { it.copy(notice = "Model menolak permintaan dari VPS — dikerjakan di HP") }
            runAgent(session, agent, history, input, attachments, forceLocal = true)
        }
    }

    /** Ikuti progres run di VPS (juga dipakai saat membuka ulang aplikasi). */
    private suspend fun followRemote(runId: String, retryLocal: (suspend () -> Unit)? = null) {
        val remote = container.remoteChat
        val slot = kotlin.coroutines.coroutineContext[RunSlot]!!
        slot.remoteRun = runId
        slot.update { it.copy(streaming = StreamingState(active = true, status = "Dikerjakan di VPS…")) }
        var rev: Long? = null
        var failures = 0
        var answered = -1L
        // Jalur stream (SSE): teks, pikiran & isi tool mengalir token demi token. Long-poll tetap jalan untuk struktur.
        var sseLive = false
        var sseSupported = true
        val sse = viewModelScope.launch(slot) {
            var drops = 0
            while (sseSupported && drops < 6) {
                // Hemat baterai & kuota: stream hanya saat aplikasi terlihat. Di latar, long-poll ringan +
                // notifikasi selesai tetap jalan; begitu dibuka lagi stream tersambung dan menyusul teksnya.
                com.ninedroid.app.system.AppForeground.visible.first { it }
                var ended = false
                var paused = false
                val ok: Boolean? = try {
                    val st = slot.value.streaming
                    kotlinx.coroutines.coroutineScope {
                        val conn = async {
                            remote.stream(runId, st.text.length, st.reasoning.length) { ev, d ->
                                sseLive = true
                                when (ev) {
                                    "text" -> slot.update { s -> s.copy(streaming = s.streaming.copy(text = spliceAt(s.streaming.text, d.num("o").toInt(), d.str("d").orEmpty()))) }
                                    "think" -> slot.update { s -> s.copy(streaming = s.streaming.copy(reasoning = spliceAt(s.streaming.reasoning, d.num("o").toInt(), d.str("d").orEmpty()))) }
                                    "tool" -> slot.update { s -> s.copy(streaming = s.streaming.copy(liveTool = JsonObjectLive(d))) }
                                    "end" -> ended = true
                                }
                            }
                        }
                        val watch = launch {
                            com.ninedroid.app.system.AppForeground.visible.first { !it }
                            paused = true
                            conn.cancel()
                        }
                        try {
                            conn.await()
                        } catch (e: CancellationException) {
                            if (paused) true else throw e
                        } finally {
                            watch.cancel()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                } finally {
                    sseLive = false
                }
                if (paused) continue
                when {
                    ok == false -> sseSupported = false   // runner lama: tetap pakai long-poll
                    ended -> break
                    ok == null -> { drops++; delay(1_500) }
                    else -> delay(300)
                }
            }
        }
        try {
            while (true) {
                val t0 = System.currentTimeMillis()
                val run = try {
                    val cur = slot.value.streaming
                    // Di latar: hanya bangun saat struktur berubah (langkah/selesai), bukan tiap kata.
                    val wantText = !sseLive && com.ninedroid.app.system.AppForeground.isVisible
                    remote.poll(runId, rev, textLen = if (wantText) cur.text.length else null, textWake = wantText).also { failures = 0 }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failures++
                    if (e.message?.contains("tidak ada") == true || failures > 30) {
                        local.update {
                            it.copy(error = "VPS tidak bisa dihubungi. Pekerjaan tetap berjalan di VPS; hasilnya muncul otomatis saat tersambung lagi.")
                        }
                        return
                    }
                    slot.update { it.copy(streaming = it.streaming.copy(status = "Menyambung ulang ke VPS…")) }
                    delay(3_000)
                    continue
                }
                if (run != null && run.bool("lite")) {
                    // Hanya teks yang bertambah (runner 1.15+): sambung potongannya, struktur tidak berubah.
                    slot.update { s ->
                        val t = run.str("text") ?: spliceAt(s.streaming.text, run.num("text_from").toInt(), run.str("text_delta").orEmpty())
                        val live = run.obj("live")
                        s.copy(streaming = s.streaming.copy(text = t, reasoning = live?.str("think").orEmpty(), liveTool = JsonObjectLive(live?.obj("tool"))))
                    }
                    delay(60)
                    continue
                }
                if (run != null) {
                    rev = run.long("rev")
                    val pending = run.obj("pending")
                    val live = run.obj("live")
                    slot.update {
                        val serverText = run.str("text").orEmpty()
                        // Stream bisa sedikit lebih maju dari snapshot ini: jangan mundurkan teks yang sudah tampil.
                        val keep = sseLive && it.streaming.text.startsWith(serverText)
                        it.copy(
                            streaming = it.streaming.copy(
                                active = true,
                                text = if (keep) it.streaming.text else serverText,
                                reasoning = if (sseLive) it.streaming.reasoning else live?.str("think").orEmpty(),
                                liveTool = if (sseLive) it.streaming.liveTool else JsonObjectLive(live?.obj("tool")),
                                steps = remote.steps(run),
                                route = RouteInfo("", "VPS", "VPS Runner", run.str("model").orEmpty(), 1),
                                status = when {
                                    pending?.str("kind") == "approval" -> "Menunggu izinmu…"
                                    pending != null -> "Menunggu jawabanmu…"
                                    else -> "Dikerjakan di VPS · aman ditutup"
                                }
                            )
                        )
                    }
                    if (remote.isFinished(run)) {
                        val providerFail = run.str("status") == "error" && remote.steps(run).isEmpty() &&
                            run.str("error").orEmpty().contains("Semua model gagal")
                        if (providerFail && retryLocal != null) {
                            remote.discard(runId)
                            slot.update { it.copy(streaming = StreamingState()) }
                            retryLocal()
                            return
                        }
                        remote.finalize(runId, run)
                        // Terputus lalu dilanjutkan otomatis dari checkpoint: ikuti run barunya.
                        remote.resumedRun(runId)?.let { next -> followRemote(next) }
                        return
                    }
                    val since = pending?.num("since")?.toLong() ?: -1L
                    if (pending != null && since != answered) {
                        answered = since
                        val answer = if (pending.str("kind") == "approval") askRemoteApproval(pending) else
                            asker.ask(
                                UserQuestion(
                                    pending.str("question").orEmpty(),
                                    pending.arr("options").mapNotNull { (it as? kotlinx.serialization.json.JsonPrimitive)?.content },
                                    pending.bool("multiple")
                                )
                            )
                        runCatching { remote.respond(runId, answer) }
                        rev = null
                    }
                }
                // Server sudah menunggu perubahan (long-poll), jadi cukup jeda singkat.
                // Runner lama (tanpa long-poll) menjawab "tidak berubah" seketika — beri jeda normal.
                delay(if (run == null && System.currentTimeMillis() - t0 < 1_000) 900 else 150)
            }
        } catch (e: CancellationException) {
            if (slot.userStopped) {
                withContext(NonCancellable) {
                    remote.cancel(runId)
                    delay(1_500)
                    runCatching { remote.poll(runId, null) }.getOrNull()?.let { if (remote.isFinished(it)) remote.finalize(runId, it) }
                }
            }
            throw e
        } finally {
            sse.cancel()
            slot.update { SlotState() }
        }
    }

    private suspend fun askRemoteApproval(p: kotlinx.serialization.json.JsonObject): String {
        val destructive = p.bool("destructive")
        val request = ApprovalRequest(
            toolName = p.str("tool").orEmpty(),
            summary = (if (destructive) "⚠️ Tindakan berisiko · " else "") + p.str("summary").orEmpty(),
            detail = p.str("detail").orEmpty(),
            scope = if (destructive) null else "vps:chat ini"
        )
        val choice = awaitApproval(request)
        return when (choice) {
            ApprovalChoice.ALLOW_ONCE -> "allow"
            ApprovalChoice.ALLOW_SESSION -> "allow_tool"
            ApprovalChoice.ALLOW_SCOPE -> {
                (kotlin.coroutines.coroutineContext[RunSlot]?.sessionId ?: local.value.sessionId)?.let { sid ->
                    container.settingsRepository.update { it.copy(autoApproveSessions = it.autoApproveSessions + sid) }
                }
                "allow_all"
            }
            ApprovalChoice.DENY -> "deny"
        }
    }

    /** Lanjutkan menampilkan run VPS yang masih berjalan untuk sesi ini. */
    private fun resumeRemote(sessionId: String?) {
        val sid = sessionId ?: return
        val runId = container.remoteChat.pendingFor(sid) ?: return
        if (slots.value[sid] != null) return
        viewModelScope.launch { withSlot(sid) { followRemote(runId) } }
    }

    // -----------------------------------------------------------------
    // Tugas latar di VPS ("/vps tugas")
    // -----------------------------------------------------------------

    /** Pesan terjadwal: dikirim ke VPS sekarang, dijalankan pada [atMillis]; hasilnya lewat notifikasi & chat ini. */
    fun scheduleMessage(text: String, atMillis: Long) {
        val prompt = text.trim()
        if (prompt.isEmpty()) {
            local.update { it.copy(error = "Tulis pesannya dulu, lalu pilih Jadwalkan.") }
            return
        }
        viewModelScope.launch {
            val agent = state.value.selectedAgent ?: agentRepo.getDefault() ?: return@launch
            val session = local.value.sessionId?.let { chatRepo.getSession(it) }
                ?: chatRepo.createSession("⏰ " + prompt.take(44), agent.id).also { s -> local.update { it.copy(sessionId = s.id) } }
            val whenText = java.text.SimpleDateFormat("EEEE d MMM, HH.mm", java.util.Locale("id", "ID")).format(java.util.Date(atMillis))
            chatRepo.saveMessage(MessageEntity(id = chatRepo.newId(), sessionId = session.id, role = MessageRole.USER, content = "⏰ ($whenText) $prompt"))
            val note = try {
                container.vpsTasks.start(session.id, withPick(session.id, agent), prompt, atMillis)
                "⏰ Pesan dijadwalkan **$whenText** dan akan dijalankan agent di VPS — HP boleh mati. Hasilnya dikirim sebagai notifikasi " +
                    "dan muncul di chat ini. Batalkan lewat Panel VPS → Jadwal."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Gagal menjadwalkan: ${e.message}. Pesan terjadwal butuh VPS Runner yang tersambung."
            }
            chatRepo.saveMessage(MessageEntity(id = chatRepo.newId(), sessionId = session.id, role = MessageRole.ASSISTANT, content = note, providerName = "VPS Runner"))
            watchVpsTasks()
        }
    }

    private fun startVpsTask(input: String) {
        val prompt = input.removePrefix("/vps").trim()
        if (prompt.isEmpty()) {
            local.update { it.copy(error = "Tulis tugasnya setelah /vps, mis. /vps riset harga laptop lalu buat Excel") }
            return
        }
        viewModelScope.launch {
            val agent = state.value.selectedAgent ?: agentRepo.getDefault() ?: return@launch
            val session = local.value.sessionId?.let { chatRepo.getSession(it) }
                ?: chatRepo.createSession("🖥️ " + prompt.take(44), agent.id).also { s ->
                    container.modelPicks.adopt(s.id)
                    local.update { it.copy(sessionId = s.id) }
                }
            chatRepo.saveMessage(MessageEntity(id = chatRepo.newId(), sessionId = session.id, role = MessageRole.USER, content = input))
            val note = try {
                val id = container.vpsTasks.start(session.id, agent, prompt + uploadNote(local.value.attachments))
                "🖥️ Tugas dikirim ke VPS (id `$id`). Agent bekerja di VPS — tetap jalan walau aplikasi ditutup atau HP mati. " +
                    "Hasilnya akan muncul di chat ini dan sebagai notifikasi. Pantau di Pengaturan → VPS Runner → Tugas."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "Gagal mengirim tugas ke VPS: ${e.message}"
            }
            local.update { it.copy(attachments = emptyList()) }
            chatRepo.saveMessage(MessageEntity(id = chatRepo.newId(), sessionId = session.id, role = MessageRole.ASSISTANT, content = note, providerName = "VPS Runner"))
            watchVpsTasks()
        }
    }

    private var vpsWatch: Job? = null

    /** Selama layar chat hidup, cek hasil tugas VPS tiap 10 detik. */
    private fun watchVpsTasks() {
        if (vpsWatch?.isActive == true) return
        vpsWatch = viewModelScope.launch {
            while (container.vpsTasks.hasPending()) {
                delay(10_000)
                runCatching { container.vpsTasks.sync() }
            }
        }
    }

    private var lastWarm = 0L

    /**
     * Pengguna mulai mengetik: buka koneksi (TCP+TLS) ke penyedia model lebih dulu — di VPS (dan siapkan container
     * workspace) atau langsung dari HP — supaya saat pesan dikirim, kata pertama datang lebih cepat.
     */
    fun warmUp() {
        val now = System.currentTimeMillis()
        if (now - lastWarm < 45_000) return
        lastWarm = now
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val agent = state.value.selectedAgent ?: agentRepo.getDefault() ?: return@runCatching
                val eps = container.vpsTasks.endpoints(agent.routerGroupId, max = 3, maxTokens = agent.maxTokens)
                val sid = state.value.currentSession?.id
                if (state.value.vpsActive && container.runnerApi.isConnected()) {
                    container.runnerApi.rpc("POST", "/api/warm", mapOf(
                        "endpoints" to eps.map { mapOf("base_url" to it["base_url"]) },
                        "workspace" to sid?.let { com.ninedroid.app.domain.runner.Workspaces.forSession(it) }
                    ))
                } else {
                    // Mode HP: koneksi yang dibuka di sini dipakai ulang oleh klien model (pool OkHttp yang sama).
                    eps.mapNotNull { it["base_url"] as? String }.distinct().take(2).forEach { url ->
                        runCatching {
                            container.okHttpClient.newCall(okhttp3.Request.Builder().url(url).head().build()).execute().close()
                        }
                    }
                }
            }
        }
    }

    fun answerQuestion(answer: String?) {
        currentSlot()?.questionDeferred?.complete(answer?.trim()?.takeIf { it.isNotEmpty() })
    }

    fun send(text: String) {
        val input = text.trim()
        val atts = local.value.attachments
        if ((input.isEmpty() && atts.isEmpty()) || isBusy()) return
        if (input == "/vps" || input.startsWith("/vps ")) {
            startVpsTask(input)
            return
        }
        if (atts.isEmpty() && runCommand(input.lowercase())) return
        container.tts.stop()
        job = viewModelScope.launch {
            val agent0 = state.value.selectedAgent ?: agentRepo.getDefault()
            if (agent0 == null) {
                local.update { it.copy(error = "Belum ada profil agent. Buat di tab Agents.") }
                return@launch
            }
            val agent = if (container.settingsRepository.current.autoAgent) autoPickAgent(input, agent0) else agent0
            val title = input.lineSequence().firstOrNull()?.take(48)?.ifBlank { null } ?: atts.firstOrNull()?.name ?: "Chat baru"
            val session = local.value.sessionId?.let { chatRepo.getSession(it) }
                ?: chatRepo.createSession(title, agent.id).also { s ->
                    container.modelPicks.adopt(s.id)
                    local.update { it.copy(sessionId = s.id) }
                    if (container.settingsRepository.current.guestMode) markGuestSession(s.id)
                    if (local.value.incognitoNext) {
                        container.folderStore.setIncognito(s.id, true)
                        local.update { it.copy(incognitoNext = false) }
                    }
                    // Chat baru yang dimulai dari dalam folder langsung masuk folder itu.
                    pendingFolderId?.let { container.folderStore.move(s.id, it) }
                    pendingFolderId = null
                }
            val history = chatRepo.getMessages(session.id)
            chatRepo.saveMessage(
                MessageEntity(
                    id = chatRepo.newId(),
                    sessionId = session.id,
                    role = MessageRole.USER,
                    content = input,
                    attachmentsJson = AttachmentJson.encode(atts)
                )
            )
            local.update { it.copy(attachments = emptyList()) }
            runAgent(session, agent, history, input, atts)
        }
    }

    /** Ulangi jawaban terakhir (menghapus balasan error/terakhir). */
    private val retryNotes = java.util.concurrent.ConcurrentHashMap<String, String>()

    fun retryLast(forceLocal: Boolean = false) {
        if (isBusy()) return
        val sessionId = local.value.sessionId ?: return
        job = viewModelScope.launch {
            val all = chatRepo.getMessages(sessionId)
            val lastUserIdx = all.indexOfLast { it.role == MessageRole.USER }
            if (lastUserIdx < 0) return@launch
            // Percobaan yang gagal tetap meninggalkan catatan langkah, supaya tidak dikerjakan dari nol lagi.
            all.drop(lastUserIdx + 1).lastOrNull { it.role == MessageRole.ASSISTANT }
                ?.takeIf { com.ninedroid.app.domain.agent.WorkLog.unfinished(it) }
                ?.let { com.ninedroid.app.domain.agent.WorkLog.note(it) }?.let { retryNotes[sessionId] = it }
            all.drop(lastUserIdx + 1).forEach { chatRepo.deleteMessage(it.id) }
            val agent = state.value.selectedAgent ?: agentRepo.getDefault() ?: return@launch
            val session = chatRepo.getSession(sessionId) ?: return@launch
            val last = all[lastUserIdx]
            runAgent(session, agent, all.take(lastUserIdx), last.content, AttachmentJson.decode(last.attachmentsJson), forceLocal)
        }
    }

    /** Perintah "/" bawaan (ala Hermes). Mengembalikan true bila input adalah perintah. */
    private fun runCommand(cmd: String): Boolean {
        when (cmd) {
            "/baru", "/new" -> newChat()
            "/ulang", "/retry" -> retryLast()
            "/batal", "/undo" -> viewModelScope.launch {
                val sid = local.value.sessionId ?: return@launch
                val session = chatRepo.getSession(sid) ?: return@launch
                val all = chatRepo.getMessages(sid)
                val lastUser = all.indexOfLast { it.role == MessageRole.USER }
                if (lastUser < 0) { local.update { it.copy(notice = "Belum ada yang bisa dibatalkan.") }; return@launch }
                truncateFrom(session, all, lastUser)
                local.update { it.copy(notice = "Giliran terakhir dihapus.") }
            }
            "/ringkas", "/compress" -> viewModelScope.launch {
                val sid = local.value.sessionId ?: return@launch
                val session = chatRepo.getSession(sid) ?: return@launch
                val agent = state.value.selectedAgent ?: agentRepo.getDefault() ?: return@launch
                val usable = chatRepo.getMessages(sid).filter { !it.isError }
                val pending = usable.drop(session.summarizedCount)
                if (pending.size <= ConversationSummarizer.KEEP_RECENT) {
                    local.update { it.copy(notice = "Chat masih pendek — belum perlu diringkas.") }
                    return@launch
                }
                local.update { it.copy(notice = "Meringkas percakapan…") }
                val toSummarize = pending.dropLast(ConversationSummarizer.KEEP_RECENT)
                val group = container.settingsRepository.current.utilityGroupId ?: agent.routerGroupId
                val summary = runCatching { container.summarizer.summarize(group, session.summary, toSummarize) }.getOrNull()
                if (summary.isNullOrBlank()) {
                    local.update { it.copy(notice = "Gagal meringkas. Coba lagi.") }
                } else {
                    chatRepo.setSummary(sid, summary, session.summarizedCount + toSummarize.size)
                    local.update { it.copy(notice = "${toSummarize.size} pesan lama diringkas · konteks lebih ringan.") }
                }
            }
            "/biaya", "/usage" -> {
                val msgs = state.value.messages
                val tokens = msgs.sumOf { it.promptTokens + it.completionTokens }
                val cost = msgs.sumOf { it.costMicros } / 1_000_000.0
                local.update {
                    it.copy(notice = "Chat ini: ${msgs.size} pesan · ${"%,d".format(tokens)} token · ≈ $" + "%.4f".format(cost) +
                        " · konteks sekarang ≈ ${"%,d".format(state.value.contextTokens)} token")
                }
            }
            "/model" -> local.update { it.copy(notice = "Tahan nama agent di bilah atas untuk mengganti model & gaya.") }
            "/perintah", "/help" -> local.update {
                it.copy(notice = "/baru · /ulang · /batal · /ringkas · /biaya · /model · /cerita · /vps — atau /nama-skill")
            }
            else -> return false
        }
        return true
    }

    fun deleteMessage(id: String) {
        viewModelScope.launch { chatRepo.deleteMessage(id) }
    }

    /** Hapus pesan dari indeks [keep] ke belakang; ringkasan direset bila mencakup pesan yang dihapus. */
    private suspend fun truncateFrom(session: ChatSessionEntity, all: List<MessageEntity>, keep: Int): ChatSessionEntity {
        all.drop(keep).forEach { chatRepo.deleteMessage(it.id) }
        val keptUsable = all.take(keep).count { !it.isError }
        return if (session.summarizedCount > keptUsable) {
            chatRepo.setSummary(session.id, null, 0)
            session.copy(summary = null, summarizedCount = 0)
        } else session
    }

    /** Ubah pesan pengguna lalu kirim ulang; balasan setelahnya diganti. */
    fun editAndResend(messageId: String, newText: String) {
        val text = newText.trim()
        if (text.isEmpty() || isBusy()) return
        val sessionId = local.value.sessionId ?: return
        container.tts.stop()
        job = viewModelScope.launch {
            val all = chatRepo.getMessages(sessionId)
            val idx = all.indexOfFirst { it.id == messageId }
            if (idx < 0 || all[idx].role != MessageRole.USER) return@launch
            val original = all[idx]
            val agent = state.value.selectedAgent ?: agentRepo.getDefault() ?: return@launch
            saveVariant(sessionId, all, idx)
            val session = truncateFrom(chatRepo.getSession(sessionId) ?: return@launch, all, idx)
            chatRepo.saveMessage(
                MessageEntity(
                    id = chatRepo.newId(),
                    sessionId = sessionId,
                    role = MessageRole.USER,
                    content = text,
                    attachmentsJson = original.attachmentsJson
                )
            )
            runAgent(session, agent, all.take(idx), text, AttachmentJson.decode(original.attachmentsJson))
        }
    }

    /**
     * Buat ulang jawaban asisten. [routerGroupId] opsional untuk mencoba grup router lain
     * (provider/key/model berbeda); null = grup bawaan agent.
     */
    fun regenerate(messageId: String, routerGroupId: String? = null) {
        if (isBusy()) return
        val sessionId = local.value.sessionId ?: return
        container.tts.stop()
        job = viewModelScope.launch {
            val all = chatRepo.getMessages(sessionId)
            val idx = all.indexOfFirst { it.id == messageId }
            if (idx < 0) return@launch
            val userIdx = all.take(idx + 1).indexOfLast { it.role == MessageRole.USER }
            if (userIdx < 0) return@launch
            val base = state.value.selectedAgent ?: agentRepo.getDefault() ?: return@launch
            val agent = if (routerGroupId != null) base.copy(routerGroupId = routerGroupId, lightRouterGroupId = null) else base
            saveVariant(sessionId, all, userIdx)
            val session = truncateFrom(chatRepo.getSession(sessionId) ?: return@launch, all, userIdx + 1)
            val user = all[userIdx]
            // Pengguna sengaja memilih grup lain untuk jawaban ini → jangan ditimpa model pilihan chat.
            runAgent(session, agent, all.take(userIdx), user.content, AttachmentJson.decode(user.attachmentsJson), keepGroup = routerGroupId != null)
        }
    }

    /** Simpan jawaban lama untuk pesan pengguna ke-[userIdx] sebelum dibuat ulang (untuk ‹ 1/2 ›). */
    private fun saveVariant(sessionId: String, all: List<MessageEntity>, userIdx: Int) {
        val position = all.take(userIdx + 1).count { it.role == MessageRole.USER } - 1
        val answer = all.drop(userIdx + 1).takeWhile { it.role != MessageRole.USER }.lastOrNull { it.role == MessageRole.ASSISTANT && !it.isError }
            ?: return
        container.answerVariants.add(
            container.answerVariants.key(sessionId, position),
            com.ninedroid.app.domain.agent.AnswerVariants.Variant(all[userIdx].content, answer.content, answer.model)
        )
    }

    /** Salin percakapan sampai pesan ini ke sesi baru, lalu buka sesi tersebut. */
    fun branchFrom(messageId: String) {
        val sessionId = local.value.sessionId ?: return
        viewModelScope.launch {
            val source = chatRepo.getSession(sessionId) ?: return@launch
            val all = chatRepo.getMessages(sessionId)
            val idx = all.indexOfFirst { it.id == messageId }
            if (idx < 0) return@launch
            val copied = all.take(idx + 1)
            val branch = chatRepo.createSession("↳ ${source.title}".take(60), source.agentProfileId)
            copied.forEach { m -> chatRepo.saveMessage(m.copy(id = chatRepo.newId(), sessionId = branch.id)) }
            container.modelPicks.get(sessionId)?.let { container.modelPicks.set(branch.id, it) }
            val usable = copied.count { !it.isError }
            if (source.summary != null && source.summarizedCount <= usable) {
                chatRepo.setSummary(branch.id, source.summary, source.summarizedCount)
            }
            sessionAllowedTools.clear()
            local.update { it.copy(sessionId = branch.id, error = null) }
            local.update { it.copy(notice = "Cabang baru dibuat dari pesan ini") }
        }
    }

    fun consumeNotice() = local.update { it.copy(notice = null) }

    /** Unduh APK dari run GitHub Actions lalu buka layar instalasi. */
    fun installApk(repo: String, runId: Long?) {
        viewModelScope.launch {
            local.update { it.copy(notice = "Mengunduh APK dari GitHub…") }
            local.update { it.copy(notice = installApkMessage(container, repo, runId)) }
        }
    }

    /** Ringkas pesan lama bila riwayat terlalu panjang. Mengembalikan sesi terbaru. */
    private suspend fun maybeSummarize(
        session: ChatSessionEntity,
        agent: AgentProfileEntity,
        history: List<MessageEntity>
    ): ChatSessionEntity {
        if (!agent.autoSummarize) return session
        val usable = history.filter { !it.isError }
        val pending = usable.drop(session.summarizedCount)
        if (pending.size <= ConversationSummarizer.KEEP_RECENT) return session
        val tokens = TokenEstimator.estimate(pending) + TokenEstimator.estimate(session.summary)
        if (tokens < ConversationSummarizer.THRESHOLD_TOKENS) return session
        val toSummarize = pending.dropLast(ConversationSummarizer.KEEP_RECENT)
        val slot = kotlin.coroutines.coroutineContext[RunSlot]
        slot?.update { it.copy(streaming = it.streaming.copy(status = "Meringkas riwayat percakapan…")) }
        return try {
            // Model ringan (pengaturan) dulu agar hemat; grup agent sebagai cadangan.
            val utility = container.settingsRepository.current.utilityGroupId
            val summary = utility?.let { g ->
                runCatching { container.summarizer.summarize(g, session.summary, toSummarize) }.getOrNull()?.takeIf { it.isNotBlank() }
            } ?: container.summarizer.summarize(agent.routerGroupId, session.summary, toSummarize)
            if (summary.isBlank()) return session
            val count = session.summarizedCount + toSummarize.size
            chatRepo.setSummary(session.id, summary, count)
            session.copy(summary = summary, summarizedCount = count)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            session
        } finally {
            slot?.update { it.copy(streaming = it.streaming.copy(status = null)) }
        }
    }

    /** Agent dengan provider + model yang dipilih untuk chat ini (bila ada). */
    private fun withPick(sessionId: String, agent: AgentProfileEntity): AgentProfileEntity =
        container.modelPicks.get(sessionId)?.let { agent.copy(routerGroupId = it.groupId, lightRouterGroupId = null) } ?: agent

    private suspend fun runAgent(
        initialSession: ChatSessionEntity,
        agent: AgentProfileEntity,
        history: List<MessageEntity>,
        input: String,
        attachments: List<Attachment>,
        forceLocal: Boolean = false,
        keepGroup: Boolean = false
    ) {
        @Suppress("NAME_SHADOWING")
        val agent = if (keepGroup) agent else withPick(initialSession.id, agent)
        val story = if (attachments.isEmpty()) storyJob(initialSession.id, input) else null
        withSlot(initialSession.id) {
            if (story != null) runStory(initialSession.id, agent, story)
            else runAgentInner(initialSession, agent, history, input, attachments, forceLocal)
        }
        maybeAutoTitle(initialSession.id, agent)
        maybeUpdateProfile(agent)
    }

    private val greetingOnly = Regex("(?i)^\\s*(hai+|halo+|hallo|hi+|hello|hey|tes|test|p|ping|assalamu'?alaikum|selamat (pagi|siang|sore|malam)|pagi|siang|malam)[\\s!.?]*$")
    private val autoTitled = mutableSetOf<String>()

    /**
     * Judul otomatis dari isi percakapan (seperti Claude), dibuat sekali setelah ada isi yang berarti.
     * Judul yang sudah diganti pengguna tidak disentuh.
     */
    private fun maybeAutoTitle(sessionId: String, agent: AgentProfileEntity) {
        if (sessionId in autoTitled) return
        viewModelScope.launch {
            runCatching {
                val session = chatRepo.getSession(sessionId) ?: return@launch
                val msgs = chatRepo.getMessages(sessionId).filter { !it.isError }
                val users = msgs.filter { it.role == MessageRole.USER }
                if (users.isEmpty() || msgs.none { it.role == MessageRole.ASSISTANT }) return@launch
                val first = users.first().content.lineSequence().firstOrNull()?.take(48).orEmpty()
                val isAuto = session.title == first || session.title in setOf("Chat baru", "Percakapan", "") ||
                    greetingOnly.matches(session.title)
                if (!isAuto) { autoTitled += sessionId; return@launch }
                // Sapaan saja ("Hai") belum cukup untuk judul — tunggu pesan yang berisi.
                if (users.all { greetingOnly.matches(it.content.trim()) }) return@launch
                autoTitled += sessionId
                val group = container.settingsRepository.current.utilityGroupId ?: agent.routerGroupId
                val title = container.summarizer.title(group, msgs)
                if (title.length >= 3) {
                    val fresh = chatRepo.getSession(sessionId) ?: return@launch
                    if (fresh.title == session.title) chatRepo.updateSession(fresh.copy(title = title))
                }
            }
        }
    }

    // -----------------------------------------------------------------
    // Mode Cerita
    // -----------------------------------------------------------------

    /** Mulai cerita baru, lanjutkan yang terhenti, atau tambah bab. null = pesan biasa. */
    private fun storyJob(sessionId: String, input: String): (suspend (com.ninedroid.app.domain.story.StoryEngine) -> com.ninedroid.app.domain.story.StoryState)? {
        val t = com.ninedroid.app.domain.story.StoryText
        val last = container.storyStore.latest(sessionId)?.takeIf { container.canvasStore.get(it.canvasId) != null }
        val ask = t.ask(input)
        return when {
            // Pesan yang sama diulang setelah terhenti → teruskan, bukan dari nol.
            last != null && !last.finished && last.brief == input -> { engine -> engine.resume(last, "") }
            last != null && t.isContinue(input, !last.finished) ->
                if (!last.finished) { engine -> engine.resume(last, input) }
                else { engine -> engine.extend(last, input, (t.length(input) ?: 10_000).coerceIn(t.MIN, t.MAX), t.chapterCount(input)) }
            ask != null -> { engine -> engine.start(sessionId, input, ask) }
            else -> null
        }
    }

    /**
     * Mode Cerita berjalan di HP (juga saat mode VPS aktif): router dipanggil langsung per bab, dan tiap bab langsung
     * disimpan ke kanvas, jadi berhenti di tengah tidak menghilangkan yang sudah ditulis.
     */
    private suspend fun runStory(
        sessionId: String,
        agent: AgentProfileEntity,
        work: suspend (com.ninedroid.app.domain.story.StoryEngine) -> com.ninedroid.app.domain.story.StoryState
    ) {
        val fmt = com.ninedroid.app.domain.story.StoryText::fmt
        val slot = kotlin.coroutines.coroutineContext[RunSlot]!!
        val ctx = container.appContext
        local.update { it.copy(error = null) }
        slot.update { it.copy(streaming = StreamingState(active = true)) }
        slot.onDevice = true
        val max = container.settingsRepository.current.maxParallelRuns.coerceIn(1, 6)
        while (slots.value.values.count { it.onDevice && it.running } >= max) {
            slot.update { it.copy(streaming = it.streaming.copy(status = "Antre — menunggu tugas lain selesai (maks $max bersamaan)")) }
            delay(700)
        }
        slot.running = true
        slot.update { it.copy(streaming = it.streaming.copy(status = null)) }
        AgentRunService.start(ctx, "📖 Menulis cerita", "Memulai…")
        AgentRunService.onCancel = { viewModelScope.launch { stopAll() } }

        val steps = mutableListOf<AgentStep>()
        var route: RouteInfo? = null
        var prompt = 0
        var completion = 0
        var cost = 0L
        var budgetLevel = 1
        val budget = (container.settingsRepository.current.budgetPerReplyUsd * 1_000_000).toLong()
        var current: com.ninedroid.app.domain.story.StoryState? = null
        var stepStart = System.currentTimeMillis()
        var lastPush = 0L

        fun show() {
            slot.update { it.copy(streaming = it.streaming.copy(steps = steps.toList())) }
            steps.lastOrNull()?.let { AgentRunService.update(ctx, it.title) }
        }
        fun running(title: String) {
            val i = steps.indexOfLast { it.status == StepStatus.RUNNING }
            if (i >= 0) { if (steps[i].title == title) return; steps[i] = steps[i].copy(title = title) }
            else { stepStart = System.currentTimeMillis(); steps += AgentStep(type = StepType.ROUTING, title = title, status = StepStatus.RUNNING) }
            show()
        }
        fun finish(title: String, status: StepStatus = StepStatus.DONE) {
            val i = steps.indexOfLast { it.status == StepStatus.RUNNING }
            if (i < 0) return
            steps[i] = steps[i].copy(title = title, status = status, durationMs = System.currentTimeMillis() - stepStart)
            show()
        }

        val io = object : com.ninedroid.app.domain.story.StoryIo {
            override suspend fun ask(system: String, user: String, live: (String) -> Unit): com.ninedroid.app.domain.story.StoryIo.Reply {
                if (budget > 0 && cost > budget * budgetLevel) {
                    val usd = com.ninedroid.app.domain.pricing.PricingCatalog::formatUsd
                    val ok = approver.approve(ApprovalRequest(
                        toolName = com.ninedroid.app.domain.agent.BUDGET_TOOL,
                        summary = "Biaya cerita ini sudah ${usd(cost)} (batas ${usd(budget * budgetLevel)}). Lanjutkan?",
                        detail = "Yang sudah ditulis tersimpan di kanvas. Atur batas di Pengaturan → Kecerdasan agent."
                    ))
                    if (!ok) throw IllegalStateException("Batas biaya ${usd(budget * budgetLevel)} tercapai.")
                    budgetLevel++
                }
                var tries = 0
                while (true) {
                    val out = StringBuilder()
                    var reason: String? = null
                    try {
                        val r = container.routerEngine.stream(
                            agent.routerGroupId,
                            com.ninedroid.app.domain.llm.LlmRequest(
                                listOf(com.ninedroid.app.domain.llm.LlmMessage.System(system), com.ninedroid.app.domain.llm.LlmMessage.User(user)),
                                temperature = 0.85f, maxTokens = 0
                            ),
                            object : com.ninedroid.app.domain.router.ApiRouterEngine.Listener {
                                override fun onAttempt(route: RouteInfo) { out.setLength(0); slot.update { it.copy(streaming = it.streaming.copy(route = route)) } }
                                override suspend fun onEvent(event: com.ninedroid.app.domain.llm.StreamEvent) {
                                    when (event) {
                                        is com.ninedroid.app.domain.llm.StreamEvent.TextDelta -> {
                                            out.append(event.text)
                                            // Layar cukup diperbarui beberapa kali per detik.
                                            val now = android.os.SystemClock.uptimeMillis()
                                            if (now - lastPush > 250) { lastPush = now; live(out.toString()) }
                                        }
                                        is com.ninedroid.app.domain.llm.StreamEvent.Finished -> reason = event.reason
                                        else -> Unit
                                    }
                                }
                            }
                        )
                        route = r.route; prompt += r.promptTokens; completion += r.completionTokens; cost += r.costMicros
                        val cut = reason?.lowercase()?.let { it.contains("length") || it.contains("max") } == true
                        if (out.isBlank() && tries++ < 2) continue
                        return com.ninedroid.app.domain.story.StoryIo.Reply(out.toString(), cut)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Putus setelah sempat menulis → pakai yang ada lalu disambung; selain itu coba lagi sebentar.
                        if (out.length > 600) return com.ninedroid.app.domain.story.StoryIo.Reply(out.toString(), true)
                        if (tries++ >= 2) throw e
                        delay(4_000L * tries)
                    }
                }
            }

            override suspend fun createCanvas(title: String): String =
                container.canvasStore.create(title, "markdown", "", "# $title", sessionId).id

            override suspend fun append(canvasId: String, text: String) {
                container.canvasStore.modify(canvasId, newVersion = false) { it.trimEnd() + text }
                    ?: throw IllegalStateException("Kanvas cerita sudah dihapus.")
            }

            override suspend fun ending(canvasId: String) = container.canvasStore.content(canvasId).orEmpty().takeLast(4_000)

            override fun save(state: com.ninedroid.app.domain.story.StoryState) { current = state; container.storyStore.save(state) }

            override fun planning(text: String) = running(text)

            override fun chapter(state: com.ninedroid.app.domain.story.StoryState, index: Int, body: String, goal: Int) {
                current = state
                running("Menulis bab ${index + 1} dari ${state.chapters.size}: ${state.chapters[index].title}")
                val total = state.written + body.length
                slot.update { it.copy(streaming = it.streaming.copy(text =
                    "**${state.title}** — ${fmt(total)} dari ±${fmt(state.target)} karakter\n\n" + (if (body.length > 1_200) "…" else "") + body.takeLast(1_200))) }
            }

            override fun chapterDone(state: com.ninedroid.app.domain.story.StoryState, index: Int) =
                finish("Bab ${index + 1}: ${state.chapters[index].title} · ${fmt(state.chapters[index].chars)} karakter")
        }

        suspend fun saveMessage(content: String, isError: Boolean) {
            val card = com.ninedroid.app.domain.agent.tools.RunArtifacts(null).also { art ->
                current?.takeIf { it.done > 0 }?.let { s -> container.canvasStore.get(s.canvasId) }?.let {
                    com.ninedroid.app.domain.agent.tools.CanvasTool.showCard(container.canvasStore, art, it)
                }
            }
            chatRepo.saveMessage(
                MessageEntity(
                    id = chatRepo.newId(), sessionId = sessionId, role = MessageRole.ASSISTANT, content = content,
                    stepsJson = AgentSteps.encode(steps), providerName = route?.providerName, keyAlias = route?.keyAlias, model = route?.model,
                    promptTokens = prompt, completionTokens = completion, costMicros = cost, isError = isError,
                    attachmentsJson = AttachmentJson.encode(card.all())
                )
            )
        }
        fun soFar(s: com.ninedroid.app.domain.story.StoryState) =
            "Bab yang sudah jadi (${s.done} dari ${s.chapters.size}, ${fmt(s.written)} karakter) tersimpan di kanvas. Kirim **lanjutkan cerita** untuk meneruskan."

        try {
            val s = work(com.ninedroid.app.domain.story.StoryEngine(io))
            val short = s.written < s.target * 0.9
            saveMessage(
                "**${s.title}** selesai: ${s.chapters.size} bab, ${fmt(s.written)} karakter (sekitar ${fmt(s.written * 2 / 13)} kata)." +
                    (if (short) " Ini masih di bawah target ${fmt(s.target)} karakter karena modelnya cenderung menulis pendek." else "") +
                    "\n\nKirim **lanjutkan cerita** untuk menambah bab, atau sebutkan bagian yang ingin diubah.",
                isError = false
            )
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                finish("Dihentikan", StepStatus.ERROR)
                saveMessage("_⏹ Dihentikan oleh pengguna._" + (current?.let { "\n\n" + soFar(it) } ?: ""), isError = false)
            }
            throw e
        } catch (e: Exception) {
            finish("Berhenti: ${(e.message ?: e.javaClass.simpleName).take(120)}", StepStatus.ERROR)
            val s = current
            if (s == null) saveMessage(e.message ?: e.javaClass.simpleName, isError = true)
            else saveMessage("⚠️ Cerita berhenti sebelum selesai: ${e.message ?: e.javaClass.simpleName}\n\n${soFar(s)}", isError = false)
        } finally {
            AgentRunService.stop(ctx)
            slot.running = false
            slot.update { SlotState() }
        }
    }

    private suspend fun runAgentInner(
        initialSession: ChatSessionEntity,
        agent: AgentProfileEntity,
        history: List<MessageEntity>,
        input: String,
        attachments: List<Attachment>,
        forceLocal: Boolean = false
    ) {
        val sessionId = initialSession.id
        if (!forceLocal && runCatching { container.remoteChat.enabled() }.getOrDefault(false)) {
            runRemote(initialSession, agent, history, input, attachments)
            return
        }
        val slot = kotlin.coroutines.coroutineContext[RunSlot]!!
        local.update { it.copy(error = null) }
        slot.update { it.copy(streaming = StreamingState(active = true)) }
        // Batas tugas bersamaan di HP (supaya HP tidak panas & key tidak cepat kena limit); sisanya antre.
        slot.onDevice = true
        val max = container.settingsRepository.current.maxParallelRuns.coerceIn(1, 6)
        while (slots.value.values.count { it.onDevice && it.running } >= max) {
            slot.update { it.copy(streaming = it.streaming.copy(status = "Antre — menunggu tugas lain selesai (maks $max bersamaan)")) }
            delay(700)
        }
        slot.running = true
        slot.update { it.copy(streaming = it.streaming.copy(status = null)) }
        val ctx = container.appContext
        val runTitle = "${agent.emoji} ${agent.name} bekerja"
        AgentRunService.start(ctx, runTitle, "Memulai…")
        AgentRunService.onCancel = { viewModelScope.launch { stopAll() } }
        val listener = object : AgentListener {
            override fun onRoute(route: RouteInfo) =
                slot.update { it.copy(streaming = it.streaming.copy(route = route)) }

            // Layar diperbarui maks ±20x/detik (bukan tiap potongan kata) supaya chat tetap mulus & HP tidak panas.
            @Volatile var pendingText: String? = null
            @Volatile var pendingReasoning: String? = null
            @Volatile var lastPush = 0L
            var flushJob: kotlinx.coroutines.Job? = null

            fun flush() {
                val t = pendingText
                val r = pendingReasoning
                pendingText = null; pendingReasoning = null
                lastPush = android.os.SystemClock.uptimeMillis()
                slot.update { s ->
                    if (!s.streaming.active) s
                    else s.copy(streaming = s.streaming.copy(text = t ?: s.streaming.text, reasoning = r ?: s.streaming.reasoning))
                }
            }

            fun push() {
                if (android.os.SystemClock.uptimeMillis() - lastPush >= 50) flush()
                else if (flushJob?.isActive != true) flushJob = viewModelScope.launch { kotlinx.coroutines.delay(50); flush() }
            }

            override fun onTextDelta(fullText: String) { pendingText = fullText; push() }

            override fun onReasoningDelta(fullReasoning: String) { pendingReasoning = fullReasoning; push() }

            override fun onStepsChanged(steps: List<AgentStep>) {
                slot.update { it.copy(streaming = it.streaming.copy(steps = steps)) }
                val current = steps.lastOrNull { it.status == StepStatus.RUNNING } ?: steps.lastOrNull()
                if (current != null) {
                    val child = current.children.lastOrNull()?.title
                    AgentRunService.update(ctx, "Langkah ${steps.size} · " + current.title + (child?.let { " › $it" } ?: ""))
                }
            }

            override fun onIterationStart(iteration: Int) =
                slot.update { it.copy(streaming = it.streaming.copy(iteration = iteration)) }
        }
        try {
            val session = maybeSummarize(initialSession, agent, history)
            val usable = history.filter { !it.isError }
            val recent = usable.drop(session.summarizedCount.coerceAtMost(usable.size))
            // "/skill teks" → instruksi skill + permintaan (yang tersimpan di chat tetap teks asli).
            val expanded = folderWrap(session.id, input, planWrap((container.skillStore.expand(input) ?: input) + uploadNote(attachments))) + memoryNudge(session.id, usable)
            val inbox = com.ninedroid.app.domain.agent.SteerInbox().also { slot.steerInbox = it }
            val result = withContext(ChatSessionScope(session.id) + UserAskScope(asker) + inbox) {
                container.agentOrchestrator.run(
                    profile = agent,
                    history = recent,
                    userInput = expanded,
                    listener = listener,
                    userAttachments = attachments,
                    summary = session.summary,
                    approver = approver,
                    deepThink = local.value.deepThink,
                    workNote = retryNotes.remove(sessionId)
                        ?: history.lastOrNull()?.takeIf { it.role == MessageRole.ASSISTANT }?.let { com.ninedroid.app.domain.agent.WorkLog.note(it) }
                )
            }
            val messageId = chatRepo.newId()
            val content = result.text.ifBlank { "_(Model tidak mengembalikan teks)_" }
            chatRepo.saveMessage(
                MessageEntity(
                    id = messageId,
                    sessionId = sessionId,
                    role = MessageRole.ASSISTANT,
                    content = content,
                    stepsJson = AgentSteps.encode(result.steps),
                    providerName = result.route?.providerName,
                    keyAlias = result.route?.keyAlias,
                    model = result.route?.model,
                    promptTokens = result.promptTokens,
                    completionTokens = result.completionTokens,
                    costMicros = result.costMicros,
                    attachmentsJson = AttachmentJson.encode(result.attachments)
                )
            )
            if (container.settingsRepository.current.ttsAutoRead && local.value.sessionId == sessionId) container.tts.speak(messageId, content)
        } catch (e: CancellationException) {
            val snapshot = slot.value.streaming
            withContext(NonCancellable) {
                chatRepo.saveMessage(
                    MessageEntity(
                        id = chatRepo.newId(),
                        sessionId = sessionId,
                        role = MessageRole.ASSISTANT,
                        content = (snapshot.text.trim() + "\n\n_⏹ Dihentikan oleh pengguna._").trim(),
                        stepsJson = AgentSteps.encode(snapshot.steps),
                        providerName = snapshot.route?.providerName,
                        keyAlias = snapshot.route?.keyAlias,
                        model = snapshot.route?.model
                    )
                )
            }
            throw e
        } catch (e: Exception) {
            val snapshot = slot.value.streaming
            chatRepo.saveMessage(
                MessageEntity(
                    id = chatRepo.newId(),
                    sessionId = sessionId,
                    role = MessageRole.ASSISTANT,
                    content = e.message ?: e.javaClass.simpleName,
                    stepsJson = AgentSteps.encode(snapshot.steps),
                    providerName = snapshot.route?.providerName,
                    keyAlias = snapshot.route?.keyAlias,
                    model = snapshot.route?.model,
                    isError = true
                )
            )
        } finally {
            AgentRunService.stop(ctx)
            slot.running = false
            slot.update { SlotState() }
        }
    }

    /**
     * Jalankan [block] sebagai pekerjaan chat [sessionId]. Pekerjaan tetap berjalan saat pengguna pindah chat;
     * selesai saat chat lain sedang dibuka → tanda "jawaban baru" + notifikasi yang membuka chat itu.
     */
    private suspend fun <T> withSlot(sessionId: String, block: suspend (RunSlot) -> T): T {
        kotlin.coroutines.coroutineContext[RunSlot]?.let { if (it.sessionId == sessionId) return block(it) }
        val slot = RunSlot(sessionId).also { it.job = kotlin.coroutines.coroutineContext[Job] }
        slots.update { it + (sessionId to slot) }
        var completed = false
        try {
            return withContext(slot) { block(slot) }.also { completed = true }
        } finally {
            slots.update { if (it[sessionId] === slot) it - sessionId else it }
            if (completed && !slot.userStopped) {
                val away = local.value.sessionId != sessionId || !com.ninedroid.app.system.AppForeground.isVisible
                if (local.value.sessionId != sessionId) unseen.update { it + sessionId }
                // Run VPS saat aplikasi di latar sudah diberi notifikasi oleh RemoteChat; jangan dobel.
                if (away && (slot.remoteRun == null || com.ninedroid.app.system.AppForeground.isVisible)) viewModelScope.launch {
                    val last = chatRepo.getMessages(sessionId).lastOrNull { it.role == MessageRole.ASSISTANT }
                    val title = chatRepo.getSession(sessionId)?.title ?: "Chat"
                    AgentRunService.notifyDone(
                        container.appContext, sessionId,
                        if (last?.isError == true) "⚠️ $title" else "✅ $title",
                        last?.content?.replace(Regex("[*_`#>]"), "")?.trim()?.take(180)?.ifBlank { null } ?: "Tugas selesai"
                    )
                }
            }
        }
    }

    /** Notifikasi saat pekerjaan chat yang tidak sedang dibuka butuh perhatian (izin / pertanyaan). */
    private fun notifyIfAway(sessionId: String, title: String, text: String) {
        val away = local.value.sessionId != sessionId || !com.ninedroid.app.system.AppForeground.isVisible
        if (!away) return
        viewModelScope.launch {
            val chat = chatRepo.getSession(sessionId)?.title ?: "Chat"
            AgentRunService.notifyAttention(container.appContext, sessionId, "$title · $chat", text.take(180))
        }
    }

    init {
        // Chat samaran dari sesi aplikasi sebelumnya dihapus.
        viewModelScope.launch {
            container.folderStore.incognito.value.filter { it != local.value.sessionId }.forEach { id ->
                runCatching { purgeSession(id) }
                container.folderStore.setIncognito(id, false)
            }
        }
        watchFollowUps()
        // Ambil hasil tugas VPS / jadwal / chat VPS yang selesai saat aplikasi ditutup.
        viewModelScope.launch {
            runCatching { container.vpsTasks.sync() }
            runCatching { container.remoteChat.syncPending(skip = local.value.sessionId?.let { container.remoteChat.pendingFor(it) }) }
            watchVpsTasks()
            resumeRemote(local.value.sessionId)
        }
    }

    /**
     * Saran lanjutan: dibuat sekali untuk jawaban terakhir yang baru selesai (≤10 menit), memakai grup Utilitas.
     * Chat lama yang dibuka ulang tidak memicu panggilan baru.
     */
    private fun watchFollowUps() {
        viewModelScope.launch {
            combine(messagesFlow, viewLocal.map { it.sessionId to it.streaming.active }.distinctUntilChanged()) { msgs, (sid, busy) ->
                Triple(sid, busy, msgs.lastOrNull())
            }.distinctUntilChanged { a, b -> a.first == b.first && a.second == b.second && a.third?.id == b.third?.id && a.third?.content?.length == b.third?.content?.length }
                .collect { (sid, busy, last) ->
                    val s = container.settingsRepository.current
                    if (sid == null || busy || last == null || last.role != MessageRole.ASSISTANT || last.isError) return@collect
                    if (!s.followUps || s.guestMode || s.offlineOnly) return@collect
                    if (last.id in followAsked || System.currentTimeMillis() - last.createdAt > 10 * 60_000L) return@collect
                    if (last.content.isBlank() || last.content.contains(PLAN_MARKER)) return@collect
                    // Jawaban sudah memberi pilihan sendiri → tidak perlu saran tambahan (hemat satu panggilan model).
                    if (textQuestionOptions(last.content).isNotEmpty()) return@collect
                    followAsked += last.id
                    launch {
                        runCatching {
                            val msgs = chatRepo.getMessages(sid)
                            val q = msgs.lastOrNull { it.role == MessageRole.USER }?.content.orEmpty()
                            val agent = state.value.selectedAgent
                            val group = s.utilityGroupId ?: agent?.routerGroupId
                            val list = container.summarizer.followUps(group, q, last.content)
                            if (list.isNotEmpty()) followUpsFlow.value = last.id to list
                        }
                    }
                }
        }
    }

    companion object {
        const val MAX_ATTACHMENTS = 6
        /** Pengingat ingatan dikirim tiap N pesan pengguna. */
        const val NUDGE_EVERY = 6

        /** Perintah bawaan yang muncul di saran "/". */
        val BUILTIN_COMMANDS = listOf(
            SkillStore.Skill("baru", "Mulai chat baru", ""),
            SkillStore.Skill("ulang", "Buat ulang jawaban terakhir", ""),
            SkillStore.Skill("batal", "Hapus giliran terakhir (pesanmu + jawabannya)", ""),
            SkillStore.Skill("ringkas", "Padatkan riwayat chat ini supaya konteks ringan", ""),
            SkillStore.Skill("biaya", "Token & biaya chat ini", ""),
            SkillStore.Skill("model", "Ganti model / gaya untuk chat ini", ""),
            SkillStore.Skill("cerita", "Mode Cerita — tulis cerita panjang bab demi bab", ""),
            SkillStore.Skill("perintah", "Daftar perintah", "")
        )
    }
}

/** Dipakai bersama layar chat & daftar proyek. */
suspend fun installApkMessage(container: com.ninedroid.app.di.AppContainer, repo: String, runId: Long?): String = try {
    val apk = container.apkInstaller.download(repo, runId)
    if (container.apkInstaller.install(apk)) "Membuka instalasi ${apk.name} (${apk.length() / 1024} KB)…"
    else "Izinkan 9droid memasang aplikasi di layar yang terbuka, lalu tekan Pasang APK lagi."
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    "Gagal memasang APK: ${e.message}"
}
