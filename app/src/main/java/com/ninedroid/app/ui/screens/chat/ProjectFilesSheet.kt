package com.ninedroid.app.ui.screens.chat

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.domain.runner.Workspaces
import com.ninedroid.app.domain.runner.arr
import com.ninedroid.app.domain.runner.bool
import com.ninedroid.app.domain.runner.long
import com.ninedroid.app.domain.runner.objs
import com.ninedroid.app.domain.runner.rpc
import com.ninedroid.app.domain.runner.str
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 📁 File proyek: pohon folder workspace VPS chat ini, file buatan agent, snapshot, & pilihan workspace. */
@Composable
fun ProjectFilesSheet(sessionId: String?, onDismiss: () -> Unit, onMention: (String) -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as NineDroidApplication).container
    val api = container.runnerApi
    val scope = rememberCoroutineScope()
    var ws by remember { mutableStateOf(Workspaces.forSession(sessionId)) }
    var tab by remember { mutableIntStateOf(0) }
    var path by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var sessionFiles by remember { mutableStateOf<List<String>>(emptyList()) }
    var snapshots by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var allWs by remember { mutableStateOf<List<String>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    var info by remember { mutableStateOf<String?>(null) }
    var viewing by remember { mutableStateOf<Pair<String, String>?>(null) }
    var confirmRestore by remember { mutableStateOf<JsonObject?>(null) }
    var changing by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(ws, path, tab, reload) {
        err = null
        runCatching {
            if (!api.isConnected()) error("VPS belum tersambung (Pengaturan → VPS Runner).")
            when (tab) {
                0 -> entries = api.rpc("GET", "/api/files", query = mapOf("ws" to ws, "path" to path.ifBlank { "." })).objs("entries")
                1 -> sessionFiles = sessionId?.let { sid ->
                    api.rpc("GET", "/api/session-files", query = mapOf("session" to sid)).arr("files")
                        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.reversed()
                }.orEmpty()
                else -> snapshots = api.rpc("GET", "/api/snapshots", query = mapOf("ws" to ws)).objs("snapshots")
            }
        }.onFailure { err = it.message ?: "Gagal memuat" }
    }

    fun openLink(w: String, p: String) = scope.launch {
        runCatching {
            val url = api.rpc("GET", "/api/link", query = mapOf("ws" to w, "path" to p)).str("url")!!
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { err = it.message }
    }

    fun view(w: String, p: String) {
        // Semua file dibuka di kanvas: dokumen dirender, gambar/kode/tabel/web tampil langsung, plus versi & "minta ubah".
        FileCanvas.show(w, p)
    }

    @Suppress("unused")
    fun viewText(w: String, p: String) = scope.launch {
        runCatching {
            val r = api.rpc("GET", "/api/file", query = mapOf("ws" to w, "path" to p))
            if (r.bool("binary")) openLink(w, p) else viewing = p to (r.str("text").orEmpty() + if (r.bool("truncated")) "\n…(terpotong)" else "")
        }.onFailure { err = it.message }
    }

    Sheet(
        title = "📁 File proyek",
        subtitle = "Workspace: $ws" + if (sessionId != null && Workspaces.isManual(sessionId)) " (dipilih manual)" else " (otomatis)",
        onDismiss = onDismiss
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            listOf("Pohon file", "Dibuat di chat ini", "Snapshot").forEachIndexed { i, label ->
                Text(
                    label,
                    style = MaterialTheme.typography.labelLarge,
                    color = if (tab == i) NineColors.InverseText else NineColors.SecondaryText,
                    modifier = Modifier
                        .background(if (tab == i) NineColors.PrimaryText else NineColors.Elevated, Radius.Pill)
                        .clickable { tab = i }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                )
            }
        }
        err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.StatusError) }
        info?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText) }

        when (tab) {
            0 -> {
                Text("/work/$path", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText, fontFamily = FontFamily.Monospace)
                if (path.isNotBlank()) FileRow("..", true, "") { path = path.substringBeforeLast('/', "") }
                if (entries.isEmpty() && err == null) Text("(kosong)", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                entries.forEach { e ->
                    val name = e.str("name").orEmpty()
                    val dir = e.bool("dir")
                    val full = if (path.isBlank()) name else "$path/$name"
                    FileRow(name, dir, if (dir) "" else sizeLabel(e.long("size"))) {
                        if (dir) path = full else view(ws, full)
                    }
                }
            }
            1 -> {
                if (sessionFiles.isEmpty() && err == null) Text("Agent belum membuat file di chat ini.", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                sessionFiles.forEach { entry ->
                    val w = entry.substringBefore(':')
                    val p = entry.substringAfter(":/work/")
                    FileRow(p, false, if (w != ws) w else "") { view(w, p) }
                }
            }
            else -> {
                Text(
                    "Snapshot dibuat otomatis sebelum agent mengubah file (maks 10). Kembalikan bila hasilnya tidak sesuai.",
                    style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
                )
                SecondaryButton("Buat snapshot sekarang", icon = NineIcons.Download, onClick = {
                    scope.launch {
                        runCatching { api.rpc("POST", "/api/snapshots", mapOf("ws" to ws, "label" to "Manual dari aplikasi")) }
                            .onSuccess { info = "Snapshot dibuat."; reload++ }.onFailure { err = it.message }
                    }
                })
                if (snapshots.isEmpty() && err == null) Text("Belum ada snapshot.", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                snapshots.forEach { s ->
                    FileRow("${s.str("id")} · ${s.str("label").orEmpty().ifBlank { "tanpa label" }}", false, sizeLabel(s.long("size"))) { confirmRestore = s }
                }
            }
        }

        Spacer(Modifier.heightIn(min = 6.dp))
        if (sessionId != null) {
            GhostButton(if (changing) "Tutup pilihan workspace" else "Ganti workspace chat ini", icon = NineIcons.Folder, color = NineColors.SecondaryText, onClick = {
                changing = !changing
                if (changing) scope.launch {
                    allWs = runCatching {
                        api.rpc("GET", "/api/workspaces").arr("workspaces").mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.filter { it != "_uploads" }
                    }.getOrDefault(emptyList())
                }
            })
            if (changing) {
                var custom by remember { mutableStateOf("") }
                Text("Semua chat dalam folder yang sama otomatis berbagi workspace. Pilih manual bila ingin chat ini memakai folder lain.",
                    style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                FileRow("Otomatis (${Workspaces.legacy(sessionId)} / folder / proyek)", false, "") {
                    Workspaces.setManual(sessionId, null); ws = Workspaces.forSession(sessionId); path = ""; changing = false
                }
                allWs.forEach { w ->
                    FileRow(w, true, if (w == ws) "aktif" else "") {
                        Workspaces.setManual(sessionId, w); ws = Workspaces.forSession(sessionId); path = ""; changing = false
                    }
                }
                SoftTextField(value = custom, onValueChange = { custom = it }, label = "Atau nama workspace baru")
                if (custom.isNotBlank()) SecondaryButton("Pakai \"${Workspaces.slug(custom)}\"", onClick = {
                    Workspaces.setManual(sessionId, custom); ws = Workspaces.forSession(sessionId); path = ""; changing = false
                })
            }
        }
    }

    viewing?.let { (p, text) ->
        AlertDialog(
            onDismissRequest = { viewing = null },
            title = { Text(p.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                SelectionContainer {
                    Text(
                        text.take(60_000), fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = NineColors.PrimaryText,
                        modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())
                    )
                }
            },
            confirmButton = {
                Row {
                    TextButton(onClick = { onMention("/work/$p"); viewing = null; onDismiss() }) { Text("Sebut di chat") }
                    TextButton(onClick = { openLink(ws, p) }) { Text("Unduh") }
                }
            },
            dismissButton = { TextButton(onClick = { viewing = null }) { Text("Tutup") } },
            containerColor = NineColors.Elevated
        )
    }
    confirmRestore?.let { s ->
        AlertDialog(
            onDismissRequest = { confirmRestore = null },
            title = { Text("Kembalikan workspace?") },
            text = {
                Text("Isi '$ws' dikembalikan ke snapshot ${s.str("id")} (${s.str("label").orEmpty()}). File baru setelahnya dihapus. " +
                    "Keadaan sekarang disimpan dulu sebagai snapshot, jadi bisa dibatalkan.")
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmRestore = null
                    scope.launch {
                        runCatching { api.rpc("POST", "/api/snapshots", mapOf("ws" to ws, "action" to "restore", "id" to s.str("id"))).str("message") }
                            .onSuccess { info = it; reload++ }.onFailure { err = it.message }
                    }
                }) { Text("Kembalikan") }
            },
            dismissButton = { TextButton(onClick = { confirmRestore = null }) { Text("Batal") } },
            containerColor = NineColors.Elevated
        )
    }
}

@Composable
private fun FileRow(name: String, dir: Boolean, meta: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(if (dir) NineIcons.Folder else NineIcons.File, null, tint = NineColors.TertiaryText, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(10.dp))
        Text(name, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText, maxLines = 1,
            overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
    }
}

private fun sizeLabel(b: Long): String = when {
    b >= 1_048_576 -> "%.1f MB".format(b / 1_048_576.0)
    b >= 1024 -> "${b / 1024} KB"
    else -> "$b B"
}
