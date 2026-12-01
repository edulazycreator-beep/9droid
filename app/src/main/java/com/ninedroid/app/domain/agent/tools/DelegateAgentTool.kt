package com.ninedroid.app.domain.agent.tools

import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.repository.AgentRepository
import com.ninedroid.app.domain.agent.AgentListener
import com.ninedroid.app.domain.agent.AgentOrchestrator
import com.ninedroid.app.domain.agent.AgentStep
import com.ninedroid.app.domain.agent.StepStatus
import com.ninedroid.app.domain.agent.StepType
import com.ninedroid.app.domain.llm.Schema
import com.ninedroid.app.domain.router.RouteInfo
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * Konteks eksekusi tool: membawa approver agent pemanggil dan kedalaman delegasi,
 * supaya sub-agent tetap meminta konfirmasi dan delegasi tidak berulang tanpa batas.
 */
class AgentRunContext(val approver: ToolApprover?, val depth: Int) :
    AbstractCoroutineContextElement(AgentRunContext) {
    companion object Key : CoroutineContext.Key<AgentRunContext>
}

/** Penerima progres tool yang berjalan lama (mis. langkah sub-agent) untuk ditampilkan live. */
class ToolProgress(val onChildren: (List<AgentStep>) -> Unit) :
    AbstractCoroutineContextElement(ToolProgress) {
    companion object Key : CoroutineContext.Key<ToolProgress>
}

/**
 * Mode multi-agent: agent "perencana" mendelegasikan sub-tugas ke agent lain
 * (mis. Coding Assistant, Research Agent) lalu memakai hasilnya.
 */
class DelegateAgentTool(
    private val agentRepo: AgentRepository,
    private val orchestrator: () -> AgentOrchestrator,
    private val agents: List<AgentProfileEntity> = emptyList()
) : AgentTool {

    override val name = NAME
    override val displayName = "Delegasi ke Agent"
    override val description: String
        get() = buildString {
            append("Delegasikan sub-tugas ke agent lain lalu terima hasil akhirnya. ")
            append("Pakai untuk memecah pekerjaan besar: rencanakan dulu, lalu kirim tiap bagian ke agent yang paling cocok. ")
            append("Tulis 'task' lengkap dan mandiri (agent tujuan tidak melihat percakapan ini). ")
            append("Sub-tugas yang tidak saling bergantung: panggil beberapa delegate_to_agent sekaligus dalam satu respons agar berjalan paralel.")
            val usable = agents
            if (usable.isNotEmpty()) {
                append(" Agent tersedia: ")
                append(usable.joinToString("; ") { a ->
                    val role = a.systemPrompt.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
                        .substringBefore(". ").take(140)
                    "${a.emoji} ${a.name}" + if (role.isNotBlank()) " — $role" else ""
                })
                append('.')
            }
        }

    override val parameters: JsonObject
        get() = Schema.obj(
            listOf("agent", "task"),
            "agent" to if (agents.isNotEmpty()) Schema.string("Nama agent tujuan", agents.map { it.name })
            else Schema.string("Nama agent tujuan"),
            "task" to Schema.string("Instruksi lengkap untuk agent tujuan, termasuk konteks & format hasil yang diinginkan")
        )

    /** Salinan dengan daftar agent terbaru (dipanggil saat tool di-resolve). */
    suspend fun snapshot(): DelegateAgentTool = DelegateAgentTool(agentRepo, orchestrator, agentRepo.getVisible())

    override fun risk(args: JsonObject): ToolRisk = ToolRisk(false)

    override suspend fun execute(args: JsonObject): String {
        val ctx = coroutineContext[AgentRunContext]
        val depth = ctx?.depth ?: 1
        if (depth > MAX_DEPTH) {
            throw IOException("Delegasi bertingkat tidak diizinkan. Kerjakan tugas ini langsung.")
        }
        val target = args.string("agent") ?: throw IllegalArgumentException("Parameter 'agent' wajib diisi")
        val task = args.string("task") ?: throw IllegalArgumentException("Parameter 'task' wajib diisi")
        val all = if (agents.isEmpty()) agentRepo.getVisible() else agents
        val profile = all.firstOrNull { it.name.equals(target, true) || it.id == target }
            ?: all.firstOrNull { it.name.contains(target, true) }
            ?: throw IOException("Agent '$target' tidak ditemukan. Pilihan: ${all.joinToString { it.name }}")
        val callerId = coroutineContext[AgentScope]?.agentId
        if (profile.id == callerId) throw IOException("Tidak bisa mendelegasikan ke diri sendiri. Kerjakan langsung.")

        // Sub-agent hanya boleh mendelegasikan lagi bila masih di bawah batas kedalaman.
        val canDelegate = depth < MAX_DEPTH
        val subProfile = profile.copy(
            enabledTools = profile.toolList().filter { canDelegate || it != NAME }.joinToString(","),
            systemPrompt = profile.systemPrompt.trim() + SUB_AGENT_SUFFIX
        )
        val progress = coroutineContext[ToolProgress]
        val collector = object : AgentListener {
            @Volatile var steps: List<AgentStep> = emptyList()
            @Volatile var route: RouteInfo? = null
            @Volatile var live: String = ""
            @Volatile var lastPush = 0L

            fun push(force: Boolean) {
                val now = System.currentTimeMillis()
                if (!force && now - lastPush < 400) return
                lastPush = now
                val extra = buildList {
                    route?.let {
                        if (steps.isEmpty() && live.isBlank()) add(
                            AgentStep(id = "sub-route", type = StepType.ROUTING, title = "Memakai ${it.providerName} · ${it.keyAlias}",
                                output = "${profile.name} mulai bekerja", status = StepStatus.RUNNING)
                        )
                    }
                    if (live.isNotBlank()) add(
                        AgentStep(id = "sub-live", type = StepType.REASONING, title = "Menulis",
                            output = live.takeLast(400), status = StepStatus.RUNNING)
                    )
                }
                progress?.onChildren(steps + extra)
            }

            override fun onRoute(route: RouteInfo) { this.route = route; push(true) }
            override fun onTextDelta(fullText: String) { live = fullText; push(fullText.isEmpty()) }
            override fun onReasoningDelta(fullReasoning: String) {
                if (fullReasoning.isNotBlank()) { live = fullReasoning; push(false) }
            }
            override fun onStepsChanged(steps: List<AgentStep>) { this.steps = steps; push(true) }
            override fun onIterationStart(iteration: Int) = Unit
        }
        val result = orchestrator().run(
            profile = subProfile,
            history = emptyList(),
            userInput = task,
            listener = collector,
            approver = ctx?.approver
        )
        collector.live = ""
        progress?.onChildren(result.steps)
        val toolSteps = result.steps.filter { it.type == StepType.TOOL_CALL }
        return buildString {
            append("Hasil dari ${profile.emoji} ${profile.name}")
            result.route?.let { append(" (${it.providerName} · ${it.keyAlias})") }
            append(":\n\n")
            append(ToolLimits.clip(result.text.ifBlank { "(tanpa teks)" }, MAX_REPORT))
            if (toolSteps.isNotEmpty()) {
                append("\n\n— ${toolSteps.size} tool dipakai: ")
                append(toolSteps.joinToString { s -> s.title + if (s.status == StepStatus.ERROR) " (gagal)" else "" })
            }
        }
    }

    companion object {
        const val NAME = "delegate_to_agent"
        /** Asisten → spesialis (mis. Android Builder) → peninjau (QA). Lebih dalam ditolak. */
        private const val MAX_DEPTH = 2
        private const val MAX_REPORT = 3_000
        private const val SUB_AGENT_SUFFIX =
            "\n\nKamu bekerja sebagai sub-agent untuk agent lain. Kerjakan tugasnya sampai selesai, lalu akhiri dengan " +
                "LAPORAN AKHIR ringkas (maksimal ±1.200 karakter) berisi: Hasil; File/bagian yang diubah (dengan nomor baris/commit); " +
                "Masalah tersisa. Jangan menyalin isi file lengkap atau hasil tool mentah ke laporan."
    }
}
