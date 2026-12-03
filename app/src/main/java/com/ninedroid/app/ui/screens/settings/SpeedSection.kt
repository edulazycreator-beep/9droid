package com.ninedroid.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.domain.runner.bool
import com.ninedroid.app.domain.runner.long
import com.ninedroid.app.domain.runner.objs
import com.ninedroid.app.domain.runner.rpc
import com.ninedroid.app.domain.runner.str
import com.ninedroid.app.ui.components.Divider
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.SwitchRow
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Kecepatan: utamakan penyedia tercepat, jalur cepat, dan uji kecepatan HP → VPS → penyedia model. */
@Composable
fun SpeedRows() {
    val c = (LocalContext.current.applicationContext as NineDroidApplication).container
    val s by c.settingsRepository.settings.collectAsState()
    val scope = rememberCoroutineScope()
    var testing by remember { mutableStateOf(false) }
    var lines by remember { mutableStateOf<List<String>>(emptyList()) }

    SwitchRow(
        "Utamakan yang tercepat",
        "Pilih API key/penyedia yang paling cepat memberi kata pertama (diukur otomatis tiap jawaban). Cadangan tetap jalan.",
        s.preferFast, { v -> c.settingsRepository.update { it.copy(preferFast = v) } }, horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    SwitchRow(
        "Jalur cepat untuk pertanyaan ringan",
        "Sapaan & pertanyaan pengetahuan singkat (\"apa itu…\", \"kenapa…\") dijawab langsung tanpa tool — jauh lebih cepat.",
        s.fastPath, { v -> c.settingsRepository.update { it.copy(fastPath = v) } }, horizontalPadding = 18.dp
    )
    Divider(inset = 18.dp)
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Uji kecepatan", style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
        Text(
            "Mengukur jarak HP → VPS dan, untuk tiap penyedia model agent default: lama membuka koneksi & waktu sampai kata pertama.",
            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
        )
        SecondaryButton("Ukur sekarang", icon = NineIcons.Bolt, loading = testing, enabled = !testing, onClick = {
            testing = true
            lines = emptyList()
            scope.launch {
                lines = withContext(Dispatchers.IO) { runCatching { measure(c) }.getOrElse { listOf("Gagal mengukur: ${it.message}") } }
                testing = false
            }
        })
        lines.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText) }
    }
}

private suspend fun measure(c: com.ninedroid.app.di.AppContainer): List<String> {
    val out = mutableListOf<String>()
    val agent = c.agentRepository.getDefault()
    val eps = c.vpsTasks.endpoints(agent?.routerGroupId, max = 4)
    if (eps.isEmpty()) return listOf("Belum ada API key aktif.")
    if (c.runnerApi.isConnected()) {
        val t0 = System.currentTimeMillis()
        c.runnerApi.rpc("GET", "/api/speed")
        out += "HP → VPS: ${System.currentTimeMillis() - t0} ms"
        val res = c.runnerApi.rpc("POST", "/api/speed/test", mapOf("endpoints" to eps)).objs("results")
        res.forEach { r ->
            val name = r.str("model") ?: "?"
            out += if (r.bool("ok")) "VPS → $name: koneksi ${r.long("connect_ms")} ms · kata pertama ${r.long("ttft_ms")} ms"
            else "VPS → $name: gagal (${r.str("error")?.take(80)})"
        }
        if (res.isEmpty()) out += "Runner belum mendukung uji kecepatan — jalankan 9runner update."
    } else {
        out += "VPS tidak terhubung — mengukur dari HP saja."
        eps.forEach { ep ->
            val url = ep["base_url"] as? String ?: return@forEach
            val t0 = System.currentTimeMillis()
            val ok = runCatching {
                c.okHttpClient.newCall(okhttp3.Request.Builder().url(url).head().build()).execute().close()
            }.isSuccess
            out += "HP → ${ep["model"]}: " + if (ok) "${System.currentTimeMillis() - t0} ms (koneksi)" else "tidak terjangkau"
        }
    }
    return out
}
