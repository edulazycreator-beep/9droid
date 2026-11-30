package com.ninedroid.app.ui.theme

import androidx.compose.ui.graphics.Color
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.ProviderType

/**
 * Token warna "Architectural Dark Monochrome".
 * Seluruh UI netral monokrom. Warna penuh hanya untuk syntax highlighting, ikon provider,
 * dan titik indikator status kecil. [BrandAccentGlow] HANYA untuk ambient radial glow.
 */
object NineColors {
    val PageGround = Color(0xFF0A0A0C)
    val Surface = Color(0xFF121315)
    val PrimaryText = Color(0xFFFAF8F9)
    val SecondaryText = Color(0xFFE5E5E4)
    val MutedText = Color(0xFFD6D6D5)
    val PrimaryActionFill = Color(0xFF16161A)
    val PrimaryActionLabel = Color(0xFFFCFCFD)
    val Hairline = Color(0xFF222325)
    val InverseGround = Color(0xFFEFEDEF)
    val InverseText = Color(0xFF040404)

    /** DILARANG untuk fill/teks/header. Hanya untuk [com.ninedroid.app.ui.components.AmbientGlowBox]. */
    val BrandAccentGlow = Color(0xFFC8303A)

    // Tier teks tambahan untuk hierarki yang lebih tenang (kontras ≥ 4.5:1 di atas PageGround).
    val TertiaryText = Color(0xFF8C8C91)
    val FaintText = Color(0xFF5E5E63)

    // Lapisan permukaan lembut.
    val Elevated = Color(0xFF18191C)
    val FieldGround = Color(0xFF141518)
    val Divider = Color(0xFF1A1B1E)

    // Turunan netral untuk state interaksi (tetap dalam keluarga monokrom).
    val SurfacePressed = Color(0xFF1B1C1F)
    val ActionPressed = Color(0xFF1F1F24)
    val InversePressed = Color(0xFFD9D7D9)
    val FocusBorder = PrimaryText
    val DisabledLabel = Color(0x66D6D6D5)
    val DisabledFill = Color(0xFF101012)
    val CodeGround = Color(0xFF0D0D10)

    // Titik indikator status kecil (satu-satunya warna fungsional di luar syntax & provider).
    val StatusActive = Color(0xFF3DD68C)
    val StatusCooldown = Color(0xFFF2B84B)
    val StatusError = Color(0xFFFF5A5F)
    val StatusDisabled = Color(0xFF6B6C70)
}

fun KeyStatus.dotColor(): Color = when (this) {
    KeyStatus.ACTIVE -> NineColors.StatusActive
    KeyStatus.COOLDOWN -> NineColors.StatusCooldown
    KeyStatus.ERROR -> NineColors.StatusError
    KeyStatus.DISABLED -> NineColors.StatusDisabled
}

/** Warna identitas provider — hanya dipakai pada glyph/ikon provider berukuran kecil. */
object ProviderColors {
    fun of(type: ProviderType): Color = when (type) {
        ProviderType.OPENAI -> Color(0xFF10A37F)
        ProviderType.ANTHROPIC -> Color(0xFFD97757)
        ProviderType.GEMINI -> Color(0xFF4C8DF6)
        ProviderType.DEEPSEEK -> Color(0xFF4D6BFE)
        ProviderType.GROQ -> Color(0xFFF55036)
        ProviderType.OPENROUTER -> Color(0xFF8E8CF3)
        ProviderType.CUSTOM -> Color(0xFFB8B8B6)
    }

    fun monogram(type: ProviderType): String = when (type) {
        ProviderType.OPENAI -> "OA"
        ProviderType.ANTHROPIC -> "AN"
        ProviderType.GEMINI -> "GM"
        ProviderType.DEEPSEEK -> "DS"
        ProviderType.GROQ -> "GQ"
        ProviderType.OPENROUTER -> "OR"
        ProviderType.CUSTOM -> "CU"
    }
}

/** Palet syntax highlighting untuk code block. */
object SyntaxColors {
    val Plain = Color(0xFFE5E5E4)
    val Keyword = Color(0xFFFF7B72)
    val String = Color(0xFFA5D6FF)
    val Comment = Color(0xFF8B949E)
    val Number = Color(0xFF79C0FF)
    val Function = Color(0xFFD2A8FF)
    val Type = Color(0xFFFFA657)
}
