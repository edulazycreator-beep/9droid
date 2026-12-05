package com.ninedroid.app.ui.mascot

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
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
import com.ninedroid.app.ui.components.Divider
import com.ninedroid.app.ui.components.SwitchRow
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.Radius

/** Pengaturan maskot + panggung kecil untuk mencoba semua ekspresi. */
@Composable
fun MascotSettingsRows() {
    val repo = (LocalContext.current.applicationContext as NineDroidApplication).container.settingsRepository
    val s by repo.settings.collectAsState()
    var preview by remember { mutableStateOf(MascotMood.HAPPY) }
    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Mascot(preview, 168.dp)
        Text("Ketuk, tekan lama, geser, atau goyangkan HP", style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
        var studio by remember { mutableStateOf(false) }
        com.ninedroid.app.ui.components.GhostButton("Atur ekspresi per keadaan…", icon = com.ninedroid.app.ui.theme.NineIcons.Sliders, onClick = { studio = true })
        if (studio) MascotStudioDialog(onDismiss = { studio = false })
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 18.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MascotMood.entries.filter { it != MascotMood.WINK && it != MascotMood.LISTENING }.forEach { m ->
                val on = m == preview
                Text(
                    m.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (on) NineColors.InverseText else NineColors.SecondaryText,
                    modifier = Modifier
                        .background(if (on) NineColors.InverseGround else NineColors.Surface, Radius.Pill)
                        .clickable { preview = m }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
    Divider(inset = 18.dp)
    Column(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Posisi maskot di chat", style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("corner" to "Pojok bawah", "top" to "Di samping nama agent", "hide_typing" to "Sembunyi saat mengetik").forEach { (k, label) ->
                val on = s.mascotPosition == k
                Text(label, style = MaterialTheme.typography.labelLarge, color = if (on) NineColors.InverseText else NineColors.SecondaryText,
                    modifier = Modifier.background(if (on) NineColors.PrimaryText else NineColors.Elevated, Radius.Pill)
                        .clickable { repo.update { it.copy(mascotPosition = k) } }.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
    }
    Divider(inset = 18.dp)
    SwitchRow(
        "Maskot 3D",
        "Robot 9droid 3D yang berekspresi sesuai kerja agent (berpikir, bekerja, bertanya, berhasil, sedih…). Mati = versi 2D ringan.",
        s.mascot3d, { v -> repo.update { it.copy(mascot3d = v) } }, horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    SwitchRow(
        "Ikuti kemiringan HP",
        "Kepala maskot mengikuti kemiringan HP; goyangkan HP untuk membuatnya pusing.",
        s.mascotGyro, { v -> repo.update { it.copy(mascotGyro = v) } }, horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    SwitchRow(
        "Maskot di chat",
        "Robot kecil di pojok chat yang bereaksi: berpikir, bekerja, bertanya, selesai, gagal.",
        s.mascotInChat, { v -> repo.update { it.copy(mascotInChat = v) } }, horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    SwitchRow(
        "Intro saat membuka aplikasi",
        "Maskot menyapa sebentar saat aplikasi dibuka — maksimal sekali sehari.",
        s.mascotIntro, { v -> repo.update { it.copy(mascotIntro = v) } }, horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    SwitchRow(
        "Kurangi animasi",
        "Maskot diam (tanpa memantul & melompat) dan intro pembuka dilewati.",
        s.reduceMotion, { v -> repo.update { it.copy(reduceMotion = v) } }, horizontalPadding = 18.dp
    )
}
