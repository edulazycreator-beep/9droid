package com.ninedroid.app.ui.screens.router

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.local.entity.RoutingLogEntity
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.data.model.ProviderType
import com.ninedroid.app.data.model.RoutingEvent
import com.ninedroid.app.ui.components.AmbientGlowBox
import com.ninedroid.app.ui.components.Hairline
import com.ninedroid.app.ui.components.InlineMetric
import com.ninedroid.app.ui.components.KeyBadge
import com.ninedroid.app.ui.components.MetricTile
import com.ninedroid.app.ui.components.ProviderGlyph
import com.ninedroid.app.ui.components.ScreenTopBar
import com.ninedroid.app.ui.components.SectionLabel
import com.ninedroid.app.ui.components.SharpCard
import com.ninedroid.app.ui.components.SharpConfirmDialog
import com.ninedroid.app.ui.components.SharpSnackbarHost
import com.ninedroid.app.ui.components.SquareButton
import com.ninedroid.app.ui.components.SquareIconButton
import com.ninedroid.app.ui.components.SquareTextButton
import com.ninedroid.app.ui.components.StatusDot
import com.ninedroid.app.ui.components.formatTokens
import com.ninedroid.app.ui.screens.PreviewData
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.tabular
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RouterDashboardRoute(viewModel: RouterDashboardViewModel, onOpenKeyPool: () -> Unit) {
    val state by viewModel.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }
    RouterDashboardScreen(
        state = state,
        now = now,
        onTestAll = viewModel::testAll,
        onTestKey = { viewModel.testKey(it.key) },
        onResetKey = { viewModel.resetKey(it.key.id) },
        onOpenKeyPool = onOpenKeyPool,
        onClearLogs = viewModel::clearLogs,
        onResetStats = viewModel::resetStats,
        snackbar = snackbar
    )
}

@Composable
fun RouterDashboardScreen(
    state: RouterDashboardState,
    now: Long,
    onTestAll: () -> Unit,
    onTestKey: (KeyRow) -> Unit,
    onResetKey: (KeyRow) -> Unit,
    onOpenKeyPool: () -> Unit,
    onClearLogs: () -> Unit,
    onResetStats: () -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() }
) {
    var confirmReset by remember { mutableStateOf(false) }
    Box(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
    ) {
        Column(Modifier.fillMaxSize()) {
            ScreenTopBar(
                title = "Router",
                subtitle = "${state.groups.size} GROUP · ${state.rows.size} KEY",
                actions = {
                    SquareIconButton(icon = NineIcons.Key, contentDescription = "Kelola Key Pool", onClick = onOpenKeyPool)
                    SquareIconButton(icon = NineIcons.Refresh, contentDescription = "Reset statistik", onClick = { confirmReset = true })
                }
            )
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = NineSpacing.ScreenH, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item { HeroStatus(state) }
                item { Spacer(Modifier.height(4.dp)) }
                item { MetricGrid(state) }
                item {
                    SquareButton(
                        text = if (state.testing) "Menguji semua key…" else "Test All Keys",
                        onClick = onTestAll,
                        icon = NineIcons.Pulse,
                        loading = state.testing,
                        enabled = state.rows.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                item {
                    Column {
                        Spacer(Modifier.height(16.dp))
                        SectionLabel("Key Pool") {
                            SquareTextButton("Kelola", onClick = onOpenKeyPool, icon = NineIcons.ChevronRight)
                        }
                    }
                }
                if (state.rows.isEmpty()) {
                    item {
                        SharpCard {
                            Text("Belum ada API key", style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText)
                            Text(
                                "Tambahkan provider OpenAI, Anthropic, Gemini, DeepSeek, atau endpoint custom.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = NineColors.MutedText
                            )
                            SquareButton("Buka Key Pool", onClick = onOpenKeyPool, icon = NineIcons.Key, compact = true)
                        }
                    }
                }
                items(state.rows, key = { it.key.id }) { row ->
                    KeyPoolRow(row, now, onTest = { onTestKey(row) }, onReset = { onResetKey(row) })
                }

                item {
                    Column {
                        Spacer(Modifier.height(16.dp))
                        SectionLabel("Live Fallback Log") {
                            if (state.logs.isNotEmpty()) SquareTextButton("Bersihkan", onClick = onClearLogs)
                        }
                    }
                }
                if (state.logs.isEmpty()) {
                    item {
                        Text("Belum ada aktivitas routing.", style = MaterialTheme.typography.bodyMedium, color = NineColors.MutedText)
                    }
                } else {
                    item { LogPanel(state.logs.take(40)) }
                }
            }
        }
        SharpSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    if (confirmReset) {
        SharpConfirmDialog(
            title = "Reset statistik?",
            message = "Hitungan request dan estimasi token semua key akan dikembalikan ke nol.",
            confirmLabel = "Reset statistik",
            onConfirm = {
                onResetStats()
                confirmReset = false
            },
            onDismiss = { confirmReset = false }
        )
    }
}

@Composable
private fun HeroStatus(state: RouterDashboardState) {
    val total = state.rows.size
    val usable = state.active
    val headline = when {
        total == 0 -> "Belum dikonfigurasi"
        state.error == 0 && state.cooldown == 0 -> "Semua rute sehat"
        usable == 0 -> "Tidak ada rute aktif"
        else -> "Routing terdegradasi"
    }
    val worst = when {
        total == 0 -> KeyStatus.DISABLED
        usable == 0 -> KeyStatus.ERROR
        state.error > 0 || state.cooldown > 0 -> KeyStatus.COOLDOWN
        else -> KeyStatus.ACTIVE
    }
    AmbientGlowBox(
        modifier = Modifier.fillMaxWidth(),
        intensity = 0.22f,
        spread = 0.9f,
        bias = Offset(0.85f, 0.2f)
    ) {
        Column(Modifier.padding(vertical = 18.dp)) {
            SharpCard(
                modifier = Modifier.fillMaxWidth(),
                color = NineColors.Surface.copy(alpha = 0.92f),
                contentPadding = PaddingValues(22.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(worst, size = 8.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("STATUS ROUTER", style = MaterialTheme.typography.labelSmall, color = NineColors.MutedText)
                }
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        "$usable",
                        style = MaterialTheme.typography.displayLarge.tabular(),
                        color = NineColors.PrimaryText
                    )
                    Text(
                        " / $total aktif",
                        style = MaterialTheme.typography.titleLarge.tabular(),
                        color = NineColors.MutedText,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )
                }
                Text(headline, style = MaterialTheme.typography.headlineSmall, color = NineColors.PrimaryText)
                Hairline()
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    InlineMetric("Cooldown", state.cooldown.toString())
                    InlineMetric("Error", state.error.toString())
                    InlineMetric("Nonaktif", state.disabled.toString())
                    InlineMetric("Group", state.groups.size.toString())
                }
            }
        }
    }
}

@Composable
private fun MetricGrid(state: RouterDashboardState) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricTile(
                label = "Total Requests",
                value = String.format(Locale.US, "%,d", state.totalRequests),
                caption = "semua key",
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                label = "Active Keys",
                value = state.active.toString().padStart(2, '0'),
                caption = "dari ${state.rows.size} key",
                indicator = KeyStatus.ACTIVE,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            MetricTile(
                label = "Cooldown",
                value = state.cooldown.toString().padStart(2, '0'),
                caption = "rate-limited",
                indicator = KeyStatus.COOLDOWN,
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                label = "Est. Tokens",
                value = formatTokens(state.totalTokens),
                caption = "prompt + output",
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun KeyPoolRow(row: KeyRow, now: Long, onTest: () -> Unit, onReset: () -> Unit) {
    val k = row.key
    val remaining = if (k.status == KeyStatus.COOLDOWN) ((k.cooldownUntil - now) / 1000).coerceAtLeast(0L) else 0L
    SharpCard(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProviderGlyph(row.provider?.type ?: ProviderType.CUSTOM)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(k.alias, style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${row.provider?.name ?: "?"} · ${k.modelOverride ?: row.provider?.defaultModel ?: "-"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = NineColors.MutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            KeyBadge(k.status, remaining)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            InlineMetric("Req", String.format(Locale.US, "%,d", k.requestCount))
            InlineMetric("Token", formatTokens(k.tokenCount))
            InlineMetric("Latency", if (k.lastLatencyMs > 0) "${k.lastLatencyMs}ms" else "—")
            InlineMetric("HTTP", k.lastHttpCode?.toString() ?: "—")
        }
        k.lastError?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.SecondaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SquareButton("Test", onClick = onTest, compact = true, icon = NineIcons.Pulse)
            if (k.status == KeyStatus.COOLDOWN || k.status == KeyStatus.ERROR) {
                SquareButton("Aktifkan", onClick = onReset, compact = true, icon = NineIcons.Refresh)
            }
        }
    }
}

private val logTime = SimpleDateFormat("HH:mm:ss", Locale.US)

@Composable
private fun LogPanel(logs: List<RoutingLogEntity>) {
    SharpCard(contentPadding = PaddingValues(0.dp), verticalArrangement = Arrangement.Top) {
        logs.forEachIndexed { i, log ->
            if (i > 0) Hairline()
            LogLine(log)
        }
    }
}

@Composable
private fun LogLine(log: RoutingLogEntity) {
    val status = when (log.event) {
        RoutingEvent.SUCCESS, RoutingEvent.RECOVERED -> KeyStatus.ACTIVE
        RoutingEvent.FALLBACK, RoutingEvent.COOLDOWN -> KeyStatus.COOLDOWN
        RoutingEvent.ERROR -> KeyStatus.ERROR
        RoutingEvent.TEST -> if ((log.httpCode ?: 0) in 200..299) KeyStatus.ACTIVE else KeyStatus.ERROR
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            logTime.format(Date(log.timestamp)),
            style = MaterialTheme.typography.labelSmall.tabular(),
            color = NineColors.MutedText,
            modifier = Modifier.width(62.dp).padding(top = 2.dp)
        )
        StatusDot(status, Modifier.padding(top = 5.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Row {
                Text(log.event.name, style = MaterialTheme.typography.labelSmall, color = NineColors.PrimaryText)
                Spacer(Modifier.width(8.dp))
                Text(
                    listOfNotNull(log.providerName, log.keyAlias).joinToString(" · "),
                    style = MaterialTheme.typography.labelSmall,
                    color = NineColors.MutedText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                log.message + (log.httpCode?.let { "  [$it]" } ?: "") + (if (log.latencyMs > 0) "  ${log.latencyMs}ms" else ""),
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = NineColors.SecondaryText,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Preview(name = "Router Dashboard", widthDp = 390, heightDp = 1500, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun RouterDashboardPreview() {
    NineDroidTheme {
        RouterDashboardScreen(
            state = PreviewData.routerState,
            now = PreviewData.NOW,
            onTestAll = {}, onTestKey = {}, onResetKey = {}, onOpenKeyPool = {}, onClearLogs = {}, onResetStats = {}
        )
    }
}

@Preview(name = "Router · Testing", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun RouterTestingPreview() {
    NineDroidTheme {
        RouterDashboardScreen(
            state = PreviewData.routerState.copy(testing = true),
            now = PreviewData.NOW,
            onTestAll = {}, onTestKey = {}, onResetKey = {}, onOpenKeyPool = {}, onClearLogs = {}, onResetStats = {}
        )
    }
}

@Preview(name = "Router · Empty", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun RouterEmptyPreview() {
    NineDroidTheme {
        RouterDashboardScreen(
            state = RouterDashboardState(),
            now = PreviewData.NOW,
            onTestAll = {}, onTestKey = {}, onResetKey = {}, onOpenKeyPool = {}, onClearLogs = {}, onResetStats = {}
        )
    }
}
