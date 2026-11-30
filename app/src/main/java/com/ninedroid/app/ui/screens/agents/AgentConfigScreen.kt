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
import androidx.compose.material3.Icon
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.ui.components.ChoiceRow
import com.ninedroid.app.ui.components.ConfirmDialog
import com.ninedroid.app.ui.components.Divider
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.IconCircleButton
import com.ninedroid.app.ui.components.ListRow
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.ScreenHeader
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.StepperRow
import com.ninedroid.app.ui.components.SwitchRow
import com.ninedroid.app.ui.components.Tag
import com.ninedroid.app.ui.screens.PreviewData
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius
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

    LazyColumn(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround),
        contentPadding = PaddingValues(bottom = 40.dp)
    ) {
        item {
            ScreenHeader(
                title = "Agents",
                subtitle = "Persona, router, dan tool untuk tiap tugas",
                actions = { IconCircleButton(NineIcons.Plus, "Agent baru", { editing = newDraft() }) }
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
                    onClick = { editing = agent }
                )
            }
        }
        item {
            Text(
                "Ketuk agent untuk mengubah persona, memilih router group, dan mengatur tool.",
                style = MaterialTheme.typography.bodySmall,
                color = NineColors.FaintText,
                modifier = Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 20.dp)
            )
        }
    }

    editing?.let { draft ->
        val isNew = state.agents.none { it.id == draft.id }
        AgentForm(
            initial = draft,
            isNew = isNew,
            canDelete = !isNew && state.agents.size > 1,
            groups = state.groups,
            tools = state.tools,
            onDismiss = { editing = null },
            onSave = {
                onSave(it)
                editing = null
            },
            onDuplicate = {
                onDuplicate(draft)
                editing = null
            },
            onSetDefault = { onSetDefault(draft.id) },
            onDelete = {
                deleting = draft
                editing = null
            }
        )
    }
    deleting?.let { a ->
        ConfirmDialog(
            title = "Hapus ${a.name}?",
            message = "Profil agent dihapus. Riwayat chat tetap tersimpan.",
            confirmLabel = "Hapus",
            onConfirm = {
                onDelete(a.id)
                deleting = null
            },
            onDismiss = { deleting = null }
        )
    }
}

@Composable
private fun AgentForm(
    initial: AgentProfileEntity,
    isNew: Boolean,
    canDelete: Boolean,
    groups: List<RouterGroupEntity>,
    tools: List<ToolInfo>,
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
    var iterations by remember(initial.id) { mutableFloatStateOf(initial.maxIterations.toFloat()) }
    var temperature by remember(initial.id) { mutableFloatStateOf(initial.temperature) }
    var maxTokens by remember(initial.id) { mutableStateOf(initial.maxTokens.toString()) }
    var isDefault by remember(initial.id) { mutableStateOf(initial.isDefault) }
    val enabled = remember(initial.id) { mutableStateListOf<String>().apply { addAll(initial.toolList()) } }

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
                            enabledTools = enabled.joinToString(","),
                            maxIterations = iterations.toInt(),
                            temperature = temperature,
                            maxTokens = (maxTokens.toIntOrNull() ?: 4096).coerceIn(256, 200_000),
                            isDefault = isDefault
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

        Group("Router") {
            ChoiceRow(
                title = "Semua key aktif",
                subtitle = "Fallback berdasarkan prioritas",
                selected = groupId == null,
                onClick = { groupId = null }
            )
            groups.forEach { g ->
                ChoiceRow(
                    title = g.name,
                    subtitle = g.strategy.displayName,
                    selected = groupId == g.id,
                    onClick = { groupId = g.id }
                )
            }
        }

        Group("Tools") {
            Column(Modifier.background(NineColors.Surface, Radius.Panel)) {
                tools.forEachIndexed { i, t ->
                    if (i > 0) Divider(inset = 18.dp)
                    SwitchRow(
                        title = t.displayName,
                        subtitle = t.description,
                        checked = t.name in enabled,
                        onCheckedChange = { on -> if (on) enabled.add(t.name) else enabled.remove(t.name) },
                        horizontalPadding = 18.dp
                    )
                }
            }
        }

        Group("Perilaku") {
            Column(Modifier.background(NineColors.Surface, Radius.Panel)) {
                StepperRow(
                    "Iterasi maksimum", "Batas loop tool-calling",
                    iterations, { iterations = it }, 1f..20f, 1f, horizontalPadding = 18.dp
                )
                Divider(inset = 18.dp)
                StepperRow(
                    "Temperature", "Rendah = presisi, tinggi = kreatif",
                    temperature, { temperature = Math.round(it * 10f) / 10f }, 0f..2f, 0.1f,
                    format = { String.format(Locale.US, "%.1f", it) }, horizontalPadding = 18.dp
                )
                Divider(inset = 18.dp)
                SwitchRow(
                    title = "Agent default",
                    subtitle = "Dipakai saat chat baru dibuka",
                    checked = isDefault,
                    onCheckedChange = { isDefault = it },
                    horizontalPadding = 18.dp
                )
            }
            SoftTextField(
                value = maxTokens,
                onValueChange = { v -> maxTokens = v.filter { it.isDigit() }.take(6) },
                label = "Token output maksimum",
                keyboardType = KeyboardType.Number,
                modifier = Modifier.padding(top = 10.dp)
            )
        }

        if (!isNew) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GhostButton("Duplikat", onClick = onDuplicate, icon = NineIcons.Copy, color = NineColors.TertiaryText)
                if (canDelete) GhostButton("Hapus", onClick = onDelete, icon = NineIcons.Trash, color = NineColors.TertiaryText)
            }
        }
    }
}

@Composable
private fun Group(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText, modifier = Modifier.padding(bottom = 6.dp))
        content()
    }
}

@Preview(name = "Agents", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun AgentsPreview() {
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
            initial = PreviewData.agents[1], isNew = false, canDelete = true,
            groups = PreviewData.groups, tools = PreviewData.tools,
            onDismiss = {}, onSave = {}, onDuplicate = {}, onSetDefault = {}, onDelete = {}
        )
    }
}
