package com.ninedroid.app.ui.keys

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.local.entity.ApiKeyEntity
import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.data.model.RoutingStrategy
import com.ninedroid.app.data.repository.ProviderRepository
import com.ninedroid.app.ui.components.EmptyState
import com.ninedroid.app.ui.components.StatusChip
import com.ninedroid.app.ui.theme.MonoStyle
import com.ninedroid.app.ui.theme.NineIcons

private sealed interface KeyDialog {
    data class Provider(val existing: ProviderEntity?) : KeyDialog
    data class Key(val providerId: String, val existing: ApiKeyEntity?) : KeyDialog
    data class Group(val existing: GroupWithMembers?) : KeyDialog
    data class ConfirmDelete(val title: String, val onConfirm: () -> Unit) : KeyDialog
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyPoolEditorScreen(viewModel: KeyPoolViewModel) {
    val state by viewModel.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(0) }
    var dialog by remember { mutableStateOf<KeyDialog?>(null) }
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = { TopAppBar(title = { Text("Key Pool & Router") }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { dialog = if (tab == 0) KeyDialog.Provider(null) else KeyDialog.Group(null) },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(if (tab == 0) "Provider" else "Router Group") }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Provider & Key") })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Router Group") })
            }
            if (tab == 0) {
                ProvidersTab(
                    state = state,
                    onEditProvider = { dialog = KeyDialog.Provider(it) },
                    onDeleteProvider = { p ->
                        dialog = KeyDialog.ConfirmDelete("Hapus provider ${p.name} beserta semua key-nya?") {
                            viewModel.deleteProvider(p.id)
                        }
                    },
                    onToggleProvider = viewModel::toggleProvider,
                    onAddKey = { dialog = KeyDialog.Key(it, null) },
                    onEditKey = { dialog = KeyDialog.Key(it.providerId, it) },
                    onDeleteKey = { k ->
                        dialog = KeyDialog.ConfirmDelete("Hapus key ${k.alias}?") { viewModel.deleteKey(k.id) }
                    },
                    onToggleKey = viewModel::toggleKey,
                    onTestKey = viewModel::testKey
                )
            } else {
                GroupsTab(
                    state = state,
                    onEdit = { dialog = KeyDialog.Group(it) },
                    onDelete = { g ->
                        dialog = KeyDialog.ConfirmDelete("Hapus router group ${g.group.name}?") {
                            viewModel.deleteGroup(g.group.id)
                        }
                    }
                )
            }
        }
    }

    when (val d = dialog) {
        is KeyDialog.Provider -> ProviderDialog(
            existing = d.existing,
            onDismiss = { dialog = null },
            onSave = { name, type, url, model, headers, enabled ->
                viewModel.saveProvider(d.existing?.id, name, type, url, model, headers, enabled)
                dialog = null
            }
        )
        is KeyDialog.Key -> KeyEditDialog(
            existing = d.existing,
            onDismiss = { dialog = null },
            onSave = { alias, secret, model, priority ->
                viewModel.saveKey(d.providerId, d.existing?.id, alias, secret, model, priority)
                dialog = null
            }
        )
        is KeyDialog.Group -> GroupDialog(
            existing = d.existing,
            allKeys = state.allKeys,
            providerNames = state.providerNames,
            onDismiss = { dialog = null },
            onSave = { name, strategy, retries, cooldown, keys ->
                viewModel.saveGroup(d.existing?.group?.id, name, strategy, retries, cooldown, keys)
                dialog = null
            }
        )
        is KeyDialog.ConfirmDelete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Konfirmasi") },
            text = { Text(d.title) },
            confirmButton = {
                TextButton(onClick = {
                    d.onConfirm()
                    dialog = null
                }) { Text("Hapus", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Batal") } }
        )
        null -> Unit
    }
}

@Composable
private fun ProvidersTab(
    state: KeyPoolState,
    onEditProvider: (ProviderEntity) -> Unit,
    onDeleteProvider: (ProviderEntity) -> Unit,
    onToggleProvider: (ProviderEntity) -> Unit,
    onAddKey: (String) -> Unit,
    onEditKey: (ApiKeyEntity) -> Unit,
    onDeleteKey: (ApiKeyEntity) -> Unit,
    onToggleKey: (ApiKeyEntity) -> Unit,
    onTestKey: (ApiKeyEntity) -> Unit
) {
    if (state.providers.isEmpty()) {
        EmptyState(
            icon = NineIcons.KeyPool,
            title = "Belum ada provider",
            message = "Tambahkan OpenAI, Anthropic, Gemini, DeepSeek, Groq, OpenRouter, atau endpoint " +
                "OpenAI-compatible kustom. API key dienkripsi dengan Android Keystore.",
            modifier = Modifier.padding(top = 32.dp)
        )
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(state.providers, key = { it.provider.id }) { pw ->
            val p = pw.provider
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                shape = RoundedCornerShape(18.dp)
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                "${p.type.displayName} · ${p.defaultModel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                p.baseUrl,
                                style = MonoStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(checked = p.enabled, onCheckedChange = { onToggleProvider(p) })
                    }
                    Row {
                        TextButton(onClick = { onAddKey(p.id) }) {
                            Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Key")
                        }
                        TextButton(onClick = { onEditProvider(p) }) { Text("Edit") }
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { onDeleteProvider(p) }) {
                            Icon(Icons.Filled.Delete, "Hapus provider", tint = MaterialTheme.colorScheme.error)
                        }
                    }
                    if (pw.keys.isEmpty()) {
                        Text(
                            "Belum ada key untuk provider ini.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    pw.keys.forEach { k ->
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        KeyRowItem(k, onEditKey, onDeleteKey, onToggleKey, onTestKey)
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyRowItem(
    k: ApiKeyEntity,
    onEdit: (ApiKeyEntity) -> Unit,
    onDelete: (ApiKeyEntity) -> Unit,
    onToggle: (ApiKeyEntity) -> Unit,
    onTest: (ApiKeyEntity) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(k.alias, style = MaterialTheme.typography.titleSmall)
                Spacer(Modifier.width(8.dp))
                StatusChip(k.status)
            }
            Text(
                k.maskedKey + "  ·  prioritas ${k.priority}" + (k.modelOverride?.let { "  ·  $it" } ?: ""),
                style = MonoStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = { onTest(k) }) { Icon(Icons.Filled.NetworkCheck, "Test") }
        IconButton(onClick = { onEdit(k) }) { Icon(Icons.Filled.Edit, "Edit") }
        Switch(
            checked = k.status != KeyStatus.DISABLED,
            onCheckedChange = { onToggle(k) },
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        IconButton(onClick = { onDelete(k) }) { Icon(Icons.Filled.Delete, "Hapus") }
    }
}

@Composable
private fun GroupsTab(
    state: KeyPoolState,
    onEdit: (GroupWithMembers) -> Unit,
    onDelete: (GroupWithMembers) -> Unit
) {
    val keyMap = state.allKeys.associateBy { it.id }
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                "Router Group menggabungkan key dari satu atau beberapa provider. Group tanpa anggota " +
                    "otomatis memakai seluruh key aktif berdasarkan prioritas.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        items(state.groups, key = { it.group.id }) { g ->
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.clickable { onEdit(g) }
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(NineIcons.RouterHub, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(g.group.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onDelete(g) }) { Icon(Icons.Filled.Delete, "Hapus") }
                    }
                    Text(
                        "${g.group.strategy.displayName} · retry ${g.group.maxRetries}x · cooldown ${g.group.cooldownSeconds}s",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                    if (g.keyIds.isEmpty()) {
                        Text("Semua key aktif (otomatis)", style = MaterialTheme.typography.bodySmall)
                    } else {
                        g.keyIds.forEachIndexed { i, id ->
                            val k = keyMap[id] ?: return@forEachIndexed
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "${i + 1}. ${k.alias} · ${state.providerNames[k.providerId] ?: "?"}",
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.weight(1f)
                                )
                                StatusChip(k.status)
                            }
                        }
                    }
                }
            }
        }
    }
}

// =====================================================================
// Dialogs
// =====================================================================

@Composable
private fun ProviderDialog(
    existing: ProviderEntity?,
    onDismiss: () -> Unit,
    onSave: (String, ProviderType, String, String, String, Boolean) -> Unit
) {
    var type by remember { mutableStateOf(existing?.type ?: ProviderType.OPENAI) }
    var name by remember { mutableStateOf(existing?.name ?: type.displayName) }
    var url by remember { mutableStateOf(existing?.baseUrl ?: type.defaultBaseUrl) }
    var model by remember { mutableStateOf(existing?.defaultModel ?: type.defaultModel) }
    var headers by remember {
        mutableStateOf(ProviderRepository.headersToLines(ProviderRepository.decodeHeaders(existing?.customHeadersJson)))
    }
    var typeMenu by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Tambah Provider" else "Edit Provider") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 520.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("Preset", style = MaterialTheme.typography.labelMedium)
                Box {
                    OutlinedButton(onClick = { typeMenu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(type.displayName, modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.ArrowDropDown, null)
                    }
                    DropdownMenu(expanded = typeMenu, onDismissRequest = { typeMenu = false }) {
                        ProviderType.entries.forEach { t ->
                            DropdownMenuItem(
                                text = { Text(t.displayName) },
                                onClick = {
                                    val oldType = type
                                    type = t
                                    if (name.isBlank() || name == oldType.displayName) name = t.displayName
                                    if (url.isBlank() || url == oldType.defaultBaseUrl) url = t.defaultBaseUrl
                                    if (model.isBlank() || model == oldType.defaultModel) model = t.defaultModel
                                    typeMenu = false
                                }
                            )
                        }
                    }
                }
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nama") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Base URL") },
                    placeholder = { Text("https://host/v1") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(value = model, onValueChange = { model = it }, label = { Text("Model ID default") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = headers,
                    onValueChange = { headers = it },
                    label = { Text("Custom headers (satu per baris)") },
                    placeholder = { Text("X-Org-Id: abc123") },
                    minLines = 2,
                    textStyle = MonoStyle,
                    modifier = Modifier.fillMaxWidth()
                )
                if (type == ProviderType.CUSTOM) {
                    Text(
                        "Endpoint custom harus kompatibel OpenAI (/chat/completions dengan SSE).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, type, url, model, headers, existing?.enabled ?: true) }) { Text("Simpan") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}

@Composable
private fun KeyEditDialog(
    existing: ApiKeyEntity?,
    onDismiss: () -> Unit,
    onSave: (String, String, String, Int) -> Unit
) {
    var alias by remember { mutableStateOf(existing?.alias ?: "") }
    var secret by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(existing?.modelOverride ?: "") }
    var priority by remember { mutableStateOf((existing?.priority ?: 0).toString()) }
    var visible by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Tambah API Key" else "Edit API Key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = alias, onValueChange = { alias = it },
                    label = { Text("Alias") }, placeholder = { Text("mis. personal-1") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = secret,
                    onValueChange = { secret = it },
                    label = { Text(if (existing == null) "API Key" else "API Key baru (kosongkan jika tetap)") },
                    singleLine = true,
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton(onClick = { visible = !visible }) {
                            Icon(if (visible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, "Tampilkan")
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = model, onValueChange = { model = it },
                    label = { Text("Model override (opsional)") },
                    singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = priority,
                    onValueChange = { v -> priority = v.filter { it.isDigit() }.take(3) },
                    label = { Text("Prioritas (0 = tertinggi)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                existing?.let {
                    Text(
                        "Key tersimpan: ${it.maskedKey}",
                        style = MonoStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(alias, secret, model, priority.toIntOrNull() ?: 0) }) { Text("Simpan") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}

@Composable
private fun GroupDialog(
    existing: GroupWithMembers?,
    allKeys: List<ApiKeyEntity>,
    providerNames: Map<String, String>,
    onDismiss: () -> Unit,
    onSave: (String, RoutingStrategy, Int, Int, List<String>) -> Unit
) {
    var name by remember { mutableStateOf(existing?.group?.name ?: "") }
    var strategy by remember { mutableStateOf(existing?.group?.strategy ?: RoutingStrategy.PRIORITY) }
    var retries by remember { mutableFloatStateOf((existing?.group?.maxRetries ?: 3).toFloat()) }
    var cooldown by remember { mutableStateOf((existing?.group?.cooldownSeconds ?: 60).toString()) }
    val selected = remember { mutableStateListOf<String>().apply { addAll(existing?.keyIds.orEmpty()) } }
    val keyMap = allKeys.associateBy { it.id }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Router Group baru" else "Edit Router Group") },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Nama group") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Strategi routing", style = MaterialTheme.typography.labelLarge)
                RoutingStrategy.entries.forEach { s ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { strategy = s }
                    ) {
                        RadioButton(selected = strategy == s, onClick = { strategy = s })
                        Column {
                            Text(s.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(s.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                Text("Max fallback retry: ${retries.toInt()}", style = MaterialTheme.typography.labelLarge)
                Slider(value = retries, onValueChange = { retries = it }, valueRange = 0f..10f, steps = 9)
                OutlinedTextField(
                    value = cooldown,
                    onValueChange = { v -> cooldown = v.filter { it.isDigit() }.take(4) },
                    label = { Text("Cooldown default rate-limit (detik)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                HorizontalDivider()
                Text("Anggota & urutan prioritas", style = MaterialTheme.typography.labelLarge)
                if (selected.isEmpty()) {
                    Text(
                        "Tidak ada anggota dipilih → memakai semua key aktif.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                selected.toList().forEachIndexed { index, id ->
                    val k = keyMap[id] ?: return@forEachIndexed
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${index + 1}. ${k.alias} · ${providerNames[k.providerId] ?: "?"}",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodySmall
                        )
                        IconButton(
                            onClick = { if (index > 0) { selected.removeAt(index); selected.add(index - 1, id) } },
                            enabled = index > 0,
                            modifier = Modifier.size(32.dp)
                        ) { Icon(Icons.Filled.KeyboardArrowUp, "Naik") }
                        IconButton(
                            onClick = { if (index < selected.lastIndex) { selected.removeAt(index); selected.add(index + 1, id) } },
                            enabled = index < selected.lastIndex,
                            modifier = Modifier.size(32.dp)
                        ) { Icon(Icons.Filled.KeyboardArrowDown, "Turun") }
                    }
                }
                HorizontalDivider()
                Text("Pilih key", style = MaterialTheme.typography.labelLarge)
                if (allKeys.isEmpty()) {
                    Text("Belum ada API key.", style = MaterialTheme.typography.bodySmall)
                }
                allKeys.forEach { k ->
                    val checked = k.id in selected
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { if (checked) selected.remove(k.id) else selected.add(k.id) }
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { on -> if (on) selected.add(k.id) else selected.remove(k.id) }
                        )
                        Column(Modifier.weight(1f)) {
                            Text(k.alias, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                providerNames[k.providerId] ?: "?",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        StatusChip(k.status)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(name, strategy, retries.toInt(), cooldown.toIntOrNull() ?: 60, selected.toList())
            }) { Text("Simpan") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Batal") } }
    )
}
