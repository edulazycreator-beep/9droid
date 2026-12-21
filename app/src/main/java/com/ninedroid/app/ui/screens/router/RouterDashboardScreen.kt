package com.ninedroid.app.ui.screens.router

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.ninedroid.app.ui.components.ConfirmDialog
import com.ninedroid.app.ui.components.Divider
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.IconCircleButton
import com.ninedroid.app.ui.components.MiniStat
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.ProviderGlyph
import com.ninedroid.app.ui.components.ScreenHeader
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.components.SectionHeader
import com.ninedroid.app.ui.components.SoftSnackbarHost
import com.ninedroid.app.ui.components.Stat
import com.ninedroid.app.ui.components.StatusDot
import com.ninedroid.app.ui.components.StatusLabel
import com.ninedroid.app.ui.components.formatTokens
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.domain.pricing.PricingCatalog
import com.ninedroid.app.ui.components.Tag
import com.ninedroid.app.ui.screens.PreviewData
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineDroidTheme
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius
import com.ninedroid.app.ui.theme.tabular
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RouterDashboardRoute(viewModel: RouterDashboardViewModel, onOpenKeyPool: () -> Unit, onBack: (() -> Unit)? = null) {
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
        onBack = onBack,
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
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    onBack: (() -> Unit)? = null
) {
    var confirmReset by remember { mutableStateOf(false) }
    var expandedKey by rememberSaveable { mutableStateOf<String?>(null) }

    Box(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 32.dp)
        ) {
            item {
                ScreenHeader(
                    title = "Grup model",
                    subtitle = "${state.groups.size} grup · ${state.rows.size} key",
                    leading = onBack?.let { back -> { IconCircleButton(NineIcons.Back, "Kembali", back) } },
                    actions = {
                        IconCircleButton(NineIcons.Refresh, "Reset statistik", { confirmReset = true })
                        IconCircleButton(NineIcons.Key, "Kelola key", onOpenKeyPool)
                    }
                )
            }
            item { Hero(state) }
            item { Stats(state) }
            item { AgentGroupsCard() }
            item {
                Box(Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 24.dp)) {
                    if (state.rows.isEmpty()) {
                        PrimaryButton("Tambah API key", onClick = onOpenKeyPool, icon = NineIcons.Plus, modifier = Modifier.fillMaxWidth())
                    } else {
                        SecondaryButton(
                            text = if (state.testing) "Menguji semua key" else "Test semua key",
                            onClick = onTestAll,
                            icon = NineIcons.Pulse,
                            loading = state.testing,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (state.rows.isNotEmpty()) {
                item {
                    SectionHeader("Daftar API key", Modifier.padding(top = 8.dp)) {
                        GhostButton("Kelola", onClick = onOpenKeyPool, icon = NineIcons.ChevronRight, color = NineColors.TertiaryText)
                    }
                }
                items(state.rows, key = { it.key.id }) { row ->
                    Box(Modifier.animateItem()) {
                        KeyItem(
                            row = row,
                            now = now,
                            expanded = expandedKey == row.key.id,
                            onToggle = { expandedKey = if (expandedKey == row.key.id) null else row.key.id },
                            onTest = { onTestKey(row) },
                            onReset = { onResetKey(row) }
                        )
                    }
                }
            }

            item {
                SectionHeader("Aktivitas", Modifier.padding(top = 28.dp)) {
                    if (state.logs.isNotEmpty()) GhostButton("Bersihkan", onClick = onClearLogs, color = NineColors.TertiaryText)
                }
            }
            if (state.logs.isEmpty()) {
                item {
                    Text(
                        "Perpindahan ke key cadangan, key yang istirahat, dan hasil cek kesehatan akan muncul di sini.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = NineColors.FaintText,
                        modifier = Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 8.dp)
                    )
                }
            }
            items(state.logs.take(40), key = { "log-${it.id}" }) { log ->
                Box(Modifier.animateItem()) { LogItem(log) }
            }
        }
        SoftSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
    }

    if (confirmReset) {
        ConfirmDialog(
            title = "Reset statistik?",
            message = "Hitungan request dan estimasi token semua key kembali ke nol.",
            confirmLabel = "Reset",
            onConfirm = {
                onResetStats()
                confirmReset = false
            },
            onDismiss = { confirmReset = false }
        )
    }
}

@Composable
private fun Hero(state: RouterDashboardState) {
    val total = state.rows.size
    val usable = state.active
    val (status, sentence) = when {
        total == 0 -> KeyStatus.DISABLED to "Belum ada key. Tambahkan satu untuk mulai routing."
        state.error == 0 && state.cooldown == 0 -> KeyStatus.ACTIVE to "Semua rute sehat."
        usable == 0 -> KeyStatus.ERROR to "Tidak ada rute aktif saat ini."
        else -> KeyStatus.COOLDOWN to "Sebagian key sedang istirahat — key cadangan dipakai otomatis."
    }
    AmbientGlowBox(
        modifier = Modifier.fillMaxWidth(),
        intensity = 0.2f,
        spread = 0.85f,
        bias = Offset(0.8f, 0.35f)
    ) {
        Column(Modifier.padding(horizontal = NineSpacing.ScreenH, vertical = 32.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(usable.toString(), style = MaterialTheme.typography.displayLarge.tabular(), color = NineColors.PrimaryText)
                Text(
                    " / $total key aktif",
                    style = MaterialTheme.typography.titleMedium.tabular(),
                    color = NineColors.TertiaryText,
                    modifier = Modifier.padding(bottom = 10.dp)
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(status)
                Spacer(Modifier.width(8.dp))
                Text(sentence, style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText)
            }
        }
    }
}

@Composable
private fun Stats(state: RouterDashboardState) {
    Column(
        Modifier.padding(horizontal = NineSpacing.ScreenH),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        Row {
            Stat("Total request", String.format(Locale.US, "%,d", state.totalRequests), Modifier.weight(1f))
            Stat("Key aktif", state.active.toString(), Modifier.weight(1f), status = KeyStatus.ACTIVE)
        }
        Row {
            Stat("Istirahat", state.cooldown.toString(), Modifier.weight(1f), status = KeyStatus.COOLDOWN)
            Stat("Biaya bulan ini", PricingCatalog.formatUsd(state.monthCostMicros), Modifier.weight(1f), caption = "estimasi")
        }
        Row {
            Stat("Estimasi token", formatTokens(state.totalTokens), Modifier.weight(1f))
            Stat("Error", state.error.toString(), Modifier.weight(1f), status = KeyStatus.ERROR)
        }
    }
}

@Composable
private fun KeyItem(
    row: KeyRow,
    now: Long,
    expanded: Boolean,
    onToggle: () -> Unit,
    onTest: () -> Unit,
    onReset: () -> Unit
) {
    val k = row.key
    val remaining = if (k.status == KeyStatus.COOLDOWN) ((k.cooldownUntil - now) / 1000).coerceAtLeast(0L) else 0L
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .background(if (expanded) NineColors.Surface else NineColors.PageGround, Radius.Panel)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .pressable(scaleTo = 0.985f, onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProviderGlyph(row.provider?.type ?: ProviderType.CUSTOM)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(k.alias, style = MaterialTheme.typography.bodyLarge, color = NineColors.PrimaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${row.provider?.name ?: "?"} · ${k.modelOverride ?: row.provider?.defaultModel ?: "-"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = NineColors.TertiaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (k.budgetExceeded(PricingCatalog.currentMonth(now))) {
                Tag("Budget habis")
            } else {
                StatusLabel(k.status, remainingSec = remaining)
            }
        }
        AnimatedVisibility(visible = expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(
                Modifier.padding(start = 62.dp, end = 16.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    MiniStat("Request", String.format(Locale.US, "%,d", k.requestCount))
                    MiniStat("Token", formatTokens(k.tokenCount))
                    MiniStat("Latensi", if (k.lastLatencyMs > 0) "${k.lastLatencyMs} ms" else "—")
                    MiniStat("HTTP", k.lastHttpCode?.toString() ?: "—")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                    val month = PricingCatalog.currentMonth(now)
                    MiniStat(
                        "Biaya bulan ini",
                        PricingCatalog.formatUsd(k.costThisMonth(month)) +
                            if (k.budgetMicros > 0) " / ${PricingCatalog.formatUsd(k.budgetMicros)}" else ""
                    )
                    MiniStat("Rata-rata latensi", if (k.avgLatencyMs > 0) "${k.avgLatencyMs} ms" else "—")
                }
                k.lastError?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
                com.ninedroid.app.ui.components.WrapRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("Test", onClick = onTest, icon = NineIcons.Pulse)
                    if (k.status == KeyStatus.COOLDOWN || k.status == KeyStatus.ERROR) {
                        SecondaryButton("Aktifkan", onClick = onReset, icon = NineIcons.Refresh)
                    }
                }
            }
        }
    }
}

private val logTime = SimpleDateFormat("HH:mm:ss", Locale.US)

@Composable
private fun LogItem(log: RoutingLogEntity) {
    val status = when (log.event) {
        RoutingEvent.SUCCESS, RoutingEvent.RECOVERED -> KeyStatus.ACTIVE
        RoutingEvent.FALLBACK, RoutingEvent.COOLDOWN -> KeyStatus.COOLDOWN
        RoutingEvent.ERROR -> KeyStatus.ERROR
        RoutingEvent.TEST -> if ((log.httpCode ?: 0) in 200..299) KeyStatus.ACTIVE else KeyStatus.ERROR
    }
    val verb = when (log.event) {
        RoutingEvent.SUCCESS -> "Berhasil"
        RoutingEvent.FALLBACK -> "Pindah key"
        RoutingEvent.COOLDOWN -> "Istirahat"
        RoutingEvent.ERROR -> "Gagal"
        RoutingEvent.TEST -> "Health check"
        RoutingEvent.RECOVERED -> "Pulih"
    }
    Column(Modifier.padding(horizontal = NineSpacing.ScreenH)) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            verticalAlignment = Alignment.Top
        ) {
            StatusDot(status, Modifier.padding(top = 7.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "$verb · ${listOfNotNull(log.keyAlias, log.providerName).joinToString(" · ")}",
                    style = MaterialTheme.typography.labelMedium,
                    color = NineColors.SecondaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    log.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = NineColors.TertiaryText,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(logTime.format(Date(log.timestamp)), style = MaterialTheme.typography.labelSmall.tabular(), color = NineColors.FaintText)
        }
        Divider()
    }
}

@Preview(name = "Router", widthDp = 390, heightDp = 1500, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun RouterPreview() {
    NineDroidTheme {
        RouterDashboardScreen(
            state = PreviewData.routerState, now = PreviewData.NOW,
            onTestAll = {}, onTestKey = {}, onResetKey = {}, onOpenKeyPool = {}, onClearLogs = {}, onResetStats = {}
        )
    }
}

@Preview(name = "Router · Empty", widthDp = 390, heightDp = 844, showBackground = true, backgroundColor = 0xFF0A0A0C)
@Composable
private fun RouterEmptyPreview() {
    NineDroidTheme {
        RouterDashboardScreen(
            state = RouterDashboardState(), now = PreviewData.NOW,
            onTestAll = {}, onTestKey = {}, onResetKey = {}, onOpenKeyPool = {}, onClearLogs = {}, onResetStats = {}
        )
    }
}
