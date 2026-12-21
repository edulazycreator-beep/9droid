package com.ninedroid.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.ninedroid.app.system.CrashLog
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.CodeStyle
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import java.net.URLEncoder

/** Muncul sekali setelah aplikasi tertutup tiba-tiba: salin detail atau laporkan ke GitHub Issues. */
@Composable
fun CrashReportDialog() {
    var report by remember { mutableStateOf(CrashLog.pending()) }
    val r = report ?: return
    val clipboard = LocalClipboardManager.current
    val uri = LocalUriHandler.current
    var copied by remember { mutableStateOf(false) }
    val close = { CrashLog.clear(); report = null }
    Dialog(onDismissRequest = close) {
        Column(
            Modifier.widthIn(max = 440.dp).background(NineColors.Elevated, Radius.Panel).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("9droid tertutup tiba-tiba tadi", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
            Text(
                "Maaf. Penyebabnya tersimpan di HP ini: ${CrashLog.headline(r)}. Kirim detailnya supaya bisa diperbaiki — tidak ada chat atau API key yang ikut.",
                style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
            )
            Box(Modifier.fillMaxWidth().heightIn(max = 180.dp).background(NineColors.CodeGround, Radius.Field).padding(10.dp)) {
                Text(
                    r.take(4000), style = CodeStyle, color = NineColors.SecondaryText,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            }
            com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton(if (copied) "Tersalin" else "Salin detail", icon = if (copied) NineIcons.Check else NineIcons.Copy, onClick = {
                    clipboard.setText(AnnotatedString(r)); copied = true
                })
                PrimaryButton("Laporkan", icon = NineIcons.Share, onClick = {
                    val title = URLEncoder.encode("Crash: ${CrashLog.headline(r)}", "UTF-8")
                    val body = URLEncoder.encode("```\n${r.take(5500)}\n```", "UTF-8")
                    runCatching { uri.openUri("https://github.com/edulazycreator-beep/9droid/issues/new?title=$title&body=$body") }
                    close()
                })
            }
            GhostButton("Tutup", onClick = close, color = NineColors.TertiaryText)
        }
    }
}
