package com.ninedroid.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.data.repository.AppSettings
import com.ninedroid.app.ui.components.ChoiceRow
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons

/**
 * "Atur otomatis": tiga pertanyaan yang mengisi belasan pengaturan sekaligus
 * (batas biaya, lanjut otomatis, tugas bersamaan, batas hasil tool, gaya, mode VPS, bahasa).
 */
object AutoSetup {
    val PRIORITIES = listOf(
        "hemat" to ("Hemat" to "Jawaban ringkas, batas biaya kecil, sedikit tugas bersamaan"),
        "seimbang" to ("Seimbang (disarankan)" to "Cepat dan cukup teliti untuk sehari-hari"),
        "kualitas" to ("Kualitas" to "Lebih teliti: tanya dulu & rencana dulu untuk tugas besar, tanpa batas biaya")
    )
    val LANGUAGES = listOf(
        "auto" to ("Ikuti bahasaku" to "Jawab dengan bahasa yang kamu pakai"),
        "id" to ("Bahasa Indonesia" to "Selalu bahasa Indonesia"),
        "ms" to ("Bahasa Melayu" to "Selalu bahasa Melayu"),
        "en" to ("English" to "Always English")
    )

    fun apply(s: AppSettings, priority: String, useVps: Boolean, lang: String): AppSettings {
        val base = s.copy(vpsMode = useVps, replyLanguage = lang, setupPriority = priority)
        return when (priority) {
            "hemat" -> base.copy(
                budgetPerReplyUsd = 0.25f, autoContinueRounds = 0, maxParallelRuns = 2, toolOutputK = 16,
                responseStyle = "ringkas", clarifyFirst = false, planFirst = false, workMode = "direct", unlimitedSteps = true
            )
            "kualitas" -> base.copy(
                budgetPerReplyUsd = 0f, autoContinueRounds = 2, maxParallelRuns = 4, toolOutputK = 64,
                responseStyle = "default", clarifyFirst = true, planFirst = true, workMode = "thorough", approvalMode = "ask"
            )
            else -> base.copy(
                budgetPerReplyUsd = 1f, autoContinueRounds = 1, maxParallelRuns = 3, toolOutputK = 32,
                responseStyle = "default", clarifyFirst = false, planFirst = false, workMode = "direct", unlimitedSteps = true
            )
        }
    }
}

/** Isi pertanyaan "Atur otomatis" — dipakai di onboarding dan di Pengaturan. */
@Composable
fun AutoSetupContent(onApplied: () -> Unit, buttonLabel: String = "Terapkan") {
    val c = (LocalContext.current.applicationContext as NineDroidApplication).container
    val settings by c.settingsRepository.settings.collectAsState()
    var priority by remember { mutableStateOf(settings.setupPriority.ifBlank { "seimbang" }) }
    var useVps by remember { mutableStateOf(settings.vpsMode) }
    var lang by remember { mutableStateOf(settings.replyLanguage) }
    var runnerOk by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { runnerOk = runCatching { c.runnerApi.conn() != null }.getOrDefault(false) }

    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Question("1. Prioritasmu?") {
            AutoSetup.PRIORITIES.forEach { (k, v) -> ChoiceRow(v.first, priority == k, { priority = k }, subtitle = v.second) }
        }
        Question("2. Di mana agent bekerja?") {
            ChoiceRow("Di HP", !useVps, { useVps = false }, subtitle = "Tanpa server tambahan")
            ChoiceRow(
                "Di VPS bila tersambung", useVps, { useVps = true },
                subtitle = if (runnerOk == false) "VPS belum tersambung — sambungkan nanti di Pengaturan → Koneksi" else "Lebih cepat untuk build & tugas berat, tetap jalan saat HP ditutup"
            )
        }
        Question("3. Bahasa jawaban?") {
            AutoSetup.LANGUAGES.forEach { (k, v) -> ChoiceRow(v.first, lang == k, { lang = k }, subtitle = v.second) }
        }
        PrimaryButton(buttonLabel, icon = NineIcons.Check, modifier = Modifier.fillMaxWidth(), onClick = {
            c.settingsRepository.update { AutoSetup.apply(it, priority, useVps, lang) }
            onApplied()
        })
        Text(
            "Semua tetap bisa diubah satu per satu di Pengaturan.",
            style = MaterialTheme.typography.bodySmall, color = NineColors.FaintText
        )
    }
}

@Composable
private fun Question(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
        content()
    }
}

@Composable
fun AutoSetupSheet(onDismiss: () -> Unit) {
    Sheet(title = "Atur otomatis", subtitle = "Jawab 3 pertanyaan, pengaturan lainnya menyesuaikan.", onDismiss = onDismiss) {
        AutoSetupContent(onApplied = onDismiss)
    }
}
