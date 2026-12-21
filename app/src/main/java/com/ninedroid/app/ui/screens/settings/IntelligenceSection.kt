package com.ninedroid.app.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.core.text.Clean
import com.ninedroid.app.data.repository.SkillStore
import com.ninedroid.app.domain.agent.tools.WebSearchTool
import com.ninedroid.app.ui.components.ChoiceRow
import com.ninedroid.app.ui.components.Divider
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.IconBadge
import com.ninedroid.app.ui.components.IconCircleButton
import com.ninedroid.app.ui.components.ListRow
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.SwitchRow
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius

private val APPROVALS = listOf(
    "ask" to ("Tanya dulu" to "Minta izin untuk setiap tindakan yang mengubah sesuatu"),
    "auto" to ("Otomatis dengan pengaman" to "Langsung jalan, kecuali tindakan merusak/tak bisa dibatalkan (hapus repo/database/file massal, force push)"),
    "full" to ("Otomatis penuh" to "Tidak pernah bertanya. Paling cepat, paling berisiko")
)

private val STYLES = listOf(
    "default" to ("Standar" to "Seimbang, mengikuti instruksi agent"),
    "ringkas" to ("Ringkas" to "Langsung ke inti, tanpa basa-basi"),
    "penjelasan" to ("Penjelasan" to "Seperti guru: alasan, contoh, langkah demi langkah"),
    "formal" to ("Formal" to "Profesional, bahasa baku"),
    "santai" to ("Santai" to "Bersahabat seperti teman")
)

/** Pengaturan "kecerdasan": gaya jawaban, pencarian web, ingatan, dan skills. */
@Composable
fun IntelligenceRows(part: String = "all") {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val settings by container.settingsRepository.settings.collectAsState()
    val memories by container.memoryStore.items.collectAsState()
    val skills by container.skillStore.skills.collectAsState()
    var sheet by remember { mutableStateOf<String?>(null) }
    var runnerOk by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) { runnerOk = runCatching { container.runnerApi.isConnected() }.getOrDefault(false) }

    val basic = part != "advanced"
    val advanced = part != "basic"
    if (basic) {
    SwitchRow(
        title = "Kerjakan di VPS",
        subtitle = if (runnerOk) "Semua chat dikerjakan agent di VPS — tetap jalan walau aplikasi ditutup atau HP mati"
        else "Hubungkan VPS Runner dulu (Pengaturan → Koneksi) untuk menjalankan semua chat di VPS",
        checked = settings.vpsMode && runnerOk,
        onCheckedChange = { v -> if (runnerOk || !v) container.settingsRepository.update { it.copy(vpsMode = v) } },
        horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    ListRow(
        title = "Izin tindakan",
        subtitle = APPROVALS.firstOrNull { it.first == settings.approvalMode }?.second?.let { "${it.first} · ${it.second}" } ?: "",
        subtitleMaxLines = 2,
        leading = { IconBadge(NineIcons.Shield) },
        trailing = { Chevron() },
        horizontalPadding = 18.dp,
        onClick = { sheet = "approval" }
    )
    Divider(inset = 68.dp)
    ListRow(
        title = "Gaya jawaban",
        subtitle = (STYLES.firstOrNull { it.first == settings.responseStyle }?.second?.first ?: "Standar") + " · " +
            (AutoSetup.LANGUAGES.firstOrNull { it.first == settings.replyLanguage }?.second?.first ?: "Ikuti bahasaku"),
        leading = { IconBadge(NineIcons.Chat) },
        trailing = { Chevron() },
        horizontalPadding = 18.dp,
        onClick = { sheet = "style" }
    )
    Divider(inset = 68.dp)
    ListRow(
        title = "Ingatan",
        subtitle = if (!settings.memoryEnabled) "Mati" else if (memories.isEmpty()) "Aktif · belum ada yang diingat"
        else "Aktif · ${memories.size} hal diingat lintas chat",
        leading = { IconBadge(NineIcons.Star) },
        trailing = { Chevron() },
        horizontalPadding = 18.dp,
        onClick = { sheet = "memory" }
    )
    }
    if (basic && advanced) Divider(inset = 68.dp)
    if (advanced) {
    ListRow(
        title = "Tugas bersamaan",
        subtitle = "Maks ${settings.maxParallelRuns} chat dikerjakan bersamaan di HP · sisanya antre (VPS tidak dibatasi)",
        subtitleMaxLines = 2,
        leading = { IconBadge(NineIcons.Bolt) },
        trailing = { Chevron() },
        horizontalPadding = 18.dp,
        onClick = { sheet = "parallel" }
    )
    Divider(inset = 68.dp)
    ListRow(
        title = "Pencarian web",
        subtitle = when (settings.searchProvider) {
            "brave" -> "Brave Search API"
            "tavily" -> "Tavily API"
            else -> "Gratis (DuckDuckGo/Bing)"
        } + " · agent bisa mencari info terbaru",
        subtitleMaxLines = 2,
        leading = { IconBadge(NineIcons.Search) },
        trailing = { Chevron() },
        horizontalPadding = 18.dp,
        onClick = { sheet = "search" }
    )
    Divider(inset = 68.dp)
    ListRow(
        title = "Skills & perintah /",
        subtitle = "${skills.size} skill · ketik / di chat, mis. " + skills.take(3).joinToString(" ") { "/${it.name}" },
        subtitleMaxLines = 2,
        leading = { IconBadge(NineIcons.Bolt) },
        trailing = { Chevron() },
        horizontalPadding = 18.dp,
        onClick = { sheet = "skills" }
    )
    }

    when (sheet) {
        "style" -> Sheet(title = "Gaya jawaban", subtitle = "Berlaku untuk semua agent", onDismiss = { sheet = null }) {
            STYLES.forEach { (key, label) ->
                ChoiceRow(title = label.first, subtitle = label.second, selected = settings.responseStyle == key, onClick = {
                    container.settingsRepository.update { it.copy(responseStyle = key) }
                })
            }
            Text("Bahasa jawaban", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText,
                modifier = Modifier.padding(top = 12.dp))
            AutoSetup.LANGUAGES.forEach { (key, label) ->
                ChoiceRow(title = label.first, subtitle = label.second, selected = settings.replyLanguage == key, onClick = {
                    container.settingsRepository.update { it.copy(replyLanguage = key) }
                })
            }
        }
        "approval" -> Sheet(
            title = "Izin tindakan",
            subtitle = "Kapan agent perlu minta izin sebelum mengubah sesuatu (menulis file, commit, build, perintah shell, dll.). Berlaku di HP & VPS.",
            onDismiss = { sheet = null }
        ) {
            APPROVALS.forEach { (key, label) ->
                ChoiceRow(title = label.first, subtitle = label.second, selected = settings.approvalMode == key, onClick = {
                    container.settingsRepository.update { it.copy(approvalMode = key) }
                    sheet = null
                })
            }
            if (settings.autoApproveSessions.isNotEmpty()) {
                GhostButton("Cabut izin otomatis di ${settings.autoApproveSessions.size} chat", icon = NineIcons.Trash, color = NineColors.TertiaryText, onClick = {
                    container.settingsRepository.update { it.copy(autoApproveSessions = emptySet()) }
                })
            }
        }
        "parallel" -> Sheet(
            title = "Tugas bersamaan",
            subtitle = "Kamu bisa membuka chat baru saat agent masih bekerja. Batas ini menjaga HP tidak panas dan key API tidak cepat kena limit.",
            onDismiss = { sheet = null }
        ) {
            listOf(1 to "Satu per satu", 2 to "Hemat baterai", 3 to "Seimbang (disarankan)", 4 to "Cepat", 6 to "Maksimal").forEach { (n, label) ->
                ChoiceRow(title = "$n tugas", subtitle = label, selected = settings.maxParallelRuns == n, onClick = {
                    container.settingsRepository.update { it.copy(maxParallelRuns = n) }
                    sheet = null
                })
            }
        }
        "search" -> SearchSheet(onDismiss = { sheet = null })
        "memory" -> MemorySheet(onDismiss = { sheet = null })
        "skills" -> SkillsSheet(onDismiss = { sheet = null })
    }
}

@Composable
private fun Chevron() = Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp))

@Composable
private fun SearchSheet(onDismiss: () -> Unit) {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val settings by container.settingsRepository.settings.collectAsState()
    var provider by remember { mutableStateOf(settings.searchProvider) }
    val hasKey = remember { container.keyVault.has(WebSearchTool.VAULT_KEY) }
    var key by remember { mutableStateOf("") }
    Sheet(
        title = "Pencarian web",
        subtitle = "Agent memakai web_search untuk info terbaru (berita, harga, versi library) lalu membaca sumbernya.",
        onDismiss = onDismiss,
        footer = {
            PrimaryButton("Simpan", modifier = Modifier.fillMaxWidth(), onClick = {
                if (key.isNotBlank()) container.keyVault.putSecret(WebSearchTool.VAULT_KEY, Clean.secret(key))
                container.settingsRepository.update { it.copy(searchProvider = provider) }
                onDismiss()
            })
        }
    ) {
        Column {
            ChoiceRow(title = "Gratis", subtitle = "DuckDuckGo, cadangan Bing. Tanpa key; kadang dibatasi bila terlalu sering.", selected = provider == "auto", onClick = { provider = "auto" })
            ChoiceRow(title = "Brave Search", subtitle = "Lebih stabil & akurat. Key gratis 2.000 kueri/bulan di brave.com/search/api", selected = provider == "brave", onClick = { provider = "brave" })
            ChoiceRow(title = "Tavily", subtitle = "Dioptimalkan untuk AI. Key gratis 1.000 kueri/bulan di tavily.com", selected = provider == "tavily", onClick = { provider = "tavily" })
        }
        if (provider != "auto") {
            SoftTextField(
                value = key, onValueChange = { key = it }, label = "API key",
                placeholder = if (hasKey) "Tersimpan · isi untuk mengganti" else "Tempel API key",
                isSecret = true, monospace = true,
                supportingText = "Disimpan terenkripsi di HP. Bila key kosong/gagal, otomatis memakai pencarian gratis."
            )
        }
    }
}

@Composable
private fun MemorySheet(onDismiss: () -> Unit) {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val settings by container.settingsRepository.settings.collectAsState()
    val items by container.memoryStore.items.collectAsState()
    var adding by remember { mutableStateOf("") }
    var confirmClear by remember { mutableStateOf(false) }
    Sheet(
        title = "Ingatan",
        subtitle = "Hal penting yang diingat agent lintas chat (preferensi, proyek, keputusan). Kamu bisa menambah, menghapus, atau mematikannya.",
        onDismiss = onDismiss
    ) {
        SwitchRow(
            title = "Aktifkan ingatan",
            subtitle = "Agent menyimpan & memakai ingatan di semua chat",
            checked = settings.memoryEnabled,
            onCheckedChange = { v -> container.settingsRepository.update { it.copy(memoryEnabled = v) } },
            horizontalPadding = 0.dp
        )
        UserProfileBlock()
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SoftTextField(value = adding, onValueChange = { adding = it }, label = "Tambah ingatan", placeholder = "mis. Saya suka desain minimalis gelap", modifier = Modifier.weight(1f))
            IconCircleButton(NineIcons.Plus, "Tambah", {
                runCatching { container.memoryStore.add(adding) }
                adding = ""
            }, enabled = adding.isNotBlank(), filled = true)
        }
        if (items.isEmpty()) {
            Text("Belum ada. Agent akan menyimpan sendiri hal penting yang kamu sampaikan.", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items.asReversed().forEach { m ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(NineColors.Surface, Radius.Field)
                        .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(m.text, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText, modifier = Modifier.weight(1f))
                    IconCircleButton(NineIcons.Trash, "Hapus", { container.memoryStore.remove(m.id) }, size = 36.dp, iconSize = 16.dp, tint = NineColors.TertiaryText)
                }
            }
        }
        if (items.isNotEmpty()) {
            if (confirmClear) {
                com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Hapus semua ingatan?", style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText)
                    GhostButton("Ya, hapus", onClick = { container.memoryStore.clear(); confirmClear = false }, color = NineColors.StatusError)
                    GhostButton("Batal", onClick = { confirmClear = false }, color = NineColors.TertiaryText)
                }
            } else {
                GhostButton("Hapus semua", icon = NineIcons.Trash, onClick = { confirmClear = true }, color = NineColors.TertiaryText)
            }
        }
    }
}

/** Profil pengguna otomatis (ala Hermes): dilihat, diubah, dimatikan, atau dihapus. */
@Composable
private fun UserProfileBlock() {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val store = container.userProfileStore
    val text by store.text.collectAsState()
    val on by store.enabled.collectAsState()
    var editing by remember { mutableStateOf(false) }
    var draft by remember(text) { mutableStateOf(text) }
    Column(
        Modifier.fillMaxWidth().background(NineColors.Surface, Radius.Field).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SwitchRow(
            title = "Profil pengguna otomatis",
            subtitle = "Agent menyusun ringkasan cara kerjamu (proyek, gaya jawaban, kebiasaan) dari chat terbaru, paling sering tiap 12 jam. " +
                "Chat samaran tidak dipakai.",
            checked = on,
            onCheckedChange = { store.setEnabled(it) },
            horizontalPadding = 0.dp
        )
        if (on) {
            if (editing) {
                SoftTextField(value = draft, onValueChange = { draft = it.take(com.ninedroid.app.data.repository.UserProfileStore.MAX_CHARS) },
                    label = "Profil", singleLine = false, maxLines = 12)
                com.ninedroid.app.ui.components.WrapRow {
                    GhostButton("Simpan", onClick = { store.set(draft); editing = false }, icon = NineIcons.Check, color = NineColors.PrimaryText)
                    GhostButton("Batal", onClick = { draft = text; editing = false }, color = NineColors.TertiaryText)
                }
            } else {
                Text(
                    text.ifBlank { "Belum ada — akan tersusun sendiri setelah beberapa chat." },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (text.isBlank()) NineColors.TertiaryText else NineColors.SecondaryText
                )
                com.ninedroid.app.ui.components.WrapRow {
                    GhostButton("Ubah", onClick = { editing = true }, icon = NineIcons.Edit, color = NineColors.TertiaryText)
                    if (text.isNotBlank()) GhostButton("Hapus profil", onClick = { store.clear() }, icon = NineIcons.Trash, color = NineColors.TertiaryText)
                }
            }
        }
    }
}

@Composable
private fun SkillsSheet(onDismiss: () -> Unit) {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val skills by container.skillStore.skills.collectAsState()
    var editing by remember { mutableStateOf<SkillStore.Skill?>(null) }
    var isNew by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    if (importing) SkillImportSheet(onDismiss = { importing = false })
    Sheet(
        title = "Skills",
        subtitle = "Paket instruksi siap pakai. Ketik /nama di chat (mis. /apk aplikasi kasir), atau agent memuatnya sendiri saat tugasnya cocok.",
        onDismiss = onDismiss,
        footer = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Skill baru", icon = NineIcons.Plus, modifier = Modifier.weight(1f), onClick = {
                    isNew = true
                    editing = SkillStore.Skill("", "", "")
                })
                SecondaryButton("Dari GitHub", icon = NineIcons.Download, modifier = Modifier.weight(1f), onClick = { importing = true })
            }
        }
    ) {
        var previewOf by remember { mutableStateOf<String?>(null) }
        previewOf?.let { html -> com.ninedroid.app.ui.components.HtmlPreviewDialog(html = html, onDismiss = { previewOf = null }) }
        val design = skills.filter { com.ninedroid.app.domain.design.DesignSkills.preview(it.name) != null }
        val others = skills - design.toSet()
        // Skill desain dikelompokkan dan punya pratinjau, supaya gayanya bisa dilihat sebelum dipakai.
        if (design.isNotEmpty()) {
            Text("Desain · ketuk Lihat untuk pratinjau", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText)
            Column {
                design.forEach { s ->
                    ListRow(
                        title = "/${s.name}",
                        subtitle = (com.ninedroid.app.domain.design.DesignSkills.kindOf(s.name)?.let { "$it · " } ?: "") + s.description,
                        subtitleMaxLines = 2,
                        trailing = {
                            GhostButton("Lihat", icon = NineIcons.Eye, color = NineColors.SecondaryText, onClick = {
                                previewOf = com.ninedroid.app.domain.design.DesignSkills.preview(s.name)
                            })
                        },
                        horizontalPadding = 0.dp,
                        onClick = {
                            isNew = false
                            editing = s
                        }
                    )
                }
            }
            Text("Lainnya", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText)
        }
        Column {
            others.forEach { s ->
                ListRow(
                    title = "/${s.name}",
                    subtitle = s.description,
                    subtitleMaxLines = 2,
                    trailing = { Chevron() },
                    horizontalPadding = 0.dp,
                    onClick = {
                        isNew = false
                        editing = s
                    }
                )
            }
        }
        GhostButton("Kembalikan skill bawaan", icon = NineIcons.Refresh, color = NineColors.TertiaryText, onClick = { container.skillStore.resetDefaults() })
    }
    editing?.let { s ->
        SkillEditor(
            initial = s,
            isNew = isNew,
            onDismiss = { editing = null },
            onSave = { updated ->
                runCatching { container.skillStore.upsert(if (isNew) null else s.name, updated) }
                editing = null
            },
            onDelete = {
                container.skillStore.delete(s.name)
                editing = null
            }
        )
    }
}

@Composable
private fun SkillEditor(
    initial: SkillStore.Skill,
    isNew: Boolean,
    onDismiss: () -> Unit,
    onSave: (SkillStore.Skill) -> Unit,
    onDelete: () -> Unit
) {
    var name by remember { mutableStateOf(initial.name) }
    var desc by remember { mutableStateOf(initial.description) }
    var instr by remember { mutableStateOf(initial.instructions) }
    Sheet(
        title = if (isNew) "Skill baru" else "/${initial.name}",
        onDismiss = onDismiss,
        footer = {
            com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryButton("Simpan", enabled = name.isNotBlank() && instr.isNotBlank(), onClick = {
                    onSave(SkillStore.Skill(name, desc.trim(), instr.trim()))
                })
                if (!isNew) GhostButton("Hapus", icon = NineIcons.Trash, onClick = onDelete, color = NineColors.TertiaryText)
            }
        }
    ) {
        com.ninedroid.app.domain.design.DesignSkills.preview(initial.name)?.let { html ->
            var show by remember { mutableStateOf(false) }
            SecondaryButton("Lihat pratinjau desain", icon = NineIcons.Eye, onClick = { show = true }, modifier = Modifier.fillMaxWidth())
            if (show) com.ninedroid.app.ui.components.HtmlPreviewDialog(html = html, onDismiss = { show = false })
        }
        SoftTextField(value = name, onValueChange = { name = it }, label = "Nama (dipanggil dengan /nama)", placeholder = "mis. kasir")
        SoftTextField(value = desc, onValueChange = { desc = it }, label = "Deskripsi singkat", placeholder = "Kapan skill ini dipakai", singleLine = false, maxLines = 3)
        SoftTextField(
            value = instr, onValueChange = { instr = it }, label = "Instruksi untuk agent",
            placeholder = "Langkah, aturan, format hasil yang diinginkan…", singleLine = false, minLines = 8, maxLines = 30
        )
        Spacer(Modifier.width(1.dp))
    }
}
