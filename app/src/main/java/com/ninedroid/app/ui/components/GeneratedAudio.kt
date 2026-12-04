package com.ninedroid.app.ui.components

import android.content.Intent
import android.media.MediaPlayer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.ninedroid.app.domain.attachments.Attachment
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.delay
import java.io.File

/** Pemutar audio hasil tool (mis. ElevenLabs) di bawah jawaban agent: putar/jeda, progres, bagikan. */
@Composable
fun GeneratedAudio(a: Attachment) {
    val context = LocalContext.current
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    DisposableEffect(a.path) { onDispose { player?.release(); player = null } }
    LaunchedEffect(playing) {
        while (playing) {
            player?.let { p -> if (p.duration > 0) progress = p.currentPosition.toFloat() / p.duration }
            delay(200)
        }
    }
    Column(
        Modifier.widthIn(max = 340.dp).fillMaxWidth().background(NineColors.Elevated, Radius.Panel).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            IconCircleButton(if (playing) NineIcons.Stop else NineIcons.Speaker, if (playing) "Jeda" else "Putar", onClick = {
                val p = player ?: runCatching {
                    MediaPlayer().apply {
                        setDataSource(a.path)
                        setOnCompletionListener { playing = false; progress = 0f; it.seekTo(0) }
                        prepare()
                    }
                }.getOrNull().also { player = it }
                if (p == null) return@IconCircleButton
                if (playing) { p.pause(); playing = false } else { p.start(); playing = true }
            }, filled = true)
            Column(Modifier.weight(1f)) {
                Text(a.name, style = MaterialTheme.typography.labelMedium, color = NineColors.PrimaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Audio · ${(a.sizeBytes / 1024).coerceAtLeast(1)} KB", style = MaterialTheme.typography.labelSmall, color = NineColors.TertiaryText)
            }
            GhostButton("Bagikan", icon = NineIcons.Share, color = NineColors.TertiaryText, onClick = {
                runCatching {
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", File(a.path))
                    val send = Intent(Intent.ACTION_SEND).setType(a.mime).putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(send, "Bagikan audio").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            })
        }
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), color = NineColors.PrimaryText,
            trackColor = NineColors.FaintText.copy(alpha = 0.25f))
    }
}
