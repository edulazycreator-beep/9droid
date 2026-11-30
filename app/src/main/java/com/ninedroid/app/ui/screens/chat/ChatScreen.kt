package com.ninedroid.app.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.semantics.Role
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
import com.ninedroid.app.ui.components.Hairline
import com.ninedroid.app.ui.components.InverseBannerButton
import com.ninedroid.app.ui.components.MarkdownText
import com.ninedroid.app.ui.components.MetaLine
import com.ninedroid.app.ui.components.ReasoningCard
import com.ninedroid.app.ui.components.ScreenTopBar
import com.ninedroid.app.ui.components.SectionLabel
import com.ninedroid.app.ui.components.SharpCard
import com.ninedroid.app.ui.components.SharpSnackbarHost
import com.ninedroid.app.ui.components.SquareButton
import com.ninedroid.app.ui.components.SquareChoiceRow
import com.ninedroid.app.ui.components.SquareIconButton
import com.ninedroid.app.ui.components.SquareTextButton
import com.ninedroid.app.ui.components.StatusDot
import com.ninedroid.app.ui.components.formatTokens
import com.ninedroid.app.ui.screens.PreviewData
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.SharpShape
import com.ninedroid.app.ui.theme.tabular
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Route: menghubungkan [ChatViewModel] ke [ChatScreen] stateless. */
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
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var agentPicker by remember { mutableStateOf(false) }

    ModalNavigationDrawer(
        drawerState = drawerState,
        scrimColor = Color(0xB3000000),
        drawerContent = {
            HistoryDrawer(
                sessions = state.sessions,
                agents = state.agents,
                currentId = state.currentSession?.id,
                onNewChat = {
                    onNewChat()
                    scope.launch { drawerState.close() }
                },
                onOpen = {
                    onOpenSession(it)
                    scope.launch { drawerState.close() }
                },
                onDelete = onDeleteSession
            )
        }
    ) {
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
                val agent = state.selectedAgent
                ScreenTopBar(
                    title = agent?.let { "${it.emoji}  ${it.name}" } ?: "9droid",
                    subtitle = "ROUTER · ${(state.routerGroupName ?: "Semua key aktif").uppercase()}",
                    navigation = {
                        SquareIconButton(
                            icon = NineIcons.Menu,
                            contentDescription = "Riwayat chat",
                            onClick = { scope.launch { drawerState.open() } }
                        )
                    },
                    actions = {
                        SquareIconButton(
                            icon = NineIcons.ChevronDown,
                            contentDescription = "Ganti agent",
                            onClick = { agentPicker = true },
                            enabled = state.agents.isNotEmpty()
                        )
                        SquareIconButton(icon = NineIcons.Plus, contentDescription = "Chat baru", onClick = onNewChat)
                    }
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
                ChatInputBar(
                    value = input,
                    onValueChange = onInputChange,
                    streaming = state.streaming.active,
                    onSend = onSend,
                    onStop = onStop
                )
            }
            SharpSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp))
        }
    }

    if (agentPicker) {
        AgentPickerDialog(
            agents = state.agents,
            selectedId = state.selectedAgent?.id,
            onSelect = {
                onSelectAgent(it)
                agentPicker = false
            },
            onDismiss = { agentPicker = false }
        )
    }
}

@Composable
private fun HistoryDrawer(
    sessions: List<ChatSessionEntity>,
    agents: List<AgentProfileEntity>,
    currentId: String?,
    onNewChat: () -> Unit,
    onOpen: (String) -> Unit,
    onDelete: (String) -> Unit
) {
    val fmt = remember { SimpleDateFormat("dd MMM · HH:mm", Locale("id", "ID")) }
    ModalDrawerSheet(
        modifier = Modifier.widthIn(max = 330.dp),
        drawerShape = SharpShape,
        drawerContainerColor = NineColors.Surface,
        drawerContentColor = NineColors.PrimaryText,
        drawerTonalElevation = 0.dp
    ) {
        Column(
            Modifier
                .fillMaxHeight()
                .statusBarsPadding()
        ) {
            Column(
                Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("Riwayat", style = MaterialTheme.typography.headlineSmall, color = NineColors.PrimaryText)
                SquareButton(text = "Chat baru", onClick = onNewChat, icon = NineIcons.Plus, modifier = Modifier.fillMaxWidth())
            }
            Hairline()
            if (sessions.isEmpty()) {
                Text(
                    "Belum ada percakapan.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = NineColors.MutedText,
                    modifier = Modifier.padding(NineSpacing.ScreenH)
                )
            }
            LazyColumn {
                items(sessions, key = { it.id }) { s ->
                    val selected = s.id == currentId
                    val agent = agents.firstOrNull { it.id == s.agentProfileId }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (selected) NineColors.PageGround else Color.Transparent)
                            .clickable { onOpen(s.id) }
                            .padding(start = NineSpacing.ScreenH, end = 6.dp, top = 12.dp, bottom = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .width(2.dp)
                                .heightIn(min = 34.dp)
                                .background(if (selected) NineColors.PrimaryText else Color.Transparent)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                s.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = NineColors.PrimaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                "${agent?.name ?: "Agent"} · ${fmt.format(Date(s.updatedAt))}",
                                style = MaterialTheme.typography.labelSmall.tabular(),
                                color = NineColors.MutedText,
                                maxLines = 1
                            )
                        }
                        SquareIconButton(
                            icon = NineIcons.Trash,
                            contentDescription = "Hapus chat",
                            onClick = { onDelete(s.id) },
                            iconSize = 16.dp,
                            tint = NineColors.MutedText
                        )
                    }
                    Hairline()
                }
            }
        }
    }
}

@Composable
private fun AgentPickerDialog(
    agents: List<AgentProfileEntity>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .background(NineColors.Surface, SharpShape)
                .border(1.dp, NineColors.Hairline, SharpShape)
                .padding(NineSpacing.ScreenH),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Pilih agent", style = MaterialTheme.typography.titleLarge, color = NineColors.PrimaryText)
            Spacer(Modifier.size(4.dp))
            Column(
                Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                agents.forEach { a ->
                    SquareChoiceRow(
                        title = "${a.emoji}  ${a.name}",
                        subtitle = "${a.toolList().size} tool · maks ${a.maxIterations} iterasi",
                        selected = a.id == selectedId,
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
        ChatEmptyState(state, onOpenKeys, onSuggestion)
        return
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = NineSpacing.ScreenH, vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp)
    ) {
        items(state.messages, key = { it.id }) { msg ->
            when (msg.role) {
                MessageRole.USER -> UserBubble(msg)
                else -> AssistantBlock(
                    message = msg,
                    agentName = state.selectedAgent?.name ?: "Agent",
                    showMeta = state.showRouteBadge,
                    isLast = msg.id == state.messages.lastOrNull()?.id && !streaming.active,
                    onRetry = onRetry,
                    onDelete = { onDelete(msg.id) }
                )
            }
        }
        if (streaming.active) {
            item(key = "streaming") { StreamingBlock(streaming, state.selectedAgent?.name ?: "Agent") }
        }
    }
}

@Composable
private fun ChatEmptyState(state: ChatUiState, onOpenKeys: () -> Unit, onSuggestion: (String) -> Unit) {
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(Modifier.size(24.dp))
        AmbientGlowBox(
            modifier = Modifier.fillMaxWidth(),
            intensity = 0.16f,
            spread = 0.8f,
            bias = Offset(0.25f, 0.5f)
        ) {
            Column(
                Modifier.padding(horizontal = NineSpacing.ScreenHWide, vertical = 48.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text("SIAP", style = MaterialTheme.typography.labelSmall, color = NineColors.MutedText)
                Text(
                    "Apa yang harus\n${state.selectedAgent?.name ?: "agent"} kerjakan?",
                    style = MaterialTheme.typography.displaySmall,
                    color = NineColors.PrimaryText
                )
                Text(
                    if (state.hasKeys) "Agent memanggil tool secara iteratif. Router memilih API key terbaik dan berpindah otomatis saat rate-limit."
                    else "Tambahkan provider dan API key terlebih dahulu agar agent dapat bekerja.",
                    style = MaterialTheme.typography.bodyLarge,
                    color = NineColors.MutedText
                )
            }
        }
        Column(
            Modifier.padding(horizontal = NineSpacing.ScreenH),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (!state.hasKeys) {
                InverseBannerButton(
                    text = "Tambah API Key",
                    supportingText = "Buka Key Pool untuk menambah provider pertama",
                    onClick = onOpenKeys,
                    icon = NineIcons.ChevronRight
                )
            } else {
                SectionLabel("Coba")
                listOf(
                    "Hitung (1.5^10 + sqrt(2)) / 3",
                    "Ringkas isi https://example.com dalam 3 poin",
                    "Simpan catatan: rilis v1.0 hari Jumat"
                ).forEach { s ->
                    SharpCard(
                        onClick = { onSuggestion(s) },
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(s, style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            androidx.compose.material3.Icon(
                                NineIcons.ChevronRight, null, tint = NineColors.MutedText, modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
        Spacer(Modifier.size(24.dp))
    }
}

@Composable
private fun UserBubble(message: MessageEntity) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Column(
            modifier = Modifier
                .widthIn(max = 310.dp)
                .background(NineColors.Surface, SharpShape)
                .border(1.dp, NineColors.Hairline, SharpShape)
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            SelectionContainer {
                Text(message.content, style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
            }
        }
    }
}

@Composable
private fun AssistantHeader(agentName: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(18.dp)
                .border(1.dp, NineColors.SecondaryText, SharpShape),
            contentAlignment = Alignment.Center
        ) {
            androidx.compose.material3.Icon(NineIcons.Agents, null, tint = NineColors.PrimaryText, modifier = Modifier.size(12.dp))
        }
        Spacer(Modifier.width(10.dp))
        Text(agentName.uppercase(), style = MaterialTheme.typography.labelSmall, color = NineColors.MutedText)
    }
}

@Composable
private fun AssistantBlock(
    message: MessageEntity,
    agentName: String,
    showMeta: Boolean,
    isLast: Boolean,
    onRetry: () -> Unit,
    onDelete: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val steps = remember(message.stepsJson) { AgentSteps.decode(message.stepsJson) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        AssistantHeader(agentName)
        if (steps.isNotEmpty()) ReasoningCard(steps = steps)
        if (message.isError) {
            SharpCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(KeyStatus.ERROR)
                    Spacer(Modifier.width(10.dp))
                    Text("Permintaan gagal", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
                }
                SelectionContainer {
                    Text(message.content, style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText)
                }
                if (isLast) {
                    SquareButton(text = "Ulangi", onClick = onRetry, icon = NineIcons.Refresh, compact = true)
                }
            }
        } else {
            SelectionContainer { MarkdownText(message.content) }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (showMeta && (message.providerName != null || message.keyAlias != null)) {
                MetaLine(
                    icon = NineIcons.Router,
                    text = buildString {
                        append(listOfNotNull(message.providerName, message.keyAlias).joinToString(" · "))
                        message.model?.let { append(" · ").append(it) }
                        val tokens = message.promptTokens + message.completionTokens
                        if (tokens > 0) append(" · ").append(formatTokens(tokens.toLong())).append(" tok")
                    },
                    modifier = Modifier.weight(1f)
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            SquareIconButton(
                icon = NineIcons.Copy, contentDescription = "Salin",
                onClick = { clipboard.setText(AnnotatedString(message.content)) },
                size = 36.dp, iconSize = 16.dp, tint = NineColors.MutedText
            )
            if (isLast && !message.isError) {
                SquareIconButton(
                    icon = NineIcons.Refresh, contentDescription = "Ulangi", onClick = onRetry,
                    size = 36.dp, iconSize = 16.dp, tint = NineColors.MutedText
                )
            }
            SquareIconButton(
                icon = NineIcons.Trash, contentDescription = "Hapus", onClick = onDelete,
                size = 36.dp, iconSize = 16.dp, tint = NineColors.MutedText
            )
        }
    }
}

@Composable
private fun StreamingBlock(streaming: StreamingState, agentName: String) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        AssistantHeader(agentName)
        if (streaming.steps.isNotEmpty() || streaming.reasoning.isNotBlank()) {
            ReasoningCard(
                steps = streaming.steps,
                liveReasoning = streaming.reasoning,
                running = true
            )
        }
        if (streaming.text.isNotEmpty()) {
            MarkdownText(streaming.text + " ▌")
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    color = NineColors.PrimaryText,
                    trackColor = Color.Transparent,
                    strokeWidth = 1.5.dp
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    streaming.route?.let {
                        if (streaming.iteration > 1) "Iterasi ${streaming.iteration} · ${it.providerName}"
                        else "Menghubungi ${it.providerName} · ${it.keyAlias}"
                    } ?: "Memilih rute API…",
                    style = MaterialTheme.typography.bodyMedium.tabular(),
                    color = NineColors.MutedText
                )
            }
        }
        val route = streaming.route
        if (route != null) {
            MetaLine(NineIcons.Router, "${route.providerName} · ${route.keyAlias} · ${route.model}")
        }
    }
}

@Composable
private fun ChatInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    streaming: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(NineColors.Surface)
    ) {
        Hairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = NineSpacing.ScreenH, vertical = 12.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 52.dp)
                    .background(NineColors.PageGround, SharpShape)
                    .border(1.dp, NineColors.Hairline, SharpShape)
                    .padding(horizontal = 14.dp, vertical = 15.dp)
            ) {
                if (value.isEmpty()) {
                    Text("Tulis pesan untuk agent", style = MaterialTheme.typography.bodyLarge, color = NineColors.MutedText.copy(alpha = 0.5f))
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
            Spacer(Modifier.width(10.dp))
            if (streaming) {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .background(NineColors.PrimaryActionFill, SharpShape)
                        .border(1.dp, NineColors.SecondaryText, SharpShape)
                        .clickable(role = Role.Button, onClick = onStop),
                    contentAlignment = Alignment.Center
                ) {
                    androidx.compose.material3.Icon(NineIcons.Stop, "Hentikan", tint = NineColors.PrimaryText, modifier = Modifier.size(20.dp))
                }
            } else {
                val enabled = value.isNotBlank()
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .background(if (enabled) NineColors.InverseGround else NineColors.PrimaryActionFill, SharpShape)
                        .border(1.dp, if (enabled) NineColors.InverseGround else NineColors.Hairline, SharpShape)
                        .clickable(enabled = enabled, role = Role.Button, onClick = onSend),
                    contentAlignment = Alignment.Center
                ) {
                    androidx.compose.material3.Icon(
                        NineIcons.Send, "Kirim",
                        tint = if (enabled) NineColors.InverseText else NineColors.DisabledLabel,
                        modifier = Modifier.size(20.dp)
                    )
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
