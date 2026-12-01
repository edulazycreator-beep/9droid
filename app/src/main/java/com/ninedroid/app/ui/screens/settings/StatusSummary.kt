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

    val list = keys
    val active = list?.count { it.status == KeyStatus.ACTIVE } ?: 0
    val resting = list?.count { it.status == KeyStatus.COOLDOWN } ?: 0

    Column(
        Modifier
            .padding(horizontal = NineSpacing.ScreenH)
            .padding(top = 18.dp)
            .fillMaxWidth()
            .background(NineColors.Surface, Radius.Panel)
            .padding(vertical = 6.dp)
    ) {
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
                list.isEmpty() -> "Belum ada — ketuk untuk menambah"
                active == 0 && resting > 0 -> "Semua key sedang istirahat"
                active == 0 -> "Tidak ada key yang aktif — ketuk untuk memeriksa"
                else -> "$active aktif" + if (resting > 0) " · $resting istirahat" else ""
            },
            onClick = onOpenKeys
        )
        StatusLine(
            when (github) { null -> KeyStatus.DISABLED; true -> KeyStatus.ACTIVE; false -> KeyStatus.COOLDOWN },
            "GitHub",
            when (github) { null -> "Memeriksa…"; true -> "Tersambung"; false -> "Belum tersambung — atur di Integrasi di bawah" }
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
                !vpsConfigured -> "Tidak dipakai (opsional)"
                vps == true -> "Online — ketuk untuk Panel VPS"
                vps == null -> "Memeriksa…"
                else -> "Tidak terjangkau — cek tunnel (9runner status)"
            },
            onClick = if (vps == true) ({ showVps = true }) else null
        )
        StatusLine(KeyStatus.ACTIVE, "Biaya bulan ini", if (cost > 0) PricingCatalog.formatUsd(cost) else "$0 · belum ada pemakaian berbayar", dot = false)
    }
    if (showVps) VpsPanel(onDismiss = { showVps = false })
}

@Composable
private fun StatusLine(status: KeyStatus, title: String, value: String, onClick: (() -> Unit)? = null, dot: Boolean = true) {
    Row(
        Modifier
            .fillMaxWidth()
            .let { if (onClick != null) it.pressable(scaleTo = 0.98f, onClick = onClick) else it }
            .padding(horizontal = 18.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        if (dot) StatusDot(status) else Spacer(Modifier.size(8.dp))
        Spacer(Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText, modifier = Modifier.width(104.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText, modifier = Modifier.weight(1f), maxLines = 2)
        if (onClick != null) Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(14.dp))
    }
}
