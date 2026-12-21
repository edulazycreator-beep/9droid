package com.ninedroid.app.ui.screens.settings

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import android.widget.Toast
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.repository.ProjectsRepository
import com.ninedroid.app.domain.attachments.Attachment
import com.ninedroid.app.domain.attachments.AttachmentJson
import com.ninedroid.app.domain.attachments.AttachmentKind
import com.ninedroid.app.system.ApkInstaller
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.IconCircleButton
import com.ninedroid.app.ui.components.ImageViewer
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.StatusDot
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.ui.screens.chat.installApkMessage
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
private fun FullScreen(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(NineColors.PageGround)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconCircleButton(icon = NineIcons.Close, contentDescription = "Tutup", onClick = onDismiss)
                Text(title, style = MaterialTheme.typography.titleLarge, color = NineColors.PrimaryText, modifier = Modifier.padding(start = 6.dp))
            }
            content()
        }
    }
}

/** Galeri semua gambar hasil generate. */
@Composable
fun GalleryDialog(onDismiss: () -> Unit) {
    val container = (LocalContext.current.applicationContext as NineDroidApplication).container
    val images by produceState<List<Attachment>?>(initialValue = null) {
        value = container.chatRepository.generatedImageMessages()
            .flatMap { AttachmentJson.decode(it.attachmentsJson) }
            .filter { it.kind == AttachmentKind.IMAGE && File(it.path).exists() }
    }
    var open by remember { mutableStateOf<Attachment?>(null) }
    FullScreen("Galeri gambar", onDismiss) {
        val list = images
        when {
            list == null -> Unit
            list.isEmpty() -> Text(
                "Belum ada gambar. Minta agent (mis. Image Artist) membuat gambar.",
                style = MaterialTheme.typography.bodyMedium,
                color = NineColors.TertiaryText,
                modifier = Modifier.padding(24.dp)
            )
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(110.dp),
                contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(list, key = { it.id }) { a -> GalleryThumb(a) { open = a } }
            }
        }
    }
    open?.let { ImageViewer(it, onDismiss = { open = null }) }
}

@Composable
internal fun GalleryThumb(a: Attachment, onClick: () -> Unit) {
    val bmp by produceState<ImageBitmap?>(initialValue = null, a.path) {
        value = withContext(Dispatchers.IO) {
            runCatching { BitmapFactory.decodeFile(a.path, BitmapFactory.Options().apply { inSampleSize = 4 })?.asImageBitmap() }.getOrNull()
        }
    }
    Box(
        Modifier
            .aspectRatio(1f)
            .clip(Radius.Field)
            .background(NineColors.Surface)
            .pressable(scaleTo = 0.96f, onClick = onClick)
    ) {
        bmp?.let { Image(it, a.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

/** Daftar proyek yang dibuat agent beserta status build terakhir. */
@Composable
fun ProjectsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as NineDroidApplication).container
    val uri = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    var projects by remember { mutableStateOf(container.projectsRepository.all()) }
    val runs = remember { mutableStateMapOf<String, ApkInstaller.RunInfo?>() }
    var busy by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(projects) {
        projects.forEach { p ->
            if (!runs.containsKey(p.repo)) {
                launch { runs[p.repo] = runCatching { container.apkInstaller.latestRun(p.repo) }.getOrNull() }
            }
        }
    }

    FullScreen("Proyek Android", onDismiss) {
        if (projects.isEmpty()) {
            Text(
                "Belum ada proyek. Minta Android Builder membuat aplikasi; repo yang dibuatnya akan muncul di sini.",
                style = MaterialTheme.typography.bodyMedium,
                color = NineColors.TertiaryText,
                modifier = Modifier.padding(24.dp)
            )
            return@FullScreen
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                        projects = container.projectsRepository.all()
                    }
                )
            }
        }
    }
}

@Composable
internal fun ProjectCard(
    p: ProjectsRepository.Project,
    run: ApkInstaller.RunInfo?,
    loaded: Boolean,
    busy: Boolean,
    onInstall: () -> Unit,
    onOpenRepo: () -> Unit,
    onOpenRun: () -> Unit,
    onRemove: () -> Unit,
    onContinue: (() -> Unit)? = null,
    onMoveToWeb: (() -> Unit)? = null,
    onFix: (() -> Unit)? = null,
    onHistory: (() -> Unit)? = null
) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(NineColors.Surface, Radius.Panel)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(p.appName.ifBlank { p.repo.substringAfter('/') }, style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
        Text(p.repo + if (p.packageName.isNotBlank()) " · ${p.packageName}" else "",
            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically) {
            val (status, label) = when {
                !loaded -> KeyStatus.COOLDOWN to "Memeriksa build…"
                run == null -> KeyStatus.DISABLED to "Belum ada build"
                run.status != "completed" -> KeyStatus.COOLDOWN to "Build berjalan (${run.status})"
                run.conclusion == "success" -> KeyStatus.ACTIVE to "Build berhasil · ${run.sha ?: ""}"
                else -> KeyStatus.ERROR to "Build gagal (${run.conclusion}) · ${run.sha ?: ""}"
            }
            StatusDot(status)
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText)
        }
        com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            SecondaryButton("Pasang APK", icon = NineIcons.Download, loading = busy, enabled = !busy, onClick = onInstall)
            GhostButton("Actions", onClick = onOpenRun, icon = NineIcons.Pulse)
        }
        if (onFix != null && run != null && run.status == "completed" && run.conclusion != "success") {
            // Build gagal: satu ketuk membuka chat proyek dengan permintaan perbaikan.
            PrimaryButton("Perbaiki build", icon = NineIcons.Refresh, onClick = onFix)
        }
        if (onContinue != null) {
            SecondaryButton("Lanjutkan di chat", icon = NineIcons.Chat, onClick = onContinue)
        }
        if (onHistory != null) {
            GhostButton("Riwayat versi", onClick = onHistory, icon = NineIcons.History, color = NineColors.SecondaryText)
        }
        com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GhostButton("Repo", onClick = onOpenRepo, icon = NineIcons.Share)
            GhostButton("Hapus dari daftar", onClick = onRemove, icon = NineIcons.Trash, color = NineColors.TertiaryText)
        }
        if (onMoveToWeb != null) {
            GhostButton("Ini website? Pindahkan", onClick = onMoveToWeb, icon = NineIcons.Swap, color = NineColors.TertiaryText)
        }
    }
}
