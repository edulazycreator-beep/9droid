package com.ninedroid.app.ui.screens.keys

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.local.entity.ApiKeyEntity
import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.data.model.RoutingStrategy
import com.ninedroid.app.data.repository.ProviderRepository
import com.ninedroid.app.ui.components.FullScreenSheet
import com.ninedroid.app.ui.components.Hairline
import com.ninedroid.app.ui.components.InverseBannerButton
import com.ninedroid.app.ui.components.KeyBadge
import com.ninedroid.app.ui.components.NumberStepper
import com.ninedroid.app.ui.components.ProviderGlyph
import com.ninedroid.app.ui.components.ScreenTopBar
import com.ninedroid.app.ui.components.SectionLabel
import com.ninedroid.app.ui.components.SharpCard
import com.ninedroid.app.ui.components.SharpConfirmDialog
import com.ninedroid.app.ui.components.SharpSnackbarHost
import com.ninedroid.app.ui.components.SharpTextField
import com.ninedroid.app.ui.components.SharpToggle
import com.ninedroid.app.ui.components.SquareButton
import com.ninedroid.app.ui.components.SquareChoiceRow
import com.ninedroid.app.ui.components.SquareIconButton
import com.ninedroid.app.ui.components.SquareSegmented
import com.ninedroid.app.ui.components.SquareTextButton
import com.ninedroid.app.ui.components.StatusDot
import com.ninedroid.app.ui.screens.PreviewData
import com.ninedroid.app.ui.theme.CodeStyle
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.SharpShape
import com.ninedroid.app.ui.theme.tabular

/** Aksi yang dikirim layar Key Pool ke ViewModel. */
interface KeyPoolActions {
    fun saveProvider(id: String?, name: String, type: ProviderType, url: String, model: String, headers: String, enabled: Boolean)
    fun toggleProvider(p: ProviderEntity)
    fun deleteProvider(id: String)
    fun saveKey(providerId: String, keyId: String?, alias: String, secret: String, model: String, priority: Int)
    fun toggleKey(k: ApiKeyEntity)
    fun deleteKey(id: String)
    fun testKey(k: ApiKeyEntity)
    fun saveGroup(id: String?, name: String, strategy: RoutingStrategy, retries: Int, cooldown: Int, keys: List<String>)
    fun deleteGroup(id: String)

    object Noop : KeyPoolActions {
        override fun saveProvider(id: String?, name: String, type: ProviderType, url: String, model: String, headers: String, enabled: Boolean) = Unit
        override fun toggleProvider(p: ProviderEntity) = Unit
        override fun deleteProvider(id: String) = Unit
        override fun saveKey(providerId: String, keyId: String?, alias: String, secret: String, model: String, priority: Int) = Unit
        override fun toggleKey(k: ApiKeyEntity) = Unit
        override fun deleteKey(id: String) = Unit
        override fun testKey(k: ApiKeyEntity) = Unit
        override fun saveGroup(id: String?, name: String, strategy: RoutingStrategy, retries: Int, cooldown: Int, keys: List<String>) = Unit
        override fun deleteGroup(id: String) = Unit
    }
}

@Composable
fun KeyPoolEditorRoute(viewModel: KeyPoolViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }
    val actions = remember(viewModel) {
        object : KeyPoolActions {
            override fun saveProvider(id: String?, name: String, type: ProviderType, url: String, model: String, headers: String, enabled: Boolean) =
                viewModel.saveProvider(id, name, type, url, model, headers, enabled)
            override fun toggleProvider(p: ProviderEntity) = viewModel.toggleProvider(p)
            override fun deleteProvider(id: String) = viewModel.deleteProvider(id)
            override fun saveKey(providerId: String, keyId: String?, alias: String, secret: String, model: String, priority: Int) =
                viewModel.saveKey(providerId, keyId, alias, secret, model, priority)
            override fun toggleKey(k: ApiKeyEntity) = viewModel.toggleKey(k)
            override fun deleteKey(id: String) = viewModel.deleteKey(id)
            override fun testKey(k: ApiKeyEntity) = viewModel.testKey(k)
            override fun saveGroup(id: String?, name: String, strategy: RoutingStrategy, retries: Int, cooldown: Int, keys: List<String>) =
                viewModel.saveGroup(id, name, strategy, retries, cooldown, keys)
            override fun deleteGroup(id: String) = viewModel.deleteGroup(id)
        }
    }
    KeyPoolEditorScreen(state = state, actions = actions, onBack = onBack, snackbar = snackbar)
}

private sealed interface Editor {
    data class Provider(val existing: ProviderEntity?) : Editor
    data class Key(val providerId: String, val existing: ApiKeyEntity?) : Editor
    data class Group(val existing: GroupWithMembers?) : Editor
    data class Confirm(val title: String, val message: String, val action: () -> Unit) : Editor
}

@Composable
fun KeyPoolEditorScreen(
    state: KeyPoolState,
    actions: KeyPoolActions,
    onBack: () -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    initialTab: Int = 0
) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var editor by remember { mutableStateOf<Editor?>(null) }

    Box(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
    ) {
        Column(Modifier.fillMaxSize()) {
            ScreenTopBar(
                title = "Key Pool",
                subtitle = "${state.providers.size} PROVIDER · ${state.allKeys.size} KEY · ${state.groups.size} GROUP",
                navigation = { SquareIconButton(NineIcons.Back, "Kembali", onBack) },
                actions = {
                    SquareIconButton(
                        icon = NineIcons.Plus,
                        contentDescription = if (tab == 0) "Tambah provider" else "Tambah group",
                        onClick = { editor = if (tab == 0) Editor.Provider(null) else Editor.Group(null) }
                    )
                }
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = NineSpacing.ScreenH, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    SquareSegmented(
                        options = listOf(0, 1),
                        selected = tab,
                        onSelect = { tab = it },
                        label = { if (it == 0) "Provider & Key" else "Router Group" }
                    )
                }
                item { Spacer(Modifier.height(8.dp)) }
                if (tab == 0) {
                    if (state.providers.isEmpty()) {
                        item {
                            SharpCard {
                                Text("Belum ada provider", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
                                Text(
                                    "API key dienkripsi AES-256 di Android Keystore. Database hanya menyimpan versi tersamar.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = NineColors.MutedText
                                )
                            }
                        }
                    }
                    items(state.providers, key = { it.provider.id }) { pw ->
                        ProviderCard(
                            pw = pw,
                            onEdit = { editor = Editor.Provider(pw.provider) },
                            onToggle = { actions.toggleProvider(pw.provider) },
                            onDelete = {
                                editor = Editor.Confirm(
                                    "Hapus provider?",
                                    "${pw.provider.name} dan ${pw.keys.size} key-nya akan dihapus permanen dari vault.",
                                ) { actions.deleteProvider(pw.provider.id) }
                            },
                            onAddKey = { editor = Editor.Key(pw.provider.id, null) },
                            onEditKey = { editor = Editor.Key(pw.provider.id, it) },
                            onToggleKey = actions::toggleKey,
                            onTestKey = actions::testKey
                        )
                    }
                    item {
                        InverseBannerButton(
                            text = "Tambah provider",
                            supportingText = "OpenAI · Anthropic · Gemini · DeepSeek · Groq · OpenRouter · Custom",
                            icon = NineIcons.Plus,
                            onClick = { editor = Editor.Provider(null) },
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                } else {
                    item {
                        Text(
                            "Router Group menggabungkan key lintas provider. Group tanpa anggota otomatis memakai seluruh key aktif berdasarkan prioritas.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NineColors.MutedText
                        )
                    }
                    items(state.groups, key = { it.group.id }) { g ->
                        GroupCard(
                            g = g,
                            keys = state.allKeys,
                            providerNames = state.providerNames,
                            onEdit = { editor = Editor.Group(g) },
                            onDelete = {
                                editor = Editor.Confirm("Hapus group?", "Router group ${g.group.name} akan dihapus. Agent yang memakainya beralih ke semua key aktif.") {
                                    actions.deleteGroup(g.group.id)
                                }
                            }
                        )
                    }
                    item {
                        InverseBannerButton(
                            text = "Router group baru",
                            supportingText = "Round-Robin · Priority Fallback · Least-Used",
                            icon = NineIcons.Plus,
                            onClick = { editor = Editor.Group(null) },
                            modifier = Modifier.padding(top = 8.dp)
                        )
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
        SharpSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    when (val e = editor) {
        is Editor.Provider -> ProviderForm(
            existing = e.existing,
            onDismiss = { editor = null },
            onSave = { name, type, url, model, headers ->
                actions.saveProvider(e.existing?.id, name, type, url, model, headers, e.existing?.enabled ?: true)
                editor = null
            }
        )
        is Editor.Key -> KeyForm(
            existing = e.existing,
            providerName = state.providerNames[e.providerId] ?: "Provider",
            onDismiss = { editor = null },
            onSave = { alias, secret, model, priority ->
                actions.saveKey(e.providerId, e.existing?.id, alias, secret, model, priority)
                editor = null
            },
            onDelete = e.existing?.let { k ->
                {
                    actions.deleteKey(k.id)
                    editor = null
                }
            }
        )
        is Editor.Group -> GroupForm(
            existing = e.existing,
            allKeys = state.allKeys,
            providers = state.providers.map { it.provider },
            onDismiss = { editor = null },
            onSave = { name, strategy, retries, cooldown, keys ->
                actions.saveGroup(e.existing?.group?.id, name, strategy, retries, cooldown, keys)
                editor = null
            }
        )
        is Editor.Confirm -> SharpConfirmDialog(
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
private fun ProviderCard(
    pw: ProviderWithKeys,
    onEdit: () -> Unit,
    onToggle: () -> Unit,
    onDelete: () -> Unit,
    onAddKey: () -> Unit,
    onEditKey: (ApiKeyEntity) -> Unit,
    onToggleKey: (ApiKeyEntity) -> Unit,
    onTestKey: (ApiKeyEntity) -> Unit
) {
    val p = pw.provider
    SharpCard(contentPadding = PaddingValues(0.dp), verticalArrangement = Arrangement.Top) {
        Row(
            modifier = Modifier.padding(start = 18.dp, end = 10.dp, top = 16.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProviderGlyph(p.type, size = 32.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
                Text(
                    p.baseUrl,
                    style = CodeStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize, color = NineColors.MutedText),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            SharpToggle(checked = p.enabled, onCheckedChange = { onToggle() })
        }
        Row(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp)) {
            SquareTextButton("Key", onClick = onAddKey, icon = NineIcons.Plus)
            SquareTextButton("Edit", onClick = onEdit, icon = NineIcons.Edit)
            Spacer(Modifier.weight(1f))
            SquareTextButton("Hapus", onClick = onDelete, icon = NineIcons.Trash, color = NineColors.MutedText)
        }
        if (pw.keys.isEmpty()) {
            Hairline()
            Text(
                "Belum ada key. Model default: ${p.defaultModel}",
                style = MaterialTheme.typography.bodySmall,
                color = NineColors.MutedText,
                modifier = Modifier.padding(18.dp)
            )
        }
        pw.keys.forEach { k ->
            Hairline()
            KeyLine(k, p.defaultModel, onEdit = { onEditKey(k) }, onToggle = { onToggleKey(k) }, onTest = { onTestKey(k) })
        }
    }
}

@Composable
private fun KeyLine(k: ApiKeyEntity, defaultModel: String, onEdit: () -> Unit, onToggle: () -> Unit, onTest: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StatusDot(k.status)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(k.alias, style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText, maxLines = 1)
            Text(
                "${k.maskedKey} · P${k.priority} · ${k.modelOverride ?: defaultModel}",
                style = CodeStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize, color = NineColors.MutedText),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        SquareIconButton(NineIcons.Pulse, "Test key", onTest, size = 40.dp, iconSize = 18.dp)
        SquareIconButton(NineIcons.Edit, "Edit key", onEdit, size = 40.dp, iconSize = 18.dp)
        Spacer(Modifier.width(4.dp))
        SharpToggle(checked = k.status != KeyStatus.DISABLED, onCheckedChange = { onToggle() })
    }
}

@Composable
private fun GroupCard(
    g: GroupWithMembers,
    keys: List<ApiKeyEntity>,
    providerNames: Map<String, String>,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val keyMap = keys.associateBy { it.id }
    SharpCard(onClick = onEdit) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(g.group.name, style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
                Text(
                    "${g.group.strategy.displayName.uppercase()} · RETRY ${g.group.maxRetries} · COOLDOWN ${g.group.cooldownSeconds}S",
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = NineColors.MutedText
                )
            }
            SquareIconButton(NineIcons.Trash, "Hapus group", onDelete, tint = NineColors.MutedText)
        }
        Hairline()
        if (g.keyIds.isEmpty()) {
            Text("Semua key aktif (otomatis, urut prioritas)", style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText)
        } else {
            g.keyIds.forEachIndexed { i, id ->
                val k = keyMap[id] ?: return@forEachIndexed
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        (i + 1).toString().padStart(2, '0'),
                        style = MaterialTheme.typography.labelSmall.tabular(),
                        color = NineColors.MutedText,
                        modifier = Modifier.width(28.dp)
                    )
                    Text(
                        "${k.alias} · ${providerNames[k.providerId] ?: "?"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = NineColors.SecondaryText,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    StatusDot(k.status)
                }
            }
        }
    }
}

// =====================================================================
// Forms (FullScreenSheet)
// =====================================================================

@Composable
private fun ProviderForm(
    existing: ProviderEntity?,
    onDismiss: () -> Unit,
    onSave: (String, ProviderType, String, String, String) -> Unit
) {
    var type by remember { mutableStateOf(existing?.type ?: ProviderType.OPENAI) }
    var name by remember { mutableStateOf(existing?.name ?: type.displayName) }
    var url by remember { mutableStateOf(existing?.baseUrl ?: type.defaultBaseUrl) }
    var model by remember { mutableStateOf(existing?.defaultModel ?: type.defaultModel) }
    var headers by remember {
        mutableStateOf(ProviderRepository.headersToLines(ProviderRepository.decodeHeaders(existing?.customHeadersJson)))
    }
    FullScreenSheet(
        title = if (existing == null) "Provider baru" else "Edit provider",
        subtitle = type.displayName.uppercase(),
        onDismiss = onDismiss,
        footer = {
            InverseBannerButton(
                text = "Simpan provider",
                supportingText = if (type == ProviderType.CUSTOM) "Endpoint harus OpenAI-compatible (SSE)" else null,
                icon = NineIcons.Check,
                enabled = url.isNotBlank() && model.isNotBlank(),
                onClick = { onSave(name, type, url, model, headers) }
            )
        }
    ) {
        SectionLabel("Preset")
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ProviderType.entries.forEach { t ->
                SquareChoiceRow(
                    title = t.displayName,
                    subtitle = t.defaultBaseUrl.ifBlank { "Base URL, header & model kustom" },
                    selected = type == t,
                    leading = { ProviderGlyph(t, size = 24.dp) },
                    onClick = {
                        val old = type
                        type = t
                        if (name.isBlank() || name == old.displayName) name = t.displayName
                        if (url.isBlank() || url == old.defaultBaseUrl) url = t.defaultBaseUrl
                        if (model.isBlank() || model == old.defaultModel) model = t.defaultModel
                    }
                )
            }
        }
        SectionLabel("Endpoint")
        SharpTextField(value = name, onValueChange = { name = it }, label = "Nama tampilan")
        SharpTextField(
            value = url, onValueChange = { url = it }, label = "Base URL",
            placeholder = "https://host/v1", keyboardType = KeyboardType.Uri, monospace = true
        )
        SharpTextField(
            value = model, onValueChange = { model = it }, label = "Model ID default",
            placeholder = "gpt-4o-mini", monospace = true
        )
        SharpTextField(
            value = headers, onValueChange = { headers = it }, label = "Custom headers",
            placeholder = "X-Org-Id: abc123", singleLine = false, minLines = 3, monospace = true,
            supportingText = "Satu header per baris, format `Nama: nilai`."
        )
    }
}

@Composable
private fun KeyForm(
    existing: ApiKeyEntity?,
    providerName: String,
    onDismiss: () -> Unit,
    onSave: (String, String, String, Int) -> Unit,
    onDelete: (() -> Unit)?
) {
    var alias by remember { mutableStateOf(existing?.alias ?: "") }
    var secret by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(existing?.modelOverride ?: "") }
    var priority by remember { mutableFloatStateOf((existing?.priority ?: 0).toFloat()) }
    FullScreenSheet(
        title = if (existing == null) "API key baru" else "Edit API key",
        subtitle = providerName.uppercase(),
        onDismiss = onDismiss,
        footer = {
            InverseBannerButton(
                text = "Simpan & enkripsi",
                supportingText = "AES-256-GCM · Android Keystore",
                icon = NineIcons.Lock,
                enabled = existing != null || secret.isNotBlank(),
                onClick = { onSave(alias, secret, model, priority.toInt()) }
            )
        }
    ) {
        SharpTextField(value = alias, onValueChange = { alias = it }, label = "Alias", placeholder = "personal-1")
        SharpTextField(
            value = secret, onValueChange = { secret = it },
            label = if (existing == null) "API key" else "API key baru",
            placeholder = if (existing == null) "sk-…" else "Kosongkan untuk mempertahankan",
            isSecret = true, monospace = true,
            supportingText = existing?.let { "Tersimpan: ${it.maskedKey}" }
        )
        SharpTextField(
            value = model, onValueChange = { model = it }, label = "Model override",
            placeholder = "Opsional — pakai default provider", monospace = true
        )
        NumberStepper(
            label = "Prioritas",
            value = priority,
            onValueChange = { priority = it },
            range = 0f..99f,
            step = 1f,
            format = { "P" + it.toInt() },
            supportingText = "0 = tertinggi. Dipakai strategi Priority & group otomatis."
        )
        if (existing != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("STATUS", style = MaterialTheme.typography.labelSmall, color = NineColors.MutedText, modifier = Modifier.weight(1f))
                KeyBadge(existing.status)
            }
            existing.lastError?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText)
            }
            if (onDelete != null) {
                SquareButton("Hapus key ini", onClick = onDelete, icon = NineIcons.Trash, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun GroupForm(
    existing: GroupWithMembers?,
    allKeys: List<ApiKeyEntity>,
    providers: List<ProviderEntity>,
    onDismiss: () -> Unit,
    onSave: (String, RoutingStrategy, Int, Int, List<String>) -> Unit
) {
    var name by remember { mutableStateOf(existing?.group?.name ?: "") }
    var strategy by remember { mutableStateOf(existing?.group?.strategy ?: RoutingStrategy.PRIORITY) }
    var retries by remember { mutableFloatStateOf((existing?.group?.maxRetries ?: 3).toFloat()) }
    var cooldown by remember { mutableFloatStateOf((existing?.group?.cooldownSeconds ?: 60).toFloat()) }
    val selected = remember { mutableStateListOf<String>().apply { addAll(existing?.keyIds.orEmpty()) } }
    val keyMap = allKeys.associateBy { it.id }
    val providerMap = providers.associateBy { it.id }

    FullScreenSheet(
        title = if (existing == null) "Router group baru" else "Edit router group",
        subtitle = strategy.displayName.uppercase(),
        onDismiss = onDismiss,
        footer = {
            InverseBannerButton(
                text = "Simpan konfigurasi",
                supportingText = if (selected.isEmpty()) "Tanpa anggota → semua key aktif" else "${selected.size} key dalam urutan prioritas",
                icon = NineIcons.Check,
                onClick = { onSave(name, strategy, retries.toInt(), cooldown.toInt(), selected.toList()) }
            )
        }
    ) {
        SharpTextField(value = name, onValueChange = { name = it }, label = "Nama group", placeholder = "Production Mix")
        SectionLabel("Strategi routing")
        SquareSegmented(
            options = RoutingStrategy.entries,
            selected = strategy,
            onSelect = { strategy = it },
            label = {
                when (it) {
                    RoutingStrategy.ROUND_ROBIN -> "Round-Robin"
                    RoutingStrategy.PRIORITY -> "Priority Fallback"
                    RoutingStrategy.LEAST_USED -> "Least-Used"
                }
            }
        )
        Text(strategy.description, style = MaterialTheme.typography.bodySmall, color = NineColors.MutedText)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            NumberStepper(
                label = "Max retry",
                value = retries, onValueChange = { retries = it },
                range = 0f..10f, step = 1f,
                modifier = Modifier.weight(1f)
            )
            NumberStepper(
                label = "Cooldown 429",
                value = cooldown, onValueChange = { cooldown = it },
                range = 5f..600f, step = 15f,
                format = { "${it.toInt()}s" },
                modifier = Modifier.weight(1f)
            )
        }

        SectionLabel("Urutan anggota")
        if (selected.isEmpty()) {
            Text("Belum ada anggota — group memakai semua key aktif.", style = MaterialTheme.typography.bodySmall, color = NineColors.MutedText)
        } else {
            Column(
                Modifier
                    .fillMaxWidth()
                    .border(1.dp, NineColors.Hairline, SharpShape)
            ) {
                selected.toList().forEachIndexed { index, id ->
                    val k = keyMap[id] ?: return@forEachIndexed
                    if (index > 0) Hairline()
                    Row(
                        Modifier.padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            (index + 1).toString().padStart(2, '0'),
                            style = MaterialTheme.typography.labelLarge.tabular(),
                            color = NineColors.MutedText,
                            modifier = Modifier.width(32.dp)
                        )
                        Column(Modifier.weight(1f)) {
                            Text(k.alias, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText)
                            Text(providerMap[k.providerId]?.name ?: "?", style = MaterialTheme.typography.labelSmall, color = NineColors.MutedText)
                        }
                        SquareIconButton(NineIcons.ChevronUp, "Naik", {
                            if (index > 0) {
                                selected.removeAt(index); selected.add(index - 1, id)
                            }
                        }, enabled = index > 0, size = 40.dp, iconSize = 18.dp)
                        SquareIconButton(NineIcons.ChevronDown, "Turun", {
                            if (index < selected.lastIndex) {
                                selected.removeAt(index); selected.add(index + 1, id)
                            }
                        }, enabled = index < selected.lastIndex, size = 40.dp, iconSize = 18.dp)
                    }
                }
            }
        }

        SectionLabel("Pilih key")
        if (allKeys.isEmpty()) {
            Text("Belum ada API key.", style = MaterialTheme.typography.bodySmall, color = NineColors.MutedText)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            allKeys.forEach { k ->
                val checked = k.id in selected
                val p = providerMap[k.providerId]
                SquareChoiceRow(
                    title = k.alias,
                    subtitle = "${p?.name ?: "?"} · ${k.modelOverride ?: p?.defaultModel ?: "-"}",
                    selected = checked,
                    leading = { ProviderGlyph(p?.type ?: ProviderType.CUSTOM, size = 24.dp) },
                    trailing = { StatusDot(k.status) },
                    onClick = { if (checked) selected.remove(k.id) else selected.add(k.id) }
                )
            }
        }
    }
}

// ---------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------

@Preview(name = "Key Pool · Providers", widthDp = 390, heightDp = 1400, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun KeyPoolProvidersPreview() {
    NineDroidTheme {
        KeyPoolEditorScreen(state = PreviewData.keyPoolState, actions = KeyPoolActions.Noop, onBack = {})
    }
}

@Preview(name = "Key Pool · Groups", widthDp = 390, heightDp = 1000, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun KeyPoolGroupsPreview() {
    NineDroidTheme {
        KeyPoolEditorScreen(state = PreviewData.keyPoolState, actions = KeyPoolActions.Noop, onBack = {}, initialTab = 1)
    }
}

@Preview(name = "Key Pool · Group form", widthDp = 390, heightDp = 1400, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun GroupFormPreview() {
    NineDroidTheme {
        GroupForm(
            existing = PreviewData.keyPoolState.groups.first(),
            allKeys = PreviewData.keys,
            providers = PreviewData.providers,
            onDismiss = {},
            onSave = { _, _, _, _, _ -> }
        )
    }
}
