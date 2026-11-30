package com.ninedroid.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.Font
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ninedroid.app.R

private val GoogleFontsProvider = GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = R.array.com_google_android_gms_fonts_certs
)

private val HostGroteskFont = GoogleFont("Host Grotesk")

/**
 * Satu-satunya keluarga font: Host Grotesk (Google Fonts, downloadable).
 * Bila Google Play Services / jaringan tidak tersedia, Compose otomatis memakai
 * fallback sistem (sans-serif) selama & setelah pemuatan gagal.
 */
val HostGrotesk: FontFamily = FontFamily(
    Font(googleFont = HostGroteskFont, fontProvider = GoogleFontsProvider, weight = FontWeight.Light),
    Font(googleFont = HostGroteskFont, fontProvider = GoogleFontsProvider, weight = FontWeight.Normal),
    Font(googleFont = HostGroteskFont, fontProvider = GoogleFontsProvider, weight = FontWeight.Medium),
    Font(googleFont = HostGroteskFont, fontProvider = GoogleFontsProvider, weight = FontWeight.SemiBold),
    Font(googleFont = HostGroteskFont, fontProvider = GoogleFontsProvider, weight = FontWeight.Bold)
)

private val TightTracking = (-0.02).em

private fun style(
    size: Int,
    line: Int,
    weight: FontWeight = FontWeight.Normal,
    tracking: androidx.compose.ui.unit.TextUnit = 0.sp
) = TextStyle(
    fontFamily = HostGrotesk,
    fontWeight = weight,
    fontStyle = FontStyle.Normal,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking
)

val NineTypography = Typography(
    displayLarge = style(52, 56, FontWeight.Medium, TightTracking),
    displayMedium = style(42, 46, FontWeight.Medium, TightTracking),
    displaySmall = style(34, 38, FontWeight.Medium, TightTracking),
    headlineLarge = style(30, 34, FontWeight.Medium, TightTracking),
    headlineMedium = style(26, 30, FontWeight.Medium, TightTracking),
    headlineSmall = style(22, 28, FontWeight.Medium, TightTracking),
    titleLarge = style(20, 26, FontWeight.Medium, TightTracking),
    titleMedium = style(17, 24, FontWeight.Medium, (-0.01).em),
    titleSmall = style(15, 20, FontWeight.Medium),
    bodyLarge = style(16, 24),
    bodyMedium = style(15, 22),
    bodySmall = style(13, 19),
    labelLarge = style(14, 18, FontWeight.Medium, 0.01.em),
    labelMedium = style(12, 16, FontWeight.Medium, 0.04.em),
    labelSmall = style(11, 14, FontWeight.Medium, 0.06.em)
)

/** Tabular numbers — wajib untuk metrik, timer cooldown, dan angka yang berubah. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/** Gaya kode monospace (code block, argumen tool, base URL). */
val CodeStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 13.sp,
    lineHeight = 20.sp,
    color = SyntaxColors.Plain
)
