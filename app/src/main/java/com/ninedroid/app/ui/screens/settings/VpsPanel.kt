package com.ninedroid.app.ui.screens.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.domain.runner.long
import com.ninedroid.app.domain.runner.num
import com.ninedroid.app.domain.runner.obj
import com.ninedroid.app.domain.runner.objs
import com.ninedroid.app.domain.runner.bool
import com.ninedroid.app.domain.runner.str
import com.ninedroid.app.domain.runner.arr
import com.ninedroid.app.ui.components.CodeBlock
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.IconCircleButton
import com.ninedroid.app.ui.components.MarkdownText
import com.ninedroid.app.ui.components.PillSegmented
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.ui.theme.CodeStyle
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class VpsTab(val label: String) { STATUS("Status"), FILES("File"), TERMINAL("Shell"), DATABASE("DB"), SCHEDULE("Jadwal"), TASKS("Tugas") }

/** Panel VPS: status, file, terminal, jadwal, dan tugas latar di VPS Runner. */
@Composable
fun VpsPanel(onDismiss: () -> Unit, onSettings: () -> Unit = {}) {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    var tab by remember { mutableStateOf(VpsTab.STATUS) }
    LaunchedEffect(Unit) {
        // Kirim model agent default ke VPS (untuk jadwal agent & tugas latar).
        runCatching { container.vpsTasks.pushDefaultConfig() }
    }
    Sheet(title = "Panel VPS", subtitle = "Komputer Linux pribadi agent di VPS-mu", onDismiss = onDismiss) {
        PillSegmented(VpsTab.entries, tab, { tab = it }, { it.label })
        if (tab == VpsTab.STATUS) {
            GhostButton("Koneksi & kode sambung", onClick = onSettings, icon = NineIcons.Key, color = NineColors.TertiaryText)
        }
        when (tab) {
            VpsTab.STATUS -> StatusTab()
            VpsTab.FILES -> FilesTab()
            VpsTab.TERMINAL -> TerminalTab()
            VpsTab.DATABASE -> DatabaseTab()
            VpsTab.SCHEDULE -> ScheduleTab()
            VpsTab.TASKS -> TasksTab()
        }
    }
}

// ---------------------------------------------------------------------------

@Composable
private fun ErrorText(msg: String?) {
    if (msg != null) Text(msg, style = MaterialTheme.typography.bodySmall, color = NineColors.StatusError)
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(NineColors.Surface, Radius.Panel)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) { content() }
}

@Composable
private fun Label(text: String) = Text(text, style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText)

@Composable
private fun Body(text: String, color: Color = NineColors.PrimaryText, maxLines: Int = Int.MAX_VALUE) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = color, maxLines = maxLines, overflow = TextOverflow.Ellipsis)

private fun bytes(n: Long): String = when {
    n >= 1L shl 30 -> "%.1f GB".format(n / (1L shl 30).toDouble())
    n >= 1L shl 20 -> "%.1f MB".format(n / (1L shl 20).toDouble())
    n >= 1024 -> "${n / 1024} KB"
    else -> "$n B"
}

private fun ago(sec: Double): String {
    if (sec <= 0) return ""
    return SimpleDateFormat("dd MMM HH:mm", Locale("id", "ID")).format(Date((sec * 1000).toLong()))
}

@Composable
private fun Bar(fraction: Float) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(6.dp)
            .background(NineColors.Elevated, Radius.Pill)
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.coerceIn(0.02f, 1f))
                .height(6.dp)
                .background(if (fraction > 0.85f) NineColors.StatusError else NineColors.SecondaryText, Radius.Pill)
        )
    }
}

// ---------------------------------------------------------------------------
// Status
// ---------------------------------------------------------------------------

@Composable
private fun StatusTab() {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val api = container.runnerApi
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var info by remember { mutableStateOf<JsonObject?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(refresh) {
        while (true) {
            try {
                info = api.info()
                error = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message
            }
            delay(5_000)
        }
    }
    ErrorText(error)
    val i = info
    if (i == null) {
        if (error == null) CircularProgressIndicator(Modifier.size(20.dp), color = NineColors.SecondaryText, strokeWidth = 2.dp)
        return
    }
    Card {
        Label("Runner v${i.str("version")} · ${i.str("tz")}")
        Body(i.str("public_url").orEmpty(), NineColors.SecondaryText, 1)
        val cpu = i.obj("cpu")
        val load = cpu?.arr("load")?.firstOrNull()?.let { (it as? JsonPrimitive)?.contentOrNull?.toDoubleOrNull() } ?: 0.0
        val cores = cpu?.num("cores")?.toInt() ?: 1
        Label("CPU · $cores core · beban ${"%.2f".format(load)}")
        Bar((load / cores).toFloat())
        val mem = i.obj("mem")
        val total = mem?.long("total") ?: 0
        val avail = mem?.long("available") ?: 0
        Label("RAM · terpakai ${bytes(total - avail)} dari ${bytes(total)}")
        Bar(if (total > 0) (total - avail).toFloat() / total else 0f)
        val disk = i.obj("disk")
        val dt = disk?.long("total") ?: 0
        val df = disk?.long("free") ?: 0
        Label("Disk · kosong ${bytes(df)} dari ${bytes(dt)}")
        Bar(if (dt > 0) (dt - df).toFloat() / dt else 0f)
        Label("${i.num("containers_running").toInt()} container berjalan · model agent VPS ${if (i.bool("agent_ready")) "siap" else "belum dikirim"}")
        if (i.bool("lite")) Label("Mode ringan · build APK lewat GitHub Actions, tanpa browser & AI lokal, tugas bergiliran (ganti: 9runner penuh)")
    }
    val jobs = i.objs("jobs")
    if (jobs.isNotEmpty()) {
        Card {
            Label("Job")
            jobs.take(10).forEach { j ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Body(j.str("label").orEmpty(), maxLines = 1)
                        Text(
                            "${j.str("workspace")} · ${if (j.bool("running")) "berjalan ${j.num("elapsed").toInt()} dtk" else "selesai (exit ${j.str("exit_code")})"}",
                            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
                        )
                    }
                    if (j.bool("running")) {
                        IconCircleButton(NineIcons.Stop, "Hentikan", {
                            scope.launch { runCatching { api.stopJob(j.str("id").orEmpty()) } }
                        }, size = 34.dp, iconSize = 14.dp, tint = NineColors.StatusError)
                    }
                }
            }
        }
    }
    val services = i.objs("services")
    val dbs = i.objs("databases")
    val previews = i.objs("previews")
    if (services.isNotEmpty() || dbs.isNotEmpty() || previews.isNotEmpty()) {
        Card {
            if (services.isNotEmpty()) Label("Layanan (backend)")
            services.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Body(s.str("name").orEmpty())
                        Text("${s.str("status")} · ${s.str("command")}", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    GhostButton("Buka", onClick = { runCatching { uri.openUri(s.str("url").orEmpty()) } }, icon = NineIcons.Share)
                }
            }
            if (dbs.isNotEmpty()) Label("Database: " + dbs.joinToString { "${it.str("name")} (${it.str("status")})" })
            if (previews.isNotEmpty()) {
                Label("Preview website")
                previews.forEach { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Body(p.str("name").orEmpty(), maxLines = 1)
                        Spacer(Modifier.weight(1f))
                        GhostButton("Buka", onClick = { runCatching { uri.openUri(p.str("url").orEmpty()) } }, icon = NineIcons.Share)
                    }
                }
            }
        }
    }
    Card {
        Label("Perawatan")
        i.obj("backup")?.let { b ->
            val last = b.num("last")
            Body(
                when {
                    b.str("error") != null -> "Backup terakhir gagal: ${b.str("error")}"
                    last > 0 -> "Backup harian otomatis · terakhir ${ago(last)} · ${b.long("size") / 1_048_576} MB · ${b.str("repo")}"
                    else -> "Backup harian otomatis (jam 02–04) ke repo GitHub private 9droid-vps-backup."
                },
                NineColors.TertiaryText
            )
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton("Laporan mingguan", icon = NineIcons.Pulse, onClick = {
                message = "Membuat laporan & membersihkan file lama…"
                scope.launch { message = runCatching { api.action("weekly").str("message") }.getOrElse { it.message } }
            })
            SecondaryButton("Halaman status", icon = NineIcons.Eye, onClick = {
                val u = i.str("sites_domain")?.takeIf { it.isNotBlank() }?.let { "https://status.$it" } ?: (i.str("public_url") + "/status")
                runCatching { uri.openUri(u) }
            })
            SecondaryButton("Versi web", icon = NineIcons.Share, onClick = {
                val u = i.str("sites_domain")?.takeIf { it.isNotBlank() }?.let { "https://app.$it" } ?: (i.str("public_url") + "/app")
                runCatching { uri.openUri(u) }
            })
            SecondaryButton("Backup sekarang", icon = NineIcons.Upload, onClick = {
                message = "Memulai backup…"
                scope.launch { message = runCatching { api.action("backup").str("message") }.getOrElse { it.message } }
            })
            SecondaryButton("Bebaskan RAM", icon = NineIcons.Bolt, onClick = {
                // Aman: hanya menghentikan daemon build yang menganggur, tidak menyentuh build yang berjalan.
                message = "Membebaskan RAM…"
                scope.launch { message = runCatching { api.action("free_mem").str("message") }.getOrElse { it.message } }
            })
            SecondaryButton("Restart runner", icon = NineIcons.Refresh, onClick = { confirm = "restart" })
            SecondaryButton("Bersihkan container", icon = NineIcons.Trash, onClick = { confirm = "cleanup" })
            SecondaryButton("Update runner", icon = NineIcons.Download, onClick = { confirm = "update" })
        }
        confirm?.let { act ->
            Body(
                when (act) {
                    "restart" -> "Restart server runner? Job yang sedang berjalan bisa terputus."
                    "cleanup" -> "Hapus semua container workspace? File di /work tetap aman; layanan & database tidak disentuh."
                    else -> "Update runner (image & server) di latar? Butuh ±1–10 menit, runner restart sendiri. Bila memakai trycloudflare, alamat bisa berubah."
                }, NineColors.SecondaryText
            )
            com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Ya, lanjutkan", onClick = {
                    confirm = null
                    scope.launch {
                        message = runCatching { api.action(act).str("message") }.getOrElse { it.message }
                    }
                })
                GhostButton("Batal", onClick = { confirm = null }, color = NineColors.TertiaryText)
            }
        }
        message?.let { Body(it, NineColors.SecondaryText) }
    }
}

/** Sinkron data antar-perangkat & notifikasi instan dari VPS (ntfy). */
@Composable
internal fun TelegramCard() {
    val context = LocalContext.current
    val container = (context.applicationContext as NineDroidApplication).container
    val api = container.runnerApi
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var st by remember { mutableStateOf<kotlinx.serialization.json.JsonObject?>(null) }
    var token by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        // Status diperbarui berkala selama kartu terbuka (kode sambung → tersambung).
        while (true) {
            runCatching { api.telegramStatus() }.onSuccess { st = it; loadError = null }.onFailure {
                if (it is kotlinx.coroutines.CancellationException) throw it
                if (st == null) loadError = it.message ?: "VPS tidak menjawab"
            }
            kotlinx.coroutines.delay(if (st?.bool("connected") == true && st?.bool("paired") != true) 3_000 else 15_000)
        }
    }
    val s = st
    Card {
        Label("Telegram (ala Hermes)")
        Body(
            "Chat dengan agent 9droid lewat bot Telegram pribadimu — tetap jalan walau aplikasi tertutup. " +
                "Ingatan & skill sama; percakapannya ikut masuk Riwayat saat sinkron aktif.",
            NineColors.SecondaryText
        )
        when {
            s == null && loadError?.contains("versi lama") == true ->
                Body("Runner di VPS perlu di-update dulu untuk fitur ini. Buka VPS Runner → Status → Update runner, atau jalankan di VPS:\nsudo 9runner update", NineColors.StatusError)
            s == null && loadError != null -> Body(loadError.orEmpty(), NineColors.StatusError)
            s == null -> com.ninedroid.app.ui.components.SkeletonLines()
            !s.bool("connected") -> {
                Body("1. Buka @BotFather di Telegram → /newbot → salin token bot.\n2. Tempel di sini lalu Hubungkan.", NineColors.SecondaryText)
                SoftTextField(value = token, onValueChange = { token = it.trim() }, label = "Token bot", placeholder = "123456789:AA…",
                    singleLine = true, monospace = true, isSecret = token.isNotBlank())
                com.ninedroid.app.ui.components.WrapRow {
                    PrimaryButton("Hubungkan", enabled = token.length > 20 && !busy, loading = busy, onClick = {
                        busy = true
                        scope.launch {
                            msg = runCatching { st = api.telegramSetup(mapOf("token" to token)); token = ""; null }
                                .getOrElse { "Gagal: ${it.message}" }
                            busy = false
                        }
                    })
                    GhostButton("Buka @BotFather", icon = NineIcons.ChevronRight, color = NineColors.TertiaryText,
                        onClick = { runCatching { uri.openUri("https://t.me/BotFather") } })
                }
            }
            !s.bool("paired") -> {
                val bot = s.str("bot").orEmpty()
                Body("Bot $bot siap. Buka bot itu di Telegram lalu kirim kode ini:", NineColors.SecondaryText)
                Text(s.str("pair_code").orEmpty(), style = MaterialTheme.typography.headlineMedium, color = NineColors.PrimaryText)
                Body("Hanya akun yang mengirim kode ini yang bisa memakai bot.", NineColors.TertiaryText)
                com.ninedroid.app.ui.components.WrapRow {
                    SecondaryButton("Buka $bot", icon = NineIcons.ChevronRight, onClick = {
                        runCatching { uri.openUri("https://t.me/" + bot.removePrefix("@")) }
                    })
                    GhostButton("Putuskan", icon = NineIcons.Trash, color = NineColors.TertiaryText, onClick = {
                        scope.launch { st = runCatching { api.telegramSetup(mapOf("disconnect" to true)) }.getOrNull() ?: st }
                    })
                }
            }
            else -> {
                Body("✅ Tersambung: ${s.str("bot")}" + s.str("owner_name").orEmpty().let { if (it.isBlank()) "" else " · $it" }, NineColors.PrimaryText)
                Body("Di Telegram: kirim pesan biasa · /baru percakapan baru · /stop hentikan · balas \"ya\"/\"tidak\" saat diminta izin.", NineColors.TertiaryText)
                s.str("error")?.takeIf { it.isNotBlank() }?.let { Body("Galat terakhir: $it", NineColors.StatusError) }
                if (!container.vpsSync.enabled) Body("Aktifkan sinkron otomatis agar chat Telegram muncul di Riwayat.", NineColors.TertiaryText)
                GhostButton("Putuskan Telegram", icon = NineIcons.Trash, color = NineColors.TertiaryText, onClick = {
                    scope.launch { st = runCatching { api.telegramSetup(mapOf("disconnect" to true)) }.getOrNull() ?: st }
                })
            }
        }
        msg?.let { Body(it, NineColors.StatusError) }
    }
}

@Composable
internal fun SyncCard() {
    val context = LocalContext.current
    val container = (context.applicationContext as NineDroidApplication).container
    val sync = container.vpsSync
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var syncOn by remember { mutableStateOf(sync.enabled) }
    var notifyOn by remember { mutableStateOf(sync.notifyEnabled) }
    var busy by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf<String?>(null) }
    fun run(label: String, block: suspend () -> String) {
        busy = true
        msg = label
        scope.launch {
            msg = runCatching { block() }.getOrElse { "Gagal: ${it.message}" }
            busy = false
        }
    }
    Card {
        Label("Sinkron & backup ke VPS")
        Body(
            "Riwayat chat, memori, skill, dan kanvas disalin ke VPS otomatis saat aplikasi dibuka/ditutup. " +
                "Di HP lain (atau setelah instal ulang), sambungkan runner yang sama lalu ketuk Pulihkan.",
            NineColors.SecondaryText
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(if (syncOn) "Otomatis: aktif" else "Otomatis: mati", icon = NineIcons.Refresh, onClick = {
                syncOn = !syncOn
                sync.enabled = syncOn
            })
            SecondaryButton("Sinkron sekarang", icon = NineIcons.Upload, onClick = {
                if (!busy) run("Menyinkronkan…") {
                    val r = sync.sync(full = false) ?: return@run "Sinkron otomatis mati atau VPS belum tersambung"
                    "Selesai · ${r.sent} percakapan dikirim, ${r.received} item baru diterima"
                }
            })
            SecondaryButton("Pulihkan dari VPS", icon = NineIcons.Download, onClick = {
                if (!busy) run("Memulihkan semua data…") {
                    val r = sync.sync(full = true) ?: return@run "VPS belum tersambung"
                    "Pemulihan selesai · ${r.received} item diterima"
                }
            })
        }
        if (sync.lastSync > 0) {
            Text(
                "Terakhir sinkron: " + java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                    .format(java.util.Date(sync.lastSync)),
                style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
            )
        }

        Spacer(Modifier.height(6.dp))
        Label("Notifikasi instan")
        Body(
            "VPS langsung mengirim notifikasi lewat aplikasi gratis ntfy saat agent selesai, butuh izin, atau bertanya — " +
                "tidak perlu menunggu pengecekan 15 menit. Ketuk notifikasinya untuk membuka chat terkait.",
            NineColors.SecondaryText
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SecondaryButton(if (notifyOn) "Notifikasi: aktif" else "Aktifkan", icon = NineIcons.Bell, onClick = {
                notifyOn = !notifyOn
                sync.notifyEnabled = notifyOn
                run(if (notifyOn) "Mengaktifkan…" else "Mematikan…") {
                    sync.pushNotifyConfig()
                    if (notifyOn) "Aktif. Lanjutkan: pasang ntfy, lalu ketuk Langganan." else "Notifikasi instan dimatikan"
                }
            })
            if (notifyOn) {
                SecondaryButton("1. Pasang ntfy", icon = NineIcons.Download, onClick = {
                    runCatching { uri.openUri("https://play.google.com/store/apps/details?id=io.heckel.ntfy") }
                })
                SecondaryButton("2. Langganan", icon = NineIcons.Plus, onClick = {
                    val ok = runCatching {
                        context.startActivity(
                            android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("ntfy://ntfy.sh/${sync.ntfyTopic}"))
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }.isSuccess
                    if (!ok) msg = "Aplikasi ntfy belum terpasang. Atau tambahkan topik ini manual di ntfy: ${sync.ntfyTopic}"
                })
                SecondaryButton("3. Tes", icon = NineIcons.Send, onClick = {
                    if (!busy) run("Mengirim tes…") { sync.testNotify(); "Terkirim — cek notifikasi di HP" }
                })
            }
        }
        if (notifyOn) Text("Topik: ${sync.ntfyTopic}", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
        msg?.let { Body(it, NineColors.SecondaryText) }
    }
}

// ---------------------------------------------------------------------------
// File
// ---------------------------------------------------------------------------

@Composable
private fun WorkspaceChips(selected: String, onSelect: (String) -> Unit, includeUploads: Boolean = true) {
    val api = (LocalContext.current.applicationContext as NineDroidApplication).container.runnerApi
    var list by remember { mutableStateOf(listOf<String>()) }
    LaunchedEffect(Unit) {
        list = runCatching { api.workspaces().arr("workspaces").mapNotNull { (it as? JsonPrimitive)?.contentOrNull } }.getOrDefault(emptyList())
            .filter { includeUploads || it != "_uploads" }
    }
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        (if (selected in list) list else listOf(selected) + list).forEach { w ->
            val sel = w == selected
            Box(
                Modifier
                    .background(if (sel) NineColors.InverseGround else NineColors.Surface, Radius.Pill)
                    .pressable { onSelect(w) }
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    if (w == "_uploads") "📎 Unggahan" else w,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (sel) NineColors.InverseText else NineColors.SecondaryText
                )
            }
        }
    }
}

@Composable
private fun FilesTab() {
    val context = LocalContext.current
    val api = (context.applicationContext as NineDroidApplication).container.runnerApi
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var ws by remember { mutableStateOf("_uploads") }
    var path by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var selected by remember { mutableStateOf<JsonObject?>(null) }
    LaunchedEffect(ws, path, reload) {
        busy = true
        try {
            entries = api.files(ws, path.ifBlank { "." }).objs("entries")
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = e.message
            entries = emptyList()
        } finally {
            busy = false
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { picked: Uri? ->
        if (picked == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            try {
                val name = context.contentResolver.query(picked, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "file"
                val tmp = File(context.cacheDir, "upload-$name")
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    context.contentResolver.openInputStream(picked)?.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                }
                api.upload(tmp, ws, listOf(path, name).filter { it.isNotBlank() }.joinToString("/"))
                tmp.delete()
                reload++
            } catch (e: Exception) {
                error = e.message
            } finally {
                busy = false
            }
        }
    }
    WorkspaceChips(ws, { ws = it; path = "" })
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (path.isNotBlank()) {
            IconCircleButton(NineIcons.Back, "Naik", { path = path.substringBeforeLast('/', "") }, size = 34.dp, iconSize = 15.dp)
        }
        Text(
            "/" + (if (ws == "_uploads") "uploads" else "work") + (if (path.isBlank()) "" else "/$path"),
            style = CodeStyle, color = NineColors.SecondaryText, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis
        )
        if (busy) CircularProgressIndicator(Modifier.size(16.dp), color = NineColors.SecondaryText, strokeWidth = 1.6.dp)
        IconCircleButton(NineIcons.Upload, "Unggah", { picker.launch(arrayOf("*/*")) }, size = 36.dp, iconSize = 16.dp)
    }
    ErrorText(error)
    Card {
        if (entries.isEmpty() && !busy) Body("Folder kosong", NineColors.TertiaryText)
        entries.forEach { e ->
            val isDir = e.bool("dir")
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressable {
                        if (isDir) path = listOf(path, e.str("name").orEmpty()).filter { it.isNotBlank() }.joinToString("/")
                        else selected = e
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(if (isDir) NineIcons.Folder else NineIcons.File, null, tint = NineColors.TertiaryText, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(10.dp))
                Body(e.str("name").orEmpty(), maxLines = 1)
                Spacer(Modifier.weight(1f))
                if (!isDir) Text(bytes(e.long("size")), style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
            }
        }
    }
    selected?.let { e ->
        val full = listOf(path, e.str("name").orEmpty()).filter { it.isNotBlank() }.joinToString("/")
        Card {
            Body(e.str("name").orEmpty())
            Label("${bytes(e.long("size"))} · ${ago(e.num("mtime"))}")
            com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Unduh / buka", icon = NineIcons.Download, onClick = {
                    scope.launch {
                        runCatching { api.link(ws, full).str("url") }.onSuccess { u -> u?.let { runCatching { uri.openUri(it) } } }
                            .onFailure { error = it.message }
                    }
                })
                GhostButton("Hapus", icon = NineIcons.Trash, color = NineColors.StatusError, onClick = {
                    scope.launch {
                        runCatching { api.delete(ws, full) }.onFailure { error = it.message }
                        selected = null
                        reload++
                    }
                })
                GhostButton("Tutup", onClick = { selected = null }, color = NineColors.TertiaryText)
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Terminal
// ---------------------------------------------------------------------------

private val QUICK_COMMANDS = listOf(
    "Isi folder" to "ls -la",
    "Status git" to "git status",
    "5 commit terakhir" to "git log --oneline -5",
    "Ruang disk" to "df -h /work",
    "Memori" to "free -h",
    "Proses berat" to "ps aux --sort=-%cpu | head -8",
    "Build APK" to "./gradlew assembleDebug --console=plain",
    "Versi alat" to "java -version 2>&1 | head -1; node -v; python3 -V"
)

@Composable
private fun TerminalTab() {
    val api = (LocalContext.current.applicationContext as NineDroidApplication).container.runnerApi
    val scope = rememberCoroutineScope()
    var ws by remember { mutableStateOf("default") }
    var command by remember { mutableStateOf("") }
    var output by remember { mutableStateOf("") }
    var jobId by remember { mutableStateOf<String?>(null) }
    var running by remember { mutableStateOf(false) }
    // Riwayat perintah disimpan, jadi tetap ada saat panel dibuka lagi.
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("ninedroid_vps_term", android.content.Context.MODE_PRIVATE) }
    val history = remember {
        androidx.compose.runtime.mutableStateListOf<String>().apply {
            addAll(prefs.getString("history", "").orEmpty().split('\n').filter { it.isNotBlank() })
        }
    }
    LaunchedEffect(jobId, running) {
        val id = jobId ?: return@LaunchedEffect
        while (running) {
            delay(2_000)
            runCatching { api.job(id, 20_000) }.onSuccess { j ->
                output = j.str("output").orEmpty()
                running = j.bool("running")
                if (!running) output += "\n[exit ${j.str("exit_code")}]"
            }
        }
    }
    WorkspaceChips(ws, { ws = it }, includeUploads = false)
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 160.dp, max = 380.dp)
            .background(NineColors.CodeGround, Radius.Field)
            .padding(12.dp)
    ) {
        SelectionContainer {
            Text(
                output.ifBlank { "Jalankan perintah di container workspace \"$ws\" (folder /work)." },
                style = CodeStyle, color = if (output.isBlank()) NineColors.FaintText else NineColors.SecondaryText,
                modifier = Modifier.verticalScroll(rememberScrollState(Int.MAX_VALUE))
            )
        }
    }
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SoftTextField(value = command, onValueChange = { command = it }, label = "Perintah", placeholder = "ls -la", monospace = true, modifier = Modifier.weight(1f))
        if (running) {
            IconCircleButton(NineIcons.Stop, "Hentikan", { scope.launch { jobId?.let { runCatching { api.stopJob(it) } } } }, tonal = true, tint = NineColors.StatusError)
        } else {
            IconCircleButton(NineIcons.Send, "Jalankan", {
                val cmd = command.trim()
                if (cmd.isEmpty()) return@IconCircleButton
                history.remove(cmd)
                history.add(0, cmd)
                while (history.size > 20) history.removeAt(history.lastIndex)
                prefs.edit().putString("history", history.joinToString("\n")).apply()
                command = ""
                output = "$ $cmd\n"
                scope.launch {
                    runCatching { api.exec(ws, cmd) }.onSuccess { j ->
                        output = "$ $cmd\n" + j.str("output").orEmpty()
                        jobId = j.str("id")
                        running = j.bool("running")
                        if (!running) output += "\n[exit ${j.str("exit_code")}]"
                    }.onFailure { output += "Error: ${it.message}" }
                }
            }, filled = true)
        }
    }
    Label("Perintah cepat")
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        QUICK_COMMANDS.forEach { (label, cmd) ->
            Box(
                Modifier
                    .background(NineColors.Surface, Radius.Pill)
                    .pressable { command = cmd }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) { Text(label, style = MaterialTheme.typography.labelMedium, color = NineColors.SecondaryText) }
        }
    }
    if (history.isNotEmpty()) {
        Label("Riwayat")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            history.take(10).forEach { h ->
                Box(
                    Modifier
                        .background(NineColors.Surface, Radius.Pill)
                        .pressable { command = h }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) { Text(h.take(30), style = CodeStyle, color = NineColors.TertiaryText) }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Jadwal
// ---------------------------------------------------------------------------

@Composable
private fun ScheduleTab() {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val api = container.runnerApi
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var tz by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var name by remember { mutableStateOf("") }
    var whenText by remember { mutableStateOf("daily 07:00") }
    var agentKind by remember { mutableStateOf(true) }
    var text by remember { mutableStateOf("") }
    LaunchedEffect(reload) {
        runCatching { api.schedules() }.onSuccess { items = it.objs("schedules"); tz = it.str("tz").orEmpty(); error = null }
            .onFailure { error = it.message }
    }
    ErrorText(error)
    Card {
        if (items.isEmpty()) Body("Belum ada jadwal. Kamu juga bisa minta agent: \"ingatkan tiap pagi cek build semua proyek\".", NineColors.TertiaryText)
        items.forEach { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Body(s.str("name").orEmpty(), maxLines = 1)
                    Text(
                        "${s.str("when")} · ${if (s.str("kind") == "agent") "agent AI" else "perintah"} · berikutnya ${s.str("next_text")}",
                        style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
                    )
                }
                IconCircleButton(NineIcons.Trash, "Hapus", {
                    scope.launch { runCatching { api.deleteSchedule(s.str("id").orEmpty()) }; reload++ }
                }, size = 34.dp, iconSize = 14.dp, tint = NineColors.TertiaryText)
            }
        }
    }
    Card {
        Label("Jadwal baru · zona waktu $tz")
        PillSegmented(listOf(true, false), agentKind, { agentKind = it }, { if (it) "Agent AI" else "Perintah shell" })
        SoftTextField(value = name, onValueChange = { name = it }, label = "Nama", placeholder = "mis. Rangkuman berita AI")
        SoftTextField(
            value = whenText, onValueChange = { whenText = it }, label = "Kapan",
            supportingText = "daily 07:00 · weekly senin 08:00 · hourly · every 30m"
        )
        SoftTextField(
            value = text, onValueChange = { text = it },
            label = if (agentKind) "Tugas untuk agent" else "Perintah",
            placeholder = if (agentKind) "Cari 5 berita AI terpenting hari ini dan rangkum" else "cd /work && ./backup.sh",
            singleLine = false, maxLines = 6, monospace = !agentKind
        )
        PrimaryButton("Tambah jadwal", enabled = text.isNotBlank() && whenText.isNotBlank(), onClick = {
            scope.launch {
                try {
                    if (agentKind) container.vpsTasks.pushDefaultConfig()
                    api.addSchedule(
                        mapOf(
                            "name" to name.ifBlank { text.take(40) }, "when" to whenText, "kind" to if (agentKind) "agent" else "shell",
                            if (agentKind) "prompt" to text else "command" to text
                        )
                    )
                    text = ""
                    name = ""
                    error = null
                    com.ninedroid.app.domain.runner.VpsTasks.Scheduler.apply(container.appContext, true)
                    reload++
                } catch (e: Exception) {
                    error = e.message
                }
            }
        })
    }
}

// ---------------------------------------------------------------------------
// Tugas latar
// ---------------------------------------------------------------------------

@Composable
private fun TasksTab() {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val api = container.runnerApi
    val scope = rememberCoroutineScope()
    var tasks by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<JsonObject?>(null) }
    var prompt by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    LaunchedEffect(reload) {
        while (true) {
            runCatching { api.tasks().objs("tasks") }.onSuccess { tasks = it; error = null }.onFailure { error = it.message }
            delay(6_000)
        }
    }
    Card {
        Label("Tugas baru di VPS")
        Body("Dikerjakan agent di VPS: tetap jalan walau HP mati. Hasilnya masuk ke chat & notifikasi. Di chat, bisa juga ketik /vps <tugas>.", NineColors.TertiaryText)
        SoftTextField(value = prompt, onValueChange = { prompt = it }, label = "Tugas", placeholder = "Riset 10 kompetitor aplikasi kasir lalu buat laporan Excel", singleLine = false, maxLines = 6)
        PrimaryButton("Kirim ke VPS", enabled = prompt.isNotBlank(), onClick = {
            scope.launch {
                try {
                    val agent = container.agentRepository.getAll().firstOrNull { it.isDefault } ?: container.agentRepository.getDefault()
                        ?: throw IllegalStateException("Belum ada agent")
                    val session = container.chatRepository.createSession("🖥️ " + prompt.take(40), agent.id)
                    container.chatRepository.saveMessage(
                        com.ninedroid.app.data.local.entity.MessageEntity(
                            id = container.chatRepository.newId(), sessionId = session.id,
                            role = com.ninedroid.app.data.model.MessageRole.USER, content = "/vps $prompt"
                        )
                    )
                    container.vpsTasks.start(session.id, agent, prompt)
                    notice = "Terkirim. Hasilnya akan muncul di chat \"🖥️ ${prompt.take(30)}\"."
                    prompt = ""
                    reload++
                } catch (e: Exception) {
                    notice = "Gagal: ${e.message}"
                }
            }
        })
        notice?.let { Body(it, NineColors.SecondaryText) }
    }
    ErrorText(error)
    Card {
        if (tasks.isEmpty()) Body("Belum ada tugas.", NineColors.TertiaryText)
        tasks.forEach { t ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressable {
                        scope.launch { open = runCatching { api.task(t.str("id").orEmpty()) }.getOrNull() }
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    when (t.str("status")) { "running" -> "⏳"; "done" -> "✅"; else -> "❌" },
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Body(t.str("title").orEmpty(), maxLines = 1)
                    Text(
                        "${ago(t.num("created"))} · ${t.num("steps").toInt()} langkah" + if (t.str("source") == "schedule") " · jadwal" else "",
                        style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
                    )
                }
                if (t.str("status") == "running") {
                    IconCircleButton(NineIcons.Stop, "Batalkan", {
                        scope.launch { runCatching { api.cancelTask(t.str("id").orEmpty()) } }
                    }, size = 34.dp, iconSize = 14.dp, tint = NineColors.StatusError)
                }
            }
        }
    }
    open?.let { t ->
        Sheet(title = t.str("title").orEmpty(), subtitle = "Status: ${t.str("status")}", onDismiss = { open = null }) {
            val result = t.str("result").orEmpty().ifBlank { t.str("error").orEmpty() }
            if (result.isNotBlank()) SelectionContainer { MarkdownText(result) }
            val steps = t.objs("steps")
            if (steps.isNotEmpty()) {
                Label("Langkah (${steps.size})")
                steps.takeLast(30).forEach { s ->
                    if (s.str("type") == "tool") {
                        Body("🔧 ${s.str("name")}", NineColors.SecondaryText)
                        CodeBlock("text", s.str("output").orEmpty().takeLast(800))
                    } else {
                        Body("💭 ${s.str("text").orEmpty().take(400)}", NineColors.TertiaryText)
                    }
                }
            }
        }
    }
}


// ---------------------------------------------------------------------------
// Database (PostgreSQL di VPS) — lihat & ubah isi tabel tanpa perintah SQL
// ---------------------------------------------------------------------------

@Composable
private fun DatabaseTab() {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val api = container.runnerApi
    val scope = rememberCoroutineScope()
    var dbs by remember { mutableStateOf<List<String>?>(null) }
    var db by remember { mutableStateOf<String?>(null) }
    var sql by remember { mutableStateOf("") }
    var cols by remember { mutableStateOf<List<String>>(emptyList()) }
    var rows by remember { mutableStateOf<List<List<String>>>(emptyList()) }
    var msg by remember { mutableStateOf<String?>(null) }
    var table by remember { mutableStateOf<String?>(null) }
    var edit by remember { mutableStateOf<Pair<Int, Int>?>(null) }

    fun run(query: String) {
        val name = db ?: return
        msg = "Menjalankan…"
        scope.launch {
            runCatching {
                val r = api.rawCall("POST", "/api/db/query", emptyMap(), mapOf("name" to name, "sql" to query, "limit" to 200))
                cols = r.arr("columns").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                rows = r.arr("rows").map { row -> (row as? kotlinx.serialization.json.JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }.orEmpty() }
                msg = r.str("message") ?: "${rows.size} baris"
            }.onFailure { msg = "Gagal: ${it.message}" }
        }
    }

    LaunchedEffect(Unit) {
        dbs = runCatching { api.info().arr("databases").mapNotNull { (it as? JsonObject)?.str("name") } }.getOrDefault(emptyList())
        if (db == null) db = dbs?.firstOrNull()
        run("")
    }
    val list = dbs
    when {
        list == null -> com.ninedroid.app.ui.components.SkeletonLines()
        list.isEmpty() -> Card {
            Label("Belum ada database")
            Body("Minta agent di chat: \"buat database untuk aplikasi toko\" (atau skill /aplikasi-lengkap). Database PostgreSQL permanen akan muncul di sini.", NineColors.SecondaryText)
        }
        else -> {
            if (list.size > 1) PillSegmented(list, db ?: list.first(), { db = it; table = null; run("") }, { it })
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Daftar tabel", icon = NineIcons.Folder, onClick = { table = null; run("") })
                if (table != null) GhostButton("Tabel: $table", onClick = { run("SELECT ctid, * FROM \"$table\"") }, color = NineColors.SecondaryText)
            }
            SoftTextField(value = sql, onValueChange = { sql = it }, label = "SQL (opsional)", placeholder = "SELECT * FROM pengguna", singleLine = false, minLines = 2, maxLines = 6, monospace = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton("Jalankan", icon = NineIcons.Send, onClick = { run(sql) }, enabled = sql.isNotBlank())
            }
            msg?.let { Body(it, NineColors.TertiaryText) }
            if (cols.isNotEmpty()) {
                val isTableList = table == null && cols.firstOrNull() == "table_name"
                Column(
                    Modifier
                        .fillMaxWidth()
                        .background(NineColors.Surface, Radius.Panel)
                        .horizontalScroll(rememberScrollState())
                        .padding(10.dp)
                ) {
                    Row { cols.forEach { c -> Text(c, style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText, modifier = Modifier.width(140.dp).padding(4.dp), maxLines = 1) } }
                    rows.forEachIndexed { ri, r ->
                        Row(Modifier.pressable(enabled = isTableList) {
                            table = r.firstOrNull()
                            run("SELECT ctid, * FROM \"${r.firstOrNull()}\"")
                        }) {
                            r.forEachIndexed { ci, v ->
                                Text(
                                    v.ifEmpty { "∅" }, style = CodeStyle.copy(fontSize = 12.sp), color = NineColors.PrimaryText, maxLines = 2,
                                    modifier = Modifier
                                        .width(140.dp)
                                        .padding(4.dp)
                                        .let { m -> if (!isTableList && table != null && cols.firstOrNull() == "ctid" && ci > 0) m.pressable { edit = ri to ci } else m }
                                )
                            }
                        }
                    }
                }
                if (!isTableList && table != null) Body("Ketuk sel untuk mengubah nilainya.", NineColors.FaintText)
            }
        }
    }
    edit?.let { (ri, ci) ->
        var value by remember(ri, ci) { mutableStateOf(rows.getOrNull(ri)?.getOrNull(ci).orEmpty()) }
        androidx.compose.ui.window.Dialog(onDismissRequest = { edit = null }) {
            Column(
                Modifier.background(NineColors.Elevated, Radius.Panel).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("Ubah ${cols.getOrNull(ci)}", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
                SoftTextField(value = value, onValueChange = { value = it }, label = "Nilai baru (kosong = NULL)", singleLine = false, maxLines = 6)
                com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Simpan", onClick = {
                        val ctid = rows[ri][0]
                        val col = cols[ci].replace("\"", "")
                        val v = if (value.isEmpty()) "NULL" else "'" + value.replace("'", "''") + "'"
                        edit = null
                        msg = "Menyimpan…"
                        scope.launch {
                            runCatching {
                                api.rawCall("POST", "/api/db/query", emptyMap(), mapOf("name" to db, "sql" to "UPDATE \"$table\" SET \"$col\" = $v WHERE ctid = '$ctid'"))
                            }.onSuccess { run("SELECT ctid, * FROM \"$table\"") }.onFailure { msg = "Gagal: ${it.message}" }
                        }
                    })
                    GhostButton("Batal", onClick = { edit = null }, color = NineColors.TertiaryText)
                }
            }
        }
    }
}
