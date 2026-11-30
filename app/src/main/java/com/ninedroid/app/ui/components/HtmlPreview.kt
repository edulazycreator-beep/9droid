package com.ninedroid.app.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons

/** Apakah blok kode layak dipratinjau sebagai halaman web. */
fun isPreviewableHtml(lang: String, code: String): Boolean {
    val l = lang.trim().lowercase()
    if (l == "html" || l == "htm" || l == "svg" || l == "xhtml") return true
    val head = code.trimStart().take(80).lowercase()
    return head.startsWith("<!doctype html") || head.startsWith("<html") || head.startsWith("<svg")
}

/** Pratinjau HTML layar penuh di WebView terisolasi (tanpa akses file). */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HtmlPreviewDialog(html: String, onDismiss: () -> Unit, url: String? = null) {
    var desktop by remember { mutableStateOf(false) }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(NineColors.PageGround)
                .statusBarsPadding()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconCircleButton(icon = NineIcons.Close, contentDescription = "Tutup", onClick = onDismiss)
                Text(
                    url?.removePrefix("https://") ?: "Pratinjau",
                    style = MaterialTheme.typography.titleMedium,
                    color = NineColors.PrimaryText,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 4.dp)
                )
                GhostButton(
                    text = if (desktop) "Tampilan desktop" else "Tampilan mobile",
                    onClick = { desktop = !desktop },
                    icon = NineIcons.Swap
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(androidx.compose.ui.graphics.Color.White)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            setBackgroundColor(AndroidColor.WHITE)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.builtInZoomControls = true
                            settings.displayZoomControls = false
                            webViewClient = WebViewClient()
                        }
                    },
                    update = { web ->
                        web.settings.useWideViewPort = desktop
                        web.settings.loadWithOverviewMode = desktop
                        if (url != null) {
                            if (web.url == null) web.loadUrl(url)
                        } else {
                            web.loadDataWithBaseURL("https://preview.9droid.local/", html, "text/html", "UTF-8", null)
                        }
                    }
                )
            }
        }
    }
}
