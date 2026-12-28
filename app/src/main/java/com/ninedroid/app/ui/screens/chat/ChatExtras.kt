package com.ninedroid.app.ui.screens.chat

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.data.repository.CanvasStore
import com.ninedroid.app.data.repository.SkillStore
import com.ninedroid.app.domain.agent.tools.CanvasTool
import com.ninedroid.app.domain.attachments.Attachment
import com.ninedroid.app.ui.components.CodeBlock
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.HtmlPreviewDialog
import com.ninedroid.app.ui.components.IconBadge
import com.ninedroid.app.ui.components.MarkdownText
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import java.io.File

// ---------------------------------------------------------------------
// Pertanyaan pilihan dari agent (ask_user)
// ---------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuestionCard(q: PendingQuestion, onAnswer: (String?) -> Unit) {
    val question = q.question
    val picked = remember(question) { mutableStateListOf<String>() }
    var other by remember(question) { mutableStateOf("") }
    var writing by remember(question) { mutableStateOf(question.options.isEmpty()) }
    val maxH = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * 0.5f).dp
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .background(NineColors.Surface, Radius.Panel)
            .padding(vertical = 12.dp)
    ) {
        Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (question.multiple) "9droid bertanya · boleh pilih lebih dari satu" else "9droid bertanya",
                style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText, modifier = Modifier.weight(1f))
            GhostButton("Lewati", onClick = { onAnswer(null) }, color = NineColors.FaintText)
        }
        Text(question.question, style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        Column(Modifier.heightIn(max = maxH).verticalScroll(rememberScrollState()).padding(top = 6.dp)) {
            question.options.forEachIndexed { i, opt ->
                val selected = opt in picked
                Row(
                    Modifier
                        .fillMaxWidth()
                        .pressable {
                            if (question.multiple) { if (selected) picked.remove(opt) else picked.add(opt) } else onAnswer(opt)
                        }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        Modifier.size(26.dp).background(if (selected) NineColors.InverseGround else NineColors.Elevated, Radius.Pill),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(if (selected) "✓" else "${i + 1}", style = MaterialTheme.typography.labelMedium,
                            color = if (selected) NineColors.InverseText else NineColors.SecondaryText)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(opt, style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText, modifier = Modifier.weight(1f))
                }
            }
            // Jawaban sendiri
            if (!writing) {
                Row(
                    Modifier.fillMaxWidth().pressable { writing = true }.padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.size(26.dp).background(NineColors.Elevated, Radius.Pill), contentAlignment = Alignment.Center) {
                        Text("✎", style = MaterialTheme.typography.labelMedium, color = NineColors.SecondaryText)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text("Tulis jawaban lain…", style = MaterialTheme.typography.bodyLarge, color = NineColors.TertiaryText)
                }
            } else {
                SoftTextField(value = other, onValueChange = { other = it }, label = "Jawabanmu", singleLine = false, maxLines = 4,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
            }
        }
        if (question.multiple || writing) {
            PrimaryButton(
                if (question.multiple && picked.isNotEmpty()) "Kirim (${picked.size})" else "Kirim",
                enabled = other.isNotBlank() || picked.isNotEmpty(),
                onClick = { onAnswer((picked.toList() + listOfNotNull(other.trim().takeIf { it.isNotEmpty() })).joinToString("; ")) },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()
            )
        }
    }
}

/**
 * Agent bertanya lewat TEKS biasa (tanpa ask_user) dengan pilihan bernomor/berpoin di akhir jawaban →
 * tampilkan tombol jawaban cepat di atas kolom ketik.
 */
internal fun textQuestionOptions(text: String): List<String> {
    val lines = text.trimEnd().lines().takeLast(16)
    if (lines.none { it.trimEnd().endsWith("?") }) return emptyList()
    val rx = Regex("""^\s*(?:\d{1,2}[.)]|[-•*]|[a-dA-D][.)])\s+(.{1,90})$""")
    val opts = lines.mapNotNull { rx.find(it)?.groupValues?.get(1) }
        .map { it.replace(Regex("""\*\*|__|`"""), "").replace(Regex("""\s*[—–:-]\s.*$"""), "").trim() }
        .filter { it.length in 1..60 }
    return if (opts.size in 2..6) opts.distinct() else emptyList()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun QuickReplies(options: List<String>, onPick: (String) -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { opt ->
            Box(
                Modifier.background(NineColors.Surface, Radius.Pill).pressable { onPick(opt) }.padding(horizontal = 14.dp, vertical = 9.dp)
            ) { Text(opt, style = MaterialTheme.typography.labelLarge, color = NineColors.PrimaryText) }
        }
    }
}

// ---------------------------------------------------------------------
// Saran perintah "/" (skills)
// ---------------------------------------------------------------------

@Composable
internal fun SlashSuggestions(value: String, skills: List<SkillStore.Skill>, onPick: (String) -> Unit) {
    if (!value.startsWith("/") || value.any { it.isWhitespace() }) return
    val q = value.drop(1).lowercase()
    val matches = skills.filter { it.name.startsWith(q) || (q.isNotEmpty() && it.description.lowercase().contains(q)) }.take(6)
    if (matches.isEmpty()) return
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .background(NineColors.Surface, Radius.Panel)
            .padding(vertical = 6.dp)
    ) {
        matches.forEach { s ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .pressable { onPick("/${s.name} ") }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("/${s.name}", style = MaterialTheme.typography.labelLarge, color = NineColors.PrimaryText)
                Spacer(Modifier.width(10.dp))
                Text(
                    s.description, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ---------------------------------------------------------------------
// Tombol mode berpikir
// ---------------------------------------------------------------------

@Composable
internal fun ThinkChip(active: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier
            .background(if (active) NineColors.InverseGround else NineColors.Surface, Radius.Pill)
            .pressable(onClick = onToggle)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            NineIcons.Bolt, null, modifier = Modifier.size(13.dp),
            tint = if (active) NineColors.InverseText else NineColors.TertiaryText
        )
        Spacer(Modifier.width(6.dp))
        Text(
            if (active) "Berpikir dalam" else "Cepat",
            style = MaterialTheme.typography.labelSmall,
            color = if (active) NineColors.InverseText else NineColors.TertiaryText
        )
    }
}

// ---------------------------------------------------------------------
// Kanvas
// ---------------------------------------------------------------------

@Composable
internal fun CanvasCards(attachments: List<Attachment>) {
    attachments.forEach { a -> CanvasTool.idFrom(a)?.let { CanvasCard(it) } }
}

@Composable
private fun CanvasCard(id: String) {
    val store = (LocalContext.current.applicationContext as NineDroidApplication).container.canvasStore
    var version by remember { mutableIntStateOf(0) }
    val meta = remember(id, version) { store.get(id) } ?: return
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .background(NineColors.Surface, Radius.Panel)
            .border(1.dp, NineColors.Hairline, Radius.Panel)
            .pressable {
                if (meta.type == "playground") Playground.fromCanvas(meta.title, store.content(id))?.let { Playground.open.value = it }
                else open = true
            }
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(
            when (meta.type) {
                "html", "react" -> NineIcons.Eye
                "playground" -> NineIcons.Sliders
                "code" -> NineIcons.File
                else -> NineIcons.Edit
            }
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(meta.title, style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                (if (meta.type == "playground") "Playground · ketuk untuk membuka" else "Kanvas · " + when (meta.type) { "html" -> "Halaman web"; "react" -> "Artifact interaktif"; "code" -> "Kode ${meta.language}".trim(); else -> "Dokumen" } +
                    " · versi ${meta.versions}"),
                style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
            )
        }
        Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp))
    }
    if (open) CanvasViewer(store, meta, onDismiss = { open = false; version++ })
}

@Composable
private fun CanvasViewer(store: CanvasStore, initial: CanvasStore.Meta, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var meta by remember { mutableStateOf(initial) }
    var version by remember { mutableIntStateOf(initial.versions) }
    val content = remember(meta, version) { store.content(meta.id, version).orEmpty() }
    var editing by remember { mutableStateOf(false) }
    var draft by remember(content) { mutableStateOf(content) }
    // Halaman HTML langsung ditampilkan sebagai pratinjau; kodenya tetap ada di belakang.
    var preview by remember { mutableStateOf(initial.type == "html" || initial.type == "react") }
    // Dokumen panjang (mis. cerita) dibaca di pembaca khusus: tampilan biasa hanya memuat bagian awalnya.
    val long = meta.type == "markdown" && content.length > 12_000
    var reading by remember { mutableStateOf(long) }
    if (reading) LongReader(meta.title, content, onDismiss = { reading = false })

    Sheet(
        title = meta.title,
        subtitle = "Versi $version dari ${meta.versions}",
        onDismiss = onDismiss,
        footer = {
            if (editing) {
                com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton("Simpan versi baru", onClick = {
                        store.addVersion(meta.id, draft)?.let { meta = it; version = it.versions }
                        editing = false
                    })
                    GhostButton("Batal", onClick = { editing = false; draft = content }, color = NineColors.TertiaryText)
                }
            }
        }
    ) {
        if (meta.versions > 1) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (1..meta.versions).forEach { v ->
                    Box(
                        Modifier
                            .background(if (v == version) NineColors.InverseGround else NineColors.Surface, Radius.Pill)
                            .pressable { version = v; editing = false }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text("v$v", style = MaterialTheme.typography.labelMedium, color = if (v == version) NineColors.InverseText else NineColors.SecondaryText)
                    }
                }
            }
        }
        if (!editing) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (meta.type == "html" || meta.type == "react") SecondaryButton(if (meta.type == "react") "Jalankan" else "Pratinjau", icon = NineIcons.Eye, onClick = { preview = true })
                if (long) SecondaryButton("Baca", icon = NineIcons.Eye, onClick = { reading = true })
                SecondaryButton("Edit", icon = NineIcons.Edit, onClick = { editing = true })
                GhostButton("Salin", icon = NineIcons.Copy, onClick = { clipboard.setText(AnnotatedString(content)) })
                GhostButton("Bagikan", icon = NineIcons.Share, onClick = {
                    runCatching {
                        val dir = File(context.cacheDir, "share").apply { mkdirs() }
                        val safe = meta.title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().ifBlank { "kanvas" }
                        val file = File(dir, "$safe.${store.fileExtension(meta)}").apply { writeText(content) }
                        val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = if (meta.type == "html") "text/html" else "text/plain"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, meta.title)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        context.startActivity(Intent.createChooser(send, "Bagikan ${meta.title}"))
                    }.onFailure {
                        val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, content) }
                        context.startActivity(Intent.createChooser(send, "Bagikan"))
                    }
                })
            }
        }
        if (editing) {
            SoftTextField(
                value = draft, onValueChange = { draft = it }, label = "Isi kanvas",
                singleLine = false, minLines = 12, maxLines = 400, monospace = meta.type != "markdown",
                modifier = Modifier.heightIn(min = 300.dp)
            )
        } else {
            when (meta.type) {
                "markdown" -> SelectionContainer { MarkdownText(content) }
                "html" -> CodeBlock("html", content)
                else -> CodeBlock(meta.language.ifBlank { "text" }, content)
            }
        }
    }
    if (preview) HtmlPreviewDialog(
        html = if (meta.type == "react") com.ninedroid.app.ui.components.ArtifactHtml.react(content) else content,
        onDismiss = { preview = false }
    )
}

// ---------------------------------------------------------------------
// Pesan error yang ramah
// ---------------------------------------------------------------------

internal data class ErrorInfo(val title: String, val hint: String, val vps: Boolean, val keys: Boolean) {
    companion object {
        fun from(raw: String, provider: String?): ErrorInfo {
            val t = raw.lowercase()
            val onVps = provider == "VPS" || t.contains("vps")
            return when {
                t.contains("batas biaya") ->
                    ErrorInfo("Batas biaya tercapai", "Pekerjaan dihentikan karena biayanya melewati batas. Naikkan batas di Pengaturan → Kecerdasan agent, lalu coba lagi.", false, false)
                t.contains("tidak ada api key") || t.contains("belum ada api key") || t.contains("no active key") ->
                    ErrorInfo("Belum ada API key aktif", "Tambahkan atau aktifkan API key untuk grup router agent ini.", false, true)
                t.contains("1010") || t.contains("diblokir cloudflare") ->
                    ErrorInfo("Penyedia API memblokir permintaan", "Server penyedia model menolak permintaan dari ${if (onVps) "VPS" else "perangkat ini"}. Coba kerjakan di HP atau pakai provider lain.", onVps, true)
                t.contains("http 401") || t.contains("http 403") || t.contains("ditolak") && t.contains("key") || t.contains("invalid api key") || t.contains("unauthorized") ->
                    ErrorInfo("API key ditolak", "Key salah, kedaluwarsa, atau tidak punya akses ke model ini. Periksa key di menu API key.", false, true)
                t.contains("429") || t.contains("rate limit") || t.contains("kuota") || t.contains("quota") ->
                    ErrorInfo("Kuota / batas API tercapai", "Tunggu sebentar lalu coba lagi, atau tambahkan key lain ke grup router.", false, true)
                t.contains("tidak bisa dihubungi") || t.contains("tidak terjangkau") || t.contains("tunnel") || t.contains("530") ||
                    t.contains("unable to resolve host") || t.contains("runner restart") ->
                    ErrorInfo("VPS tidak terjangkau", "Koneksi ke VPS Runner putus. Jalankan 9runner di VPS & tempel kode sambung terbaru, atau kerjakan di HP dulu.", true, false)
                Regex("http 5\\d\\d|bad gateway|overload|bermasalah|service unavailable").containsMatchIn(t) ->
                    ErrorInfo("Penyedia API sedang bermasalah", "Server penyedia model sedang gangguan (bukan aplikasimu). Coba lagi sebentar, atau pakai provider lain.", onVps, true)
                t.contains("timeout") || t.contains("timed out") || t.contains("waktu habis") ->
                    ErrorInfo("Waktu habis", "Model terlalu lama merespons. Coba lagi, atau pakai model yang lebih cepat.", onVps, false)
                t.contains("semua model gagal") || t.contains("semua rute") ->
                    ErrorInfo("Semua model gagal", "Tidak ada key/model di grup router yang berhasil menjawab. Buka detail untuk penyebabnya.", onVps, true)
                else -> ErrorInfo("Gagal mendapatkan jawaban", "Terjadi kesalahan. Buka detail untuk penyebabnya, lalu coba lagi.", onVps, false)
            }
        }
    }
}
