package com.ninedroid.app.ui.screens.keys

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
import com.ninedroid.app.ui.components.ChoiceRow
import com.ninedroid.app.ui.components.ConfirmDialog
import com.ninedroid.app.ui.components.Divider
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.IconCircleButton
import com.ninedroid.app.ui.components.ListRow
import com.ninedroid.app.ui.components.PillSegmented
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.ProviderGlyph
import com.ninedroid.app.ui.components.ScreenHeader
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.SectionHeader
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftSnackbarHost
import com.ninedroid.app.ui.components.SoftSwitch
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.StatusDot
import com.ninedroid.app.ui.components.StatusLabel
import com.ninedroid.app.ui.components.StepperRow
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.domain.pricing.PricingCatalog
import com.ninedroid.app.ui.screens.PreviewData
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius
import com.ninedroid.app.ui.theme.tabular

/** Aksi layar Key Pool. */
interface KeyPoolActions {
    fun saveProvider(id: String?, name: String, type: ProviderType, url: String, model: String, headers: String, enabled: Boolean, inPrice: String, outPrice: String)
    fun toggleProvider(p: ProviderEntity)
    fun deleteProvider(id: String)
    fun saveKey(providerId: String, keyId: String?, alias: String, secret: String, model: String, priority: Int, budgetUsd: String)
    fun loadModels(providerId: String?, type: ProviderType, secret: String?)
    fun toggleKey(k: ApiKeyEntity)
    fun deleteKey(id: String)
    fun testKey(k: ApiKeyEntity)
    fun saveGroup(id: String?, name: String, strategy: RoutingStrategy, retries: Int, cooldown: Int, keys: List<String>)
    fun deleteGroup(id: String)

    object Noop : KeyPoolActions {
        override fun saveProvider(id: String?, name: String, type: ProviderType, url: String, model: String, headers: String, enabled: Boolean, inPrice: String, outPrice: String) = Unit
        override fun toggleProvider(p: ProviderEntity) = Unit
        override fun deleteProvider(id: String) = Unit
        override fun saveKey(providerId: String, keyId: String?, alias: String, secret: String, model: String, priority: Int, budgetUsd: String) = Unit
        override fun loadModels(providerId: String?, type: ProviderType, secret: String?) = Unit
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
            override fun saveProvider(id: String?, name: String, type: ProviderType, url: String, model: String, headers: String, enabled: Boolean, inPrice: String, outPrice: String) =
                viewModel.saveProvider(id, name, type, url, model, headers, enabled, inPrice, outPrice)
            override fun toggleProvider(p: ProviderEntity) = viewModel.toggleProvider(p)
            override fun deleteProvider(id: String) = viewModel.deleteProvider(id)
            override fun saveKey(providerId: String, keyId: String?, alias: String, secret: String, model: String, priority: Int, budgetUsd: String) =
                viewModel.saveKey(providerId, keyId, alias, secret, model, priority, budgetUsd)
            override fun loadModels(providerId: String?, type: ProviderType, secret: String?) =
                viewModel.loadModels(providerId, type, secret)
            override fun toggleKey(k: ApiKeyEntity) = viewModel.toggleKey(k)
            override fun deleteKey(id: String) = viewModel.deleteKey(id)
            override fun testKey(k: ApiKeyEntity) = viewModel.testKey(k)
            override fun saveGroup(id: String?, name: String, strategy: RoutingStrategy, retries: Int, cooldown: Int, keys: List<String>) =
                viewModel.saveGroup(id, name, strategy, retries, cooldown, keys)
            override fun deleteGroup(id: String) = viewModel.deleteGroup(id)
        }
    }
    val models by viewModel.models.collectAsState()
    KeyPoolEditorScreen(state = state, actions = actions, onBack = onBack, snackbar = snackbar, models = models)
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
    models: ModelListState = ModelListState(),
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
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 40.dp)) {
            item {
                ScreenHeader(
                    title = "Daftar API key",
                    subtitle = "${state.providers.size} provider · ${state.allKeys.size} key · terenkripsi di Keystore",
                    leading = { IconCircleButton(NineIcons.Back, "Kembali", onBack) }
                )
            }
            item {
                PillSegmented(
                    options = listOf(0, 1),
                    selected = tab,
                    onSelect = { tab = it },
                    label = { if (it == 0) "Provider" else "Grup model" },
                    modifier = Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 20.dp)
                )
            }
            if (tab == 0) {
                if (state.providers.isEmpty()) {
                    item {
                        Text(
                            "Belum ada provider. Mulai dengan OpenAI, Anthropic, Gemini, DeepSeek, Groq, OpenRouter, atau endpoint OpenAI-compatible milikmu.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NineColors.TertiaryText,
                            modifier = Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 8.dp)
                        )
                    }
                }
                items(state.providers, key = { it.provider.id }) { pw ->
                    Box(Modifier.animateItem()) {
                        ProviderSection(
                            pw = pw,
                            onEdit = { editor = Editor.Provider(pw.provider) },
                            onToggle = { actions.toggleProvider(pw.provider) },
                            onAddKey = { editor = Editor.Key(pw.provider.id, null) },
                            onEditKey = { editor = Editor.Key(pw.provider.id, it) },
                            onToggleKey = actions::toggleKey,
                            onTestKey = actions::testKey
                        )
                    }
                }
                item {
                    PrimaryButton(
                        "Tambah provider",
                        onClick = { editor = Editor.Provider(null) },
                        icon = NineIcons.Plus,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = NineSpacing.ScreenH, vertical = 20.dp)
                    )
                }
            } else {
                item {
                    Text(
                        "Gabungkan key lintas provider dengan strategi routing sendiri. Group kosong memakai seluruh key aktif.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NineColors.TertiaryText,
                        modifier = Modifier.padding(horizontal = NineSpacing.ScreenH).padding(bottom = 12.dp)
                    )
                }
                items(state.groups, key = { it.group.id }) { g ->
                    Box(Modifier.animateItem()) {
                        ListRow(
                            title = g.group.name,
                            subtitle = "${g.group.strategy.displayName} · " +
                                (if (g.keyIds.isEmpty()) "semua key aktif" else "${g.keyIds.size} key") +
                                " · retry ${g.group.maxRetries}",
                            leading = {
                                Box(
                                    Modifier
                                        .width(36.dp)
                                        .height(36.dp)
                                        .background(NineColors.Elevated, Radius.Pill),
                                    contentAlignment = Alignment.Center
                                ) {
                                    androidx.compose.material3.Icon(NineIcons.Router, null, tint = NineColors.SecondaryText, modifier = Modifier.width(18.dp).height(18.dp))
                                }
                            },
                            trailing = {
                                androidx.compose.material3.Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.width(16.dp).height(16.dp))
                            },
                            onClick = { editor = Editor.Group(g) }
                        )
                    }
                }
                item {
                    PrimaryButton(
                        "Grup model baru",
                        onClick = { editor = Editor.Group(null) },
                        icon = NineIcons.Plus,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = NineSpacing.ScreenH, vertical = 20.dp)
                    )
                }
            }
        }
        SoftSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    when (val e = editor) {
        is Editor.Provider -> ProviderForm(
            existing = e.existing,
            onDismiss = { editor = null },
            models = models,
            onLoadModels = { type -> actions.loadModels(e.existing?.id, type, null) },
            onSave = { name, type, url, model, headers, inPrice, outPrice ->
                actions.saveProvider(e.existing?.id, name, type, url, model, headers, e.existing?.enabled ?: true, inPrice, outPrice)
                editor = null
            },
            onDelete = e.existing?.let { p ->
                {
                    editor = Editor.Confirm("Hapus ${p.name}?", "Provider beserta seluruh key-nya dihapus permanen dari vault.") {
                        actions.deleteProvider(p.id)
                    }
                }
            }
        )
        is Editor.Key -> KeyForm(
            existing = e.existing,
            providerName = state.providerNames[e.providerId] ?: "Provider",
            onDismiss = { editor = null },
            providerType = state.providers.firstOrNull { it.provider.id == e.providerId }?.provider?.type ?: ProviderType.CUSTOM,
            models = models,
            onLoadModels = { secret -> actions.loadModels(e.providerId, state.providers.firstOrNull { it.provider.id == e.providerId }?.provider?.type ?: ProviderType.CUSTOM, secret) },
            onSave = { alias, secret, model, priority, budget ->
                actions.saveKey(e.providerId, e.existing?.id, alias, secret, model, priority, budget)
                editor = null
            },
            onDelete = e.existing?.let { k ->
                {
                    editor = Editor.Confirm("Hapus ${k.alias}?", "Key akan dihapus dari penyimpanan aman dan semua grup model.") {
                        actions.deleteKey(k.id)
                    }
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
            },
            onDelete = e.existing?.let { g ->
                {
                    editor = Editor.Confirm("Hapus ${g.group.name}?", "Agent yang memakai group ini beralih ke semua key aktif.") {
                        actions.deleteGroup(g.group.id)
                    }
                }
            }
        )
        is Editor.Confirm -> ConfirmDialog(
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
private fun ProviderSection(
    pw: ProviderWithKeys,
    onEdit: () -> Unit,
    onToggle: () -> Unit,
    onAddKey: () -> Unit,
    onEditKey: (ApiKeyEntity) -> Unit,
    onToggleKey: (ApiKeyEntity) -> Unit,
    onTestKey: (ApiKeyEntity) -> Unit
) {
    val p = pw.provider
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .background(NineColors.Surface, Radius.Panel)
            .padding(vertical = 6.dp)
    ) {
        ListRow(
            title = p.name,
            subtitle = "${p.defaultModel} · ${p.baseUrl.removePrefix("https://")}",
            leading = { ProviderGlyph(p.type) },
            trailing = { SoftSwitch(checked = p.enabled, onCheckedChange = { onToggle() }) },
            onClick = onEdit,
            horizontalPadding = 14.dp
        )
        pw.keys.forEach { k ->
            Divider(inset = 64.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressable(scaleTo = 0.985f) { onEditKey(k) }
                    .padding(start = 64.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(k.alias, style = MaterialTheme.typography.bodyMedium, color = if (k.status == KeyStatus.DISABLED) NineColors.TertiaryText else NineColors.PrimaryText, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusLabel(k.status)
                        Text(
                            "  ·  ${k.maskedKey}",
                            style = MaterialTheme.typography.labelSmall,
                            color = NineColors.FaintText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconCircleButton(NineIcons.Pulse, "Test key", { onTestKey(k) }, size = 38.dp, iconSize = 17.dp, tint = NineColors.TertiaryText)
                Spacer(Modifier.width(4.dp))
                SoftSwitch(checked = k.status != KeyStatus.DISABLED, onCheckedChange = { onToggleKey(k) })
            }
        }
        Divider(inset = 64.dp)
        GhostButton(
            "Tambah key",
            onClick = onAddKey,
            icon = NineIcons.Plus,
            color = NineColors.TertiaryText,
            modifier = Modifier.padding(start = 56.dp, top = 4.dp)
        )
    }
}

// =====================================================================
// Forms
// =====================================================================

@Composable
private fun ProviderForm(
    existing: ProviderEntity?,
    models: ModelListState,
    onLoadModels: (ProviderType) -> Unit,
    onDismiss: () -> Unit,
    onSave: (String, ProviderType, String, String, String, String, String) -> Unit,
    onDelete: (() -> Unit)?
) {
    var type by remember { mutableStateOf(existing?.type ?: ProviderType.OPENAI) }
    var name by remember { mutableStateOf(existing?.name ?: type.displayName) }
    var url by remember { mutableStateOf(existing?.baseUrl ?: type.defaultBaseUrl) }
    var model by remember { mutableStateOf(existing?.defaultModel ?: type.defaultModel) }
    var headers by remember {
        mutableStateOf(ProviderRepository.headersToLines(ProviderRepository.decodeHeaders(existing?.customHeadersJson)))
    }
    var inPrice by remember { mutableStateOf(existing?.inputPricePerM?.toString() ?: "") }
    var outPrice by remember { mutableStateOf(existing?.outputPricePerM?.toString() ?: "") }
    var picker by remember { mutableStateOf(false) }
    val catalog = PricingCatalog.info(model)
    Sheet(
        title = if (existing == null) "Provider baru" else name,
        subtitle = if (existing == null) "Pilih preset lalu sesuaikan endpoint" else type.displayName,
        onDismiss = onDismiss,
        footer = {
            PrimaryButton(
                "Simpan provider",
                onClick = { onSave(name, type, url, model, headers, inPrice, outPrice) },
                enabled = url.isNotBlank() && model.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            )
        }
    ) {
        if (existing == null) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                ProviderType.entries.forEach { t ->
                    ChoiceRow(
                        title = t.displayName,
                        subtitle = t.defaultModel.ifBlank { "Base URL & model kustom" },
                        selected = type == t,
                        leading = { ProviderGlyph(t, size = 32.dp) },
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
        }
        SoftTextField(value = name, onValueChange = { name = it }, label = "Nama")
        SoftTextField(value = url, onValueChange = { url = it }, label = "Base URL", placeholder = "https://host/v1", keyboardType = KeyboardType.Uri, monospace = true)
        ModelField(model, { model = it }, "Model default") {
            onLoadModels(type)
            picker = true
        }
        SoftTextField(
            value = headers, onValueChange = { headers = it }, label = "Header tambahan",
            placeholder = "X-Org-Id: abc123", singleLine = false, minLines = 2, monospace = true,
            supportingText = "Opsional. Satu header per baris."
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SoftTextField(
                    value = inPrice, onValueChange = { inPrice = it }, label = "Harga input",
                    placeholder = catalog.inputPerM.toString(), keyboardType = KeyboardType.Decimal,
                    modifier = Modifier.weight(1f)
                )
                SoftTextField(
                    value = outPrice, onValueChange = { outPrice = it }, label = "Harga output",
                    placeholder = catalog.outputPerM.toString(), keyboardType = KeyboardType.Decimal,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                "USD per 1 juta token. Kosongkan untuk memakai estimasi katalog. Dipakai untuk biaya & budget.",
                style = MaterialTheme.typography.bodySmall,
                color = NineColors.TertiaryText
            )
        }
        if (onDelete != null) {
            GhostButton("Hapus provider", onClick = onDelete, icon = NineIcons.Trash, color = NineColors.TertiaryText)
        }
    }
    if (picker) {
        ModelPickerSheet(models, onPick = {
            model = it
            picker = false
        }, onDismiss = { picker = false })
    }
}

@Composable
private fun KeyForm(
    existing: ApiKeyEntity?,
    providerName: String,
    providerType: ProviderType,
    models: ModelListState,
    onLoadModels: (String?) -> Unit,
    onDismiss: () -> Unit,
    onSave: (String, String, String, Int, String) -> Unit,
    onDelete: (() -> Unit)?
) {
    var alias by remember { mutableStateOf(existing?.alias ?: "") }
    var secret by remember { mutableStateOf("") }
    var model by remember { mutableStateOf(existing?.modelOverride ?: "") }
    var priority by remember { mutableFloatStateOf((existing?.priority ?: 0).toFloat()) }
    var budget by remember {
        mutableStateOf(existing?.budgetMicros?.takeIf { it > 0 }?.let { String.format(java.util.Locale.US, "%.2f", it / 1_000_000.0) } ?: "")
    }
    var picker by remember { mutableStateOf(false) }
    Sheet(
        title = if (existing == null) "API key baru" else existing.alias,
        subtitle = providerName,
        onDismiss = onDismiss,
        footer = {
            PrimaryButton(
                "Simpan & enkripsi",
                onClick = { onSave(alias, secret, model, priority.toInt(), budget) },
                icon = NineIcons.Lock,
                enabled = existing != null || secret.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            )
        }
    ) {
        if (existing != null) {
            val month = PricingCatalog.currentMonth()
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusLabel(existing.status)
                Spacer(Modifier.width(10.dp))
                Text(existing.maskedKey, style = MaterialTheme.typography.labelSmall.tabular(), color = NineColors.FaintText)
                Spacer(Modifier.weight(1f))
                Text(
                    "${PricingCatalog.formatUsd(existing.costThisMonth(month))} bulan ini",
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = if (existing.budgetExceeded(month)) NineColors.StatusError else NineColors.TertiaryText
                )
            }
            existing.lastError?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
            }
        }
        SoftTextField(value = alias, onValueChange = { alias = it }, label = "Alias", placeholder = "personal-1")
        SoftTextField(
            value = secret, onValueChange = { secret = it },
            label = if (existing == null) "API key" else "Ganti API key",
            placeholder = if (existing == null) "sk-…" else "Kosongkan untuk mempertahankan",
            isSecret = true, monospace = true
        )
        ModelField(model, { model = it }, "Model khusus key ini", placeholder = "Opsional — pakai default provider") {
            onLoadModels(secret.ifBlank { null })
            picker = true
        }
        SoftTextField(
            value = budget, onValueChange = { v -> budget = v.filter { it.isDigit() || it == '.' || it == ',' }.take(9) },
            label = "Batas biaya bulanan (USD)",
            placeholder = "Tanpa batas",
            keyboardType = KeyboardType.Decimal,
            supportingText = "Saat tercapai, router melewati key ini sampai bulan berikutnya."
        )
        Column(Modifier.background(NineColors.Surface, Radius.Panel)) {
            StepperRow(
                title = "Prioritas",
                subtitle = "0 paling utama",
                value = priority,
                onValueChange = { priority = it },
                range = 0f..99f,
                step = 1f,
                horizontalPadding = 18.dp
            )
        }
        if (onDelete != null) {
            GhostButton("Hapus key", onClick = onDelete, icon = NineIcons.Trash, color = NineColors.TertiaryText)
        }
    }
    if (picker) {
        ModelPickerSheet(models, onPick = {
            model = it
            picker = false
        }, onDismiss = { picker = false })
    }
}

/** Field model + tombol buka daftar model. */
@Composable
private fun ModelField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    placeholder: String = "gpt-4o-mini",
    onBrowse: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SoftTextField(value = value, onValueChange = onChange, label = label, placeholder = placeholder, monospace = true)
        GhostButton("Pilih dari daftar model", onClick = onBrowse, icon = NineIcons.ChevronRight, color = NineColors.TertiaryText)
    }
}

@Composable
private fun ModelPickerSheet(models: ModelListState, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val list = models.models.filter { query.isBlank() || it.contains(query.trim(), ignoreCase = true) }
    Sheet(
        title = "Pilih model",
        subtitle = when {
            models.loading -> "Memuat dari API…"
            models.fromApi -> "${models.models.size} model dari API"
            else -> "Saran model populer"
        },
        onDismiss = onDismiss
    ) {
        SoftTextField(value = query, onValueChange = { query = it }, label = "Cari atau ketik ID model", placeholder = "mis. gpt-4o", monospace = true)
        models.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText) }
        Column {
            if (query.isNotBlank() && list.none { it.equals(query.trim(), ignoreCase = true) }) {
                ListRow(
                    title = "Pakai \"${query.trim()}\"",
                    subtitle = "ID model kustom",
                    onClick = { onPick(query.trim()) },
                    horizontalPadding = 4.dp
                )
            }
            list.take(150).forEach { id ->
                val info = PricingCatalog.info(id)
                ListRow(
                    title = id,
                    subtitle = "\$${info.inputPerM} / \$${info.outputPerM} per 1M · ${info.contextTokens / 1000}k konteks" +
                        if (info.vision) " · vision" else "",
                    onClick = { onPick(id) },
                    horizontalPadding = 4.dp
                )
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
    onSave: (String, RoutingStrategy, Int, Int, List<String>) -> Unit,
    onDelete: (() -> Unit)?
) {
    var name by remember { mutableStateOf(existing?.group?.name ?: "") }
    var strategy by remember { mutableStateOf(existing?.group?.strategy ?: RoutingStrategy.PRIORITY) }
    var retries by remember { mutableFloatStateOf((existing?.group?.maxRetries ?: 3).toFloat()) }
    var cooldown by remember { mutableFloatStateOf((existing?.group?.cooldownSeconds ?: 60).toFloat()) }
    val selected = remember { mutableStateListOf<String>().apply { addAll(existing?.keyIds.orEmpty()) } }
    val keyMap = allKeys.associateBy { it.id }
    val providerMap = providers.associateBy { it.id }

    Sheet(
        title = if (existing == null) "Grup model baru" else existing.group.name,
        subtitle = strategy.description,
        onDismiss = onDismiss,
        footer = {
            PrimaryButton(
                "Simpan group",
                onClick = { onSave(name, strategy, retries.toInt(), cooldown.toInt(), selected.toList()) },
                modifier = Modifier.fillMaxWidth()
            )
        }
    ) {
        SoftTextField(value = name, onValueChange = { name = it }, label = "Nama", placeholder = "Production mix")
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Strategi", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText)
            PillSegmented(
                options = RoutingStrategy.entries,
                selected = strategy,
                onSelect = { strategy = it },
                label = {
                    when (it) {
                        RoutingStrategy.ROUND_ROBIN -> "Round-robin"
                        RoutingStrategy.PRIORITY -> "Prioritas"
                        RoutingStrategy.LEAST_USED -> "Least-used"
                        RoutingStrategy.FASTEST -> "Tercepat"
                    }
                }
            )
        }
        Column(Modifier.background(NineColors.Surface, Radius.Panel)) {
            StepperRow("Maks percobaan ulang", "Berapa kali pindah ke key cadangan per permintaan", retries, { retries = it }, 0f..10f, 1f, horizontalPadding = 18.dp)
            Divider(inset = 18.dp)
            StepperRow(
                "Waktu istirahat key", "Jeda key setelah terkena batas pemakaian (429)", cooldown, { cooldown = it }, 5f..600f, 15f,
                format = { "${it.toInt()}s" }, horizontalPadding = 18.dp
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (selected.isEmpty()) "Anggota — kosong berarti semua key aktif" else "Anggota · urutan = prioritas",
                style = MaterialTheme.typography.labelMedium,
                color = NineColors.TertiaryText,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            selected.toList().forEachIndexed { index, id ->
                val k = keyMap[id] ?: return@forEachIndexed
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(NineColors.Surface, Radius.Field)
                        .padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${index + 1}",
                        style = MaterialTheme.typography.labelLarge.tabular(),
                        color = NineColors.TertiaryText,
                        modifier = Modifier.width(24.dp)
                    )
                    Column(Modifier.weight(1f)) {
                        Text(k.alias, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText)
                        Text(providerMap[k.providerId]?.name ?: "?", style = MaterialTheme.typography.labelSmall, color = NineColors.TertiaryText)
                    }
                    IconCircleButton(NineIcons.ChevronUp, "Naik", {
                        if (index > 0) {
                            selected.removeAt(index); selected.add(index - 1, id)
                        }
                    }, enabled = index > 0, size = 38.dp, iconSize = 16.dp)
                    IconCircleButton(NineIcons.ChevronDown, "Turun", {
                        if (index < selected.lastIndex) {
                            selected.removeAt(index); selected.add(index + 1, id)
                        }
                    }, enabled = index < selected.lastIndex, size = 38.dp, iconSize = 16.dp)
                }
            }
            Spacer(Modifier.height(8.dp))
            allKeys.forEach { k ->
                val checked = k.id in selected
                val p = providerMap[k.providerId]
                ChoiceRow(
                    title = k.alias,
                    subtitle = p?.name ?: "?",
                    selected = checked,
                    leading = { ProviderGlyph(p?.type ?: ProviderType.CUSTOM, size = 30.dp) },
                    trailing = { StatusDot(k.status) },
                    onClick = { if (checked) selected.remove(k.id) else selected.add(k.id) }
                )
            }
            if (allKeys.isEmpty()) {
                Text("Belum ada API key.", style = MaterialTheme.typography.bodySmall, color = NineColors.FaintText)
            }
        }
        if (onDelete != null) {
            GhostButton("Hapus group", onClick = onDelete, icon = NineIcons.Trash, color = NineColors.TertiaryText)
        }
    }
}

// ---------------------------------------------------------------------
// Previews
// ---------------------------------------------------------------------

@Preview(name = "Key pool", widthDp = 390, heightDp = 1500, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun KeyPoolPreview() {
    NineDroidTheme { KeyPoolEditorScreen(state = PreviewData.keyPoolState, actions = KeyPoolActions.Noop, onBack = {}) }
}

@Preview(name = "Key pool · Groups", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun KeyPoolGroupsPreview() {
    NineDroidTheme { KeyPoolEditorScreen(state = PreviewData.keyPoolState, actions = KeyPoolActions.Noop, onBack = {}, initialTab = 1) }
}

@Preview(name = "Group form", widthDp = 390, heightDp = 1400, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun GroupFormPreview() {
    NineDroidTheme {
        GroupForm(
            existing = PreviewData.keyPoolState.groups.first(),
            allKeys = PreviewData.keys,
            providers = PreviewData.providers,
            onDismiss = {},
            onSave = { _, _, _, _, _ -> },
            onDelete = {}
        )
    }
}
