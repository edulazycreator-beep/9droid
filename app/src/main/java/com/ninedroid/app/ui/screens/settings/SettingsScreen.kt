package com.ninedroid.app.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ninedroid.app.BuildConfig
import com.ninedroid.app.data.repository.AppSettings
import com.ninedroid.app.ui.components.Hairline
import com.ninedroid.app.ui.components.InverseBannerButton
import com.ninedroid.app.ui.components.NumberStepper
import com.ninedroid.app.ui.components.ScreenTopBar
import com.ninedroid.app.ui.components.SectionLabel
import com.ninedroid.app.ui.components.SharpCard
import com.ninedroid.app.ui.components.SharpConfirmDialog
import com.ninedroid.app.ui.components.SharpSnackbarHost
import com.ninedroid.app.ui.components.SquareButton
import com.ninedroid.app.ui.components.ToggleRow
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.tabular
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SettingsRoute(viewModel: SettingsViewModel) {
    val settings by viewModel.settings.collectAsState()
    val message by viewModel.message.collectAsState()
    val busy by viewModel.busy.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var includeSecrets by remember { mutableStateOf(false) }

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
        snackbar = snackbar
    )
}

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
    snackbar: SnackbarHostState = remember { SnackbarHostState() }
) {
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }

    Box(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
    ) {
        Column(Modifier.fillMaxSize()) {
            ScreenTopBar(title = "Settings", subtitle = "9DROID ${BuildConfig.VERSION_NAME.uppercase()}")
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = NineSpacing.ScreenH, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(NineSpacing.Block)
            ) {
                // ---- Konfigurasi ----
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionLabel("Import / Export konfigurasi")
                    SharpCard {
                        Text(
                            "Provider, Router Group, dan profil Agent dalam satu file .json — untuk backup atau migrasi perangkat.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = NineColors.SecondaryText
                        )
                        Hairline()
                        ToggleRow(
                            title = "Sertakan API key",
                            subtitle = if (includeSecrets) "File berisi API key dalam teks biasa. Simpan di lokasi aman."
                            else "API key disembunyikan — file aman dibagikan.",
                            checked = includeSecrets,
                            onCheckedChange = onIncludeSecretsChange
                        )
                    }
                    InverseBannerButton(
                        text = "Export .json",
                        supportingText = if (includeSecrets) "Termasuk API key" else "Tanpa API key",
                        icon = NineIcons.Upload,
                        loading = busy,
                        onClick = onExport
                    )
                    SquareButton(
                        text = "Import .json",
                        onClick = onImport,
                        icon = NineIcons.Download,
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // ---- Keamanan ----
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionLabel("Keamanan")
                    SharpCard {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(NineIcons.Lock, contentDescription = null, tint = NineColors.PrimaryText, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(12.dp))
                            Text("Android Keystore", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
                        }
                        SpecLine("Enkripsi nilai", "AES-256-GCM")
                        SpecLine("Enkripsi kunci", "AES-256-SIV")
                        SpecLine("Master key", "Hardware-backed Keystore")
                        SpecLine("Database", "Hanya versi tersamar")
                        SpecLine("Cloud backup", "Dinonaktifkan")
                    }
                }

                // ---- Agent & jaringan ----
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionLabel("Agent & jaringan")
                    NumberStepper(
                        label = "Batas iterasi agent (global)",
                        value = settings.maxAgentIterations.toFloat(),
                        onValueChange = { onMaxIterationsChange(it.toInt()) },
                        range = 1f..25f,
                        step = 1f,
                        supportingText = "Batas atas loop tool-calling untuk semua profil agent."
                    )
                    NumberStepper(
                        label = "Timeout baca stream",
                        value = settings.requestTimeoutSec.toFloat(),
                        onValueChange = { onTimeoutChange(it.toInt()) },
                        range = 15f..600f,
                        step = 15f,
                        format = { "${it.toInt()}s" }
                    )
                    SharpCard(contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                        ToggleRow(
                            title = "Metadata routing",
                            subtitle = "Provider · alias key · model di bawah balasan AI",
                            checked = settings.showRouteBadge,
                            onCheckedChange = onShowBadgeChange
                        )
                    }
                }

                // ---- Data ----
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionLabel("Data")
                    SquareButton(
                        text = "Hapus riwayat chat",
                        onClick = { confirm = "Seluruh riwayat chat akan dihapus permanen." to onClearChats },
                        icon = NineIcons.Trash,
                        modifier = Modifier.fillMaxWidth()
                    )
                    SquareButton(
                        text = "Hapus log routing",
                        onClick = { confirm = "Seluruh log fallback & health check akan dihapus." to onClearLogs },
                        icon = NineIcons.Trash,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("9droid", style = MaterialTheme.typography.headlineSmall, color = NineColors.PrimaryText)
                    Text(
                        "AI Agent & Multi-API Key Router · v${BuildConfig.VERSION_NAME}",
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = NineColors.MutedText
                    )
                }
                Spacer(Modifier.height(24.dp))
            }
        }
        SharpSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    confirm?.let { (message, action) ->
        SharpConfirmDialog(
            title = "Konfirmasi",
            message = message,
            confirmLabel = "Hapus",
            onConfirm = {
                action()
                confirm = null
            },
            onDismiss = { confirm = null }
        )
    }
}

@Composable
private fun SpecLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = NineColors.MutedText, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText)
    }
}

@Preview(name = "Settings", widthDp = 390, heightDp = 1500, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun SettingsPreview() {
    NineDroidTheme {
        SettingsScreen(
            settings = AppSettings(maxAgentIterations = 12, requestTimeoutSec = 120),
            busy = false,
            includeSecrets = false,
            onIncludeSecretsChange = {}, onExport = {}, onImport = {},
            onMaxIterationsChange = {}, onTimeoutChange = {}, onShowBadgeChange = {},
            onClearChats = {}, onClearLogs = {}
        )
    }
}

@Preview(name = "Settings · Include keys", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun SettingsSecretsPreview() {
    NineDroidTheme {
        SettingsScreen(
            settings = AppSettings(),
            busy = true,
            includeSecrets = true,
            onIncludeSecretsChange = {}, onExport = {}, onImport = {},
            onMaxIterationsChange = {}, onTimeoutChange = {}, onShowBadgeChange = {},
            onClearChats = {}, onClearLogs = {}
        )
    }
}
