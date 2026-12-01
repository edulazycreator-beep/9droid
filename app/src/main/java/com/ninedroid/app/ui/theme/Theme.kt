package com.ninedroid.app.ui.theme

import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color

/**
 * Skema M3 dipetakan penuh ke token monokrom agar tidak ada warna default
 * (ungu/biru pastel) yang bocor ke komponen bawaan Material.
 */
private fun monochromeScheme() = (if (NineColors.light) androidx.compose.material3.lightColorScheme(
    primary = NineColors.PrimaryText,
    onPrimary = NineColors.InverseText,
    background = NineColors.PageGround,
    onBackground = NineColors.PrimaryText,
    surface = NineColors.PageGround,
    onSurface = NineColors.PrimaryText,
    surfaceVariant = NineColors.Surface,
    onSurfaceVariant = NineColors.TertiaryText,
    surfaceTint = Color.Transparent,
    outline = NineColors.Hairline,
    outlineVariant = NineColors.Divider,
    secondaryContainer = NineColors.Surface,
    onSecondaryContainer = NineColors.PrimaryText,
    surfaceContainer = NineColors.Surface,
    surfaceContainerHigh = NineColors.Surface,
    surfaceContainerHighest = NineColors.SurfacePressed,
    error = NineColors.StatusError
) else darkColorScheme(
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
))

@Composable
fun NineDroidTheme(content: @Composable () -> Unit) {
    // Tema dari Pengaturan: gelap (bawaan), terang, atau ikuti sistem.
    val container = runCatching { com.ninedroid.app.di.LocalAppContainer.current }.getOrNull()
    val mode = container?.settingsRepository?.settings?.collectAsState()?.value?.theme ?: "dark"
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val light = mode == "light" || (mode == "system" && !systemDark)
    NineColors.light = light
    val view = androidx.compose.ui.platform.LocalView.current
    if (!view.isInEditMode) {
        androidx.compose.runtime.SideEffect {
            val window = (view.context as? android.app.Activity)?.window ?: return@SideEffect
            androidx.core.view.WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = light
                isAppearanceLightNavigationBars = light
            }
        }
    }
    val selection = TextSelectionColors(
        handleColor = NineColors.PrimaryText,
        backgroundColor = NineColors.PrimaryText.copy(alpha = 0.22f)
    )
    MaterialTheme(
        colorScheme = monochromeScheme(),
        typography = NineTypography,
        shapes = NineShapes
    ) {
        CompositionLocalProvider(
            LocalContentColor provides NineColors.PrimaryText,
            LocalTextSelectionColors provides selection,
            content = content
        )
    }
}
