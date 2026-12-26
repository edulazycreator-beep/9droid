package com.ninedroid.app.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.view.ViewTreeObserver
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.ninedroid.app.ui.theme.NineColors

private data class Edges(val left: Int = 0, val top: Int = 0, val right: Int = 0, val bottom: Int = 0)

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

/**
 * Dialog layar penuh yang isinya selalu berada di area aman, di semua HP.
 *
 * Di sebagian HP (mis. Honor/MagicOS) jendela dialog dimulai di bawah bilah status tetapi isinya tetap setinggi
 * layar, sehingga tombol paling bawah terdorong keluar layar, dan inset yang dikirim ke dialog bernilai 0.
 * Karena itu jarak aman dihitung dari posisi sebenarnya di layar, bukan dari inset dialog.
 * Isi tidak perlu menambah padding bilah sistem / keyboard lagi (insetnya sudah dianggap terpakai).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FullScreenDialog(
    onDismiss: () -> Unit,
    background: Color = NineColors.PageGround,
    dismissOnClickOutside: Boolean = true,
    content: @Composable () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
            dismissOnClickOutside = dismissOnClickOutside
        )
    ) {
        val view = LocalView.current
        val activity = LocalContext.current.activity()
        var edges by remember { mutableStateOf(Edges()) }
        val lightBars = background.luminance() > 0.5f

        DisposableEffect(view, lightBars) {
            (view.parent as? DialogWindowProvider)?.window?.let { w ->
                w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                w.setDimAmount(0f)
                w.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
                w.attributes = w.attributes.apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        fitInsetsTypes = 0
                        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                    }
                }
                WindowCompat.getInsetsController(w, view).apply {
                    isAppearanceLightStatusBars = lightBars
                    isAppearanceLightNavigationBars = lightBars
                }
            }
            // Ukur tepi isi terhadap area aman layar aktivitas; berubah saat rotasi / jendela berpindah.
            val decor = activity?.window?.decorView
            val at = IntArray(2)
            fun measure() {
                if (decor == null || view.height == 0 || decor.height == 0) return
                val bars = ViewCompat.getRootWindowInsets(decor)
                    ?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()) ?: return
                decor.getLocationOnScreen(at)
                val safeL = at[0] + bars.left
                val safeT = at[1] + bars.top
                val safeR = at[0] + decor.width - bars.right
                val safeB = at[1] + decor.height - bars.bottom
                view.getLocationOnScreen(at)
                val next = Edges(
                    left = (safeL - at[0]).coerceIn(0, view.width / 3),
                    top = (safeT - at[1]).coerceIn(0, view.height / 3),
                    right = (at[0] + view.width - safeR).coerceIn(0, view.width / 3),
                    bottom = (at[1] + view.height - safeB).coerceIn(0, view.height / 3)
                )
                if (next != edges) edges = next
            }
            val listener = ViewTreeObserver.OnPreDrawListener { measure(); true }
            view.viewTreeObserver.addOnPreDrawListener(listener)
            onDispose { view.viewTreeObserver.takeIf { it.isAlive }?.removeOnPreDrawListener(listener) }
        }

        val density = LocalDensity.current
        val ime = WindowInsets.ime.getBottom(density)
        with(density) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(background)
                    .padding(
                        start = edges.left.toDp(), top = edges.top.toDp(),
                        end = edges.right.toDp(), bottom = maxOf(edges.bottom, ime).toDp()
                    )
                    .consumeWindowInsets(WindowInsets.safeDrawing)
            ) { content() }
        }
    }
}
