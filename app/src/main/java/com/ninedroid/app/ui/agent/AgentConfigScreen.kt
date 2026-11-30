package com.ninedroid.app.ui.agent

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ninedroid.app.data.local.entity.AgentProfileEntity
import com.ninedroid.app.data.local.entity.RouterGroupEntity
import com.ninedroid.app.ui.components.SectionTitle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AgentConfigScreen(viewModel: AgentConfigViewModel) {
    val state by viewModel.state.collectAsState()
    var editing by remember { mutableStateOf<AgentProfileEntity?>(null) }
    var confirmDelete by remember { mutableStateOf<AgentProfileEntity?>(null) }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = { TopAppBar(title = { Text("Profil Agent") }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { editing = viewModel.newDraft() },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("Agent") }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(state.agents, key = { it.id }) { agent ->
                val group = state.groups.firstOrNull { it.id == agent.routerGroupId }
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { editing = agent },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(agent.emoji, style = MaterialTheme.typography.headlineSmall)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(agent.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "Router: ${group?.name ?: "Semua key"} · ${agent.toolList().size} tool · " +
                                        "maks ${agent.maxIterations} iterasi · T ${"%.1f".format(agent.temperature)}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = { viewModel.setDefault(agent.id) }) {
                                Icon(
                                    if (agent.isDefault) Icons.Filled.Star else Icons.Filled.StarBorder,
                                    "Jadikan default",
                                    tint = if (agent.isDefault) MaterialTheme.colorScheme.tertiary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Text(
                            agent.systemPrompt,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        Row {
                            TextButton(onClick = { viewModel.duplicate(agent) }) {
                                Icon(Icons.Filled.ContentCopy, null)
                                Spacer(Modifier.width(6.dp))
                                Text("Duplikat")
                            }
                            Spacer(Modifier.weight(1f))
                            IconButton(onClick = { confirmDelete = agent }, enabled = state.agents.size > 1) {
                                Icon(Icons.Filled.Delete, "Hapus")
                            }
                        }
                    }
                }
            }
        }
    }

    editing?.let { draft ->
        AgentEditor(
            initial = draft,
            groups = state.groups,
            tools = state.tools,
            onDismiss = { editing = null },
            onSave = {
                viewModel.save(it)
                editing = null
            }
        )
    }

    confirmDelete?.let { a ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Hapus agent?") },
            text = { Text("Profil \"${a.name}\" akan dihapus. Riwayat chat tetap tersimpan.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(a.id)
                    confirmDelete = null
                }) { Text("Hapus", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Batal") } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AgentEditor(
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
    var groupMenu by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Scaffold(
                topBar = {
                    TopAppBar(
                        navigationIcon = {
                            IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Kembali") }
                        },
                        title = { Text("Konfigurasi Agent") },
                        actions = {
                            TextButton(onClick = {
                                onSave(
                                    initial.copy(
                                        name = name.ifBlank { "Agent" },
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
                            }) { Text("Simpan") }
                        }
                    )
                }
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .imePadding()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(
                            value = emoji, onValueChange = { emoji = it },
                            label = { Text("Ikon") }, singleLine = true,
                            modifier = Modifier.width(84.dp)
                        )
                        OutlinedTextField(
                            value = name, onValueChange = { name = it },
                            label = { Text("Nama agent") }, singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it },
                        label = { Text("System prompt / persona") },
                        minLines = 5,
                        maxLines = 14,
                        modifier = Modifier.fillMaxWidth()
                    )

                    SectionTitle("Router Group")
                    Box {
                        OutlinedButton(onClick = { groupMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                groups.firstOrNull { it.id == groupId }?.let { "${it.name} · ${it.strategy.displayName}" }
                                    ?: "Semua key aktif (prioritas)",
                                modifier = Modifier.weight(1f)
                            )
                            Icon(Icons.Filled.ArrowDropDown, null)
                        }
                        DropdownMenu(expanded = groupMenu, onDismissRequest = { groupMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Semua key aktif (prioritas)") },
                                onClick = { groupId = null; groupMenu = false }
                            )
                            groups.forEach { g ->
                                DropdownMenuItem(
                                    text = { Text("${g.name} · ${g.strategy.displayName}") },
                                    onClick = { groupId = g.id; groupMenu = false }
                                )
                            }
                        }
                    }

                    SectionTitle("Tools yang diaktifkan")
                    tools.forEach { t ->
                        val checked = t.name in enabled
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { if (checked) enabled.remove(t.name) else enabled.add(t.name) }
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { on -> if (on) enabled.add(t.name) else enabled.remove(t.name) }
                            )
                            Column(Modifier.weight(1f)) {
                                Text("${t.displayName}  ·  ${t.name}", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    t.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    SectionTitle("Parameter loop")
                    Text("Max iterasi tool-calling: ${iterations.toInt()}", style = MaterialTheme.typography.labelLarge)
                    Slider(value = iterations, onValueChange = { iterations = it }, valueRange = 1f..20f, steps = 18)
                    Text("Temperature: ${"%.2f".format(temperature)}", style = MaterialTheme.typography.labelLarge)
                    Slider(value = temperature, onValueChange = { temperature = it }, valueRange = 0f..2f)
                    OutlinedTextField(
                        value = maxTokens,
                        onValueChange = { v -> maxTokens = v.filter { it.isDigit() }.take(6) },
                        label = { Text("Max output token per iterasi") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Jadikan agent default", modifier = Modifier.weight(1f))
                        Switch(checked = isDefault, onCheckedChange = { isDefault = it })
                    }
                    Spacer(Modifier.padding(24.dp))
                }
            }
        }
    }
}
