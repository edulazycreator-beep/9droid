package com.ninedroid.app.domain.agent

import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.data.repository.SettingsRepository
import com.ninedroid.app.domain.agent.tools.ApprovalRequest
import com.ninedroid.app.domain.agent.tools.ToolApprover
import com.ninedroid.app.domain.agent.tools.ToolExecResult
import com.ninedroid.app.domain.agent.tools.ToolProgress
import com.ninedroid.app.domain.agent.tools.RunArtifacts
import com.ninedroid.app.domain.agent.tools.AgentScope
import com.ninedroid.app.domain.agent.tools.SearchKnowledgeTool
import com.ninedroid.app.domain.agent.tools.TodoState
import com.ninedroid.app.domain.agent.tools.AgentRunContext
import com.ninedroid.app.domain.agent.tools.AskUserTool
import com.ninedroid.app.domain.agent.tools.CanvasTool
import com.ninedroid.app.domain.agent.tools.ChatSessionScope
import com.ninedroid.app.domain.agent.tools.LoadSkillTool
import com.ninedroid.app.domain.agent.tools.MemoryTool
import com.ninedroid.app.domain.agent.tools.SearchPastChatsTool
import com.ninedroid.app.domain.agent.tools.UserAskScope
import com.ninedroid.app.data.repository.CanvasStore
import com.ninedroid.app.data.repository.MemoryStore
import com.ninedroid.app.data.repository.SkillStore
import com.ninedroid.app.domain.agent.tools.TodoTool
import com.ninedroid.app.domain.agent.tools.WebSearchTool
import com.ninedroid.app.domain.pricing.PricingCatalog
import com.ninedroid.app.domain.knowledge.KnowledgeStore
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import com.ninedroid.app.domain.agent.tools.ToolLimits
import com.ninedroid.app.domain.agent.tools.ToolPolicy
import com.ninedroid.app.domain.agent.tools.ToolRegistry
import com.ninedroid.app.domain.attachments.Attachment
import com.ninedroid.app.domain.attachments.AttachmentJson
import com.ninedroid.app.domain.attachments.AttachmentKind
import com.ninedroid.app.domain.attachments.AttachmentStore
import com.ninedroid.app.domain.llm.LlmMessage
import com.ninedroid.app.domain.llm.LlmAttachment
import com.ninedroid.app.domain.llm.LlmAttachmentKind
import com.ninedroid.app.domain.llm.LlmRequest
import com.ninedroid.app.domain.llm.StreamEvent
import com.ninedroid.app.domain.llm.ToolCall
import com.ninedroid.app.domain.router.ApiRouterEngine
import com.ninedroid.app.domain.router.RouteInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@Serializable
enum class StepType { REASONING, TOOL_CALL, ROUTING }

@Serializable
enum class StepStatus { RUNNING, DONE, ERROR }

@Serializable
data class AgentStep(
    val id: String = UUID.randomUUID().toString(),
    val type: StepType,
    val title: String,
    val input: String = "",
    val output: String = "",
    val status: StepStatus = StepStatus.DONE,
    val durationMs: Long = 0L,
    val iteration: Int = 1,
    /** Langkah sub-agent (mode multi-agent), ditampilkan bertingkat. */
    val children: List<AgentStep> = emptyList()
)

object AgentSteps {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val serializer = ListSerializer(AgentStep.serializer())

    fun encode(steps: List<AgentStep>): String = json.encodeToString(serializer, steps)

    fun decode(raw: String?): List<AgentStep> =
        if (raw.isNullOrBlank()) emptyList()
        else runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(emptyList())
}

data class AgentResult(
    val text: String,
    val steps: List<AgentStep>,
    val route: RouteInfo?,
    val promptTokens: Int,
    val completionTokens: Int,
    val iterations: Int,
    val costMicros: Long = 0L,
    val usedLightRoute: Boolean = false,
    /** Gambar/berkas yang dihasilkan tool selama run (hanya di run teratas). */
    val attachments: List<Attachment> = emptyList()
)

interface AgentListener {
    fun onRoute(route: RouteInfo)
    fun onTextDelta(fullText: String)
    fun onReasoningDelta(fullReasoning: String)
    fun onStepsChanged(steps: List<AgentStep>)
    fun onIterationStart(iteration: Int)
}

/**
 * Loop ReAct / Tool-Calling: LLM -> tool_calls -> eksekusi tool -> kirim hasil -> ulangi
 * sampai model memberi jawaban akhir atau batas iterasi tercapai.
 */
class AgentOrchestrator(
    private val router: ApiRouterEngine,
    private val tools: ToolRegistry,
    private val settings: SettingsRepository,
    private val attachments: AttachmentStore,
    private val knowledge: KnowledgeStore? = null,
    private val memory: MemoryStore? = null,
    private val skills: SkillStore? = null,
    private val canvases: CanvasStore? = null
) {
    /** Model offline di HP (opsional): dipakai bila tidak ada internet / semua key gagal, atau dipaksa di Pengaturan. */
    var offline: com.ninedroid.app.domain.offline.OfflineLlm? = null
    /** Profil pengguna otomatis (ringkasan cara kerja & preferensi), dipasang oleh AppContainer. */
    var userProfile: (() -> String)? = null

    private suspend fun offlineAnswer(messages: List<LlmMessage>): String {
        val llm = offline ?: error("model offline tidak ada")
        val turns = messages.mapNotNull { m ->
            when (m) {
                is LlmMessage.User -> "user" to m.content
                is LlmMessage.Assistant -> m.content.takeIf { it.isNotBlank() }?.let { "assistant" to it }
                else -> null
            }
        }
        return llm.generate(
            com.ninedroid.app.domain.offline.OfflineLlm.chatPrompt(
                "Kamu asisten yang membantu dalam bahasa Indonesia. Jawab singkat dan jelas. Kamu sedang offline: tidak bisa mencari di internet atau memakai tool.",
                turns
            )
        )
    }

    suspend fun run(
        profile: AgentProfileEntity,
        history: List<MessageEntity>,
        userInput: String,
        listener: AgentListener,
        userAttachments: List<Attachment> = emptyList(),
        summary: String? = null,
        approver: ToolApprover? = null,
        deepThink: Boolean = false
    ): AgentResult {
        ToolLimits.maxOutput = (settings.current.toolOutputK.coerceIn(4, 200)) * 1000
        val knowledgeDocs = knowledge?.list(profile.id).orEmpty()
        // Agent yang bekerja multi-langkah otomatis mendapat daftar tugas (checklist).
        val withTodos = profile.toolList().isNotEmpty() && profile.maxIterations >= 6
        val ctx = coroutineContext
        // Kemampuan ala Claude untuk agent tingkat atas (bukan sub-agent yang dipanggil agent lain).
        val topLevel = (ctx[AgentRunContext]?.depth ?: 0) == 0
        val sessionId = ctx[ChatSessionScope]?.sessionId
        val useMemory = topLevel && memory != null && settings.current.memoryEnabled
        val extras = buildList {
            if (knowledgeDocs.isNotEmpty()) add(SearchKnowledgeTool.NAME)
            if (withTodos) add(TodoTool.NAME)
            if (topLevel) {
                if (useMemory) add(MemoryTool.NAME)
                if (sessionId != null) add(SearchPastChatsTool.NAME)
                if (ctx[UserAskScope] != null) add(AskUserTool.NAME)
                if (!skills?.all().isNullOrEmpty()) add(LoadSkillTool.NAME)
                if (skills != null && profile.toolList().isNotEmpty()) add(com.ninedroid.app.domain.agent.tools.SkillManageTool.NAME)
            }
            // Kanvas juga untuk sub-agent (mis. laporan Peneliti), tampil di jawaban agent induk.
            if (canvases != null && sessionId != null && profile.toolList().isNotEmpty()) add(CanvasTool.NAME)
        }
        // Mode tamu: hanya tool aman (tanpa GitHub, VPS, telepon, HTTP bebas).
        val guest = settings.current.guestMode
        val resolved = tools.resolve((profile.toolList() + extras).distinct().let { l -> if (guest) l.filter { it in GUEST_TOOLS } else l })
        val allToolSpecs = resolved.specs()
        val policy = ToolPolicy(profile.domainList(), profile.confirmRiskyTools, approver?.let { SerialApprover(it) })
        // Model sesuai tugas: obrolan/teks pendek → model ringan (agent, atau "Model ringan" global).
        val lightGroup = profile.lightRouterGroupId ?: settings.current.utilityGroupId
        val useLight = topLevel && lightGroup != null && lightGroup != profile.routerGroupId &&
            TaskClassifier.isLight(userInput, userAttachments.isNotEmpty())
        val groupId = if (useLight) lightGroup else profile.routerGroupId
        // Jalur cepat: pertanyaan ringan dijawab tanpa tool & instruksi kerja yang panjang.
        val fast = topLevel && !deepThink && settings.current.fastPath && FastPath.isSimple(
            userInput, userAttachments.isNotEmpty(), history.lastOrNull { it.role == MessageRole.ASSISTANT && !it.isError }?.content
        )
        val toolSpecs = if (fast) emptyList() else allToolSpecs
        // Berpikir dalam otomatis hanya untuk tugas besar (buat aplikasi, debug, dsb.); pertanyaan biasa dijawab cepat.
        if (topLevel) currentInput = userInput
        val effectiveDeep = !fast && (deepThink || (topLevel && !useLight && TaskClassifier.isHeavy(userInput)))
        // Pekerjaan latar (ringkasan) memakai model ringan bila ada, dengan grup agent sebagai cadangan.
        val utilityGroups = listOfNotNull(profile.lightRouterGroupId, settings.current.utilityGroupId, groupId).distinct()
            .ifEmpty { listOf<String?>(null) }
        val todos = TodoState()

        val messages = mutableListOf<LlmMessage>()
        val knowledgeNote = if (knowledgeDocs.isEmpty()) "" else
            "\n\nDokumen pengetahuan milikmu: " + knowledgeDocs.joinToString { "\"${it.name}\" (${it.pages} hal.)" } +
                ". Untuk pertanyaan yang berkaitan, cari dulu dengan search_knowledge dan kutip sumbernya [nama, hal. N]."
        messages += LlmMessage.System(
            if (fast) buildSystemPrompt(profile, emptyList(), summary) + claudeLikeNotes(emptySet(), false, sessionId, false) + timeNote()
            else buildSystemPrompt(profile, resolved.tools.keys.toList(), summary) + knowledgeNote +
                claudeLikeNotes(resolved.tools.keys, useMemory, sessionId, effectiveDeep) +
                timeNote()
        )
        val recent = history
            .filter { !it.isError && (it.content.isNotBlank() || it.attachmentsJson != "[]") }
            .takeLast(MAX_HISTORY)
        // Lampiran biner hanya dikirim ulang untuk 3 pesan pengguna terakhir yang memilikinya.
        val withBinary = recent
            .filter { it.role == MessageRole.USER && AttachmentJson.decode(it.attachmentsJson).any { a -> a.kind != AttachmentKind.TEXT } }
            .takeLast(3)
            .map { it.id }
            .toSet()
        recent.forEach { m ->
            when (m.role) {
                MessageRole.USER -> {
                    messages += userMessage(m.content, AttachmentJson.decode(m.attachmentsJson), includeBinary = m.id in withBinary)
                }
                MessageRole.ASSISTANT -> { messages += LlmMessage.Assistant(m.content) }
                MessageRole.SYSTEM -> Unit
            }
        }
        // Jam ditempel di pesan terakhir (bukan di instruksi sistem) supaya awalan prompt sama sepanjang hari → cache penyedia kena.
        val clock = if (topLevel) "\n\n[Jam perangkat: " + SimpleDateFormat("HH.mm", Locale("id", "ID")).format(Date()) + "]" else ""
        messages += userMessage(userInput + clock, userAttachments, includeBinary = true)
        val baseCount = messages.size
        // Sub-agent memakai wadah milik agent induk agar gambar tetap sampai ke pengguna.
        val inherited = coroutineContext[RunArtifacts]
        val artifacts = inherited ?: RunArtifacts(profile.routerGroupId)
        if (inherited == null) {
            artifacts.inputFiles = userAttachments
        }
        if (inherited == null) {
            // Gambar acuan untuk edit_image / android_set_icon: lampiran terbaru, atau gambar terakhir di riwayat.
            val current = userAttachments.filter { it.kind == AttachmentKind.IMAGE }
            artifacts.inputImages = current.ifEmpty {
                history.asReversed().asSequence()
                    .flatMap { AttachmentJson.decode(it.attachmentsJson).asSequence() }
                    .firstOrNull { it.kind == AttachmentKind.IMAGE && java.io.File(it.path).exists() }
                    ?.let { listOf(it) }.orEmpty()
            }
        }

        val steps = mutableListOf<AgentStep>()
        if (fast) {
            steps += AgentStep(type = StepType.ROUTING, title = "⚡ Jalur cepat", output = "Pertanyaan ringan — dijawab langsung tanpa tool.", iteration = 0)
            listener.onStepsChanged(steps.toList())
        }
        var lastRoute: RouteInfo? = null
        var promptTokens = 0
        var completionTokens = 0
        var costMicros = 0L
        var finalText = ""
        val globalCap = settings.current.maxAgentIterations.coerceIn(1, 50)
        // Ala Hermes: tanpa batas langkah (pengaman: deteksi putaran, batas biaya, tombol Stop, batas keras 250).
        val unlimited = topLevel && settings.current.unlimitedSteps && settings.current.workMode != "thorough"
        val perRound = if (unlimited) HARD_STEP_CAP else profile.maxIterations.coerceIn(1, globalCap)
        var maxIter = perRound
        val autoRounds = if (unlimited) 0 else settings.current.autoContinueRounds.coerceIn(0, 10)
        val timeline = mutableListOf<IterTiming>()
        var autoRoundsUsed = 0
        var iteration = 0
        var emptyRetries = 0
        // Jawaban yang terpotong batas panjang output disambung otomatis.
        val carry = StringBuilder()
        var continuations = 0
        var todoNudged = false
        val budgetMicros = (settings.current.budgetPerReplyUsd * 1_000_000).toLong()
            .let { if (settings.current.guestMode && (it == 0L || it > 50_000L)) 50_000L else it } // tamu: maks $0,05/jawaban
        var budgetLevel = 1L
        val guard = LoopGuard()
        val steer = coroutineContext[SteerInbox]

        while (iteration < maxIter) {
            iteration++
            listener.onIterationStart(iteration)
            // Arahan pengguna yang dikirim saat agent bekerja.
            if (topLevel) steer?.drain()?.forEach { note ->
                messages += LlmMessage.User("[Arahan pengguna di tengah pekerjaan — utamakan ini] $note")
                steps += AgentStep(type = StepType.ROUTING, title = "Arahan pengguna", output = note, iteration = iteration)
                listener.onStepsChanged(steps.toList())
            }
            val text = StringBuilder()
            val reasoning = StringBuilder()
            var thinkStart = 0L
            var thinkEnd = 0L
            var calls: List<ToolCall> = emptyList()
            var finishReason: String? = null

            // Ala Hermes: konteks baru dirapikan setelah 50% jendela (min. 75% untuk jendela < 512K) — agent jarang "lupa".
            val compactAt = compactThreshold(lastRoute?.model)
            if (estimateChars(messages) > compactAt) compactOldToolResults(messages, compactAt / 2)
            if (iteration > 1) {
                val before = estimateChars(messages)
                if (before > compactAt * 0.85) {
                    val summaryCost = compactConversation(messages, baseCount, utilityGroups, todos)
                    if (summaryCost != null) {
                        costMicros += summaryCost
                        steps += AgentStep(
                            type = StepType.ROUTING,
                            title = "Konteks diringkas",
                            output = "Langkah-langkah lama diringkas: ~${before / 4} → ~${estimateChars(messages) / 4} token.",
                            iteration = iteration
                        )
                        listener.onStepsChanged(steps.toList())
                    }
                }
            }
            val llmStart = System.currentTimeMillis()
            // Mode offline: dipaksa di Pengaturan, atau otomatis bila semua penyedia gagal (mis. tanpa internet).
            val offlineReady = topLevel && offline?.ready == true
            val routed = if (offlineReady && settings.current.offlineOnly) null else try { router.stream(
                groupId = groupId,
                request = LlmRequest(
                    messages = messages.toList(),
                    tools = toolSpecs,
                    temperature = profile.temperature,
                    maxTokens = profile.maxTokens,
                    deepThink = effectiveDeep
                ),
                listener = object : ApiRouterEngine.Listener {
                    override fun onAttempt(route: RouteInfo) {
                        lastRoute = route
                        text.setLength(0)
                        reasoning.setLength(0)
                        listener.onTextDelta(carry.toString())
                        listener.onRoute(route)
                    }

                    override fun onFallback(from: RouteInfo, reason: String) {
                        steps += AgentStep(
                            type = StepType.ROUTING,
                            title = "Fallback: ${from.providerName} · ${from.keyAlias}",
                            output = reason,
                            status = StepStatus.ERROR,
                            iteration = iteration
                        )
                        listener.onStepsChanged(steps.toList())
                    }

                    override suspend fun onEvent(event: StreamEvent) {
                        when (event) {
                            is StreamEvent.TextDelta -> {
                                text.append(event.text)
                                listener.onTextDelta(if (carry.isEmpty()) text.toString() else carry.toString() + text)
                            }
                            is StreamEvent.ReasoningDelta -> {
                                val nowMs = System.currentTimeMillis()
                                if (thinkStart == 0L) thinkStart = nowMs
                                thinkEnd = nowMs
                                reasoning.append(event.text)
                                listener.onReasoningDelta(reasoning.toString())
                            }
                            is StreamEvent.ToolCalls -> { calls = event.calls }
                            is StreamEvent.Usage -> Unit
                            is StreamEvent.Finished -> { finishReason = event.reason }
                        }
                    }
                }
            ) } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (offlineReady && (calls.isEmpty() || iteration == 1)) null else throw e
            }
            if (routed == null) {
                steps += AgentStep(
                    type = StepType.ROUTING, title = "📴 Mode offline — model di HP",
                    output = "Tanpa internet/tool; jawaban dari model kecil di perangkat.", iteration = iteration
                )
                listener.onStepsChanged(steps.toList())
                val answer = runCatching { offlineAnswer(messages) }.getOrElse { "Model offline gagal: ${it.message}" }
                listener.onTextDelta(answer)
                finalText = answer + "\n\n_📴 Dijawab model offline di HP._"
                break
            }
            lastRoute = routed.route
            if (topLevel) timeline += IterTiming(iteration, routed.route.model.orEmpty(), System.currentTimeMillis() - llmStart,
                routed.promptTokens, routed.completionTokens, calls.map { it.name })
            promptTokens += routed.promptTokens
            completionTokens += routed.completionTokens
            costMicros += routed.costMicros
            // Batas biaya per jawaban: berhenti & tanya pengguna sebelum melanjutkan.
            if (budgetMicros > 0 && costMicros > budgetMicros * budgetLevel && approver != null && topLevel) {
                val ok = approver.approve(
                    ApprovalRequest(
                        toolName = BUDGET_TOOL,
                        summary = "Biaya jawaban ini sudah ${PricingCatalog.formatUsd(costMicros)} (batas ${PricingCatalog.formatUsd(budgetMicros * budgetLevel)}). Lanjutkan?",
                        detail = "Agent sudah memakai $promptTokens token input & $completionTokens token output. " +
                            "Izinkan untuk melanjutkan hingga batas berikutnya (${PricingCatalog.formatUsd(budgetMicros * (budgetLevel + 1))}), atau tolak untuk berhenti di sini.\n" +
                            "Atur batas di Pengaturan → Kecerdasan agent."
                    )
                )
                if (!ok) {
                    finalText = (text.toString().trim() + "\n\n_⏸ Dihentikan: batas biaya ${PricingCatalog.formatUsd(budgetMicros * budgetLevel)} tercapai._").trim()
                    listener.onStepsChanged(steps.toList())
                    break
                }
                budgetLevel++
            }

            if (reasoning.isNotBlank()) {
                steps += AgentStep(
                    type = StepType.REASONING,
                    title = "Reasoning model (iterasi $iteration)",
                    output = reasoning.toString().trim(),
                    durationMs = (thinkEnd - thinkStart).coerceAtLeast(0L),
                    iteration = iteration
                )
                listener.onReasoningDelta("")
            }

            if (calls.isEmpty()) {
                // Respons kosong (model hanya "berpikir", kehabisan token, atau stream terputus):
                // dorong model untuk melanjutkan alih-alih berhenti tanpa jawaban.
                if (text.isBlank() && emptyRetries < MAX_EMPTY_RETRIES && iteration < maxIter) {
                    emptyRetries++
                    val cutOff = finishReason?.lowercase()?.let { it.contains("length") || it.contains("max") } == true
                    steps += AgentStep(
                        type = StepType.ROUTING,
                        title = "Respons kosong — meminta model melanjutkan ($emptyRetries/$MAX_EMPTY_RETRIES)",
                        output = if (cutOff) "Model berhenti karena batas token output." else "Model tidak mengirim teks maupun tool call.",
                        status = StepStatus.ERROR,
                        iteration = iteration
                    )
                    listener.onStepsChanged(steps.toList())
                    messages += LlmMessage.User(
                        "[Sistem] Respons terakhirmu kosong. Lanjutkan tugas: panggil tool yang diperlukan, " +
                            "atau tulis jawaban akhir sekarang secara ringkas" +
                            (if (cutOff) " (jawabanmu sebelumnya terpotong batas token, jadi buat lebih pendek)." else ".")
                    )
                    continue
                }
                val cutOff = finishReason?.lowercase()?.let { it.contains("length") || it.contains("max") } == true
                if (text.isNotBlank() && cutOff && continuations < MAX_CONTINUATIONS) {
                    // Jawaban terpotong batas token output: minta model menyambung persis dari kata terakhir.
                    continuations++
                    carry.append(text)
                    messages += LlmMessage.Assistant(text.toString())
                    messages += LlmMessage.User(
                        "[Sistem] Jawabanmu terpotong karena batas panjang output. Lanjutkan PERSIS dari karakter terakhir " +
                            "tanpa mengulang, tanpa pembuka, dan tanpa merangkum ulang."
                    )
                    steps += AgentStep(
                        type = StepType.ROUTING,
                        title = "Jawaban terpotong — menyambung otomatis ($continuations/$MAX_CONTINUATIONS)",
                        output = "Model berhenti karena batas token output (${finishReason}).",
                        iteration = iteration
                    )
                    listener.onStepsChanged(steps.toList())
                    iteration-- // sambungan tidak dihitung sebagai langkah
                    continue
                }
                if (!todoNudged && carry.isEmpty() && todos.items.isNotEmpty() && todos.openCount > 0 && iteration < maxIter) {
                    // Seperti Claude: jangan berhenti saat checklist masih terbuka tanpa penjelasan.
                    todoNudged = true
                    messages += LlmMessage.Assistant(text.toString())
                    messages += LlmMessage.User(
                        "[Sistem] Masih ada ${todos.openCount} tugas belum selesai di daftarmu:\n${todos.render()}\n" +
                            "Lanjutkan mengerjakannya. Bila memang tidak perlu/tidak bisa, perbarui daftar dengan update_todos " +
                            "lalu jelaskan singkat ke pengguna."
                    )
                    continue
                }
                finalText = (carry.toString() + text).ifBlank { emptyAnswerFallback(steps, finishReason) }
                listener.onStepsChanged(steps.toList())
                break
            }
            if (carry.isNotEmpty()) {
                // Setelah sambungan, model memanggil tool: anggap teks tadi sebagai catatan, mulai bersih.
                steps += AgentStep(type = StepType.REASONING, title = "Catatan sebelum lanjut", output = carry.toString().trim(), iteration = iteration)
                carry.setLength(0)
            }

            // Tool call terpotong batas token output: argumennya tidak utuh, jangan dijalankan.
            val callCut = finishReason?.lowercase()?.let { it.contains("length") || it.contains("max") } == true
            if (callCut && continuations < MAX_CONTINUATIONS) {
                continuations++
                steps += AgentStep(
                    type = StepType.ROUTING,
                    title = "Panggilan tool terpotong — meminta model memecah pekerjaan",
                    output = "Model berhenti karena batas token output saat menulis argumen ${calls.joinToString { it.name }}.",
                    status = StepStatus.ERROR,
                    iteration = iteration
                )
                listener.onStepsChanged(steps.toList())
                messages += LlmMessage.User(
                    "[Sistem] Panggilan tool terakhirmu terpotong karena batas panjang output, jadi TIDAK dijalankan. " +
                        "Pecah menjadi beberapa panggilan kecil: maksimal satu file per panggilan, dan file sangat besar dibagi " +
                        "(tulis kerangka dulu, lalu tambah bagian dengan github_edit_file)."
                )
                listener.onTextDelta(carry.toString())
                continue
            }
            // Teks sebelum tool call = langkah berpikir (Thought) ala ReAct.
            if (text.isNotBlank()) {
                steps += AgentStep(
                    type = StepType.REASONING,
                    title = "Pemikiran (iterasi $iteration)",
                    output = text.toString().trim(),
                    iteration = iteration
                )
            }
            listener.onTextDelta("")
            messages += LlmMessage.Assistant(text.toString(), calls)

            if (iteration >= maxIter && autoRoundsUsed < autoRounds) {
                autoRoundsUsed++
                maxIter += perRound
                steps += AgentStep(
                    type = StepType.ROUTING,
                    title = "Batas langkah tercapai — lanjut otomatis ($autoRoundsUsed/$autoRounds)",
                    output = "Ditambah $perRound langkah. Atur di Pengaturan → Lanjutan → Lanjut otomatis.",
                    iteration = iteration
                )
                listener.onStepsChanged(steps.toList())
            }
            if (iteration >= maxIter) {
                // Ringkas progres supaya tombol "Lanjutkan" bisa meneruskan tanpa kehilangan konteks.
                val progress = runCatching {
                    summarizeSteps(messages.subList(baseCount, messages.size).toList(), utilityGroups)
                }.getOrNull()
                progress?.let { costMicros += it.second }
                finalText = buildString {
                    if (text.isNotBlank()) append(text.toString().trim()).append("\n\n")
                    append(ITERATION_LIMIT_MARKER).append(" ($maxIter langkah). Tekan **Lanjutkan** untuk meneruskan.")
                    progress?.first?.let { append("\n\n**Progres sejauh ini:**\n").append(it) }
                    todos.render().takeIf { it.isNotEmpty() }?.let { append("\n\n**Daftar tugas:**\n").append(it) }
                }
                listener.onStepsChanged(steps.toList())
                break
            }

            val runningSteps = calls.map { call ->
                AgentStep(
                    type = StepType.TOOL_CALL,
                    title = call.name,
                    input = prettyArgs(call.arguments),
                    status = StepStatus.RUNNING,
                    iteration = iteration
                )
            }
            synchronized(steps) { steps += runningSteps }
            listener.onStepsChanged(snapshot(steps))

            suspend fun runOne(i: Int): ToolExecResult {
                val call = calls[i]
                val stepId = runningSteps[i].id
                val progress = ToolProgress { children ->
                    synchronized(steps) {
                        val idx = steps.indexOfFirst { it.id == stepId }
                        if (idx >= 0) steps[idx] = steps[idx].copy(children = children)
                    }
                    listener.onStepsChanged(snapshot(steps))
                }
                val result = withContext(progress + artifacts + AgentScope(profile.id) + todos) {
                    resolved.execute(call.name, call.arguments, policy)
                }
                synchronized(steps) {
                    val idx = steps.indexOfFirst { it.id == stepId }
                    if (idx >= 0) {
                        steps[idx] = steps[idx].copy(
                            output = result.output,
                            status = if (result.isError) StepStatus.ERROR else StepStatus.DONE,
                            durationMs = result.durationMs
                        )
                    }
                }
                listener.onStepsChanged(snapshot(steps))
                return result
            }

            // Ala Hermes: semua tool dalam satu langkah jalan bersamaan, kecuali yang interaktif (ask_user) atau menulis ke GitHub
            // (commit bersamaan ke branch yang sama bisa bentrok). Izin tetap muncul satu per satu (SerialApprover).
            val parallel = calls.size > 1 && calls.none { c ->
                c.name == AskUserTool.NAME || (c.name.startsWith("github_") && c.name !in PARALLEL_SAFE)
            }
            val toolStart = System.currentTimeMillis()
            val results: List<ToolExecResult> = if (parallel) {
                coroutineScope { calls.indices.map { i -> async { runOne(i) } }.awaitAll() }
            } else {
                calls.indices.map { runOne(it) }
            }
            timeline.lastOrNull()?.takeIf { it.iteration == iteration }?.toolMs = System.currentTimeMillis() - toolStart
            calls.forEachIndexed { i, call ->
                // Hasil panjang (log build, file besar) dipangkas ke bagian penting agar model cepat & fokus.
                messages += LlmMessage.ToolResult(call.id, call.name, smartTrim(results[i].output))
            }
            // Deteksi putaran & batas percobaan: tool/error yang sama berulang → paksa ganti pendekatan.
            guard.record(calls, results)?.let { nudge ->
                steps += AgentStep(
                    type = StepType.ROUTING, title = "🌀 Pengaman putaran — agent tersendat, diminta ganti pendekatan",
                    output = nudge.reason, status = StepStatus.ERROR, iteration = iteration
                )
                listener.onStepsChanged(steps.toList())
                messages += LlmMessage.User(nudge.message)
            }
            artifacts.drainVision().takeIf { it.isNotEmpty() }?.let { imgs ->
                messages += LlmMessage.User(
                    "[Gambar dari tool di atas (mis. screenshot halaman) — periksa tampilannya secara teliti]",
                    imgs.take(3).mapIndexed { n, (mime, b64) -> LlmAttachment(LlmAttachmentKind.IMAGE, mime, "screenshot-${n + 1}", b64) }
                )
            }

            if (iteration == maxIter - 1 && autoRoundsUsed >= autoRounds) {
                messages += LlmMessage.User(
                    "[Sistem] Ini iterasi terakhir. Berikan jawaban akhir sekarang berdasarkan " +
                        "informasi yang sudah ada, tanpa memanggil tool lagi."
                )
            }
        }

        if (timeline.size >= 2) steps += timelineStep(timeline)
        return AgentResult(
            text = finalText.trim(),
            steps = steps.toList(),
            route = lastRoute,
            promptTokens = promptTokens,
            completionTokens = completionTokens,
            iterations = iteration,
            costMicros = costMicros,
            usedLightRoute = useLight,
            attachments = if (inherited == null) artifacts.all() else emptyList()
        )
    }

    private fun userMessage(content: String, items: List<Attachment>, includeBinary: Boolean): LlmMessage.User {
        if (items.isEmpty()) return LlmMessage.User(content)
        val textParts = items.mapNotNull { attachments.inlineText(it) }
        val binary = if (includeBinary) items.mapNotNull { attachments.toLlm(it) } else emptyList()
        val omitted = if (includeBinary) emptyList() else items.filter { it.kind != AttachmentKind.TEXT }.map { it.name }
        val full = buildString {
            textParts.forEach { append(it).append("\n\n") }
            if (omitted.isNotEmpty()) append("[Lampiran sebelumnya: ").append(omitted.joinToString()).append("]\n\n")
            append(content)
        }.trim()
        return LlmMessage.User(full, binary)
    }

    /**
     * Ringkas iterasi lama (setelah pesan pengguna, sebelum langkah terakhir) menjadi satu ringkasan progres,
     * seperti "compaction" pada agent coding. Mengembalikan biaya ringkasan, atau null bila tidak dilakukan.
     */
    private suspend fun compactConversation(
        messages: MutableList<LlmMessage>,
        baseCount: Int,
        groups: List<String?>,
        todos: TodoState
    ): Long? {
        val lastAssistant = messages.indexOfLast { it is LlmMessage.Assistant && it.toolCalls.isNotEmpty() }
        if (lastAssistant <= baseCount + 2) return null
        val middle = messages.subList(baseCount, lastAssistant).toList()
        val (summary, cost) = summarizeSteps(middle, groups) ?: return null
        middle.indices.forEach { _ -> messages.removeAt(baseCount) }
        val todoText = todos.render().takeIf { it.isNotEmpty() }?.let { "\n\n[Daftar tugas saat ini]\n$it" }.orEmpty()
        messages.add(baseCount, LlmMessage.Assistant("[Ringkasan progres sejauh ini]\n$summary$todoText"))
        messages.add(baseCount + 1, LlmMessage.User("[Sistem] Riwayat langkah lama sudah diringkas di atas. Lanjutkan tugas dari langkah terakhir."))
        return cost
    }

    /** Ringkas langkah-langkah agent (tool call & hasil) menjadi ringkasan progres. */
    private suspend fun summarizeSteps(middle: List<LlmMessage>, groups: List<String?>): Pair<String, Long>? {
        for (g in groups) {
            summarizeStepsWith(middle, g)?.let { return it }
        }
        return null
    }

    private suspend fun summarizeStepsWith(middle: List<LlmMessage>, groupId: String?): Pair<String, Long>? {
        val transcript = buildString {
            middle.forEach { m ->
                when (m) {
                    is LlmMessage.Assistant -> {
                        if (m.content.isNotBlank()) append("ASISTEN: ").append(m.content.take(1_500)).append("\n")
                        m.toolCalls.forEach { c -> append("PANGGIL ").append(c.name).append(' ').append(c.arguments.take(400)).append("\n") }
                    }
                    is LlmMessage.ToolResult -> append("HASIL ").append(m.toolName).append(": ").append(m.content.take(1_200)).append("\n")
                    is LlmMessage.User -> append("SISTEM/USER: ").append(m.content.take(400)).append("\n")
                    is LlmMessage.System -> Unit
                }
                append('\n')
            }
        }.take(60_000)
        val out = StringBuilder()
        val routed = runCatching {
            router.stream(
                groupId = groupId,
                request = LlmRequest(
                    messages = listOf(
                        LlmMessage.System(
                            "Kamu meringkas progres kerja sebuah AI agent agar ia bisa melanjutkan tanpa riwayat lengkap. " +
                                "Tulis dalam bahasa yang sama dengan tugasnya, maksimal 250 kata, dengan bagian: " +
                                "1) Tujuan, 2) Yang sudah dilakukan & hasil penting (nama file, nomor baris, nilai/temuan kunci, commit), " +
                                "3) Kesalahan yang sudah dicoba & penyebabnya, 4) Langkah berikutnya. Jangan sertakan isi file panjang."
                        ),
                        LlmMessage.User(transcript)
                    ),
                    temperature = 0.2f,
                    maxTokens = 1_200
                ),
                listener = object : ApiRouterEngine.Listener {
                    override fun onAttempt(route: RouteInfo) { out.setLength(0) }
                    override suspend fun onEvent(event: StreamEvent) {
                        if (event is StreamEvent.TextDelta) out.append(event.text)
                    }
                }
            )
        }.getOrNull() ?: return null
        val summary = out.toString().trim()
        if (summary.length < 40) return null
        return summary to routed.costMicros
    }

    private fun buildSystemPrompt(profile: AgentProfileEntity, enabled: List<String>, summary: String?): String {
        return buildString {
            append(profile.systemPrompt.trim())
            // Skill standar kerja agent ini (agen-<nama>) + aturan tanya dulu sampai paham.
            skills?.playbookPointer(profile.name)?.let { append(it) }
            append(com.ninedroid.app.data.repository.ClaudeSkills.rules(
                ask = AskUserTool.NAME in enabled && settings.current.clarifyFirst,
                plan = settings.current.planFirst,
                tools = enabled.isNotEmpty(),
                web = enabled.any { it == "web_search" || it == "web_fetch" }
            ))
            if (enabled.isNotEmpty()) {
                append("\nKamu memiliki akses ke tool: ").append(enabled.joinToString(", ")).append('.')
                append(" Panggil tool hanya bila benar-benar diperlukan, gunakan hasilnya secara jujur, ")
                append("dan jangan mengarang hasil tool.")
            }
            if ("github_edit_file" in enabled) append(CODE_WORKFLOW)
            if (TodoTool.NAME in enabled) {
                append("\nUntuk pekerjaan dengan 3 langkah atau lebih: susun daftar tugas dengan ${TodoTool.NAME} di awal, ")
                append("tandai satu tugas in_progress saat dikerjakan dan done begitu selesai. Untuk pertanyaan sederhana, jangan buat daftar.")
            }
            append("\nGunakan format Markdown (heading, list, tabel, code block berbahasa) untuk jawaban yang rapi.")
            if (enabled.isNotEmpty()) append(EFFICIENT_WORK)
            if (enabled.any { it.startsWith("runner__") || it == "shell" }) append(VPS_BUILD_RULES)
            if (!summary.isNullOrBlank()) {
                append("\n\nRingkasan percakapan sebelumnya (pesan lama telah diringkas):\n").append(summary)
            }
        }
    }

    /** System prompt lengkap untuk agent yang dijalankan di VPS (mode VPS). */
    /** Permintaan terakhir pengguna (untuk memilih skill yang relevan di prompt). */
    @Volatile private var currentInput: String? = null

    fun remoteSystemPrompt(profile: AgentProfileEntity, summary: String?, sessionId: String?, deepThink: Boolean, input: String? = null): String {
        if (input != null) currentInput = input
        val names = setOf(WebSearchTool.NAME, AskUserTool.NAME, CanvasTool.NAME, LoadSkillTool.NAME)
        val useMemory = memory != null && settings.current.memoryEnabled
        return buildSystemPrompt(profile, (names + "shell").toList(), summary) +
            claudeLikeNotes(names, useMemory, sessionId, deepThink) + timeNote()
    }

    /** Tanggal saja (berubah sekali sehari) supaya instruksi sistem stabil & bisa di-cache penyedia; jam ada di pesan terakhir. */
    private fun timeNote(): String =
        "\n\nTanggal hari ini (perangkat): " + SimpleDateFormat("EEEE, dd MMMM yyyy", Locale("id", "ID")).format(Date()) + "."

    /** Gaya jawaban, mode berpikir, ingatan, skill, dan kanvas di chat ini. */
    private fun claudeLikeNotes(enabled: Set<String>, useMemory: Boolean, sessionId: String?, deepThink: Boolean): String = buildString {
        when (settings.current.responseStyle) {
            "ringkas" -> append("\n\nGaya jawaban: ringkas & langsung ke inti; hindari pembuka dan pengulangan; pakai poin hanya bila perlu.")
            "penjelasan" -> append("\n\nGaya jawaban: menjelaskan dengan sabar seperti guru — beri alasan, contoh konkret, dan langkah demi langkah.")
            "formal" -> append("\n\nGaya jawaban: formal dan profesional, bahasa baku.")
            "santai" -> append("\n\nGaya jawaban: santai dan bersahabat seperti teman, tetap jelas dan akurat.")
        }
        when (settings.current.replyLanguage) {
            "id" -> append("\n\nBahasa jawaban: selalu bahasa Indonesia, walau pengguna menulis dalam bahasa lain.")
            "en" -> append("\n\nReply language: always answer in English, even if the user writes in another language.")
            "ms" -> append("\n\nBahasa jawapan: sentiasa dalam Bahasa Melayu.")
            else -> append("\n\nBahasa jawaban: ikuti bahasa yang dipakai pengguna di pesan terakhirnya.")
        }
        if (deepThink) {
            append("\n\nMode BERPIKIR DALAM aktif: sebelum menjawab atau bertindak, analisis masalah secara menyeluruh — ")
            append("pahami tujuan sebenarnya, pertimbangkan beberapa pendekatan beserta kelemahannya, cari kasus tepi, ")
            append("verifikasi fakta/hitungan dengan tool bila bisa, lalu periksa ulang jawaban akhir sebelum dikirim.")
        }
        if (AskUserTool.NAME in enabled && !settings.current.clarifyFirst) {
            append("\nBila permintaan untuk pekerjaan besar ambigu dan salah tebak mahal, tanyakan dulu dengan ask_user (pilihan singkat). ")
            append("Untuk hal kecil, putuskan sendiri dan sebutkan asumsimu.")
        }
        if (CanvasTool.NAME in enabled) {
            append("\nHasil panjang yang akan disimpan/diedit/dibagikan (dokumen, halaman HTML, kode satu file) tulis di canvas, bukan di chat.")
            val list = sessionId?.let { canvases?.forSession(it) }.orEmpty()
            if (list.isNotEmpty()) {
                append(" Kanvas di chat ini (ubah dengan action=update/edit + id): ")
                append(list.takeLast(8).joinToString("; ") { "id=${it.id} \"${it.title}\" v${it.versions} (${it.type})" })
                append('.')
            }
        }
        if (LoadSkillTool.NAME in enabled) {
            val list = com.ninedroid.app.data.repository.ClaudeSkills.skillList(currentInput, skills)
            if (list.isNotBlank()) {
                append("\n\nSkill tersedia (muat dengan load_skill bila tugas cocok; pengguna juga bisa memanggil /nama):\n").append(list)
            }
        }
        if (SearchPastChatsTool.NAME in enabled) {
            append("\nBila pengguna merujuk percakapan lama, cari dengan search_past_chats.")
        }
        if (useMemory && !com.ninedroid.app.data.repository.FolderStore.isIncognito(sessionId)) {
            userProfile?.invoke()?.takeIf { it.isNotBlank() }?.let {
                append("\n\nProfil pengguna (ringkasan otomatis dari chat-chat sebelumnya; sesuaikan cara menjawab, jangan dibacakan):\n").append(it)
            }
            val block = memory?.promptBlock().orEmpty()
            append("\n\nIngatan jangka panjang tentang pengguna (dari chat-chat sebelumnya; pakai bila relevan, jangan diumbar):\n")
            append(block.ifBlank { "(belum ada)" })
            append("\nSimpan fakta/preferensi penting yang dinyatakan pengguna dengan tool memory (action=save) secara diam-diam; ")
            append("perbarui/hapus bila pengguna mengoreksi atau minta dilupakan.")
        }
    }

    private fun prettyArgs(raw: String): String = try {
        val el = Json.parseToJsonElement(raw.ifBlank { "{}" })
        prettyJson.encodeToString(kotlinx.serialization.json.JsonElement.serializer(), el)
    } catch (e: Exception) {
        raw
    }

    companion object {
        private const val MAX_HISTORY = 30
        private val prettyJson = Json { prettyPrint = true }
    }
}

private fun snapshot(steps: MutableList<AgentStep>): List<AgentStep> = synchronized(steps) { steps.toList() }

/** Nama tool yang aman dijalankan bersamaan. */
private val PARALLEL_SAFE = setOf(
    "delegate_to_agent", "web_fetch", "web_search", "calculator", "github_read_file", "github_grep", "github_commit_diff",
    "image_transform", "search_knowledge", "search_past_chats", "load_skill",
    // Tool VPS yang hanya membaca.
    "runner__read_file", "runner__list_files", "runner__web_fetch", "runner__web_search", "runner__job_status", "runner__runner_info"
)

/** Tool yang boleh dipakai dalam mode tamu/anak. */
private val GUEST_TOOLS = setOf("web_search", "web_fetch", "calculator", "ask_user", "canvas", "update_todos", "generate_image", "load_skill")

/** Aturan kerja efisien (anti mutar-mutar) untuk semua agent yang memakai tool. */
private const val EFFICIENT_WORK = """

CARA KERJA:
- Tool yang tidak saling bergantung panggil SEKALIGUS dalam satu langkah (dijalankan bersamaan).
- Jangan membaca ulang yang sudah ada di percakapan; ubah file dengan edit kecil, bukan menulis ulang.
- Error yang sama maks 3 percobaan, lalu ganti pendekatan atau laporkan: yang dicoba, dugaan penyebab, pilihan berikutnya.
- Berhenti begitu selesai; laporan singkat (hasil, yang perlu dicek pengguna).
- Di repo: baca .9droid/notes.md bila ada; perbarui singkat (maks ±60 baris) setelah menemukan cara build/perbaikan penting."""

/** Aturan build cepat bila agent punya komputer VPS. */
private const val VPS_BUILD_RULES = """
- Build & uji aplikasi di VPS Runner (jauh lebih cepat dari GitHub Actions); GitHub Actions cukup untuk rilis akhir.
- Sebelum build APK penuh, cek cepat dulu: ./gradlew compileDebugKotlin --console=plain (error ketahuan dalam detik). Baru assembleDebug setelah lolos.
- Di VPS, catatan proyek .9droid/notes.md jangan di-commit: tambahkan .9droid/ ke .git/info/exclude.
- Perintah yang bisa lama/macet: beri batas waktu (timeout 600 …) dan jangan menunggu input interaktif (pakai -y / --no-input)."""

/** Kotak arahan pengguna saat agent bekerja (tombol "Arahkan"). */
class SteerInbox : kotlin.coroutines.AbstractCoroutineContextElement(SteerInbox) {
    companion object Key : kotlin.coroutines.CoroutineContext.Key<SteerInbox>
    private val queue = java.util.concurrent.ConcurrentLinkedQueue<String>()
    fun post(text: String) { if (text.isNotBlank()) queue.add(text.trim()) }
    fun drain(): List<String> = generateSequence { queue.poll() }.toList()
}

/** Pemangkasan cerdas: awal + baris error (dengan konteks) + akhir. */
internal fun smartTrim(out: String, limit: Int = 7000): String {
    if (out.length <= limit) return out
    val lines = out.lines()
    val err = Regex("(?i)(error|exception|failed|failure|fatal|unresolved|cannot|not found|e: |warning: .*deprecated)")
    val keep = sortedSetOf<Int>()
    lines.forEachIndexed { i, l -> if (err.containsMatchIn(l)) (maxOf(0, i - 2)..minOf(lines.lastIndex, i + 2)).forEach { keep += it } }
    val head = out.take(1500)
    val tail = out.takeLast(2000)
    val middle = buildString {
        var prev = -2
        for (i in keep) {
            if (length > limit - 3800) break
            if (i != prev + 1) append("…\n")
            append(lines[i].take(300)).append('\n')
            prev = i
        }
    }
    return head + "\n\n…[dipangkas: ${out.length} karakter → bagian penting saja]…\n" +
        (if (middle.isNotBlank()) "Baris error yang relevan:\n$middle\n" else "") + "…\n" + tail
}

/** Mendeteksi agent yang mengulang langkah atau error yang sama. */
private class LoopGuard {
    class Nudge(val reason: String, val message: String)
    private val calls = HashMap<String, Int>()
    private val errors = HashMap<String, Int>()
    private var nudges = 0

    fun record(batch: List<ToolCall>, results: List<ToolExecResult>): Nudge? {
        var reason: String? = null
        batch.forEachIndexed { i, c ->
            val sig = c.name + ":" + c.arguments.replace(Regex("\\s+"), "").take(400)
            val n = (calls[sig] ?: 0) + 1
            calls[sig] = n
            if (n >= 3) reason = "Memanggil ${c.name} dengan isi yang sama $n kali."
            val r = results.getOrNull(i)
            if (r != null && r.isError) {
                val e = c.name + ":" + r.output.lowercase().replace(Regex("[0-9]+"), "#").take(160)
                val m = (errors[e] ?: 0) + 1
                errors[e] = m
                if (m >= 3) reason = "Error yang sama muncul $m kali di ${c.name}."
            }
        }
        val why = reason ?: return null
        nudges++
        calls.clear()
        errors.clear()
        val msg = if (nudges >= 3) {
            "[Sistem] Kamu sudah beberapa kali tersendat ($why). BERHENTI memanggil tool. Tulis jawaban akhir sekarang: " +
                "apa yang sudah dicoba, dugaan penyebab masalah, dan 2–3 pilihan langkah berikutnya untuk pengguna."
        } else {
            "[Sistem] Kamu mengulang langkah yang sama ($why). Jangan ulangi. Pikirkan penyebabnya, lalu GANTI pendekatan " +
                "(baca bagian lain, cek asumsi, cara lain), atau tanyakan pengguna dengan ask_user bila butuh keputusan."
        }
        return Nudge(why, msg)
    }
}

/** Menjamin dialog konfirmasi muncul satu per satu walau tool berjalan paralel. */
private class SerialApprover(private val inner: ToolApprover) : ToolApprover {
    private val mutex = Mutex()
    override suspend fun approve(request: ApprovalRequest): Boolean = mutex.withLock { inner.approve(request) }
}

private const val MAX_EMPTY_RETRIES = 2

/** Penjelasan yang berguna bila model tetap tidak mengirim jawaban. */
private fun emptyAnswerFallback(steps: List<AgentStep>, finishReason: String?): String {
    val tools = steps.filter { it.type == StepType.TOOL_CALL }
    return buildString {
        append("_Model tidak memberi jawaban akhir")
        if (finishReason != null) append(" (finish: ").append(finishReason).append(")")
        append("._")
        if (tools.isNotEmpty()) {
            append("\n\nLangkah yang sudah dijalankan: ")
            append(tools.joinToString { t -> t.title + if (t.status == StepStatus.ERROR) " (gagal)" else "" })
            append('.')
        }
        append("\n\nCoba **Buat ulang**, mulai chat baru agar konteks lebih ringan, atau pakai grup router/model lain.")
    }
}

private const val TOOL_CONTEXT_BUDGET = 60_000
private const val COMPACT_KEEP = 1_500

/**
 * Hasil tool dari iterasi lama dipangkas bila total konteks tool membengkak,
 * supaya request tetap ringan (lebih murah & lebih jarang gagal di provider).
 * Hasil dari pemanggilan terakhir selalu dibiarkan utuh.
 */
private fun compactOldToolResults(messages: MutableList<LlmMessage>, budget: Int = TOOL_CONTEXT_BUDGET) {
    val toolIdx = messages.indices.filter { messages[it] is LlmMessage.ToolResult }
    if (toolIdx.isEmpty()) return
    var total = toolIdx.sumOf { (messages[it] as LlmMessage.ToolResult).content.length }
    if (total <= budget) return
    val lastAssistant = messages.indexOfLast { it is LlmMessage.Assistant }
    for (i in toolIdx) {
        if (total <= budget) break
        if (i > lastAssistant) continue
        val r = messages[i] as LlmMessage.ToolResult
        if (r.content.length <= COMPACT_KEEP + 200) continue
        val cut = r.content.take(COMPACT_KEEP) +
            "\n…[${r.content.length - COMPACT_KEEP} karakter hasil lama dipangkas untuk menghemat konteks. Tool ini SUDAH dijalankan — " +
            "jangan diulang; baca ulang bagian tertentu hanya bila benar-benar perlu]"
        total -= r.content.length - cut.length
        messages[i] = r.copy(content = cut)
    }
}

private const val CONTEXT_COMPACT_CHARS = 336_000 // model tak dikenal: anggap 128 rb token → ringkas di ±75%
private const val HARD_STEP_CAP = 250

private class IterTiming(val iteration: Int, val model: String, val llmMs: Long, val pt: Int, val ct: Int, val tools: List<String>) {
    var toolMs = 0L
}

/** Rincian waktu & token per langkah (panel "⏱"): terlihat langkah mana yang lambat dan model mana yang dipakai. */
private fun timelineStep(tl: List<IterTiming>): AgentStep {
    val totalMs = tl.sumOf { it.llmMs + it.toolMs }
    val tokens = tl.sumOf { it.pt + it.ct }
    val slow = tl.maxBy { it.llmMs + it.toolMs }
    fun sec(ms: Long) = String.format(Locale.US, "%.1f", ms / 1000.0)
    val rows = tl.takeLast(60).joinToString("\n") {
        "| ${it.iteration} | ${it.model.take(28)} | ${sec(it.llmMs)} | ${sec(it.toolMs)} | ${it.pt} | ${it.ct} | ${it.tools.joinToString().take(60)} |"
    }
    return AgentStep(
        type = StepType.ROUTING,
        title = "⏱ ${tl.size} langkah · ${totalMs / 1000} dtk · $tokens token",
        output = "Langkah terlama: #${slow.iteration} (${sec(slow.llmMs + slow.toolMs)} dtk)\n\n" +
            "| # | Model | Model (dtk) | Tool (dtk) | Token masuk | Token keluar | Tool |\n|---|---|---|---|---|---|---|\n" + rows
    )
}
private const val MAX_CONTINUATIONS = 3
const val BUDGET_TOOL = "batas_biaya"

/**
 * Ambang peringkasan konteks dalam karakter, mengikuti context window model:
 * ala Hermes: 50% jendela, minimal 75% untuk jendela < 512K (≈3,5 karakter/token). Model tak dikenal → anggap 128K.
 */
private fun compactThreshold(model: String?): Int {
    if (model.isNullOrBlank() || !PricingCatalog.isKnown(model)) return CONTEXT_COMPACT_CHARS
    val win = PricingCatalog.contextWindow(model)
    return (win * (if (win >= 512_000) 0.5 else 0.75) * 3.5).toInt().coerceIn(60_000, 1_200_000)
}

private fun estimateChars(messages: List<LlmMessage>): Int = messages.sumOf { m ->
    when (m) {
        is LlmMessage.System -> m.content.length
        is LlmMessage.User -> m.content.length
        is LlmMessage.Assistant -> m.content.length + m.toolCalls.sumOf { it.arguments.length + it.name.length }
        is LlmMessage.ToolResult -> m.content.length
    }
}

private const val CODE_WORKFLOW = """

Alur kerja kode (hemat konteks, wajib diikuti):
1. Temukan lokasi dengan github_grep (cari nama fungsi/kelas/selector), jangan membaca seluruh repo.
2. Baca HANYA rentang baris yang relevan dengan github_read_file (start_line/end_line).
3. Ubah dengan github_edit_file: old_text disalin persis dari hasil baca + 2–3 baris konteks agar unik. Beberapa perubahan di satu file → pakai 'edits' dalam satu commit.
4. Jangan menulis ulang file utuh (push_files / create_or_update_file) untuk mengubah file yang sudah ada; itu hanya untuk file baru.
5. Bila github_edit_file gagal, perbaiki old_text berdasarkan potongan yang ditunjukkan di pesan error, jangan menyerah.
6. Akhiri dengan ringkasan singkat: file & bagian yang diubah, commit, dan cara mengecek hasilnya."""

/** Penanda pesan yang berhenti karena batas iterasi (UI menampilkan tombol Lanjutkan). */
const val ITERATION_LIMIT_MARKER = "⏸️ Batas langkah tercapai"
