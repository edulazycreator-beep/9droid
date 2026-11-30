package com.ninedroid.app.ui.theme

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

/**
 * Skema M3 dipetakan penuh ke token monokrom agar tidak ada warna default
 * (ungu/biru pastel) yang bocor ke komponen bawaan Material.
 */
private val MonochromeScheme = darkColorScheme(
    primary = NineColors.PrimaryText,
    onPrimary = NineColors.InverseText,
    primaryContainer = NineColors.PrimaryActionFill,
    onPrimaryContainer = NineColors.PrimaryActionLabel,
    inversePrimary = NineColors.InverseText,
    secondary = NineColors.SecondaryText,
    onSecondary = NineColors.InverseText,
    secondaryContainer = NineColors.Surface,
    onSecondaryContainer = NineColors.PrimaryText,
    tertiary = NineColors.MutedText,
    onTertiary = NineColors.InverseText,
    tertiaryContainer = NineColors.Surface,
    onTertiaryContainer = NineColors.PrimaryText,
    background = NineColors.PageGround,
    onBackground = NineColors.PrimaryText,
    surface = NineColors.PageGround,
    onSurface = NineColors.PrimaryText,
    surfaceVariant = NineColors.Surface,
    onSurfaceVariant = NineColors.TertiaryText,
    surfaceTint = Color.Transparent,
    inverseSurface = NineColors.InverseGround,
    inverseOnSurface = NineColors.InverseText,
    error = NineColors.StatusError,
    onError = NineColors.InverseText,
    errorContainer = NineColors.Surface,
    onErrorContainer = NineColors.PrimaryText,
    outline = NineColors.Hairline,
    outlineVariant = NineColors.Divider,
    scrim = Color(0xCC000000),
    surfaceBright = NineColors.Surface,
    surfaceDim = NineColors.PageGround,
    surfaceContainerLowest = NineColors.PageGround,
    surfaceContainerLow = NineColors.Surface,
    surfaceContainer = NineColors.Surface,
    surfaceContainerHigh = NineColors.Surface,
    surfaceContainerHighest = NineColors.SurfacePressed
)

private val MonochromeSelection = TextSelectionColors(
    handleColor = NineColors.PrimaryText,
    backgroundColor = NineColors.PrimaryText.copy(alpha = 0.22f)
)

@Composable
fun NineDroidTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MonochromeScheme,
        typography = NineTypography,
        shapes = NineShapes
    ) {
        CompositionLocalProvider(
            LocalContentColor provides NineColors.PrimaryText,
            LocalTextSelectionColors provides MonochromeSelection,
            content = content
        )
    }
}
