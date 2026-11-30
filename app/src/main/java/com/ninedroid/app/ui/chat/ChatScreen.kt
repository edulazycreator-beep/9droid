package com.ninedroid.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.domain.agent.AgentSteps
import com.ninedroid.app.ui.components.AgentStepsCard
import com.ninedroid.app.ui.components.EmptyState
import com.ninedroid.app.ui.components.MarkdownText
import com.ninedroid.app.ui.components.RouteBadge
import com.ninedroid.app.ui.theme.NineIcons
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onOpenKeys: () -> Unit
) {
    val state by viewModel.state.collectAsState()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var input by rememberSaveable { mutableStateOf("") }
    var renameTarget by remember { mutableStateOf<Pair<String, String>?>(null) }

    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(it)
            viewModel.dismissError()
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(modifier = Modifier.widthIn(max = 320.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 18.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(NineIcons.RouterHub, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Text("Riwayat Chat", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                }
                FilledTonalButton(
                    onClick = {
                        viewModel.newChat()
                        scope.launch { drawerState.close() }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                ) {
                    Icon(Icons.Filled.Add, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Chat baru")
                }
                Spacer(Modifier.size(12.dp))
                HorizontalDivider()
                LazyColumn(contentPadding = PaddingValues(12.dp)) {
                    if (state.sessions.isEmpty()) {
                        item {
                            Text(
                                "Belum ada percakapan.",
                                modifier = Modifier.padding(12.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    items(state.sessions, key = { it.id }) { s ->
                        val agent = state.agents.firstOrNull { it.id == s.agentProfileId }
                        NavigationDrawerItem(
                            label = {
                                Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            },
                            icon = { Text(agent?.emoji ?: "💬") },
                            selected = s.id == state.currentSession?.id,
                            onClick = {
                                viewModel.openSession(s.id)
                                scope.launch { drawerState.close() }
                            },
                            badge = {
                                Row {
                                    IconButton(onClick = { renameTarget = s.id to s.title }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Filled.Edit, "Ganti nama", modifier = Modifier.size(16.dp))
                                    }
                                    IconButton(onClick = { viewModel.deleteSession(s.id) }, modifier = Modifier.size(32.dp)) {
                                        Icon(Icons.Filled.Delete, "Hapus", modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        )
                    }
                }
            }
        }
    ) {
        Scaffold(
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    navigationIcon = {
                        IconButton(onClick = { scope.launch { drawerState.open() } }) {
                            Icon(Icons.Filled.Menu, "Riwayat")
                        }
                    },
                    title = {
                        Column {
                            Text(
                                state.currentSession?.title ?: "9droid",
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            AgentSelector(
                                agents = state.agents,
                                selected = state.selectedAgent,
                                onSelect = viewModel::selectAgent
                            )
                        }
                    },
                    actions = {
                        IconButton(onClick = viewModel::newChat) {
                            Icon(Icons.Filled.Add, "Chat baru")
                        }
                    }
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .imePadding()
            ) {
                Box(modifier = Modifier.weight(1f)) {
                    MessageList(
                        state = state,
                        onRetry = viewModel::retryLast,
                        onDelete = viewModel::deleteMessage,
                        onOpenKeys = onOpenKeys,
                        onSuggestion = { input = it }
                    )
                }
                ChatInputBar(
                    value = input,
                    onValueChange = { input = it },
                    streaming = state.streaming.active,
                    onSend = {
                        viewModel.send(input)
                        input = ""
                    },
                    onStop = viewModel::stop
                )
            }
        }
    }

    renameTarget?.let { (id, title) ->
        var text by remember(id) { mutableStateOf(title) }
        AlertDialog(
            onDismissRequest = { renameTarget = null },
            title = { Text("Ganti nama chat") },
            text = {
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.renameSession(id, text)
                    renameTarget = null
                }) { Text("Simpan") }
            },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Batal") } }
        )
    }
}

@Composable
private fun AgentSelector(
    agents: List<AgentProfileEntity>,
    selected: AgentProfileEntity?,
    onSelect: (String) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = agents.isNotEmpty()) { open = true }
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                selected?.let { "${it.emoji} ${it.name}" } ?: "Pilih agent",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary
            )
            Icon(
                Icons.Filled.ArrowDropDown,
                null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            agents.forEach { a ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text("${a.emoji} ${a.name}")
                            Text(
                                "${a.toolList().size} tool · maks ${a.maxIterations} iterasi",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    onClick = {
                        onSelect(a.id)
                        open = false
                    }
                )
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
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center
        ) {
            EmptyState(
                icon = NineIcons.AgentSpark,
                title = state.selectedAgent?.let { "${it.emoji} ${it.name}" } ?: "9droid Agent",
                message = if (state.hasKeys)
                    "Tanyakan apa saja. Agent dapat memanggil tool dan router akan memilih API key terbaik secara otomatis."
                else
                    "Tambahkan provider & API key terlebih dahulu agar agent bisa bekerja.",
                action = {
                    if (!state.hasKeys) {
                        FilledTonalButton(onClick = onOpenKeys) { Text("Tambah API Key") }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            listOf(
                                "Hitung (1.5^10 + sqrt(2)) / 3",
                                "Ringkas isi https://example.com",
                                "Simpan catatan: rencana rilis v1.0 hari Jumat"
                            ).forEach { s ->
                                AssistChip(onClick = { onSuggestion(s) }, label = { Text(s, maxLines = 1) })
                            }
                        }
                    }
                }
            )
        }
        return
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        items(state.messages, key = { it.id }) { msg ->
            when (msg.role) {
                MessageRole.USER -> UserBubble(msg.content)
                else -> AssistantMessage(
                    message = msg,
                    showBadge = state.showRouteBadge,
                    isLast = msg.id == state.messages.lastOrNull()?.id && !streaming.active,
                    onRetry = onRetry,
                    onDelete = { onDelete(msg.id) }
                )
            }
        }
        if (streaming.active) {
            item(key = "streaming") {
                StreamingMessage(streaming, state.showRouteBadge)
            }
        }
    }
}

@Composable
private fun UserBubble(text: String) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(
            color = MaterialTheme.colorScheme.primaryContainer,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = 18.dp, bottomEnd = 4.dp),
            modifier = Modifier.widthIn(max = 320.dp)
        ) {
            SelectionContainer {
                Text(
                    text,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }
        }
    }
}

@Composable
private fun AssistantAvatar() {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            NineIcons.AgentSpark,
            null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(15.dp)
        )
    }
}

@Composable
private fun AssistantMessage(
    message: MessageEntity,
    showBadge: Boolean,
    isLast: Boolean,
    onRetry: () -> Unit,
    onDelete: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    val steps = remember(message.stepsJson) { AgentSteps.decode(message.stepsJson) }
    Row(modifier = Modifier.fillMaxWidth()) {
        AssistantAvatar()
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (steps.isNotEmpty()) AgentStepsCard(steps = steps)
            if (message.isError) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Outlined.ErrorOutline, null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                "Permintaan gagal",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        Spacer(Modifier.size(6.dp))
                        SelectionContainer {
                            Text(
                                message.content,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                }
            } else {
                SelectionContainer {
                    MarkdownText(message.content)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (showBadge) {
                    RouteBadge(
                        provider = message.providerName,
                        alias = message.keyAlias,
                        model = message.model,
                        tokens = message.promptTokens + message.completionTokens,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                Spacer(Modifier.weight(1f))
                SmallAction(Icons.Filled.ContentCopy, "Salin") {
                    clipboard.setText(AnnotatedString(message.content))
                }
                if (isLast) SmallAction(Icons.Filled.Refresh, "Ulangi", onRetry)
                SmallAction(Icons.Filled.Delete, "Hapus", onDelete)
            }
        }
    }
}

@Composable
private fun SmallAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
        Icon(icon, label, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun StreamingMessage(streaming: StreamingState, showBadge: Boolean) {
    Row(modifier = Modifier.fillMaxWidth()) {
        AssistantAvatar()
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (streaming.steps.isNotEmpty() || streaming.reasoning.isNotBlank()) {
                AgentStepsCard(
                    steps = streaming.steps,
                    liveReasoning = streaming.reasoning,
                    running = true
                )
            }
            if (streaming.text.isNotEmpty()) {
                MarkdownText(streaming.text + " ▍")
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        streaming.route?.let {
                            if (streaming.iteration > 1) "Iterasi ${streaming.iteration} · ${it.providerName}…"
                            else "Menghubungi ${it.providerName} (${it.keyAlias})…"
                        } ?: "Memilih rute API…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (showBadge && streaming.route != null) {
                RouteBadge(
                    provider = streaming.route.providerName,
                    alias = streaming.route.keyAlias,
                    model = streaming.route.model,
                    tokens = 0
                )
            }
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
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            TextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("Ketik pesan untuk agent…") },
                leadingIcon = { Icon(Icons.Outlined.ChatBubbleOutline, null) },
                maxLines = 6,
                shape = RoundedCornerShape(24.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    disabledIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            )
            Spacer(Modifier.width(8.dp))
            if (streaming) {
                FilledIconButton(
                    onClick = onStop,
                    modifier = Modifier.size(52.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    )
                ) { Icon(Icons.Filled.Stop, "Stop") }
            } else {
                FilledIconButton(
                    onClick = onSend,
                    enabled = value.isNotBlank(),
                    modifier = Modifier.size(52.dp)
                ) { Icon(Icons.AutoMirrored.Filled.Send, "Kirim") }
            }
        }
    }
}
