package com.ninedroid.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.SharpShape

/** Dialog konfirmasi persegi. Aksi destruktif memakai InverseBannerButton. */
@Composable
fun SharpConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .widthIn(max = 420.dp)
                .background(NineColors.Surface, SharpShape)
                .border(1.dp, NineColors.Hairline, SharpShape)
                .padding(NineSpacing.ScreenH),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, color = NineColors.PrimaryText)
            Text(message, style = MaterialTheme.typography.bodyLarge, color = NineColors.SecondaryText)
            Spacer(Modifier.size(4.dp))
            InverseBannerButton(text = confirmLabel, onClick = onConfirm)
            SquareButton(text = "Batal", onClick = onDismiss, modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * Lembar layar penuh tajam untuk form panjang (editor provider, key, group, agent).
 * [footer] menempel di bawah (biasanya InverseBannerButton "Simpan").
 */
@Composable
fun FullScreenSheet(
    title: String,
    onDismiss: () -> Unit,
    subtitle: String? = null,
    footer: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(NineColors.PageGround)
                .imePadding()
        ) {
            ScreenTopBar(
                title = title,
                subtitle = subtitle,
                navigation = {
                    SquareIconButton(icon = NineIcons.Close, contentDescription = "Tutup", onClick = onDismiss)
                }
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = NineSpacing.ScreenH, vertical = NineSpacing.Section),
                verticalArrangement = Arrangement.spacedBy(NineSpacing.Section),
                content = content
            )
            Hairline()
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(NineColors.Surface)
                    .navigationBarsPadding()
                    .padding(horizontal = NineSpacing.ScreenH, vertical = 14.dp)
            ) {
                footer()
            }
        }
    }
}

/** Snackbar persegi kontras tinggi. */
@Composable
fun SharpSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier = modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 12.dp)) { data ->
        Snackbar(
            snackbarData = data,
            shape = SharpShape,
            containerColor = NineColors.InverseGround,
            contentColor = NineColors.InverseText,
            actionColor = NineColors.InverseText
        )
    }
}

/** Empty state monokrom, opsional glow ambient di belakang judul. */
@Composable
fun EmptyState(
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    glow: Boolean = false,
    action: (@Composable () -> Unit)? = null
) {
    val body: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = NineSpacing.ScreenHWide, vertical = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = NineColors.PrimaryText)
            Text(message, style = MaterialTheme.typography.bodyLarge, color = NineColors.MutedText)
            if (action != null) {
                Spacer(Modifier.size(8.dp))
                action()
            }
        }
    }
    if (glow) {
        AmbientGlowBox(modifier = modifier.fillMaxWidth(), intensity = 0.16f, spread = 0.7f, bias = androidx.compose.ui.geometry.Offset(0.3f, 0.35f)) {
            body()
        }
    } else {
        Row(modifier) { body() }
    }
}
