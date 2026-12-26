package com.ninedroid.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.domain.runner.RunnerConnector
import com.ninedroid.app.ui.components.CodeBlock
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.IconBadge
import com.ninedroid.app.ui.components.ListRow
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.SwitchRow
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val INSTALL_CMD =
    "curl -fsSL https://raw.githubusercontent.com/edulazycreator-beep/9droid/main/runner/install.sh | sudo bash"

/** Baris "VPS Runner" di Pengaturan → Integrasi, beserta lembar penyambungannya. */
@Composable
fun RunnerRow() {
    val context = LocalContext.current
    val connector = (context.applicationContext as NineDroidApplication).container.runnerConnector
    var version by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<RunnerConnector.Status?>(null) }
    var open by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(false) }
    LaunchedEffect(version) { status = runCatching { connector.status() }.getOrNull() }

    val st = status
    ListRow(
        title = "VPS Runner",
        subtitle = when {
            st == null -> "Memuat…"
            !st.connected -> "Komputer Linux pribadi untuk agent: jalankan kode, build APK cepat, preview website"
            st.error != null -> "Terhubung, tapi error: ${st.error}"
            else -> "Terhubung · ${st.toolCount} tool · ketuk untuk panel (status, file, terminal, jadwal, tugas)"
        },
        subtitleMaxLines = 3,
        leading = { IconBadge(NineIcons.Server) },
        trailing = { Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp)) },
        horizontalPadding = 18.dp,
        onClick = { if (st?.connected == true && st.error == null) panel = true else open = true }
    )
    if (panel) {
        VpsPanel(onDismiss = { panel = false }, onSettings = { panel = false; open = true })
    }
    if (open) {
        RunnerSheet(
            connector = connector,
            status = st,
            onDismiss = { open = false },
            onChanged = { version++ }
        )
    }
}

/** Baris "Telegram" di Pengaturan → Koneksi. */
@Composable
fun TelegramRow() {
    val connector = (LocalContext.current.applicationContext as NineDroidApplication).container.runnerConnector
    var open by remember { mutableStateOf(false) }
    ListRow(
        title = "Telegram",
        subtitle = "Suruh agent lewat bot Telegram pribadimu, walau aplikasi tertutup",
        subtitleMaxLines = 3,
        leading = { IconBadge(NineIcons.Send) },
        trailing = { Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp)) },
        horizontalPadding = 18.dp,
        onClick = { open = true }
    )
    if (open) {
        var status by remember { mutableStateOf<RunnerConnector.Status?>(null) }
        LaunchedEffect(Unit) { status = runCatching { connector.status() }.getOrNull() }
        Sheet(title = "Telegram", onDismiss = { open = false }) {
            val st = status
            when {
                st == null -> com.ninedroid.app.ui.components.SkeletonLines()
                st.connected -> TelegramCard()
                else -> Text(
                    "Bot Telegram dijalankan oleh VPS Runner. Sambungkan VPS dulu di Pengaturan → Koneksi → VPS Runner, lalu buka lagi halaman ini.",
                    style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText
                )
            }
        }
    }
}

@Composable
private fun RunnerSheet(
    connector: RunnerConnector,
    status: RunnerConnector.Status?,
    onDismiss: () -> Unit,
    onChanged: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val uri = LocalUriHandler.current
    val context = LocalContext.current
    var code by remember { mutableStateOf("") }
    var autoAllow by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }
    var showCode by remember { mutableStateOf(false) }
    val connected = status?.connected == true
    val container = (context.applicationContext as NineDroidApplication).container

    /** Pindai QR dari `9runner` (UI kamera Google Play services — tanpa izin kamera di aplikasi). */
    fun scanQr() {
        runCatching {
            com.google.mlkit.vision.codescanner.GmsBarcodeScanning.getClient(context)
                .startScan()
                .addOnSuccessListener { b ->
                    val v = b.rawValue.orEmpty()
                    if (v.contains("/mcp")) {
                        code = v
                        isError = false
                        message = "QR terbaca. Ketuk ${if (connected) "Sambungkan ulang" else "Hubungkan"}."
                    } else {
                        isError = true
                        message = "QR ini bukan kode sambung 9runner."
                    }
                }
                .addOnFailureListener {
                    isError = true
                    message = "Gagal memindai: ${it.message ?: "pemindai tidak tersedia"}"
                }
        }.onFailure {
            isError = true
            message = "Pemindai QR butuh Google Play services."
        }
    }

    Sheet(
        title = "VPS Runner",
        subtitle = "Agent mendapat komputer Linux sendiri di VPS-mu: shell di container terpisah, build APK tanpa menunggu GitHub Actions, dan link preview website instan.",
        onDismiss = onDismiss,
        footer = {
            PrimaryButton(
                if (connected) "Sambungkan ulang" else "Hubungkan",
                enabled = code.isNotBlank() && !busy,
                loading = busy,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    busy = true
                    message = null
                    scope.launch {
                        try {
                            val n = connector.connect(code, autoAllow)
                            val container = (context.applicationContext as NineDroidApplication).container
                            runCatching { container.vpsTasks.pushDefaultConfig() }
                            // Utamakan VPS: Mode VPS langsung aktif setelah tersambung (bisa dimatikan di Kecerdasan agent).
                            container.settingsRepository.update { it.copy(vpsMode = true) }
                            com.ninedroid.app.domain.runner.VpsTasks.Scheduler.apply(context, true)
                            isError = false
                            message = "Terhubung · $n tool siap. Mode VPS aktif: chat dikerjakan di VPS (otomatis pindah ke HP bila VPS tidak terjangkau)."
                            code = ""
                            onChanged()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            isError = true
                            message = "Gagal: ${e.message ?: e.javaClass.simpleName}"
                        } finally {
                            busy = false
                        }
                    }
                }
            )
        }
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("1. Pasang di VPS (sekali saja)", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
            Text(
                "Masuk ke VPS lewat SSH/Termux, lalu jalankan perintah ini. Pertama kali sekitar 5–10 menit.",
                style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
            )
            CodeBlock("bash", INSTALL_CMD)
            Text(
                "Di akhir, muncul \"Kode sambung\". Lupa? Jalankan perintah 9runner di VPS untuk melihatnya lagi.",
                style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("2. Tempel kode sambung", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
            SecondaryButton("Pindai QR dari 9runner", icon = NineIcons.Qr, onClick = { scanQr() }, modifier = Modifier.fillMaxWidth())
            // Kunci setelah tanda # disamarkan agar tidak ikut terlihat di screenshot.
            SoftTextField(
                value = code,
                onValueChange = { code = it },
                label = "atau tempel kode sambung",
                placeholder = "https://…/mcp#kunci",
                singleLine = showCode.not(),
                maxLines = 4,
                monospace = true,
                isSecret = !showCode && code.isNotBlank(),
                supportingText = if (connected) "Sekarang: ${status?.url} · kunci ••••" else null
            )
            if (code.isNotBlank()) {
                GhostButton(if (showCode) "Sembunyikan kunci" else "Tampilkan kode", onClick = { showCode = !showCode }, icon = NineIcons.Eye, color = NineColors.TertiaryText)
            }
            SwitchRow(
                title = "Izinkan tanpa bertanya",
                subtitle = "Perintah berjalan di container terisolasi, jadi agent tidak perlu minta izin setiap kali. Bisa dicabut di Izin tersimpan.",
                checked = autoAllow,
                onCheckedChange = { autoAllow = it },
                horizontalPadding = 0.dp
            )
            message?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = if (isError) NineColors.StatusError else NineColors.SecondaryText)
            }
        }
        if (connected) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Alamat trycloudflare bisa berubah bila VPS restart — jalankan 9runner di VPS lalu pindai QR-nya lagi. " +
                        "Agar alamat tetap: pasang ulang dengan ngrok (NGROK_DOMAIN) atau domain sendiri lewat Cloudflare Tunnel (CF_TOKEN + CF_HOST).",
                    style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
                )
                GhostButton("Buat kunci baru", icon = NineIcons.Key, color = NineColors.TertiaryText, onClick = {
                    // Ganti kunci VPS dari aplikasi (mis. setelah kode sambung terlihat orang lain).
                    busy = true
                    scope.launch {
                        try {
                            val newToken = container.runnerApi.action("rotate_token").let { r ->
                                (r["token"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: error(r.toString())
                            }
                            val url = status?.url ?: error("alamat runner tidak diketahui")
                            connector.connect("$url#$newToken", autoAllow = true)
                            isError = false
                            message = "Kunci baru aktif. Kode sambung lama (termasuk yang ada di screenshot) tidak berlaku lagi."
                            onChanged()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            isError = true
                            message = "Gagal membuat kunci baru: ${e.message}. Di VPS bisa juga: 9runner token-baru"
                        } finally {
                            busy = false
                        }
                    }
                })
                GhostButton("Putuskan runner", icon = NineIcons.Trash, color = NineColors.TertiaryText, onClick = {
                    scope.launch {
                        connector.disconnect()
                        (context.applicationContext as NineDroidApplication).container.settingsRepository.update { it.copy(vpsMode = false) }
                        com.ninedroid.app.domain.runner.VpsTasks.Scheduler.apply(context, false)
                        onChanged()
                        onDismiss()
                    }
                })
            }
        }
        if (connected) SyncCard()
        if (connected) TelegramCard()
        GhostButton("Panduan lengkap", icon = NineIcons.ChevronRight, color = NineColors.TertiaryText, onClick = {
            runCatching { uri.openUri("https://github.com/edulazycreator-beep/9droid/tree/main/runner#readme") }
        })
    }
}
