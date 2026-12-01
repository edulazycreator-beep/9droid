@file:OptIn(ExperimentalTextApi::class)

package com.ninedroid.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.ninedroid.app.R

private fun hostGrotesk(weight: Int) = Font(
    resId = R.font.host_grotesk,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight))
)

/**
 * Host Grotesk (variable font, OFL) dibundel di res/font — tampil konsisten
 * di semua perangkat tanpa bergantung pada Google Play Services.
 */
val HostGrotesk: FontFamily = FontFamily(
    hostGrotesk(300),
    hostGrotesk(400),
    hostGrotesk(500),
    hostGrotesk(600),
    hostGrotesk(700)
)

private fun style(
    size: Int,
    line: Int,
    weight: FontWeight = FontWeight.Normal,
    tracking: TextUnit = 0.sp
) = TextStyle(
    fontFamily = HostGrotesk,
    fontWeight = weight,
    fontStyle = FontStyle.Normal,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking
)

private val Tight = (-0.02).em
private val Snug = (-0.01).em

val NineTypography = Typography(
    displayLarge = style(56, 58, FontWeight.Medium, (-0.035).em),
    displayMedium = style(44, 48, FontWeight.Medium, (-0.03).em),
    displaySmall = style(34, 40, FontWeight.Medium, Tight),
    headlineLarge = style(30, 36, FontWeight.Medium, Tight),
    headlineMedium = style(26, 32, FontWeight.Medium, Tight),
    headlineSmall = style(22, 28, FontWeight.Medium, Tight),
    titleLarge = style(20, 26, FontWeight.Medium, Snug),
    titleMedium = style(17, 24, FontWeight.Medium, Snug),
    titleSmall = style(15, 20, FontWeight.Medium),
    bodyLarge = style(16, 24),
    bodyMedium = style(15, 22),
    bodySmall = style(13, 19),
    labelLarge = style(15, 20, FontWeight.Medium),
    labelMedium = style(13, 18, FontWeight.Medium),
    labelSmall = style(12, 16, FontWeight.Normal, 0.01.em)
)

/** Tabular numbers — untuk metrik, timer cooldown, dan angka yang berubah. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

/** Gaya kode monospace. */
val CodeStyle get() = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 13.sp,
    lineHeight = 20.sp,
    color = SyntaxColors.Plain
)
