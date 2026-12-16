package com.ninedroid.app.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextOverflow
import com.ninedroid.app.ui.components.AmbientGlowBox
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.domain.pricing.PricingCatalog
import com.ninedroid.app.ui.components.StatusDot
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Ringkasan "Akun & status" di puncak Pengaturan: semua yang penting dalam satu kartu.
 * Baris merah/kuning bisa diketuk untuk langsung memperbaikinya.
 */
@Composable
fun StatusSummary(onOpenKeys: () -> Unit) {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val keys by container.providerRepository.keys.collectAsState(initial = null)
    val github by produceState<Boolean?>(null) { value = runCatching { container.gitHubApi.token() != null }.getOrDefault(false) }
    val vps by produceState<Boolean?>(null) {
        value = withContext(Dispatchers.IO) {
            if (container.runnerApi.conn() == null) null
            else runCatching { container.runnerApi.info(); true }.getOrDefault(false)
        }
    }
    val vpsConfigured by produceState(false) { value = container.runnerApi.conn() != null }
    val cost by produceState(0L) {
        val start = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
        }.timeInMillis
        value = withContext(Dispatchers.IO) { runCatching { container.database.chatDao().costSince(start) }.getOrDefault(0L) }
    }
    var showVps by remember { mutableStateOf(false) }
    val update by produceState<com.ninedroid.app.system.AppUpdater.Release?>(null) {
        value = runCatching { container.appUpdater.check() }.getOrNull()
    }
    var updating by remember { mutableStateOf(false) }
    var updateMsg by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    update?.let { rel ->
        // Kartu update: satu ketuk unduh & pasang, tanpa membuka browser.
        Column(
            Modifier
                .padding(horizontal = NineSpacing.ScreenH)
                .padding(top = 18.dp)
                .fillMaxWidth()
                .background(NineColors.InverseGround, Radius.Panel)
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Versi baru tersedia · ${rel.name}", style = MaterialTheme.typography.titleSmall, color = NineColors.InverseText)
            if (rel.notes.isNotBlank()) {
                Text(rel.notes.take(240), style = MaterialTheme.typography.bodySmall, color = NineColors.InverseText.copy(alpha = 0.7f), maxLines = 4)
            }
            Text(
                updateMsg ?: if (updating) "Mengunduh…" else "Ketuk untuk unduh & pasang",
                style = MaterialTheme.typography.labelLarge,
                color = NineColors.InverseText,
                modifier = Modifier
                    .background(NineColors.InverseText.copy(alpha = 0.08f), Radius.Pill)
                    .pressable {
                        if (updating) return@pressable
                        updating = true
                        updateMsg = null
                        scope.launch {
                            updateMsg = runCatching {
                                if (container.appUpdater.install(rel)) "Layar pemasangan dibuka" else "Izinkan 9droid memasang aplikasi, lalu ketuk lagi"
                            }.getOrElse { "Gagal: ${it.message}" }
                            updating = false
                        }
                    }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
            )
        }
    }

    val list = keys
    val active = list?.count { it.status == KeyStatus.ACTIVE } ?: 0
    val resting = list?.count { it.status == KeyStatus.COOLDOWN } ?: 0

    // Kartu ber-aksen merah-hitam (glow ambient seperti layar chat), angka biaya ditonjolkan.
    AmbientGlowBox(
        modifier = Modifier
            .padding(horizontal = NineSpacing.ScreenH)
            .padding(top = 18.dp)
            .fillMaxWidth()
            .clip(Radius.Panel)
            .background(NineColors.Surface)
            .border(1.dp, NineColors.Hairline, Radius.Panel),
        intensity = 0.22f,
        spread = 0.95f,
        bias = Offset(0.92f, 0.0f)
    ) {
        Column(Modifier.padding(top = 18.dp, bottom = 8.dp)) {
            Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    Text("Biaya bulan ini", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        PricingCatalog.formatUsd(cost).ifBlank { "$0" },
                        style = MaterialTheme.typography.headlineMedium,
                        color = NineColors.PrimaryText
                    )
                }
                Text(
                    if (cost > 0) "dari semua chat" else "belum ada pemakaian berbayar",
                    style = MaterialTheme.typography.labelSmall,
                    color = NineColors.FaintText,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            Spacer(Modifier.height(10.dp))
            // Satu ringkasan untuk semuanya (key, GitHub, VPS): langsung tahu ada masalah atau tidak.
            val problems = listOfNotNull(
                "API key".takeIf { list != null && active == 0 },
                "VPS".takeIf { vpsConfigured && vps == false }
            )
            Text(
                if (list == null) "Memeriksa…" else if (problems.isEmpty()) "✅ Semua baik" else "⚠️ ${problems.size} perlu perhatian: ${problems.joinToString()}",
                style = MaterialTheme.typography.labelLarge,
                color = if (problems.isEmpty()) NineColors.SecondaryText else NineColors.StatusError,
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            Spacer(Modifier.height(10.dp))
            Box(Modifier.padding(horizontal = 20.dp).fillMaxWidth().height(1.dp).background(NineColors.Hairline))
            Spacer(Modifier.height(4.dp))
            StatusLine(
                when {
                    list == null -> KeyStatus.DISABLED
                    active > 0 -> KeyStatus.ACTIVE
                    resting > 0 -> KeyStatus.COOLDOWN
                    else -> KeyStatus.ERROR
                },
                "API key",
                when {
                    list == null -> "Memeriksa…"
                    list.isEmpty() -> "Tambah key"
                    active == 0 && resting > 0 -> "Semua istirahat"
                    active == 0 -> "Tidak ada yang aktif"
                    else -> "$active aktif" + if (resting > 0) " · $resting istirahat" else ""
                },
                onClick = onOpenKeys
            )
            StatusLine(
                when (github) { null -> KeyStatus.DISABLED; true -> KeyStatus.ACTIVE; false -> KeyStatus.COOLDOWN },
                "GitHub",
                when (github) { null -> "Memeriksa…"; true -> "Tersambung"; false -> "Belum tersambung" }
            )
            StatusLine(
                when {
                    !vpsConfigured -> KeyStatus.DISABLED
                    vps == true -> KeyStatus.ACTIVE
                    vps == null -> KeyStatus.DISABLED
                    else -> KeyStatus.ERROR
                },
                "VPS",
                when {
                    !vpsConfigured -> "Tidak dipakai"
                    vps == true -> "Online"
                    vps == null -> "Memeriksa…"
                    else -> "Tidak terjangkau"
                },
                onClick = if (vps == true) ({ showVps = true }) else null
            )
            // Pemberitahuan runner (perlu update / AI lokal belum terpasang) masuk ke kartu yang sama.
            VpsStatusCard(embedded = true)
        }
    }
    if (showVps) VpsPanel(onDismiss = { showVps = false })
}

@Composable
private fun StatusLine(status: KeyStatus, title: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        Modifier
            .fillMaxWidth()
            .let { if (onClick != null) it.pressable(scaleTo = 0.98f, onClick = onClick) else it }
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StatusDot(status)
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText, modifier = Modifier.weight(1f), maxLines = 1)
        Text(value, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(6.dp))
        if (onClick != null) Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(14.dp))
        else Spacer(Modifier.width(14.dp))
    }
}
