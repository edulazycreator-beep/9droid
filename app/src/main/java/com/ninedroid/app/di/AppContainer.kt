package com.ninedroid.app.di

import android.content.Context
import androidx.compose.runtime.staticCompositionLocalOf
import com.ninedroid.app.BuildConfig
import com.ninedroid.app.core.security.KeyVault
import com.ninedroid.app.data.local.NineDroidDatabase
import com.ninedroid.app.data.repository.AgentRepository
import com.ninedroid.app.data.repository.ChatRepository
import com.ninedroid.app.data.repository.ConfigTransferRepository
import com.ninedroid.app.data.repository.NotesRepository
import com.ninedroid.app.data.repository.ProviderRepository
import com.ninedroid.app.data.repository.RoutingLogRepository
import com.ninedroid.app.data.repository.SettingsRepository
import com.ninedroid.app.data.repository.ToolsRepository
import com.ninedroid.app.domain.agent.AgentOrchestrator
import com.ninedroid.app.domain.agent.ConversationSummarizer
import com.ninedroid.app.domain.agent.mcp.McpClient
import com.ninedroid.app.domain.agent.mcp.McpOAuth
import com.ninedroid.app.domain.attachments.AttachmentStore
import com.ninedroid.app.system.HealthScheduler
import com.ninedroid.app.system.BackupScheduler
import com.ninedroid.app.system.GitHubBackup
import com.ninedroid.app.system.ApkInstaller
import com.ninedroid.app.data.repository.ProjectsRepository
import com.ninedroid.app.data.repository.BuiltinAgents
import com.ninedroid.app.domain.runner.RunnerConnector
import com.ninedroid.app.domain.runner.RunnerApi
import com.ninedroid.app.domain.runner.VpsTasks
import com.ninedroid.app.domain.runner.RemoteChat
import com.ninedroid.app.domain.runner.bool
import com.ninedroid.app.domain.runner.str
import com.ninedroid.app.domain.agent.mcp.McpTool
import com.ninedroid.app.domain.github.GitHubApi
import com.ninedroid.app.system.KeyNotifier
import com.ninedroid.app.system.SharedInbox
import com.ninedroid.app.system.TtsController
import com.ninedroid.app.domain.agent.tools.CalculatorTool
import com.ninedroid.app.domain.agent.tools.TodoTool
import com.ninedroid.app.domain.agent.tools.WebSearchTool
import com.ninedroid.app.domain.agent.tools.AskUserTool
import com.ninedroid.app.domain.agent.tools.MemoryTool
import com.ninedroid.app.domain.agent.tools.SearchPastChatsTool
import com.ninedroid.app.domain.agent.tools.CanvasTool
import com.ninedroid.app.domain.agent.tools.LoadSkillTool
import com.ninedroid.app.domain.agent.tools.SkillManageTool
import com.ninedroid.app.data.repository.MemoryStore
import com.ninedroid.app.data.repository.SkillStore
import com.ninedroid.app.data.repository.CanvasStore
import com.ninedroid.app.domain.agent.tools.DelegateAgentTool
import com.ninedroid.app.domain.agent.tools.GitHubPagesTool
import com.ninedroid.app.domain.agent.tools.GitHubReadFileTool
import com.ninedroid.app.domain.agent.tools.GitHubGrepTool
import com.ninedroid.app.domain.agent.tools.GitHubEditFileTool
import com.ninedroid.app.domain.agent.tools.GenerateImageTool
import com.ninedroid.app.domain.agent.tools.GitHubCreateRepoTool
import com.ninedroid.app.domain.agent.tools.GitHubWriteFilesTool
import com.ninedroid.app.domain.agent.tools.AndroidScaffoldTool
import com.ninedroid.app.domain.agent.tools.GitHubActionsStatusTool
import com.ninedroid.app.domain.agent.tools.AndroidIconTool
import com.ninedroid.app.domain.agent.tools.EditImageTool
import com.ninedroid.app.domain.agent.tools.SearchKnowledgeTool
import com.ninedroid.app.domain.agent.tools.RunJavaScriptTool
import com.ninedroid.app.domain.agent.tools.PhoneTool
import com.ninedroid.app.domain.agent.tools.GitHubSaveImageTool
import com.ninedroid.app.domain.agent.tools.GitHubCommitDiffTool
import com.ninedroid.app.domain.agent.tools.ImageTransformTool
import com.ninedroid.app.domain.knowledge.KnowledgeStore
import com.ninedroid.app.domain.github.GitHubFiles
import com.ninedroid.app.domain.agent.tools.HttpRequestTool
import com.ninedroid.app.domain.agent.tools.LocalNotesTool
import com.ninedroid.app.domain.agent.tools.ToolRegistry
import com.ninedroid.app.domain.agent.tools.WebFetchTool
import com.ninedroid.app.domain.llm.RetryInterceptor
import com.ninedroid.app.domain.llm.StreamingLlmClient
import com.ninedroid.app.domain.router.ApiRouterEngine
import com.ninedroid.app.domain.router.CooldownTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import java.util.concurrent.TimeUnit

/**
 * Manual Dependency Injection container (tanpa Hilt/Kapt) — dibuat sekali di Application.
 */
class AppContainer(context: Context) {

    val appContext: Context = context.applicationContext

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // ---------- Core ----------
    val keyVault: KeyVault by lazy { KeyVault(appContext) }
    val database: NineDroidDatabase by lazy { NineDroidDatabase.build(appContext) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(appContext) }

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor(RetryInterceptor(maxRetries = 2))
            .apply {
                if (BuildConfig.DEBUG) {
                    addInterceptor(
                        HttpLoggingInterceptor().apply {
                            // HEADERS saja agar body stream tidak ter-buffer; header auth disamarkan.
                            level = HttpLoggingInterceptor.Level.HEADERS
                            redactHeader("Authorization")
                            redactHeader("x-api-key")
                            redactHeader("x-goog-api-key")
                        }
                    )
                }
            }
            .build()
    }

    // ---------- Repositories ----------
    val providerRepository: ProviderRepository by lazy {
        ProviderRepository(database.providerDao(), database.apiKeyDao(), database.routerGroupDao(), keyVault)
    }
    val agentRepository: AgentRepository by lazy {
        AgentRepository(database.agentProfileDao(), database.routerGroupDao())
    }
    val chatRepository: ChatRepository by lazy { ChatRepository(database.chatDao()) }
    val routingLogRepository: RoutingLogRepository by lazy { RoutingLogRepository(database.routingLogDao()) }
    val notesRepository: NotesRepository by lazy { NotesRepository(database.noteDao()) }
    val configTransferRepository: ConfigTransferRepository by lazy {
        ConfigTransferRepository(providerRepository, agentRepository, toolsRepository)
    }

    // ---------- Domain ----------
    val llmClient: StreamingLlmClient by lazy { StreamingLlmClient(okHttpClient, settingsRepository) }

    val cooldownTracker: CooldownTracker by lazy {
        CooldownTracker(database.apiKeyDao(), routingLogRepository, appScope)
    }

    val routerEngine: ApiRouterEngine by lazy {
        ApiRouterEngine(
            providerDao = database.providerDao(),
            apiKeyDao = database.apiKeyDao(),
            groupDao = database.routerGroupDao(),
            vault = keyVault,
            client = llmClient,
            logs = routingLogRepository,
            cooldown = cooldownTracker,
            crossProviderFallback = { settingsRepository.current.crossProviderFallback },
            fallbackGroupId = { settingsRepository.current.fallbackGroupId },
            preferFast = { settingsRepository.current.preferFast }
        ).also { it.alertSink = keyNotifier }
    }

    val toolsRepository: ToolsRepository by lazy {
        ToolsRepository(database.customToolDao(), database.mcpServerDao())
    }
    val mcpOAuth: McpOAuth by lazy { McpOAuth(okHttpClient, keyVault) { runnerApi.conn()?.base } }
    val mcpClient: McpClient by lazy { McpClient(okHttpClient).also { it.oauth = mcpOAuth } }
    val attachmentStore: AttachmentStore by lazy { AttachmentStore(appContext) }
    val gitHubApi: GitHubApi by lazy { GitHubApi(okHttpClient, toolsRepository) }
    val gitHubFiles: GitHubFiles by lazy { GitHubFiles(gitHubApi) }
    val knowledgeStore: KnowledgeStore by lazy { KnowledgeStore(appContext) }
    val memoryStore: MemoryStore by lazy { MemoryStore(appContext) }
    val skillStore: SkillStore by lazy { SkillStore(appContext) }
    val skillImporter by lazy { com.ninedroid.app.domain.skills.SkillImporter(okHttpClient, gitHubApi, skillStore, runnerApi) }
    val canvasStore: CanvasStore by lazy { CanvasStore(appContext) }
    val userProfileStore: com.ninedroid.app.data.repository.UserProfileStore by lazy { com.ninedroid.app.data.repository.UserProfileStore(appContext) }
    val folderStore: com.ninedroid.app.data.repository.FolderStore by lazy { com.ninedroid.app.data.repository.FolderStore(appContext) }
    val storyStore: com.ninedroid.app.domain.story.StoryStore by lazy { com.ninedroid.app.domain.story.StoryStore(appContext) }
    /** Provider + model pilihan pengguna per chat. */
    val modelPicks: com.ninedroid.app.domain.router.ModelPicks by lazy { com.ninedroid.app.domain.router.ModelPicks(appContext) }
    val answerVariants: com.ninedroid.app.domain.agent.AnswerVariants by lazy { com.ninedroid.app.domain.agent.AnswerVariants(appContext) }
    val builtinAgents: BuiltinAgents by lazy { BuiltinAgents(appContext, agentRepository) }
    val runnerApi: RunnerApi by lazy { RunnerApi(okHttpClient, toolsRepository) }
    val vpsSync: com.ninedroid.app.domain.runner.VpsSync by lazy {
        com.ninedroid.app.domain.runner.VpsSync(appContext, runnerApi, database.chatDao(), memoryStore, skillStore, canvasStore)
    }
    val vpsTasks: VpsTasks by lazy { VpsTasks(appContext, runnerApi, routerEngine, chatRepository, agentRepository) }
    val remoteChat: RemoteChat by lazy {
        RemoteChat(
            appContext, runnerApi, okHttpClient, chatRepository, agentRepository, settingsRepository, agentOrchestrator,
            vpsTasks, skillStore, memoryStore, canvasStore, attachmentStore, gitHubApi,
            toolsRepository, mcpOAuth, knowledgeStore, elevenKey = { elevenLabs.key() }
        )
    }
    val runnerConnector: RunnerConnector by lazy {
        RunnerConnector(toolsRepository, mcpClient, agentRepository, builtinAgents, settingsRepository)
    }
    val projectsRepository: ProjectsRepository by lazy { ProjectsRepository(appContext) }
    val apkInstaller: ApkInstaller by lazy { ApkInstaller(appContext, gitHubApi, gitHubFiles) }
    val appUpdater: com.ninedroid.app.system.AppUpdater by lazy { com.ninedroid.app.system.AppUpdater(appContext, okHttpClient, apkInstaller) }
    val gitHubBackup: GitHubBackup by lazy { GitHubBackup(gitHubApi, configTransferRepository, settingsRepository) }

    val summarizer: ConversationSummarizer by lazy { ConversationSummarizer(routerEngine) }
    val keyNotifier: KeyNotifier by lazy { KeyNotifier(appContext) }
    val elevenLabs: com.ninedroid.app.domain.voice.ElevenLabs by lazy { com.ninedroid.app.domain.voice.ElevenLabs(okHttpClient, keyVault) }
    val tts: TtsController by lazy {
        TtsController(appContext).also { t ->
            t.naturalEnabled = {
                val s = settingsRepository.current
                s.naturalVoice && ((s.voiceName.startsWith("el:") && elevenLabs.hasKey()) ||
                    runnerApi.health.value != com.ninedroid.app.domain.runner.RunnerApi.Health.DOWN)
            }
            t.natural = { text ->
                val s = settingsRepository.current
                if (s.voiceName.startsWith("el:") && elevenLabs.hasKey()) {
                    // Bacakan jawaban dengan suara ElevenLabs; gagal → suara VPS/HP.
                    runCatching { elevenLabs.tts(text, s.voiceName.removePrefix("el:"), s.elevenModel) }.getOrNull()
                        ?: if (runnerApi.conn() == null) null else runnerApi.ttsMp3(text, "id-ID-GadisNeural")
                } else if (runnerApi.conn() == null) null else runnerApi.ttsMp3(text, s.voiceName)
            }
        }
    }
    val sharedInbox: SharedInbox = SharedInbox()

    val toolRegistry: ToolRegistry by lazy {
        ToolRegistry(
            listOf(
                HttpRequestTool(okHttpClient),
                WebFetchTool(okHttpClient),
                CalculatorTool(),
                TodoTool(),
                WebSearchTool(okHttpClient, settingsRepository, keyVault),
                AskUserTool(),
                MemoryTool(memoryStore),
                SearchPastChatsTool(chatRepository),
                CanvasTool(canvasStore),
                LoadSkillTool(skillStore),
                SkillManageTool(skillStore),
                LocalNotesTool(notesRepository),
                GitHubPagesTool(okHttpClient, toolsRepository, projectsRepository),
                DelegateAgentTool(agentRepository, { agentOrchestrator }),
                GitHubReadFileTool(gitHubFiles),
                GitHubGrepTool(gitHubFiles),
                GitHubEditFileTool(gitHubFiles),
                GenerateImageTool(routerEngine, attachmentStore),
                GitHubCreateRepoTool(gitHubFiles, projectsRepository),
                GitHubWriteFilesTool(gitHubFiles, projectsRepository, canvasStore),
                AndroidScaffoldTool(gitHubFiles, projectsRepository),
                GitHubActionsStatusTool(gitHubFiles, gitHubApi),
                AndroidIconTool(routerEngine, gitHubFiles, attachmentStore),
                EditImageTool(routerEngine, attachmentStore),
                SearchKnowledgeTool(knowledgeStore),
                RunJavaScriptTool(),
                PhoneTool(appContext),
                GitHubSaveImageTool(gitHubFiles),
                GitHubCommitDiffTool(gitHubFiles, gitHubApi),
                ImageTransformTool(attachmentStore),
                com.ninedroid.app.domain.agent.tools.ElevenLabsTool(elevenLabs, attachmentStore) {
                    settingsRepository.current.voiceName.takeIf { it.startsWith("el:") }
                }
            ),
            toolsRepository,
            mcpClient,
            okHttpClient,
            imageAvailable = { routerEngine.hasImageModel() },
            elevenAvailable = { elevenLabs.hasKey() }
        )
    }

    val agentOrchestrator: AgentOrchestrator by lazy {
        AgentOrchestrator(
            routerEngine, toolRegistry, settingsRepository, attachmentStore, knowledgeStore,
            memoryStore, skillStore, canvasStore
        ).also { it.offline = offlineLlm; it.userProfile = { userProfileStore.promptText() } }
    }

    val offlineLlm: com.ninedroid.app.domain.offline.OfflineLlm by lazy { com.ninedroid.app.domain.offline.OfflineLlm(appContext, okHttpClient) }

    /** Inisialisasi ringan: seed data default & mulai health monitor cooldown. */
    fun start() {
        appScope.launch {
            runCatching { agentRepository.seedIfEmpty() }
            runCatching {
                if (!settingsRepository.current.autoTokensMigrated) {
                    agentRepository.migrateDefaultTokensToAuto()
                    settingsRepository.update { it.copy(autoTokensMigrated = true) }
                }
                if (!settingsRepository.current.creatorAgentsSeeded) {
                    agentRepository.ensureCreatorAgents()
                    settingsRepository.update { it.copy(creatorAgentsSeeded = true) }
                }
                if (!settingsRepository.current.creatorAgentsV2) {
                    agentRepository.upgradeCreatorAgents()
                    settingsRepository.update { it.copy(creatorAgentsV2 = true) }
                }
                if (!settingsRepository.current.agentsV3) {
                    agentRepository.upgradeV3()
                    settingsRepository.update { it.copy(agentsV3 = true) }
                }
                if (!settingsRepository.current.agentsV4) {
                    agentRepository.upgradeV4()
                    settingsRepository.update { it.copy(agentsV4 = true) }
                }
                if (!settingsRepository.current.smartAssistantSeeded) {
                    val id = agentRepository.ensureSmartAssistant()
                    settingsRepository.update { it.copy(smartAssistantSeeded = true, lastAgentId = id) }
                }
                if (!settingsRepository.current.plannerSeeded) {
                    agentRepository.ensurePlannerAgent()
                    settingsRepository.update { it.copy(plannerSeeded = true) }
                }
            }
            // Selalu terakhir: perbarui agent bawaan yang belum diubah pengguna & sembunyikan yang sudah digabung.
            runCatching { builtinAgents.sync() }
            // Log langsung tool VPS Runner + pemeriksa tugas latar VPS.
            McpTool.liveLog = { serverId, ws ->
                if (serverId != RunnerConnector.SERVER_ID) null
                else runnerApi.live(ws).let { if (it.bool("running")) it.str("output") else null }
            }
            runCatching { if (runnerApi.isConnected()) VpsTasks.Scheduler.apply(appContext, true) }
            cooldownTracker.start()
            runCatching { HealthScheduler.apply(appContext, settingsRepository.current.healthIntervalMin) }
            runCatching { BackupScheduler.apply(appContext, settingsRepository.current.autoBackup) }
            // Pengguna lama yang sudah punya key tidak perlu melihat onboarding.
            runCatching {
                if (!settingsRepository.current.onboardingDone && providerRepository.getKeys().isNotEmpty()) {
                    settingsRepository.update { it.copy(onboardingDone = true) }
                }
            }
        }
    }
}

val LocalAppContainer = staticCompositionLocalOf<AppContainer> {
    error("AppContainer belum disediakan")
}
