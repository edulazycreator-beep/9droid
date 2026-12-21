package com.ninedroid.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.ProviderColors
import com.ninedroid.app.ui.theme.Radius
import kotlin.math.max

/**
 * Klik tanpa ripple dengan umpan balik "tekan" yang halus (skala 0.97 berpegas)
 * dan haptic opsional. Dipakai oleh semua elemen interaktif kit 9droid.
 */
fun Modifier.pressable(
    enabled: Boolean = true,
    role: Role = Role.Button,
    haptic: Boolean = false,
    scaleTo: Float = 0.97f,
    onClick: () -> Unit
): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && enabled) scaleTo else 1f,
        animationSpec = spring(dampingRatio = 0.6f, stiffness = 700f),
        label = "press"
    )
    val haptics = LocalHapticFeedback.current
    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            role = role
        ) {
            if (haptic) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        }
}

/**
 * Radial glow [NineColors.BrandAccentGlow] beralpha rendah di belakang konten.
 * Satu-satunya tempat warna brand muncul.
 */
@Composable
fun AmbientGlowBox(
    modifier: Modifier = Modifier,
    intensity: Float = 0.16f,
    spread: Float = 0.8f,
    bias: Offset = Offset(0.5f, 0.45f),
    contentAlignment: Alignment = Alignment.TopStart,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier.drawBehind {
            val radius = max(size.width, size.height) * spread
            if (radius > 0f) {
                drawRect(
                    brush = Brush.radialGradient(
                        0f to NineColors.BrandAccentGlow.copy(alpha = intensity),
                        0.5f to NineColors.BrandAccentGlow.copy(alpha = intensity * 0.3f),
                        1f to Color.Transparent,
                        center = Offset(size.width * bias.x, size.height * bias.y),
                        radius = radius
                    )
                )
            }
        },
        contentAlignment = contentAlignment,
        content = content
    )
}

/** Panel lembut tanpa border — pengelompokan lewat warna permukaan saja. */
@Composable
fun Panel(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    color: Color = NineColors.Surface,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(12.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val base = modifier.background(color, Radius.Panel)
    Column(
        modifier = (if (onClick != null) base.pressable(scaleTo = 0.985f, onClick = onClick) else base)
            .padding(contentPadding),
        verticalArrangement = verticalArrangement,
        content = content
    )
}

/** Garis pemisah sangat halus. */
@Composable
fun Divider(modifier: Modifier = Modifier, inset: Dp = 0.dp) {
    Box(
        modifier
            .padding(start = inset)
            .fillMaxWidth()
            .height(1.dp)
            .background(NineColors.Divider)
    )
}

/** Header layar: judul besar, subjudul tenang, aksi ringan di kanan. Tanpa garis bawah. */
@Composable
fun ScreenHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Column(
        modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(top = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .padding(start = if (leading != null) 10.dp else NineSpacing.ScreenH, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leading != null) leading()
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        Column(Modifier.padding(horizontal = NineSpacing.ScreenH)) {
            Text(title, style = MaterialTheme.typography.headlineLarge, color = NineColors.PrimaryText)
            if (subtitle != null) {
                Spacer(Modifier.height(4.dp))
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText)
            }
        }
    }
}

/** Judul seksi — kalimat biasa, kecil, tenang. */
@Composable
fun SectionHeader(
    text: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (RowScope.() -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = NineSpacing.ScreenH)
            .heightIn(min = 36.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = NineColors.TertiaryText, modifier = Modifier.weight(1f))
        trailing?.invoke(this)
    }
}

/** Baris daftar edge-to-edge — elemen inti UI minimalis 9droid. */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    titleColor: Color = NineColors.PrimaryText,
    subtitleMaxLines: Int = 1,
    horizontalPadding: Dp = NineSpacing.ScreenH,
    onClick: (() -> Unit)? = null
) {
    val base = modifier.fillMaxWidth()
    Row(
        modifier = (if (onClick != null) base.pressable(scaleTo = 0.985f, onClick = onClick) else base)
            .padding(horizontal = horizontalPadding, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = titleColor, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = NineColors.TertiaryText,
                    maxLines = subtitleMaxLines,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

/** Ikon dalam lingkaran lembut — leading untuk ListRow. */
@Composable
fun IconBadge(icon: ImageVector, modifier: Modifier = Modifier, size: Dp = 36.dp) {
    Box(
        modifier
            .size(size)
            .background(NineColors.Elevated, Radius.Pill),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = NineColors.SecondaryText, modifier = Modifier.size(size * 0.5f))
    }
}

/** Glyph provider bulat dengan warna identitas. */
@Composable
fun ProviderGlyph(type: ProviderType, modifier: Modifier = Modifier, size: Dp = 36.dp) {
    Box(
        modifier = modifier
            .size(size)
            .background(ProviderColors.of(type).copy(alpha = 0.16f), Radius.Pill),
        contentAlignment = Alignment.Center
    ) {
        Text(
            ProviderColors.monogram(type),
            style = MaterialTheme.typography.labelSmall,
            color = ProviderColors.of(type)
        )
    }
}

/** Baris metadata kecil. */
@Composable
fun MetaLine(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = NineColors.FaintText, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(text, style = MaterialTheme.typography.labelSmall, color = NineColors.TertiaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
