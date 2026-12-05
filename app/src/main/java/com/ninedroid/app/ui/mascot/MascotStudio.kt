package com.ninedroid.app.ui.mascot

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Ekspresi pilihan pengguna untuk tiap keadaan agent (disimpan di pengaturan sebagai JSON keadaan → ekspresi). */
object MascotMoods {
    val situations = listOf(
        MascotMood.HAPPY to "Siap / diam",
        MascotMood.THINKING to "Berpikir",
        MascotMood.WORKING to "Bekerja",
        MascotMood.ASKING to "Bertanya",
        MascotMood.SUCCESS to "Selesai",
        MascotMood.SAD to "Gagal",
        MascotMood.ANGRY to "Kunci API bermasalah",
        MascotMood.SLEEP to "Offline",
        MascotMood.DIZZY to "Putaran macet",
        MascotMood.LISTENING to "Mendengarkan",
    )

    fun parse(json: String): Map<MascotMood, MascotMood> = runCatching {
        Json.parseToJsonElement(json).jsonObject.mapNotNull { (k, v) ->
            val from = MascotMood.entries.firstOrNull { it.name == k } ?: return@mapNotNull null
            val to = MascotMood.entries.firstOrNull { it.name == v.jsonPrimitive.contentOrNull } ?: return@mapNotNull null
            from to to
        }.toMap()
    }.getOrDefault(emptyMap())

    fun encode(map: Map<MascotMood, MascotMood>): String =
        JsonObject(map.filter { it.key != it.value }.entries.associate { it.key.name to JsonPrimitive(it.value.name) }).toString()

    fun remap(mood: MascotMood, json: String): MascotMood = if (json.isBlank()) mood else parse(json)[mood] ?: mood
}

/** Studio ekspresi: pilih ekspresi untuk tiap keadaan, lihat langsung di maskot, simpan. */
@Composable
fun MascotStudioDialog(onDismiss: () -> Unit) {
    val repo = (LocalContext.current.applicationContext as NineDroidApplication).container.settingsRepository
    val settings by repo.settings.collectAsState()
    val map = remember { mutableStateMapOf<MascotMood, MascotMood>().apply { putAll(MascotMoods.parse(settings.mascotMoods)) } }
    var situation by remember { mutableStateOf(MascotMood.WORKING) }
    val shown = map[situation] ?: situation
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(NineColors.PageGround).statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(NineIcons.Close, "Tutup", tint = NineColors.PrimaryText) }
                Column(Modifier.weight(1f)) {
                    Text("Ekspresi maskot", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
                    Text("Playground · pilih wajah robot untuk tiap keadaan", style = MaterialTheme.typography.labelSmall, color = NineColors.TertiaryText)
                }
                GhostButton("Bawaan", onClick = { map.clear() })
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                    Mascot(shown, size = 190.dp, raw = true)
                }
                Text(
                    "Saat \"${MascotMoods.situations.first { it.first == situation }.second.lowercase()}\": ${shown.label}" +
                        if (map[situation] == null) " (bawaan)" else "",
                    style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()
                )
                Text("Ketuk, tekan lama, atau geser maskot untuk mencoba reaksinya.", style = MaterialTheme.typography.labelSmall,
                    color = NineColors.FaintText, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 2.dp))
                Spacer(Modifier.height(16.dp))
                Text("Keadaan agent", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MascotMoods.situations.forEach { (m, label) -> Pill(label + if (map[m] != null) " •" else "", m == situation) { situation = m } }
                }
                Text("Ekspresi", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText, modifier = Modifier.padding(top = 6.dp))
                MascotMood.entries.chunked(3).forEach { row ->
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { m ->
                            Box(Modifier.weight(1f)) {
                                Pill(m.label, m == shown, Modifier.fillMaxWidth()) { if (m == situation) map.remove(situation) else map[situation] = m }
                            }
                        }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryButton("Simpan", onClick = { repo.update { it.copy(mascotMoods = MascotMoods.encode(map)) }; onDismiss() }, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Pill(text: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(
        text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center,
        color = if (on) NineColors.InverseText else NineColors.SecondaryText,
        modifier = modifier.background(if (on) NineColors.PrimaryText else NineColors.Elevated, Radius.Pill).pressable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp)
    )
}
