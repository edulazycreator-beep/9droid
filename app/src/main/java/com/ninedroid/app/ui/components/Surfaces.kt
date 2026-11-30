package com.ninedroid.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.ProviderColors
import com.ninedroid.app.ui.theme.SharpShape
import kotlin.math.max

/**
 * Container yang merender radial glow [NineColors.BrandAccentGlow] beralpha rendah
 * di BELAKANG child content. Satu-satunya tempat warna brand boleh muncul.
 *
 * @param intensity alpha pusat glow (disarankan 0.10–0.24).
 * @param spread    radius glow relatif terhadap sisi terpanjang container.
 * @param bias      posisi pusat glow (0..1) relatif terhadap lebar/tinggi.
 */
@Composable
fun AmbientGlowBox(
    modifier: Modifier = Modifier,
    intensity: Float = 0.18f,
    spread: Float = 0.75f,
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
                        0.45f to NineColors.BrandAccentGlow.copy(alpha = intensity * 0.35f),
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

/** Permukaan kartu tajam: #121315, sudut 0.dp, border 1.dp #222325. */
@Composable
fun SharpCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(NineSpacing.Section),
    color: Color = NineColors.Surface,
    borderColor: Color = NineColors.Hairline,
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(NineSpacing.Item),
    content: @Composable ColumnScope.() -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val clickMod = if (onClick != null) {
        Modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick)
    } else Modifier
    Column(
        modifier = modifier
            .background(if (pressed) NineColors.SurfacePressed else color, SharpShape)
            .border(1.dp, borderColor, SharpShape)
            .then(clickMod)
            .padding(contentPadding),
        verticalArrangement = verticalArrangement,
        content = content
    )
}

/** Garis rambut 1.dp — gunakan hemat, hanya untuk memisahkan permukaan. */
@Composable
fun Hairline(modifier: Modifier = Modifier, color: Color = NineColors.Hairline) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(color)
    )
}

/** Label seksi kecil kapital dengan opsi aksi di kanan. */
@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier,
    trailing: @Composable (RowScope.() -> Unit)? = null
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = NineColors.MutedText,
            modifier = Modifier.weight(1f)
        )
        trailing?.invoke(this)
    }
}

/**
 * Top bar bersih tanpa elevasi: judul besar Medium + subjudul metadata, hairline bawah.
 */
@Composable
fun ScreenTopBar(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    navigation: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    Column(
        modifier
            .fillMaxWidth()
            .background(NineColors.PageGround)
            .statusBarsPadding()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = if (navigation != null) 8.dp else NineSpacing.ScreenH, end = 8.dp)
                .height(64.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (navigation != null) {
                navigation()
                Spacer(Modifier.width(4.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    color = NineColors.PrimaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (subtitle != null) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = NineColors.MutedText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
        Hairline()
    }
}

/** Judul layar besar (display) untuk hero section. */
@Composable
fun DisplayTitle(text: String, modifier: Modifier = Modifier, color: Color = NineColors.PrimaryText) {
    Text(text, style = MaterialTheme.typography.headlineLarge, color = color, modifier = modifier)
}

/** Glyph provider persegi berwarna identitas dengan monogram. */
@Composable
fun ProviderGlyph(type: ProviderType, modifier: Modifier = Modifier, size: Dp = 28.dp) {
    Box(
        modifier = modifier
            .size(size)
            .background(ProviderColors.of(type), SharpShape),
        contentAlignment = Alignment.Center
    ) {
        Text(
            ProviderColors.monogram(type),
            style = MaterialTheme.typography.labelSmall,
            color = NineColors.InverseText
        )
    }
}

/** Baris ikon + teks metadata kecil. */
@Composable
fun MetaLine(icon: ImageVector?, text: String, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = NineColors.MutedText, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            color = NineColors.MutedText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
