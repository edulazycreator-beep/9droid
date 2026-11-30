package com.ninedroid.app.ui.screens

import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.ApiKeyEntity
import com.ninedroid.app.data.local.entity.ChatSessionEntity
import com.ninedroid.app.data.local.entity.CustomToolEntity
import com.ninedroid.app.data.local.entity.McpServerEntity
import com.ninedroid.app.data.repository.McpToolInfo
import com.ninedroid.app.data.repository.ToolJson
import com.ninedroid.app.data.repository.ToolParam
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.local.entity.RoutingLogEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.data.model.RoutingEvent
import com.ninedroid.app.data.model.RoutingStrategy
import com.ninedroid.app.domain.agent.AgentStep
import com.ninedroid.app.domain.agent.AgentSteps
import com.ninedroid.app.domain.agent.StepStatus
import com.ninedroid.app.domain.agent.StepType
import com.ninedroid.app.domain.router.RouteInfo
import com.ninedroid.app.ui.screens.agents.AgentConfigState
import com.ninedroid.app.ui.screens.agents.ToolInfo
import com.ninedroid.app.ui.screens.chat.ChatUiState
import com.ninedroid.app.ui.screens.chat.StreamingState
import com.ninedroid.app.ui.screens.keys.GroupWithMembers
import com.ninedroid.app.ui.screens.keys.KeyPoolState
import com.ninedroid.app.ui.screens.keys.ProviderWithKeys
import com.ninedroid.app.ui.screens.router.KeyRow
import com.ninedroid.app.ui.screens.router.RouterDashboardState

/** Data dummy realistis untuk @Preview dan uji visual. */
object PreviewData {
    const val NOW = 1_764_480_000_000L

    val providers = listOf(
        ProviderEntity("p-openai", "OpenAI", ProviderType.OPENAI, ProviderType.OPENAI.defaultBaseUrl, "gpt-4o-mini", createdAt = NOW - 50_000),
        ProviderEntity("p-anthropic", "Anthropic", ProviderType.ANTHROPIC, ProviderType.ANTHROPIC.defaultBaseUrl, "claude-sonnet-4-5", createdAt = NOW - 40_000),
        ProviderEntity("p-gemini", "Google Gemini", ProviderType.GEMINI, ProviderType.GEMINI.defaultBaseUrl, "gemini-2.5-flash", createdAt = NOW - 30_000),
        ProviderEntity("p-deepseek", "DeepSeek", ProviderType.DEEPSEEK, ProviderType.DEEPSEEK.defaultBaseUrl, "deepseek-chat", createdAt = NOW - 20_000),
        ProviderEntity(
            "p-custom", "LocalAI Lab", ProviderType.CUSTOM, "https://llm.lab.internal/v1", "qwen2.5-coder-32b",
            customHeadersJson = "{\"X-Team\":\"mobile\"}", createdAt = NOW - 10_000
        )
    )

    val keys = listOf(
        ApiKeyEntity("k1", "p-openai", "oa-primary", "sk-p••••9fQa", priority = 0, status = KeyStatus.ACTIVE,
            requestCount = 1284, tokenCount = 2_418_330, lastLatencyMs = 812, lastHttpCode = 200, lastUsedAt = NOW - 4_000),
        ApiKeyEntity("k2", "p-openai", "oa-backup", "sk-p••••T1cz", priority = 1, status = KeyStatus.COOLDOWN,
            cooldownUntil = NOW + 42_000, lastError = "Rate limit reached for gpt-4o-mini (RPM)", lastHttpCode = 429,
            requestCount = 641, tokenCount = 1_102_904, lastLatencyMs = 1_240, failureCount = 1),
        ApiKeyEntity("k3", "p-anthropic", "claude-team", "sk-a••••Qm2L", priority = 2, status = KeyStatus.ACTIVE,
            requestCount = 377, tokenCount = 905_118, lastLatencyMs = 1_604, lastHttpCode = 200),
        ApiKeyEntity("k4", "p-gemini", "gemini-free", "AIza••••x0Pd", priority = 3, status = KeyStatus.ERROR,
            lastError = "API key not valid. Please pass a valid API key.", lastHttpCode = 401, requestCount = 52, tokenCount = 61_220),
        ApiKeyEntity("k5", "p-deepseek", "ds-main", "sk-d••••8kWe", priority = 4, status = KeyStatus.ACTIVE,
            requestCount = 219, tokenCount = 488_002, lastLatencyMs = 960, lastHttpCode = 200),
        ApiKeyEntity("k6", "p-custom", "lab-gpu-01", "lab-••••2025", priority = 5, status = KeyStatus.DISABLED,
            requestCount = 12, tokenCount = 18_400)
    )

    val groups = listOf(
        RouterGroupEntity("g1", "Production Mix", RoutingStrategy.PRIORITY, maxRetries = 3, cooldownSeconds = 60),
        RouterGroupEntity("g2", "Cheap Burst", RoutingStrategy.ROUND_ROBIN, maxRetries = 2, cooldownSeconds = 30),
        RouterGroupEntity("g3", "Balanced", RoutingStrategy.LEAST_USED, maxRetries = 4, cooldownSeconds = 90)
    )

    val groupMembers = mapOf(
        "g1" to listOf("k1", "k3", "k2", "k5"),
        "g2" to listOf("k5", "k1"),
        "g3" to emptyList()
    )

    val agents = listOf(
        AgentProfileEntity("a1", "Coding Assistant", "💻",
            "Kamu adalah Coding Assistant senior. Jawab dengan kode lengkap, jelaskan trade-off.",
            routerGroupId = "g1", enabledTools = "calculator,http_request,local_notes", maxIterations = 6,
            temperature = 0.3f, isDefault = true),
        AgentProfileEntity("a2", "Research Agent", "🔎",
            "Kamu adalah Research Agent. Baca sumber dengan web_fetch dan rangkum secara terstruktur.",
            routerGroupId = "g3", enabledTools = "http_request,web_fetch,calculator,local_notes", maxIterations = 8,
            temperature = 0.5f),
        AgentProfileEntity("a3", "Automation Agent", "⚙️",
            "Kamu adalah Automation Agent. Pecah tugas menjadi langkah dan panggil API eksternal.",
            routerGroupId = "g2", enabledTools = "http_request,calculator", maxIterations = 10, temperature = 0.2f)
    )

    val tools = listOf(
        ToolInfo("http_request", "HTTP Request", "GET/POST/PUT/PATCH/DELETE ke API eksternal."),
        ToolInfo("web_fetch", "Web Fetch", "Mengambil halaman web dan membersihkan teksnya."),
        ToolInfo("calculator", "Calculator", "Evaluasi ekspresi matematika presisi."),
        ToolInfo("local_notes", "Local Notes", "Memori jangka panjang agent di Room DB.")
    )

    private val steps = listOf(
        AgentStep("s1", StepType.REASONING, "Pemikiran (iterasi 1)",
            output = "Perlu data latensi terbaru dari endpoint status, lalu hitung rata-rata.", iteration = 1),
        AgentStep("s2", StepType.TOOL_CALL, "http_request",
            input = "{\n  \"url\": \"https://status.example.com/api/latency\",\n  \"method\": \"GET\"\n}",
            output = "HTTP 200 OK\ncontent-type: application/json\n\n{\"p50\":812,\"p95\":1604,\"p99\":2210}",
            status = StepStatus.DONE, durationMs = 418, iteration = 1),
        AgentStep("s3", StepType.ROUTING, "Fallback: OpenAI · oa-backup",
            output = "Rate limit (429): Rate limit reached for gpt-4o-mini", status = StepStatus.ERROR, iteration = 2),
        AgentStep("s4", StepType.TOOL_CALL, "calculator",
            input = "{\n  \"expression\": \"(812 + 1604 + 2210) / 3\"\n}",
            output = "(812 + 1604 + 2210) / 3 = 1542", status = StepStatus.DONE, durationMs = 3, iteration = 2)
    )

    private val answer = """
        ## Ringkasan latensi router

        Rata-rata dari tiga persentil adalah **1.542 ms**. Distribusinya:

        | Persentil | Latensi | Status |
        |---|---|---|
        | p50 | 812 ms | Normal |
        | p95 | 1.604 ms | Waspada |
        | p99 | 2.210 ms | Tinggi |

        Rekomendasi:
        1. Pindahkan `oa-backup` ke posisi terakhir di group **Production Mix**.
        2. Naikkan cooldown rate-limit ke 90 detik.
        - Pantau ulang setelah 1 jam.

        ```kotlin
        val group = RouterGroupEntity(
            id = "g1",
            strategy = RoutingStrategy.PRIORITY,
            cooldownSeconds = 90 // detik
        )
        ```
    """.trimIndent()

    val messages = listOf(
        MessageEntity("m1", "c1", MessageRole.USER, "Cek latensi status API kita lalu hitung rata-rata p50/p95/p99.", createdAt = NOW - 60_000),
        MessageEntity(
            "m2", "c1", MessageRole.ASSISTANT, answer,
            stepsJson = AgentSteps.encode(steps), providerName = "Anthropic", keyAlias = "claude-team",
            model = "claude-sonnet-4-5", promptTokens = 1_820, completionTokens = 412, createdAt = NOW - 50_000
        ),
        MessageEntity("m3", "c1", MessageRole.USER, "Oke, terapkan saran nomor 2.", createdAt = NOW - 20_000),
        MessageEntity(
            "m4", "c1", MessageRole.ASSISTANT,
            "Semua rute gagal (2 percobaan):\n• oa-backup: Rate limit (429)\n• gemini-free: Unauthorized (401)",
            providerName = "Google Gemini", keyAlias = "gemini-free", isError = true, createdAt = NOW - 10_000
        )
    )

    val sessions = listOf(
        ChatSessionEntity("c1", "Latensi status API", "a1", NOW - 60_000, NOW - 10_000),
        ChatSessionEntity("c2", "Refactor Room DAO", "a1", NOW - 3_600_000, NOW - 3_000_000),
        ChatSessionEntity("c3", "Riset harga GPU cloud", "a2", NOW - 86_400_000, NOW - 80_000_000)
    )

    val logs = listOf(
        RoutingLogEntity(1, NOW - 2_000, "g1", "k3", "claude-team", "Anthropic", RoutingEvent.SUCCESS, 200, "claude-sonnet-4-5 · 2232 token", 1604),
        RoutingLogEntity(2, NOW - 4_000, "g1", "k2", "oa-backup", "OpenAI", RoutingEvent.FALLBACK, 429, "Fallback dari oa-backup → Rate limit (429)", 1240),
        RoutingLogEntity(3, NOW - 4_100, "g1", "k2", "oa-backup", "OpenAI", RoutingEvent.COOLDOWN, 429, "Rate limit (429): cooldown 60s", 0),
        RoutingLogEntity(4, NOW - 30_000, null, "k4", "gemini-free", "Google Gemini", RoutingEvent.TEST, 401, "Health check gagal: API key not valid", 233),
        RoutingLogEntity(5, NOW - 95_000, "g2", "k5", "ds-main", "DeepSeek", RoutingEvent.RECOVERED, null, "Cooldown selesai, key kembali ACTIVE", 0)
    )

    val chatState = ChatUiState(
        sessions = sessions,
        currentSession = sessions.first(),
        messages = messages,
        agents = agents,
        selectedAgent = agents.first(),
        routerGroupName = "Production Mix"
    )

    val chatStreamingState = chatState.copy(
        messages = messages.take(1),
        streaming = StreamingState(
            active = true,
            text = "Rata-rata dari tiga persentil adalah **1.542 ms**. Sedang menyusun tabel",
            steps = steps.take(2),
            route = RouteInfo("k3", "claude-team", "Anthropic", "claude-sonnet-4-5", 2),
            iteration = 2
        )
    )

    val chatEmptyState = ChatUiState(agents = agents, selectedAgent = agents.first(), routerGroupName = "Production Mix")

    val routerState: RouterDashboardState
        get() {
            val pMap = providers.associateBy { it.id }
            val rows = keys.map { k ->
                KeyRow(k, pMap[k.providerId], groupMembers.filterValues { k.id in it }.keys.mapNotNull { g -> groups.firstOrNull { it.id == g }?.name })
            }
            return RouterDashboardState(
                rows = rows,
                groups = groups,
                logs = logs,
                active = rows.count { it.key.status == KeyStatus.ACTIVE },
                cooldown = rows.count { it.key.status == KeyStatus.COOLDOWN },
                error = rows.count { it.key.status == KeyStatus.ERROR },
                disabled = rows.count { it.key.status == KeyStatus.DISABLED },
                totalRequests = rows.sumOf { it.key.requestCount },
                totalTokens = rows.sumOf { it.key.tokenCount }
            )
        }

    val keyPoolState = KeyPoolState(
        providers = providers.map { p -> ProviderWithKeys(p, keys.filter { it.providerId == p.id }) },
        groups = groups.map { GroupWithMembers(it, groupMembers[it.id].orEmpty()) },
        allKeys = keys,
        providerNames = providers.associate { it.id to it.name }
    )

    val customTools = listOf(
        CustomToolEntity(
            id = "t1", name = "cek_cuaca", description = "Cuaca terkini berdasarkan nama kota",
            method = "GET", urlTemplate = "https://api.example.com/weather?city={{city}}&units=metric",
            headersTemplate = "Accept: application/json",
            paramsJson = ToolJson.encodeParams(listOf(ToolParam("city", "Nama kota, mis. Bandar Seri Begawan")))
        ),
        CustomToolEntity(
            id = "t2", name = "buat_tiket", description = "Membuat tiket support baru",
            method = "POST", urlTemplate = "https://helpdesk.example.com/api/tickets",
            bodyTemplate = "{\"title\": \"{{title}}\", \"priority\": \"{{priority}}\"}",
            paramsJson = ToolJson.encodeParams(listOf(ToolParam("title", "Judul tiket"), ToolParam("priority", "low/normal/high", required = false)))
        )
    )

    val mcpServers = listOf(
        McpServerEntity(
            id = "m1", name = "GitHub", url = "https://api.githubcopilot.com/mcp/",
            toolsJson = ToolJson.encodeMcpTools(
                listOf(
                    McpToolInfo("search_repositories", "Cari repository", readOnly = true),
                    McpToolInfo("create_issue", "Buat issue baru")
                )
            ),
            lastSyncAt = NOW - 600_000
        ),
        McpServerEntity(id = "m2", name = "Internal Docs", url = "https://docs.internal/mcp", lastError = "HTTP 401: Unauthorized")
    )

    val agentState = AgentConfigState(
        agents = agents, groups = groups, tools = tools, customTools = customTools, mcpServers = mcpServers
    )
}
