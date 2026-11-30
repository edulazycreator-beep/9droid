package com.ninedroid.app.ui.router

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NetworkCheck
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.local.entity.RoutingLogEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.RoutingEvent
import com.ninedroid.app.ui.components.EmptyState
import com.ninedroid.app.ui.components.SectionTitle
import com.ninedroid.app.ui.components.StatusChip
import com.ninedroid.app.ui.components.formatTokens
import com.ninedroid.app.ui.components.statusColor
import com.ninedroid.app.ui.theme.LocalStatusColors
import com.ninedroid.app.ui.theme.MonoStyle
import com.ninedroid.app.ui.theme.NineIcons
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouterDashboardScreen(viewModel: RouterDashboardViewModel, onOpenKeys: () -> Unit) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var menuOpen by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Router Dashboard") },
                actions = {
                    IconButton(onClick = { menuOpen = true }) { Icon(Icons.Filled.MoreVert, "Menu") }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Reset statistik") },
                            leadingIcon = { Icon(Icons.Filled.RestartAlt, null) },
                            onClick = { viewModel.resetStats(); menuOpen = false }
                        )
                        DropdownMenuItem(
                            text = { Text("Hapus log routing") },
                            leadingIcon = { Icon(Icons.Filled.DeleteSweep, null) },
                            onClick = { viewModel.clearLogs(); menuOpen = false }
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    StatCard("Active", state.active.toString(), LocalStatusColors.current.active, Modifier.weight(1f))
                    StatCard("Cooldown", state.cooldown.toString(), LocalStatusColors.current.cooldown, Modifier.weight(1f))
                    StatCard("Error", state.error.toString(), LocalStatusColors.current.error, Modifier.weight(1f))
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    StatCard("Total request", state.totalRequests.toString(), MaterialTheme.colorScheme.secondary, Modifier.weight(1f))
                    StatCard("Est. token", formatTokens(state.totalTokens), MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                }
            }
            item {
                Button(
                    onClick = viewModel::testAll,
                    enabled = !state.testing && state.rows.isNotEmpty(),
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    if (state.testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Menguji semua key…")
                    } else {
                        Icon(Icons.Filled.NetworkCheck, null)
                        Spacer(Modifier.width(10.dp))
                        Text("Test All Keys")
                    }
                }
            }

            item { SectionTitle("Status API Key (${state.rows.size})") }
            if (state.rows.isEmpty()) {
                item {
                    EmptyState(
                        icon = NineIcons.KeyPool,
                        title = "Key pool kosong",
                        message = "Tambahkan provider dan API key untuk mulai routing.",
                        action = { OutlinedButton(onClick = onOpenKeys) { Text("Buka Key Pool") } }
                    )
                }
            }
            items(state.rows, key = { it.key.id }) { row ->
                KeyStatusCard(row, now, onTest = { viewModel.testKey(row.key) }, onReset = { viewModel.resetKey(row.key.id) })
            }

            item { SectionTitle("Live log routing") }
            if (state.logs.isEmpty()) {
                item {
                    Text(
                        "Belum ada aktivitas routing.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
            items(state.logs, key = { "log-${it.id}" }) { LogRow(it) }
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Spacer(Modifier.width(6.dp))
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(6.dp))
            Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun KeyStatusCard(row: KeyRow, now: Long, onTest: () -> Unit, onReset: () -> Unit) {
    val k = row.key
    val remainingSec = if (k.status == KeyStatus.COOLDOWN) ((k.cooldownUntil - now) / 1000).coerceAtLeast(0L) else 0L
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(k.alias, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${row.provider?.name ?: "?"} · ${k.modelOverride ?: row.provider?.defaultModel ?: "-"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                StatusChip(
                    k.status,
                    label = if (k.status == KeyStatus.COOLDOWN) "COOLDOWN ${formatCountdown(remainingSec)}" else k.status.name
                )
            }
            if (k.status == KeyStatus.COOLDOWN) {
                val remaining = remainingSec.toFloat()
                LinearProgressIndicator(
                    progress = { (remaining / maxOf(60f, remaining)).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = statusColor(KeyStatus.COOLDOWN)
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Metric("Request", k.requestCount.toString())
                Metric("Token", formatTokens(k.tokenCount))
                Metric("Latency", if (k.lastLatencyMs > 0) "${k.lastLatencyMs} ms" else "-")
                Metric("HTTP", k.lastHttpCode?.toString() ?: "-")
            }
            if (row.groups.isNotEmpty()) {
                Text(
                    "Group: ${row.groups.joinToString()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            k.lastError?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = statusColor(KeyStatus.ERROR),
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onTest, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                    Text("Test")
                }
                if (k.status == KeyStatus.COOLDOWN || k.status == KeyStatus.ERROR) {
                    OutlinedButton(onClick = onReset, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp)) {
                        Text("Aktifkan ulang")
                    }
                }
            }
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Column {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.labelLarge)
    }
}

private val timeFmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

@Composable
private fun LogRow(log: RoutingLogEntity) {
    val c = LocalStatusColors.current
    val color = when (log.event) {
        RoutingEvent.SUCCESS, RoutingEvent.RECOVERED -> c.active
        RoutingEvent.FALLBACK, RoutingEvent.COOLDOWN -> c.cooldown
        RoutingEvent.ERROR -> c.error
        RoutingEvent.TEST -> MaterialTheme.colorScheme.secondary
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            Modifier
                .padding(top = 5.dp)
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(
                    log.event.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = color,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    listOfNotNull(log.providerName, log.keyAlias).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    timeFmt.format(Date(log.timestamp)),
                    style = MonoStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Text(
                log.message + (log.httpCode?.let { " [HTTP $it]" } ?: "") +
                    (if (log.latencyMs > 0) " · ${log.latencyMs} ms" else ""),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun formatCountdown(sec: Long): String {
    val m = sec / 60
    val s = sec % 60
    return if (m > 0) "${m}m ${s}s" else "${s}s"
}
