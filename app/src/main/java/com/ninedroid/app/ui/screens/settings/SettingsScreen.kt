package com.ninedroid.app.ui.screens.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import com.ninedroid.app.ui.components.StepperRow
import com.ninedroid.app.ui.components.SwitchRow
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius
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
    var confirm by remember { mutableStateOf<Triple<String, String, () -> Unit>?>(null) }

    Box(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 40.dp)
        ) {
            ScreenHeader(title = "Settings", subtitle = "9droid ${BuildConfig.VERSION_NAME}")

            SectionHeader("Agent", Modifier.padding(top = 28.dp))
            Group {
                StepperRow(
                    "Batas iterasi", "Berlaku untuk semua agent",
                    settings.maxAgentIterations.toFloat(), { onMaxIterationsChange(it.toInt()) }, 1f..25f, 1f,
                    horizontalPadding = 18.dp
                )
                Divider(inset = 18.dp)
                StepperRow(
                    "Timeout stream", "Tunggu respons model",
                    settings.requestTimeoutSec.toFloat(), { onTimeoutChange(it.toInt()) }, 15f..600f, 15f,
                    format = { "${it.toInt()}s" }, horizontalPadding = 18.dp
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

            SectionHeader("Konfigurasi", Modifier.padding(top = 28.dp))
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
            }

            SectionHeader("Keamanan", Modifier.padding(top = 28.dp))
            Group {
                ListRow(
                    title = "Android Keystore",
                    subtitle = "API key dienkripsi AES-256-GCM dengan master key di hardware. Database hanya menyimpan versi tersamar, dan cloud backup dimatikan.",
                    subtitleMaxLines = 4,
                    leading = { IconBadge(NineIcons.Lock) },
                    horizontalPadding = 18.dp
                )
            }

            SectionHeader("Data", Modifier.padding(top = 28.dp))
            Group {
                ActionRow(NineIcons.Chat, "Hapus riwayat chat", null, false) {
                    confirm = Triple("Hapus riwayat chat?", "Semua percakapan dihapus permanen.", onClearChats)
                }
                Divider(inset = 68.dp)
                ActionRow(NineIcons.Pulse, "Hapus log routing", null, false) {
                    confirm = Triple("Hapus log routing?", "Riwayat fallback dan health check dihapus.", onClearLogs)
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
