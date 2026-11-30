package com.ninedroid.app.ui.components

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.ninedroid.app.domain.attachments.Attachment
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Gambar hasil generate di bawah jawaban agent; ketuk untuk layar penuh, bagikan, atau simpan. */
@Composable
fun GeneratedImage(a: Attachment) {
    var viewer by remember { mutableStateOf(false) }
    val bitmap by produceState<ImageBitmap?>(initialValue = null, a.path) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                BitmapFactory.decodeFile(a.path, BitmapFactory.Options().apply { inSampleSize = 2 })?.asImageBitmap()
            }.getOrNull()
        }
    }
    val bmp = bitmap
    if (bmp == null) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(220.dp)
                .background(NineColors.Surface, Radius.Panel)
        )
    } else {
        Image(
            bitmap = bmp,
            contentDescription = a.name,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .aspectRatio(bmp.width.toFloat() / bmp.height.coerceAtLeast(1))
                .clip(Radius.Panel)
                .pressable(scaleTo = 0.98f, onClick = { viewer = true })
        )
    }
    if (viewer) ImageViewer(a, onDismiss = { viewer = false })
}

@Composable
private fun ImageViewer(a: Attachment, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val full by produceState<ImageBitmap?>(initialValue = null, a.path) {
        value = withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(a.path)?.asImageBitmap() }.getOrNull() }
    }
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
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                IconCircleButton(icon = NineIcons.Close, contentDescription = "Tutup", onClick = onDismiss)
                Text(
                    a.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = NineColors.PrimaryText,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
                IconCircleButton(icon = NineIcons.Download, contentDescription = "Simpan ke galeri", onClick = {
                    val msg = runCatching { saveToGallery(context, a) }.fold({ "Disimpan ke galeri" }, { "Gagal menyimpan: ${it.message}" })
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                })
                IconCircleButton(icon = NineIcons.Share, contentDescription = "Bagikan", onClick = { share(context, a) })
            }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                full?.let {
                    Image(
                        bitmap = it,
                        contentDescription = a.name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

private fun share(context: Context, a: Attachment) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", File(a.path))
        val send = Intent(Intent.ACTION_SEND).apply {
            type = a.mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(send, "Bagikan gambar").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { Toast.makeText(context, "Gagal membagikan: ${it.message}", Toast.LENGTH_SHORT).show() }
}

private fun saveToGallery(context: Context, a: Attachment) {
    val file = File(a.path)
    val name = "9droid_${System.currentTimeMillis()}.${file.extension.ifBlank { "png" }}"
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, a.mime)
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/9droid")
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("MediaStore menolak")
        context.contentResolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } }
    } else {
        // Android 8–9: tanpa izin penyimpanan, arahkan ke "Bagikan" (mis. ke Galeri/Files).
        throw IllegalStateException("Di Android ini, pakai tombol Bagikan untuk menyimpan")
    }
}
