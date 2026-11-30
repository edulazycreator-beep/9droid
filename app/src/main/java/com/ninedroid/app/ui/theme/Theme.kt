package com.ninedroid.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.ninedroid.app.data.model.ThemeMode

// ---------------- Palet brand 9droid ----------------
val Mint = Color(0xFF00E5A0)
val MintDark = Color(0xFF00A874)
val Indigo = Color(0xFF7C8CFF)
val IndigoDark = Color(0xFF4A5BD9)
val Ink = Color(0xFF0E1116)
val InkSurface = Color(0xFF161B22)
val InkSurfaceHigh = Color(0xFF1F2630)
val Paper = Color(0xFFF7F9FB)

private val DarkColors = darkColorScheme(
    primary = Mint,
    onPrimary = Color(0xFF00382A),
    primaryContainer = Color(0xFF00513D),
    onPrimaryContainer = Color(0xFF7CFFCF),
    secondary = Indigo,
    onSecondary = Color(0xFF0B1A6B),
    secondaryContainer = Color(0xFF2A3790),
    onSecondaryContainer = Color(0xFFDDE1FF),
    tertiary = Color(0xFFFFB86B),
    onTertiary = Color(0xFF4A2800),
    background = Ink,
    onBackground = Color(0xFFE6EDF3),
    surface = Ink,
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = InkSurfaceHigh,
    onSurfaceVariant = Color(0xFFADB7C3),
    surfaceContainerLowest = Color(0xFF0A0D11),
    surfaceContainerLow = Color(0xFF12161C),
    surfaceContainer = InkSurface,
    surfaceContainerHigh = InkSurfaceHigh,
    surfaceContainerHighest = Color(0xFF29313C),
    outline = Color(0xFF3B4552),
    outlineVariant = Color(0xFF2A323D),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF5C0000),
    errorContainer = Color(0xFF5C1A1A),
    onErrorContainer = Color(0xFFFFDAD6)
)

private val LightColors = lightColorScheme(
    primary = MintDark,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB8FFE3),
    onPrimaryContainer = Color(0xFF002117),
    secondary = IndigoDark,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFDFE1FF),
    onSecondaryContainer = Color(0xFF000F5C),
    tertiary = Color(0xFFB25E00),
    onTertiary = Color.White,
    background = Paper,
    onBackground = Color(0xFF111418),
    surface = Paper,
    onSurface = Color(0xFF111418),
    surfaceVariant = Color(0xFFE3E8EE),
    onSurfaceVariant = Color(0xFF444C56),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F4F7),
    surfaceContainer = Color(0xFFEBEFF3),
    surfaceContainerHigh = Color(0xFFE4E9EE),
    surfaceContainerHighest = Color(0xFFDDE3E9),
    outline = Color(0xFFB4BCC6),
    outlineVariant = Color(0xFFD3D9E0),
    error = Color(0xFFC62828),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002)
)

/** Warna status semantik router (tidak ikut dynamic color agar konsisten). */
@Immutable
data class StatusColors(
    val active: Color,
    val cooldown: Color,
    val error: Color,
    val disabled: Color,
    val codeBackground: Color,
    val codeHeader: Color
)

private val DarkStatus = StatusColors(
    active = Color(0xFF2EE59D),
    cooldown = Color(0xFFFFC145),
    error = Color(0xFFFF6B6B),
    disabled = Color(0xFF7D8590),
    codeBackground = Color(0xFF0A0D11),
    codeHeader = Color(0xFF161B22)
)

private val LightStatus = StatusColors(
    active = Color(0xFF0F9D58),
    cooldown = Color(0xFFE08A00),
    error = Color(0xFFD32F2F),
    disabled = Color(0xFF8A939D),
    codeBackground = Color(0xFF1E232A),
    codeHeader = Color(0xFF2A3038)
)

val LocalStatusColors = staticCompositionLocalOf { DarkStatus }

private val Base = Typography()
val NineTypography = Typography(
    displaySmall = Base.displaySmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.25).sp),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    titleSmall = Base.titleSmall.copy(fontWeight = FontWeight.SemiBold),
    bodyLarge = Base.bodyLarge.copy(lineHeight = 24.sp),
    bodyMedium = Base.bodyMedium.copy(lineHeight = 21.sp),
    labelLarge = Base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    labelSmall = Base.labelSmall.copy(letterSpacing = 0.3.sp)
)

val MonoStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp)

@Composable
fun NineDroidTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit
) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val context = LocalContext.current
    val colors = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    CompositionLocalProvider(LocalStatusColors provides if (dark) DarkStatus else LightStatus) {
        MaterialTheme(colorScheme = colors, typography = NineTypography, content = content)
    }
}
