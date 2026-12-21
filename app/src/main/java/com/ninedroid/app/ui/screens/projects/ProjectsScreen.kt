package com.ninedroid.app.ui.screens.projects

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.data.repository.ProjectsRepository
import com.ninedroid.app.domain.attachments.Attachment
import com.ninedroid.app.domain.attachments.AttachmentJson
import com.ninedroid.app.domain.attachments.AttachmentKind
import com.ninedroid.app.system.ApkInstaller
import com.ninedroid.app.system.SharedInbox
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.HtmlPreviewDialog
import com.ninedroid.app.ui.components.ImageViewer
import com.ninedroid.app.ui.components.ScreenHeader
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.SoftTextField
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.ui.screens.chat.installApkMessage
import com.ninedroid.app.ui.screens.settings.GalleryThumb
import com.ninedroid.app.ui.screens.settings.ProjectCard
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.launch
import com.ninedroid.app.domain.runner.str
import java.io.File

/** Tab Proyek: semua hasil kerja — aplikasi Android, website, dan gambar. */
@Composable
fun ProjectsScreen(onOpenChat: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as NineDroidApplication).container
    var tab by remember { mutableIntStateOf(0) }
    var version by remember { mutableIntStateOf(0) }
    val projects = remember(version) { container.projectsRepository.all() }

    // Proyek yang jenisnya belum diketahui: tebak dari isi repo (gradle → aplikasi, index.html → website).
    LaunchedEffect(version) {
        val unknown = projects.filter { it.type.isBlank() }
        if (unknown.isEmpty()) return@LaunchedEffect
        val token = runCatching { container.gitHubFiles.token() }.getOrNull() ?: return@LaunchedEffect
        var changed = false
        unknown.forEach { p ->
            val type = runCatching {
                container.gitHubFiles.detectType(token, container.gitHubFiles.resolveRepo(token, p.repo))
            }.getOrDefault("")
            if (type.isNotBlank()) {
                container.projectsRepository.setType(p.repo, type)
                changed = true
            }
        }
        if (changed) version++
    }

    val scope = rememberCoroutineScope()

    /** Buka chat milik proyek; bila belum ada, buat sesi baru dan kaitkan ke proyek. */
    fun continueInChat(p: ProjectsRepository.Project, web: Boolean, ask: String? = null) {
        val agentName = if (web) "Web Builder" else "Android Builder"
        scope.launch {
            val existing = p.sessionId.takeIf { it.isNotBlank() }?.let { container.chatRepository.getSession(it) }
            val sessionId = existing?.id ?: run {
                val agent = container.agentRepository.getAll().firstOrNull { it.name.equals(agentName, true) }
                    ?: container.agentRepository.getAll().firstOrNull { it.isDefault }
                val created = container.chatRepository.createSession(
                    "${if (web) "🌐" else "📱"} ${p.appName.ifBlank { p.repo.substringAfter('/') }}",
                    agent?.id
                )
                container.projectsRepository.setSession(p.repo, created.id)
                created.id
            }
            container.sharedInbox.post(
                SharedInbox.Payload(
                    text = ask ?: if (existing == null) "Lanjutkan proyek ${p.repo}: " else null,
                    agentName = agentName,
                    sessionId = sessionId
                )
            )
            onOpenChat()
        }
    }

    var query by remember { mutableStateOf("") }
    var byName by remember { mutableStateOf(false) }
    val shown = remember(projects, query, byName) {
        projects
            .filter { query.isBlank() || it.repo.contains(query, true) || it.appName.contains(query, true) }
            .let { l -> if (byName) l.sortedBy { it.appName.ifBlank { it.repo.substringAfter('/') }.lowercase() } else l.sortedByDescending { it.createdAt } }
    }
    val appCount = projects.count { it.type != "web" }
    val webCount = projects.count { it.type == "web" }

    var historyOf by remember { mutableStateOf<ProjectsRepository.Project?>(null) }
    historyOf?.let { p ->
        VersionHistory(p, onDismiss = { historyOf = null }, onRestore = { sha, msg ->
            historyOf = null
            continueInChat(
                p, web = p.type == "web",
                ask = "Kembalikan repo ${p.repo} ke versi commit $sha (\"$msg\"): buat commit baru yang membatalkan perubahan setelahnya " +
                    "(jangan hapus riwayat/force-push), lalu build/publikasikan ulang dan pastikan berhasil."
            )
        })
    }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(title = "Proyek", subtitle = "Aplikasi, website & gambar buatan agent")
        if (tab != 2 && projects.size > 3) {
            Row(
                Modifier.padding(start = NineSpacing.ScreenH, end = NineSpacing.ScreenH, top = 10.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                SoftTextField(
                    value = query, onValueChange = { query = it }, label = "Cari proyek",
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                GhostButton(if (byName) "A–Z" else "Terbaru", onClick = { byName = !byName }, icon = NineIcons.Sliders)
            }
        }
        Row(
            Modifier
                .padding(horizontal = NineSpacing.ScreenH, vertical = 14.dp)
                .background(NineColors.Surface, Radius.Pill)
                .padding(4.dp)
        ) {
            listOf("Aplikasi" + if (appCount > 0) " $appCount" else "", "Website" + if (webCount > 0) " $webCount" else "", "Gambar").forEachIndexed { i, label ->
                val selected = tab == i
                Box(
                    Modifier
                        .weight(1f)
                        .background(if (selected) NineColors.InverseGround else androidx.compose.ui.graphics.Color.Transparent, Radius.Pill)
                        .pressable(scaleTo = 0.97f) { tab = i }
                        .padding(vertical = 10.dp),
                    contentAlignment = androidx.compose.ui.Alignment.Center
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge,
                        color = if (selected) NineColors.InverseText else NineColors.SecondaryText)
                }
            }
        }
        androidx.compose.runtime.CompositionLocalProvider(LocalStartChat provides onOpenChat) {
        when (tab) {
            0 -> AppsList(
                shown.filter { it.type != "web" },
                onChanged = { version++ },
                onContinue = { continueInChat(it, web = false) },
                onFix = { continueInChat(it, web = false, ask = "Build terakhir ${it.repo} gagal. Baca log error-nya lalu perbaiki sampai build berhasil.") },
                onHistory = { historyOf = it },
                onMove = { p ->
                    container.projectsRepository.setType(p.repo, "web")
                    version++
                }
            )
            1 -> WebsList(
                shown.filter { it.type == "web" },
                onHistory = { historyOf = it },
                onChanged = { version++ },
                onContinue = { continueInChat(it, web = true) },
                onMove = { p ->
                    container.projectsRepository.setType(p.repo, "android")
                    version++
                }
            )
            else -> ImagesGrid()
        }
        }
    }
}

/** Aksi "Mulai di Chat" untuk status kosong (diisi oleh [ProjectsScreen]). */
private val LocalStartChat = androidx.compose.runtime.staticCompositionLocalOf<() -> Unit> { {} }

@Composable
private fun EmptyHint(text: String) {
    val start = LocalStartChat.current
    Column(
        Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText)
        PrimaryButton("Mulai di Chat", icon = NineIcons.Chat, onClick = start)
    }
}

@Composable
private fun AppsList(
    projects: List<ProjectsRepository.Project>,
    onChanged: () -> Unit,
    onContinue: (ProjectsRepository.Project) -> Unit,
    onMove: (ProjectsRepository.Project) -> Unit,
    onFix: (ProjectsRepository.Project) -> Unit = {},
    onHistory: (ProjectsRepository.Project) -> Unit = {}
) {
    val context = LocalContext.current
    val container = (context.applicationContext as NineDroidApplication).container
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    val runs = remember { mutableStateMapOf<String, ApkInstaller.RunInfo?>() }
    var busy by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(projects) {
        projects.forEach { p ->
            if (!runs.containsKey(p.repo)) launch { runs[p.repo] = runCatching { container.apkInstaller.latestRun(p.repo) }.getOrNull() }
        }
    }
    if (projects.isEmpty()) {
        EmptyHint("Belum ada aplikasi. Di tab Chat, pilih \"Aplikasi Android\" lalu jelaskan aplikasi yang kamu mau.")
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = NineSpacing.ScreenH, end = NineSpacing.ScreenH, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(projects, key = { it.repo }) { p ->
            ProjectCard(
                p = p,
                run = runs[p.repo],
                loaded = runs.containsKey(p.repo),
                busy = busy == p.repo,
                onInstall = {
                    busy = p.repo
                    scope.launch {
                        val msg = installApkMessage(container, p.repo, null)
                        busy = null
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                },
                onOpenRepo = { uri.openUri("https://github.com/${p.repo}") },
                onOpenRun = { uri.openUri(runs[p.repo]?.url ?: "https://github.com/${p.repo}/actions") },
                onRemove = {
                    container.projectsRepository.remove(p.repo)
                    onChanged()
                },
                onContinue = { onContinue(p) },
                onMoveToWeb = { onMove(p) },
                onFix = { onFix(p) },
                onHistory = { onHistory(p) }
            )
        }
    }
}

@Composable
private fun WebsList(
    projects: List<ProjectsRepository.Project>,
    onHistory: (ProjectsRepository.Project) -> Unit = {},
    onChanged: () -> Unit,
    onContinue: (ProjectsRepository.Project) -> Unit,
    onMove: (ProjectsRepository.Project) -> Unit
) {
    var domainFor by remember { mutableStateOf<ProjectsRepository.Project?>(null) }
    domainFor?.let { DomainDialog(it, onDismiss = { domainFor = null }) }
    val context = LocalContext.current
    val container = (context.applicationContext as NineDroidApplication).container
    val uri = LocalUriHandler.current
    var preview by remember { mutableStateOf<String?>(null) }
    preview?.let { HtmlPreviewDialog(html = "", onDismiss = { preview = null }, url = it) }
    if (projects.isEmpty()) {
        EmptyHint("Belum ada website. Di tab Chat, pilih \"Website\" lalu jelaskan website yang kamu mau.")
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = NineSpacing.ScreenH, end = NineSpacing.ScreenH, bottom = 120.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(projects, key = { it.repo }) { p ->
            val site = p.siteUrl.ifBlank { "https://${p.repo.substringBefore('/')}.github.io/${p.repo.substringAfter('/')}/" }
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(NineColors.Surface, Radius.Panel)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(p.appName.ifBlank { p.repo.substringAfter('/') }, style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
                Text(site, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Pratinjau", icon = NineIcons.Eye, onClick = { preview = site })
                    GhostButton("Buka", onClick = { uri.openUri(site) }, icon = NineIcons.Share)
                }
                SecondaryButton("Lanjutkan di chat", icon = NineIcons.Chat, onClick = { onContinue(p) })
                GhostButton("Riwayat versi", onClick = { onHistory(p) }, icon = NineIcons.History, color = NineColors.SecondaryText)
                GhostButton("Pasang domain", onClick = { domainFor = p }, icon = NineIcons.Share, color = NineColors.SecondaryText)
                com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostButton("Repo", onClick = { uri.openUri("https://github.com/${p.repo}") }, icon = NineIcons.Share)
                    GhostButton("Hapus dari daftar", onClick = {
                        container.projectsRepository.remove(p.repo)
                        onChanged()
                    }, icon = NineIcons.Trash, color = NineColors.TertiaryText)
                }
                GhostButton("Ini aplikasi? Pindahkan", onClick = { onMove(p) }, icon = NineIcons.Swap, color = NineColors.TertiaryText)
            }
        }
    }
}

@Composable
private fun ImagesGrid() {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val images by produceState<List<Attachment>?>(initialValue = null) {
        value = container.chatRepository.generatedImageMessages()
            .flatMap { AttachmentJson.decode(it.attachmentsJson) }
            .filter { it.kind == AttachmentKind.IMAGE && File(it.path).exists() }
    }
    var open by remember { mutableStateOf<Attachment?>(null) }
    val list = images
    when {
        list == null -> Unit
        list.isEmpty() -> EmptyHint("Belum ada gambar. Di tab Chat, pilih \"Gambar\" lalu jelaskan gambar yang kamu mau.")
        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(110.dp),
            contentPadding = PaddingValues(start = NineSpacing.ScreenH, end = NineSpacing.ScreenH, bottom = 120.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(list, key = { it.id }) { a -> GalleryThumb(a) { open = a } }
        }
    }
    open?.let { ImageViewer(it, onDismiss = { open = null }) }
}


/** Riwayat versi proyek: 15 commit terakhir, dengan pilihan kembali ke salah satunya lewat agent. */
@Composable
private fun VersionHistory(p: ProjectsRepository.Project, onDismiss: () -> Unit, onRestore: (String, String) -> Unit) {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val uri = LocalUriHandler.current
    data class C(val sha: String, val msg: String, val date: String)
    val commits by produceState<List<C>?>(null) {
        value = runCatching {
            val token = container.gitHubApi.requireToken()
            val r = container.gitHubApi.call(token, "GET", "/repos/${p.repo}/commits?per_page=15")
            val arr = org.json.JSONArray(r.body)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val c = o.getJSONObject("commit")
                C(o.getString("sha").take(7), c.getString("message").lineSequence().first().take(90),
                    c.getJSONObject("author").optString("date").take(16).replace('T', ' '))
            }
        }.getOrDefault(emptyList())
    }
    val scope = rememberCoroutineScope()
    var hookMsg by remember { mutableStateOf<String?>(null) }
    com.ninedroid.app.ui.components.Sheet(
        title = "Riwayat versi",
        subtitle = p.appName.ifBlank { p.repo.substringAfter('/') } + " · ketuk versi untuk kembali ke sana",
        onDismiss = onDismiss
    ) {
        // Perbaikan otomatis: issue baru / build gagal di repo ini → agent VPS menyiapkan Pull Request.
        Column(Modifier.fillMaxWidth().background(NineColors.Surface, com.ninedroid.app.ui.theme.Radius.Panel).padding(14.dp)) {
            Text("Perbaikan otomatis", style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText)
            Text(
                hookMsg ?: "Saat ada issue baru atau build gagal di repo ini, agent VPS langsung menganalisis dan membuat Pull Request perbaikan (tidak di-merge otomatis).",
                style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
            )
            GhostButton("Aktifkan untuk repo ini", icon = NineIcons.Bolt, color = NineColors.SecondaryText, onClick = {
                hookMsg = "Memasang webhook…"
                scope.launch {
                    hookMsg = runCatching {
                        val info = container.runnerApi.rawCall("GET", "/api/hook/info", emptyMap(), null)
                        val url = info.str("url") ?: error("VPS belum tersambung")
                        val secret = info.str("secret") ?: error("VPS belum mendukung (jalankan 9runner update)")
                        val token = container.gitHubApi.requireToken()
                        val body = org.json.JSONObject()
                            .put("name", "web").put("active", true)
                            .put("events", org.json.JSONArray(listOf("issues", "workflow_run")))
                            .put("config", org.json.JSONObject().put("url", url).put("content_type", "json").put("secret", secret))
                        val r = container.gitHubApi.call(token, "POST", "/repos/${p.repo}/hooks", body.toString())
                        when {
                            r.code in 200..299 -> "✅ Aktif. Issue baru & build gagal di ${p.repo} akan ditangani agent VPS."
                            r.code == 422 && r.body.contains("already exists") -> "✅ Sudah aktif untuk repo ini."
                            else -> "Gagal (HTTP ${r.code}). Pastikan token GitHub punya izin admin:repo_hook."
                        }
                    }.getOrElse { "Gagal: ${it.message}" }
                }
            })
        }
        val list = commits
        when {
            list == null -> Text("Memuat…", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
            list.isEmpty() -> Text("Riwayat tidak bisa dimuat (cek GitHub tersambung).", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
            else -> list.forEachIndexed { i, c ->
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(c.msg, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText, maxLines = 2)
                    Text("${c.sha} · ${c.date}" + if (i == 0) " · versi sekarang" else "", style = MaterialTheme.typography.labelSmall, color = NineColors.TertiaryText)
                    com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (i > 0) GhostButton("Kembali ke versi ini", onClick = { onRestore(c.sha, c.msg) }, icon = NineIcons.History, color = NineColors.SecondaryText)
                        GhostButton("Lihat", onClick = { uri.openUri("https://github.com/${p.repo}/commit/${c.sha}") }, icon = NineIcons.Share, color = NineColors.TertiaryText)
                    }
                }
            }
        }
    }
}


/** Pasang domain sendiri untuk website (GitHub Pages) — mis. toko.9droid.my.id. */
@Composable
private fun DomainDialog(p: ProjectsRepository.Project, onDismiss: () -> Unit) {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val scope = rememberCoroutineScope()
    val owner = p.repo.substringBefore('/')
    var host by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf<String?>(null) }
    com.ninedroid.app.ui.components.Sheet(
        title = "Pasang domain",
        subtitle = p.repo + " · website GitHub Pages",
        onDismiss = onDismiss
    ) {
        com.ninedroid.app.ui.components.SoftTextField(value = host, onValueChange = { host = it.trim().lowercase() }, label = "Domain", placeholder = "toko.9droid.my.id")
        Text(
            "Langkah DNS (di Cloudflare → DNS → Add record):\n" +
                "• Type CNAME · Name: ${host.substringBefore('.').ifBlank { "toko" }} · Target: $owner.github.io\n" +
                "• Proxy: abu-abu (DNS only) dulu sampai HTTPS GitHub aktif (±15 menit–1 jam).\n" +
                "Lalu ketuk Pasang. GitHub menerbitkan sertifikat HTTPS otomatis.",
            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
        )
        msg?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText) }
        PrimaryButton("Pasang", icon = NineIcons.Share, enabled = host.contains('.'), onClick = {
            msg = "Memasang…"
            scope.launch {
                msg = runCatching {
                    val token = container.gitHubApi.requireToken()
                    val body = org.json.JSONObject().put("cname", host).toString()
                    val r = container.gitHubApi.call(token, "PUT", "/repos/${p.repo}/pages", body)
                    if (r.code in 200..299) "✅ Domain dipasang. Setelah DNS aktif, buka https://$host (HTTPS bisa butuh hingga 1 jam)."
                    else "Gagal (HTTP ${r.code}): ${r.body.take(160)}"
                }.getOrElse { "Gagal: ${it.message}" }
            }
        })
    }
}
