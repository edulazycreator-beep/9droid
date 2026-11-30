package com.ninedroid.app.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.ninedroid.app.ui.theme.CodeStyle
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.SharpShape
import com.ninedroid.app.ui.theme.tabular

/**
 * Input field persegi. Label SELALU terlihat di atas field (bukan sekadar placeholder),
 * border 1.dp hairline → fokus: border tegas #FAF8F9.
 */
@Composable
fun SharpTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    supportingText: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 8,
    keyboardType: KeyboardType = KeyboardType.Text,
    isSecret: Boolean = false,
    monospace: Boolean = false,
    enabled: Boolean = true
) {
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    var reveal by remember { mutableStateOf(false) }
    val borderColor = when {
        !enabled -> NineColors.Hairline
        focused -> NineColors.FocusBorder
        else -> NineColors.Hairline
    }
    val baseStyle: TextStyle = if (monospace) CodeStyle.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize)
    else MaterialTheme.typography.bodyLarge
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = if (focused) NineColors.PrimaryText else NineColors.MutedText
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .background(NineColors.PageGround, SharpShape)
                .border(1.dp, borderColor, SharpShape),
            verticalAlignment = if (singleLine) Alignment.CenterVertically else Alignment.Top
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 14.dp, vertical = 14.dp)
            ) {
                if (value.isEmpty() && placeholder != null) {
                    Text(placeholder, style = baseStyle, color = NineColors.MutedText.copy(alpha = 0.45f))
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    enabled = enabled,
                    singleLine = singleLine,
                    minLines = minLines,
                    maxLines = maxLines,
                    textStyle = baseStyle.copy(color = if (enabled) NineColors.PrimaryText else NineColors.DisabledLabel),
                    cursorBrush = SolidColor(NineColors.PrimaryText),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (isSecret) KeyboardType.Password else keyboardType
                    ),
                    visualTransformation = if (isSecret && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
                    interactionSource = interaction,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (isSecret) {
                SquareTextButton(
                    text = if (reveal) "HIDE" else "SHOW",
                    onClick = { reveal = !reveal },
                    color = NineColors.MutedText,
                    modifier = Modifier.padding(end = 4.dp)
                )
            }
        }
        if (supportingText != null) {
            Text(supportingText, style = MaterialTheme.typography.bodySmall, color = NineColors.MutedText)
        }
    }
}

/** Segmented control persegi (mis. strategi routing). */
@Composable
fun <T> SquareSegmented(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .border(1.dp, NineColors.Hairline, SharpShape)
    ) {
        options.forEachIndexed { index, option ->
            val isSelected = option == selected
            if (index > 0) {
                Box(
                    Modifier
                        .width(1.dp)
                        .fillMaxHeight()
                        .background(NineColors.Hairline)
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .background(if (isSelected) NineColors.InverseGround else NineColors.PageGround)
                    .clickable(role = Role.RadioButton) { onSelect(option) }
                    .padding(horizontal = 8.dp, vertical = 13.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label(option),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isSelected) NineColors.InverseText else NineColors.SecondaryText,
                    textAlign = TextAlign.Center,
                    maxLines = 2
                )
            }
        }
    }
}

/** Saklar persegi: track 44×24, thumb persegi. */
@Composable
fun SharpToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val offset by animateDpAsState(targetValue = if (checked) 22.dp else 2.dp, label = "toggle")
    val track = if (checked) NineColors.InverseGround else NineColors.PageGround
    val thumb = if (checked) NineColors.InverseText else NineColors.MutedText
    Box(
        modifier = modifier
            .size(width = 44.dp, height = 24.dp)
            .background(if (enabled) track else NineColors.DisabledFill, SharpShape)
            .border(1.dp, if (checked) NineColors.InverseGround else NineColors.Hairline, SharpShape)
            .clickable(enabled = enabled, role = Role.Switch) { onCheckedChange(!checked) }
    ) {
        Box(
            Modifier
                .offset(x = offset, y = 2.dp)
                .size(18.dp)
                .background(if (enabled) thumb else NineColors.DisabledLabel, SharpShape)
        )
    }
}

/** Baris pengaturan: judul + deskripsi + toggle persegi. */
@Composable
fun ToggleRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, role = Role.Switch) { onCheckedChange(!checked) }
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = NineColors.MutedText)
            }
        }
        Spacer(Modifier.width(16.dp))
        SharpToggle(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled)
    }
}

/** Stepper angka persegi dengan tabular numbers (pengganti slider bundar). */
@Composable
fun NumberStepper(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    modifier: Modifier = Modifier,
    format: (Float) -> String = { it.toInt().toString() },
    supportingText: String? = null
) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = NineColors.MutedText)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .border(1.dp, NineColors.Hairline, SharpShape),
            verticalAlignment = Alignment.CenterVertically
        ) {
            SquareIconButton(
                icon = NineIcons.Minus,
                contentDescription = "Kurangi",
                onClick = { onValueChange((value - step).coerceIn(range.start, range.endInclusive)) },
                enabled = value > range.start,
                size = 52.dp
            )
            Box(
                Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(NineColors.Hairline)
            )
            Text(
                format(value),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium.tabular(),
                color = NineColors.PrimaryText,
                textAlign = TextAlign.Center
            )
            Box(
                Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(NineColors.Hairline)
            )
            SquareIconButton(
                icon = NineIcons.Plus,
                contentDescription = "Tambah",
                onClick = { onValueChange((value + step).coerceIn(range.start, range.endInclusive)) },
                enabled = value < range.endInclusive,
                size = 52.dp
            )
        }
        if (supportingText != null) {
            Text(supportingText, style = MaterialTheme.typography.bodySmall, color = NineColors.MutedText)
        }
    }
}

/** Baris pilihan tunggal/ganda bergaya kotak centang persegi. */
@Composable
fun SquareChoiceRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(if (selected) NineColors.Surface else NineColors.PageGround, SharpShape)
            .border(1.dp, if (selected) NineColors.SecondaryText else NineColors.Hairline, SharpShape)
            .clickable(role = Role.Checkbox, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(18.dp)
                .background(if (selected) NineColors.InverseGround else Color.Transparent, SharpShape)
                .border(1.dp, if (selected) NineColors.InverseGround else NineColors.MutedText, SharpShape),
            contentAlignment = Alignment.Center
        ) {
            if (selected) {
                Icon(NineIcons.Check, contentDescription = null, tint = NineColors.InverseText, modifier = Modifier.size(14.dp))
            }
        }
        Spacer(Modifier.width(12.dp))
        if (leading != null) {
            leading()
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = NineColors.MutedText)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}
