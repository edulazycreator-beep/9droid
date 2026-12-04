package com.ninedroid.app.ui.screens.chat

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.local.entity.MessageEntity
import com.ninedroid.app.data.model.MessageRole
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius

/** Hasil kerja agent yang ditemukan di jawaban: website, APK, repo, dokumen, gambar, audio. */
data class WorkResult(val kind: Kind, val url: String, val label: String) {
    enum class Kind(val title: String) { WEB("Website"), APK("Aplikasi (APK)"), REPO("Repo GitHub"), DOC("Dokumen"), IMAGE("Gambar"), AUDIO("Audio"), FILE("File") }
}

object WorkResults {
    private val URL_RX = Regex("""https?://[^\s)\]>"'`]+""")
    private val SKIP = Regex("""(?i)(google\.com/search|wikipedia\.org|stackoverflow\.com|developer\.android\.com|docs\.|/issues/|/pull/|/commit/)""")

    fun extract(text: String): List<WorkResult> {
        val out = LinkedHashMap<String, WorkResult>()
        for (m in URL_RX.findAll(text)) {
            val url = m.value.trimEnd('.', ',', ';', ':', '!', '?', '*', '_')
            if (SKIP.containsMatchIn(url) || url in out) continue
            val path = Uri.parse(url).path.orEmpty().lowercase()
            val host = Uri.parse(url).host.orEmpty()
            val kind = when {
                path.endsWith(".apk") || path.endsWith(".aab") -> WorkResult.Kind.APK
                Regex("""\.(png|jpe?g|webp|gif|svg)$""").containsMatchIn(path) -> WorkResult.Kind.IMAGE
                Regex("""\.(mp3|wav|m4a|ogg|flac)$""").containsMatchIn(path) -> WorkResult.Kind.AUDIO
                Regex("""\.(pdf|docx?|xlsx?|pptx?|csv|md|txt|zip)$""").containsMatchIn(path) -> WorkResult.Kind.DOC
                host == "github.com" && Regex("""^/[^/]+/[^/]+/?$""").matches(Uri.parse(url).path.orEmpty()) -> WorkResult.Kind.REPO
                "/p/" in path || host.endsWith(".9droid.my.id") || host.endsWith("github.io") || host.endsWith("trycloudflare.com") ||
                    host.endsWith("vercel.app") || host.endsWith("netlify.app") || host.endsWith("pages.dev") -> WorkResult.Kind.WEB
                "/dl/" in path -> WorkResult.Kind.FILE
                else -> null
            } ?: continue
            val label = when (kind) {
                WorkResult.Kind.WEB -> host.removePrefix("www.") + path.trimEnd('/').takeIf { it.length > 1 }.orEmpty().take(40)
                WorkResult.Kind.REPO -> Uri.parse(url).path.orEmpty().trim('/')
                else -> Uri.decode(path.substringAfterLast('/')).ifBlank { host }
            }
            out[url] = WorkResult(kind, url, label)
        }
        return out.values.toList()
    }

    /** Hapus baris yang isinya hanya link ke hasil yang sudah tampil sebagai kartu (mis. "📥 [Unduh laporan](url)"). */
    fun stripCardLines(text: String): String {
        val urls = extract(text).map { it.url }.toSet()
        if (urls.isEmpty()) return text
        return text.lines().filterNot { line ->
            val found = URL_RX.findAll(line).map { it.value.trimEnd('.', ',', ';', ':', '!', '?', '*', '_') }.toList()
            if (found.isEmpty() || !found.all { it in urls } || line.contains('`')) return@filterNot false
            val rest = line.replace(Regex("""\[([^\]]*)]\([^)]*\)"""), "").let { r -> URL_RX.replace(r, "") }
                .replace(Regex("""[\s*_>#:•\-–—|()\[\]]"""), "")
            rest.length <= 12   // hanya emoji/label pendek tersisa → baris link murni
        }.joinToString("\n").replace(Regex("\n{3,}"), "\n\n").trimEnd()
    }

    fun icon(k: WorkResult.Kind): ImageVector = when (k) {
        WorkResult.Kind.WEB -> NineIcons.Eye
        WorkResult.Kind.APK -> NineIcons.Download
        WorkResult.Kind.REPO -> NineIcons.Folder
        WorkResult.Kind.AUDIO -> NineIcons.Speaker
        else -> NineIcons.Download
    }
}

@Composable
private fun ResultRow(r: WorkResult) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    // File runner & website dibuka di kanvas aplikasi; APK/repo tetap ke aplikasi luar.
    val target = remember(r.url) {
        when (r.kind) {
            WorkResult.Kind.APK, WorkResult.Kind.REPO -> null
            WorkResult.Kind.WEB -> FileCanvas.targetFor(r.url) ?: CanvasTarget.WebPage(r.url)
            else -> FileCanvas.targetFor(r.url)
        }
    }
    val doc = (target as? CanvasTarget.WsFile)?.takeIf { FileCanvas.ext(it.name) in FileCanvas.DOC_EXT }
    Row(
        Modifier.fillMaxWidth().background(NineColors.Elevated, Radius.Panel)
            .clickable {
                if (target != null) FileCanvas.open.value = target
                else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (doc != null) CanvasThumb(doc)
        else Icon(if (target != null && r.kind != WorkResult.Kind.WEB) NineIcons.Eye else WorkResults.icon(r.kind), null,
            tint = NineColors.SecondaryText, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(r.kind.title + if (target != null) " · ketuk untuk buka di kanvas" else "", style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
            Text(r.label, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        GhostButton("Salin", icon = NineIcons.Copy, color = NineColors.TertiaryText, onClick = { clipboard.setText(AnnotatedString(r.url)) })
    }
}

/** Kartu "Hasil kerja" di bawah jawaban agent. */
@Composable
fun WorkResultCards(text: String) {
    val results = remember(text) { WorkResults.extract(text) }
    if (results.isEmpty()) return
    Column(Modifier.widthIn(max = 520.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Hasil kerja", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText)
        results.take(6).forEach { ResultRow(it) }
    }
}

/** Semua hasil kerja di chat ini (terbaru di atas) + akses file proyek di VPS. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultsSheet(messages: List<MessageEntity>, onFiles: () -> Unit, onDismiss: () -> Unit) {
    val all = remember(messages) {
        messages.filter { it.role != MessageRole.USER }.reversed().flatMap { WorkResults.extract(it.content) }.distinctBy { it.url }
    }
    // Kanvas catatan/kode/artifact buatan agent ikut tampil di panel yang sama.
    val canvases = remember(messages) {
        messages.reversed().flatMap { com.ninedroid.app.domain.attachments.AttachmentJson.decode(it.attachmentsJson) }
            .filter { com.ninedroid.app.domain.agent.tools.CanvasTool.idFrom(it) != null }
            .distinctBy { com.ninedroid.app.domain.agent.tools.CanvasTool.idFrom(it) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = NineColors.PageGround) {
        Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Hasil kerja chat ini", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText, modifier = Modifier.weight(1f))
                GhostButton("File proyek", icon = NineIcons.Folder, onClick = { onDismiss(); onFiles() })
            }
            if (all.isEmpty() && canvases.isEmpty()) Text("Belum ada website, APK, repo, kanvas, atau file yang dihasilkan di chat ini.",
                style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(all, key = { it.url }) { ResultRow(it) }
                if (canvases.isNotEmpty()) item(key = "_canvas") {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Kanvas", style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText, modifier = Modifier.padding(top = 6.dp))
                        CanvasCards(canvases)
                    }
                }
            }
        }
    }
}

/** Potong teks streaming jadi bagian "stabil" (paragraf selesai, tidak di dalam blok kode) + ekor yang masih ditulis. */
fun splitStable(text: String): Pair<String, String> {
    var idx = text.lastIndexOf("\n\n")
    while (idx > 0) {
        val head = text.substring(0, idx)
        if (Regex("```").findAll(head).count() % 2 == 0) return head to text.substring(idx + 2)
        idx = text.lastIndexOf("\n\n", idx - 1)
    }
    return "" to text
}

/** Chat → halaman HTML baca-saja yang rapi (untuk link berbagi). */
object ChatShare {
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun md(text: String): String {
        val out = StringBuilder()
        text.split(Regex("```")).forEachIndexed { i, part ->
            if (i % 2 == 1) {
                out.append("<pre><code>").append(esc(part.substringAfter('\n'))).append("</code></pre>")
            } else {
                var h = esc(part)
                h = h.replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>")
                    .replace(Regex("`([^`]+)`"), "<code>$1</code>")
                    .replace(Regex("\\[([^\\]]+)]\\((https?://[^)\\s]+)\\)"), "<a href=\"$2\">$1</a>")
                    .replace(Regex("(?m)^#{1,3} (.+)$"), "<h3>$1</h3>")
                    .replace(Regex("(?m)^[-*] (.+)$"), "• $1")
                out.append(h.split(Regex("\n{2,}")).joinToString("") { p -> if (p.isBlank()) "" else "<p>" + p.trim().replace("\n", "<br>") + "</p>" })
            }
        }
        return out.toString()
    }

    fun html(title: String, messages: List<MessageEntity>): String {
        val body = messages.filter { it.content.isNotBlank() }.joinToString("") { m ->
            if (m.role == MessageRole.USER) "<div class=\"u\">${md(m.content)}</div>" else "<div class=\"a\">${md(m.content)}</div>"
        }
        return """<!doctype html><html lang="id"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${esc(title)} · 9droid</title><style>
body{margin:0;background:#121216;color:#e8e8ea;font:16px/1.6 system-ui,sans-serif}main{max-width:760px;margin:auto;padding:24px 16px 60px}
h1{font-size:22px;margin:0 0 4px}.m{color:#8a8a93;font-size:13px;margin-bottom:24px}.u{background:#24242b;border-radius:18px;padding:10px 16px;
margin:18px 0 18px auto;max-width:85%;width:fit-content}.a{margin:18px 0}pre{background:#1b1b21;padding:12px;border-radius:12px;overflow:auto}
code{font-family:ui-monospace,monospace;font-size:14px}a{color:#ff8a8a}h3{font-size:17px;margin:18px 0 6px}p{margin:0 0 10px}
</style></head><body><main><h1>${esc(title)}</h1><div class="m">Dibagikan dari 9droid · baca-saja</div>$body</main></body></html>"""
    }
}
