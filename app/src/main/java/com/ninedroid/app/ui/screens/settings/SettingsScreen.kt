package com.ninedroid.app.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.ninedroid.app.ui.components.PillSegmented
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ninedroid.app.BuildConfig
import com.ninedroid.app.data.repository.AppSettings
import com.ninedroid.app.ui.components.ConfirmDialog
import com.ninedroid.app.ui.components.Divider
import com.ninedroid.app.ui.components.IconBadge
import com.ninedroid.app.ui.components.ListRow
import com.ninedroid.app.ui.components.ScreenHeader
import com.ninedroid.app.ui.components.SectionHeader
import com.ninedroid.app.ui.components.SoftSnackbarHost
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.StepperRow
import com.ninedroid.app.ui.components.SwitchRow
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsRoute(
    viewModel: SettingsViewModel,
    onOpenRouter: () -> Unit = {},
    onOpenKeys: () -> Unit = {},
    onOpenProjects: () -> Unit = {}
) {
    val settings by viewModel.settings.collectAsState()
    val message by viewModel.message.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var includeSecrets by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val notifPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) viewModel.setNotifyKeyErrors(false)
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) viewModel.exportTo(uri, includeSecrets)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importFrom(uri)
    }
    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    SettingsScreen(
        settings = settings,
        busy = busy,
        includeSecrets = includeSecrets,
        onIncludeSecretsChange = { includeSecrets = it },
        onExport = {
            val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date())
            exportLauncher.launch("9droid-config-$stamp.json")
        },
        onImport = { importLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) },
        onMaxIterationsChange = viewModel::setMaxIterations,
        onTimeoutChange = viewModel::setTimeout,
        onShowBadgeChange = viewModel::setShowBadge,
        onClearChats = viewModel::clearChats,
        onClearLogs = viewModel::clearLogs,
        snackbar = snackbar,
        extra = SettingsExtraActions(
            onHealthInterval = viewModel::setHealthInterval,
            onNotifyChange = { enabled ->
                if (enabled && Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                viewModel.setNotifyKeyErrors(enabled)
            },
            onTtsAutoChange = viewModel::setTtsAutoRead,
            onReplayOnboarding = viewModel::replayOnboarding,
            onCrossProviderChange = viewModel::setCrossProviderFallback,
            onBackupRepoChange = viewModel::setBackupRepo,
            onAutoBackupChange = viewModel::setAutoBackup,
            onBackupNow = viewModel::backupToGitHub,
            onRestore = viewModel::restoreFromGitHub,
            onToolOutputChange = viewModel::setToolOutputK,
            onClearScopes = viewModel::clearAllowedScopes,
            onOpenKeys = onOpenKeys,
            onOpenRouter = onOpenRouter
        )
    )
}

/** Aksi tambahan pengaturan (health check, notifikasi, suara, onboarding). */
data class SettingsExtraActions(
    val onHealthInterval: (Int) -> Unit = {},
    val onNotifyChange: (Boolean) -> Unit = {},
    val onTtsAutoChange: (Boolean) -> Unit = {},
    val onReplayOnboarding: () -> Unit = {},
    val onCrossProviderChange: (Boolean) -> Unit = {},
    val onBackupRepoChange: (String) -> Unit = {},
    val onAutoBackupChange: (Boolean) -> Unit = {},
    val onBackupNow: () -> Unit = {},
    val onRestore: () -> Unit = {},
    val onToolOutputChange: (Int) -> Unit = {},
    val onClearScopes: () -> Unit = {},
    val onOpenKeys: () -> Unit = {},
    val onOpenRouter: () -> Unit = {}
)

@Composable
fun SettingsScreen(
    settings: AppSettings,
    busy: Boolean,
    includeSecrets: Boolean,
    onIncludeSecretsChange: (Boolean) -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onMaxIterationsChange: (Int) -> Unit,
    onTimeoutChange: (Int) -> Unit,
    onShowBadgeChange: (Boolean) -> Unit,
    onClearChats: () -> Unit,
    onClearLogs: () -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    extra: SettingsExtraActions = SettingsExtraActions()
) {
    var confirm by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }

    Box(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
    ) {
        val scroll = rememberScrollState()
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        // Posisi tiap bagian, untuk melompat dari hasil pencarian.
        val anchors = remember { androidx.compose.runtime.mutableStateMapOf<String, Int>() }
        var showAdvanced by remember { mutableStateOf(false) }
        var query by remember { mutableStateOf("") }
        fun anchor(key: String) = Modifier.onGloballyPositioned { anchors[key] = it.positionInParent().y.toInt() }
        fun jump(section: String, advanced: Boolean) {
            query = ""
            if (advanced) showAdvanced = true
            scope.launch {
                kotlinx.coroutines.delay(120)
                anchors[section]?.let { scroll.animateScrollTo((it - 24).coerceAtLeast(0)) }
            }
        }
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(bottom = 40.dp)
        ) {
            val repo = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container.settingsRepository
            var page by remember { mutableStateOf<String?>(null) }
            var adv by remember(page) { mutableStateOf(false) }
            var autoSetup by remember { mutableStateOf(false) }
            if (autoSetup) AutoSetupSheet(onDismiss = { autoSetup = false })
            fun open(p: String?, advanced: Boolean = false) {
                query = ""
                page = p
                if (advanced) scope.launch { kotlinx.coroutines.delay(30); adv = true }
            }
            androidx.activity.compose.BackHandler(enabled = page != null) {
                page = when (page) { "mascot", "voice" -> "look"; else -> null }
            }
            LaunchedEffect(page) { scroll.scrollTo(0) }

            if (page == null) {
                // ---------------------------------------------------------------- Beranda Pengaturan: 5 pintu
                ScreenHeader(title = "Pengaturan", subtitle = "9droid ${BuildConfig.VERSION_NAME}")
                SoftTextField(
                    value = query, onValueChange = { query = it }, label = "Cari pengaturan",
                    modifier = Modifier.padding(horizontal = NineSpacing.ScreenH).padding(top = 12.dp)
                )
                if (query.isNotBlank()) {
                    val hits = SETTINGS_INDEX.filter { it.label.contains(query, true) || it.pageTitle().contains(query, true) }
                    Group {
                        if (hits.isEmpty()) {
                            ListRow(title = "Tidak ditemukan", subtitle = "Coba kata lain, mis. \"biaya\", \"suara\", \"backup\"", horizontalPadding = 18.dp)
                        }
                        hits.take(8).forEach { h ->
                            ListRow(
                                title = h.label, subtitle = h.pageTitle(),
                                leading = { IconBadge(NineIcons.Search) }, horizontalPadding = 18.dp,
                                onClick = {
                                    if (h.page == "extras" && h.extra != null && h.extra !in settings.enabledExtras) {
                                        repo.update { it.copy(enabledExtras = it.enabledExtras + h.extra) }
                                    }
                                    open(h.page, h.advanced)
                                }
                            )
                        }
                    }
                }
                StatusSummary(onOpenKeys = extra.onOpenKeys)
                Spacer(Modifier.height(18.dp))
                Group {
                    ActionRow(
                        NineIcons.Sparkle, "Atur otomatis",
                        when (settings.setupPriority) { "hemat" -> "Saat ini: Hemat"; "kualitas" -> "Saat ini: Kualitas"; "seimbang" -> "Saat ini: Seimbang"; else -> "3 pertanyaan, puluhan pengaturan menyesuaikan" },
                        false
                    ) { autoSetup = true }
                }
                Spacer(Modifier.height(12.dp))
                Group {
                    SETTINGS_PAGES.forEachIndexed { idx, (id, icon, title, sub) ->
                        if (idx > 0) Divider(inset = 68.dp)
                        ActionRow(icon, title, sub, false) { open(id) }
                    }
                }
                Spacer(Modifier.height(12.dp))
                Group {
                    ActionRow(
                        NineIcons.Plus, "Fitur tambahan",
                        if (settings.enabledExtras.isEmpty()) "Backup GitHub, AI offline, mode tamu, ElevenLabs, kloning suara"
                        else "${settings.enabledExtras.size} aktif · " + EXTRAS.filter { it.first in settings.enabledExtras }.joinToString { it.second },
                        false
                    ) { open("extras") }
                }
            } else {
                // ---------------------------------------------------------------- Halaman bagian
                val title = when (page) { "mascot" -> "Maskot"; "voice" -> "Suara"; "extras" -> "Fitur tambahan"; else -> SETTINGS_PAGES.firstOrNull { it.first == page }?.third ?: "Pengaturan" }
                Row(Modifier.padding(horizontal = 10.dp).padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    com.ninedroid.app.ui.components.IconCircleButton(NineIcons.Back, "Kembali", {
                        page = when (page) { "mascot", "voice" -> "look"; else -> null }
                    })
                }
                ScreenHeader(title = title)
                Spacer(Modifier.height(8.dp))
                when (page) {
                    "models" -> {
                        Group {
                            ActionRow(NineIcons.Key, "API key & provider", "Tambah key, pilih model, harga & budget", false, extra.onOpenKeys)
                            Divider(inset = 68.dp)
                            ActionRow(NineIcons.Router, "Grup model & pemakaian", "Cara memilih model, biaya, riwayat & kesehatan key", false, extra.onOpenRouter)
                            Divider(inset = 18.dp)
                            AgentBrainRows("model")
                        }
                        AdvancedToggle(adv) { adv = !adv }
                        if (adv) Group {
                            SwitchRow(
                                title = "Cadangan lintas provider",
                                subtitle = "Bila semua key grup gagal (server sibuk, limit, kuota), coba key dari provider lain",
                                checked = settings.crossProviderFallback,
                                onCheckedChange = extra.onCrossProviderChange,
                                horizontalPadding = 18.dp
                            )
                            Divider(inset = 18.dp)
                            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Health check otomatis", style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
                                Text(
                                    "Uji semua key di latar belakang (tanpa memakan token) dan beri tahu bila ada yang gagal.",
                                    style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
                                )
                                PillSegmented(
                                    options = listOf(0, 15, 60, 360),
                                    selected = listOf(0, 15, 60, 360).minByOrNull { kotlin.math.abs(it - settings.healthIntervalMin) } ?: 0,
                                    onSelect = extra.onHealthInterval,
                                    label = { when (it) { 0 -> "Mati"; 15 -> "15 mnt"; 60 -> "1 jam"; else -> "6 jam" } }
                                )
                            }
                            Divider(inset = 18.dp)
                            SwitchRow(
                                title = "Notifikasi key error",
                                subtitle = "Saat key gagal autentikasi, kuota habis, atau health check gagal",
                                checked = settings.notifyKeyErrors,
                                onCheckedChange = extra.onNotifyChange,
                                horizontalPadding = 18.dp
                            )
                            Divider(inset = 18.dp)
                            SpeedRows()
                        }
                    }
                    "agent" -> {
                        Group { IntelligenceRows("basic") }
                        AdvancedToggle(adv) { adv = !adv }
                        if (adv) {
                            Group {
                                IntelligenceRows("advanced")
                                Divider(inset = 18.dp)
                                AgentBrainRows("behavior")
                            }
                            Spacer(Modifier.height(12.dp))
                            Group {
                                StepperRow(
                                    "Batas iterasi", "Berlaku untuk semua agent",
                                    settings.maxAgentIterations.toFloat(), { onMaxIterationsChange(it.toInt()) }, 1f..50f, 1f,
                                    horizontalPadding = 18.dp
                                )
                                Divider(inset = 18.dp)
                                StepperRow(
                                    "Batas hasil tool", "Ribuan karakter isi file/halaman yang dibaca agent. Lebih besar = lebih lengkap, tapi lebih boros token",
                                    settings.toolOutputK.toFloat(), { extra.onToolOutputChange(it.toInt()) }, 8f..128f, 8f,
                                    format = { "${it.toInt()}k" }, horizontalPadding = 18.dp
                                )
                                Divider(inset = 18.dp)
                                StepperRow(
                                    "Timeout stream", "Tunggu respons model",
                                    settings.requestTimeoutSec.toFloat(), { onTimeoutChange(it.toInt()) }, 15f..600f, 15f,
                                    format = { "${it.toInt()}s" }, horizontalPadding = 18.dp
                                )
                            }
                        }
                    }
                    "connect" -> {
                        Group {
                            RunnerRow()
                            Divider(inset = 68.dp)
                            TelegramRow()
                            Divider(inset = 68.dp)
                            GitHubRow()
                            Divider(inset = 68.dp)
                            ListRow(
                                title = "Server MCP",
                                subtitle = "Notion, Canva, Context7, dll. — dikelola di tab Agent → Server MCP",
                                subtitleMaxLines = 3,
                                leading = { IconBadge(NineIcons.Agents) },
                                horizontalPadding = 18.dp
                            )
                        }
                        AdvancedToggle(adv) { adv = !adv }
                        if (adv) Group {
                            ActionRow(
                                NineIcons.Shield, "Izin tersimpan",
                                if (settings.allowedScopes.isEmpty()) "Belum ada repo/server yang selalu diizinkan"
                                else settings.allowedScopes.joinToString { it.substringAfter(':') } + " · ketuk untuk hapus semua",
                                false
                            ) {
                                if (settings.allowedScopes.isNotEmpty()) {
                                    confirm = Triple(
                                        "Hapus izin tersimpan?",
                                        "Agent akan kembali meminta konfirmasi sebelum mengubah repo-repo ini.",
                                        extra.onClearScopes
                                    )
                                }
                            }
                        }
                    }
                    "look" -> {
                        Group {
                            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text("Tema", style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
                                PillSegmented(
                                    options = listOf("dark", "light", "system"),
                                    selected = settings.theme,
                                    onSelect = { t -> repo.update { it.copy(theme = t) } },
                                    label = { when (it) { "dark" -> "Gelap"; "light" -> "Terang"; else -> "Ikuti sistem" } }
                                )
                            }
                            Divider(inset = 18.dp)
                            ActionRow(NineIcons.Sparkle, "Maskot", "Ekspresi, posisi, animasi · bisa juga dengan menahan maskot", false) { page = "mascot" }
                            Divider(inset = 68.dp)
                            ActionRow(NineIcons.Speaker, "Suara", "Bacakan jawaban, suara natural", false) { page = "voice" }
                        }
                        AdvancedToggle(adv) { adv = !adv }
                        if (adv) Group {
                            SwitchRow(
                                title = "Info rute di balasan",
                                subtitle = "Provider dan alias key",
                                checked = settings.showRouteBadge,
                                onCheckedChange = onShowBadgeChange,
                                horizontalPadding = 18.dp
                            )
                        }
                    }
                    "mascot" -> Group { com.ninedroid.app.ui.mascot.MascotSettingsRows() }
                    "voice" -> Group { VoiceBasicRows(settings, extra) }
                    "data" -> {
                        var showLog by remember { mutableStateOf(false) }
                        if (showLog) ActivityLogSheet(onDismiss = { showLog = false })
                        Group {
                            ActionRow(NineIcons.Upload, "Ekspor ke .json", if (includeSecrets) "Termasuk API key" else "Tanpa API key", busy, onExport)
                            Divider(inset = 68.dp)
                            ActionRow(NineIcons.Download, "Impor dari .json", "Provider, group & agent", false, onImport)
                            Divider(inset = 68.dp)
                            SwitchRow(
                                title = "Sertakan API key",
                                subtitle = if (includeSecrets) "File berisi key dalam teks biasa" else "Aman untuk dibagikan",
                                checked = includeSecrets,
                                onCheckedChange = onIncludeSecretsChange,
                                leading = { IconBadge(NineIcons.Key) },
                                horizontalPadding = 18.dp
                            )
                            Divider(inset = 68.dp)
                            ActionRow(NineIcons.History, "Log aktivitas agent", "Semua tindakan penting agent (HP & VPS)", false) { showLog = true }
                        }
                        AdvancedToggle(adv) { adv = !adv }
                        if (adv) Group {
                            ActionRow(NineIcons.Chat, "Hapus riwayat chat", null, false) {
                                confirm = Triple("Hapus riwayat chat?", "Semua percakapan dihapus permanen.", onClearChats)
                            }
                            Divider(inset = 68.dp)
                            ActionRow(NineIcons.Pulse, "Hapus log routing", null, false) {
                                confirm = Triple("Hapus log routing?", "Riwayat perpindahan key dan cek kesehatan dihapus.", onClearLogs)
                            }
                            Divider(inset = 68.dp)
                            ActionRow(NineIcons.Agents, "Ulangi panduan awal", "Pengenalan → API key → atur otomatis → pilih tujuan", false, extra.onReplayOnboarding)
                            Divider(inset = 68.dp)
                            ListRow(
                                title = "Android Keystore",
                                subtitle = "API key dienkripsi AES-256-GCM dengan master key di hardware. Database hanya menyimpan versi tersamar, dan cloud backup dimatikan.",
                                subtitleMaxLines = 4,
                                leading = { IconBadge(NineIcons.Lock) },
                                horizontalPadding = 18.dp
                            )
                        }
                    }
                    "extras" -> {
                        Text(
                            "Nyalakan fitur yang kamu pakai. Fitur yang mati tetap aman — pengaturannya hanya disembunyikan supaya menu tetap ringkas.",
                            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText,
                            modifier = Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 6.dp)
                        )
                        EXTRAS.forEach { (key, label, desc) ->
                            val on = key in settings.enabledExtras
                            Spacer(Modifier.height(10.dp))
                            Group {
                                SwitchRow(
                                    title = label, subtitle = desc, checked = on,
                                    onCheckedChange = { v -> repo.update { it.copy(enabledExtras = if (v) it.enabledExtras + key else it.enabledExtras - key) } },
                                    horizontalPadding = 18.dp
                                )
                                if (on) {
                                    Divider(inset = 18.dp)
                                    when (key) {
                                        "backup" -> BackupRows(settings, busy, extra) { t, m, a -> confirm = Triple(t, m, a) }
                                        "offline" -> OfflineRows()
                                        "guest" -> AgentBrainRows("guest")
                                        "elevenlabs" -> ElevenLabsRows()
                                        "clone" -> VoiceProfileRows()
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Text(
                "9droid · AI agent & multi-key router",
                style = MaterialTheme.typography.labelSmall,
                color = NineColors.FaintText,
                modifier = Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 32.dp)
            )
        }
        SoftSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    confirm?.let { (title, message, action) ->
        ConfirmDialog(
            title = title,
            message = message,
            confirmLabel = if (title.startsWith("Pulihkan")) "Pulihkan" else "Hapus",
            onConfirm = {
                action()
                confirm = null
            },
            onDismiss = { confirm = null }
        )
    }
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .background(NineColors.Surface, Radius.Panel)
            .padding(vertical = 4.dp),
        content = content
    )
}

@Composable
private fun ActionRow(icon: ImageVector, title: String, subtitle: String?, loading: Boolean, onClick: () -> Unit) {
    ListRow(
        title = title,
        subtitle = subtitle,
        leading = { IconBadge(icon) },
        trailing = {
            if (loading) {
                CircularProgressIndicator(Modifier.size(16.dp), color = NineColors.SecondaryText, trackColor = Color.Transparent, strokeWidth = 1.6.dp)
            } else {
                Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp))
            }
        },
        horizontalPadding = 18.dp,
        onClick = if (loading) null else onClick
    )
}

@Preview(name = "Settings", widthDp = 390, heightDp = 1400, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun SettingsPreview() {
    NineDroidTheme {
        SettingsScreen(
            settings = AppSettings(maxAgentIterations = 12, requestTimeoutSec = 120),
            busy = false, includeSecrets = false,
            onIncludeSecretsChange = {}, onExport = {}, onImport = {},
            onMaxIterationsChange = {}, onTimeoutChange = {}, onShowBadgeChange = {},
            onClearChats = {}, onClearLogs = {}
        )
    }
}


/** Lima pintu di beranda Pengaturan: (id, ikon, judul, keterangan). */
private data class SettingsPage(val first: String, val icon: ImageVector, val third: String, val sub: String)

private val SETTINGS_PAGES = listOf(
    SettingsPage("models", NineIcons.Key, "Model & API key", "Key, grup model, model murah, batas biaya"),
    SettingsPage("agent", NineIcons.Agents, "Perilaku agent", "Izin, gaya & bahasa jawaban, ingatan, kerja di VPS"),
    SettingsPage("connect", NineIcons.Router, "Koneksi", "VPS Runner, Telegram, GitHub, server MCP"),
    SettingsPage("look", NineIcons.Sparkle, "Tampilan & suara", "Tema, maskot, suara"),
    SettingsPage("data", NineIcons.Lock, "Data & keamanan", "Ekspor/impor, log aktivitas, hapus data")
)

/** Fitur tambahan (key, judul, keterangan) — pengaturannya tampil hanya bila dinyalakan. */
private val EXTRAS = listOf(
    Triple("backup", "Backup ke GitHub", "Cadangkan provider, agent, tool & server MCP ke repo private"),
    Triple("offline", "AI offline di HP", "Model kecil (±1,5 GB) untuk menjawab tanpa internet"),
    Triple("guest", "Mode tamu / anak", "Kunci 9droid ke Chat saja untuk dipinjamkan"),
    Triple("elevenlabs", "ElevenLabs", "Suara premium, Scribe, kloning lewat ElevenLabs"),
    Triple("clone", "Kloning suaraku", "Rekam/unggah suaramu untuk dibacakan agent (lewat VPS)")
)

private data class SettingHit(val label: String, val page: String, val advanced: Boolean = false, val extra: String? = null) {
    fun pageTitle(): String = when (page) {
        "mascot" -> "Tampilan & suara › Maskot"
        "voice" -> "Tampilan & suara › Suara"
        "extras" -> "Fitur tambahan"
        else -> SETTINGS_PAGES.firstOrNull { it.first == page }?.third ?: ""
    } + if (advanced) " › Lanjutan" else ""
}

/** Indeks pencarian Pengaturan → halaman tujuan. */
private val SETTINGS_INDEX = listOf(
    SettingHit("API key & provider", "models"),
    SettingHit("Grup model, biaya & riwayat pemakaian", "models"),
    SettingHit("Model ringan (murah) untuk tugas kecil", "models"),
    SettingHit("Batas biaya per jawaban", "models"),
    SettingHit("Cadangan lintas provider", "models", true),
    SettingHit("Cek kesehatan key otomatis", "models", true),
    SettingHit("Notifikasi key error", "models", true),
    SettingHit("Kecepatan: utamakan tercepat, jalur cepat, uji kecepatan", "models", true),
    SettingHit("Kerjakan di VPS (mode VPS)", "agent"),
    SettingHit("Izin tindakan (tanya / otomatis)", "agent"),
    SettingHit("Gaya jawaban", "agent"),
    SettingHit("Bahasa jawaban", "agent"),
    SettingHit("Ingatan / memori", "agent"),
    SettingHit("Tugas bersamaan", "agent", true),
    SettingHit("Pencarian web (provider)", "agent", true),
    SettingHit("Skills & perintah /", "agent", true),
    SettingHit("Impor skill dari GitHub", "agent", true),
    SettingHit("Tanya dulu sampai paham", "agent", true),
    SettingHit("Mode rencana untuk tugas besar", "agent", true),
    SettingHit("Buka kanvas file otomatis", "agent", true),
    SettingHit("Pilih agent otomatis", "agent", true),
    SettingHit("Lanjut otomatis", "agent", true),
    SettingHit("Tanpa batas langkah", "agent", true),
    SettingHit("Uji kualitas agent", "agent", true),
    SettingHit("Iterasi maksimum, batas hasil tool & timeout", "agent", true),
    SettingHit("VPS Runner (kode sambung, status, perbarui)", "connect"),
    SettingHit("Telegram (bot, chat dengan agent)", "connect"),
    SettingHit("GitHub (akun & token)", "connect"),
    SettingHit("Server MCP", "connect"),
    SettingHit("Izin tersimpan", "connect", true),
    SettingHit("Tema terang / gelap", "look"),
    SettingHit("Maskot (ekspresi, posisi, animasi, intro)", "mascot"),
    SettingHit("Kurangi animasi", "mascot"),
    SettingHit("Suara: bacakan jawaban, suara natural", "voice"),
    SettingHit("Info rute di balasan", "look", true),
    SettingHit("Ekspor / impor data", "data"),
    SettingHit("Log aktivitas agent", "data"),
    SettingHit("Hapus semua chat", "data", true),
    SettingHit("Hapus log routing", "data", true),
    SettingHit("Ulangi panduan awal", "data", true),
    SettingHit("Android Keystore", "data", true),
    SettingHit("Backup ke GitHub", "extras", extra = "backup"),
    SettingHit("AI offline", "extras", extra = "offline"),
    SettingHit("Mode tamu / anak", "extras", extra = "guest"),
    SettingHit("ElevenLabs (API key, suara, Scribe, kloning)", "extras", extra = "elevenlabs"),
    SettingHit("Kloning suaraku (rekam / unggah audio)", "extras", extra = "clone")
)

/** Tombol "Lanjutan" di bawah tiap halaman: pengaturan jarang dipakai disembunyikan dulu. */
@Composable
private fun AdvancedToggle(open: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(top = 14.dp, bottom = 6.dp)
            .background(NineColors.Surface, Radius.Panel).clickable(onClick = onToggle).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(if (open) "Sembunyikan lanjutan" else "Lanjutan", style = MaterialTheme.typography.bodyLarge,
            color = NineColors.SecondaryText, modifier = Modifier.weight(1f))
        Icon(if (open) NineIcons.ChevronUp else NineIcons.ChevronDown, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp))
    }
    if (open) Spacer(Modifier.height(6.dp))
}

/** Suara dasar: bacakan otomatis & suara natural. */
@Composable
private fun VoiceBasicRows(settings: AppSettings, extra: SettingsExtraActions) {
    val repo = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container.settingsRepository
    SwitchRow(
        title = "Bacakan balasan otomatis",
        subtitle = "Gunakan text-to-speech setelah agent selesai menjawab",
        checked = settings.ttsAutoRead,
        onCheckedChange = extra.onTtsAutoChange,
        leading = { IconBadge(NineIcons.Speaker) },
        horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    SwitchRow(
        "Suara natural (lewat VPS)",
        "Jawaban dibacakan dengan suara AI bahasa Indonesia yang lebih alami. Butuh VPS Runner; tanpa VPS memakai suara bawaan HP.",
        settings.naturalVoice,
        { v -> repo.update { it.copy(naturalVoice = v) } },
        horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    ListRow(
        title = "Kloning suara & ElevenLabs",
        subtitle = "Ada di Fitur tambahan",
        leading = { IconBadge(NineIcons.Plus) },
        horizontalPadding = 18.dp
    )
}

/** Backup ke GitHub (Fitur tambahan). */
@Composable
private fun BackupRows(settings: AppSettings, busy: Boolean, extra: SettingsExtraActions, ask: (String, String, () -> Unit) -> Unit) {
    var repoName by remember(settings.backupRepo) { mutableStateOf(settings.backupRepo) }
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            "API key dan token tidak ikut dicadangkan. Memakai token dari server MCP GitHub.",
            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
        )
        SoftTextField(
            value = repoName,
            onValueChange = { repoName = it; extra.onBackupRepoChange(it) },
            label = "Repo backup", placeholder = "9droid-backup atau owner/repo", monospace = true
        )
    }
    Divider(inset = 18.dp)
    ActionRow(
        NineIcons.Upload, "Backup sekarang",
        if (settings.lastBackupAt > 0) "Terakhir ${SimpleDateFormat("d MMM yyyy, HH:mm", Locale("id")).format(Date(settings.lastBackupAt))}" else "Belum pernah",
        busy, extra.onBackupNow
    )
    Divider(inset = 68.dp)
    ActionRow(NineIcons.Download, "Pulihkan dari GitHub", "Gabungkan backup dengan data di HP ini", false) {
        ask("Pulihkan dari GitHub?", "Konfigurasi dari backup akan menimpa item dengan ID yang sama. API key yang belum ada perlu diisi ulang.", extra.onRestore)
    }
    Divider(inset = 68.dp)
    SwitchRow(
        title = "Backup otomatis harian", subtitle = "Berjalan di latar belakang saat ada internet",
        checked = settings.autoBackup, onCheckedChange = extra.onAutoBackupChange,
        leading = { IconBadge(NineIcons.History) }, horizontalPadding = 18.dp
    )
}


/** Daftar tindakan penting agent: bisa dicari & diekspor. */
@Composable
private fun ActivityLogSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val all = remember { com.ninedroid.app.system.ActivityLog.read(1000) }
    val fmt = remember { java.text.SimpleDateFormat("d MMM HH.mm", java.util.Locale("id", "ID")) }
    val shown = all.filter { query.isBlank() || it.tool.contains(query, true) || it.summary.contains(query, true) }
    com.ninedroid.app.ui.components.Sheet(
        title = "Log aktivitas agent",
        subtitle = "${all.size} tindakan tercatat · commit, tulis file, perintah VPS, push, dll.",
        onDismiss = onDismiss
    ) {
        SoftTextField(value = query, onValueChange = { query = it }, label = "Cari (tool atau isi)")
        com.ninedroid.app.ui.components.GhostButton("Ekspor / bagikan", icon = NineIcons.Share, color = NineColors.SecondaryText, onClick = {
            val text = com.ninedroid.app.system.ActivityLog.exportText()
            context.startActivity(
                android.content.Intent.createChooser(
                    android.content.Intent(android.content.Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(android.content.Intent.EXTRA_TEXT, text) },
                    "Ekspor log aktivitas"
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        })
        if (shown.isEmpty()) Text("Belum ada tindakan tercatat.", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
        shown.take(300).forEach { e ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Text(
                    "${if (e.ok) "✅" else "❌"} ${e.tool} · ${e.source}",
                    style = MaterialTheme.typography.labelLarge, color = NineColors.PrimaryText
                )
                Text(e.summary, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText, maxLines = 3)
                Text(fmt.format(java.util.Date(e.time)), style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
            }
        }
    }
}

/** Pengaturan suara ringkas (dipakai di layar panggilan suara). */
@Composable
fun VoiceQuickSettings() {
    val c = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container
    val settings by c.settingsRepository.settings.collectAsState()
    VoiceBasicRows(settings, SettingsExtraActions(onTtsAutoChange = { v -> c.settingsRepository.update { it.copy(ttsAutoRead = v) } }))
}
