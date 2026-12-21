package com.ninedroid.app.ui.screens.agents

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.clickable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.CustomToolEntity
import com.ninedroid.app.data.local.entity.McpServerEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.repository.ToolJson
import com.ninedroid.app.data.repository.ToolParam
import com.ninedroid.app.data.repository.ToolsRepository
import com.ninedroid.app.ui.components.ChoiceRow
import com.ninedroid.app.ui.components.ConfirmDialog
import com.ninedroid.app.ui.components.Divider
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.IconBadge
import com.ninedroid.app.ui.components.IconCircleButton
import com.ninedroid.app.ui.components.ListRow
import com.ninedroid.app.ui.components.PillSegmented
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.ScreenHeader
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.SectionHeader
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftSnackbarHost
import com.ninedroid.app.ui.components.SoftSwitch
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.StatusDot
import com.ninedroid.app.ui.components.StepperRow
import com.ninedroid.app.ui.components.SwitchRow
import com.ninedroid.app.ui.components.Tag
import com.ninedroid.app.ui.screens.PreviewData
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Aksi layar Agents. */
data class AgentActions(
    val newDraft: () -> AgentProfileEntity,
    val onSave: (AgentProfileEntity) -> Unit = {},
    val onDelete: (String) -> Unit = {},
    val onSetDefault: (String) -> Unit = {},
    val onDuplicate: (AgentProfileEntity) -> Unit = {},
    val onSaveTool: (String?, String, String, String, String, String, String, List<ToolParam>) -> Unit = { _, _, _, _, _, _, _, _ -> },
    val onDeleteTool: (CustomToolEntity) -> Unit = {},
    val onSaveMcp: (String?, String, String, String) -> Unit = { _, _, _, _ -> },
    val onSyncMcp: (String) -> Unit = {},
    val onToggleMcp: (McpServerEntity) -> Unit = {},
    val onDeleteMcp: (McpServerEntity) -> Unit = {},
    val hasOAuth: (String) -> Boolean = { false },
    val onLoginOAuth: (String?, String, String, String, (String) -> Unit) -> Unit = { _, _, _, _, _ -> },
    val onLogoutOAuth: (String) -> Unit = {},
    val manualClient: (String) -> com.ninedroid.app.domain.agent.mcp.McpOAuth.ManualClient? = { null },
    val onPrepareManualClient: (com.ninedroid.app.domain.agent.mcp.McpOAuth.ManualClient?) -> Unit = {},
    val redirectOptions: ((List<String>) -> Unit) -> Unit = {}
)

@Composable
fun AgentConfigRoute(viewModel: AgentConfigViewModel) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }
    AgentConfigScreen(
        state = state,
        snackbar = snackbar,
        actions = AgentActions(
            newDraft = viewModel::newDraft,
            onSave = viewModel::save,
            onDelete = viewModel::delete,
            onSetDefault = viewModel::setDefault,
            onDuplicate = viewModel::duplicate,
            onSaveTool = viewModel::saveCustomTool,
            onDeleteTool = viewModel::deleteCustomTool,
            onSaveMcp = viewModel::saveMcpServer,
            onSyncMcp = viewModel::syncMcp,
            hasOAuth = viewModel::hasOAuth,
            onLoginOAuth = viewModel::loginMcpOAuth,
            onLogoutOAuth = viewModel::logoutMcpOAuth,
            manualClient = viewModel::manualClient,
            onPrepareManualClient = viewModel::prepareManualClient,
            redirectOptions = viewModel::redirectOptions,
            onToggleMcp = viewModel::toggleMcp,
            onDeleteMcp = viewModel::deleteMcp
        )
    )
}

private sealed interface AgentEditor {
    data class Agent(val draft: AgentProfileEntity) : AgentEditor
    data class Tool(val existing: CustomToolEntity?) : AgentEditor
    data class Mcp(val existingId: String?, val preset: McpEntry? = null) : AgentEditor
    data class Confirm(val title: String, val message: String, val action: () -> Unit) : AgentEditor
}

@Composable
fun AgentConfigScreen(
    state: AgentConfigState,
    actions: AgentActions,
    snackbar: SnackbarHostState = remember { SnackbarHostState() }
) {
    var editor by remember { mutableStateOf<AgentEditor?>(null) }
    var pickTemplate by remember { mutableStateOf(false) }
    var catalog by remember { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    val appContainer = (androidx.compose.ui.platform.LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container
    val githubHeader by androidx.compose.runtime.produceState<String?>(null) {
        value = runCatching { appContainer.gitHubApi.token() }.getOrNull()?.let { "Authorization: Bearer $it" }
    }
    var showIntegrations by remember { mutableStateOf(false) }

    Box(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
    ) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
            item {
                ScreenHeader(
                    title = "Agents",
                    subtitle = "Persona, router, dan tool untuk tiap tugas",
                    actions = { IconCircleButton(NineIcons.Plus, "Agent baru", { pickTemplate = true }) }
                )
            }
            item { Spacer(Modifier.size(16.dp)) }
            items(state.agents, key = { it.id }) { agent ->
                val group = state.groups.firstOrNull { it.id == agent.routerGroupId }?.name ?: "Semua key"
                Box(Modifier.animateItem()) {
                    ListRow(
                        title = agent.name,
                        subtitle = "${agent.toolList().size} tool · ${agent.maxIterations} iterasi · $group",
                        leading = {
                            Box(
                                Modifier
                                    .size(44.dp)
                                    .background(NineColors.Surface, Radius.Pill),
                                contentAlignment = Alignment.Center
                            ) { Text(agent.emoji, style = MaterialTheme.typography.titleLarge) }
                        },
                        trailing = {
                            if (agent.isDefault) Tag("Default")
                            else Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp))
                        },
                        onClick = { editor = AgentEditor.Agent(agent) }
                    )
                }
            }

            item {
                // Custom tools & server MCP jarang diubah — disembunyikan agar layar fokus ke agent.
                ListRow(
                    title = if (showIntegrations) "Sembunyikan integrasi" else "Integrasi: custom tools & server MCP",
                    subtitle = "${state.customTools.size} custom tool · ${state.mcpServers.size} server MCP",
                    leading = { IconBadge(NineIcons.Bolt) },
                    trailing = { Icon(if (showIntegrations) NineIcons.ChevronUp else NineIcons.ChevronDown, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp)) },
                    onClick = { showIntegrations = !showIntegrations },
                    modifier = Modifier.padding(top = 20.dp)
                )
            }
            if (showIntegrations) {
            item {
                SectionHeader("Custom tools", Modifier.padding(top = 28.dp)) {
                    GhostButton("Tambah", onClick = { editor = AgentEditor.Tool(null) }, icon = NineIcons.Plus, color = NineColors.TertiaryText)
                }
            }
            if (state.customTools.isEmpty()) {
                item {
                    Hint("Hubungkan API milikmu tanpa coding: tentukan URL dengan placeholder {{param}}, agent akan memanggilnya seperti tool bawaan.")
                }
            }
            items(state.customTools, key = { "tool-${it.id}" }) { tool ->
                Box(Modifier.animateItem()) {
                    ListRow(
                        title = tool.name,
                        subtitle = "${tool.method} · ${tool.urlTemplate.removePrefix("https://")}",
                        leading = { IconBadge(NineIcons.Bolt) },
                        trailing = { Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp)) },
                        onClick = { editor = AgentEditor.Tool(tool) }
                    )
                }
            }

            item {
                SectionHeader("Server MCP", Modifier.padding(top = 28.dp)) {
                    GhostButton("Katalog", onClick = { catalog = true }, icon = NineIcons.Sparkle, color = NineColors.SecondaryText)
                    GhostButton("Tambah", onClick = { editor = AgentEditor.Mcp(null) }, icon = NineIcons.Plus, color = NineColors.TertiaryText)
                }
            }
            if (state.mcpServers.isEmpty()) {
                item {
                    Hint("Sambungkan server Model Context Protocol (Streamable HTTP) agar agent bisa memakai tool-nya.")
                }
            }
            items(state.mcpServers, key = { "mcp-${it.id}" }) { server ->
                val count = ToolJson.decodeMcpTools(server.toolsJson).size
                Box(Modifier.animateItem()) {
                    ListRow(
                        title = server.name,
                        subtitle = when {
                            state.syncingServerId == server.id -> "Menyinkronkan…"
                            server.lastError != null -> "Error: ${server.lastError}"
                            else -> "$count tool · ${server.url.removePrefix("https://")}"
                        },
                        leading = { IconBadge(NineIcons.Server) },
                        trailing = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StatusDot(
                                    when {
                                        !server.enabled -> KeyStatus.DISABLED
                                        server.lastError != null -> KeyStatus.ERROR
                                        else -> KeyStatus.ACTIVE
                                    }
                                )
                                Spacer(Modifier.width(10.dp))
                                SoftSwitch(checked = server.enabled, onCheckedChange = { actions.onToggleMcp(server) })
                            }
                        },
                        onClick = { editor = AgentEditor.Mcp(server.id) }
                    )
                }
            }
            }
        }
        SoftSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    if (catalog) {
        McpCatalog(
            installed = state.mcpServers.map { it.url.trimEnd('/') }.toSet(),
            onPick = { e ->
                catalog = false
                when (e.auth) {
                    "oauth" -> actions.onLoginOAuth(null, e.name, e.url, "") { u -> runCatching { uriHandler.openUri(u) } }
                    // Butuh client OAuth sendiri (mis. Canva): buka formulir berisi panduan langkah demi langkah.
                    "client" -> editor = AgentEditor.Mcp(null, e)
                    "github" -> actions.onSaveMcp(null, e.name, e.url, githubHeader ?: "")
                    else -> actions.onSaveMcp(null, e.name, e.url, "")
                }
            },
            onDismiss = { catalog = false }
        )
    }

    if (pickTemplate) {
        TemplatePicker(
            onPick = { t ->
                pickTemplate = false
                val d = actions.newDraft()
                editor = AgentEditor.Agent(
                    if (t == null) d else d.copy(
                        name = t.name, emoji = t.emoji, systemPrompt = t.prompt,
                        enabledTools = state.tools.map { it.name }.filter { n -> t.packs.contains(toolPack(n)) }.joinToString(","),
                        maxIterations = t.iterations
                    )
                )
            },
            onDismiss = { pickTemplate = false }
        )
    }

    when (val e = editor) {
        is AgentEditor.Agent -> {
            val isNew = state.agents.none { it.id == e.draft.id }
            AgentForm(
                initial = e.draft,
                isNew = isNew,
                canDelete = !isNew && state.agents.size > 1,
                state = state,
                onDismiss = { editor = null },
                onSave = {
                    actions.onSave(it)
                    editor = null
                },
                onDuplicate = {
                    actions.onDuplicate(e.draft)
                    editor = null
                },
                onSetDefault = { actions.onSetDefault(e.draft.id) },
                onDelete = {
                    editor = AgentEditor.Confirm("Hapus ${e.draft.name}?", "Profil agent dihapus. Riwayat chat tetap tersimpan.") {
                        actions.onDelete(e.draft.id)
                    }
                }
            )
        }
        is AgentEditor.Tool -> CustomToolForm(
            existing = e.existing,
            onDismiss = { editor = null },
            onSave = { name, desc, method, url, headers, body, params ->
                actions.onSaveTool(e.existing?.id, name, desc, method, url, headers, body, params)
                editor = null
            },
            onDelete = e.existing?.let { t ->
                {
                    editor = AgentEditor.Confirm("Hapus tool ${t.name}?", "Tool dilepas dari semua agent yang memakainya.") {
                        actions.onDeleteTool(t)
                    }
                }
            }
        )
        is AgentEditor.Mcp -> McpForm(
            existing = e.existingId?.let { id -> state.mcpServers.firstOrNull { it.id == id } },
            syncing = state.syncingServerId != null && state.syncingServerId == e.existingId,
            onDismiss = { editor = null },
            onSave = { name, url, headers ->
                actions.onSaveMcp(e.existingId, name, url, headers)
                if (e.existingId == null) editor = null
            },
            onSync = { e.existingId?.let(actions.onSyncMcp) },
            oauthConnected = e.existingId?.let(actions.hasOAuth) ?: false,
            preset = e.preset,
            manual = e.existingId?.let(actions.manualClient),
            redirectOptions = actions.redirectOptions,
            onLogin = { name, url, headers, open ->
                actions.onLoginOAuth(e.existingId, name, url, headers, open)
            },
            onLoginManual = { name, url, headers, client, open ->
                actions.onPrepareManualClient(client)
                actions.onLoginOAuth(e.existingId, name, url, headers, open)
            },
            onLogout = { e.existingId?.let(actions.onLogoutOAuth) },
            onDelete = e.existingId?.let { id ->
                {
                    val server = state.mcpServers.firstOrNull { it.id == id }
                    if (server != null) {
                        editor = AgentEditor.Confirm("Hapus ${server.name}?", "Server MCP dilepas dari semua agent.") {
                            actions.onDeleteMcp(server)
                        }
                    }
                    Unit
                }
            }
        )
        is AgentEditor.Confirm -> ConfirmDialog(
            title = e.title,
            message = e.message,
            confirmLabel = "Hapus",
            onConfirm = {
                e.action()
                editor = null
            },
            onDismiss = { editor = null }
        )
        null -> Unit
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = NineColors.FaintText,
        modifier = Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 6.dp)
    )
}

// =====================================================================
// Form agent
// =====================================================================

@Composable
private fun AgentForm(
    initial: AgentProfileEntity,
    isNew: Boolean,
    canDelete: Boolean,
    state: AgentConfigState,
    onDismiss: () -> Unit,
    onSave: (AgentProfileEntity) -> Unit,
    onDuplicate: () -> Unit,
    onSetDefault: () -> Unit,
    onDelete: () -> Unit
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var emoji by remember(initial.id) { mutableStateOf(initial.emoji) }
    var prompt by remember(initial.id) { mutableStateOf(initial.systemPrompt) }
    var groupId by remember(initial.id) { mutableStateOf(initial.routerGroupId) }
    var lightGroupId by remember(initial.id) { mutableStateOf(initial.lightRouterGroupId) }
    var iterations by remember(initial.id) { mutableFloatStateOf(initial.maxIterations.toFloat()) }
    var temperature by remember(initial.id) { mutableFloatStateOf(initial.temperature) }
    var autoTokens by remember(initial.id) { mutableStateOf(initial.maxTokens <= 0) }
    var maxTokens by remember(initial.id) { mutableStateOf(if (initial.maxTokens > 0) initial.maxTokens.toString() else "8192") }
    var isDefault by remember(initial.id) { mutableStateOf(initial.isDefault) }
    var confirmRisky by remember(initial.id) { mutableStateOf(initial.confirmRiskyTools) }
    var domains by remember(initial.id) { mutableStateOf(initial.allowedDomains) }
    var autoSummarize by remember(initial.id) { mutableStateOf(initial.autoSummarize) }
    val enabled = remember(initial.id) { mutableStateListOf<String>().apply { addAll(initial.toolList()) } }

    fun toggle(token: String, on: Boolean) {
        if (on) {
            if (token !in enabled) enabled.add(token)
        } else enabled.remove(token)
    }

    Sheet(
        title = if (isNew) "Agent baru" else initial.name,
        subtitle = if (isNew) "Atur persona dan kemampuan" else "${enabled.size} tool aktif",
        onDismiss = onDismiss,
        footer = {
            PrimaryButton(
                "Simpan",
                enabled = name.isNotBlank() && prompt.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            emoji = emoji.ifBlank { "🤖" }.take(4),
                            systemPrompt = prompt,
                            routerGroupId = groupId,
                            lightRouterGroupId = lightGroupId,
                            enabledTools = enabled.joinToString(","),
                            maxIterations = iterations.toInt(),
                            temperature = temperature,
                            maxTokens = if (autoTokens) 0 else (maxTokens.toIntOrNull() ?: 8192).coerceIn(256, 200_000),
                            isDefault = isDefault,
                            confirmRiskyTools = confirmRisky,
                            allowedDomains = domains.trim(),
                            autoSummarize = autoSummarize
                        )
                    )
                    if (isDefault && !initial.isDefault && !isNew) onSetDefault()
                }
            )
        }
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SoftTextField(value = emoji, onValueChange = { emoji = it }, label = "Ikon", modifier = Modifier.width(84.dp))
            SoftTextField(value = name, onValueChange = { name = it }, label = "Nama", modifier = Modifier.weight(1f))
        }
        SoftTextField(
            value = prompt, onValueChange = { prompt = it }, label = "Persona",
            singleLine = false, minLines = 4, maxLines = 12,
            supportingText = "Tanggal & daftar tool aktif ditambahkan otomatis."
        )

        FormGroup("Router utama") {
            ChoiceRow(title = "Semua key aktif", subtitle = "Pakai key utama, pindah ke cadangan bila gagal", selected = groupId == null, onClick = { groupId = null })
            state.groups.forEach { g ->
                ChoiceRow(title = g.name, subtitle = g.strategy.displayName, selected = groupId == g.id, onClick = { groupId = g.id })
            }
        }

        FormGroup("Router tugas ringan") {
            Text(
                "Pertanyaan pendek tanpa kode/URL/lampiran dialihkan ke group ini — cocok untuk model murah.",
                style = MaterialTheme.typography.bodySmall,
                color = NineColors.TertiaryText,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            ChoiceRow(title = "Nonaktif", subtitle = "Selalu pakai router utama", selected = lightGroupId == null, onClick = { lightGroupId = null })
            state.groups.forEach { g ->
                ChoiceRow(title = g.name, subtitle = g.strategy.displayName, selected = lightGroupId == g.id, onClick = { lightGroupId = g.id })
            }
        }

        FormGroup("Tools") {
            // Tool bawaan dikelompokkan jadi paket: satu sakelar per kemampuan, detail per tool bisa dibuka.
            val packs = remember(state.tools) { state.tools.groupBy { toolPack(it.name) }.toList().sortedBy { PACK_ORDER.indexOf(it.first) } }
            Column(Modifier.background(NineColors.Surface, Radius.Panel)) {
                var first = true
                packs.forEach { (pack, tools) ->
                    if (!first) Divider(inset = 18.dp)
                    first = false
                    var open by remember(pack) { mutableStateOf(false) }
                    val on = tools.count { it.name in enabled }
                    SwitchRow(
                        pack,
                        (if (on == tools.size) "Semua aktif" else if (on == 0) "Nonaktif" else "$on dari ${tools.size} aktif") +
                            " · " + (if (open) "sembunyikan detail" else "ketuk untuk detail"),
                        on > 0,
                        { v -> tools.forEach { toggle(it.name, v) } },
                        horizontalPadding = 18.dp,
                        onClick = { open = !open }
                    )
                    if (open) {
                        tools.forEach { t ->
                            SwitchRow(
                                "   " + t.displayName, t.description, t.name in enabled, { v -> toggle(t.name, v) },
                                horizontalPadding = 18.dp
                            )
                        }
                    }
                }
                state.customTools.forEach { t ->
                    if (!first) Divider(inset = 18.dp)
                    first = false
                    SwitchRow(t.name, "Custom · ${t.method} ${t.urlTemplate.removePrefix("https://")}", t.name in enabled, { on -> toggle(t.name, on) }, horizontalPadding = 18.dp)
                }
                state.mcpServers.forEach { srv ->
                    if (!first) Divider(inset = 18.dp)
                    first = false
                    val token = ToolsRepository.mcpToken(srv.id)
                    SwitchRow(
                        srv.name,
                        "MCP · ${ToolJson.decodeMcpTools(srv.toolsJson).size} tool",
                        token in enabled,
                        { on -> toggle(token, on) },
                        horizontalPadding = 18.dp
                    )
                }
            }
        }

        FormGroup("Pengetahuan (dokumen)") {
            KnowledgeSection(initial.id)
        }

        FormGroup("Keamanan") {
            Column(Modifier.background(NineColors.Surface, Radius.Panel)) {
                SwitchRow(
                    title = "Konfirmasi aksi berisiko",
                    subtitle = "Tanya dulu sebelum POST/PUT/DELETE & tool MCP yang tidak read-only",
                    checked = confirmRisky,
                    onCheckedChange = { confirmRisky = it },
                    horizontalPadding = 18.dp
                )
            }
            SoftTextField(
                value = domains,
                onValueChange = { domains = it },
                label = "Domain yang diizinkan",
                placeholder = "Kosong = semua domain",
                singleLine = false,
                minLines = 2,
                monospace = true,
                supportingText = "Pisahkan dengan koma. Contoh: api.github.com, example.com (subdomain ikut diizinkan).",
                modifier = Modifier.padding(top = 10.dp)
            )
        }

        if (!isNew) BuiltinRestoreRow(initial.id, onRestored = onDismiss)

        FormGroup("Perilaku") {
            Column(Modifier.background(NineColors.Surface, Radius.Panel)) {
                StepperRow("Iterasi maksimum", "Batas loop tool-calling", iterations, { iterations = it }, 1f..50f, 1f, horizontalPadding = 18.dp)
                Divider(inset = 18.dp)
                StepperRow(
                    "Temperature", "Rendah = presisi, tinggi = kreatif",
                    temperature, { temperature = Math.round(it * 10f) / 10f }, 0f..2f, 0.1f,
                    format = { String.format(Locale.US, "%.1f", it) }, horizontalPadding = 18.dp
                )
                Divider(inset = 18.dp)
                SwitchRow("Ringkas riwayat otomatis", "Pesan lama diringkas saat konteks membesar", autoSummarize, { autoSummarize = it }, horizontalPadding = 18.dp)
                Divider(inset = 18.dp)
                SwitchRow("Agent default", "Dipakai saat chat baru dibuka", isDefault, { isDefault = it }, horizontalPadding = 18.dp)
            }
            Column(
                Modifier
                    .padding(top = 10.dp)
                    .background(NineColors.Surface, Radius.Panel)
            ) {
                SwitchRow(
                    "Token output otomatis",
                    "Mengikuti batas model yang dipakai (maks 32k), jadi jawaban panjang tidak terpotong",
                    autoTokens, { autoTokens = it }, horizontalPadding = 18.dp
                )
            }
            if (!autoTokens) {
                SoftTextField(
                    value = maxTokens,
                    onValueChange = { v -> maxTokens = v.filter { it.isDigit() }.take(6) },
                    label = "Token output maksimum",
                    supportingText = "Otomatis diturunkan bila melebihi batas model",
                    keyboardType = KeyboardType.Number,
                    modifier = Modifier.padding(top = 10.dp)
                )
            }
        }

        if (!isNew) {
            com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("Duplikat", onClick = onDuplicate, icon = NineIcons.Copy, color = NineColors.TertiaryText)
                if (canDelete) GhostButton("Hapus", onClick = onDelete, icon = NineIcons.Trash, color = NineColors.TertiaryText)
            }
        }
    }
}

private data class AgentTemplate(val emoji: String, val name: String, val desc: String, val prompt: String, val packs: Set<String>, val iterations: Int)

private val TEMPLATES = listOf(
    AgentTemplate(
        "📱", "Developer Android", "Membuat & memperbaiki aplikasi sampai APK jadi",
        "Kamu developer Android senior. Tulis kode Kotlin/Compose yang rapi, build sampai berhasil, perbaiki error sendiri, lalu jelaskan hasilnya singkat.",
        setOf("Pembuat aplikasi Android", "GitHub & website", "Riset & web", "Utilitas"), 25
    ),
    AgentTemplate(
        "✍️", "Penulis", "Artikel, caption, naskah, email",
        "Kamu penulis yang jelas dan hangat. Sesuaikan gaya dengan pembaca, pakai kalimat pendek, dan tawarkan 1–2 variasi bila berguna.",
        setOf("Riset & web"), 6
    ),
    AgentTemplate(
        "🔎", "Riset", "Mencari, membandingkan, merangkum dengan sumber",
        "Kamu peneliti teliti. Cari dari beberapa sumber, bandingkan, tulis ringkasan terstruktur, dan selalu cantumkan sumber.",
        setOf("Riset & web", "Utilitas"), 15
    ),
    AgentTemplate(
        "🎨", "Desainer", "Gambar, logo, ikon, dan halaman web",
        "Kamu desainer visual. Tanyakan gaya & warna bila belum jelas, buat beberapa opsi, dan jelaskan pilihan desainnya singkat.",
        setOf("Gambar", "GitHub & website"), 12
    )
)

@Composable
private fun TemplatePicker(onPick: (AgentTemplate?) -> Unit, onDismiss: () -> Unit) {
    Sheet(title = "Agent baru", subtitle = "Mulai dari template, semuanya bisa diubah nanti", onDismiss = onDismiss) {
        TEMPLATES.forEach { t ->
            ListRow(
                title = t.name,
                subtitle = t.desc,
                leading = {
                    Box(Modifier.size(44.dp).background(NineColors.Surface, Radius.Pill), contentAlignment = Alignment.Center) {
                        Text(t.emoji, style = MaterialTheme.typography.titleLarge)
                    }
                },
                trailing = { Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp)) },
                onClick = { onPick(t) },
                horizontalPadding = 0.dp
            )
        }
        GhostButton("Mulai dari kosong", onClick = { onPick(null) }, icon = NineIcons.Plus, color = NineColors.TertiaryText)
    }
}

private val PACK_ORDER = listOf("Pembuat aplikasi Android", "GitHub & website", "Riset & web", "Gambar", "Utilitas", "Lainnya")

/** Paket kemampuan untuk tiap tool bawaan (tampilan saja; agent tetap menyimpan daftar tool). */
private fun toolPack(name: String): String = when {
    name.startsWith("android_") || name == "github_actions_status" -> "Pembuat aplikasi Android"
    name.startsWith("github_") -> "GitHub & website"
    name in setOf("web_search", "web_fetch", "http_request", "search_knowledge", "search_past_chats") -> "Riset & web"
    name in setOf("generate_image", "edit_image", "image_transform") -> "Gambar"
    name in setOf("calculator", "run_javascript", "local_notes", "phone_action", "delegate_to_agent") -> "Utilitas"
    else -> "Lainnya"
}

@Composable
private fun FormGroup(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText, modifier = Modifier.padding(bottom = 6.dp))
        content()
    }
}

// =====================================================================
// Form custom tool
// =====================================================================

@Composable
private fun CustomToolForm(
    existing: CustomToolEntity?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, String, String, List<ToolParam>) -> Unit,
    onDelete: (() -> Unit)?
) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var description by remember { mutableStateOf(existing?.description ?: "") }
    var method by remember { mutableStateOf(existing?.method ?: "GET") }
    var url by remember { mutableStateOf(existing?.urlTemplate ?: "https://") }
    var headers by remember { mutableStateOf(existing?.headersTemplate ?: "") }
    var body by remember { mutableStateOf(existing?.bodyTemplate ?: "") }
    val params = remember { mutableStateListOf<ToolParam>().apply { addAll(ToolJson.decodeParams(existing?.paramsJson)) } }
    val placeholders = remember(url, headers, body) {
        Regex("\\{\\{\\s*([a-zA-Z0-9_]+)\\s*\\}\\}").findAll(url + headers + body).map { it.groupValues[1] }.toSet()
    }
    val missing = placeholders.filter { p -> params.none { it.name == p } }

    Sheet(
        title = if (existing == null) "Custom tool" else existing.name,
        subtitle = "Panggil API milikmu tanpa coding",
        onDismiss = onDismiss,
        footer = {
            PrimaryButton(
                "Simpan tool",
                enabled = name.isNotBlank() && url.length > 8,
                modifier = Modifier.fillMaxWidth(),
                onClick = { onSave(name, description, method, url, headers, body, params.toList()) }
            )
        }
    ) {
        SoftTextField(value = name, onValueChange = { v -> name = v.filter { it.isLetterOrDigit() || it == '_' }.take(48) }, label = "Nama fungsi", placeholder = "cek_cuaca", monospace = true)
        SoftTextField(
            value = description, onValueChange = { description = it }, label = "Deskripsi untuk agent",
            placeholder = "Mengambil cuaca terkini berdasarkan nama kota", singleLine = false, minLines = 2
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Method", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText)
            PillSegmented(listOf("GET", "POST", "PUT", "PATCH", "DELETE"), method, { method = it }, { it })
        }
        SoftTextField(
            value = url, onValueChange = { url = it }, label = "URL",
            placeholder = "https://api.example.com/weather?city={{city}}", monospace = true, singleLine = false, minLines = 1,
            keyboardType = KeyboardType.Uri,
            supportingText = "Gunakan {{nama_param}} — nilainya otomatis di-URL-encode."
        )
        SoftTextField(
            value = headers, onValueChange = { headers = it }, label = "Header",
            placeholder = "Authorization: Bearer xxx", singleLine = false, minLines = 2, monospace = true
        )
        if (method != "GET") {
            SoftTextField(
                value = body, onValueChange = { body = it }, label = "Body",
                placeholder = "{\"city\": \"{{city}}\"}", singleLine = false, minLines = 3, monospace = true
            )
        }

        FormGroup("Parameter") {
            params.forEachIndexed { index, p ->
                ParamEditor(
                    param = p,
                    onChange = { params[index] = it },
                    onRemove = { params.removeAt(index) }
                )
            }
            if (missing.isNotEmpty()) {
                SecondaryButton(
                    "Tambah dari placeholder: ${missing.joinToString()}",
                    onClick = { missing.forEach { params.add(ToolParam(it)) } },
                    icon = NineIcons.Plus,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            GhostButton("Tambah parameter", onClick = { params.add(ToolParam("param${params.size + 1}")) }, icon = NineIcons.Plus, color = NineColors.TertiaryText)
        }
        if (method != "GET" && method != "HEAD") {
            Text(
                "Tool dengan method $method akan meminta konfirmasi bila agent mengaktifkan opsi aksi berisiko.",
                style = MaterialTheme.typography.bodySmall,
                color = NineColors.FaintText
            )
        }
        if (onDelete != null) {
            GhostButton("Hapus tool", onClick = onDelete, icon = NineIcons.Trash, color = NineColors.TertiaryText)
        }
    }
}

@Composable
private fun ParamEditor(param: ToolParam, onChange: (ToolParam) -> Unit, onRemove: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(NineColors.Surface, Radius.Panel)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            SoftTextField(
                value = param.name,
                onValueChange = { v -> onChange(param.copy(name = v.filter { it.isLetterOrDigit() || it == '_' })) },
                label = "Nama",
                monospace = true,
                modifier = Modifier.weight(1f)
            )
            IconCircleButton(NineIcons.Trash, "Hapus parameter", onRemove, tint = NineColors.FaintText)
        }
        SoftTextField(value = param.description, onValueChange = { onChange(param.copy(description = it)) }, label = "Deskripsi")
        PillSegmented(listOf("string", "number", "boolean"), param.type, { onChange(param.copy(type = it)) }, { it })
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Wajib diisi", style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText, modifier = Modifier.weight(1f))
            SoftSwitch(checked = param.required, onCheckedChange = { onChange(param.copy(required = it)) })
        }
    }
}

// =====================================================================
// Form MCP
// =====================================================================

@Composable
private fun McpForm(
    existing: McpServerEntity?,
    syncing: Boolean,
    onDismiss: () -> Unit,
    onSave: (String, String, String) -> Unit,
    onSync: () -> Unit,
    oauthConnected: Boolean = false,
    onLogin: (String, String, String, (String) -> Unit) -> Unit = { _, _, _, _ -> },
    onLogout: () -> Unit = {},
    onDelete: (() -> Unit)?,
    preset: McpEntry? = null,
    manual: com.ninedroid.app.domain.agent.mcp.McpOAuth.ManualClient? = null,
    redirectOptions: ((List<String>) -> Unit) -> Unit = {},
    onLoginManual: (String, String, String, com.ninedroid.app.domain.agent.mcp.McpOAuth.ManualClient?, (String) -> Unit) -> Unit = { _, _, _, _, _ -> }
) {
    val uriHandler = LocalUriHandler.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var loggedIn by remember(existing?.id, oauthConnected) { mutableStateOf(oauthConnected) }
    var name by remember { mutableStateOf(existing?.name ?: preset?.name ?: "") }
    var url by remember { mutableStateOf(existing?.url ?: preset?.url ?: "https://") }
    var headers by remember { mutableStateOf(existing?.headers ?: "") }
    // Client OAuth sendiri — untuk server yang tidak menerima pendaftaran otomatis (Canva, dll.).
    var clientId by remember { mutableStateOf(manual?.clientId ?: "") }
    var clientSecret by remember { mutableStateOf(manual?.clientSecret ?: "") }
    var redirects by remember { mutableStateOf(listOf(com.ninedroid.app.domain.agent.mcp.McpOAuth.REDIRECT_URI)) }
    var redirect by remember { mutableStateOf(manual?.redirectUri) }
    var showManual by remember { mutableStateOf(manual != null || preset?.auth == "client") }
    LaunchedEffect(Unit) { redirectOptions { opts -> redirects = opts; if (redirect == null) redirect = opts.first() } }
    val manualClient = clientId.trim().takeIf { it.isNotEmpty() }?.let {
        com.ninedroid.app.domain.agent.mcp.McpOAuth.ManualClient(it, clientSecret.trim().ifBlank { null }, redirect ?: redirects.first())
    }
    val login: () -> Unit = {
        // Mode otomatis menghapus client sendiri yang tersimpan; mode manual menyimpannya.
        onLoginManual(name, url, headers, if (showManual) manualClient else null) { uriHandler.openUri(it) }
    }
    val tools = remember(existing?.toolsJson) { ToolJson.decodeMcpTools(existing?.toolsJson) }
    val fmt = remember { SimpleDateFormat("d MMM, HH.mm", Locale("id", "ID")) }

    Sheet(
        title = existing?.name ?: "Server MCP",
        subtitle = "Transport Streamable HTTP · protokol 2025-06-18",
        onDismiss = onDismiss,
        footer = {
            PrimaryButton(
                if (existing == null) "Simpan & hubungkan" else "Simpan & sinkronkan",
                loading = syncing,
                enabled = url.length > 8,
                modifier = Modifier.fillMaxWidth(),
                onClick = { onSave(name, url, headers) }
            )
        }
    ) {
        SoftTextField(value = name, onValueChange = { name = it }, label = "Nama", placeholder = "GitHub, Notion, server internal…")
        SoftTextField(
            value = url, onValueChange = { url = it }, label = "URL endpoint", placeholder = "https://example.com/mcp",
            monospace = true, keyboardType = KeyboardType.Uri
        )
        SoftTextField(
            value = headers, onValueChange = { headers = it }, label = "Header",
            placeholder = "Authorization: Bearer xxx", singleLine = false, minLines = 2, monospace = true,
            supportingText = "Token disimpan di database lokal perangkat. Kosongkan bila memakai login OAuth."
        )
        FormGroup("Login OAuth") {
            Column(Modifier.background(NineColors.Surface, Radius.Panel).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (loggedIn) "Terhubung lewat OAuth. Token diperbarui otomatis."
                    else "Untuk server yang memakai login akun (Notion, Linear, Supabase, dll.). Browser akan terbuka, " +
                        "lalu kamu kembali ke 9droid otomatis setelah mengizinkan.",
                    style = MaterialTheme.typography.bodySmall,
                    color = NineColors.TertiaryText
                )
                preset?.guide?.let { g ->
                    Text(g, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText)
                }
                GhostButton(
                    if (showManual) "Pakai pendaftaran otomatis" else "Pakai Client ID sendiri",
                    onClick = { showManual = !showManual }, icon = NineIcons.Key, color = NineColors.TertiaryText
                )
                if (showManual) {
                    SoftTextField(value = clientId, onValueChange = { clientId = it }, label = "Client ID", monospace = true)
                    SoftTextField(
                        value = clientSecret, onValueChange = { clientSecret = it }, label = "Client secret (bila ada)", monospace = true,
                        supportingText = "Disimpan terenkripsi di HP ini."
                    )
                    Text("Daftarkan alamat redirect ini di portal developer penyedia:", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                    redirects.forEach { r ->
                        Row(
                            Modifier.fillMaxWidth().background(if (r == redirect) NineColors.Elevated else Color.Transparent, Radius.Field)
                                .clickable { redirect = r }.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(r, style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                                color = if (r == redirect) NineColors.PrimaryText else NineColors.TertiaryText, modifier = Modifier.weight(1f))
                            IconCircleButton(NineIcons.Copy, "Salin", { clipboard.setText(androidx.compose.ui.text.AnnotatedString(r)) }, size = 30.dp, iconSize = 13.dp)
                        }
                    }
                }
                if (loggedIn) {
                    com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SecondaryButton("Login ulang", icon = NineIcons.Refresh, onClick = login)
                        GhostButton("Logout", onClick = {
                            onLogout()
                            loggedIn = false
                        }, icon = NineIcons.Close, color = NineColors.TertiaryText)
                    }
                } else {
                    SecondaryButton(
                        "Login dengan OAuth",
                        icon = NineIcons.Key,
                        enabled = url.length > 8 && !syncing && (!showManual || manualClient != null),
                        loading = syncing,
                        modifier = Modifier.fillMaxWidth(),
                        onClick = login
                    )
                }
            }
        }
        if (existing != null) {
            FormGroup("Tool tersedia") {
                when {
                    syncing -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(14.dp), color = NineColors.SecondaryText, trackColor = Color.Transparent, strokeWidth = 1.5.dp)
                        Spacer(Modifier.width(10.dp))
                        Text("Menyinkronkan…", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                    }
                    existing.lastError != null -> Text("Error: ${existing.lastError}", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                    tools.isEmpty() -> Text("Belum ada tool. Ketuk sinkronkan.", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                }
                Column(Modifier.background(NineColors.Surface, Radius.Panel)) {
                    tools.forEachIndexed { i, t ->
                        if (i > 0) Divider(inset = 18.dp)
                        ListRow(
                            title = t.name,
                            subtitle = t.description.ifBlank { "—" },
                            subtitleMaxLines = 2,
                            trailing = { if (t.readOnly) Tag("read-only") },
                            horizontalPadding = 18.dp
                        )
                    }
                }
                if (existing.lastSyncAt > 0) {
                    Text("Sinkron terakhir ${fmt.format(Date(existing.lastSyncAt))}", style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
                }
                GhostButton("Sinkronkan ulang", onClick = onSync, icon = NineIcons.Refresh, color = NineColors.TertiaryText)
            }
        }
        if (onDelete != null) {
            GhostButton("Hapus server", onClick = onDelete, icon = NineIcons.Trash, color = NineColors.TertiaryText)
        }
    }
}

// ---------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------

@Preview(name = "Agents", widthDp = 390, heightDp = 1100, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun AgentsPreview() {
    NineDroidTheme {
        AgentConfigScreen(
            state = PreviewData.agentState,
            actions = AgentActions(newDraft = { PreviewData.agents.first() })
        )
    }
}

@Preview(name = "Agent form", widthDp = 390, heightDp = 2200, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun AgentFormPreview() {
    NineDroidTheme {
        AgentForm(
            initial = PreviewData.agents[1], isNew = false, canDelete = true, state = PreviewData.agentState,
            onDismiss = {}, onSave = {}, onDuplicate = {}, onSetDefault = {}, onDelete = {}
        )
    }
}

@Preview(name = "Custom tool form", widthDp = 390, heightDp = 1400, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun CustomToolPreview() {
    NineDroidTheme {
        CustomToolForm(
            existing = PreviewData.customTools.first(),
            onDismiss = {}, onSave = { _, _, _, _, _, _, _ -> }, onDelete = {}
        )
    }
}


data class McpEntry(
    val emoji: String, val name: String, val desc: String, val url: String, val auth: String,
    val guide: String? = null, val free: Boolean = true
)

/** Server MCP populer: sekali ketuk tersambung (login OAuth dibuka otomatis bila perlu). */
private val MCP_CATALOG = listOf(
    // Gratis, tanpa login
    McpEntry("📚", "Context7", "Dokumentasi library & framework terbaru untuk coding", "https://mcp.context7.com/mcp", "none"),
    McpEntry("🧭", "DeepWiki", "Tanya-jawab tentang repo GitHub publik mana pun", "https://mcp.deepwiki.com/mcp", "none"),
    McpEntry("☁️", "Cloudflare Docs", "Dokumentasi Cloudflare (Tunnel, DNS, Workers)", "https://docs.mcp.cloudflare.com/mcp", "none"),
    McpEntry("🪟", "Microsoft Learn", "Dokumentasi resmi Microsoft, Azure, .NET, Windows", "https://learn.microsoft.com/api/mcp", "none"),
    McpEntry("🟧", "AWS Knowledge", "Dokumentasi & panduan resmi AWS", "https://knowledge-mcp.global.api.aws", "none"),
    McpEntry("🔎", "Exa Search", "Pencarian web & kode untuk agent", "https://mcp.exa.ai/mcp", "none"),
    McpEntry("🧮", "Wolfram", "Hitungan, sains, data faktual (Wolfram|Alpha)", "https://agenttools.wolfram.com/mcp", "none"),
    McpEntry("🛡️", "Semgrep", "Pindai kode untuk celah keamanan", "https://mcp.semgrep.ai/mcp", "none"),
    McpEntry("🚀", "Astro Docs", "Dokumentasi framework web Astro", "https://mcp.docs.astro.build/mcp", "none"),
    McpEntry("📖", "GitMCP", "Dokumentasi repo GitHub mana pun (gitmcp.io)", "https://gitmcp.io/docs", "none"),
    McpEntry("🌐", "Find-A-Domain", "Cek ketersediaan nama domain", "https://api.findadomain.dev/mcp", "none"),
    // Akun gratis (login)
    McpEntry("🐙", "GitHub", "Issue, PR, repo & Actions (memakai token GitHub di 9droid)", "https://api.githubcopilot.com/mcp/", "github"),
    McpEntry("🤗", "Hugging Face", "Cari model, dataset & Spaces (login)", "https://huggingface.co/mcp", "oauth"),
    McpEntry("📝", "Notion", "Baca & tulis halaman/database Notion (login)", "https://mcp.notion.com/mcp", "oauth"),
    McpEntry("📐", "Linear", "Kelola issue & proyek Linear (login)", "https://mcp.linear.app/mcp", "oauth"),
    McpEntry("✅", "Todoist", "Tugas & proyek Todoist (login)", "https://ai.todoist.net/mcp", "oauth"),
    McpEntry("🗄️", "Supabase", "Database & proyek Supabase (login, paket gratis)", "https://mcp.supabase.com/mcp", "oauth"),
    McpEntry("🐘", "Neon", "Database Postgres Neon (login, paket gratis)", "https://mcp.neon.tech/mcp", "oauth"),
    McpEntry("▲", "Vercel", "Deploy & proyek Vercel (login, paket Hobby)", "https://mcp.vercel.com/", "oauth"),
    McpEntry("🌍", "Netlify", "Deploy situs Netlify (login, paket gratis)", "https://netlify-mcp.netlify.app/mcp", "oauth"),
    McpEntry("🧠", "Stack Overflow", "Cari jawaban Stack Overflow (login)", "https://mcp.stackoverflow.com", "oauth"),
    McpEntry("🟪", "Miro", "Papan Miro: sticky note, diagram (login)", "https://mcp.miro.com/", "oauth"),
    McpEntry("🎞️", "Gamma", "Buat presentasi & dokumen Gamma (login)", "https://mcp.gamma.app/mcp", "oauth"),
    McpEntry("🐞", "Sentry", "Lihat error & crash aplikasi dari Sentry (login)", "https://mcp.sentry.dev/mcp", "oauth"),
    McpEntry(
        "🎨", "Canva", "Buat & ubah desain Canva (pakai app Canva milikmu — gratis)", "https://api.canva.com/connect/v1/mcp", "client",
        guide = "Canva tidak menerima pendaftaran otomatis dari aplikasi baru. Sekali saja (gratis):\n" +
            "1. Buka canva.com/developers/apps → Create an app.\n" +
            "2. Outside Canva → Start integrating → nyalakan Canva MCP.\n" +
            "3. Credentials: salin Client ID, klik Generate secret lalu salin.\n" +
            "4. Redirect URLs: tempel alamat redirect di bawah (pilih yang https bila VPS Runner tersambung).\n" +
            "5. Isi Client ID & secret di sini, lalu Login dengan OAuth."
    ),
    McpEntry("💳", "Stripe", "Pembayaran, pelanggan & tagihan Stripe (login)", "https://mcp.stripe.com", "oauth", free = false)
)

@Composable
private fun McpCatalog(installed: Set<String>, onPick: (McpEntry) -> Unit, onDismiss: () -> Unit) {
    Sheet(title = "Katalog MCP", subtitle = "Sekali ketuk tersambung. Yang butuh login akan membuka halaman masuk.", onDismiss = onDismiss) {
        MCP_CATALOG.forEach { e ->
            val done = e.url.trimEnd('/') in installed || (e.name == "Canva" && "https://mcp.canva.com/mcp" in installed)
            ListRow(
                title = e.name,
                subtitle = e.desc + (if (e.auth == "none") " · gratis, tanpa login" else "") + if (done) " · sudah tersambung" else "",
                leading = {
                    Box(Modifier.size(40.dp).background(NineColors.Surface, Radius.Pill), contentAlignment = Alignment.Center) {
                        Text(e.emoji, style = MaterialTheme.typography.titleMedium)
                    }
                },
                trailing = { if (!done) Icon(NineIcons.Plus, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp)) },
                onClick = { if (!done) onPick(e) },
                horizontalPadding = 0.dp
            )
        }
        Text(
            "Google Drive & Gmail belum punya server MCP resmi yang bisa dipakai langsung; tambahkan server lain lewat Tambah.",
            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
        )
    }
}
