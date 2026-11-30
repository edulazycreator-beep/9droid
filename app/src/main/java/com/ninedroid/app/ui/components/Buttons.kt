package com.ninedroid.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.SharpShape

/**
 * Tombol persegi utama: fill #16161A, label #FCFCFD, border 1.dp #222325.
 * Pressed: fill sedikit terang + border label. Disabled: fill gelap + label redup.
 */
@Composable
fun SquareButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    loading: Boolean = false,
    compact: Boolean = false
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fill = when {
        !enabled -> NineColors.DisabledFill
        pressed -> NineColors.ActionPressed
        else -> NineColors.PrimaryActionFill
    }
    val border = when {
        !enabled -> NineColors.Hairline
        pressed -> NineColors.MutedText
        else -> NineColors.Hairline
    }
    val label = if (enabled) NineColors.PrimaryActionLabel else NineColors.DisabledLabel
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = if (compact) 36.dp else 52.dp)
            .background(fill, SharpShape)
            .border(1.dp, border, SharpShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled && !loading,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = if (compact) 14.dp else 20.dp, vertical = if (compact) 8.dp else 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = label,
                trackColor = Color.Transparent,
                strokeWidth = 1.6.dp
            )
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, tint = label, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.labelLarge,
            color = label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Tombol/banner kontras tinggi (#EFEDEF / #040404) — khusus CTA utama & konfirmasi kritis.
 */
@Composable
fun InverseBannerButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    loading: Boolean = false
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val fill = when {
        !enabled -> NineColors.InverseGround.copy(alpha = 0.32f)
        pressed -> NineColors.InversePressed
        else -> NineColors.InverseGround
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .background(fill, SharpShape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled && !loading,
                role = Role.Button,
                onClick = onClick
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(text, style = MaterialTheme.typography.titleSmall, color = NineColors.InverseText)
            if (supportingText != null) {
                Text(
                    supportingText,
                    style = MaterialTheme.typography.bodySmall,
                    color = NineColors.InverseText.copy(alpha = 0.72f)
                )
            }
        }
        if (loading) {
            CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                color = NineColors.InverseText,
                trackColor = Color.Transparent,
                strokeWidth = 1.6.dp
            )
        } else if (icon != null) {
            Icon(icon, contentDescription = null, tint = NineColors.InverseText, modifier = Modifier.size(20.dp))
        }
    }
}

/** Tombol ikon persegi dengan area sentuh 44.dp, opsi berbingkai. */
@Composable
fun SquareIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    bordered: Boolean = false,
    size: Dp = 44.dp,
    iconSize: Dp = 20.dp,
    tint: Color = NineColors.SecondaryText
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    var m = modifier
        .size(size)
        .background(if (pressed) NineColors.SurfacePressed else Color.Transparent, SharpShape)
    if (bordered) m = m.border(1.dp, NineColors.Hairline, SharpShape)
    Box(
        modifier = m.clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = Role.Button,
            onClick = onClick
        ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = contentDescription,
            tint = if (enabled) tint else NineColors.DisabledLabel,
            modifier = Modifier.size(iconSize)
        )
    }
}

/** Tombol teks datar kecil (aksi sekunder dalam kartu). */
@Composable
fun SquareTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    color: Color = NineColors.SecondaryText
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        modifier = modifier
            .background(if (pressed) NineColors.SurfacePressed else Color.Transparent, SharpShape)
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val c = if (enabled) color else NineColors.DisabledLabel
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = c)
    }
}
