package com.ninedroid.app.ui.screens.chat

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.webkit.MimeTypeMap
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.domain.runner.RunnerApi
import com.ninedroid.app.domain.runner.objs
import com.ninedroid.app.domain.runner.long
import com.ninedroid.app.domain.runner.rpc
import com.ninedroid.app.domain.runner.str
import com.ninedroid.app.ui.components.CodeBlock
import com.ninedroid.app.ui.components.MarkdownText
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Yang dibuka di kanvas: file di workspace VPS, atau halaman web. */
sealed interface CanvasTarget {
    val name: String

    data class WsFile(val ws: String, val path: String, val url: String? = null) : CanvasTarget {
        override val name get() = path.substringAfterLast('/')
    }

    data class WebPage(val url: String) : CanvasTarget {
        override val name get() = Uri.parse(url).host.orEmpty().ifBlank { url }
    }
}

/** Kanvas file: membuka hasil kerja agent langsung di aplikasi — tanpa menerbitkan website & tanpa aplikasi lain. */
object FileCanvas {
    val open = MutableStateFlow<CanvasTarget?>(null)

    enum class Kind { DOC, IMAGE, HTML, MARKDOWN, CSV, TEXT, MEDIA, OTHER }

    val DOC_EXT = setOf("pdf", "docx", "doc", "odt", "rtf", "xlsx", "xls", "ods", "pptx", "ppt", "odp")
    private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp")
    private val MEDIA_EXT = setOf("mp3", "wav", "m4a", "ogg", "flac", "aac", "mp4", "webm", "mov", "mkv", "3gp")
    private val TEXT_EXT = setOf(
        "txt", "kt", "kts", "java", "py", "js", "mjs", "ts", "tsx", "jsx", "json", "xml", "gradle", "sh", "yml", "yaml", "toml",
        "css", "scss", "sql", "c", "h", "cpp", "go", "rs", "php", "rb", "swift", "dart", "ini", "cfg", "conf", "env", "log",
        "properties", "pro", "svg", "vue", "svelte", "lua", "bat", "ps1", "dockerfile", "gitignore", "lock"
    )
    private val DL = Regex("""/dl/[0-9a-f]{24}/([^/]+)/(.+)$""")

    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    fun kindOf(name: String): Kind = when (val e = ext(name)) {
        in DOC_EXT -> Kind.DOC
        in IMAGE_EXT -> Kind.IMAGE
        "html", "htm" -> Kind.HTML
        "md", "markdown" -> Kind.MARKDOWN
        "csv", "tsv" -> Kind.CSV
        in MEDIA_EXT -> Kind.MEDIA
        in TEXT_EXT -> Kind.TEXT
        "" -> if (name.lowercase() in setOf("dockerfile", "makefile", "readme", "license")) Kind.TEXT else Kind.OTHER
        else -> if (e.length <= 4) Kind.OTHER else Kind.OTHER
    }

    /** Link file runner (/dl/…) → file workspace; link pratinjau runner (/live/, /p/) → halaman web. Lainnya null. */
    fun targetFor(url: String): CanvasTarget? {
        val u = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        val path = u.encodedPath.orEmpty()
        DL.find(path)?.let { m -> return CanvasTarget.WsFile(Uri.decode(m.groupValues[1]), Uri.decode(m.groupValues[2]), url) }
        if (path.startsWith("/live/") || path.startsWith("/p/")) return CanvasTarget.WebPage(url)
        return null
    }

    fun show(ws: String, path: String) { open.value = CanvasTarget.WsFile(ws, path.removePrefix("/work/").trimStart('/')) }

    /** Link biasa di jawaban: file runner & pratinjau runner dibuka di kanvas, sisanya ke browser. */
    fun uriHandler(fallback: UriHandler): UriHandler = object : UriHandler {
        override fun openUri(uri: String) {
            val t = targetFor(uri)
            if (t != null) open.value = t else fallback.openUri(uri)
        }
    }

    // Thumbnail halaman pertama (kartu "Hasil kerja").
    private val thumbs = LruCache<String, Bitmap>(24)

    suspend fun thumbnail(api: RunnerApi, f: CanvasTarget.WsFile): Bitmap? {
        val key = "${f.ws}/${f.path}"
        thumbs.get(key)?.let { return it }
        val bytes = runCatching { api.bytes("/api/thumb", mapOf("ws" to f.ws, "path" to f.path, "w" to "240")) }.getOrNull() ?: return null
        val bmp = withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } ?: return null
        thumbs.put(key, bmp)
        return bmp
    }
}

/** Dipasang sekali di layar chat: menampilkan kanvas saat ada file yang dibuka. */
@Composable
fun FileCanvasHost(busy: Boolean, onAsk: (String) -> Unit) {
    val target by FileCanvas.open.collectAsState()
    target?.let { t -> FileCanvasDialog(t, busy, onAsk, onDismiss = { FileCanvas.open.value = null }) }
}

private data class Version(val id: String, val time: Long, val size: Long)

@Composable
private fun FileCanvasDialog(target: CanvasTarget, busy: Boolean, onAsk: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val api = (context.applicationContext as NineDroidApplication).container.runnerApi
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val file = target as? CanvasTarget.WsFile
    val kind = file?.let { FileCanvas.kindOf(it.name) } ?: FileCanvas.Kind.HTML

    var versions by remember(target) { mutableStateOf<List<Version>>(emptyList()) }
    var liveUrl by remember(target) { mutableStateOf<String?>(null) }
    var selected by remember(target) { mutableStateOf<String?>(null) }   // null = terbaru
    var reload by remember(target) { mutableIntStateOf(0) }
    var pageInfo by remember(target) { mutableStateOf("") }
    var menu by remember { mutableStateOf(false) }
    var ask by remember { mutableStateOf("") }
    var askedAt by remember { mutableStateOf(0L) }
    var notice by remember { mutableStateOf<String?>(null) }

    // Versi file + pembaruan otomatis saat agent mengubahnya.
    LaunchedEffect(target, busy, askedAt) {
        if (file == null) return@LaunchedEffect
        var last: String? = null
        while (true) {
            runCatching {
                val r = api.rpc("GET", "/api/versions", query = mapOf("ws" to file.ws, "path" to file.path))
                liveUrl = r.str("live")
                val v = r.objs("versions").map { Version(it.str("id").orEmpty(), it.long("time"), it.long("size")) }
                versions = v
                val newest = v.lastOrNull()?.id
                if (last != null && newest != last && selected == null) {
                    reload++
                    notice = "Diperbarui ke versi terbaru"
                }
                last = newest
            }
            val hot = busy || System.currentTimeMillis() - askedAt < 120_000
            delay(if (hot) 4_000 else 20_000)
        }
    }

    suspend fun downloadUrl(): String? = file?.url ?: file?.let {
        runCatching { api.rpc("GET", "/api/link", query = mapOf("ws" to it.ws, "path" to it.path)).str("url") }.getOrNull()
    }

    suspend fun localCopy(): File? = file?.let { f ->
        runCatching {
            val bytes = api.bytes("/api/raw", buildMap { put("ws", f.ws); put("path", f.path); selected?.let { put("v", it) } })
            val dir = File(context.cacheDir, "share").apply { mkdirs() }
            File(dir, f.name).apply { writeBytes(bytes) }
        }.getOrNull()
    }

    fun openWith(action: String) = scope.launch {
        val out = localCopy() ?: return@launch run {
            // Runner lama belum punya /api/raw: buka link unduhnya saja.
            val u = downloadUrl()
            if (u != null) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            else notice = "Gagal mengambil file"
        }
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", out)
            val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(FileCanvas.ext(out.name)) ?: "application/octet-stream"
            val intent = if (action == Intent.ACTION_SEND) Intent(Intent.ACTION_SEND).apply {
                type = mime; putExtra(Intent.EXTRA_STREAM, uri)
            } else Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(intent, if (action == Intent.ACTION_SEND) "Bagikan ${out.name}" else "Buka dengan"))
        }.onFailure { notice = "Tidak ada aplikasi yang bisa membuka file ini" }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Column(Modifier.fillMaxSize().background(NineColors.PageGround).statusBarsPadding().navigationBarsPadding().imePadding()) {
            // Bilah atas
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(NineIcons.Close, "Tutup", tint = NineColors.PrimaryText) }
                Column(Modifier.weight(1f)) {
                    Text(target.name, style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val vLabel = if (versions.size > 1) " · v" + ((versions.indexOfFirst { it.id == selected }.takeIf { it >= 0 } ?: versions.lastIndex) + 1) else ""
                    Text(
                        kindLabel(kind, target) + (if (pageInfo.isNotBlank()) " · $pageInfo" else "") + vLabel,
                        style = MaterialTheme.typography.labelSmall, color = NineColors.TertiaryText, maxLines = 1
                    )
                }
                if (file != null) IconButton(onClick = { openWith(Intent.ACTION_SEND) }) { Icon(NineIcons.Share, "Bagikan", tint = NineColors.SecondaryText) }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(NineIcons.More, "Lainnya", tint = NineColors.SecondaryText) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (file != null) {
                            DropdownMenuItem(text = { Text("Unduh") }, leadingIcon = { Icon(NineIcons.Download, null) }, onClick = {
                                menu = false
                                scope.launch { downloadUrl()?.let { u -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } }
                            })
                            DropdownMenuItem(text = { Text("Buka di aplikasi lain") }, leadingIcon = { Icon(NineIcons.File, null) }, onClick = { menu = false; openWith(Intent.ACTION_VIEW) })
                            DropdownMenuItem(text = { Text("Salin link unduh") }, leadingIcon = { Icon(NineIcons.Copy, null) }, onClick = {
                                menu = false
                                scope.launch { downloadUrl()?.let { clipboard.setText(AnnotatedString(it)); notice = "Link disalin" } }
                            })
                            DropdownMenuItem(text = { Text("Sebut di chat") }, leadingIcon = { Icon(NineIcons.Chat, null) }, onClick = {
                                menu = false; ask = "`/work/${file.path}` "
                            })
                            if (kind == FileCanvas.Kind.HTML) DropdownMenuItem(text = { Text("Terbitkan sebagai website") }, leadingIcon = { Icon(NineIcons.Upload, null) }, onClick = {
                                menu = false
                                val folder = file.path.substringBeforeLast('/', ".")
                                onAsk("Terbitkan folder `/work/$folder` sebagai website (publish_preview) dan kirim link-nya.")
                                onDismiss()
                            })
                        } else {
                            val url = (target as CanvasTarget.WebPage).url
                            DropdownMenuItem(text = { Text("Buka di browser") }, leadingIcon = { Icon(NineIcons.Share, null) }, onClick = {
                                menu = false; runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                            })
                            DropdownMenuItem(text = { Text("Salin link") }, leadingIcon = { Icon(NineIcons.Copy, null) }, onClick = { menu = false; clipboard.setText(AnnotatedString(url)) })
                        }
                        DropdownMenuItem(text = { Text("Muat ulang") }, leadingIcon = { Icon(NineIcons.Refresh, null) }, onClick = { menu = false; reload++ })
                    }
                }
            }

            // Pilihan versi
            if (versions.size > 1) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val fmt = remember { SimpleDateFormat("HH:mm", Locale("id")) }
                    versions.forEachIndexed { i, v ->
                        val on = (selected ?: versions.last().id) == v.id
                        Text(
                            "v${i + 1} · ${fmt.format(Date(v.time * 1000))}" + if (i == versions.lastIndex) " (terbaru)" else "",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (on) NineColors.InverseText else NineColors.SecondaryText,
                            modifier = Modifier.background(if (on) NineColors.PrimaryText else NineColors.Elevated, Radius.Pill)
                                .clickable { selected = if (i == versions.lastIndex) null else v.id; pageInfo = "" }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            notice?.let {
                LaunchedEffect(it) { delay(2500); notice = null }
                Text(it, style = MaterialTheme.typography.labelMedium, color = NineColors.SecondaryText, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
            }

            // Isi
            Box(Modifier.weight(1f).fillMaxWidth()) {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalCanvasActions provides CanvasActions(retry = { reload++ }, openOutside = { openWith(Intent.ACTION_VIEW) })
                ) {
                when {
                    file == null -> WebContent((target as CanvasTarget.WebPage).url, null, reload)
                    kind == FileCanvas.Kind.DOC -> PdfContent(api, file, selected, reload) { pageInfo = it }
                    kind == FileCanvas.Kind.HTML -> if (selected == null && liveUrl != null) WebContent(liveUrl!!, null, reload)
                        else HtmlVersion(api, file, selected, liveUrl, reload)
                    kind == FileCanvas.Kind.IMAGE -> ImageContent(api, file, selected, reload)
                    kind == FileCanvas.Kind.MEDIA -> MediaContent { downloadUrl() }
                    kind == FileCanvas.Kind.OTHER -> OtherContent(file) { openWith(Intent.ACTION_VIEW) }
                    else -> TextContent(api, file, kind, selected, reload)
                }
                }
            }

            // Minta ubah → dikirim ke agent bersama konteks file; kanvas diperbarui sendiri saat file berubah.
            if (file != null) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)
                        .background(NineColors.Elevated, RoundedCornerShape(24.dp)).padding(start = 18.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(Modifier.weight(1f).padding(vertical = 12.dp)) {
                        if (ask.isEmpty()) Text(
                            if (busy) "Agent sedang bekerja… kanvas diperbarui otomatis" else "Minta ubah file ini…",
                            style = MaterialTheme.typography.bodyLarge, color = NineColors.FaintText, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                        androidx.compose.foundation.text.BasicTextField(
                            value = ask, onValueChange = { ask = it }, maxLines = 4,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = NineColors.PrimaryText),
                            cursorBrush = androidx.compose.ui.graphics.SolidColor(NineColors.PrimaryText),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    IconButton(enabled = ask.isNotBlank(), onClick = {
                        val text = ask.trim()
                        onAsk("Ubah file `/work/${file.path}` (sedang saya lihat di kanvas): $text\n" +
                            "Edit file yang sama (jangan buat file/website baru), lalu cek hasilnya dengan read_file.")
                        ask = ""
                        askedAt = System.currentTimeMillis()
                        notice = "Dikirim ke agent — kanvas akan diperbarui saat file berubah"
                    }) { Icon(NineIcons.Send, "Kirim", tint = if (ask.isNotBlank()) NineColors.PrimaryText else NineColors.FaintText) }
                }
            }
        }
    }
}

private fun kindLabel(k: FileCanvas.Kind, t: CanvasTarget): String = when {
    t is CanvasTarget.WebPage -> "Website"
    else -> when (k) {
        FileCanvas.Kind.DOC -> when (FileCanvas.ext(t.name)) {
            "pdf" -> "PDF"; "xlsx", "xls", "ods" -> "Spreadsheet"; "pptx", "ppt", "odp" -> "Slide"; else -> "Dokumen"
        }
        FileCanvas.Kind.IMAGE -> "Gambar"
        FileCanvas.Kind.HTML -> "Halaman web · pratinjau pribadi"
        FileCanvas.Kind.MARKDOWN -> "Markdown"
        FileCanvas.Kind.CSV -> "Tabel"
        FileCanvas.Kind.MEDIA -> "Media"
        FileCanvas.Kind.TEXT -> "Kode / teks"
        FileCanvas.Kind.OTHER -> "File"
    }
}

@Composable
private fun Loading(text: String) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        CircularProgressIndicator(Modifier.size(28.dp), color = NineColors.SecondaryText, strokeWidth = 2.dp)
        Spacer(Modifier.height(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
    }
}

@Composable
private fun ErrorBox(msg: String) {
    val actions = LocalCanvasActions.current
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(NineIcons.Alert, null, tint = NineColors.StatusError)
        Spacer(Modifier.height(8.dp))
        Text(msg, style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        if (actions != null) {
            Spacer(Modifier.height(16.dp))
            com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                com.ninedroid.app.ui.components.SecondaryButton("Coba lagi", onClick = actions.retry)
                PrimaryButton("Buka di aplikasi lain", onClick = actions.openOutside)
            }
        }
    }
}

private class CanvasActions(val retry: () -> Unit, val openOutside: () -> Unit)

private val LocalCanvasActions = androidx.compose.runtime.staticCompositionLocalOf<CanvasActions?> { null }

private fun rawQuery(f: CanvasTarget.WsFile, v: String?) = buildMap { put("ws", f.ws); put("path", f.path); v?.let { put("v", it) } }

// ---------------------------------------------------------------- PDF & Office (dirender di HP)

private class PdfDoc(val file: File) {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = PdfRenderer(pfd)
    val lock = Mutex()
    fun close() { runCatching { renderer.close(); pfd.close() } }
}

@Composable
private fun PdfContent(api: RunnerApi, f: CanvasTarget.WsFile, v: String?, reload: Int, onPage: (String) -> Unit) {
    val context = LocalContext.current
    val state by produceState<Result<PdfDoc>?>(null, f, v, reload) {
        value = null
        value = runCatching {
            val bytes = api.bytes("/api/render", rawQuery(f, v))
            withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "canvas").apply { mkdirs() }
                dir.listFiles()?.sortedBy { it.lastModified() }?.dropLast(10)?.forEach { it.delete() }
                val out = File(dir, "${(f.ws + f.path + v + reload).hashCode().toUInt()}-${System.nanoTime()}.pdf").apply { writeBytes(bytes) }
                PdfDoc(out)
            }
        }
    }
    val doc = state
    when {
        doc == null -> Loading(if (FileCanvas.ext(f.name) == "pdf") "Memuat PDF…" else "Menyiapkan pratinjau dokumen…")
        doc.isFailure -> ErrorBox(doc.exceptionOrNull()?.message ?: "Gagal memuat dokumen")
        else -> {
            val pdf = doc.getOrThrow()
            DisposableEffect(pdf) { onDispose { pdf.close() } }
            val count = pdf.renderer.pageCount
            val list = rememberLazyListState()
            val current by remember { derivedStateOf { list.firstVisibleItemIndex + 1 } }
            LaunchedEffect(current, count) { onPage("$current/$count") }
            var zoomPage by remember { mutableStateOf<Bitmap?>(null) }
            LazyColumn(
                state = list, modifier = Modifier.fillMaxSize().background(NineColors.Surface),
                contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                items(count) { i -> PdfPage(pdf, i) { zoomPage = it } }
            }
            zoomPage?.let { ZoomDialog(it) { zoomPage = null } }
        }
    }
}

@Composable
private fun PdfPage(pdf: PdfDoc, index: Int, onZoom: (Bitmap) -> Unit) {
    val ratio = remember(pdf, index) {
        runCatching { pdf.renderer.openPage(index).use { it.height.toFloat() / it.width } }.getOrDefault(1.414f)
    }
    val bmp by produceState<Bitmap?>(null, pdf, index) {
        value = withContext(Dispatchers.Default) {
            pdf.lock.withLock {
                runCatching {
                    pdf.renderer.openPage(index).use { page ->
                        val w = 1440
                        val h = (w * page.height.toFloat() / page.width).toInt().coerceAtMost(4000)
                        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                            it.eraseColor(AColor.WHITE)
                            page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    }
                }.getOrNull()
            }
        }
    }
    Box(
        Modifier.fillMaxWidth().aspectRatio(1f / ratio).background(Color.White, RoundedCornerShape(4.dp))
            .border(1.dp, NineColors.Hairline, RoundedCornerShape(4.dp))
            .pointerInput(bmp) { detectTapGestures(onDoubleTap = { bmp?.let(onZoom) }, onTap = { bmp?.let(onZoom) }) },
        contentAlignment = Alignment.Center
    ) {
        bmp?.let { Image(it.asImageBitmap(), "Halaman ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            ?: CircularProgressIndicator(Modifier.size(22.dp), color = Color.Gray, strokeWidth = 2.dp)
    }
}

@Composable
private fun ZoomDialog(bmp: Bitmap, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            ZoomableImage(bmp)
            IconButton(onClick = onDismiss, modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding()) {
                Icon(NineIcons.Close, "Tutup", tint = Color.White)
            }
        }
    }
}

@Composable
private fun ZoomableImage(bmp: Bitmap) {
    var scale by remember { mutableFloatStateOf(1f) }
    var ox by remember { mutableFloatStateOf(0f) }
    var oy by remember { mutableFloatStateOf(0f) }
    val tf = rememberTransformableState { z, pan, _ ->
        scale = (scale * z).coerceIn(1f, 6f)
        if (scale == 1f) { ox = 0f; oy = 0f } else { ox += pan.x; oy += pan.y }
    }
    Image(
        bmp.asImageBitmap(), null,
        Modifier.fillMaxSize().transformable(tf)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (scale > 1f) { scale = 1f; ox = 0f; oy = 0f } else scale = 2.5f }) }
            .graphicsLayer(scaleX = scale, scaleY = scale, translationX = ox, translationY = oy),
        contentScale = ContentScale.Fit
    )
}

private inline fun <T> PdfRenderer.Page.use(block: (PdfRenderer.Page) -> T): T = try { block(this) } finally { close() }

// ---------------------------------------------------------------- Gambar, teks, web, media

@Composable
private fun ImageContent(api: RunnerApi, f: CanvasTarget.WsFile, v: String?, reload: Int) {
    val bmp by produceState<Result<Bitmap>?>(null, f, v, reload) {
        value = null
        value = runCatching {
            val b = api.bytes("/api/raw", rawQuery(f, v))
            withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(b, 0, b.size) } ?: error("Gambar tidak bisa dibaca")
        }
    }
    when (val r = bmp) {
        null -> Loading("Memuat gambar…")
        else -> r.fold({ Box(Modifier.fillMaxSize().background(Color.Black)) { ZoomableImage(it) } }, { ErrorBox(it.message ?: "Gagal") })
    }
}

@Composable
private fun TextContent(api: RunnerApi, f: CanvasTarget.WsFile, kind: FileCanvas.Kind, v: String?, reload: Int) {
    val text by produceState<Result<String>?>(null, f, v, reload) {
        value = null
        value = runCatching {
            val b = api.bytes("/api/raw", rawQuery(f, v))
            if (b.take(4000).any { it == 0.toByte() }) error("File biner — pakai ⋯ → Buka di aplikasi lain")
            val s = String(b, Charsets.UTF_8)
            if (s.length > 150_000) s.take(150_000) + "\n…(terpotong — unduh untuk versi lengkap)" else s
        }
    }
    when (val r = text) {
        null -> Loading("Memuat…")
        else -> r.fold({ s ->
            SelectionContainer {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
                    when (kind) {
                        FileCanvas.Kind.MARKDOWN -> MarkdownText(s)
                        FileCanvas.Kind.CSV -> MarkdownText(csvToMarkdown(s, if (FileCanvas.ext(f.name) == "tsv") '\t' else ','))
                        else -> CodeBlock(FileCanvas.ext(f.name).ifBlank { "text" }, s)
                    }
                }
            }
        }, { ErrorBox(it.message ?: "Gagal") })
    }
}

private fun csvToMarkdown(s: String, sep: Char): String {
    fun cells(line: String): List<String> {
        val out = mutableListOf<String>(); val cur = StringBuilder(); var q = false
        for (c in line) when {
            c == '"' -> q = !q
            c == sep && !q -> { out += cur.toString(); cur.clear() }
            else -> cur.append(c)
        }
        out += cur.toString()
        return out.map { it.trim().replace("|", "\\|") }
    }
    val rows = s.lines().filter { it.isNotBlank() }.take(301).map(::cells)
    if (rows.isEmpty()) return "_(kosong)_"
    val n = rows.maxOf { it.size }
    fun row(r: List<String>) = "| " + (0 until n).joinToString(" | ") { r.getOrElse(it) { "" } } + " |"
    val more = s.lines().count { it.isNotBlank() } - rows.size
    return buildString {
        appendLine(row(rows[0])); appendLine("|" + " --- |".repeat(n))
        rows.drop(1).forEach { appendLine(row(it)) }
        if (more > 0) append("\n_…$more baris lagi — unduh untuk versi lengkap_")
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebContent(url: String?, html: String?, reload: Int, baseUrl: String? = null) {
    var loading by remember(url, html) { mutableStateOf(true) }
    Box(Modifier.fillMaxSize()) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, u: String?) { loading = false }
                    }
                }
            },
            update = { w ->
                val key = "$url|${html?.hashCode()}|$reload"
                if (w.tag != key) {
                    w.tag = key
                    if (html != null) w.loadDataWithBaseURL(baseUrl, html, "text/html", "utf-8", null) else url?.let { w.loadUrl(it) }
                }
            },
            onRelease = { it.destroy() },
            modifier = Modifier.fillMaxSize()
        )
        if (loading) CircularProgressIndicator(Modifier.align(Alignment.Center).size(26.dp), color = NineColors.SecondaryText, strokeWidth = 2.dp)
    }
}

@Composable
private fun HtmlVersion(api: RunnerApi, f: CanvasTarget.WsFile, v: String?, live: String?, reload: Int) {
    val html by produceState<Result<String>?>(null, f, v, reload) {
        value = null
        value = runCatching { String(api.bytes("/api/raw", rawQuery(f, v)), Charsets.UTF_8) }
    }
    when (val r = html) {
        null -> Loading("Memuat halaman…")
        else -> r.fold({ WebContent(null, it, reload, live?.substringBeforeLast('/')?.plus("/")) }, { ErrorBox(it.message ?: "Gagal") })
    }
}

@Composable
private fun MediaContent(url: suspend () -> String?) {
    val src by produceState<String?>(null) { value = url() }
    val u = src ?: return Loading("Menyiapkan pemutar…")
    AndroidView(
        factory = { ctx ->
            VideoView(ctx).apply {
                val mc = MediaController(ctx)
                mc.setAnchorView(this)
                setMediaController(mc)
                setVideoURI(Uri.parse(u))
                setOnPreparedListener { start(); mc.show(0) }
            }
        },
        onRelease = { it.stopPlayback() },
        modifier = Modifier.fillMaxSize().background(Color.Black)
    )
}

@Composable
private fun OtherContent(f: CanvasTarget.WsFile, openWith: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(NineIcons.File, null, tint = NineColors.SecondaryText, modifier = Modifier.size(40.dp))
        Spacer(Modifier.height(10.dp))
        Text(f.name, style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
        Text("Jenis file ini belum bisa dipratinjau di kanvas.", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
        Spacer(Modifier.height(14.dp))
        PrimaryButton("Buka di aplikasi lain", onClick = openWith)
    }
}

// ---------------------------------------------------------------- Thumbnail di kartu hasil kerja

@Composable
fun CanvasThumb(f: CanvasTarget.WsFile, modifier: Modifier = Modifier) {
    val api = (LocalContext.current.applicationContext as NineDroidApplication).container.runnerApi
    val bmp by produceState<Bitmap?>(null, f) { value = FileCanvas.thumbnail(api, f) }
    Box(
        modifier.size(width = 44.dp, height = 56.dp).background(Color.White, RoundedCornerShape(4.dp))
            .border(1.dp, NineColors.Hairline, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center
    ) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter) }
            ?: Icon(NineIcons.File, null, tint = Color.Gray, modifier = Modifier.size(18.dp))
    }
}
