package com.ninedroid.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.domain.agent.AgentStep
import com.ninedroid.app.domain.agent.StepStatus
import com.ninedroid.app.domain.agent.StepType
import com.ninedroid.app.ui.theme.CodeStyle
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import com.ninedroid.app.ui.theme.tabular

/**
 * Jejak "Reasoning & Tool Execution" yang ringan: satu baris ringkas saat tertutup,
 * timeline vertikal saat dibuka. Langkah ReAct tetap terbaca tanpa mendominasi jawaban.
 */
@Composable
fun ReasoningCard(
    steps: List<AgentStep>,
    modifier: Modifier = Modifier,
    liveReasoning: String = "",
    running: Boolean = false
) {
    if (steps.isEmpty() && liveReasoning.isBlank()) return
    var expanded by rememberSaveable { mutableStateOf(false) }
    val rotation by animateFloatAsState(if (expanded) 90f else 0f, label = "chevron")
    val toolCount = steps.count { it.type == StepType.TOOL_CALL }
    val iterations = steps.maxOfOrNull { it.iteration } ?: 0
    val busy = running || steps.any { it.status == StepStatus.RUNNING }
    val all = if (liveReasoning.isNotBlank()) {
        steps + AgentStep(
            id = "live-reasoning",
            type = StepType.REASONING,
            title = "Sedang berpikir",
            output = liveReasoning,
            status = StepStatus.RUNNING,
            iteration = iterations.coerceAtLeast(1)
        )
    } else steps
    val current = all.lastOrNull()
    // Lama berpikir live ala Claude: "Berpikir 4 dtk" → setelah selesai "Berpikir selama 6 dtk".
    val thinkingLive = liveReasoning.isNotBlank()
    val thinkStart = androidx.compose.runtime.remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    if (thinkingLive && thinkStart.longValue == 0L) thinkStart.longValue = System.currentTimeMillis()
    if (!thinkingLive && thinkStart.longValue != 0L) thinkStart.longValue = 0L
    val thinkElapsed by androidx.compose.runtime.produceState(0L, thinkingLive) {
        while (thinkingLive) {
            value = System.currentTimeMillis() - thinkStart.longValue
            kotlinx.coroutines.delay(1_000)
        }
    }
    val thinkMs = steps.filter { it.type == StepType.REASONING }.sumOf { it.durationMs }
    val workMs = steps.sumOf { it.durationMs }

    Column(modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .pressable(scaleTo = 0.98f) { expanded = !expanded }
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    color = NineColors.SecondaryText,
                    trackColor = Color.Transparent,
                    strokeWidth = 1.5.dp
                )
            } else {
                Icon(NineIcons.Agents, null, tint = NineColors.TertiaryText, modifier = Modifier.size(14.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text(
                buildString {
                    if (busy && thinkingLive) {
                        append("Berpikir")
                        if (thinkElapsed >= 1_000) append(" ").append(formatDuration(thinkElapsed)) else append("…")
                    } else if (busy && current != null) {
                        append(StepLabels.title(current))
                        current.children.lastOrNull()?.let { c -> append(" › ").append(StepLabels.title(c)) }
                        if (all.size > 1) append(" · langkah ${all.size}")
                    }
                    else {
                        // Ringkasan satu baris; ketuk untuk melihat semua langkah.
                        if (thinkMs >= 1_000) append("Berpikir selama ${formatDuration(thinkMs)}") else append("Berpikir")
                        if (toolCount > 0) append(" · $toolCount langkah")
                        if (toolCount > 0 && workMs >= 1_000) append(" · ${formatDuration(workMs)}")
                        if (iterations > 1) append(" · $iterations iterasi")
                    }
                },
                style = MaterialTheme.typography.labelMedium,
                color = NineColors.TertiaryText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                NineIcons.ChevronRight, if (expanded) "Tutup" else "Buka",
                tint = NineColors.FaintText,
                modifier = Modifier
                    .size(14.dp)
                    .rotate(rotation)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column(Modifier.padding(top = 8.dp, bottom = 4.dp)) {
                // Langkah sama yang berurutan (mis. menunggu proses berkali-kali) digabung.
                val grouped = mutableListOf<Pair<AgentStep, Int>>()
                for (s in all) {
                    val last = grouped.lastOrNull()
                    if (last != null && s.type == StepType.TOOL_CALL && last.first.type == StepType.TOOL_CALL &&
                        s.children.isEmpty() && last.first.children.isEmpty() &&
                        StepLabels.title(s) == StepLabels.title(last.first)
                    ) {
                        grouped[grouped.lastIndex] = s to (last.second + 1)
                    } else grouped += s to 1
                }
                val rows = foldSteps(grouped, busy)
                rows.forEachIndexed { index, row ->
                    val isLast = index == rows.lastIndex
                    if (row.size == 1) TraceStep(row[0].first, isLast = isLast, repeat = row[0].second)
                    else FoldedSteps(row, isLast)
                }
            }
        }
    }
}

/**
 * Langkah selesai yang berurutan dilipat jadi satu baris. Yang gagal, pikiran, dan (selama bekerja) dua langkah
 * terakhir tetap terbuka. Tidak dilipat bila semuanya akan jadi satu lipatan saja.
 */
private fun foldSteps(items: List<Pair<AgentStep, Int>>, busy: Boolean): List<List<Pair<AgentStep, Int>>> {
    val out = mutableListOf<MutableList<Pair<AgentStep, Int>>>()
    val keepFrom = if (busy) items.size - 2 else items.size
    var open = false
    items.forEachIndexed { i, it ->
        val s = it.first
        val foldable = i < keepFrom && s.type != StepType.REASONING && s.status == StepStatus.DONE &&
            s.children.none { c -> c.status == StepStatus.ERROR }
        if (foldable && open) out.last() += it else out += mutableListOf(it)
        open = foldable
    }
    if (out.size == 1) return items.map { listOf(it) }
    return out.flatMap { g -> if (g.size >= 3) listOf(g) else g.map { listOf(it) } }
}

@Composable
private fun FoldedSteps(steps: List<Pair<AgentStep, Int>>, isLast: Boolean) {
    var open by rememberSaveable(steps.first().first.id) { mutableStateOf(false) }
    val tools = steps.filter { it.first.type == StepType.TOOL_CALL }
    val count = if (tools.isEmpty()) steps.sumOf { it.second } else tools.sumOf { it.second }
    val ms = steps.sumOf { it.first.durationMs }
    Row(Modifier.height(IntrinsicSize.Min)) {
        Column(Modifier.width(14.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(7.dp))
            StatusDot(KeyStatus.ACTIVE, size = 7.dp)
            if (!isLast || open) Box(Modifier.padding(top = 4.dp).width(1.dp).weight(1f).background(NineColors.Divider))
        }
        Spacer(Modifier.width(12.dp))
        Column(
            Modifier
                .weight(1f)
                .pressable(scaleTo = 0.99f) { open = !open }
                .padding(bottom = if (isLast && !open) 0.dp else 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "$count langkah" + (stepDuration(ms)?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.labelMedium, color = NineColors.SecondaryText, modifier = Modifier.weight(1f)
                )
                Icon(
                    if (open) NineIcons.ChevronUp else NineIcons.ChevronDown, if (open) "Lipat" else "Lihat langkah",
                    tint = NineColors.FaintText, modifier = Modifier.size(14.dp)
                )
            }
            if (!open && tools.isNotEmpty()) Text(
                tools.map { StepLabels.title(it.first) }.distinct().joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = NineColors.FaintText,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
    }
    if (open) steps.forEachIndexed { i, (s, n) -> TraceStep(s, isLast = isLast && i == steps.lastIndex, repeat = n) }
}

@Composable
private fun TraceStep(step: AgentStep, isLast: Boolean, repeat: Int = 1) {
    var open by rememberSaveable(step.id) { mutableStateOf(false) }
    val kind = when (step.type) {
        StepType.REASONING -> "Pikiran"
        StepType.TOOL_CALL -> "Tool"
        StepType.ROUTING -> "Pindah rute"
    }
    val dotStatus = when (step.status) {
        StepStatus.RUNNING -> KeyStatus.COOLDOWN
        StepStatus.DONE -> if (step.type == StepType.TOOL_CALL) KeyStatus.ACTIVE else KeyStatus.DISABLED
        StepStatus.ERROR -> KeyStatus.ERROR
    }
    Row(Modifier.height(IntrinsicSize.Min)) {
        // Rel timeline
        Column(
            Modifier
                .width(14.dp)
                .fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(7.dp))
            StatusDot(dotStatus, size = 7.dp)
            if (!isLast) {
                Box(
                    Modifier
                        .padding(top = 4.dp)
                        .width(1.dp)
                        .weight(1f)
                        .background(NineColors.Divider)
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(
            Modifier
                .weight(1f)
                .padding(bottom = if (isLast) 0.dp else 14.dp)
        ) {
            Row(
                Modifier.pressable(scaleTo = 0.99f) { open = !open },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    when (step.type) {
                        StepType.REASONING -> kind
                        StepType.TOOL_CALL -> StepLabels.title(step) + if (repeat > 1) " ×$repeat" else ""
                        else -> step.title.ifBlank { kind }
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = NineColors.SecondaryText,
                    modifier = Modifier.weight(1f)
                )
                stepDuration(step.durationMs)?.let {
                    Text(it, style = MaterialTheme.typography.labelSmall.tabular(), color = NineColors.FaintText)
                }
            }
            if (step.type != StepType.TOOL_CALL && step.output.isNotBlank()) {
                Text(
                    step.output,
                    style = MaterialTheme.typography.bodySmall,
                    color = NineColors.TertiaryText,
                    maxLines = if (open) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.pressable(scaleTo = 1f) { open = !open }
                )
            }
            if (step.type == StepType.TOOL_CALL) {
                if (!open) {
                    StepLabels.detail(step)?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = NineColors.FaintText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    Column(Modifier.padding(top = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Detail teknis · ${step.title}", style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
                        if (step.input.isNotBlank()) MonoPanel(StepLabels.rawInput(step))
                        if (step.output.isNotBlank()) MonoPanel(step.output)
                    }
                }
            }
            if (step.children.isNotEmpty()) {
                Column(
                    Modifier
                        .padding(top = 10.dp)
                        .fillMaxWidth()
                        .background(NineColors.Surface, Radius.Small)
                        .padding(start = 10.dp, end = 10.dp, top = 10.dp, bottom = 10.dp)
                ) {
                    step.children.forEachIndexed { i, child ->
                        TraceStep(child, isLast = i == step.children.lastIndex)
                    }
                }
            }
        }
    }
}

@Composable
private fun MonoPanel(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 240.dp)
            .background(NineColors.CodeGround, Radius.Small)
            .verticalScroll(rememberScrollState())
            .horizontalScroll(rememberScrollState())
            .padding(12.dp)
    ) {
        Text(text.take(6000), style = CodeStyle.copy(fontSize = MaterialTheme.typography.labelSmall.fontSize), softWrap = false)
    }
}

/** "4,2 dtk" · "1 mnt 12 dtk"; di bawah 1 detik tidak ditampilkan. */
internal fun stepDuration(ms: Long): String? = when {
    ms < 1_000 -> null
    ms < 10_000 -> "${ms / 1_000},${ms % 1_000 / 100} dtk"
    else -> formatDuration(ms)
}

/** 4 dtk · 1 mnt 12 dtk */
internal fun formatDuration(ms: Long): String {
    val sec = (ms / 1_000).coerceAtLeast(1)
    return if (sec < 60) "$sec dtk" else "${sec / 60} mnt ${sec % 60} dtk"
}
