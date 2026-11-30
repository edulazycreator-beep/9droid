package com.ninedroid.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.SharpShape
import com.ninedroid.app.ui.theme.dotColor
import com.ninedroid.app.ui.theme.tabular
import java.util.Locale

/** Titik indikator status persegi kecil — satu-satunya warna penuh di kartu status. */
@Composable
fun StatusDot(status: KeyStatus, modifier: Modifier = Modifier, size: Dp = 7.dp) {
    Box(
        modifier
            .size(size)
            .background(status.dotColor(), SharpShape)
    )
}

/** Label status key: `ACTIVE`, `COOLDOWN 00:42`, `ERROR`, `DISABLED` (tabular). */
@Composable
fun KeyBadge(status: KeyStatus, cooldownRemainingSec: Long = 0L, modifier: Modifier = Modifier) {
    val text = when (status) {
        KeyStatus.COOLDOWN -> "COOLDOWN ${formatClock(cooldownRemainingSec)}"
        else -> status.name
    }
    Row(
        modifier = modifier
            .border(1.dp, NineColors.Hairline, SharpShape)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StatusDot(status)
        Spacer(Modifier.width(6.dp))
        Text(
            text,
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = NineColors.SecondaryText
        )
    }
}

/** Tile metrik dengan angka besar tabular. */
@Composable
fun MetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    caption: String? = null,
    indicator: KeyStatus? = null
) {
    SharpCard(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (indicator != null) {
                StatusDot(indicator)
                Spacer(Modifier.width(8.dp))
            }
            Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = NineColors.MutedText)
        }
        Text(
            value,
            style = MaterialTheme.typography.headlineMedium.tabular(),
            color = NineColors.PrimaryText,
            maxLines = 1
        )
        if (caption != null) {
            Text(caption, style = MaterialTheme.typography.bodySmall.tabular(), color = NineColors.MutedText, maxLines = 1)
        }
    }
}

/** Kolom metrik kecil (label + angka tabular) di dalam kartu. */
@Composable
fun InlineMetric(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = NineColors.MutedText)
        Spacer(Modifier.size(2.dp))
        Text(value, style = MaterialTheme.typography.labelLarge.tabular(), color = NineColors.PrimaryText)
    }
}

/** "00:42" / "12:05" dari sisa detik. */
fun formatClock(sec: Long): String {
    val s = sec.coerceAtLeast(0)
    return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
}

fun formatTokens(n: Long): String = when {
    n >= 1_000_000 -> String.format(Locale.US, "%.2fM", n / 1_000_000.0)
    n >= 10_000 -> String.format(Locale.US, "%.1fk", n / 1_000.0)
    else -> String.format(Locale.US, "%,d", n)
}
