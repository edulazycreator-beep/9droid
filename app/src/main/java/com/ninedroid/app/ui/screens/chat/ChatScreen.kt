package com.ninedroid.app.ui.screens.chat

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.BitmapFactory
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.draw.shadow
import androidx.compose.foundation.border
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.foundation.combinedClickable
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.ChatSessionEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.di.LocalAppContainer
import com.ninedroid.app.domain.agent.AgentSteps
import com.ninedroid.app.domain.agent.ConversationSummarizer
import com.ninedroid.app.domain.agent.TokenEstimator
import com.ninedroid.app.domain.agent.tools.ApprovalRequest
import com.ninedroid.app.domain.attachments.Attachment
import com.ninedroid.app.domain.attachments.AttachmentJson
import com.ninedroid.app.domain.attachments.AttachmentKind
import com.ninedroid.app.domain.pricing.PricingCatalog
import com.ninedroid.app.ui.components.markFound
import com.ninedroid.app.ui.components.AmbientGlowBox
import com.ninedroid.app.ui.components.ChoiceRow
import com.ninedroid.app.ui.components.ConfirmDialog
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.IconCircleButton
import com.ninedroid.app.ui.components.ListRow
import com.ninedroid.app.ui.components.MarkdownText
import com.ninedroid.app.ui.components.MetaLine
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.ReasoningCard
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftSnackbarHost
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.GeneratedImage
import com.ninedroid.app.ui.components.AnnotateImageDialog
import com.ninedroid.app.system.ApkInstaller
import com.ninedroid.app.domain.agent.ITERATION_LIMIT_MARKER
import com.ninedroid.app.domain.agent.tools.CanvasTool
import com.ninedroid.app.ui.components.HtmlPreviewDialog
import androidx.compose.ui.platform.LocalUriHandler
import com.ninedroid.app.ui.components.StatusDot
import com.ninedroid.app.ui.components.formatTokens
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.ui.screens.PreviewData
import com.ninedroid.app.ui.theme.CodeStyle
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius
import com.ninedroid.app.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.ninedroid.app.domain.runner.rpc
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Callback layar chat — dipisah agar ChatScreen tetap stateless & bisa di-preview. */
data class ChatActions(
    val onInputChange: (String) -> Unit = {},
    val onSend: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onContinueStopped: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onDeleteMessage: (String) -> Unit = {},
    val onNewChat: () -> Unit = {},
    val onOpenSession: (String) -> Unit = {},
    val onStopSession: (String) -> Unit = {},
    val onDeleteSession: (String) -> Unit = {},
    val onDeleteSessions: (Set<String>) -> Unit = {},
    val onUndoDelete: () -> Unit = {},
    val onRetryOtherModel: (() -> Unit)? = null,
    val onRenameSession: (String, String) -> Unit = { _, _ -> },
    val onTogglePin: (String) -> Unit = {},
    val onExportSession: (String) -> Unit = {},
    val onSearch: (String) -> Unit = {},
    val onSelectAgent: (String) -> Unit = {},
    val onOpenKeys: () -> Unit = {},
    val onAttach: () -> Unit = {},
    val onRemoveAttachment: (String) -> Unit = {},
    val onVoice: () -> Unit = {},
    val onSpeak: (MessageEntity) -> Unit = {},
    val onApproval: (ApprovalChoice) -> Unit = {},
    val onEditMessage: (String, String) -> Unit = { _, _ -> },
    val onRegenerate: (String, String?) -> Unit = { _, _ -> },
    val onBranch: (String) -> Unit = {},
    val onInstallApk: (String, Long?) -> Unit = { _, _ -> },
    val onGoal: (StartGoal) -> Unit = {},
    val onContinueTask: () -> Unit = {},
    val onAnnotated: (String, ByteArray) -> Unit = { _, _ -> },
    val onAnswer: (String?) -> Unit = {},
    val onToggleThink: () -> Unit = {},
    val onRetryLocal: () -> Unit = {},
    /** Kirim teks langsung (mis. umpan balik 👎 "perbaiki jawaban"). */
    val onSendText: (String) -> Unit = {},
    val onTogglePlan: () -> Unit = {},
    val onNewChatInFolder: (String) -> Unit = {},
    val onVoiceMode: () -> Unit = {},
    val onVoiceModeLegacy: () -> Unit = {},
    val onShareLink: (String) -> Unit = {},
    val onSteer: () -> Unit = {},
    val onSchedule: () -> Unit = {},
    val onFiles: () -> Unit = {},
    val onPlayground: () -> Unit = {},
    val onArchive: (Set<String>, Boolean) -> Unit = { _, _ -> },
    val onToggleIncognito: () -> Unit = {}
)

@Composable
fun ChatRoute(viewModel: ChatViewModel, onOpenKeys: () -> Unit) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.state.collectAsState()
    val inbox by container.sharedInbox.payload.collectAsState()
    var input by rememberSaveable { mutableStateOf("") }
    // Mulai mengetik → panaskan koneksi ke model (jawaban pertama lebih cepat).
    LaunchedEffect(input.isNotEmpty()) { if (input.isNotEmpty()) viewModel.warmUp() }
    var exportTarget by remember { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }

    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.addAttachments(uris)
    }
    var showFiles by remember { mutableStateOf(false) }
    var showPlayground by remember { mutableStateOf(false) }
    if (showPlayground) PlaygroundSheet(onDismiss = { showPlayground = false }) { draft -> input = draft }
    val studio by Playground.studio.collectAsState()
    if (studio) com.ninedroid.app.ui.mascot.MascotStudioDialog(onDismiss = { Playground.studio.value = false })
    if (showFiles) {
        ProjectFilesSheet(state.currentSession?.id, onDismiss = { showFiles = false }) { p -> input = (input.trimEnd() + " `$p` ").trimStart() }
    }
    var scheduling by remember { mutableStateOf(false) }
    if (scheduling) {
        ScheduleDialog(onDismiss = { scheduling = false }) { at ->
            scheduling = false
            viewModel.scheduleMessage(input, at)
            input = ""
        }
    }
    // Mode suara: dengar → kirim otomatis → jawaban dibacakan → dengar lagi, sampai dibatalkan.
    var voiceMode by remember { mutableStateOf(false) }
    var callOpen by remember { mutableStateOf(false) }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) callOpen = true else scope.launch { snackbar.showSnackbar("Izin mikrofon dibutuhkan untuk mode panggilan") }
    }
    var awaitingReply by remember { mutableStateOf(false) }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (voiceMode && text.isNotBlank()) {
                viewModel.send(text)
                awaitingReply = true
            } else if (text.isNotBlank()) input = if (input.isBlank()) text else "$input $text"
        } else if (voiceMode) {
            voiceMode = false
            scope.launch { snackbar.showSnackbar("Mode suara berhenti") }
        }
    }
    val exportDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        val id = exportTarget
        if (uri != null && id != null) {
            scope.launch {
                val ok = runCatching {
                    val md = viewModel.exportMarkdown(id)
                    withContext(Dispatchers.IO) {
                        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(md.toByteArray()) }
                    }
                }.isSuccess
                snackbar.showSnackbar(if (ok) "Percakapan diekspor ke Markdown" else "Ekspor gagal")
            }
        }
        exportTarget = null
    }

    val startVoice: () -> Unit = {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Bicara ke agent")
        }
        try {
            voice.launch(intent)
        } catch (e: ActivityNotFoundException) {
            scope.launch { snackbar.showSnackbar("Pengenalan suara tidak tersedia di perangkat ini") }
        }
    }

    // Jawaban selesai → bacakan; selesai dibacakan → dengarkan lagi.
    LaunchedEffect(voiceMode, awaitingReply, state.streaming.active) {
        if (!voiceMode || !awaitingReply || state.streaming.active) return@LaunchedEffect
        val last = state.messages.lastOrNull { it.role == MessageRole.ASSISTANT } ?: return@LaunchedEffect
        awaitingReply = false
        container.tts.speak(last.id, last.content)
        kotlinx.coroutines.delay(400)
        container.tts.speakingId.first { it == null }
        if (voiceMode) startVoice()
    }

    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(it)
            viewModel.dismissError()
        }
    }
    LaunchedEffect(state.pendingDelete.size) {
        if (state.pendingDelete.isNotEmpty()) {
            val r = snackbar.showSnackbar("${state.pendingDelete.size} chat dihapus", actionLabel = "Urungkan",
                duration = androidx.compose.material3.SnackbarDuration.Short)
            if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) viewModel.undoDelete()
        }
    }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            viewModel.consumeNotice()
            snackbar.showSnackbar(it)
        }
    }
    LaunchedEffect(inbox, state.agents.isNotEmpty()) {
        val p = inbox ?: return@LaunchedEffect
        if (p.openRouter) return@LaunchedEffect
        if (p.agentName != null && state.agents.isEmpty()) return@LaunchedEffect
        if (p.sessionId != null) {
            viewModel.openSession(p.sessionId)
            p.text?.takeIf { it.isNotBlank() }?.let { input = it }
            container.sharedInbox.consume()
            return@LaunchedEffect
        }
        if (p.newChat) viewModel.newChat()
        p.agentName?.let { name -> state.agents.firstOrNull { it.name.equals(name, true) }?.let { viewModel.selectAgent(it.id) } }
        p.text?.takeIf { it.isNotBlank() }?.let { input = if (input.isBlank()) it else "$input\n$it" }
        if (p.uris.isNotEmpty()) viewModel.addAttachments(p.uris)
        container.sharedInbox.consume()
        if (p.startVoice) startVoice()
    }

    // Kanvas file: link file/pratinjau runner di chat dibuka di dalam aplikasi; terbuka otomatis saat dokumen selesai dibuat.
    val settingsNow by container.settingsRepository.settings.collectAsState()
    FileCanvasHost(busy = state.streaming.active) { text ->
        if (state.streaming.active) viewModel.steer(text) else viewModel.send(text)
    }
    PlaygroundHost { text -> if (state.streaming.active) viewModel.steer(text) else viewModel.send(text) }
    val latestState by androidx.compose.runtime.rememberUpdatedState(state)
    var wasActive by remember { mutableStateOf(false) }
    var activeSession by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state.streaming.active, state.currentSession?.id) {
        // Hanya bila tugas di chat INI yang baru selesai (bukan karena pindah ke chat lama saat tugas lain jalan).
        val sameChat = activeSession == state.currentSession?.id
        if (wasActive && !state.streaming.active && sameChat && settingsNow.autoCanvas) {
            kotlinx.coroutines.delay(700)
            val last = latestState.messages.lastOrNull { it.role != com.ninedroid.app.data.model.MessageRole.USER && !it.isError }
            last?.let { m ->
                // Playground buatan agent langsung dibuka (seperti artifact Claude).
                val pg = com.ninedroid.app.domain.attachments.AttachmentJson.decode(m.attachmentsJson).firstNotNullOfOrNull { a ->
                    com.ninedroid.app.domain.agent.tools.CanvasTool.idFrom(a)?.let { id ->
                        container.canvasStore.get(id)?.takeIf { it.type == "playground" }?.let { meta ->
                            Playground.fromCanvas(meta.title, container.canvasStore.content(id))
                        }
                    }
                }
                if (pg != null) { Playground.open.value = pg; return@let }
                WorkResults.extract(m.content).asSequence()
                    .mapNotNull { FileCanvas.targetFor(it.url) as? CanvasTarget.WsFile }
                    .firstOrNull { FileCanvas.ext(it.name) in FileCanvas.DOC_EXT }
                    ?.let { FileCanvas.open.value = it }
            }
        }
        wasActive = state.streaming.active
        activeSession = state.currentSession?.id
    }
    val systemUri = androidx.compose.ui.platform.LocalUriHandler.current
    val canvasUri = remember(systemUri) { FileCanvas.uriHandler(systemUri) }
    androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides canvasUri) {
        ChatScreen(
            state = state,
            input = input,
            snackbar = snackbar,
            actions = ChatActions(
                onInputChange = { input = it },
                onSend = {
                    viewModel.send(input)
                    input = ""
                },
                onStop = viewModel::stop,
                onSchedule = { scheduling = true },
                onFiles = { showFiles = true },
                onPlayground = { showPlayground = true },
                onSteer = {
                    viewModel.steer(input)
                    input = ""
                    scope.launch { snackbar.showSnackbar("Arahan dikirim — dipakai di langkah berikutnya") }
                },
                onRetry = { viewModel.retryLast() },
                onRetryLocal = { viewModel.retryLast(forceLocal = true) },
                onSendText = { viewModel.send(it) },
                onTogglePlan = viewModel::togglePlanFirst,
                onShareLink = { id ->
                    scope.launch {
                        snackbar.showSnackbar("Membuat link…")
                        runCatching { viewModel.shareLink(id) }.onSuccess { url ->
                            context.startActivity(
                                Intent.createChooser(Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, url) }, "Bagikan link percakapan")
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }.onFailure { snackbar.showSnackbar("Gagal membuat link: ${it.message}") }
                    }
                },
                onVoiceMode = {
                    if (androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED) callOpen = true
                    else micPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                },
                onVoiceModeLegacy = {
                    voiceMode = true
                    scope.launch { snackbar.showSnackbar("Mode suara: bicara, jawaban dibacakan. Batalkan pendengar untuk berhenti.") }
                    startVoice()
                },
                onNewChatInFolder = viewModel::newChatInFolder,
                onDeleteMessage = viewModel::deleteMessage,
                onNewChat = viewModel::newChat,
                onOpenSession = viewModel::openSession,
                onStopSession = viewModel::stopSession,
                onDeleteSession = viewModel::deleteSession,
                onDeleteSessions = viewModel::deleteSessions,
                onUndoDelete = viewModel::undoDelete,
                onRetryOtherModel = { viewModel.retryOtherGroup() },
                onRenameSession = viewModel::renameSession,
                onTogglePin = viewModel::togglePin,
                onArchive = viewModel::setArchived,
                onToggleIncognito = viewModel::toggleIncognito,
                onExportSession = { id ->
                    exportTarget = id
                    val title = state.sessions.firstOrNull { it.id == id }?.title ?: "chat"
                    exportDoc.launch(title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifBlank { "chat" } + ".md")
                },
                onSearch = viewModel::search,
                onSelectAgent = viewModel::selectAgent,
                onOpenKeys = onOpenKeys,
                onAttach = { pickFiles.launch(arrayOf("*/*")) },
                onRemoveAttachment = viewModel::removeAttachment,
                onVoice = startVoice,
                onSpeak = viewModel::toggleSpeak,
                onApproval = viewModel::respondApproval,
                onEditMessage = viewModel::editAndResend,
                onRegenerate = viewModel::regenerate,
                onBranch = viewModel::branchFrom,
                onInstallApk = viewModel::installApk,
                onContinueTask = { viewModel.send("Lanjutkan tugas dari progres terakhir di atas sampai selesai.") },
                onContinueStopped = { viewModel.send("Lanjutkan jawabanmu tepat dari bagian terakhir yang terputus — jangan ulangi yang sudah tertulis.") },
                onAnnotated = viewModel::replaceWithAnnotated,
                onAnswer = viewModel::answerQuestion,
                onToggleThink = viewModel::toggleDeepThink,
                onGoal = { g ->
                    val agent = g.agentName?.let { n -> state.agents.firstOrNull { it.name.equals(n, true) } }
                        ?: state.agents.firstOrNull { it.isDefault }
                    agent?.let { viewModel.selectAgent(it.id) }
                    input = g.prompt
                    if (g.agentName != null && agent?.name?.equals(g.agentName, true) != true) {
                        scope.launch { snackbar.showSnackbar("Agent ${g.agentName} belum ada; memakai agent default.") }
                    }
                }
            )
        )
    }
    if (callOpen) {
        DisposableEffect(Unit) {
            viewModel.voiceCall = true
            onDispose { viewModel.voiceCall = false }
        }
        com.ninedroid.app.ui.mascot.VoiceCallScreen(
            state = state,
            onSend = { text, interrupt -> viewModel.sendVoice(text, interrupt) },
            onClose = { callOpen = false },
            onAnswer = { viewModel.answerQuestion(it) },
            onApproval = { ok -> viewModel.respondApproval(if (ok) ApprovalChoice.ALLOW_ONCE else ApprovalChoice.DENY) }
        )
    }
}

@Composable
fun ChatScreen(
    state: ChatUiState,
    input: String,
    actions: ChatActions,
    snackbar: SnackbarHostState = remember { SnackbarHostState() }
) {
    var showHistory by remember { mutableStateOf(false) }
    var showAgents by remember { mutableStateOf(false) }
    var showSessionMenu by remember { mutableStateOf(false) }
    var showVps by remember { mutableStateOf(false) }
    var showResults by remember { mutableStateOf(false) }
    // Tahan nama agent di bilah atas → pengaturan cepat (gaya, bahasa, model, berpikir dalam).
    var showQuick by remember { mutableStateOf(false) }
    // Mode Cerita (/cerita).
    var showStory by remember { mutableStateOf(false) }
    if (showStory) StorySheet(onStart = { showStory = false; actions.onSendText(it) }, onDismiss = { showStory = false })
    // Cari di dalam chat yang sedang dibuka.
    var finding by remember(state.currentSession?.id) { mutableStateOf(false) }
    var findQuery by remember(state.currentSession?.id) { mutableStateOf("") }
    var findPos by remember(state.currentSession?.id) { mutableIntStateOf(0) }
    val findHits = remember(findQuery, state.messages) {
        val q = findQuery.trim()
        if (q.length < 2) emptyList() else state.messages.filter { it.content.contains(q, ignoreCase = true) }.map { it.id }
    }
    LaunchedEffect(findHits.size) { findPos = (findHits.size - 1).coerceAtLeast(0) }
    val appSettings = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication)
        .container.settingsRepository.settings.collectAsState().value
    val mascotPos = appSettings.mascotPosition

    // Bar bawah hilang selama agent bekerja, muncul lagi setelah selesai (atau saat digulir balik).
    val chrome = com.ninedroid.app.ui.navigation.ChatChrome
    LaunchedEffect(state.streaming.active, state.currentSession?.id) { chrome.hideBar = state.streaming.active }
    DisposableEffect(Unit) { onDispose { chrome.hideBar = false } }
    // Bar bawah tidak tampil (disembunyikan / mode tamu) → chat sendiri yang menjaga jarak ke bilah navigasi HP.
    val ownInset = chrome.hideBar || appSettings.guestMode

    Box(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .then(if (ownInset) Modifier.navigationBarsPadding() else Modifier)
                .imePadding()
        ) {
            if (finding) FindBar(
                query = findQuery, onQuery = { findQuery = it },
                pos = findPos, total = findHits.size,
                onPrev = { if (findHits.isNotEmpty()) findPos = (findPos - 1 + findHits.size) % findHits.size },
                onNext = { if (findHits.isNotEmpty()) findPos = (findPos + 1) % findHits.size },
                onClose = { finding = false; findQuery = "" }
            ) else ChatTopBar(
                agent = state.selectedAgent,
                groupName = state.routerGroupName,
                canSwitch = state.agents.size > 1,
                hasSession = state.currentSession != null,
                onHistory = { showHistory = true },
                onAgent = { showAgents = true },
                onMore = { showSessionMenu = true },
                onNewChat = actions.onNewChat,
                showMore = state.currentSession != null || state.vpsActive,
                mascotMood = if (mascotPos == "top") com.ninedroid.app.ui.mascot.MascotMoods.remap(com.ninedroid.app.ui.mascot.MascotMood.from(state), appSettings.mascotMoods) else null,
                onAgentLong = { showQuick = true },
                onFind = { finding = true },
                incognito = state.incognito,
                onIncognito = actions.onToggleIncognito,
                pickedModel = if (state.hasKeys && !appSettings.guestMode) (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication)
                    .container.modelPicks.picks.collectAsState().value[state.currentSession?.id.orEmpty()]?.shortName else null
            )
            AnimatedVisibility(visible = state.incognito) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)
                        .background(NineColors.Surface, Radius.Field).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(NineIcons.Incognito, null, tint = NineColors.SecondaryText, modifier = Modifier.size(16.dp))
                    Text(
                        "Chat samaran · tidak masuk riwayat, sinkron VPS, atau ingatan. Terhapus saat kamu pindah chat.",
                        style = MaterialTheme.typography.labelMedium, color = NineColors.SecondaryText
                    )
                }
            }
            if (showQuick) QuickChatSettings(state, actions, onDismiss = { showQuick = false })
            // Tugas di chat lain yang masih berjalan: satu ketuk untuk melihat / berpindah / menghentikan.
            val otherRuns = state.activeRuns.values.filter { it.sessionId != state.currentSession?.id }
            var showRunning by remember { mutableStateOf(false) }
            AnimatedVisibility(visible = otherRuns.isNotEmpty() || state.unseen.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp), horizontalArrangement = Arrangement.Center) {
                    Row(
                        Modifier.background(NineColors.Surface, Radius.Pill).clickable { showRunning = true }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (otherRuns.isNotEmpty()) RunDot(waiting = otherRuns.any { it.waiting })
                        Text(
                            buildString {
                                if (otherRuns.isNotEmpty()) append("${otherRuns.size} tugas lain berjalan")
                                if (otherRuns.isNotEmpty() && state.unseen.isNotEmpty()) append(" · ")
                                if (state.unseen.isNotEmpty()) append("${state.unseen.size} jawaban baru")
                            },
                            style = MaterialTheme.typography.labelMedium, color = NineColors.SecondaryText
                        )
                        Icon(NineIcons.ChevronRight, null, tint = NineColors.TertiaryText, modifier = Modifier.size(14.dp))
                    }
                }
            }
            if (showRunning) RunningPanel(state, actions, onDismiss = { showRunning = false })
            Box(Modifier.weight(1f)) {
                // Maskot memudar saat pesan digulir supaya tidak menutupi isi chat.
                var scrolling by remember { mutableStateOf(false) }
                androidx.compose.runtime.CompositionLocalProvider(
                    com.ninedroid.app.ui.components.LocalFindQuery provides if (finding && findQuery.trim().length >= 2) findQuery.trim() else ""
                ) {
                    MessageList(
                        state = state, actions = actions, onScrolling = { scrolling = it },
                        findTarget = if (finding) findHits.getOrNull(findPos) else null
                    )
                }
                if (mascotPos != "top") com.ninedroid.app.ui.mascot.ChatMascot(
                    state, Modifier.align(Alignment.BottomEnd),
                    hidden = scrolling || (mascotPos == "hide_typing" && input.isNotEmpty())
                )
            }
            // "/model" membuka pengaturan cepat (model, gaya, bahasa) untuk chat ini.
            Composer(value = input, state = state, actions = actions.copy(onSend = {
                if (input.trim().equals("/model", ignoreCase = true)) { actions.onInputChange(""); showQuick = true }
                else if (input.trim().equals(STORY_COMMAND, ignoreCase = true)) { actions.onInputChange(""); showStory = true }
                else actions.onSend()
            }))
        }
        SoftSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 96.dp))
    }

    if (showHistory) {
        HistorySheet(
            state = state,
            onDismiss = {
                showHistory = false
                actions.onSearch("")
            },
            onNewChat = {
                actions.onNewChat()
                showHistory = false
            },
            onOpen = {
                actions.onOpenSession(it)
                showHistory = false
            },
            actions = actions
        )
    }
    if (showAgents) {
        AgentPicker(
            agents = state.agents,
            selectedId = state.selectedAgent?.id,
            onSelect = {
                actions.onSelectAgent(it)
                showAgents = false
            },
            onDismiss = { showAgents = false }
        )
    }
    if (showSessionMenu) {
        SessionMenu(
            session = state.currentSession, actions = actions,
            onVps = if (state.vpsActive) ({ showVps = true }) else null,
            onResults = { showResults = true },
            messages = state.messages,
            onDismiss = { showSessionMenu = false }
        )
    }
    if (showResults) ResultsSheet(state.messages, onFiles = actions.onFiles, onDismiss = { showResults = false })
    state.approval?.let { ApprovalDialog(it, actions.onApproval) }
    if (showVps) com.ninedroid.app.ui.screens.settings.VpsPanel(onDismiss = { showVps = false })
}

/** Bilah cari di dalam chat: kolom kata + posisi hasil + ↑/↓. */
@Composable
private fun FindBar(query: String, onQuery: (String) -> Unit, pos: Int, total: Int, onPrev: () -> Unit, onNext: () -> Unit, onClose: () -> Unit) {
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    androidx.activity.compose.BackHandler(onBack = onClose)
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            Modifier.weight(1f).background(NineColors.Surface, Radius.Pill).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(NineIcons.Search, null, tint = NineColors.TertiaryText, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text("Cari di chat ini", style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText)
                androidx.compose.foundation.text.BasicTextField(
                    value = query, onValueChange = onQuery, singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = NineColors.PrimaryText),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(NineColors.PrimaryText),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onNext() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focus)
                )
            }
            if (query.trim().length >= 2) Text(
                if (total == 0) "0" else "${pos + 1}/$total",
                style = MaterialTheme.typography.labelMedium, color = NineColors.SecondaryText, maxLines = 1
            )
        }
        IconCircleButton(NineIcons.ChevronUp, "Hasil sebelumnya", onPrev, size = 40.dp, iconSize = 18.dp)
        IconCircleButton(NineIcons.ChevronDown, "Hasil berikutnya", onNext, size = 40.dp, iconSize = 18.dp)
        IconCircleButton(NineIcons.Close, "Tutup pencarian", onClose, size = 40.dp, iconSize = 18.dp)
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun ChatTopBar(
    agent: AgentProfileEntity?,
    groupName: String?,
    canSwitch: Boolean,
    hasSession: Boolean,
    onHistory: () -> Unit,
    onAgent: () -> Unit,
    onMore: () -> Unit,
    onNewChat: () -> Unit,
    showMore: Boolean = hasSession,
    mascotMood: com.ninedroid.app.ui.mascot.MascotMood? = null,
    onAgentLong: () -> Unit = {},
    onFind: () -> Unit = {},
    incognito: Boolean = false,
    onIncognito: () -> Unit = {},
    pickedModel: String? = null
) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconCircleButton(NineIcons.History, "Riwayat", onHistory)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            // Agent aktif sebagai satu pil yang rapi: ikon dalam lingkaran + nama + panah.
            Row(
                Modifier
                    .background(NineColors.Surface, Radius.Pill)
                    .combinedClickable(onClick = { if (canSwitch) onAgent() }, onLongClick = onAgentLong)
                    .padding(start = 5.dp, end = 14.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(28.dp)
                        .background(NineColors.Elevated, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    if (mascotMood != null) com.ninedroid.app.ui.mascot.Mascot2D(mascotMood, Modifier.size(26.dp))
                    else Text(agent?.emoji ?: "✦", style = MaterialTheme.typography.labelLarge)
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(
                        agent?.name ?: "9droid",
                        style = MaterialTheme.typography.titleSmall,
                        color = NineColors.PrimaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    // Model yang dipilih khusus untuk chat ini.
                    if (pickedModel != null) Text(
                        pickedModel,
                        style = MaterialTheme.typography.labelSmall,
                        color = NineColors.TertiaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (canSwitch) {
                    Spacer(Modifier.width(4.dp))
                    Icon(NineIcons.ChevronDown, null, tint = NineColors.TertiaryText, modifier = Modifier.size(14.dp))
                }
            }
        }
        val guestRepo = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container.settingsRepository
        if (guestRepo.settings.collectAsState().value.guestMode) {
            var exitGuest by remember { mutableStateOf(false) }
            if (exitGuest) com.ninedroid.app.ui.screens.settings.GuestPinDialog(enable = false, onDismiss = { exitGuest = false })
            Text(
                "Tamu",
                style = MaterialTheme.typography.labelMedium,
                color = NineColors.SecondaryText,
                modifier = Modifier
                    .background(NineColors.Surface, Radius.Pill)
                    .pressable { exitGuest = true }
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            )
        } else {
            // Chat baru: tombol chat samaran. Di dalam chat: cari di chat ini.
            if (hasSession) IconCircleButton(NineIcons.Search, "Cari di chat ini", onFind)
            else IconCircleButton(NineIcons.Incognito, if (incognito) "Matikan chat samaran" else "Chat samaran", onIncognito,
                tonal = incognito, tint = if (incognito) NineColors.PrimaryText else NineColors.SecondaryText)
            if (showMore) IconCircleButton(NineIcons.More, "Opsi", onMore)
        }
        IconCircleButton(NineIcons.Plus, "Chat baru", onNewChat)
    }
}

// ---------------------------------------------------------------------
// Riwayat & menu sesi
// ---------------------------------------------------------------------

@Composable
private fun HistorySheet(
    state: ChatUiState,
    onDismiss: () -> Unit,
    onNewChat: () -> Unit,
    onOpen: (String) -> Unit,
    actions: ChatActions
) {
    val fmt = remember { SimpleDateFormat("d MMM, HH.mm", Locale("id", "ID")) }
    var query by remember { mutableStateOf(state.searchQuery) }
    val folderStore = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container.folderStore
    val folders by folderStore.folders.collectAsState()
    val links by folderStore.links.collectAsState()
    var folderFilter by remember { mutableStateOf<String?>(null) }
    // Tampilan "Arsip": hanya chat yang diarsipkan.
    var archiveView by remember { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<ChatSessionEntity?>(null) }
    // Mode pilih banyak: tahan satu chat untuk mulai memilih.
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var pickFolderFor by remember { mutableStateOf(emptySet<String>()) }
    var confirmBulkDelete by remember { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = picked.isNotEmpty()) { picked = emptySet() }
    var editingFolder by remember { mutableStateOf<com.ninedroid.app.data.repository.FolderStore.Folder?>(null) }
    editingFolder?.let { f ->
        FolderEditor(f, onDismiss = { editingFolder = null }, onSaved = { folderFilter = it.id; editingFolder = null },
            onDeleted = { folderFilter = null; editingFolder = null })
    }
    val activeFolder = folders.firstOrNull { it.id == folderFilter }
    Sheet(
        title = "Riwayat",
        subtitle = if (state.sessions.isEmpty()) "Belum ada percakapan" else "${state.sessions.size} percakapan",
        onDismiss = onDismiss,
        footer = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (state.pendingDelete.isNotEmpty()) {
                    // Hapus bisa diurungkan beberapa detik sebelum benar-benar terhapus.
                    Row(
                        Modifier.fillMaxWidth().background(NineColors.Elevated, Radius.Field).padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("${state.pendingDelete.size} chat dihapus", style = MaterialTheme.typography.bodyMedium,
                            color = NineColors.SecondaryText, modifier = Modifier.weight(1f))
                        GhostButton("Urungkan", onClick = actions.onUndoDelete, color = NineColors.PrimaryText)
                    }
                }
                if (picked.isNotEmpty()) {
                    val allPinned = state.sessions.filter { it.id in picked }.all { it.pinned }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${picked.size} dipilih", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText, modifier = Modifier.weight(1f))
                        IconCircleButton(NineIcons.Pin, if (allPinned) "Lepas sematan" else "Sematkan", {
                            state.sessions.filter { it.id in picked && it.pinned == allPinned }.forEach { actions.onTogglePin(it.id) }
                            picked = emptySet()
                        })
                        IconCircleButton(NineIcons.Folder, "Pindahkan ke folder", { pickFolderFor = picked })
                        IconCircleButton(NineIcons.Archive, if (archiveView) "Keluarkan dari arsip" else "Arsipkan", {
                            actions.onArchive(picked, !archiveView)
                            picked = emptySet()
                        })
                        IconCircleButton(NineIcons.Trash, "Hapus", { confirmBulkDelete = true })
                        IconCircleButton(NineIcons.Close, "Batal", { picked = emptySet() })
                    }
                } else {
                    PrimaryButton(
                        if (activeFolder != null) "Chat baru di ${activeFolder.name}" else "Chat baru",
                        onClick = { if (activeFolder != null) { actions.onNewChatInFolder(activeFolder.id); onDismiss() } else onNewChat() },
                        icon = NineIcons.Plus, modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    ) {
        // Folder proyek: filter + buat/atur folder.
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FolderChip("Semua", folderFilter == null && !archiveView) { folderFilter = null; archiveView = false }
            folders.forEach { f -> FolderChip("${f.emoji} ${f.name}", folderFilter == f.id && !archiveView) { folderFilter = f.id; archiveView = false } }
            val archivedCount = state.sessions.count { it.id in state.archived }
            if (archivedCount > 0 || archiveView) FolderChip("🗄 Arsip ($archivedCount)", archiveView) { archiveView = !archiveView; folderFilter = null }
            FolderChip("＋ Folder", false) { editingFolder = com.ninedroid.app.data.repository.FolderStore.Folder("", "", "📁", "") }
        }
        if (activeFolder != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    activeFolder.instructions.ifBlank { "Belum ada instruksi folder." }.take(120),
                    style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText, maxLines = 2, modifier = Modifier.weight(1f)
                )
                GhostButton("Atur", onClick = { editingFolder = activeFolder }, icon = NineIcons.Settings, color = NineColors.SecondaryText)
            }
        }
        if (state.sessions.isNotEmpty()) {
            SoftTextField(
                value = query,
                onValueChange = {
                    query = it
                    actions.onSearch(it)
                },
                label = "Cari judul atau isi pesan",
                placeholder = "mis. latensi, invoice, kotlin"
            )
        }
        Column {
            if (state.filteredSessions.isEmpty() && query.isNotBlank()) {
                Text("Tidak ada yang cocok dengan \"$query\".", style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText)
            }
            if (state.sessions.isEmpty() && query.isBlank()) {
                Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        "Belum ada percakapan. Semua chat tersimpan di sini — dan ikut tersinkron ke VPS bila tersambung.",
                        style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText
                    )
                    PrimaryButton("Mulai chat baru", onClick = onNewChat, icon = NineIcons.Plus)
                }
            }
            menuFor?.let { ms ->
                SessionMenu(
                    session = ms, actions = actions, onVps = null,
                    messages = if (ms.id == state.currentSession?.id) state.messages else emptyList(),
                    showResults = false,
                    onDismiss = { menuFor = null }
                )
            }
            if (state.activeRuns.isNotEmpty()) {
                Text(
                    "Sedang berjalan", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText,
                    modifier = Modifier.padding(start = 12.dp, top = 10.dp, bottom = 4.dp)
                )
                state.activeRuns.values.sortedBy { it.startedAt }.forEach { r ->
                    RunningRow(r, state.sessions.firstOrNull { it.id == r.sessionId }?.title ?: "Chat baru",
                        onOpen = { onOpen(r.sessionId) }, onStop = { actions.onStopSession(r.sessionId) })
                }
            }
            val visible = state.filteredSessions.filter { s ->
                (folderFilter == null || links[s.id] == folderFilter) &&
                    // Arsip tersembunyi dari daftar biasa, tetapi tetap ditemukan lewat pencarian.
                    (if (archiveView) s.id in state.archived else s.id !in state.archived || query.isNotBlank())
            }
            if (archiveView && visible.isEmpty()) {
                Text("Belum ada chat yang diarsipkan.", style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText,
                    modifier = Modifier.padding(12.dp))
            }
            // Dikelompokkan per waktu seperti Claude; yang disematkan selalu di atas.
            historyGroups(visible).forEach { (label, items) ->
                Text(
                    label, style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText,
                    modifier = Modifier.padding(start = 12.dp, top = 14.dp, bottom = 4.dp)
                )
                items.forEach { s ->
                    val agent = state.agents.firstOrNull { it.id == s.agentProfileId }
                    HistoryRow(
                        s = s,
                        agentName = agent?.name, agentEmoji = agent?.emoji,
                        folderLabel = folders.firstOrNull { it.id == links[s.id] }?.let { "${it.emoji} ${it.name}" },
                        time = fmt.format(Date(s.updatedAt)),
                        current = s.id == state.currentSession?.id,
                        run = state.activeRuns[s.id],
                        unseen = s.id in state.unseen,
                        selecting = picked.isNotEmpty(),
                        picked = s.id in picked,
                        onClick = { if (picked.isNotEmpty()) picked = picked.toggle(s.id) else onOpen(s.id) },
                        onLongClick = { picked = picked.toggle(s.id) },
                        onMenu = { menuFor = s }
                    )
                }
            }
        }
    }
    if (pickFolderFor.isNotEmpty()) {
        Dialog(onDismissRequest = { pickFolderFor = emptySet() }) {
            Column(Modifier.widthIn(max = 400.dp).background(NineColors.Elevated, Radius.Panel).padding(vertical = 14.dp)) {
                Text("Pindahkan ${pickFolderFor.size} chat ke folder", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp))
                MenuRow(NineIcons.Close, "Tanpa folder") { pickFolderFor.forEach { folderStore.move(it, null) }; pickFolderFor = emptySet(); picked = emptySet() }
                folders.forEach { f ->
                    MenuRow(NineIcons.Folder, "${f.emoji} ${f.name}") { pickFolderFor.forEach { folderStore.move(it, f.id) }; pickFolderFor = emptySet(); picked = emptySet() }
                }
            }
        }
    }
    if (confirmBulkDelete) {
        ConfirmDialog(
            title = "Hapus ${picked.size} chat?",
            message = "Chat beserta lampirannya akan dihapus. Kamu masih bisa mengurungkannya beberapa detik.",
            confirmLabel = "Hapus",
            onConfirm = { actions.onDeleteSessions(picked); picked = emptySet(); confirmBulkDelete = false },
            onDismiss = { confirmBulkDelete = false }
        )
    }
}

private fun Set<String>.toggle(id: String): Set<String> = if (id in this) this - id else this + id

/** "Disematkan", "Hari ini", "Kemarin", "7 hari terakhir", "30 hari terakhir", lalu per bulan. */
internal fun historyGroups(sessions: List<ChatSessionEntity>, now: Long = System.currentTimeMillis()): List<Pair<String, List<ChatSessionEntity>>> {
    val cal = java.util.Calendar.getInstance().apply {
        timeInMillis = now; set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }
    val today = cal.timeInMillis
    val day = 86_400_000L
    val month = SimpleDateFormat("MMMM yyyy", Locale("id", "ID"))
    val out = LinkedHashMap<String, MutableList<ChatSessionEntity>>()
    sessions.filter { it.pinned }.takeIf { it.isNotEmpty() }?.let { out["Disematkan"] = it.toMutableList() }
    sessions.filter { !it.pinned }.sortedByDescending { it.updatedAt }.forEach { s ->
        val label = when {
            s.updatedAt >= today -> "Hari ini"
            s.updatedAt >= today - day -> "Kemarin"
            s.updatedAt >= today - 7 * day -> "7 hari terakhir"
            s.updatedAt >= today - 30 * day -> "30 hari terakhir"
            else -> month.format(Date(s.updatedAt)).replaceFirstChar { it.uppercase() }
        }
        out.getOrPut(label) { mutableListOf() }.add(s)
    }
    return out.map { it.key to it.value }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun HistoryRow(
    s: ChatSessionEntity, agentName: String?, agentEmoji: String?, folderLabel: String?, time: String,
    current: Boolean, selecting: Boolean, picked: Boolean,
    onClick: () -> Unit, onLongClick: () -> Unit, onMenu: () -> Unit,
    run: ActiveRun? = null, unseen: Boolean = false
) {
    val haptics = LocalHapticFeedback.current
    Box(
        Modifier
            .fillMaxWidth()
            .background(
                when {
                    picked -> NineColors.Elevated
                    current -> NineColors.Surface
                    else -> Color.Transparent
                }, Radius.Field
            )
            .combinedClickable(
                onClick = onClick,
                onLongClick = { haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress); onLongClick() }
            )
    ) {
        ListRow(
            title = s.title,
            subtitle = when {
                run != null -> "${run.status}" + (if (run.steps > 0) " · langkah ${run.steps}" else "") + (if (run.remote) " · VPS" else "")
                unseen -> "Jawaban baru · $time"
                else -> (folderLabel?.let { "$it · " } ?: "") + "${agentName ?: "Agent"} · $time"
            },
            leading = {
                Box(
                    Modifier.size(36.dp).background(if (picked) NineColors.PrimaryText else NineColors.Elevated, Radius.Pill),
                    contentAlignment = Alignment.Center
                ) {
                    if (picked) Icon(NineIcons.Check, null, tint = NineColors.InverseText, modifier = Modifier.size(18.dp))
                    else Text(agentEmoji ?: "💬")
                }
            },
            trailing = {
                // Menu pilihan per chat: sematkan, ganti judul, folder, bagikan, ekspor, hapus.
                if (!selecting) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (run != null) RunDot(waiting = run.waiting)
                    else if (unseen) Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
                    if (s.pinned) Icon(NineIcons.Pin, "Disematkan", tint = NineColors.TertiaryText, modifier = Modifier.size(14.dp))
                    IconCircleButton(NineIcons.More, "Opsi chat", onMenu, size = 36.dp, iconSize = 16.dp, tint = NineColors.SecondaryText)
                }
            },
            horizontalPadding = 12.dp
        )
    }
}

@Composable
private fun SessionMenu(
    session: ChatSessionEntity?, actions: ChatActions, onVps: (() -> Unit)?, onDismiss: () -> Unit, onResults: () -> Unit = {},
    messages: List<MessageEntity> = emptyList(),
    showResults: Boolean = true
) {
    var renaming by remember { mutableStateOf(false) }
    var showStats by remember { mutableStateOf(false) }
    if (showStats && session != null) {
        ChatStatsDialog(session, onDismiss = { showStats = false; onDismiss() })
        return
    }
    var title by remember(session?.id) { mutableStateOf(session?.title.orEmpty()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pickModel by remember { mutableStateOf(false) }
    if (pickModel && session != null) {
        ChatModelSheet(session.id, null, onDismiss = { pickModel = false; onDismiss() })
        return
    }
    var pickFolder by remember { mutableStateOf(false) }
    if (pickFolder && session != null) {
        val store = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container.folderStore
        val folders by store.folders.collectAsState()
        Dialog(onDismissRequest = { pickFolder = false; onDismiss() }) {
            Column(Modifier.widthIn(max = 400.dp).background(NineColors.Elevated, Radius.Panel).padding(vertical = 14.dp)) {
                Text("Pindahkan ke folder", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp))
                MenuRow(NineIcons.Close, "Tanpa folder") { store.move(session.id, null); pickFolder = false; onDismiss() }
                folders.forEach { f -> MenuRow(NineIcons.Folder, "${f.emoji} ${f.name}") { store.move(session.id, f.id); pickFolder = false; onDismiss() } }
                if (folders.isEmpty()) {
                    Text("Belum ada folder. Buat di Riwayat → ＋ Folder.", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp))
                }
            }
        }
        return
    }
    if (confirmDelete && session != null) {
        ConfirmDialog(
            title = "Hapus percakapan?",
            message = "\"${session.title}\" beserta lampirannya dihapus permanen.",
            confirmLabel = "Hapus",
            onConfirm = {
                actions.onDeleteSession(session.id)
                confirmDelete = false
                onDismiss()
            },
            onDismiss = { confirmDelete = false }
        )
        return
    }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(max = 400.dp)
                .background(NineColors.Elevated, Radius.Panel)
                .padding(vertical = 14.dp)
        ) {
            Text(
                session?.title ?: "Opsi",
                style = MaterialTheme.typography.titleMedium,
                color = NineColors.PrimaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp)
            )
            if (session != null && !renaming && showResults) {
                MenuRow(NineIcons.Download, "Hasil kerja chat ini") {
                    onDismiss()
                    onResults()
                }
            }
            if (onVps != null && !renaming) {
                MenuRow(NineIcons.Server, "Panel VPS") {
                    onDismiss()
                    onVps()
                }
            }
            if (session == null) {
                // Hanya opsi VPS bila belum ada percakapan.
            } else if (renaming) {
                Column(Modifier.padding(horizontal = 22.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SoftTextField(value = title, onValueChange = { title = it }, label = "Judul")
                    PrimaryButton("Simpan judul", onClick = {
                        actions.onRenameSession(session.id, title)
                        onDismiss()
                    }, modifier = Modifier.fillMaxWidth())
                }
            } else {
                MenuRow(NineIcons.Pin, if (session.pinned) "Lepas sematan" else "Sematkan di atas") {
                    actions.onTogglePin(session.id)
                    onDismiss()
                }
                if (!(LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container.settingsRepository.current.guestMode)
                    MenuRow(NineIcons.Router, "Model chat ini…") { pickModel = true }
                MenuRow(NineIcons.Edit, "Ganti judul") { renaming = true }
                val archivedNow = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication)
                    .container.folderStore.archived.collectAsState().value.contains(session.id)
                MenuRow(NineIcons.Archive, if (archivedNow) "Keluarkan dari arsip" else "Arsipkan") {
                    actions.onArchive(setOf(session.id), !archivedNow)
                    onDismiss()
                }
                MenuRow(NineIcons.Folder, "Pindahkan ke folder…") { pickFolder = true }
                MenuRow(NineIcons.Share, "Bagikan sebagai link (via VPS)") {
                    actions.onShareLink(session.id)
                    onDismiss()
                }
                MenuRow(NineIcons.Pulse, "Statistik chat") { showStats = true }
                MenuRow(NineIcons.File, "Ekspor ke Markdown") {
                    actions.onExportSession(session.id)
                    onDismiss()
                }
                MenuRow(NineIcons.Trash, "Hapus percakapan") { confirmDelete = true }
            }
        }
    }
}

@Composable
private fun MenuRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .pressable(scaleTo = 0.98f, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = NineColors.SecondaryText, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
    }
}

@Composable
private fun AgentPicker(
    agents: List<AgentProfileEntity>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(max = 400.dp)
                .background(NineColors.Elevated, Radius.Panel)
                .padding(vertical = 20.dp, horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("Pilih agent", style = MaterialTheme.typography.titleLarge, color = NineColors.PrimaryText, modifier = Modifier.padding(start = 12.dp, bottom = 10.dp))
            Column(
                Modifier
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // Asisten di atas; agent spesialis disembunyikan di bawah "Spesialis" (Asisten mendelegasikan ke mereka otomatis).
                var showAll by remember { mutableStateOf(false) }
                val main = agents.filter { it.isDefault || it.id == selectedId }
                val rest = agents.filterNot { it in main }
                Text("Asisten otomatis memilih spesialis yang tepat — pilih manual hanya bila perlu.",
                    style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 4.dp))
                if (rest.isNotEmpty()) {
                    Row(Modifier.fillMaxWidth().clickable { showAll = !showAll }.padding(horizontal = 22.dp, vertical = 10.dp)) {
                        Text("Spesialis (${rest.size})", style = MaterialTheme.typography.labelLarge, color = NineColors.SecondaryText,
                            modifier = Modifier.weight(1f))
                        Text(if (showAll) "Sembunyikan" else "Tampilkan", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText)
                    }
                }
                (main + if (showAll) rest else emptyList()).forEach { a ->
                    ChoiceRow(
                        title = a.name,
                        subtitle = "${a.toolList().size} tool · maks ${a.maxIterations} iterasi",
                        selected = a.id == selectedId,
                        leading = { Text(a.emoji, style = MaterialTheme.typography.titleLarge) },
                        onClick = { onSelect(a.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun ApprovalDialog(pending: PendingApproval, onChoice: (ApprovalChoice) -> Unit) {
    val maxH = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.82f).dp
    // Isi aksi ditampilkan SEKALI: perintah shell apa adanya, atau detail lain bila bukan perintah.
    val body = remember(pending) {
        val d = pending.request.detail
        runCatching {
            (kotlinx.serialization.json.Json.parseToJsonElement(d) as? kotlinx.serialization.json.JsonObject)
                ?.let { o -> (o["command"] ?: o["code"] ?: o["content"]) as? kotlinx.serialization.json.JsonPrimitive }?.content
        }.getOrNull() ?: d
    }
    val headline = remember(pending) { pending.request.summary.lineSequence().firstOrNull().orEmpty().take(160) }
    Dialog(
        onDismissRequest = { onChoice(ApprovalChoice.DENY) },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            Modifier
                .padding(horizontal = 18.dp)
                .widthIn(max = 440.dp)
                .fillMaxWidth()
                .heightIn(max = maxH)
                .background(NineColors.Elevated, Radius.Panel)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(NineIcons.Shield, null, tint = NineColors.PrimaryText, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text("Izinkan aksi ini?", style = MaterialTheme.typography.titleLarge, color = NineColors.PrimaryText)
            }
            Text(headline, style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
            // Isi bisa di-scroll; tombol di bawah selalu terlihat.
            Box(
                Modifier
                    .weight(1f, fill = false)
                    .fillMaxWidth()
                    .background(NineColors.CodeGround, Radius.Field)
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp)
            ) {
                if (pending.request.isDiff) DiffPreview(pending.request.detail)
                else Text(body, style = CodeStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize), color = NineColors.PrimaryText)
            }
            val haptics = LocalHapticFeedback.current
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Tolak", onClick = { onChoice(ApprovalChoice.DENY) }, modifier = Modifier.weight(1f))
                PrimaryButton("Izinkan sekali", onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onChoice(ApprovalChoice.ALLOW_ONCE)
                }, modifier = Modifier.weight(1f))
            }
            Column(Modifier.align(Alignment.CenterHorizontally), horizontalAlignment = Alignment.CenterHorizontally) {
                pending.request.scope?.let { scope ->
                    GhostButton("Selalu izinkan untuk ${scope.substringAfter(':')}", onClick = { onChoice(ApprovalChoice.ALLOW_SCOPE) },
                        color = NineColors.TertiaryText)
                }
                GhostButton("Izinkan selama sesi ini", onClick = { onChoice(ApprovalChoice.ALLOW_SESSION) }, color = NineColors.TertiaryText)
            }
        }
    }
}

/** Diff berwarna (+ hijau, - merah) yang bisa di-scroll. */
@Composable
private fun DiffPreview(diff: String) {
    val lines = remember(diff) { diff.split('\n') }
    Column(
        Modifier
            .heightIn(max = 280.dp)
            .verticalScroll(rememberScrollState())
            .horizontalScroll(rememberScrollState())
    ) {
        lines.forEach { line ->
            val (bg, fg) = when {
                line.startsWith("+ ") -> NineColors.StatusActive.copy(alpha = 0.14f) to NineColors.StatusActive
                line.startsWith("- ") -> NineColors.StatusError.copy(alpha = 0.14f) to NineColors.StatusError
                line.startsWith("@@") -> androidx.compose.ui.graphics.Color.Transparent to NineColors.TertiaryText
                else -> androidx.compose.ui.graphics.Color.Transparent to NineColors.SecondaryText
            }
            Text(
                line.ifEmpty { " " },
                style = CodeStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                color = fg,
                softWrap = false,
                modifier = Modifier
                    .background(bg)
                    .padding(horizontal = 4.dp, vertical = 1.dp)
            )
        }
    }
}

// ---------------------------------------------------------------------
// Pesan
// ---------------------------------------------------------------------

@Composable
private fun MessageList(state: ChatUiState, actions: ChatActions, onScrolling: (Boolean) -> Unit = {}, findTarget: String? = null) {
    val listState = rememberLazyListState()
    // Chat panjang: tampilkan 60 pesan terakhir dulu; yang lebih lama dimuat saat diminta.
    var shown by remember(state.currentSession?.id) { mutableIntStateOf(60) }
    val mascotOn = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication)
        .container.settingsRepository.settings.collectAsState().value.mascotInChat
    LaunchedEffect(listState.isScrollInProgress) { onScrolling(listState.isScrollInProgress) }
    val streaming = state.streaming
    val itemCount = state.messages.size + if (streaming.active) 1 else 0

    // Ikuti ujung bawah dengan mulus (tanpa animasi yang diulang-ulang → tidak bergetar/flicker).
    // Bila pengguna menggeser ke atas, berhenti mengikuti sampai ia kembali ke bawah — seperti Claude.
    var follow by remember { mutableStateOf(true) }
    val dragged by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(dragged) { if (dragged && listState.canScrollForward) follow = false }
    LaunchedEffect(listState) {
        snapshotFlow { listState.canScrollForward }.collect { more -> if (!more) follow = true }
    }
    // Gulir dengan "mendorong" sejauh sisa jarak — bukan lompat ke item (lompatan membuat semua pesan
    // dianggap baru muncul lalu memudar dari hitam: sumber kedipan).
    suspend fun stickToEnd() {
        var guard = 0
        while (listState.canScrollForward && guard++ < 8) listState.scrollBy(100_000f)
    }
    LaunchedEffect(itemCount) {
        follow = true
        if (itemCount > 0) stickToEnd()
    }
    LaunchedEffect(listState) {
        snapshotFlow { follow && !dragged && listState.canScrollForward && !listState.isScrollInProgress }
            .collect { go -> if (go) stickToEnd() }
    }

    if (itemCount == 0) {
        // Chat lama yang sedang dibuka: kerangka dulu, bukan layar sambutan yang berkedip sebentar.
        val sid = state.currentSession?.id
        var waited by remember(sid) { mutableStateOf(false) }
        LaunchedEffect(sid) { kotlinx.coroutines.delay(1_500); waited = true }
        if (sid != null && !waited) com.ninedroid.app.ui.components.SkeletonChat() else EmptyChat(state, actions)
        return
    }
    // Menggulir untuk membaca → bar bawah hilang; digulir balik → muncul lagi.
    val hideOnScroll = remember(listState) {
        object : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
            private var acc = 0f
            override fun onPreScroll(available: Offset, source: androidx.compose.ui.input.nestedscroll.NestedScrollSource): Offset {
                if (source != androidx.compose.ui.input.nestedscroll.NestedScrollSource.UserInput) return Offset.Zero
                acc = if (acc * available.y < 0f) available.y else acc + available.y
                val chrome = com.ninedroid.app.ui.navigation.ChatChrome
                if (acc < -60f && (listState.canScrollForward || listState.canScrollBackward)) chrome.hideBar = true
                if (acc > 60f) chrome.hideBar = false
                return Offset.Zero
            }
        }
    }

    val summarized = state.currentSession?.summarizedCount ?: 0
    val scope = rememberCoroutineScope()
    // Cari di chat: berhenti mengikuti ujung bawah lalu loncat ke pesan yang cocok.
    LaunchedEffect(findTarget) {
        val target = findTarget ?: return@LaunchedEffect
        val pos = state.messages.indexOfFirst { it.id == target }
        if (pos < 0) return@LaunchedEffect
        val fromEnd = state.messages.size - pos
        if (fromEnd > shown) shown = fromEnd
        follow = false
        kotlinx.coroutines.yield()
        val visible = state.messages.takeLast(shown)
        val idx = visible.indexOfFirst { it.id == target }
        if (idx >= 0) listState.scrollToItem(idx + 1 + (if (state.messages.size > shown) 1 else 0))
    }
    // Tugas rumit yang berhasil (banyak langkah tool) → tawarkan simpan caranya sebagai skill (ala Hermes).
    val last = state.messages.lastOrNull()
    val skillOffer = remember(last?.id, last?.stepsJson?.length) {
        last != null && last.role == MessageRole.ASSISTANT && !last.isError && System.currentTimeMillis() - last.createdAt < 86_400_000L &&
            Regex("\"TOOL_CALL\"").findAll(last.stepsJson).count() >= SKILL_OFFER_MIN_TOOLS &&
            !last.stepsJson.contains("skill_manage") && !last.stepsJson.contains("load_skill")
    } && !streaming.active && !state.incognito
    // Jawaban berisi pertanyaan dengan pilihan → pilihan itu yang ditampilkan; selain itu saran lanjutan.
    val quick = remember(last?.id, last?.content) {
        if (last != null && last.role != MessageRole.USER && !last.isError) textQuestionOptions(last.content) else emptyList()
    }
    val chips = (if (skillOffer) listOf(SKILL_OFFER_LABEL) else emptyList()) + quick.ifEmpty { state.followUps }
    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().nestedScroll(hideOnScroll),
        contentPadding = PaddingValues(start = NineSpacing.ScreenH, end = NineSpacing.ScreenH, top = 12.dp, bottom = if (mascotOn) 104.dp else 24.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        item(key = "summary-note") {
            if (summarized > 0) {
                Text(
                    "$summarized pesan awal telah diringkas otomatis agar konteks tetap ringan.",
                    style = MaterialTheme.typography.labelSmall,
                    color = NineColors.FaintText,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
        if (state.messages.size > shown) {
            item(key = "older") {
                GhostButton("Muat ${minOf(60, state.messages.size - shown)} pesan sebelumnya", icon = NineIcons.History,
                    onClick = { shown += 60 }, modifier = Modifier.fillMaxWidth())
            }
        }
        items(state.messages.takeLast(shown), key = { it.id }) { msg ->
            Box(
                Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)
                    .then(
                        if (msg.id == findTarget) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, Radius.Field).padding(8.dp)
                        else Modifier
                    )
            ) {
                when (msg.role) {
                    MessageRole.USER -> UserBubble(msg, busy = streaming.active, actions = actions)
                    else -> AssistantMessage(
                        message = msg,
                        showMeta = state.showRouteBadge,
                        isLast = msg.id == state.messages.lastOrNull()?.id && !streaming.active,
                        speaking = state.speakingMessageId == msg.id,
                        busy = streaming.active,
                        routerGroups = state.routerGroups,
                        actions = actions,
                        variantKey = state.currentSession?.let { s ->
                            val pos = state.messages.takeWhile { it.id != msg.id }.count { it.role == MessageRole.USER } - 1
                            if (pos >= 0) "${s.id}#$pos" else null
                        }
                    )
                }
            }
        }
        if (chips.isNotEmpty() && !streaming.active && state.question == null) {
            item(key = "follow-ups") {
                // Saran lanjutan: sekali ketuk langsung terkirim.
                Row(
                    Modifier.fillMaxWidth().offset(y = (-14).dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    chips.forEach { f ->
                        Row(
                            Modifier
                                .border(1.dp, NineColors.FaintText.copy(alpha = 0.35f), Radius.Pill)
                                .clip(Radius.Pill)
                                .clickable { actions.onSendText(if (f == SKILL_OFFER_LABEL) SKILL_OFFER_PROMPT else f) }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            if (f != SKILL_OFFER_LABEL) Text("↳", style = MaterialTheme.typography.labelLarge, color = NineColors.TertiaryText)
                            Text(f, style = MaterialTheme.typography.labelLarge, color = NineColors.SecondaryText, maxLines = 1)
                        }
                    }
                }
            }
        }
        if (streaming.active) {
            item(key = "streaming") {
                Box(Modifier.animateItem(fadeInSpec = null, fadeOutSpec = null)) { StreamingMessage(streaming) }
            }
        }
    }
    // Tombol "↓" saat pengguna membaca ke atas: titik menandakan jawaban masih bertambah di bawah.
    val showJump by remember { derivedStateOf { !follow && listState.canScrollForward } }
    AnimatedVisibility(
        visible = showJump,
        enter = fadeIn() + scaleIn(initialScale = 0.8f),
        exit = fadeOut() + scaleOut(targetScale = 0.8f),
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = if (mascotOn) 96.dp else 16.dp)
    ) {
        Box {
            Box(
                Modifier.size(40.dp)
                    .shadow(6.dp, CircleShape)
                    .background(MaterialTheme.colorScheme.surface, CircleShape)
                    .border(1.dp, NineColors.FaintText.copy(alpha = 0.25f), CircleShape)
                    .clickable {
                        follow = true
                        scope.launch { stickToEnd() }
                    },
                contentAlignment = Alignment.Center
            ) { Text("↓", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText) }
            if (streaming.active) {
                Box(
                    Modifier.align(Alignment.TopEnd).size(10.dp)
                        .background(MaterialTheme.colorScheme.primary, CircleShape)
                        .border(1.5.dp, MaterialTheme.colorScheme.surface, CircleShape)
                )
            }
        }
    }
    }
}

private const val SKILL_OFFER_MIN_TOOLS = 8
private const val SKILL_OFFER_LABEL = "💾 Simpan cara ini jadi skill"
private const val SKILL_OFFER_PROMPT =
    "Simpan cara kerja tugas barusan sebagai skill baru dengan skill_manage (action=create): nama singkat, kapan dipakai, " +
        "langkah inti yang terbukti berhasil, perintah/file penting, dan jebakan yang ditemui. Jangan ulangi tugasnya."

/** Tujuan di layar awal: agent yang dipilih + contoh prompt. */
data class StartGoal(val emoji: String, val title: String, val subtitle: String, val agentName: String?, val prompt: String)

val START_GOALS = listOf(
    StartGoal("📱", "Aplikasi Android", "Dibuat, di-build & siap dipasang", "Android Builder",
        "Buatkan aplikasi Android: "),
    StartGoal("🌐", "Website", "Langsung online di GitHub Pages", "Web Builder",
        "Buatkan website: "),
    StartGoal("🎨", "Gambar", "Buat baru atau edit foto", "Image Artist",
        "Buatkan gambar: "),
    StartGoal("🧩", "Ikon & brand", "Ikon aplikasi, logo & brand kit", null,
        "Buatkan ikon aplikasi dan brand kit untuk: "),
    StartGoal("📚", "Tanya dokumen", "Jawaban dari PDF/catatanmu", null,
        "Berdasarkan dokumen saya, "),
    StartGoal("⚙️", "Bantu di HP", "Alarm, pengingat, pesan, aplikasi", null,
        "Tolong "),
    StartGoal("📖", "Cerita panjang", "Bab demi bab, sampai 500 ribu karakter", null, STORY_COMMAND),
    StartGoal("💬", "Ngobrol saja", "Tanya apa pun", null, "")
)

/** Contoh perintah satu ketuk di layar chat kosong (mengisi kolom input, tidak langsung terkirim). */
val EXAMPLE_PROMPTS = listOf(
    "Buat aplikasi catatan sederhana dengan mode gelap",
    "Cek repo GitHub saya dan perbaiki bug yang ada",
    "Buat website toko online satu halaman",
    "Jelaskan isi dokumen yang saya lampirkan"
)

@Composable
private fun EmptyChat(state: ChatUiState, actions: ChatActions) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.Bottom
    ) {
        AmbientGlowBox(
            modifier = Modifier.fillMaxWidth(),
            intensity = 0.14f,
            spread = 0.9f,
            bias = Offset(0.2f, 0.55f)
        ) {
            Column(
                Modifier.padding(horizontal = NineSpacing.ScreenHWide, vertical = 40.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                com.ninedroid.app.ui.mascot.Mascot(
                    if (!state.hasKeys) com.ninedroid.app.ui.mascot.MascotMood.ASKING else com.ninedroid.app.ui.mascot.MascotMood.HAPPY,
                    150.dp,
                    Modifier.padding(bottom = 8.dp)
                )
                val hour = remember { java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY) }
                val greet = when (hour) {
                    in 4..10 -> "Selamat pagi"
                    in 11..14 -> "Selamat siang"
                    in 15..17 -> "Selamat sore"
                    else -> "Selamat malam"
                }
                if (state.hasKeys) {
                    Text(greet, style = MaterialTheme.typography.titleMedium, color = NineColors.TertiaryText)
                }
                Text(
                    if (state.hasKeys) "Mau buat apa hari ini?" else "Satu langkah lagi.",
                    style = MaterialTheme.typography.displaySmall,
                    color = NineColors.PrimaryText
                )
                if (state.hasKeys) {
                    Text(
                        "Pilih tujuan, coba contoh di bawah, atau langsung ketik.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NineColors.TertiaryText
                    )
                }
            }
        }
        Column(
            Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (!state.hasKeys) {
                Text(
                    "Tambahkan API key pertama, lalu agent siap bekerja. Router akan memilih key terbaik dan berpindah otomatis saat terkena rate-limit.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NineColors.TertiaryText
                )
                Spacer(Modifier.height(8.dp))
                PrimaryButton("Tambah API key", onClick = actions.onOpenKeys, icon = NineIcons.Key, modifier = Modifier.fillMaxWidth())
            } else {
                if (!(LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication)
                        .container.settingsRepository.settings.collectAsState().value.guestMode)
                    ChatModelPill(state.currentSession?.id, state.routerGroupName)
                var showStory by remember { mutableStateOf(false) }
                if (showStory) StorySheet(onStart = { showStory = false; actions.onSendText(it) }, onDismiss = { showStory = false })
                START_GOALS.chunked(2).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { g ->
                            Column(
                                Modifier
                                    .weight(1f)
                                    .background(NineColors.Surface, Radius.Panel)
                                    .pressable(scaleTo = 0.97f) { if (g.prompt == STORY_COMMAND) showStory = true else actions.onGoal(g) }
                                    .padding(horizontal = 14.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(g.emoji, style = MaterialTheme.typography.titleLarge)
                                Text(g.title, style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
                                Text(
                                    g.subtitle,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = NineColors.TertiaryText,
                                    maxLines = 2
                                )
                            }
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(4.dp))
                // Lanjutkan pekerjaan terakhir dengan satu ketukan.
                state.sessions.firstOrNull { it.id != state.currentSession?.id }?.let { last ->
                    Row(
                        Modifier.fillMaxWidth().background(NineColors.Elevated, Radius.Panel)
                            .clickable { actions.onOpenSession(last.id) }.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Lanjutkan chat terakhir", style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
                            Text(last.title, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        Text("↩", style = MaterialTheme.typography.titleMedium, color = NineColors.TertiaryText)
                    }
                }
                Text("Contoh", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText)
                EXAMPLE_PROMPTS.forEach { ex ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(NineColors.Surface, Radius.Panel)
                            .pressable(scaleTo = 0.98f) { actions.onInputChange(ex) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(ex, style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText, modifier = Modifier.weight(1f), maxLines = 2)
                        Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(14.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun AttachmentThumb(a: Attachment, size: Dp, onClick: (() -> Unit)? = null, onRemove: (() -> Unit)? = null) {
    val imagePath = if (a.kind == AttachmentKind.IMAGE) a.path else null
    val bitmap by produceState<ImageBitmap?>(initialValue = null, imagePath) {
        value = imagePath?.let { path ->
            withContext(Dispatchers.IO) {
                runCatching {
                    BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    Box {
        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = a.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(size)
                    .clip(Radius.Field)
                    .then(if (onClick != null) Modifier.pressable(scaleTo = 0.95f, onClick = onClick) else Modifier)
            )
        } else {
            Row(
                Modifier
                    .height(size)
                    .widthIn(max = 220.dp)
                    .background(NineColors.Elevated, Radius.Field)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(NineIcons.File, null, tint = NineColors.SecondaryText, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(a.name, style = MaterialTheme.typography.labelMedium, color = NineColors.PrimaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        when (a.kind) {
                            AttachmentKind.PDF -> "PDF · ${a.pageCount} hlm"
                            AttachmentKind.TEXT -> "Teks · ${(a.sizeBytes / 1024).coerceAtLeast(1)} KB"
                            AttachmentKind.FILE -> "File · " + if (a.sizeBytes >= 1_048_576) "${a.sizeBytes / 1_048_576} MB" else "${(a.sizeBytes / 1024).coerceAtLeast(1)} KB"
                            AttachmentKind.IMAGE -> "Gambar"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = NineColors.TertiaryText
                    )
                }
            }
        }
        if (onRemove != null) {
            IconCircleButton(
                NineIcons.Close, "Hapus lampiran", onRemove,
                filled = true, size = 22.dp, iconSize = 12.dp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(3.dp)
            )
        }
    }
}

@Composable
private fun UserBubble(message: MessageEntity, busy: Boolean, actions: ChatActions) {
    val atts = remember(message.attachmentsJson) { AttachmentJson.decode(message.attachmentsJson) }
    val clipboard = LocalClipboardManager.current
    var showActions by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (atts.isNotEmpty()) {
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) { atts.forEach { AttachmentThumb(it, 96.dp) } }
        }
        if (message.content.isNotBlank()) {
            Box(
                Modifier
                    .widthIn(max = 300.dp)
                    .background(NineColors.Elevated, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 22.dp, bottomEnd = 6.dp))
                    .pressable(scaleTo = 0.98f, onClick = { showActions = !showActions })
                    .padding(horizontal = 16.dp, vertical = 11.dp)
            ) {
                val (head, hidden) = remember(message.content) { com.ninedroid.app.ui.components.LongText.head(message.content, com.ninedroid.app.ui.components.LongText.MAX_CHARS) }
                var full by remember { mutableStateOf(false) }
                if (full) com.ninedroid.app.ui.components.LongTextDialog(message.content, onDismiss = { full = false })
                val find = com.ninedroid.app.ui.components.LocalFindQuery.current
                Text(
                    remember(head, find) { AnnotatedString(head).markFound(find) },
                    style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText
                )
                if (hidden > 0) com.ninedroid.app.ui.components.LongTextMore("Pesan panjang · lihat semua") { full = true }
            }
        }
        AnimatedVisibility(visible = showActions) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconCircleButton(
                    NineIcons.Edit, "Edit & kirim ulang", { editing = true; showActions = false },
                    size = 34.dp, iconSize = 15.dp, tint = NineColors.TertiaryText, enabled = !busy
                )
                IconCircleButton(
                    NineIcons.Branch, "Cabangkan dari sini", { actions.onBranch(message.id); showActions = false },
                    size = 34.dp, iconSize = 15.dp, tint = NineColors.TertiaryText, enabled = !busy
                )
                IconCircleButton(
                    NineIcons.Copy, "Salin", {
                        clipboard.setText(AnnotatedString(message.content))
                        showActions = false
                    },
                    size = 34.dp, iconSize = 15.dp, tint = NineColors.TertiaryText
                )
            }
        }
    }
    if (editing) {
        EditMessageDialog(
            initial = message.content,
            onSend = {
                actions.onEditMessage(message.id, it)
                editing = false
            },
            onDismiss = { editing = false }
        )
    }
}

@Composable
private fun EditMessageDialog(initial: String, onSend: (String) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(max = 420.dp)
                .background(NineColors.Elevated, Radius.Panel)
                .padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Edit pesan", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
            Text(
                "Balasan setelah pesan ini akan diganti dengan jawaban baru.",
                style = MaterialTheme.typography.bodySmall,
                color = NineColors.TertiaryText
            )
            SoftTextField(value = text, onValueChange = { text = it }, label = "Pesan", singleLine = false, minLines = 3, maxLines = 10)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryButton("Batal", onClick = onDismiss, modifier = Modifier.weight(1f))
                PrimaryButton("Kirim ulang", onClick = { onSend(text) }, enabled = text.isNotBlank(), modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun AssistantMenu(
    message: MessageEntity,
    isLast: Boolean,
    routerGroups: Map<String, String>,
    actions: ChatActions,
    onDismiss: () -> Unit,
    onSpeak: () -> Unit = {},
    meta: String? = null
) {
    var pickGroup by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .widthIn(max = 400.dp)
                .background(NineColors.Elevated, Radius.Panel)
                .padding(vertical = 14.dp)
        ) {
            if (pickGroup) {
                Text(
                    "Buat ulang dengan grup model lain",
                    style = MaterialTheme.typography.titleMedium,
                    color = NineColors.PrimaryText,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp)
                )
                routerGroups.forEach { (id, name) ->
                    MenuRow(NineIcons.Router, name) {
                        actions.onRegenerate(message.id, id)
                        onDismiss()
                    }
                }
            } else {
                if (!isLast) {
                    Text(
                        "Membuat ulang akan menghapus pesan setelah jawaban ini.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NineColors.TertiaryText,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp)
                    )
                }
                meta?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText,
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp))
                }
                if (!message.isError) MenuRow(NineIcons.Speaker, "Bacakan") {
                    onSpeak()
                    onDismiss()
                }
                MenuRow(NineIcons.Refresh, "Buat ulang jawaban") {
                    actions.onRegenerate(message.id, null)
                    onDismiss()
                }
                if (routerGroups.size > 1) {
                    MenuRow(NineIcons.Swap, "Buat ulang dengan grup lain…") { pickGroup = true }
                }
                MenuRow(NineIcons.Branch, "Cabangkan dari sini") {
                    actions.onBranch(message.id)
                    onDismiss()
                }
                MenuRow(NineIcons.Trash, "Hapus pesan") {
                    actions.onDeleteMessage(message.id)
                    onDismiss()
                }
            }
        }
    }
}

/** 👍/👎 seperti di Claude. 👎 meminta alasan lalu (opsional) meminta agent memperbaiki jawabannya. */
@Composable
private fun FeedbackButtons(message: MessageEntity, canFix: Boolean, actions: ChatActions) {
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val prefs = remember { context.getSharedPreferences("ninedroid_feedback", android.content.Context.MODE_PRIVATE) }
    var vote by remember(message.id) { mutableIntStateOf(prefs.getInt(message.id, 0)) }
    var asking by remember { mutableStateOf(false) }
    fun set(v: Int) {
        vote = if (vote == v) 0 else v
        prefs.edit().putInt(message.id, vote).apply()
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    IconCircleButton(
        NineIcons.ThumbUp, "Jawaban bagus", { set(1) }, size = 34.dp, iconSize = 15.dp,
        tint = if (vote == 1) NineColors.PrimaryText else NineColors.FaintText, tonal = vote == 1
    )
    IconCircleButton(
        NineIcons.ThumbDown, "Jawaban kurang", {
            set(-1)
            if (vote == -1) asking = true
        }, size = 34.dp, iconSize = 15.dp,
        tint = if (vote == -1) NineColors.PrimaryText else NineColors.FaintText, tonal = vote == -1
    )
    if (asking) {
        var reason by remember { mutableStateOf("") }
        val quick = listOf("Tidak akurat", "Tidak sesuai permintaan", "Terlalu panjang", "Kode tidak jalan")
        Dialog(onDismissRequest = { asking = false }) {
            Column(
                Modifier
                    .widthIn(max = 400.dp)
                    .background(NineColors.Elevated, Radius.Panel)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Apa yang kurang?", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    quick.forEach { q ->
                        Text(
                            q,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (reason == q) NineColors.InverseText else NineColors.SecondaryText,
                            modifier = Modifier
                                .background(if (reason == q) NineColors.InverseGround else NineColors.Surface, Radius.Pill)
                                .pressable { reason = q }
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
                SoftTextField(value = reason, onValueChange = { reason = it }, label = "Jelaskan (opsional)", singleLine = false, minLines = 2)
                // Alasan 👎 disimpan sebagai pelajaran di Ingatan, supaya kesalahan yang sama tidak terulang.
                val memory = remember { (context.applicationContext as com.ninedroid.app.NineDroidApplication).container.memoryStore }
                fun learn() {
                    val r = reason.trim()
                    if (r.isNotEmpty()) runCatching { memory.add("Masukan pengguna atas jawaban: hindari jawaban yang ${r.lowercase()}") }
                }
                com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canFix) {
                        PrimaryButton("Perbaiki jawaban", icon = NineIcons.Refresh, onClick = {
                            learn()
                            asking = false
                            actions.onSendText(
                                "Jawaban sebelumnya kurang tepat" + (reason.takeIf { it.isNotBlank() }?.let { ": $it" } ?: ".") +
                                    " Tolong perbaiki."
                            )
                        })
                    }
                    GhostButton("Simpan & tutup", onClick = { learn(); asking = false }, color = NineColors.TertiaryText)
                }
            }
        }
    }
}

@Composable
private fun AssistantMessage(
    message: MessageEntity,
    showMeta: Boolean,
    isLast: Boolean,
    speaking: Boolean,
    busy: Boolean,
    routerGroups: Map<String, String>,
    actions: ChatActions,
    variantKey: String? = null
) {
    var menu by remember { mutableStateOf(false) }
    // Versi jawaban sebelumnya (‹ 1/2 ›): hanya tampilan, riwayat untuk agent tetap jawaban terbaru.
    val context = LocalContext.current
    val variants = remember(variantKey, message.id) {
        variantKey?.let { (context.applicationContext as com.ninedroid.app.NineDroidApplication).container.answerVariants.list(it) }.orEmpty()
    }
    var shown by remember(message.id, variants.size) { mutableIntStateOf(variants.size) }
    val old = variants.getOrNull(shown)
    if (menu) AssistantMenu(message, isLast, routerGroups, actions, onDismiss = { menu = false },
        onSpeak = { actions.onSpeak(message) },
        meta = if (message.providerName != null || message.keyAlias != null) buildString {
            append(listOfNotNull(message.providerName, message.keyAlias).joinToString(" · "))
            val tokens = message.promptTokens + message.completionTokens
            if (tokens > 0) append(" · ").append(formatTokens(tokens.toLong())).append(" token")
            if (message.costMicros > 0) append(" · ").append(PricingCatalog.formatUsd(message.costMicros))
        } else null)
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current
    val steps = remember(message.stepsJson) { AgentSteps.decode(message.stepsJson) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (steps.isNotEmpty()) ReasoningCard(steps = steps)
        if (message.isError) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(NineColors.Surface, Radius.Panel)
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val err = remember(message.content) { ErrorInfo.from(message.content, message.providerName) }
                var showRaw by remember { mutableStateOf(false) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(KeyStatus.ERROR)
                    Spacer(Modifier.width(10.dp))
                    Text(err.title, style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
                }
                Text(err.hint, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText)
                if (showRaw) {
                    SelectionContainer {
                        Text(message.content, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (isLast) SecondaryButton("Coba lagi", onClick = actions.onRetry, icon = NineIcons.Refresh)
                    if (isLast && err.vps) SecondaryButton("Kerjakan di HP", onClick = actions.onRetryLocal, icon = NineIcons.Swap)
                    // Satu ketuk ke model/grup router lain bila penyebabnya key, kuota, atau penyedia.
                    if (isLast && err.keys) actions.onRetryOtherModel?.let { SecondaryButton("Coba model lain", onClick = it, icon = NineIcons.Swap) }
                    if (err.keys) GhostButton("Buka API key", onClick = actions.onOpenKeys, icon = NineIcons.Key)
                    GhostButton(if (showRaw) "Sembunyikan detail" else "Detail", onClick = { showRaw = !showRaw }, color = NineColors.TertiaryText)
                }
            }
        } else {
            if (variants.isNotEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconCircleButton(NineIcons.Back, "Versi sebelumnya", { if (shown > 0) shown-- }, size = 30.dp, iconSize = 14.dp, tint = NineColors.TertiaryText, enabled = shown > 0)
                    Text("${shown + 1}/${variants.size + 1}", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText)
                    IconCircleButton(NineIcons.ChevronRight, "Versi berikutnya", { if (shown < variants.size) shown++ }, size = 30.dp, iconSize = 14.dp, tint = NineColors.TertiaryText, enabled = shown < variants.size)
                    if (old != null) {
                        Text(" · versi lama" + (old.model?.let { " · $it" } ?: ""), style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText, maxLines = 1)
                    }
                }
            }
            val body = old?.content ?: message.content
            val isPlan = old == null && body.contains(PLAN_MARKER)
            // Link yang sudah tampil sebagai kartu "Hasil kerja" tidak diulang di teks.
            val shownBody = remember(body, message.isError) {
                val b = body.replace(PLAN_MARKER, "").trimEnd()
                if (message.isError) b else WorkResults.stripCardLines(b)
            }
            SelectionContainer { MarkdownText(shownBody) }
            if (isPlan && isLast && !busy) {
                com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Jalankan rencana", icon = NineIcons.Send, onClick = {
                        actions.onSendText("Rencana disetujui. Jalankan sekarang sesuai rencana di atas, langkah demi langkah.")
                    })
                    GhostButton("Ubah rencana", icon = NineIcons.Edit, onClick = { actions.onInputChange("Ubah rencana: ") })
                }
            }
        }
        val images = remember(message.attachmentsJson) {
            AttachmentJson.decode(message.attachmentsJson).filter { it.kind == AttachmentKind.IMAGE }
        }
        images.forEach { GeneratedImage(it) }
        val audios = remember(message.attachmentsJson) {
            AttachmentJson.decode(message.attachmentsJson).filter { it.kind == AttachmentKind.FILE && it.mime.startsWith("audio/") }
        }
        audios.forEach { com.ninedroid.app.ui.components.GeneratedAudio(it) }
        val canvasAtts = remember(message.attachmentsJson) {
            AttachmentJson.decode(message.attachmentsJson).filter { CanvasTool.idFrom(it) != null }
        }
        CanvasCards(canvasAtts)
        if (!message.isError) WorkResultCards(message.content)
        val run = remember(message.content) { if (message.isError) null else ApkInstaller.findRun(message.content) }
        if (isLast && message.content.contains(ITERATION_LIMIT_MARKER)) {
            PrimaryButton("Lanjutkan", onClick = actions.onContinueTask, icon = NineIcons.Send, enabled = !busy)
        } else if (isLast && (message.content.contains("⏹ Dihentikan oleh pengguna") || message.content.startsWith("⚠️ Cerita berhenti"))) {
            // Jawaban yang dihentikan tetap tersimpan; satu ketukan untuk meneruskan dari titik terakhir.
            SecondaryButton("Lanjutkan", icon = NineIcons.Send, enabled = !busy, onClick = {
                if (message.content.contains("**lanjutkan cerita**")) actions.onSendText("lanjutkan cerita") else actions.onContinueStopped()
            })
        }
        val site = remember(message.content) {
            if (message.isError) null
            else Regex("https://[\\w-]+\\.github\\.io(/[\\w./%-]*)?").findAll(message.content).lastOrNull()?.value?.trimEnd('.', ')')
        }
        if (site != null) {
            val uriHandler = LocalUriHandler.current
            var previewSite by remember { mutableStateOf(false) }
            com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Pratinjau", icon = NineIcons.Eye, onClick = { previewSite = true })
                GhostButton("Buka website", onClick = { uriHandler.openUri(site) }, icon = NineIcons.Share)
            }
            if (previewSite) HtmlPreviewDialog(html = "", onDismiss = { previewSite = false }, url = site)
        }
        if (run != null && (message.content.contains("BERHASIL", ignoreCase = true) || message.content.contains("APK", ignoreCase = true))) {
            val (runRepo, runId) = run
            SecondaryButton("Pasang APK", icon = NineIcons.Download, onClick = { actions.onInstallApk(runRepo, runId) })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            if (!message.isError && speaking) {
                IconCircleButton(
                    if (speaking) NineIcons.Stop else NineIcons.Speaker,
                    if (speaking) "Hentikan" else "Dengarkan",
                    { actions.onSpeak(message) },
                    size = 34.dp, iconSize = 15.dp,
                    tint = if (speaking) NineColors.PrimaryText else NineColors.FaintText,
                    tonal = speaking
                )
            }
            IconCircleButton(
                NineIcons.Copy, "Salin",
                onClick = {
                    clipboard.setText(AnnotatedString(message.content))
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                },
                size = 34.dp, iconSize = 15.dp, tint = NineColors.FaintText
            )
            if (isLast && !message.isError) {
                IconCircleButton(NineIcons.Refresh, "Buat ulang", { actions.onRegenerate(message.id, null) }, size = 34.dp, iconSize = 15.dp, tint = NineColors.FaintText)
            }
            if (!message.isError && isLast) FeedbackButtons(message, !busy, actions)
            IconCircleButton(NineIcons.More, "Lainnya", { menu = true }, size = 34.dp, iconSize = 15.dp, tint = NineColors.FaintText, enabled = !busy)
        }
    }
}

/** Tampilkan [target] bertahap: mengejar teks yang masuk dengan laju menyesuaikan antrean (halus, tidak tertinggal). */
@Composable
private fun rememberTypewriter(target: String): String {
    var shown by remember { mutableStateOf(if (target.length > 600) target else "") }
    LaunchedEffect(target) {
        if (!target.startsWith(shown)) shown = target.commonPrefixWith(shown)
        var frame = 0
        while (shown.length < target.length) {
            androidx.compose.runtime.withFrameNanos { }
            if (frame++ % 2 == 1) continue // ±30 fps sudah mulus; hemat render markdown
            val backlog = target.length - shown.length
            var n = (shown.length + maxOf(2, backlog / 8)).coerceAtMost(target.length)
            if (n < target.length && target[n - 1].isHighSurrogate()) n++
            shown = target.substring(0, n)
        }
    }
    return shown
}

/** Markdown setengah jadi tetap rapi saat mengalir: blok kode yang belum ditutup ditutup sementara. */
private fun closeOpenMarkdown(tail: String, cursor: String): String {
    val fences = Regex("```").findAll(tail).count()
    return if (fences % 2 == 1) "$tail\n```" else "$tail$cursor"
}

/** Isi tool yang sedang ditulis model (mis. file baru) tampil live, seperti Claude Code. */
@Composable
private fun LiveToolCard(t: LiveTool) {
    val label = when (t.name) {
        "write_files" -> "Menulis"
        "edit_file" -> "Mengedit"
        "shell" -> "Menyiapkan perintah"
        else -> t.name
    }
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            "✍️ $label" + (t.path?.let { " · $it" } ?: "") + (if (t.chars > 0) " · ${t.chars} karakter" else ""),
            style = MaterialTheme.typography.labelMedium, color = NineColors.SecondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        if (t.preview.isNotBlank()) {
            Text(
                t.preview.lines().takeLast(12).joinToString("\n") + "▍",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                color = NineColors.TertiaryText
            )
        }
    }
}

@Composable
private fun StreamingMessage(streaming: StreamingState) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // Status langkah cukup satu baris di kartu langkah (judul langkah + jumlahnya), tanpa baris dobel
        // dan tanpa denyut — tata letaknya sama dengan pesan final, jadi tidak melompat saat selesai.
        if (streaming.steps.isNotEmpty() || streaming.reasoning.isNotBlank()) {
            ReasoningCard(steps = streaming.steps, liveReasoning = streaming.reasoning, running = true)
        }
        streaming.liveTool?.let { LiveToolCard(it) }
        if (streaming.text.isNotEmpty()) {
            // Efek mengetik ala Claude: potongan yang datang ditampilkan dengan laju stabil, bukan melompat per blok.
            val shown = rememberTypewriter(streaming.text)
            // Kursor tetap (tidak berkedip): kedipan menambah/menghapus karakter → baris terakhir bisa melompat.
            val cursor = " ●"
            // Paragraf yang sudah selesai tidak di-parse ulang tiap kata baru; hanya ekornya.
            val (stable, tail) = remember(shown) { splitStable(shown) }
            if (stable.isNotEmpty()) MarkdownText(stable)
            MarkdownText(closeOpenMarkdown(tail, cursor))
        } else if (streaming.steps.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.ninedroid.app.ui.mascot.Mascot2D(com.ninedroid.app.ui.mascot.MascotMood.THINKING, Modifier.size(24.dp))
                Spacer(Modifier.width(10.dp))
                Text(
                    streaming.status ?: streaming.route?.let { "${it.providerName} · ${it.keyAlias}" } ?: "Memilih rute…",
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    color = NineColors.TertiaryText
                )
            }
        }
    }
}

// ---------------------------------------------------------------------
// Composer
// ---------------------------------------------------------------------

@Composable
private fun Composer(value: String, state: ChatUiState, actions: ChatActions) {
    val streaming = state.streaming.active
    val canSend = value.isNotBlank() || state.attachments.isNotEmpty()
    val tokens = state.contextTokens + TokenEstimator.estimate(value)
    Column(Modifier.fillMaxWidth()) {
        state.question?.let { QuestionCard(it, actions.onAnswer) }
        // Pilihan jawaban dari pertanyaan agent kini tampil di bawah jawaban (bersama saran lanjutan), tidak dobel di sini.
        SlashSuggestions(value, state.skills) { actions.onInputChange(it) }
        AnimatedVisibility(
            visible = state.attachments.isNotEmpty() || state.importingAttachment,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                var annotating by remember { mutableStateOf<Attachment?>(null) }
                state.attachments.forEach { a ->
                    AttachmentThumb(
                        a, 64.dp,
                        onClick = if (a.kind == AttachmentKind.IMAGE) ({ annotating = a }) else null,
                        onRemove = { actions.onRemoveAttachment(a.id) }
                    )
                }
                annotating?.let { a ->
                    AnnotateImageDialog(
                        path = a.path,
                        onDismiss = { annotating = null },
                        onSave = { bytes ->
                            actions.onAnnotated(a.id, bytes)
                            annotating = null
                        }
                    )
                }
                if (state.importingAttachment) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = NineColors.SecondaryText,
                        trackColor = Color.Transparent,
                        strokeWidth = 1.6.dp
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 8.dp)
                .background(NineColors.Surface, RoundedCornerShape(26.dp))
                .padding(start = 4.dp, end = 6.dp, top = 4.dp, bottom = 6.dp)
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)
            ) {
                if (value.isEmpty()) {
                    Text(
                        if (streaming) "Arahkan agent… (mis. fokus ke file X)" else "Tanyakan apa saja",
                        style = MaterialTheme.typography.bodyLarge, color = NineColors.FaintText
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = actions.onInputChange,
                    maxLines = 6,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = NineColors.PrimaryText),
                    cursorBrush = SolidColor(NineColors.PrimaryText),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            // Baris bawah (ala Claude): ＋ · chip mode · token  …  dikte/panggilan/kirim
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // Satu tombol ＋ untuk lampiran & mode berpikir (seperti Claude) agar kolom input tetap bersih.
                var plusMenu by remember { mutableStateOf(false) }
                Box {
                    IconCircleButton(NineIcons.Plus, "Tambah", { plusMenu = true }, enabled = !streaming, tint = NineColors.TertiaryText)
                    if (state.deepThink || state.planFirst) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 8.dp, end = 8.dp)
                                .size(7.dp)
                                .background(NineColors.PrimaryText, CircleShape)
                        )
                    }
                }
                if (plusMenu) {
                    Dialog(onDismissRequest = { plusMenu = false }) {
                        Column(
                            Modifier
                                .widthIn(max = 400.dp)
                                .background(NineColors.Elevated, Radius.Panel)
                                .padding(vertical = 14.dp)
                        ) {
                            MenuRow(NineIcons.Paperclip, "Lampirkan foto atau file") {
                                plusMenu = false
                                actions.onAttach()
                            }
                            val settingsRepo = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container.settingsRepository
                            val learn = settingsRepo.settings.collectAsState().value.learnMode
                            MenuRow(NineIcons.Sparkle, if (learn) "Mode belajar: aktif" else "Mode belajar (jelaskan langkahnya)") {
                                settingsRepo.update { it.copy(learnMode = !it.learnMode) }
                                plusMenu = false
                            }
                            MenuRow(NineIcons.Folder, "File proyek (VPS)") {
                                plusMenu = false
                                actions.onFiles()
                            }
                            MenuRow(NineIcons.Sliders, "Playground (alat interaktif)") {
                                plusMenu = false
                                actions.onPlayground()
                            }
                            MenuRow(NineIcons.History, "Jadwalkan pesan ini…") {
                                plusMenu = false
                                actions.onSchedule()
                            }
                            Text(
                                if (state.vpsActive) "Dikerjakan di VPS — tetap jalan walau aplikasi ditutup." else "Dikerjakan di HP ini.",
                                style = MaterialTheme.typography.bodySmall,
                                color = NineColors.TertiaryText,
                                modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp)
                            )
                        }
                    }
                }
                // Chip mode: ketuk untuk mengganti mode kerja dengan cepat.
                var modeMenu by remember { mutableStateOf(false) }
                val modeRepo = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container.settingsRepository
                val ms by modeRepo.settings.collectAsState()
                if (modeMenu) {
                    androidx.compose.material3.DropdownMenu(expanded = true, onDismissRequest = { modeMenu = false },
                        containerColor = NineColors.Elevated) {
                        @Composable
                        fun toggle(label: String, on: Boolean, hint: String, click: () -> Unit) =
                            androidx.compose.material3.DropdownMenuItem(
                                text = {
                                    Column {
                                        Text((if (on) "✓ " else "○ ") + label, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText)
                                        Text(hint, style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
                                    }
                                },
                                onClick = click
                            )
                        toggle("Kerjakan di VPS", ms.vpsMode, "Tetap jalan walau aplikasi ditutup") { modeRepo.update { it.copy(vpsMode = !it.vpsMode) } }
                        // Tiga mode kerja (preset) menggantikan banyak saklar terpisah.
                        fun setMode(m: String) {
                            modeRepo.update {
                                // Langsung & Cepat: izin hanya untuk tindakan berisiko (hapus, push/terbit). Hati-hati: tanya tiap perubahan.
                                val risky = if (it.approvalMode == "full") "full" else "auto"
                                when (m) {
                                    "fast" -> it.copy(workMode = m, fastPath = true, preferFast = true, planFirst = false, clarifyFirst = false,
                                        approvalMode = risky)
                                    "thorough" -> it.copy(workMode = m, fastPath = false, preferFast = false, planFirst = true, clarifyFirst = true,
                                        approvalMode = "ask")
                                    else -> it.copy(workMode = "direct", fastPath = true, preferFast = false, planFirst = false, clarifyFirst = false,
                                        approvalMode = risky)
                                }
                            }
                            if (state.deepThink != (m == "thorough")) actions.onToggleThink()
                            modeMenu = false
                        }
                        toggle("Langsung", ms.workMode == "direct" || ms.workMode == "auto", "Ala Hermes: langsung kerja, cek kode bila perlu — disarankan") { setMode("direct") }
                        toggle("Cepat", ms.workMode == "fast", "Model tercepat, tanpa verifikasi") { setMode("fast") }
                        toggle("Hati-hati", ms.workMode == "thorough", "Tanya dulu, rencana, verifikasi penuh, izin tiap perubahan") { setMode("thorough") }
                        state.routerGroupName?.let {
                            Text("Grup model: $it", style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                    }
                }
                Row(
                    Modifier.clip(RoundedCornerShape(50)).clickable { modeMenu = true }.padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Titik kecil: hijau = dikerjakan di VPS, abu = di HP.
                    Box(
                        Modifier
                            .size(6.dp)
                            .background(
                                when {
                                    !state.vpsActive -> NineColors.FaintText
                                    state.vpsHealth == com.ninedroid.app.domain.runner.RunnerApi.Health.DOWN -> NineColors.StatusError
                                    state.vpsHealth == com.ninedroid.app.domain.runner.RunnerApi.Health.OK -> NineColors.StatusActive
                                    else -> NineColors.StatusCooldown
                                },
                                CircleShape
                            )
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        (if (state.planFirst) "Rencana dulu · " else "") + (if (!state.vpsActive) "HP" else when (state.vpsHealth) {
                            com.ninedroid.app.domain.runner.RunnerApi.Health.DOWN -> "VPS putus — dikerjakan di HP"
                            com.ninedroid.app.domain.runner.RunnerApi.Health.OK -> "VPS"
                            else -> "VPS"
                        }) + when (ms.workMode) { "fast" -> " · Cepat"; "thorough" -> " · Hati-hati"; else -> "" },
                        style = MaterialTheme.typography.labelSmall,
                        color = NineColors.FaintText
                    )
                    Text(" ▾", style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
                }
                // Jumlah token baru ditampilkan saat mulai besar (mendekati peringkasan), agar baris ini tidak sesak.
                Spacer(Modifier.weight(1f))
                if (tokens > 4_000) Text("~${TokenEstimator.format(tokens)} token" + if (tokens > ConversationSummarizer.THRESHOLD_TOKENS) " · diringkas" else "",
                    style = MaterialTheme.typography.labelSmall.tabular(), color = NineColors.FaintText, modifier = Modifier.padding(end = 6.dp))
                AnimatedContent(
                    targetState = when {
                        streaming && value.isNotBlank() -> 3
                        streaming -> 2
                        canSend -> 1
                        else -> 0
                    },
                    transitionSpec = { (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut()) },
                    label = "composerAction"
                ) { mode ->
                    when (mode) {
                        // Saat agent bekerja: ketik petunjuk lalu "Arahkan" — pekerjaan tidak dihentikan.
                        3 -> IconCircleButton(NineIcons.Sparkle, "Arahkan agent", actions.onSteer, filled = true)
                        2 -> IconCircleButton(NineIcons.Stop, "Hentikan", actions.onStop, tonal = true, tint = NineColors.PrimaryText)
                        1 -> {
                            val haptics = LocalHapticFeedback.current
                            IconCircleButton(NineIcons.Send, "Kirim", {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                actions.onSend()
                            }, filled = true)
                        }
                        else -> Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            IconCircleButton(NineIcons.Phone, "Panggilan suara", actions.onVoiceMode, tonal = true, tint = NineColors.SecondaryText)
                            IconCircleButton(NineIcons.Mic, "Dikte", actions.onVoice, tint = NineColors.SecondaryText)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------

@Composable
private fun ChatPreviewHost(state: ChatUiState, input: String = "") {
    NineDroidTheme { ChatScreen(state = state, input = input, actions = ChatActions()) }
}

@Preview(name = "Chat · Conversation", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun ChatConversationPreview() = ChatPreviewHost(PreviewData.chatState.copy(contextTokens = 3400))

@Preview(name = "Chat · Streaming", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun ChatStreamingPreview() = ChatPreviewHost(PreviewData.chatStreamingState)

@Preview(name = "Chat · Empty", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun ChatEmptyPreview() = ChatPreviewHost(PreviewData.chatEmptyState, input = "Hitung 2^16")

@Preview(name = "Chat · No keys", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun ChatNoKeysPreview() = ChatPreviewHost(PreviewData.chatEmptyState.copy(hasKeys = false))

@Preview(name = "Chat · Approval", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun ChatApprovalPreview() = ChatPreviewHost(
    PreviewData.chatStreamingState.copy(
        approval = PendingApproval(
            ApprovalRequest("http_request", "POST https://api.example.com/orders", "{\n  \"method\": \"POST\"\n}")
        )
    )
)


@Composable
private fun FolderChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = if (selected) NineColors.InverseText else NineColors.SecondaryText,
        maxLines = 1,
        modifier = Modifier
            .background(if (selected) NineColors.InverseGround else NineColors.Surface, Radius.Pill)
            .pressable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp)
    )
}

/** Atur folder proyek: nama, ikon, instruksi, dan dokumen yang selalu dipakai agent di folder ini. */
@Composable
private fun FolderEditor(
    initial: com.ninedroid.app.data.repository.FolderStore.Folder,
    onDismiss: () -> Unit,
    onSaved: (com.ninedroid.app.data.repository.FolderStore.Folder) -> Unit,
    onDeleted: () -> Unit
) {
    val store = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container.folderStore
    var name by remember { mutableStateOf(initial.name) }
    var emoji by remember { mutableStateOf(initial.emoji) }
    var instr by remember { mutableStateOf(initial.instructions) }
    val isNew = initial.id.isBlank()
    Sheet(
        title = if (isNew) "Folder baru" else initial.name,
        subtitle = "Instruksi & dokumen folder otomatis dipakai agent di semua chat dalam folder ini.",
        onDismiss = onDismiss,
        footer = {
            com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton("Simpan", enabled = name.isNotBlank(), onClick = {
                    onSaved(store.upsert(initial.copy(name = name.trim(), emoji = emoji.ifBlank { "📁" }.take(4), instructions = instr.trim())))
                })
                if (!isNew) GhostButton("Hapus folder", icon = NineIcons.Trash, color = NineColors.TertiaryText, onClick = {
                    store.delete(initial.id)
                    onDeleted()
                })
            }
        }
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SoftTextField(value = emoji, onValueChange = { emoji = it }, label = "Ikon", modifier = Modifier.width(84.dp))
            SoftTextField(value = name, onValueChange = { name = it }, label = "Nama folder", placeholder = "mis. Toko Online", modifier = Modifier.weight(1f))
        }
        SoftTextField(
            value = instr, onValueChange = { instr = it }, label = "Instruksi folder",
            placeholder = "mis. Repo: user/toko. Pakai gaya /web-minimal. Bahasa santai.", singleLine = false, minLines = 4, maxLines = 14
        )
        if (!isNew) {
            Text("Dokumen folder", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
            com.ninedroid.app.ui.screens.agents.KnowledgeSection(com.ninedroid.app.data.repository.FolderStore.knowledgeId(initial.id))
        } else {
            Text("Simpan dulu, lalu buka Atur untuk menambah dokumen.", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
        }
    }
}


/** Pilih waktu kirim pesan terjadwal. */
@Composable
private fun ScheduleDialog(onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    fun at(hour: Int, plusDays: Int): Long = java.util.Calendar.getInstance().apply {
        add(java.util.Calendar.DAY_OF_YEAR, plusDays)
        set(java.util.Calendar.HOUR_OF_DAY, hour); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0)
    }.timeInMillis.let { if (it < System.currentTimeMillis()) it + 86_400_000L else it }
    val now = System.currentTimeMillis()
    val options = listOf(
        "30 menit lagi" to now + 30 * 60_000L,
        "1 jam lagi" to now + 60 * 60_000L,
        "3 jam lagi" to now + 3 * 60 * 60_000L,
        "Nanti malam 21.00" to at(21, 0),
        "Dini hari 02.00 (VPS sepi)" to at(2, 1).let { if (it - now > 86_400_000L) it - 86_400_000L else it },
        "Besok pagi 07.00" to at(7, 1)
    )
    Dialog(onDismissRequest = onDismiss) {
        Column(Modifier.widthIn(max = 400.dp).background(NineColors.Elevated, Radius.Panel).padding(vertical = 14.dp)) {
            Text("Jadwalkan pesan", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText,
                modifier = Modifier.padding(horizontal = 22.dp, vertical = 6.dp))
            Text("Isi kolom chat dikirim ke agent VPS pada waktu yang dipilih.", style = MaterialTheme.typography.bodySmall,
                color = NineColors.TertiaryText, modifier = Modifier.padding(horizontal = 22.dp, vertical = 4.dp))
            options.forEach { (label, t) -> MenuRow(NineIcons.History, label) { onPick(t) } }
        }
    }
}

/** Statistik satu chat: token, biaya, dan token yang dihemat oleh cache prompt. */
@Composable
private fun ChatStatsDialog(session: ChatSessionEntity, onDismiss: () -> Unit) {
    val c = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container
    val msgs by androidx.compose.runtime.produceState<List<MessageEntity>?>(null, session.id) { value = c.chatRepository.getMessages(session.id) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 400.dp).background(NineColors.Elevated, Radius.Panel).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Statistik chat", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
            val m = msgs
            if (m == null) {
                Text("Menghitung…", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
            } else {
                val prompt = m.sumOf { it.promptTokens.toLong() }
                val completion = m.sumOf { it.completionTokens.toLong() }
                val cost = m.sumOf { it.costMicros }
                val cached = com.ninedroid.app.data.repository.UsageStats.cached(session.id)
                val answers = m.count { it.role == com.ninedroid.app.data.model.MessageRole.ASSISTANT && !it.isError }
                @Composable fun row(k: String, v: String) {
                    Row(Modifier.fillMaxWidth()) {
                        Text(k, style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText, modifier = Modifier.weight(1f))
                        Text(v, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText)
                    }
                }
                row("Pesan", "${m.size} (${answers} jawaban)")
                row("Token masuk", formatTokens(prompt))
                row("Token keluar", formatTokens(completion))
                if (cost > 0) row("Perkiraan biaya", PricingCatalog.formatUsd(cost))
                row("Dibaca dari cache", if (cached > 0) "${formatTokens(cached)} token" else "—")
                if (cached > 0 && prompt > 0) {
                    val pct = (cached * 100 / (prompt + cached).coerceAtLeast(1)).coerceIn(0, 100)
                    Text(
                        "±$pct% prompt dibaca dari cache penyedia — lebih murah & lebih cepat.",
                        style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
                    )
                }
                Text(
                    "Cache tercatat untuk jawaban yang dikerjakan di HP. Di VPS, runner juga memakai cache prompt dan hanya memuat tool yang dibutuhkan.",
                    style = MaterialTheme.typography.bodySmall, color = NineColors.FaintText
                )
            }
            GhostButton("Tutup", onClick = onDismiss, color = NineColors.SecondaryText)
        }
    }
}

/** Titik berdenyut: tugas sedang dikerjakan (oranye bila menunggu izin/jawabanmu). */
@Composable
private fun RunDot(waiting: Boolean) {
    val a by androidx.compose.animation.core.rememberInfiniteTransition(label = "run").animateFloat(
        initialValue = 0.35f, targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(800), androidx.compose.animation.core.RepeatMode.Reverse
        ), label = "runDot"
    )
    Box(
        Modifier.size(8.dp).graphicsLayer { alpha = a }
            .background(if (waiting) Color(0xFFF5A524) else Color(0xFF3DD68C), CircleShape)
    )
}

@Composable
private fun RunningRow(r: ActiveRun, title: String, onOpen: () -> Unit, onStop: () -> Unit) {
    val elapsed by androidx.compose.runtime.produceState(System.currentTimeMillis() - r.startedAt, r.startedAt) {
        while (true) { value = System.currentTimeMillis() - r.startedAt; kotlinx.coroutines.delay(1_000) }
    }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        RunDot(waiting = r.waiting)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                r.status + (if (r.steps > 0) " · langkah ${r.steps}" else "") + " · " +
                    com.ninedroid.app.ui.components.formatDuration(elapsed) + (if (r.remote) " · VPS" else ""),
                style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        IconCircleButton(NineIcons.Stop, "Hentikan", onStop, size = 34.dp, iconSize = 14.dp, tint = NineColors.SecondaryText)
    }
}

/** Panel "Sedang berjalan": semua tugas aktif + chat yang punya jawaban baru. */
@Composable
private fun RunningPanel(state: ChatUiState, actions: ChatActions, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 420.dp).background(NineColors.Elevated, Radius.Panel).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("Sedang berjalan", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
            val runs = state.activeRuns.values.sortedBy { it.startedAt }
            if (runs.isEmpty()) Text("Tidak ada tugas yang berjalan.", style = MaterialTheme.typography.bodySmall,
                color = NineColors.TertiaryText, modifier = Modifier.padding(horizontal = 20.dp))
            runs.forEach { r ->
                RunningRow(r, state.sessions.firstOrNull { it.id == r.sessionId }?.title ?: "Chat baru",
                    onOpen = { actions.onOpenSession(r.sessionId); onDismiss() }, onStop = { actions.onStopSession(r.sessionId) })
            }
            val fresh = state.sessions.filter { it.id in state.unseen }
            if (fresh.isNotEmpty()) {
                Text("Jawaban baru", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText,
                    modifier = Modifier.padding(start = 20.dp, top = 10.dp, bottom = 2.dp))
                fresh.forEach { f ->
                    MenuRow(NineIcons.Chat, f.title) { actions.onOpenSession(f.id); onDismiss() }
                }
            }
        }
    }
}

/** Pengaturan cepat dari chat (tahan nama agent): gaya & bahasa jawaban, model agent, berpikir dalam, rencana dulu. */
@Composable
private fun QuickChatSettings(state: ChatUiState, actions: ChatActions, onDismiss: () -> Unit) {
    val c = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container
    val settings by c.settingsRepository.settings.collectAsState()
    val scope = rememberCoroutineScope()
    val agent = state.selectedAgent
    Sheet(title = "Pengaturan cepat", subtitle = "Berlaku langsung untuk chat berikutnya. Semua ada juga di Pengaturan.", onDismiss = onDismiss) {
        Text("Cara berpikir", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
        com.ninedroid.app.ui.components.SwitchRow("Berpikir dalam", "Lebih teliti untuk soal sulit, sedikit lebih lambat", state.deepThink, { actions.onToggleThink() })
        com.ninedroid.app.ui.components.SwitchRow("Rencana dulu", "Agent menulis rencana dan menunggu persetujuanmu", state.planFirst, { actions.onTogglePlan() })
        if (agent != null && state.routerGroups.size > 1) {
            Text("Model untuk ${agent.name}", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText,
                modifier = Modifier.padding(top = 10.dp))
            state.routerGroups.forEach { (id, name) ->
                com.ninedroid.app.ui.components.ChoiceRow(name, agent.routerGroupId == id, {
                    scope.launch { c.agentRepository.save(agent.copy(routerGroupId = id)) }
                })
            }
        }
        Text("Gaya jawaban", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText, modifier = Modifier.padding(top = 10.dp))
        listOf("default" to "Standar", "ringkas" to "Ringkas", "penjelasan" to "Penjelasan", "formal" to "Formal", "santai" to "Santai").forEach { (k, label) ->
            com.ninedroid.app.ui.components.ChoiceRow(label, settings.responseStyle == k, { c.settingsRepository.update { it.copy(responseStyle = k) } })
        }
        Text("Bahasa jawaban", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText, modifier = Modifier.padding(top = 10.dp))
        com.ninedroid.app.ui.screens.settings.AutoSetup.LANGUAGES.forEach { (k, v) ->
            com.ninedroid.app.ui.components.ChoiceRow(v.first, settings.replyLanguage == k, { c.settingsRepository.update { it.copy(replyLanguage = k) } })
        }
    }
}
