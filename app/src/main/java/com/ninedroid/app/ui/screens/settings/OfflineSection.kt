package com.ninedroid.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.SwitchRow
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import kotlinx.coroutines.launch

/** Mode offline: unduh/hapus model kecil di HP & pilih kapan dipakai. */
@Composable
fun OfflineRows() {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val st by container.offlineLlm.state.collectAsState()
    val settings by container.settingsRepository.settings.collectAsState()
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Mode offline", style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
        Text(
            when {
                st.downloading -> "Mengunduh model… ${(st.progress * 100).toInt()}% (±1,5 GB, sebaiknya pakai Wi-Fi)"
                st.downloaded -> "Model Qwen2.5 1.5B terpasang di HP. Dipakai otomatis saat tidak ada internet atau semua key gagal (tanpa tool, jawaban sederhana)."
                else -> "Unduh model kecil (±1,5 GB) agar 9droid tetap bisa menjawab tanpa internet. Cocok untuk tanya jawab ringan, bukan coding berat."
            },
            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
        )
        if (st.downloading) LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth(), color = NineColors.PrimaryText, trackColor = NineColors.Hairline)
        st.error?.let { Text("Gagal: $it", style = MaterialTheme.typography.bodySmall, color = NineColors.StatusError) }
        com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!st.downloaded && !st.downloading) {
                SecondaryButton("Unduh model", icon = NineIcons.Download, onClick = {
                    container.appScope.launch { container.offlineLlm.download() }
                })
            }
            if (st.downloaded) GhostButton("Hapus model", icon = NineIcons.Trash, color = NineColors.TertiaryText, onClick = { container.offlineLlm.delete() })
        }
    }
    if (st.downloaded) {
        SwitchRow(
            "Selalu pakai model offline",
            "Semua chat dijawab model di HP (hemat kuota & privat), tanpa tool dan tanpa VPS.",
            settings.offlineOnly,
            { v -> container.settingsRepository.update { it.copy(offlineOnly = v) } },
            horizontalPadding = 18.dp
        )
    }
}
