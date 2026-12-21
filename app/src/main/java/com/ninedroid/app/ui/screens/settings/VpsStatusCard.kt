package com.ninedroid.app.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.domain.runner.bool
import com.ninedroid.app.domain.runner.long
import com.ninedroid.app.domain.runner.rpc
import com.ninedroid.app.domain.runner.str
import com.ninedroid.app.ui.components.GhostButton
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import com.ninedroid.app.ui.theme.Radius
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** Versi runner minimal yang dibutuhkan APK ini. */
const val RUNNER_WANTED = "1.23.0"

private fun older(v: String?, want: String): Boolean {
    val a = v?.split('.')?.mapNotNull { it.toIntOrNull() } ?: return true
    val b = want.split('.').map { it.toInt() }
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x < y
    }
    return false
}

/** Kartu ringkas status VPS: versi runner (+ tombol perbarui), mesin suara, AI lokal, beban — tanpa perlu SSH. */
@Composable
fun VpsStatusCard(embedded: Boolean = false) {
    val c = (LocalContext.current.applicationContext as NineDroidApplication).container
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<JsonObject?>(null) }
    var ai by remember { mutableStateOf<JsonObject?>(null) }
    var voice by remember { mutableStateOf<JsonObject?>(null) }
    var connected by remember { mutableStateOf<Boolean?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload) {
        connected = runCatching { c.runnerApi.isConnected() }.getOrDefault(false)
        if (connected != true) return@LaunchedEffect
        info = runCatching { c.runnerApi.info() }.getOrNull()
        ai = runCatching { c.runnerApi.rpc("GET", "/api/ai") }.getOrNull()
        voice = runCatching { c.runnerApi.rpc("GET", "/api/voice") }.getOrNull()
    }
    if (connected != true) return
    val version = info?.str("version")
    val needsAction = (version != null && older(version, RUNNER_WANTED)) || (ai?.bool("installed") == false && info?.bool("lite") != true) || msg != null
    if (!needsAction) return
    Column(
        if (embedded) Modifier.fillMaxWidth()
        else Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(top = 12.dp).background(NineColors.Surface, Radius.Panel)
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text("VPS Runner " + (version?.let { "v$it" } ?: "…"), style = MaterialTheme.typography.bodyLarge,
                    color = NineColors.PrimaryText, modifier = Modifier.weight(1f))
                GhostButton("Cek lagi", icon = NineIcons.Refresh, color = NineColors.TertiaryText, onClick = { reload++ })
            }
            fun mark(ok: Boolean?, loading: Boolean = false) = when {
                loading -> "⏳"
                ok == true -> "✅"
                ok == false -> "❌"
                else -> "–"
            }
            val f = ai?.get("features") as? JsonObject
            Text(
                listOf(
                    "${mark(voice?.bool("stt_loaded"), voice?.bool("stt_loading") == true)} Whisper",
                    "${mark(voice?.bool("tts"))} Suara",
                    "${mark(ai?.bool("installed"))} AI lokal",
                    "${mark(ai?.bool("ocr"))} OCR",
                    "${mark(f?.bool("txt2img"))} Gambar gratis",
                ).joinToString("   "),
                style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText
            )
            info?.let { i ->
                val mem = i["mem"] as? JsonObject
                val total = mem?.long("total") ?: 0L
                val avail = mem?.long("available") ?: 0L
                val cores = i.long("cores")
                if (total > 0) Text("$cores core · RAM terpakai ${((total - avail) * 100 / total)}% dari ${total / 1_073_741_824} GB",
                    style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
            }
            if (version != null && older(version, RUNNER_WANTED)) {
                Text("Runner lebih lama dari yang dibutuhkan aplikasi ini (v$RUNNER_WANTED) — sebagian fitur belum aktif.",
                    style = MaterialTheme.typography.bodySmall, color = NineColors.StatusError)
                SecondaryButton("Perbarui runner sekarang", icon = NineIcons.Download, onClick = {
                    msg = "Memperbarui… (±2–10 menit, runner akan menyala ulang)"
                    scope.launch {
                        runCatching { c.runnerApi.action("update") }.onFailure { msg = "Gagal memulai update: ${it.message}" }
                        delay(90_000)
                        reload++
                    }
                })
            }
            msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText) }
        }
    }
}

/** Uji kualitas agent: 6 tugas contoh dijalankan di VPS dengan model & agent default, lalu dinilai otomatis. */
@Composable
fun EvalRows() {
    val c = (LocalContext.current.applicationContext as NineDroidApplication).container
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<JsonObject?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(tick) {
        state = runCatching { if (c.runnerApi.isConnected()) c.runnerApi.rpc("GET", "/api/eval") else null }.getOrNull()
        if (state?.str("status") == "running") { delay(5_000); tick++ }
    }
    Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Uji kualitas agent", style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
        Text("6 tugas contoh (hitung, buat file, website, perbaiki bug, data JSON, tanya dulu) dijalankan di VPS dengan agent & model " +
            "default, lalu dinilai otomatis. Pakai setelah mengganti model/prompt untuk memastikan kualitas tidak turun. Memakai token model.",
            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
        val running = state?.str("status") == "running"
        SecondaryButton(if (running) "Sedang menguji…" else "Mulai uji", icon = NineIcons.Bolt, loading = running, enabled = !running, onClick = {
            msg = null
            scope.launch {
                msg = runCatching {
                    val agent = c.agentRepository.getDefault() ?: error("Belum ada agent default")
                    val eps = c.vpsTasks.endpoints(agent.routerGroupId, max = 3)
                    if (eps.isEmpty()) error("Belum ada API key aktif")
                    c.runnerApi.rpc("POST", "/api/eval", mapOf(
                        "endpoints" to eps,
                        "agent" to mapOf("name" to agent.name, "system" to c.agentOrchestrator.remoteSystemPrompt(agent, null, null, false),
                            "max_iterations" to 15, "temperature" to agent.temperature)
                    ))
                    tick++
                    null
                }.getOrElse { "Gagal memulai: ${it.message}" }
            }
        })
        state?.let { s ->
            val results = (s["results"] as? kotlinx.serialization.json.JsonArray).orEmpty().mapNotNull { it as? JsonObject }
            if (results.isNotEmpty()) {
                if (s.str("status") == "done") Text("Skor: ${s.long("score")}/${s.long("total")}", style = MaterialTheme.typography.titleSmall,
                    color = NineColors.PrimaryText)
                results.forEach { r ->
                    Text((if (r.bool("ok")) "✅ " else "❌ ") + "${r.str("id")} · ${r.long("seconds")} dtk" +
                        (r.str("detail")?.takeIf { !r.bool("ok") }?.let { " — ${it.take(120)}" } ?: ""),
                        style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText)
                }
            }
        }
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.StatusError) }
    }
}
