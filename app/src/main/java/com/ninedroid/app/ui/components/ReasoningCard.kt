package com.ninedroid.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ninedroid.app.data.model.KeyStatus
import com.ninedroid.app.domain.agent.AgentStep
import com.ninedroid.app.domain.agent.StepStatus
import com.ninedroid.app.domain.agent.StepType
import com.ninedroid.app.ui.theme.CodeStyle
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.SharpShape
import com.ninedroid.app.ui.theme.tabular

/**
 * Kartu collapsible "Reasoning & Tool Execution" untuk langkah ReAct.
 * Header ringkas: jumlah langkah, tool, dan iterasi. Isi: timeline langkah bernomor.
 */
@Composable
fun ReasoningCard(
    steps: List<AgentStep>,
    modifier: Modifier = Modifier,
    liveReasoning: String = "",
    running: Boolean = false,
    initiallyExpanded: Boolean = running
) {
    if (steps.isEmpty() && liveReasoning.isBlank()) return
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val toolCount = steps.count { it.type == StepType.TOOL_CALL }
    val iterations = steps.maxOfOrNull { it.iteration } ?: 0
    val busy = running || steps.any { it.status == StepStatus.RUNNING }
    val allSteps = if (liveReasoning.isNotBlank()) {
        steps + AgentStep(
            id = "live-reasoning",
            type = StepType.REASONING,
            title = "Reasoning (live)",
            output = liveReasoning,
            status = StepStatus.RUNNING,
            iteration = iterations.coerceAtLeast(1)
        )
    } else steps

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(NineColors.Surface, SharpShape)
            .border(1.dp, NineColors.Hairline, SharpShape)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    color = NineColors.PrimaryText,
                    trackColor = Color.Transparent,
                    strokeWidth = 1.5.dp
                )
            } else {
                Icon(NineIcons.Agents, contentDescription = null, tint = NineColors.SecondaryText, modifier = Modifier.size(16.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (busy) "Agent bekerja" else "Reasoning & Tool Execution",
                    style = MaterialTheme.typography.labelLarge,
                    color = NineColors.PrimaryText
                )
                Text(
                    buildString {
                        append("${allSteps.size} langkah")
                        if (toolCount > 0) append(" · $toolCount tool")
                        if (iterations > 0) append(" · $iterations iterasi")
                    },
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = NineColors.MutedText
                )
            }
            Icon(
                if (expanded) NineIcons.ChevronUp else NineIcons.ChevronDown,
                contentDescription = if (expanded) "Tutup" else "Buka",
                tint = NineColors.MutedText,
                modifier = Modifier.size(18.dp)
            )
        }
        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut()
        ) {
            Column {
                Hairline()
                allSteps.forEachIndexed { index, step ->
                    if (index > 0) Hairline()
                    StepItem(index + 1, step)
                }
            }
        }
    }
}

@Composable
private fun StepItem(number: Int, step: AgentStep) {
    var open by rememberSaveable(step.id) { mutableStateOf(step.status == StepStatus.ERROR) }
    val icon: ImageVector = when (step.type) {
        StepType.REASONING -> NineIcons.Agents
        StepType.TOOL_CALL -> NineIcons.Bolt
        StepType.ROUTING -> NineIcons.Swap
    }
    val kind = when (step.type) {
        StepType.REASONING -> "THOUGHT"
        StepType.TOOL_CALL -> "TOOL"
        StepType.ROUTING -> "FALLBACK"
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { open = !open }
                .padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                number.toString().padStart(2, '0'),
                style = MaterialTheme.typography.labelSmall.tabular(),
                color = NineColors.MutedText,
                modifier = Modifier.width(24.dp)
            )
            Icon(icon, contentDescription = null, tint = NineColors.SecondaryText, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(kind, style = MaterialTheme.typography.labelSmall, color = NineColors.MutedText)
                Text(
                    step.title,
                    style = MaterialTheme.typography.bodyMedium,
                    color = NineColors.PrimaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (step.durationMs > 0) {
                Text(
                    "${step.durationMs} ms",
                    style = MaterialTheme.typography.labelSmall.tabular(),
                    color = NineColors.MutedText
                )
                Spacer(Modifier.width(10.dp))
            }
            when (step.status) {
                StepStatus.RUNNING -> CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    color = NineColors.PrimaryText,
                    trackColor = Color.Transparent,
                    strokeWidth = 1.5.dp
                )
                StepStatus.DONE -> StatusDot(KeyStatus.ACTIVE)
                StepStatus.ERROR -> StatusDot(KeyStatus.ERROR)
            }
        }
        if (open) {
            Column(
                modifier = Modifier.padding(start = 48.dp, end = 14.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (step.input.isNotBlank()) {
                    Text("INPUT", style = MaterialTheme.typography.labelSmall, color = NineColors.MutedText)
                    MonoPanel(step.input)
                }
                if (step.output.isNotBlank()) {
                    if (step.type == StepType.TOOL_CALL) {
                        Text("OUTPUT", style = MaterialTheme.typography.labelSmall, color = NineColors.MutedText)
                        MonoPanel(step.output)
                    } else {
                        Text(step.output, style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText)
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
            .heightIn(max = 260.dp)
            .background(NineColors.CodeGround, SharpShape)
            .border(1.dp, NineColors.Hairline, SharpShape)
            .verticalScroll(rememberScrollState())
            .horizontalScroll(rememberScrollState())
            .padding(12.dp)
    ) {
        Text(text.take(6000), style = CodeStyle, softWrap = false)
    }
}
