package com.ninedroid.app.ui.screens.settings

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.ui.components.ChoiceRow
import com.ninedroid.app.ui.components.Divider
import com.ninedroid.app.ui.components.IconBadge
import com.ninedroid.app.ui.components.ListRow
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.StepperRow
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons

/** Pengaturan "otak" agent: lanjut otomatis & model ringan untuk pekerjaan latar. */
@Composable
fun AgentBrainRows(part: String = "all") {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val settings by container.settingsRepository.settings.collectAsState()
    val groups by container.providerRepository.groups.collectAsState(initial = emptyList())
    var pick by remember { mutableStateOf(false) }

    // "model": model murah + batas biaya (halaman Model). "behavior": cara kerja agent (Perilaku → Lanjutan).
    // "guest": mode tamu (Fitur tambahan). AI offline kini di Fitur tambahan.
    if (part == "all") {
        OfflineRows()
        Divider(inset = 18.dp)
    }
    if (part == "all" || part == "guest") {
    var guestDialog by remember { mutableStateOf(false) }
    if (guestDialog) GuestPinDialog(enable = true, onDismiss = { guestDialog = false })
    com.ninedroid.app.ui.components.ListRow(
        title = "Mode tamu / anak",
        subtitle = "Kunci 9droid ke Chat saja dengan tool aman & biaya kecil — untuk dipinjamkan. Keluar dengan PIN.",
        onClick = { guestDialog = true },
        horizontalPadding = 18.dp
    )
    }
    if (part == "all" || part == "behavior") {
    if (part == "all") Divider(inset = 18.dp)
    com.ninedroid.app.ui.components.SwitchRow(
        "Tanya dulu sampai paham",
        "Sebelum mengerjakan tugas besar, agent bertanya (beberapa ronde bila perlu) lalu meminta konfirmasi ringkasannya",
        settings.clarifyFirst,
        { v -> container.settingsRepository.update { it.copy(clarifyFirst = v) } },
        horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    EvalRows()
    Divider(inset = 18.dp)
    com.ninedroid.app.ui.components.SwitchRow(
        "Rencana dulu (bawaan untuk tugas besar)",
        "Agent menulis rencana bernomor dan menunggu persetujuanmu sebelum mengubah sesuatu. Bisa diubah per chat lewat chip mode di bawah kolom ketik.",
        settings.planFirst,
        { v -> container.settingsRepository.update { it.copy(planFirst = v) } },
        horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    com.ninedroid.app.ui.components.SwitchRow(
        "Buka kanvas file otomatis",
        "Saat agent selesai membuat dokumen (Word, PDF, Excel, slide), langsung dibuka di kanvas — tanpa link website.",
        settings.autoCanvas,
        { v -> container.settingsRepository.update { it.copy(autoCanvas = v) } },
        horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    com.ninedroid.app.ui.components.SwitchRow(
        "Pilih agent otomatis",
        "Chat baru dengan Asisten dialihkan ke agent spesialis yang cocok (Android, Web, Gambar, Riset, Kode)",
        settings.autoAgent,
        { v -> container.settingsRepository.update { it.copy(autoAgent = v) } },
        horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    com.ninedroid.app.ui.components.SwitchRow(
        "Tanpa batas langkah (ala Hermes)",
        "Agent bekerja sampai tugas selesai. Pengaman: deteksi agent berputar, batas biaya, dan tombol Stop. Mode Hati-hati tetap memakai batas iterasi.",
        settings.unlimitedSteps,
        { v -> container.settingsRepository.update { it.copy(unlimitedSteps = v) } },
        horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    com.ninedroid.app.ui.components.SwitchRow(
        "Saran lanjutan",
        "2–3 tombol pesan lanjutan di bawah jawaban terakhir. Memakai satu panggilan model kecil per jawaban (grup Utilitas bila diatur).",
        settings.followUps,
        { v -> container.settingsRepository.update { it.copy(followUps = v) } },
        horizontalPadding = 18.dp
    )
    if (!settings.unlimitedSteps) {
    Divider(inset = 18.dp)
    StepperRow(
        "Lanjut otomatis",
        "Saat batas langkah tercapai, agent meneruskan sendiri sebanyak ini sebelum bertanya ke kamu",
        settings.autoContinueRounds.toFloat(),
        { v -> container.settingsRepository.update { it.copy(autoContinueRounds = v.toInt().coerceIn(0, 5)) } },
        0f..5f, 1f,
        format = { if (it.toInt() == 0) "Mati" else "${it.toInt()}×" },
        horizontalPadding = 18.dp
    )
    }
    }
    if (part == "all" || part == "model") {
    if (part == "all") Divider(inset = 18.dp)
    StepperRow(
        "Batas biaya per jawaban",
        "Bila biaya satu jawaban melewati batas ini, agent berhenti & minta izin untuk lanjut (HP & VPS)",
        settings.budgetPerReplyUsd,
        { v -> container.settingsRepository.update { it.copy(budgetPerReplyUsd = (Math.round(v * 100) / 100f).coerceIn(0f, 10f)) } },
        0f..5f, 0.25f,
        format = { if (it <= 0f) "Tanpa batas" else "$" + "%.2f".format(it) },
        horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    val current = groups.firstOrNull { it.id == settings.utilityGroupId }
    ListRow(
        title = "Model ringan",
        subtitle = (current?.name ?: "Sama dengan agent") +
            " · dipakai untuk meringkas riwayat & progres kerja, supaya model utama fokus berpikir dan lebih hemat",
        subtitleMaxLines = 3,
        leading = { IconBadge(NineIcons.Bolt) },
        trailing = { Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp)) },
        horizontalPadding = 18.dp,
        onClick = { pick = true }
    )
    if (pick) {
        Sheet(
            title = "Model ringan",
            subtitle = "Pilih grup router berisi model murah & cepat (mis. GPT-4.1 mini, Gemini Flash, Haiku). Bila gagal, otomatis kembali ke model agent.",
            onDismiss = { pick = false }
        ) {
            ChoiceRow(
                title = "Sama dengan agent",
                subtitle = "Tidak memakai model terpisah",
                selected = settings.utilityGroupId == null,
                onClick = {
                    container.settingsRepository.update { it.copy(utilityGroupId = null) }
                    pick = false
                }
            )
            groups.forEach { g ->
                ChoiceRow(
                    title = g.name,
                    subtitle = g.strategy.displayName,
                    selected = settings.utilityGroupId == g.id,
                    onClick = {
                        container.settingsRepository.update { it.copy(utilityGroupId = g.id) }
                        pick = false
                    }
                )
            }
        }
    }
    }
}
