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
            ScreenHeader(title = "Pengaturan", subtitle = "9droid ${BuildConfig.VERSION_NAME}")
            SoftTextField(
                value = query, onValueChange = { query = it }, label = "Cari pengaturan",
                modifier = Modifier.padding(horizontal = NineSpacing.ScreenH).padding(top = 12.dp)
            )
            if (query.isNotBlank()) {
                val hits = SETTINGS_INDEX.filter { (label, _, _) -> label.contains(query, true) }
                Group {
                    if (hits.isEmpty()) {
                        ListRow(title = "Tidak ditemukan", subtitle = "Coba kata lain, mis. \"biaya\", \"suara\", \"backup\"", horizontalPadding = 18.dp)
                    }
                    hits.take(8).forEach { (label, section, advanced) ->
                        ListRow(
                            title = label,
                            subtitle = section,
                            leading = { IconBadge(NineIcons.Search) },
                            horizontalPadding = 18.dp,
                            onClick = { jump(section, advanced) }
                        )
                    }
                }
            }

            StatusSummary(onOpenKeys = extra.onOpenKeys)
            VpsStatusCard()
            // Lompat cepat ke bagian pengaturan (seperti halaman terpisah).
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = NineSpacing.ScreenH).padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("Model & API key" to false, "Integrasi" to false, "Kecerdasan agent" to false, "Suara & tampilan" to true,
                    "Backup ke GitHub" to true, "Data" to true, "Lanjutan" to true).forEach { (sec, adv) ->
                    Text(sec, style = MaterialTheme.typography.labelLarge, color = NineColors.SecondaryText,
                        modifier = Modifier.background(NineColors.Elevated, Radius.Pill).clickable { jump(sec, adv) }
                            .padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }

            SectionHeader("Model & API key", Modifier.padding(top = 28.dp).then(anchor("Model & API key")))
            Group {
                ActionRow(NineIcons.Key, "API key & provider", "Tambah key, pilih model, harga & budget", false, extra.onOpenKeys)
                Divider(inset = 68.dp)
                ActionRow(NineIcons.Router, "Grup model & pemakaian", "Cara memilih model, biaya, riwayat & kesehatan key", false, extra.onOpenRouter)
                Divider(inset = 18.dp)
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
                        style = MaterialTheme.typography.bodySmall,
                        color = NineColors.TertiaryText
                    )
                    PillSegmented(
                        options = listOf(0, 15, 60, 360),
                        selected = listOf(0, 15, 60, 360).minByOrNull { kotlin.math.abs(it - settings.healthIntervalMin) } ?: 0,
                        onSelect = extra.onHealthInterval,
                        label = {
                            when (it) {
                                0 -> "Mati"
                                15 -> "15 mnt"
                                60 -> "1 jam"
                                else -> "6 jam"
                            }
                        }
                    )
                }
                Divider(inset = 18.dp)
                SpeedRows()
            }

            SectionHeader("Integrasi", Modifier.padding(top = 28.dp).then(anchor("Integrasi")))
            Group {
                ListRow(
                    title = "Server MCP lain",
                    subtitle = "Notion, Google, dll. — tambahkan di tab Agent → Server MCP.",
                    subtitleMaxLines = 3,
                    leading = { IconBadge(NineIcons.Agents) },
                    horizontalPadding = 18.dp
                )
                Divider(inset = 68.dp)
                GitHubRow()
                Divider(inset = 68.dp)
                RunnerRow()
                Divider(inset = 68.dp)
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
            SectionHeader("Kecerdasan agent", Modifier.padding(top = 28.dp).then(anchor("Kecerdasan agent")))
            Group {
                IntelligenceRows()
                Divider(inset = 18.dp)
                AgentBrainRows()
            }

            // Pengaturan yang jarang diubah disembunyikan agar layar tidak membingungkan.
            Spacer(Modifier.height(20.dp))
            Group {
                ListRow(
                    title = if (showAdvanced) "Sembunyikan pengaturan lanjutan" else "Pengaturan lanjutan",
                    subtitle = "Backup, suara & tampilan, data, batas teknis",
                    leading = { IconBadge(NineIcons.Settings) },
                    trailing = {
                        Icon(
                            if (showAdvanced) NineIcons.ChevronUp else NineIcons.ChevronDown, null,
                            tint = NineColors.FaintText, modifier = Modifier.size(16.dp)
                        )
                    },
                    horizontalPadding = 18.dp,
                    onClick = { showAdvanced = !showAdvanced }
                )
            }
            if (showAdvanced) {
            SectionHeader("Backup ke GitHub", Modifier.padding(top = 28.dp).then(anchor("Backup ke GitHub")))
            Group {
                var repoName by remember(settings.backupRepo) { mutableStateOf(settings.backupRepo) }
                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Simpan provider, grup model, agent, tool kustom & server MCP ke repo private. " +
                            "API key dan token tidak ikut dicadangkan. Memakai token dari server MCP GitHub.",
                        style = MaterialTheme.typography.bodySmall,
                        color = NineColors.TertiaryText
                    )
                    SoftTextField(
                        value = repoName,
                        onValueChange = {
                            repoName = it
                            extra.onBackupRepoChange(it)
                        },
                        label = "Repo backup",
                        placeholder = "9droid-backup atau owner/repo",
                        monospace = true
                    )
                }
                Divider(inset = 18.dp)
                ActionRow(
                    NineIcons.Upload, "Backup sekarang",
                    if (settings.lastBackupAt > 0)
                        "Terakhir ${SimpleDateFormat("d MMM yyyy, HH:mm", Locale("id")).format(Date(settings.lastBackupAt))}"
                    else "Belum pernah",
                    busy, extra.onBackupNow
                )
                Divider(inset = 68.dp)
                ActionRow(NineIcons.Download, "Pulihkan dari GitHub", "Gabungkan backup dengan data di HP ini", false) {
                    confirm = Triple(
                        "Pulihkan dari GitHub?",
                        "Konfigurasi dari backup akan menimpa item dengan ID yang sama. API key yang belum ada perlu diisi ulang.",
                        extra.onRestore
                    )
                }
                Divider(inset = 68.dp)
                SwitchRow(
                    title = "Backup otomatis harian",
                    subtitle = "Berjalan di latar belakang saat ada internet",
                    checked = settings.autoBackup,
                    onCheckedChange = extra.onAutoBackupChange,
                    leading = { IconBadge(NineIcons.History) },
                    horizontalPadding = 18.dp
                )
            }


            SectionHeader("Suara & tampilan", Modifier.padding(top = 28.dp).then(anchor("Suara & tampilan")))
            Group {
                Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Tema", style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
                    val repo = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container.settingsRepository
                    PillSegmented(
                        options = listOf("dark", "light", "system"),
                        selected = settings.theme,
                        onSelect = { t -> repo.update { it.copy(theme = t) } },
                        label = { when (it) { "dark" -> "Gelap"; "light" -> "Terang"; else -> "Ikuti sistem" } }
                    )
                }
                Divider(inset = 18.dp)
                com.ninedroid.app.ui.mascot.MascotSettingsRows()
                Divider(inset = 18.dp)
                run {
                    val repo = (LocalContext.current.applicationContext as com.ninedroid.app.NineDroidApplication).container.settingsRepository
                    SwitchRow(
                        "Suara natural (lewat VPS)",
                        "Jawaban dibacakan dengan suara AI bahasa Indonesia yang lebih alami. Butuh VPS Runner; tanpa VPS memakai suara bawaan HP.",
                        settings.naturalVoice,
                        { v -> repo.update { it.copy(naturalVoice = v) } },
                        horizontalPadding = 18.dp
                    )
                }
                Divider(inset = 18.dp)
                VoiceProfileRows()
                Divider(inset = 18.dp)
                ElevenLabsRows()
                Divider(inset = 18.dp)
                SwitchRow(
                    title = "Bacakan balasan otomatis",
                    subtitle = "Gunakan text-to-speech perangkat setelah agent selesai menjawab",
                    checked = settings.ttsAutoRead,
                    onCheckedChange = extra.onTtsAutoChange,
                    leading = { IconBadge(NineIcons.Speaker) },
                    horizontalPadding = 18.dp
                )
                Divider(inset = 18.dp)
                SwitchRow(
                    title = "Info rute di balasan",
                    subtitle = "Provider dan alias key",
                    checked = settings.showRouteBadge,
                    onCheckedChange = onShowBadgeChange,
                    horizontalPadding = 18.dp
                )
            }

            SectionHeader("Data", Modifier.padding(top = 28.dp).then(anchor("Data")))
            var showLog by remember { mutableStateOf(false) }
            if (showLog) ActivityLogSheet(onDismiss = { showLog = false })
            Group {
                ActionRow(NineIcons.History, "Log aktivitas agent", "Semua tindakan penting agent (HP & VPS)", false) { showLog = true }
                Divider(inset = 68.dp)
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
                ActionRow(NineIcons.Chat, "Hapus riwayat chat", null, false) {
                    confirm = Triple("Hapus riwayat chat?", "Semua percakapan dihapus permanen.", onClearChats)
                }
                Divider(inset = 68.dp)
                ActionRow(NineIcons.Pulse, "Hapus log routing", null, false) {
                    confirm = Triple("Hapus log routing?", "Riwayat perpindahan key dan cek kesehatan dihapus.", onClearLogs)
                }
                Divider(inset = 68.dp)
                ListRow(
                    title = "Android Keystore",
                    subtitle = "API key dienkripsi AES-256-GCM dengan master key di hardware. Database hanya menyimpan versi tersamar, dan cloud backup dimatikan.",
                    subtitleMaxLines = 4,
                    leading = { IconBadge(NineIcons.Lock) },
                    horizontalPadding = 18.dp
                )
            }

            SectionHeader("Lanjutan", Modifier.padding(top = 28.dp).then(anchor("Lanjutan")))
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
                Divider(inset = 18.dp)
                SwitchRow(
                    title = "Notifikasi key error",
                    subtitle = "Saat key gagal autentikasi, kuota habis, atau health check gagal",
                    checked = settings.notifyKeyErrors,
                    onCheckedChange = extra.onNotifyChange,
                    horizontalPadding = 18.dp
                )
                Divider(inset = 68.dp)
                ActionRow(NineIcons.Agents, "Ulangi panduan awal", "Pengenalan → API key → GitHub → pilih tujuan", false, extra.onReplayOnboarding)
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


/** Indeks pencarian Pengaturan: (label, bagian, ada di "Pengaturan lanjutan"). */
private val SETTINGS_INDEX = listOf(
    Triple("API key & provider", "Model & API key", false),
    Triple("Grup model, biaya & riwayat pemakaian", "Model & API key", false),
    Triple("Cadangan lintas provider", "Model & API key", false),
    Triple("Cek kesehatan key otomatis", "Model & API key", false),
    Triple("GitHub (akun & token)", "Integrasi", false),
    Triple("VPS Runner (kode sambung)", "Integrasi", false),
    Triple("Server MCP lain", "Integrasi", false),
    Triple("Izin tersimpan", "Integrasi", false),
    Triple("Mode VPS", "Kecerdasan agent", false),
    Triple("Izin tindakan (tanya / otomatis)", "Kecerdasan agent", false),
    Triple("Gaya jawaban", "Kecerdasan agent", false),
    Triple("Lanjut otomatis", "Kecerdasan agent", false),
    Triple("Batas biaya per jawaban", "Kecerdasan agent", false),
    Triple("Model ringan", "Kecerdasan agent", false),
    Triple("Memori", "Kecerdasan agent", false),
    Triple("Pencarian web (provider)", "Kecerdasan agent", false),
    Triple("Backup ke GitHub", "Backup ke GitHub", true),
    Triple("Suara (bicara & dengarkan)", "Suara & tampilan", true),
    Triple("Tampilan", "Suara & tampilan", true),
    Triple("Tema terang / gelap", "Suara & tampilan", true),
    Triple("Maskot 3D (ekspresi & animasi)", "Suara & tampilan", true),
    Triple("Kurangi animasi", "Suara & tampilan", true),
    Triple("Suara natural", "Suara & tampilan", true),
    Triple("Kloning suaraku (rekam / unggah audio)", "Suara & tampilan", true),
    Triple("Kamus kata pengenal suara", "Suara & tampilan", true),
    Triple("ElevenLabs (API key, suara, Scribe, kloning)", "Suara & tampilan", true),
    Triple("Posisi maskot di chat", "Suara & tampilan", true),
    Triple("Intro maskot", "Suara & tampilan", true),
    Triple("Kecepatan: utamakan tercepat, jalur cepat, uji kecepatan", "Model & API key", false),
    Triple("Mode rencana untuk tugas besar", "Kecerdasan agent", false),
    Triple("Tanya dulu sampai paham", "Kecerdasan agent", false),
    Triple("Uji kualitas agent", "Kecerdasan agent", false),
    Triple("Status VPS & perbarui runner", "Integrasi", false),
    Triple("Ekspor / impor data", "Data", true),
    Triple("Log aktivitas agent", "Data", true),
    Triple("Hapus semua chat", "Data", true),
    Triple("Hapus log routing", "Data", true),
    Triple("Iterasi maksimum & timeout", "Lanjutan", true),
    Triple("Android Keystore", "Lanjutan", true)
)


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
