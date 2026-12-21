package com.ninedroid.app.ui.screens.chat

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ninedroid.app.ui.components.IconBadge
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/**
 * Playground: alat interaktif satu layar (kontrol + pratinjau langsung + "Kirim ke agent"), seperti plugin Playground Claude Code.
 * Template bawaan ada di assets/playground; agent juga bisa membuatnya (kanvas type=playground) dengan data dari proyek.
 */
object Playground {
    data class Template(val id: String, val title: String, val desc: String, val icon: ImageVector, val draft: String? = null)

    /** Langsung dipakai, tanpa data proyek. */
    val direct = listOf(
        Template("studio", "Desain dari teks", "Tulis keinginanmu → 3 variasi desain lengkap, ketuk bagian untuk diubah", NineIcons.Sparkle),
        Template("design", "Penyetel komponen", "Warna, sudut, jarak, font komponen → kode Compose", NineIcons.Edit),
        Template("palette", "Palet & tema", "Palet dari satu warna + cek kontras → kode tema", NineIcons.Eye),
        Template("regex", "Regex · JSON · cURL", "Uji pola, jelajahi JSON, rakit permintaan API", NineIcons.Terminal),
        Template("brandkit", "Brand kit", "11 gaya siap pakai: warna, font, sudut, ikon → dipasang ke proyek", NineIcons.Star),
        Template("typography", "Tipografi", "Pasangan font asli, ukuran & jarak baris → Typography Compose", NineIcons.Edit),
        Template("icon", "Ikon & splash", "Rancang ikon aplikasi, lihat di layar utama, ekspor PNG", NineIcons.Image),
        Template("easing", "Kurva animasi", "Atur kurva & pegas → kode animasi Compose", NineIcons.Pulse),
        Template("schedule", "Jadwal visual", "Pilih hari & jam, lihat 5 waktu berikutnya", NineIcons.History),
        Template("flow", "Alur aplikasi", "Susun layar & panah → Mermaid → dibuatkan agent", NineIcons.Branch),
        Template("wireframe", "Wireframe layar", "Susun komponen di bingkai HP → layar Compose", NineIcons.Menu),
        Template("form", "Pembuat formulir", "Kolom isian, pratinjau, ekspor HTML", NineIcons.Edit),
        Template("chatfmt", "Format pesan WA/Telegram", "Tulis dengan format, lihat persis tampilannya", NineIcons.Chat),
    )

    /** Butuh data dari proyek/agent: mengetuknya menyiapkan permintaan di kolom chat. */
    val fromProject = listOf(
        Template("concept", "Peta konsep belajar", "Peta materi interaktif, tandai yang belum paham", NineIcons.Star, "Buat playground peta konsep tentang "),
        Template("review-doc", "Review dokumen", "Saran perbaikan diterima/ditolak, lalu diterapkan", NineIcons.File, "Buat playground review dokumen untuk file "),
        Template("diff", "Review perubahan kode", "Diff baris per baris + komentar", NineIcons.Swap, "Buat playground review perubahan kode terakhir di proyek ini"),
        Template("codemap", "Peta kode proyek", "File & hubungannya, ketuk untuk membuka", NineIcons.Folder, "Buat playground peta kode proyek ini"),
        Template("chart", "Grafik dari CSV", "Pilih kolom & jenis grafik, ekspor PNG", NineIcons.Pulse, "Buat playground grafik dari file CSV "),
        Template("font-pairs", "Pasangan font untuk proyek", "Agent mengusulkan 3–4 pasangan sesuai suasana aplikasi", NineIcons.Edit,
            "Usulkan 4 pasangan font (fonts action=pairs) yang cocok untuk aplikasi "),
        Template("ui-kit", "Komponen & layar siap pakai", "Komponen Compose + layar login/toko/profil… sesuai brand", NineIcons.Menu,
            "Pasang komponen UI dan template layar (ui_kit) sesuai brand kit untuk proyek "),
        Template("icon-concepts", "Konsep ikon aplikasi", "Agent membuat 2–4 konsep, kamu pilih, lalu dipoles & dipasang", NineIcons.Image,
            "Buatkan 3 konsep ikon aplikasi (make_app_icon action=concepts) untuk aplikasi "),
        Template("responsive", "Uji responsif website", "HP, tablet, desktop berdampingan — tanpa terbit", NineIcons.Server, "Buat playground uji responsif untuk website di folder "),
    )

    private val all get() = direct + fromProject

    data class Open(val template: String, val title: String, val dataJson: String = "{}", val ws: String? = null)

    val open = MutableStateFlow<Open?>(null)
    val studio = MutableStateFlow(false)

    fun title(id: String) = all.firstOrNull { it.id == id }?.title ?: "Playground"

    /** Isi kanvas type=playground: {"template": "...", "data": {...}}. */
    fun fromCanvas(title: String, content: String?): Open? = runCatching {
        val o = kotlinx.serialization.json.Json.parseToJsonElement(content.orEmpty()).jsonObject
        val tpl = o["template"]?.jsonPrimitive?.contentOrNull ?: "custom"
        val data = o["data"] as? JsonObject ?: JsonObject(emptyMap())
        Open(tpl, title.ifBlank { title(tpl) }, data.toString(), (data["root"] as? JsonPrimitive)?.contentOrNull)
    }.getOrNull()

    internal fun page(context: Context, o: Open): String {
        val data = o.dataJson.replace("</", "<\\/")
        val boot = "<script>window.PG_DATA=$data;window.PG_TITLE=${JsonPrimitive(o.title).toString().replace("</", "<\\/")};</script>"
        return if (o.template == "custom") {
            val html = runCatching {
                (kotlinx.serialization.json.Json.parseToJsonElement(o.dataJson).jsonObject["html"] as? JsonPrimitive)?.contentOrNull
            }.getOrNull().orEmpty().ifBlank { "<p style='color:#999;font-family:sans-serif'>Playground kosong.</p>" }
            val inject = "$boot<script src=\"pg.js\"></script>"
            val i = html.indexOf("<head>", ignoreCase = true)
            if (i >= 0) html.substring(0, i + 6) + inject + html.substring(i + 6) else inject + html
        } else {
            val html = context.assets.open("playground/${o.template}.html").bufferedReader().use { it.readText() }
            // Brand kit: daftar kit dibawa aplikasi (sama dengan yang ada di VPS), jadi bisa dibuka tanpa internet.
            val withKits = if (o.template == "brandkit" && !o.dataJson.contains("\"kits\"")) {
                val kits = context.assets.open("playground/brandkits.json").bufferedReader().use { it.readText() }
                "<script>window.PG_DATA={\"kits\":${kits.replace("</", "<\\/")}};window.PG_TITLE=\"Brand kit\";</script>"
            } else boot
            html.replaceFirst("<head>", "<head>$withKits")
        }
    }
}

/** Cache font untuk playground (diunduh sekali dari VPS lewat /api/font). Dipanggil dari thread WebView. */
internal object PlaygroundFonts {
    private val failed = java.util.Collections.synchronizedSet(HashSet<String>())

    fun get(context: Context, family: String, weight: String): ByteArray? {
        val key = (family + "-" + weight).replace(Regex("[^A-Za-z0-9-]"), "_")
        if (key in failed) return null
        val f = File(context.cacheDir, "pgfonts/$key.ttf")
        if (f.isFile && f.length() > 0) return runCatching { f.readBytes() }.getOrNull()
        val api = (context.applicationContext as com.ninedroid.app.NineDroidApplication).container.runnerApi
        return runCatching {
            kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeout(20_000) { api.bytes("/api/font", mapOf("family" to family, "weight" to weight)) }
            }
        }.onSuccess { b -> f.parentFile?.mkdirs(); runCatching { f.writeBytes(b) } }
            .onFailure { failed += key }
            .getOrNull()
    }
}

/** Jembatan JS → aplikasi. Semua dipanggil dari thread WebView, jadi dipindah ke main thread. */
private class PgBridge(
    private val context: Context,
    private val onSend: (String) -> Unit,
    private val onOpenFile: (String) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())

    @JavascriptInterface
    fun send(text: String) { main.post { onSend(text.take(20_000)) } }

    @JavascriptInterface
    fun copy(text: String) {
        main.post {
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("9droid", text))
        }
    }

    @JavascriptInterface
    fun share(name: String, mime: String, b64: String) {
        main.post {
            runCatching {
                val dir = File(context.cacheDir, "share").apply { mkdirs() }
                val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80).ifBlank { "playground" }
                val out = File(dir, safe).apply { writeBytes(Base64.decode(b64, Base64.DEFAULT)) }
                val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", out)
                val intent = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                context.startActivity(Intent.createChooser(intent, "Simpan / bagikan $safe").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    @JavascriptInterface
    fun openFile(path: String) { main.post { onOpenFile(path) } }
}

/** Dipasang sekali di layar chat. */
@Composable
fun PlaygroundHost(onSend: (String) -> Unit) {
    val o by Playground.open.collectAsState()
    o?.let { PlaygroundDialog(it, onSend, onDismiss = { Playground.open.value = null }) }
}

@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
private fun PlaygroundDialog(o: Open, onSend: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var reload by remember { mutableStateOf(0) }
    var confirm by remember { mutableStateOf<String?>(null) }
    val custom = o.template == "custom"
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Column(Modifier.fillMaxSize().background(NineColors.PageGround).statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onDismiss) { Icon(NineIcons.Close, "Tutup", tint = NineColors.PrimaryText) }
                Column(Modifier.weight(1f)) {
                    Text(o.title, style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("Playground" + if (custom) " · buatan agent" else "", style = MaterialTheme.typography.labelSmall, color = NineColors.TertiaryText)
                }
                IconButton(onClick = { reload++ }) { Icon(NineIcons.Refresh, "Muat ulang", tint = NineColors.SecondaryText) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            setBackgroundColor(android.graphics.Color.parseColor("#0B0B0D"))
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            webChromeClient = WebChromeClient()
                            webViewClient = object : WebViewClient() {
                                // Font asli untuk pratinjau: https://pg.fonts/<keluarga>/<ketebalan> → diambil dari VPS (disimpan di cache).
                                override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest): android.webkit.WebResourceResponse? {
                                    val u = request.url
                                    if (u.host != "pg.fonts") return null
                                    val seg = u.pathSegments
                                    val bytes = if (seg.size >= 2) PlaygroundFonts.get(ctx, seg[0], seg[1]) else null
                                    val headers = mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "max-age=86400")
                                    return if (bytes != null) android.webkit.WebResourceResponse("font/ttf", null, 200, "OK", headers, java.io.ByteArrayInputStream(bytes))
                                    else android.webkit.WebResourceResponse("text/plain", null, 404, "Not Found", headers, java.io.ByteArrayInputStream(ByteArray(0)))
                                }

                                // Link di dalam playground dibuka di browser, bukan menggantikan playground.
                                override fun shouldOverrideUrlLoading(view: WebView, request: android.webkit.WebResourceRequest): Boolean {
                                    if (!request.isForMainFrame) return false
                                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    return true
                                }
                            }
                            addJavascriptInterface(
                                PgBridge(
                                    ctx,
                                    onSend = { text ->
                                        // Playground buatan agent bisa berisi apa saja: kirim hanya setelah pengguna setuju.
                                        if (custom) confirm = text else { onSend(text); onDismiss() }
                                    },
                                    onOpenFile = { path -> FileCanvas.show(o.ws ?: "default", path) }
                                ),
                                "NineDroid"
                            )
                        }
                    },
                    update = { w ->
                        val key = "${o.hashCode()}|$reload"
                        if (w.tag != key) {
                            w.tag = key
                            val html = runCatching { Playground.page(context, o) }.getOrElse { "<p style='color:#e5383b'>Playground tidak ditemukan: ${o.template}</p>" }
                            w.loadDataWithBaseURL("file:///android_asset/playground/", html, "text/html", "utf-8", null)
                        }
                    },
                    onRelease = { it.removeJavascriptInterface("NineDroid"); it.destroy() },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }
        confirm?.let { text ->
            AlertDialog(
                onDismissRequest = { confirm = null },
                title = { Text("Kirim ke agent?") },
                text = { Text(text.take(1200), modifier = Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = { TextButton(onClick = { confirm = null; onSend(text); onDismiss() }) { Text("Kirim") } },
                dismissButton = { TextButton(onClick = { confirm = null }) { Text("Batal") } }
            )
        }
    }
}

private typealias Open = Playground.Open

/** Peluncur dari menu ＋. [onDraft] menaruh permintaan di kolom chat untuk template yang butuh data proyek. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaygroundSheet(onDismiss: () -> Unit, onDraft: (String) -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = NineColors.PageGround) {
        Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
            Text("Playground", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
            Text("Alat interaktif: atur, lihat hasilnya langsung, lalu kirim ke agent.", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
            Spacer(Modifier.height(14.dp))
            Section("Langsung pakai")
            Playground.direct.forEach { t -> PgRow(t.icon, t.title, t.desc) { Playground.open.value = Open(t.id, t.title); onDismiss() } }
            PgRow(NineIcons.Bolt, "Ekspresi maskot", "Pilih ekspresi robot untuk tiap keadaan agent") { Playground.studio.value = true; onDismiss() }
            Spacer(Modifier.height(14.dp))
            Section("Dari proyek · disiapkan agent")
            Playground.fromProject.forEach { t -> PgRow(t.icon, t.title, t.desc) { onDraft(t.draft.orEmpty()); onDismiss() } }
            PgRow(NineIcons.Plus, "Playground sendiri…", "Minta agent membuat alat interaktif untuk apa saja") {
                onDraft("Buatkan playground interaktif untuk "); onDismiss()
            }
        }
    }
}

@Composable
private fun Section(t: String) {
    Text(t, style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText, modifier = Modifier.padding(bottom = 6.dp))
}

@Composable
private fun PgRow(icon: ImageVector, title: String, desc: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 3.dp).background(NineColors.Elevated, Radius.Panel).pressable(onClick = onClick).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconBadge(icon, size = 34.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp))
    }
}
