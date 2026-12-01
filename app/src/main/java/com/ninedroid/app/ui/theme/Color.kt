package com.ninedroid.app.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.ProviderType

/**
 * Token warna "Architectural Dark Monochrome".
 * Seluruh UI netral monokrom. Warna penuh hanya untuk syntax highlighting, ikon provider,
 * dan titik indikator status kecil. [BrandAccentGlow] HANYA untuk ambient radial glow.
 */
object NineColors {
    /** true = tema terang. Diatur oleh [NineDroidTheme]; dibaca sebagai state Compose agar UI ikut berganti. */
    var light by mutableStateOf(false)

    private class Palette(
        val pageGround: Color, val surface: Color, val primaryText: Color, val secondaryText: Color, val mutedText: Color,
        val actionFill: Color, val actionLabel: Color, val hairline: Color, val inverseGround: Color, val inverseText: Color,
        val tertiary: Color, val faint: Color, val elevated: Color, val field: Color, val divider: Color,
        val surfacePressed: Color, val actionPressed: Color, val inversePressed: Color, val disabledLabel: Color,
        val disabledFill: Color, val code: Color
    )

    private val Dark = Palette(
        pageGround = Color(0xFF0A0A0C), surface = Color(0xFF121315), primaryText = Color(0xFFFAF8F9),
        secondaryText = Color(0xFFE5E5E4), mutedText = Color(0xFFD6D6D5), actionFill = Color(0xFF16161A),
        actionLabel = Color(0xFFFCFCFD), hairline = Color(0xFF222325), inverseGround = Color(0xFFEFEDEF),
        inverseText = Color(0xFF040404), tertiary = Color(0xFF8C8C91), faint = Color(0xFF5E5E63),
        elevated = Color(0xFF18191C), field = Color(0xFF141518), divider = Color(0xFF1A1B1E),
        surfacePressed = Color(0xFF1B1C1F), actionPressed = Color(0xFF1F1F24), inversePressed = Color(0xFFD9D7D9),
        disabledLabel = Color(0x66D6D6D5), disabledFill = Color(0xFF101012), code = Color(0xFF0D0D10)
    )

    // Versi terang dari gaya yang sama: kertas hangat, tinta hampir hitam, aksen tetap monokrom.
    private val Light = Palette(
        pageGround = Color(0xFFF7F6F4), surface = Color(0xFFFFFFFF), primaryText = Color(0xFF111113),
        secondaryText = Color(0xFF2A2A2E), mutedText = Color(0xFF3A3A3F), actionFill = Color(0xFFEDEBE8),
        actionLabel = Color(0xFF111113), hairline = Color(0xFFE4E2DE), inverseGround = Color(0xFF141416),
        inverseText = Color(0xFFFAF8F9), tertiary = Color(0xFF66666D), faint = Color(0xFF9A9AA1),
        elevated = Color(0xFFEFEDEA), field = Color(0xFFF1EFEC), divider = Color(0xFFECEAE6),
        surfacePressed = Color(0xFFF0EEEB), actionPressed = Color(0xFFE3E1DD), inversePressed = Color(0xFF2A2A2E),
        disabledLabel = Color(0x66111113), disabledFill = Color(0xFFEEEDEB), code = Color(0xFFF3F2EF)
    )

    private val p: Palette get() = if (light) Light else Dark

    val PageGround get() = p.pageGround
    val Surface get() = p.surface
    val PrimaryText get() = p.primaryText
    val SecondaryText get() = p.secondaryText
    val MutedText get() = p.mutedText
    val PrimaryActionFill get() = p.actionFill
    val PrimaryActionLabel get() = p.actionLabel
    val Hairline get() = p.hairline
    val InverseGround get() = p.inverseGround
    val InverseText get() = p.inverseText

    /** DILARANG untuk fill/teks/header. Hanya untuk [com.ninedroid.app.ui.components.AmbientGlowBox]. */
    val BrandAccentGlow = Color(0xFFC8303A)

    // Tier teks tambahan untuk hierarki yang lebih tenang.
    val TertiaryText get() = p.tertiary
    val FaintText get() = p.faint

    // Lapisan permukaan lembut.
    val Elevated get() = p.elevated
    val FieldGround get() = p.field
    val Divider get() = p.divider

    // Turunan netral untuk state interaksi (tetap dalam keluarga monokrom).
    val SurfacePressed get() = p.surfacePressed
    val ActionPressed get() = p.actionPressed
    val InversePressed get() = p.inversePressed
    val FocusBorder get() = PrimaryText
    val DisabledLabel get() = p.disabledLabel
    val DisabledFill get() = p.disabledFill
    val CodeGround get() = p.code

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
    private val l get() = NineColors.light
    val Plain get() = if (l) Color(0xFF24292F) else Color(0xFFE5E5E4)
    val Keyword get() = if (l) Color(0xFFCF222E) else Color(0xFFFF7B72)
    val String get() = if (l) Color(0xFF0A3069) else Color(0xFFA5D6FF)
    val Comment get() = if (l) Color(0xFF6E7781) else Color(0xFF8B949E)
    val Number get() = if (l) Color(0xFF0550AE) else Color(0xFF79C0FF)
    val Function get() = if (l) Color(0xFF8250DF) else Color(0xFFD2A8FF)
    val Type get() = if (l) Color(0xFF953800) else Color(0xFFFFA657)
}
