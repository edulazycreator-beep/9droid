package com.ninedroid.app.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.domain.skills.SkillImporter
import com.ninedroid.app.ui.components.ListRow
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.SwitchRow
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.launch

/** Impor skill dari GitHub: tempel link → pilih skill yang ditemukan → pasang. */
@Composable
fun SkillImportSheet(onDismiss: () -> Unit, initialUrl: String = "") {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(initialUrl) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var found by remember { mutableStateOf<List<SkillImporter.Found>>(emptyList()) }
    var picked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var copyFiles by remember { mutableStateOf(true) }
    var vpsOn by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<SkillImporter.Result?>(null) }
    LaunchedEffect(Unit) { vpsOn = runCatching { container.runnerApi.isConnected() }.getOrDefault(false) }

    fun scan() {
        if (url.isBlank() || busy) return
        busy = true; error = null; found = emptyList(); done = null
        scope.launch {
            runCatching { container.skillImporter.scan(url) }
                .onSuccess { list -> found = list; picked = if (list.size <= 12) list.map { it.name }.toSet() else emptySet() }
                .onFailure { error = it.message ?: "Gagal membaca GitHub" }
            busy = false
        }
    }

    Sheet(
        title = "Impor skill dari GitHub",
        subtitle = "Tempel link repo atau folder skill (berisi SKILL.md). Satu repo bisa berisi banyak skill.",
        onDismiss = onDismiss,
        footer = {
            when {
                done != null -> PrimaryButton("Selesai", icon = NineIcons.Check, modifier = Modifier.fillMaxWidth(), onClick = onDismiss)
                found.isNotEmpty() -> PrimaryButton(
                    "Pasang ${picked.size} skill", icon = NineIcons.Download, modifier = Modifier.fillMaxWidth(),
                    enabled = picked.isNotEmpty() && !busy, loading = busy, onClick = {
                        busy = true; error = null
                        scope.launch {
                            runCatching { container.skillImporter.install(found.filter { it.name in picked }, copyFiles && vpsOn) }
                                .onSuccess { done = it }
                                .onFailure { error = it.message ?: "Gagal memasang" }
                            busy = false
                        }
                    })
                else -> PrimaryButton("Cari skill", icon = NineIcons.Search, modifier = Modifier.fillMaxWidth(),
                    enabled = url.isNotBlank() && !busy, loading = busy, onClick = { scan() })
            }
        }
    ) {
        val r = done
        if (r != null) {
            Note("✅ ${r.installed.size} skill terpasang: " + r.installed.joinToString(" ") { "/$it" } +
                "\nPanggil dengan /nama di chat, atau biarkan agent memuatnya sendiri saat tugasnya cocok.")
            if (r.vpsPath.isNotEmpty()) Note("📁 File pendukung disalin ke VPS: " + r.vpsPath.values.joinToString(", "))
            r.notes.forEach { Note("⚠️ $it") }
            return@Sheet
        }
        SoftTextField(
            value = url, onValueChange = { url = it; found = emptyList(); error = null },
            label = "Link GitHub", placeholder = "github.com/pemilik/repo atau …/tree/main/skills/nama", monospace = true
        )
        error?.let { Note("⚠️ $it") }
        if (found.isEmpty()) {
            Note("Contoh link yang bisa dipakai:\n• github.com/pemilik/repo — semua skill di repo\n• github.com/pemilik/repo/tree/main/skills/pdf — satu skill\n• link ke file SKILL.md langsung")
            Note("🔒 Impor hanya dari sumber yang kamu percaya. Skill adalah instruksi yang akan diikuti agent, dan bisa berisi script.")
            return@Sheet
        }
        Text("${found.size} skill ditemukan · ketuk untuk memilih", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText)
        if (found.size > 1) {
            SecondaryButton(if (picked.size == found.size) "Batal pilih semua" else "Pilih semua", onClick = {
                picked = if (picked.size == found.size) emptySet() else found.map { it.name }.toSet()
            })
        }
        Column {
            found.forEach { f ->
                val on = f.name in picked
                ListRow(
                    title = "/${f.name}" + if (f.exists) " · menimpa yang ada" else "",
                    subtitle = f.description.ifBlank { f.dir.ifEmpty { f.repo } } +
                        if (f.files.isNotEmpty()) " · ${f.files.size} file pendukung" else "",
                    subtitleMaxLines = 3,
                    leading = {
                        Box(
                            Modifier.size(26.dp).background(if (on) NineColors.InverseGround else NineColors.Elevated, Radius.Field),
                            contentAlignment = androidx.compose.ui.Alignment.Center
                        ) {
                            if (on) Icon(NineIcons.Check, null, tint = NineColors.InverseText, modifier = Modifier.size(15.dp))
                        }
                    },
                    horizontalPadding = 0.dp,
                    onClick = { picked = if (on) picked - f.name else picked + f.name }
                )
            }
        }
        if (found.any { it.name in picked && it.files.isNotEmpty() }) {
            if (vpsOn) {
                SwitchRow(
                    "Salin file pendukung ke VPS",
                    "scripts/, references/, template… disimpan di /uploads/_skills/<nama>/ supaya bisa dipakai agent di VPS",
                    copyFiles, { copyFiles = it }, horizontalPadding = 0.dp
                )
            } else {
                Note("VPS tidak tersambung — file pendukung tidak disalin; agent akan mengunduhnya dari GitHub bila perlu.")
            }
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText,
        modifier = Modifier.fillMaxWidth().background(NineColors.Surface, Radius.Field).padding(12.dp)
    )
}
