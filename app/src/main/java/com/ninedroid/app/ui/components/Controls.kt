package com.ninedroid.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ninedroid.app.ui.theme.CodeStyle
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius
import com.ninedroid.app.ui.theme.tabular

// =====================================================================
// Tombol
// =====================================================================

/** CTA utama: pill terang kontras tinggi. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    PillButtonBase(
        text = text, onClick = onClick, modifier = modifier, icon = icon, enabled = enabled, loading = loading,
        container = NineColors.InverseGround, content = NineColors.InverseText
    )
}

/** Aksi sekunder: pill gelap lembut. */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false
) {
    PillButtonBase(
        text = text, onClick = onClick, modifier = modifier, icon = icon, enabled = enabled, loading = loading,
        container = NineColors.Elevated, content = NineColors.PrimaryText
    )
}

@Composable
private fun PillButtonBase(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    icon: ImageVector?,
    enabled: Boolean,
    loading: Boolean,
    container: Color,
    content: Color
) {
    val alpha = if (enabled) 1f else 0.38f
    Row(
        modifier = modifier
            .defaultMinSize(minHeight = 52.dp)
            .background(container.copy(alpha = container.alpha * alpha), Radius.Pill)
            .pressable(enabled = enabled && !loading, haptic = true, onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        val c = content.copy(alpha = alpha)
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = c, trackColor = Color.Transparent, strokeWidth = 1.8.dp)
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = MaterialTheme.typography.labelLarge, color = c, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Tombol teks ringan tanpa latar. */
@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    color: Color = NineColors.SecondaryText
) {
    val c = if (enabled) color else NineColors.FaintText
    Row(
        modifier = modifier
            .pressable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, color = c)
        if (icon != null) {
            Spacer(Modifier.width(4.dp))
            Icon(icon, contentDescription = null, tint = c, modifier = Modifier.size(15.dp))
        }
    }
}

/** Tombol ikon bulat. `filled` = lingkaran terang (aksi utama). */
@Composable
fun IconCircleButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    filled: Boolean = false,
    tonal: Boolean = false,
    size: Dp = 44.dp,
    iconSize: Dp = 20.dp,
    tint: Color = NineColors.SecondaryText
) {
    val bg = when {
        filled -> if (enabled) NineColors.InverseGround else NineColors.Elevated
        tonal -> NineColors.Elevated
        else -> Color.Transparent
    }
    val fg = when {
        filled && enabled -> NineColors.InverseText
        !enabled -> NineColors.FaintText
        else -> tint
    }
    Box(
        modifier = modifier
            .size(size)
            .background(bg, Radius.Pill)
            .pressable(enabled = enabled, scaleTo = 0.9f, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = contentDescription, tint = fg, modifier = Modifier.size(iconSize))
    }
}

// =====================================================================
// Input
// =====================================================================

/** Field lembut: label kecil di atas, latar terisi, fokus = garis tipis terang. */
@Composable
fun SoftTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    supportingText: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 10,
    keyboardType: KeyboardType = KeyboardType.Text,
    isSecret: Boolean = false,
    monospace: Boolean = false
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    var reveal by remember { mutableStateOf(false) }
    val border by animateColorAsState(
        if (focused) NineColors.SecondaryText.copy(alpha = 0.55f) else Color.Transparent,
        label = "fieldBorder"
    )
    val textStyle: TextStyle = if (monospace) CodeStyle.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize)
    else MaterialTheme.typography.bodyLarge
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = if (focused) NineColors.PrimaryText else NineColors.TertiaryText)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .background(NineColors.FieldGround, Radius.Field)
                .border(1.dp, border, Radius.Field),
            verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top
        ) {
            Box(
                Modifier
                    .weight(1f)
                    .padding(horizontal = 16.dp, vertical = 15.dp)
            ) {
                if (value.isEmpty() && placeholder != null) {
                    Text(placeholder, style = textStyle, color = NineColors.FaintText)
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = singleLine,
                    minLines = minLines,
                    maxLines = maxLines,
                    textStyle = textStyle.copy(color = NineColors.PrimaryText),
                    cursorBrush = SolidColor(NineColors.PrimaryText),
                    keyboardOptions = KeyboardOptions(keyboardType = if (isSecret) KeyboardType.Password else keyboardType),
                    visualTransformation = if (isSecret && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
                    interactionSource = interaction,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (isSecret) {
                GhostButton(
                    text = if (reveal) "Sembunyikan" else "Lihat",
                    onClick = { reveal = !reveal },
                    color = NineColors.TertiaryText,
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
        }
        if (supportingText != null) {
            Text(supportingText, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
        }
    }
}

// =====================================================================
// Pilihan
// =====================================================================

/** Segmented pill: segmen aktif terang. Bila segmen tidak muat (layar sempit/huruf besar), pill bisa digeser. */
@Composable
fun <T> PillSegmented(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier
) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val fs = androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
        val longest = options.maxOfOrNull { label(it).length } ?: 0
        // Perkiraan lebar minimum satu segmen: ±7,5 dp per huruf (labelMedium) + padding.
        val need = ((longest * 7.5f * fs) + 20f).dp
        val scroll = maxWidth / options.size.coerceAtLeast(1) < need
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NineColors.Surface, Radius.Pill)
                .then(if (scroll) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                .padding(4.dp)
        ) {
            options.forEach { option ->
                val isSelected = option == selected
                val bg by animateColorAsState(if (isSelected) NineColors.InverseGround else Color.Transparent, label = "seg")
                val fg by animateColorAsState(if (isSelected) NineColors.InverseText else NineColors.TertiaryText, label = "segText")
                Box(
                    modifier = Modifier
                        .then(if (scroll) Modifier else Modifier.weight(1f))
                        .background(bg, Radius.Pill)
                        .pressable(role = Role.RadioButton, haptic = true, scaleTo = 0.96f) { onSelect(option) }
                        .padding(horizontal = if (scroll) 14.dp else 8.dp, vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label(option), style = MaterialTheme.typography.labelMedium, color = fg, textAlign = TextAlign.Center,
                        maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Switch pill dengan thumb bulat berpegas. */
@Composable
fun SoftSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val offset by animateDpAsState(
        targetValue = if (checked) 20.dp else 3.dp,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 600f),
        label = "switch"
    )
    val track by animateColorAsState(if (checked) NineColors.InverseGround else NineColors.Elevated, label = "track")
    val thumb by animateColorAsState(if (checked) NineColors.InverseText else NineColors.TertiaryText, label = "thumb")
    Box(
        modifier = modifier
            .size(width = 46.dp, height = 29.dp)
            .background(track.copy(alpha = if (enabled) 1f else 0.4f), Radius.Pill)
            .pressable(enabled = enabled, role = Role.Switch, haptic = true, scaleTo = 0.94f) { onCheckedChange(!checked) },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            Modifier
                .offset(x = offset)
                .size(23.dp)
                .background(thumb, Radius.Pill)
        )
    }
}

/** Baris pengaturan dengan switch. */
@Composable
fun SwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    horizontalPadding: Dp = NineSpacing.ScreenH,
    /** Aksi saat baris (bukan sakelar) diketuk; bawaan = membalik sakelar. */
    onClick: (() -> Unit)? = null
) {
    ListRow(
        title = title,
        subtitle = subtitle,
        subtitleMaxLines = 4,
        leading = leading,
        modifier = modifier,
        horizontalPadding = horizontalPadding,
        onClick = onClick ?: { onCheckedChange(!checked) },
        trailing = { SoftSwitch(checked = checked, onCheckedChange = onCheckedChange) }
    )
}

/** Stepper pill ringkas: −  nilai  + */
@Composable
fun Stepper(
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    modifier: Modifier = Modifier,
    format: (Float) -> String = { it.toInt().toString() }
) {
    Row(
        modifier = modifier.background(NineColors.Elevated, Radius.Pill),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconCircleButton(
            NineIcons.Minus, "Kurangi",
            onClick = { onValueChange((value - step).coerceIn(range.start, range.endInclusive)) },
            enabled = value > range.start, size = 38.dp, iconSize = 16.dp
        )
        Text(
            format(value),
            style = MaterialTheme.typography.labelLarge.tabular(),
            color = NineColors.PrimaryText,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.widthIn(min = 52.dp, max = 88.dp)
        )
        IconCircleButton(
            NineIcons.Plus, "Tambah",
            onClick = { onValueChange((value + step).coerceIn(range.start, range.endInclusive)) },
            enabled = value < range.endInclusive, size = 38.dp, iconSize = 16.dp
        )
    }
}

/**
 * Baris pengaturan dengan stepper. Layar sempit atau huruf besar: stepper turun ke bawah teks supaya judul & penjelasan
 * tidak terjepit/terpotong.
 */
@Composable
fun StepperRow(
    title: String,
    subtitle: String?,
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    modifier: Modifier = Modifier,
    format: (Float) -> String = { it.toInt().toString() },
    horizontalPadding: Dp = NineSpacing.ScreenH
) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val narrow = maxWidth / androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f) < 380.dp
        if (!narrow) {
            ListRow(
                title = title,
                subtitle = subtitle,
                subtitleMaxLines = 4,
                horizontalPadding = horizontalPadding,
                trailing = { Stepper(value, onValueChange, range, step, format = format) }
            )
        } else {
            Column(Modifier.fillMaxWidth().padding(horizontal = horizontalPadding, vertical = 14.dp)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
                if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                Spacer(Modifier.height(10.dp))
                Stepper(value, onValueChange, range, step, format = format, modifier = Modifier.align(Alignment.End))
            }
        }
    }
}

/** Deretan tombol yang otomatis turun ke baris berikutnya bila layar terlalu sempit (pengganti Row berisi tombol). */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun WrapRow(
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(8.dp),
    @Suppress("UNUSED_PARAMETER") verticalAlignment: Alignment.Vertical = Alignment.CenterVertically,
    content: @Composable RowScope.() -> Unit
) {
    androidx.compose.foundation.layout.FlowRow(
        modifier = modifier,
        horizontalArrangement = horizontalArrangement,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) { content() }
}

/** Baris pilihan dengan indikator centang bulat. */
@Composable
fun ChoiceRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val bg by animateColorAsState(if (selected) NineColors.Surface else Color.Transparent, label = "choice")
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(bg, Radius.Field)
            .pressable(role = Role.Checkbox, haptic = true, scaleTo = 0.985f, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
        Spacer(Modifier.width(12.dp))
        Box(
            modifier = Modifier
                .size(22.dp)
                .background(if (selected) NineColors.InverseGround else Color.Transparent, Radius.Pill)
                .border(1.5.dp, if (selected) NineColors.InverseGround else NineColors.FaintText, Radius.Pill),
            contentAlignment = Alignment.Center
        ) {
            if (selected) Icon(NineIcons.Check, null, tint = NineColors.InverseText, modifier = Modifier.size(14.dp))
        }
    }
}
