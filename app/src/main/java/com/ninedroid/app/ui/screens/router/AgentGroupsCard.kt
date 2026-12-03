package com.ninedroid.app.ui.screens.router

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.domain.router.AgentGroupSetup
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.launch
import java.util.Calendar

/** Grup per peran (Berat/Umum/Ringan) + biaya per agent bulan ini. */
@Composable
fun AgentGroupsCard() {
    val c = (LocalContext.current.applicationContext as NineDroidApplication).container
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var rows by remember { mutableStateOf<List<Triple<String, String, Long>>>(emptyList()) }
    var groupOf by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var total by remember { mutableStateOf(0L) }

    LaunchedEffect(reload) {
        val since = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0)
        }.timeInMillis
        val agents = c.agentRepository.getAll().associateBy { it.id }
        val groups = c.providerRepository.getGroups().associate { it.id to it.name }
        groupOf = agents.values.associate { "${it.emoji} ${it.name}" to (it.routerGroupId?.let { g -> groups[g] } ?: "Semua key") }
        val costs = runCatching { c.chatRepository.costByAgent(since) }.getOrDefault(emptyList())
        total = costs.sumOf { it.micros }
        rows = costs.sortedByDescending { it.micros }.map { r ->
            val a = r.agentId?.let { agents[it] }
            Triple((a?.let { "${it.emoji} ${it.name}" } ?: "Agent dihapus"), "${r.replies} balasan · ${r.tokens / 1000}k token", r.micros)
        }
    }

    Column(
        Modifier
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .fillMaxWidth()
            .background(NineColors.Surface, Radius.Panel)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Grup per peran agent", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
        Text(
            "Berat (model terkuat) untuk Android, Web & Kode · Umum untuk Asisten, Peneliti, Gambar, Play Store · Ringan (murah) untuk " +
                "Pencari Web, QA, judul & ringkasan. Bila grup agent gagal, otomatis pinjam grup Umum.",
            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
        )
        SecondaryButton(if (busy) "Mengatur…" else "Atur 3 grup otomatis", icon = NineIcons.Sliders, loading = busy, onClick = {
            if (busy) return@SecondaryButton
            busy = true
            scope.launch {
                msg = runCatching {
                    AgentGroupSetup(c.providerRepository, c.agentRepository, c.builtinAgents, c.settingsRepository).run()
                }.fold(
                    { r -> "Selesai: Berat ${r.heavy} key · Umum ${r.general} key · Ringan ${r.light} key · ${r.agents} agent diatur. " +
                        "Bisa diubah per agent di editor agent." },
                    { "Gagal: ${it.message}" }
                )
                busy = false
                reload++
            }
        })
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText) }

        Text(
            "Biaya per agent bulan ini · total $" + "%.2f".format(total / 1e6),
            style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText, modifier = Modifier.padding(top = 10.dp)
        )
        if (rows.isEmpty()) Text("Belum ada pemakaian bulan ini.", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
        rows.forEach { (name, detail, micros) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(detail, style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
                }
                Text("$" + "%.3f".format(micros / 1e6), style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText)
            }
        }
        if (groupOf.isNotEmpty()) {
            Text("Grup tiap agent", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText, modifier = Modifier.padding(top = 10.dp))
            Text(
                groupOf.entries.joinToString("\n") { (name, g) -> "• $name → $g" },
                style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText
            )
        }
    }
}
