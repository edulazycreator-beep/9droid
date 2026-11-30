package com.ninedroid.app.ui.screens.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.ChatSessionEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.domain.agent.AgentSteps
import com.ninedroid.app.ui.components.AmbientGlowBox
import com.ninedroid.app.ui.components.ChoiceRow
import com.ninedroid.app.ui.components.IconCircleButton
import com.ninedroid.app.ui.components.ListRow
import com.ninedroid.app.ui.components.MarkdownText
import com.ninedroid.app.ui.components.MetaLine
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.ReasoningCard
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftSnackbarHost
import com.ninedroid.app.ui.components.StatusDot
import com.ninedroid.app.ui.components.formatTokens
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.ui.screens.PreviewData
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius
import com.ninedroid.app.ui.theme.tabular
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ChatRoute(viewModel: ChatViewModel, onOpenKeys: () -> Unit) {
    val state by viewModel.state.collectAsState()
    var input by rememberSaveable { mutableStateOf("") }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(it)
            viewModel.dismissError()
        }
    }
    ChatScreen(
        state = state,
        input = input,
        onInputChange = { input = it },
        onSend = {
            viewModel.send(input)
            input = ""
        },
        onStop = viewModel::stop,
        onRetry = viewModel::retryLast,
        onDeleteMessage = viewModel::deleteMessage,
        onNewChat = viewModel::newChat,
        onOpenSession = viewModel::openSession,
        onDeleteSession = viewModel::deleteSession,
        onSelectAgent = viewModel::selectAgent,
        onOpenKeys = onOpenKeys,
        snackbar = snackbar
    )
}

@Composable
fun ChatScreen(
    state: ChatUiState,
    input: String,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onRetry: () -> Unit,
    onDeleteMessage: (String) -> Unit,
    onNewChat: () -> Unit,
    onOpenSession: (String) -> Unit,
    onDeleteSession: (String) -> Unit,
    onSelectAgent: (String) -> Unit,
    onOpenKeys: () -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() }
) {
    var showHistory by remember { mutableStateOf(false) }
    var showAgents by remember { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .imePadding()
        ) {
            ChatTopBar(
                agent = state.selectedAgent,
                groupName = state.routerGroupName,
                canSwitch = state.agents.size > 1,
                onHistory = { showHistory = true },
                onAgent = { showAgents = true },
                onNewChat = onNewChat
            )
            Box(Modifier.weight(1f)) {
                MessageList(
                    state = state,
                    onRetry = onRetry,
                    onDelete = onDeleteMessage,
                    onOpenKeys = onOpenKeys,
                    onSuggestion = onInputChange
                )
            }
            Composer(
                value = input,
                onValueChange = onInputChange,
                streaming = state.streaming.active,
                onSend = onSend,
                onStop = onStop
            )
        }
        SoftSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 76.dp))
    }

    if (showHistory) {
        HistorySheet(
            sessions = state.sessions,
            agents = state.agents,
            currentId = state.currentSession?.id,
            onDismiss = { showHistory = false },
            onNewChat = {
                onNewChat()
                showHistory = false
            },
            onOpen = {
                onOpenSession(it)
                showHistory = false
            },
            onDelete = onDeleteSession
        )
    }
    if (showAgents) {
        AgentPicker(
            agents = state.agents,
            selectedId = state.selectedAgent?.id,
            onSelect = {
                onSelectAgent(it)
                showAgents = false
            },
            onDismiss = { showAgents = false }
        )
    }
}

@Composable
private fun ChatTopBar(
    agent: AgentProfileEntity?,
    groupName: String?,
    canSwitch: Boolean,
    onHistory: () -> Unit,
    onAgent: () -> Unit,
    onNewChat: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconCircleButton(NineIcons.History, "Riwayat", onHistory)
        Column(
            Modifier
                .weight(1f)
                .pressable(enabled = canSwitch, scaleTo = 0.96f, onClick = onAgent)
                .padding(vertical = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    agent?.let { "${it.emoji} ${it.name}" } ?: "9droid",
                    style = MaterialTheme.typography.titleSmall,
                    color = NineColors.PrimaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (canSwitch) {
                    Spacer(Modifier.width(4.dp))
                    Icon(NineIcons.ChevronDown, null, tint = NineColors.TertiaryText, modifier = Modifier.size(14.dp))
                }
            }
            Text(
                groupName ?: "Semua key aktif",
                style = MaterialTheme.typography.labelSmall,
                color = NineColors.TertiaryText,
                maxLines = 1
            )
        }
        IconCircleButton(NineIcons.Plus, "Chat baru", onNewChat)
    }
}

@Composable
private fun HistorySheet(
    sessions: List<ChatSessionEntity>,
    agents: List<AgentProfileEntity>,
    currentId: String?,
    onDismiss: () -> Unit,
    onNewChat: () -> Unit,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit
) {
    val fmt = remember { SimpleDateFormat("d MMM, HH.mm", Locale("id", "ID")) }
    Sheet(
        title = "Riwayat",
        subtitle = if (sessions.isEmpty()) "Belum ada percakapan" else "${sessions.size} percakapan",
        onDismiss = onDismiss,
        footer = { PrimaryButton("Chat baru", onClick = onNewChat, icon = NineIcons.Plus, modifier = Modifier.fillMaxWidth()) }
    ) {
        Column(Modifier.padding(horizontal = 0.dp)) {
            sessions.forEach { s ->
                val agent = agents.firstOrNull { it.id == s.agentProfileId }
                val selected = s.id == currentId
                Box(
                    Modifier
                        .fillMaxWidth()
                        .background(if (selected) NineColors.Surface else Color.Transparent, Radius.Field)
                ) {
                    ListRow(
                        title = s.title,
                        subtitle = "${agent?.name ?: "Agent"} · ${fmt.format(Date(s.updatedAt))}",
                        leading = {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .background(NineColors.Elevated, Radius.Pill),
                                contentAlignment = Alignment.Center
                            ) { Text(agent?.emoji ?: "💬") }
                        },
                        trailing = {
                            IconCircleButton(NineIcons.Trash, "Hapus", { onDelete(s.id) }, size = 36.dp, iconSize = 16.dp, tint = NineColors.FaintText)
                        },
                        onClick = { onOpen(s.id) },
                        horizontalPadding = 12.dp
                    )
                }
            }
        }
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
            Text(
                "Pilih agent",
                style = MaterialTheme.typography.titleLarge,
                color = NineColors.PrimaryText,
                modifier = Modifier.padding(start = 12.dp, bottom = 10.dp)
            )
            Column(
                Modifier
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                agents.forEach { a ->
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
private fun MessageList(
    state: ChatUiState,
    onRetry: () -> Unit,
    onDelete: (String) -> Unit,
    onOpenKeys: () -> Unit,
    onSuggestion: (String) -> Unit
) {
    val listState = rememberLazyListState()
    val streaming = state.streaming
    val itemCount = state.messages.size + if (streaming.active) 1 else 0

    LaunchedEffect(itemCount, streaming.text.length / 80, streaming.steps.size) {
        if (itemCount > 0) listState.animateScrollToItem(itemCount - 1, scrollOffset = Int.MAX_VALUE / 2)
    }

    if (itemCount == 0) {
        EmptyChat(state, onOpenKeys, onSuggestion)
        return
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = NineSpacing.ScreenH, end = NineSpacing.ScreenH, top = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        items(state.messages, key = { it.id }) { msg ->
            Box(Modifier.animateItem()) {
                when (msg.role) {
                    MessageRole.USER -> UserBubble(msg)
                    else -> AssistantMessage(
                        message = msg,
                        showMeta = state.showRouteBadge,
                        isLast = msg.id == state.messages.lastOrNull()?.id && !streaming.active,
                        onRetry = onRetry,
                        onDelete = { onDelete(msg.id) }
                    )
                }
            }
        }
        if (streaming.active) {
            item(key = "streaming") {
                Box(Modifier.animateItem()) { StreamingMessage(streaming) }
            }
        }
    }
}

@Composable
private fun EmptyChat(state: ChatUiState, onOpenKeys: () -> Unit, onSuggestion: (String) -> Unit) {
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
                Modifier.padding(horizontal = NineSpacing.ScreenHWide, vertical = 56.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Halo.", style = MaterialTheme.typography.displayMedium, color = NineColors.PrimaryText)
                Text(
                    if (state.hasKeys) "Apa yang ingin dikerjakan?" else "Satu langkah lagi.",
                    style = MaterialTheme.typography.displaySmall,
                    color = NineColors.TertiaryText
                )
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
                PrimaryButton("Tambah API key", onClick = onOpenKeys, icon = NineIcons.Key, modifier = Modifier.fillMaxWidth())
            } else {
                listOf(
                    "Hitung (1.5^10 + sqrt(2)) / 3",
                    "Ringkas https://example.com dalam 3 poin",
                    "Ingat: rilis v1.0 hari Jumat"
                ).forEach { s ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .background(NineColors.Surface, Radius.Field)
                            .pressable(scaleTo = 0.98f) { onSuggestion(s) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(s, style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText, modifier = Modifier.weight(1f))
                        Icon(NineIcons.Send, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun UserBubble(message: MessageEntity) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Box(
            Modifier
                .widthIn(max = 300.dp)
                .background(
                    NineColors.Elevated,
                    RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp, bottomStart = 22.dp, bottomEnd = 6.dp)
                )
                .padding(horizontal = 16.dp, vertical = 11.dp)
        ) {
            SelectionContainer {
                Text(message.content, style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
            }
        }
    }
}

@Composable
private fun AssistantMessage(
    message: MessageEntity,
    showMeta: Boolean,
    isLast: Boolean,
    onRetry: () -> Unit,
    onDelete: () -> Unit
) {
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
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(KeyStatus.ERROR)
                    Spacer(Modifier.width(10.dp))
                    Text("Tidak ada rute yang berhasil", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
                }
                SelectionContainer {
                    Text(message.content, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                }
                if (isLast) SecondaryButton("Coba lagi", onClick = onRetry, icon = NineIcons.Refresh)
            }
        } else {
            SelectionContainer { MarkdownText(message.content) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showMeta && (message.providerName != null || message.keyAlias != null)) {
                MetaLine(
                    text = buildString {
                        append(listOfNotNull(message.providerName, message.keyAlias).joinToString(" · "))
                        val tokens = message.promptTokens + message.completionTokens
                        if (tokens > 0) append(" · ").append(formatTokens(tokens.toLong())).append(" tok")
                    },
                    icon = NineIcons.Router,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Spacer(Modifier.weight(1f))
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
                IconCircleButton(NineIcons.Refresh, "Ulangi", onRetry, size = 34.dp, iconSize = 15.dp, tint = NineColors.FaintText)
            }
            IconCircleButton(NineIcons.Trash, "Hapus", onDelete, size = 34.dp, iconSize = 15.dp, tint = NineColors.FaintText)
        }
    }
}

@Composable
private fun StreamingMessage(streaming: StreamingState) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (streaming.steps.isNotEmpty() || streaming.reasoning.isNotBlank()) {
            ReasoningCard(steps = streaming.steps, liveReasoning = streaming.reasoning, running = true)
        }
        if (streaming.text.isNotEmpty()) {
            MarkdownText(streaming.text + " ●")
        } else if (streaming.steps.isEmpty()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    color = NineColors.SecondaryText,
                    trackColor = Color.Transparent,
                    strokeWidth = 1.5.dp
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    streaming.route?.let { "${it.providerName} · ${it.keyAlias}" } ?: "Memilih rute…",
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    color = NineColors.TertiaryText
                )
            }
        }
    }
}

@Composable
private fun Composer(
    value: String,
    onValueChange: (String) -> Unit,
    streaming: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 14.dp, end = 14.dp, top = 6.dp, bottom = 10.dp)
            .background(NineColors.Surface, RoundedCornerShape(26.dp))
            .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        Box(
            Modifier
                .weight(1f)
                .heightIn(min = 44.dp)
                .padding(vertical = 11.dp)
        ) {
            if (value.isEmpty()) {
                Text("Tanyakan apa saja", style = MaterialTheme.typography.bodyLarge, color = NineColors.FaintText)
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                maxLines = 6,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = NineColors.PrimaryText),
                cursorBrush = SolidColor(NineColors.PrimaryText),
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.width(8.dp))
        AnimatedContent(
            targetState = streaming,
            transitionSpec = { (scaleIn() + fadeIn()) togetherWith (scaleOut() + fadeOut()) },
            label = "sendStop"
        ) { isStreaming ->
            if (isStreaming) {
                IconCircleButton(NineIcons.Stop, "Hentikan", onStop, tonal = true, tint = NineColors.PrimaryText)
            } else {
                IconCircleButton(NineIcons.Send, "Kirim", onSend, filled = true, enabled = value.isNotBlank())
            }
        }
    }
}

// ---------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------

@Composable
private fun ChatPreviewHost(state: ChatUiState, input: String = "") {
    NineDroidTheme {
        ChatScreen(
            state = state, input = input, onInputChange = {}, onSend = {}, onStop = {}, onRetry = {},
            onDeleteMessage = {}, onNewChat = {}, onOpenSession = {}, onDeleteSession = {},
            onSelectAgent = {}, onOpenKeys = {}
        )
    }
}

@Preview(name = "Chat · Conversation", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun ChatConversationPreview() = ChatPreviewHost(PreviewData.chatState)

@Preview(name = "Chat · Streaming", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun ChatStreamingPreview() = ChatPreviewHost(PreviewData.chatStreamingState)

@Preview(name = "Chat · Empty", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun ChatEmptyPreview() = ChatPreviewHost(PreviewData.chatEmptyState, input = "Hitung 2^16")

@Preview(name = "Chat · No keys", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun ChatNoKeysPreview() = ChatPreviewHost(PreviewData.chatEmptyState.copy(hasKeys = false))
