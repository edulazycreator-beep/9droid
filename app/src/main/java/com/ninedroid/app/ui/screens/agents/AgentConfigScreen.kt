package com.ninedroid.app.ui.screens.agents

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.ui.components.FullScreenSheet
import com.ninedroid.app.ui.components.Hairline
import com.ninedroid.app.ui.components.InlineMetric
import com.ninedroid.app.ui.components.InverseBannerButton
import com.ninedroid.app.ui.components.NumberStepper
import com.ninedroid.app.ui.components.ScreenTopBar
import com.ninedroid.app.ui.components.SectionLabel
import com.ninedroid.app.ui.components.SharpCard
import com.ninedroid.app.ui.components.SharpConfirmDialog
import com.ninedroid.app.ui.components.SharpTextField
import com.ninedroid.app.ui.components.SquareChoiceRow
import com.ninedroid.app.ui.components.SquareIconButton
import com.ninedroid.app.ui.components.SquareTextButton
import com.ninedroid.app.ui.components.ToggleRow
import com.ninedroid.app.ui.screens.PreviewData
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.SharpShape
import com.ninedroid.app.ui.theme.tabular
import java.util.Locale

@Composable
fun AgentConfigRoute(viewModel: AgentConfigViewModel) {
    val state by viewModel.state.collectAsState()
    AgentConfigScreen(
        state = state,
        newDraft = viewModel::newDraft,
        onSave = viewModel::save,
        onDelete = viewModel::delete,
        onSetDefault = viewModel::setDefault,
        onDuplicate = viewModel::duplicate
    )
}

@Composable
fun AgentConfigScreen(
    state: AgentConfigState,
    newDraft: () -> AgentProfileEntity,
    onSave: (AgentProfileEntity) -> Unit,
    onDelete: (String) -> Unit,
    onSetDefault: (String) -> Unit,
    onDuplicate: (AgentProfileEntity) -> Unit
) {
    var editing by remember { mutableStateOf<AgentProfileEntity?>(null) }
    var deleting by remember { mutableStateOf<AgentProfileEntity?>(null) }

    Column(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
    ) {
        ScreenTopBar(
            title = "Agents",
            subtitle = "${state.agents.size} PROFIL · ${state.tools.size} BUILT-IN TOOLS",
            actions = {
                SquareIconButton(NineIcons.Plus, "Agent baru", { editing = newDraft() })
            }
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = NineSpacing.ScreenH, vertical = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(state.agents, key = { it.id }) { agent ->
                AgentCard(
                    agent = agent,
                    groupName = state.groups.firstOrNull { it.id == agent.routerGroupId }?.name,
                    onEdit = { editing = agent },
                    onSetDefault = { onSetDefault(agent.id) },
                    onDuplicate = { onDuplicate(agent) },
                    onDelete = { deleting = agent },
                    canDelete = state.agents.size > 1
                )
            }
            item {
                InverseBannerButton(
                    text = "Buat profil agent",
                    supportingText = "Persona, router group, dan tool sendiri",
                    icon = NineIcons.Plus,
                    onClick = { editing = newDraft() },
                    modifier = Modifier.padding(top = 8.dp)
                )
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    editing?.let { draft ->
        AgentForm(
            initial = draft,
            groups = state.groups,
            tools = state.tools,
            onDismiss = { editing = null },
            onSave = {
                onSave(it)
                editing = null
            }
        )
    }
    deleting?.let { a ->
        SharpConfirmDialog(
            title = "Hapus agent?",
            message = "Profil \"${a.name}\" akan dihapus. Riwayat chat tetap tersimpan.",
            confirmLabel = "Hapus profil",
            onConfirm = {
                onDelete(a.id)
                deleting = null
            },
            onDismiss = { deleting = null }
        )
    }
}

@Composable
private fun AgentCard(
    agent: AgentProfileEntity,
    groupName: String?,
    onEdit: () -> Unit,
    onSetDefault: () -> Unit,
    onDuplicate: () -> Unit,
    onDelete: () -> Unit,
    canDelete: Boolean
) {
    SharpCard(onClick = onEdit, contentPadding = PaddingValues(0.dp), verticalArrangement = Arrangement.Top) {
        Column(
            Modifier.padding(start = 18.dp, end = 18.dp, top = 18.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(40.dp)
                        .border(1.dp, NineColors.Hairline, SharpShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(agent.emoji, style = MaterialTheme.typography.titleLarge)
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(agent.name, style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
                    Text(
                        "ROUTER · ${(groupName ?: "Semua key aktif").uppercase()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = NineColors.MutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (agent.isDefault) {
                    Text(
                        "DEFAULT",
                        style = MaterialTheme.typography.labelSmall,
                        color = NineColors.InverseText,
                        modifier = Modifier
                            .background(NineColors.InverseGround, SharpShape)
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            Text(
                agent.systemPrompt,
                style = MaterialTheme.typography.bodyMedium,
                color = NineColors.SecondaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                InlineMetric("Tools", agent.toolList().size.toString())
                InlineMetric("Iterasi", agent.maxIterations.toString())
                InlineMetric("Temp", String.format(Locale.US, "%.1f", agent.temperature))
                InlineMetric("Max tok", agent.maxTokens.toString())
            }
        }
        Hairline()
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            if (!agent.isDefault) SquareTextButton("Jadikan default", onClick = onSetDefault, icon = NineIcons.Star)
            SquareTextButton("Duplikat", onClick = onDuplicate, icon = NineIcons.Copy)
            Spacer(Modifier.weight(1f))
            SquareTextButton("Hapus", onClick = onDelete, icon = NineIcons.Trash, enabled = canDelete, color = NineColors.MutedText)
        }
    }
}

@Composable
private fun AgentForm(
    initial: AgentProfileEntity,
    groups: List<RouterGroupEntity>,
    tools: List<ToolInfo>,
    onDismiss: () -> Unit,
    onSave: (AgentProfileEntity) -> Unit
) {
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var emoji by remember(initial.id) { mutableStateOf(initial.emoji) }
    var prompt by remember(initial.id) { mutableStateOf(initial.systemPrompt) }
    var groupId by remember(initial.id) { mutableStateOf(initial.routerGroupId) }
    var iterations by remember(initial.id) { mutableFloatStateOf(initial.maxIterations.toFloat()) }
    var temperature by remember(initial.id) { mutableFloatStateOf(initial.temperature) }
    var maxTokens by remember(initial.id) { mutableStateOf(initial.maxTokens.toString()) }
    var isDefault by remember(initial.id) { mutableStateOf(initial.isDefault) }
    val enabled = remember(initial.id) { mutableStateListOf<String>().apply { addAll(initial.toolList()) } }

    FullScreenSheet(
        title = "Konfigurasi agent",
        subtitle = name.uppercase().ifBlank { "AGENT" },
        onDismiss = onDismiss,
        footer = {
            InverseBannerButton(
                text = "Simpan konfigurasi",
                supportingText = "${enabled.size} tool · maks ${iterations.toInt()} iterasi",
                icon = NineIcons.Check,
                enabled = name.isNotBlank() && prompt.isNotBlank(),
                onClick = {
                    onSave(
                        initial.copy(
                            name = name.trim(),
                            emoji = emoji.ifBlank { "🤖" }.take(4),
                            systemPrompt = prompt,
                            routerGroupId = groupId,
                            enabledTools = enabled.joinToString(","),
                            maxIterations = iterations.toInt(),
                            temperature = temperature,
                            maxTokens = (maxTokens.toIntOrNull() ?: 4096).coerceIn(256, 200_000),
                            isDefault = isDefault
                        )
                    )
                }
            )
        }
    ) {
        SectionLabel("Identitas")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SharpTextField(value = emoji, onValueChange = { emoji = it }, label = "Ikon", modifier = Modifier.width(88.dp))
            SharpTextField(value = name, onValueChange = { name = it }, label = "Nama agent", modifier = Modifier.weight(1f))
        }
        SharpTextField(
            value = prompt,
            onValueChange = { prompt = it },
            label = "System prompt / persona",
            singleLine = false,
            minLines = 5,
            maxLines = 14,
            supportingText = "Tanggal perangkat & daftar tool aktif ditambahkan otomatis."
        )

        SectionLabel("Router group")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SquareChoiceRow(
                title = "Semua key aktif",
                subtitle = "Priority fallback lintas seluruh provider",
                selected = groupId == null,
                onClick = { groupId = null }
            )
            groups.forEach { g ->
                SquareChoiceRow(
                    title = g.name,
                    subtitle = "${g.strategy.displayName} · retry ${g.maxRetries} · cooldown ${g.cooldownSeconds}s",
                    selected = groupId == g.id,
                    onClick = { groupId = g.id }
                )
            }
        }

        SectionLabel("Built-in tools")
        Column(
            Modifier
                .fillMaxWidth()
                .border(1.dp, NineColors.Hairline, SharpShape)
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            tools.forEachIndexed { i, t ->
                if (i > 0) Hairline()
                ToggleRow(
                    title = t.displayName,
                    subtitle = "${t.name} — ${t.description}",
                    checked = t.name in enabled,
                    onCheckedChange = { on -> if (on) enabled.add(t.name) else enabled.remove(t.name) }
                )
            }
        }

        SectionLabel("Loop ReAct")
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberStepper(
                label = "Max iterasi",
                value = iterations, onValueChange = { iterations = it },
                range = 1f..20f, step = 1f,
                modifier = Modifier.weight(1f)
            )
            NumberStepper(
                label = "Temperature",
                value = temperature, onValueChange = { temperature = (Math.round(it * 10f) / 10f) },
                range = 0f..2f, step = 0.1f,
                format = { String.format(Locale.US, "%.1f", it) },
                modifier = Modifier.weight(1f)
            )
        }
        SharpTextField(
            value = maxTokens,
            onValueChange = { v -> maxTokens = v.filter { it.isDigit() }.take(6) },
            label = "Max output token per iterasi",
            keyboardType = KeyboardType.Number,
            supportingText = "Batas global iterasi diatur di Settings."
        )
        Box(
            Modifier
                .fillMaxWidth()
                .border(1.dp, NineColors.Hairline, SharpShape)
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            ToggleRow(
                title = "Agent default",
                subtitle = "Dipakai saat membuka chat baru",
                checked = isDefault,
                onCheckedChange = { isDefault = it }
            )
        }
        Text(
            "ID ${initial.id.take(8)}",
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = NineColors.MutedText
        )
    }
}

// ---------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------

@Preview(name = "Agents", widthDp = 390, heightDp = 1100, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun AgentConfigPreview() {
    NineDroidTheme {
        AgentConfigScreen(
            state = PreviewData.agentState,
            newDraft = { PreviewData.agents.first() },
            onSave = {}, onDelete = {}, onSetDefault = {}, onDuplicate = {}
        )
    }
}

@Preview(name = "Agent form", widthDp = 390, heightDp = 1800, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun AgentFormPreview() {
    NineDroidTheme {
        AgentForm(
            initial = PreviewData.agents[1],
            groups = PreviewData.groups,
            tools = PreviewData.tools,
            onDismiss = {},
            onSave = {}
        )
    }
}
