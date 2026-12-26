package com.ninedroid.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.Radius

/** Kerangka abu-abu berdenyut halus selama isi dimuat. */
@Composable
fun SkeletonLines(modifier: Modifier = Modifier, widths: List<Float> = listOf(1f, 0.85f, 0.6f)) {
    val pulse by rememberInfiniteTransition(label = "skeleton")
        .animateFloat(0.45f, 1f, infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "alpha")
    Column(
        modifier
            .fillMaxWidth()
            .semantics { contentDescription = "Memuat" }
            .graphicsLayer { alpha = pulse },
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        widths.forEach { Box(Modifier.fillMaxWidth(it).height(14.dp).background(NineColors.Elevated, Radius.Pill)) }
    }
}

/** Kerangka percakapan: gelembung pengguna di kanan, baris jawaban di kiri. */
@Composable
fun SkeletonChat(modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(28.dp)) {
        repeat(2) {
            Box(Modifier.align(Alignment.End).fillMaxWidth(0.55f).height(42.dp).background(NineColors.Elevated, Radius.Field))
            SkeletonLines(widths = listOf(1f, 0.92f, 0.97f, 0.5f))
        }
    }
}
