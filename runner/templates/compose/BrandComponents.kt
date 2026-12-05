package __PKG__.ui.components

// Komponen UI brand "__NAME__" — dibuat 9droid dari brand.json. Warna & font mengikuti BrandTheme (MaterialTheme).

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Ukuran dari brand kit. */
object BrandTokens {
    val RadiusSm: Dp = __RSM__.dp
    val RadiusMd: Dp = __RMD__.dp
    val RadiusLg: Dp = __RLG__.dp
    /** Tepi tegas (gaya neo-brutal); 0 = tepi halus biasa. */
    val BorderWidth: Dp = __BORDER__.dp
    /** Bayangan keras bergeser (gaya neo-brutal); 0 = tanpa. */
    val HardShadow: Dp = __HARDSHADOW__.dp
}

/** Bayangan keras ala neo-brutal bila brand memakainya. */
fun Modifier.brandShadow(shape: Shape): Modifier =
    if (BrandTokens.HardShadow == 0.dp) this else this.drawBehind {
        val o = BrandTokens.HardShadow.toPx()
        val outline = shape.createOutline(size, layoutDirection, this)
        translate(o, o) { drawOutline(outline, Color.Black) }
    }

enum class BrandButtonStyle { Primary, Secondary, Ghost, Danger }

@Composable
fun BrandButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: BrandButtonStyle = BrandButtonStyle.Primary,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(BrandTokens.RadiusMd)
    val bg = when (style) {
        BrandButtonStyle.Primary -> c.primary
        BrandButtonStyle.Secondary -> c.surfaceVariant
        BrandButtonStyle.Ghost -> Color.Transparent
        BrandButtonStyle.Danger -> c.error
    }
    val fg = when (style) {
        BrandButtonStyle.Primary -> c.onPrimary
        BrandButtonStyle.Secondary -> c.onSurface
        BrandButtonStyle.Ghost -> c.primary
        BrandButtonStyle.Danger -> c.onError
    }
    val border = when {
        BrandTokens.BorderWidth > 0.dp -> BorderStroke(BrandTokens.BorderWidth, c.onBackground)
        style == BrandButtonStyle.Ghost -> BorderStroke(1.dp, c.outline)
        else -> null
    }
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = shape,
        border = border,
        colors = ButtonDefaults.buttonColors(containerColor = bg, contentColor = fg),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
        modifier = modifier.brandShadow(shape),
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(18.dp), color = fg, strokeWidth = 2.dp)
            Spacer(Modifier.width(10.dp))
        } else if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(BrandTokens.RadiusLg)
    val border = if (BrandTokens.BorderWidth > 0.dp) BorderStroke(BrandTokens.BorderWidth, c.onBackground)
    else BorderStroke(1.dp, c.outline.copy(alpha = 0.4f))
    val colors = CardDefaults.cardColors(containerColor = c.surface, contentColor = c.onSurface)
    if (onClick != null) {
        Card(onClick = onClick, shape = shape, border = border, colors = colors, modifier = modifier.brandShadow(shape)) {
            Column(Modifier.padding(16.dp), content = content)
        }
    } else {
        Card(shape = shape, border = border, colors = colors, modifier = modifier.brandShadow(shape)) {
            Column(Modifier.padding(16.dp), content = content)
        }
    }
}

@Composable
fun BrandTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    leading: ImageVector? = null,
    password: Boolean = false,
    error: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    singleLine: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = if (placeholder != null) { { Text(placeholder) } } else null,
        leadingIcon = if (leading != null) { { Icon(leading, contentDescription = null) } } else null,
        isError = error != null,
        supportingText = if (error != null) { { Text(error) } } else null,
        singleLine = singleLine,
        shape = RoundedCornerShape(BrandTokens.RadiusMd),
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboardType),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandChip(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(text) },
        shape = RoundedCornerShape(BrandTokens.RadiusSm + 8.dp),
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
        ),
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrandTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actions: @Composable () -> Unit = {},
) {
    CenterAlignedTopAppBar(
        title = { Text(title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = {
            if (onBack != null) IconButton(onClick = onBack) { Icon(BrandIcons.ArrowLeft, contentDescription = "Kembali") }
        },
        actions = { actions() },
        colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

data class BrandNavItem(val label: String, val icon: ImageVector)

@Composable
fun BrandBottomBar(items: List<BrandNavItem>, selected: Int, onSelect: (Int) -> Unit) {
    NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
        items.forEachIndexed { i, item ->
            NavigationBarItem(
                selected = i == selected,
                onClick = { onSelect(i) },
                icon = { Icon(item.icon, contentDescription = item.label) },
                label = { Text(item.label) },
            )
        }
    }
}

@Composable
fun BrandDialog(
    title: String,
    message: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismissText: String = "Batal",
    danger: Boolean = false,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(BrandTokens.RadiusLg),
        title = { Text(title, fontWeight = FontWeight.SemiBold) },
        text = { Text(message) },
        confirmButton = {
            BrandButton(confirmText, onConfirm, style = if (danger) BrandButtonStyle.Danger else BrandButtonStyle.Primary)
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismissText) } },
    )
}

@Composable
fun BrandListItem(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val c = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(BrandTokens.RadiusMd))
            .then(if (onClick != null) Modifier.brandClickable(onClick) else Modifier)
            .padding(horizontal = 12.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Box(
                Modifier.size(38.dp).clip(RoundedCornerShape(BrandTokens.RadiusSm + 2.dp)).background(c.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) { Icon(icon, contentDescription = null, tint = c.primary, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 2)
        }
        if (trailing != null) trailing()
        else if (onClick != null) Icon(BrandIcons.ChevronRight, contentDescription = null, tint = c.onSurfaceVariant, modifier = Modifier.size(18.dp))
    }
}

@Composable
fun BrandSwitchItem(title: String, checked: Boolean, onChange: (Boolean) -> Unit, subtitle: String? = null, icon: ImageVector? = null) {
    BrandListItem(title, subtitle = subtitle, icon = icon, trailing = { Switch(checked = checked, onCheckedChange = onChange) })
}

@Composable
fun BrandSectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 12.dp, top = 18.dp, bottom = 6.dp),
    )
}

@Composable
fun BrandAvatar(name: String, size: Dp = 56.dp) {
    val initials = name.split(" ").filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
    Box(
        Modifier.size(size).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
        contentAlignment = Alignment.Center,
    ) {
        Text(initials.ifBlank { "?" }, color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold,
            style = if (size >= 56.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun BrandEmptyState(
    icon: ImageVector,
    title: String,
    message: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: () -> Unit = {},
) {
    val c = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Box(Modifier.size(84.dp).clip(CircleShape).background(c.surfaceVariant), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = c.primary, modifier = Modifier.size(38.dp))
        }
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(message, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
        if (actionText != null) {
            Spacer(Modifier.height(18.dp))
            BrandButton(actionText, onAction)
        }
    }
}

@Composable
fun BrandDivider() = HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))

/** Baris yang bisa diketuk. */
fun Modifier.brandClickable(onClick: () -> Unit): Modifier = this.clickable(onClick = onClick)
