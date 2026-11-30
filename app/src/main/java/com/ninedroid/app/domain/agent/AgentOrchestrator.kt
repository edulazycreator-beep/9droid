package com.ninedroid.app.domain.agent

import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.data.repository.SettingsRepository
import com.ninedroid.app.domain.agent.tools.ToolRegistry
import com.ninedroid.app.domain.llm.LlmMessage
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
    val iteration: Int = 1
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
    val iterations: Int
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
    private val settings: SettingsRepository
) {

    suspend fun run(
        profile: AgentProfileEntity,
        history: List<MessageEntity>,
        userInput: String,
        listener: AgentListener
    ): AgentResult {
        val enabled = profile.toolList()
        val toolSpecs = tools.specs(enabled)
        val messages = mutableListOf<LlmMessage>()
        messages += LlmMessage.System(buildSystemPrompt(profile, enabled))
        history
            .filter { !it.isError && it.content.isNotBlank() }
            .takeLast(MAX_HISTORY)
            .forEach { m ->
                when (m.role) {
                    MessageRole.USER -> { messages += LlmMessage.User(m.content) }
                    MessageRole.ASSISTANT -> { messages += LlmMessage.Assistant(m.content) }
                    MessageRole.SYSTEM -> Unit
                }
            }
        messages += LlmMessage.User(userInput)

        val steps = mutableListOf<AgentStep>()
        var lastRoute: RouteInfo? = null
        var promptTokens = 0
        var completionTokens = 0
        var finalText = ""
        val globalCap = settings.current.maxAgentIterations.coerceIn(1, 25)
        val maxIter = profile.maxIterations.coerceIn(1, globalCap)
        var iteration = 0

        while (iteration < maxIter) {
            iteration++
            listener.onIterationStart(iteration)
            val text = StringBuilder()
            val reasoning = StringBuilder()
            var calls: List<ToolCall> = emptyList()

            val routed = router.stream(
                groupId = profile.routerGroupId,
                request = LlmRequest(
                    messages = messages.toList(),
                    tools = toolSpecs,
                    temperature = profile.temperature,
                    maxTokens = profile.maxTokens
                ),
                listener = object : ApiRouterEngine.Listener {
                    override fun onAttempt(route: RouteInfo) {
                        lastRoute = route
                        text.setLength(0)
                        reasoning.setLength(0)
                        listener.onTextDelta("")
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
                                listener.onTextDelta(text.toString())
                            }
                            is StreamEvent.ReasoningDelta -> {
                                reasoning.append(event.text)
                                listener.onReasoningDelta(reasoning.toString())
                            }
                            is StreamEvent.ToolCalls -> { calls = event.calls }
                            is StreamEvent.Usage -> Unit
                            is StreamEvent.Finished -> Unit
                        }
                    }
                }
            )
            lastRoute = routed.route
            promptTokens += routed.promptTokens
            completionTokens += routed.completionTokens

            if (reasoning.isNotBlank()) {
                steps += AgentStep(
                    type = StepType.REASONING,
                    title = "Reasoning model (iterasi $iteration)",
                    output = reasoning.toString().trim(),
                    iteration = iteration
                )
                listener.onReasoningDelta("")
            }

            if (calls.isEmpty()) {
                finalText = text.toString()
                listener.onStepsChanged(steps.toList())
                break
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

            if (iteration >= maxIter) {
                finalText = (if (text.isNotBlank()) text.toString() + "\n\n" else "") +
                    "_Batas iterasi agent ($maxIter) tercapai sebelum jawaban akhir. " +
                    "Naikkan Max Iterations di profil agent bila diperlukan._"
                listener.onStepsChanged(steps.toList())
                break
            }

            for (call in calls) {
                val running = AgentStep(
                    type = StepType.TOOL_CALL,
                    title = call.name,
                    input = prettyArgs(call.arguments),
                    status = StepStatus.RUNNING,
                    iteration = iteration
                )
                steps += running
                listener.onStepsChanged(steps.toList())

                val result = tools.execute(call.name, call.arguments)
                val idx = steps.indexOfFirst { it.id == running.id }
                if (idx >= 0) {
                    steps[idx] = running.copy(
                        output = result.output,
                        status = if (result.isError) StepStatus.ERROR else StepStatus.DONE,
                        durationMs = result.durationMs
                    )
                }
                listener.onStepsChanged(steps.toList())
                messages += LlmMessage.ToolResult(call.id, call.name, result.output)
            }

            if (iteration == maxIter - 1) {
                messages += LlmMessage.User(
                    "[Sistem] Ini iterasi terakhir. Berikan jawaban akhir sekarang berdasarkan " +
                        "informasi yang sudah ada, tanpa memanggil tool lagi."
                )
            }
        }

        return AgentResult(
            text = finalText.trim(),
            steps = steps.toList(),
            route = lastRoute,
            promptTokens = promptTokens,
            completionTokens = completionTokens,
            iterations = iteration
        )
    }

    private fun buildSystemPrompt(profile: AgentProfileEntity, enabled: List<String>): String {
        val date = SimpleDateFormat("EEEE, dd MMMM yyyy HH:mm", Locale("id", "ID")).format(Date())
        return buildString {
            append(profile.systemPrompt.trim())
            append("\n\nWaktu perangkat saat ini: ").append(date).append('.')
            if (enabled.isNotEmpty()) {
                append("\nKamu memiliki akses ke tool: ").append(enabled.joinToString(", ")).append('.')
                append(" Panggil tool hanya bila benar-benar diperlukan, gunakan hasilnya secara jujur, ")
                append("dan jangan mengarang hasil tool.")
            }
            append("\nGunakan format Markdown (heading, list, tabel, code block berbahasa) untuk jawaban yang rapi.")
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
