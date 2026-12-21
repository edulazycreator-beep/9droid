package com.ninedroid.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius
import com.ninedroid.app.ui.theme.dotColor
import com.ninedroid.app.ui.theme.tabular
import java.util.Locale

// =====================================================================
// Status
// =====================================================================

@Composable
fun StatusDot(status: KeyStatus, modifier: Modifier = Modifier, size: Dp = 7.dp) {
    Box(
        modifier
            .size(size)
            .background(status.dotColor(), Radius.Pill)
    )
}

fun KeyStatus.label(remainingSec: Long = 0L): String = when (this) {
    KeyStatus.ACTIVE -> "Aktif"
    KeyStatus.COOLDOWN -> "Istirahat ${formatClock(remainingSec)}"
    KeyStatus.ERROR -> "Error"
    KeyStatus.DISABLED -> "Nonaktif"
}

/** Titik status + label ringkas (tabular untuk countdown). */
@Composable
fun StatusLabel(status: KeyStatus, modifier: Modifier = Modifier, remainingSec: Long = 0L) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        StatusDot(status)
        Spacer(Modifier.width(7.dp))
        Text(status.label(remainingSec), style = MaterialTheme.typography.labelSmall.tabular(), color = NineColors.TertiaryText)
    }
}

/** Metrik teks murni: label kecil + angka besar tabular. */
@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, caption: String? = null, status: KeyStatus? = null) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (status != null) {
                StatusDot(status, size = 6.dp)
                Spacer(Modifier.width(6.dp))
            }
            Text(label, style = MaterialTheme.typography.labelSmall, color = NineColors.TertiaryText)
        }
        Text(value, style = MaterialTheme.typography.headlineMedium.tabular(), color = NineColors.PrimaryText, maxLines = 1)
        if (caption != null) {
            Text(caption, style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText, maxLines = 1)
        }
    }
}

/** Pasangan label/nilai kecil inline. */
@Composable
fun MiniStat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
        Text(value, style = MaterialTheme.typography.labelMedium.tabular(), color = NineColors.SecondaryText)
    }
}

/** Label kecil berbentuk pill (mis. "Default"). */
@Composable
fun Tag(text: String, modifier: Modifier = Modifier, inverse: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = if (inverse) NineColors.InverseText else NineColors.SecondaryText,
        modifier = modifier
            .background(if (inverse) NineColors.InverseGround else NineColors.Elevated, Radius.Pill)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

fun formatClock(sec: Long): String {
    val s = sec.coerceAtLeast(0)
    return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
}

fun formatTokens(n: Long): String = when {
    n >= 1_000_000 -> String.format(Locale.US, "%.2fM", n / 1_000_000.0)
    n >= 10_000 -> String.format(Locale.US, "%.1fk", n / 1_000.0)
    else -> String.format(Locale.US, "%,d", n)
}

// =====================================================================
// Overlay
// =====================================================================

/** Dialog konfirmasi lembut. */
@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(max = 400.dp)
                .background(NineColors.Elevated, Radius.Panel)
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = NineColors.PrimaryText)
            Text(message, style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText)
            Spacer(Modifier.height(8.dp))
            PrimaryButton(confirmLabel, onClick = onConfirm, modifier = Modifier.fillMaxWidth())
            GhostButton("Batal", onClick = onDismiss, modifier = Modifier.align(Alignment.CenterHorizontally), color = NineColors.TertiaryText)
        }
    }
}

/** Lembar layar penuh untuk form & daftar panjang. */
@Composable
fun Sheet(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        // decorFitsSystemWindows=false: jendela dialog digambar penuh & inset sistem dikirim dengan benar di semua HP
        // (di sebagian HP, mis. HyperOS/MIUI, tombol bawah sebelumnya tertutup bilah navigasi).
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, decorFitsSystemWindows = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(NineColors.PageGround)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .imePadding()
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 10.dp, end = 10.dp, top = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconCircleButton(NineIcons.Close, "Tutup", onDismiss)
            }
            Column(
                Modifier
                    .padding(horizontal = NineSpacing.ScreenH)
                    .padding(top = 4.dp, bottom = 8.dp)
            ) {
                Text(title, style = MaterialTheme.typography.headlineMedium, color = NineColors.PrimaryText)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText)
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .then(if (footer == null) Modifier.navigationBarsPadding() else Modifier)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = NineSpacing.ScreenH, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(22.dp),
                content = content
            )
            if (footer != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = NineSpacing.ScreenH, vertical = 12.dp)
                ) { footer() }
            }
        }
    }
}

/** Snackbar pill kontras tinggi. */
@Composable
fun SoftSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier = modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 12.dp)) { data ->
        Snackbar(
            snackbarData = data,
            shape = Radius.Field,
            containerColor = NineColors.InverseGround,
            contentColor = NineColors.InverseText,
            actionColor = NineColors.InverseText
        )
    }
}
