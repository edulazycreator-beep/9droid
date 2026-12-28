package com.ninedroid.app.ui.screens.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ninedroid.app.domain.story.StoryText
import com.ninedroid.app.ui.components.FullScreenDialog
import com.ninedroid.app.ui.components.IconCircleButton
import com.ninedroid.app.ui.components.MarkdownText
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.WrapRow
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.launch

internal const val STORY_COMMAND = "/cerita"

private val TARGETS = listOf(10_000, 30_000, 60_000, 100_000, 200_000)
private val GENRES = listOf("Bebas", "Fantasi", "Romansa", "Horor", "Misteri", "Petualangan", "Fiksi ilmiah", "Drama", "Komedi", "Sejarah", "Cerita anak")
private val VIEWS = listOf("Bebas", "Orang pertama (aku)", "Orang ketiga")

/** Formulir Mode Cerita: ide + panjang. Hasilnya satu pesan biasa, jadi bisa diulang & diedit seperti pesan lain. */
@Composable
internal fun StorySheet(onStart: (String) -> Unit, onDismiss: () -> Unit) {
    var idea by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf(30_000) }
    var custom by rememberSaveable { mutableStateOf("") }
    var genre by rememberSaveable { mutableStateOf(GENRES[0]) }
    var view by rememberSaveable { mutableStateOf(VIEWS[0]) }
    val typed = custom.filter { it.isDigit() }.take(7).toIntOrNull()
    val chars = (typed ?: target).coerceIn(StoryText.MIN, StoryText.MAX)
    val chapters = StoryText.chaptersFor(chars)
    Sheet(
        title = "Mode Cerita",
        subtitle = "Agent membuat kerangka, lalu menulis bab demi bab di satu kanvas sampai panjangnya tercapai.",
        onDismiss = onDismiss,
        footer = {
            PrimaryButton(
                "Tulis cerita", enabled = idea.isNotBlank(), modifier = Modifier.fillMaxWidth(),
                onClick = {
                    val extra = listOfNotNull(
                        genre.takeIf { it != GENRES[0] }?.let { "Genre: $it." }, view.takeIf { it != VIEWS[0] }?.let { "Sudut pandang: $it." }
                    ).joinToString(" ")
                    onStart("Tulis cerita ±${StoryText.fmt(chars)} karakter.${if (extra.isEmpty()) "" else " $extra"}\n\n${idea.trim()}")
                }
            )
        }
    ) {
        SoftTextField(
            value = idea, onValueChange = { idea = it }, label = "Ide cerita", singleLine = false, minLines = 4, maxLines = 12,
            placeholder = "mis. Penjaga mercusuar menemukan surat dari dirinya sendiri di masa depan"
        )
        StoryLabel("Panjang")
        WrapRow {
            TARGETS.forEach { t -> StoryChip("${StoryText.fmt(t / 1000)} ribu", typed == null && target == t) { target = t; custom = "" } }
        }
        SoftTextField(
            value = custom, onValueChange = { custom = it }, label = "Atau tulis jumlah karakter sendiri",
            placeholder = "${StoryText.fmt(StoryText.MIN)} – ${StoryText.fmt(StoryText.MAX)}",
            keyboardType = androidx.compose.ui.text.input.KeyboardType.Number
        )
        Text(
            "±${StoryText.fmt(chars)} karakter · sekitar ${StoryText.fmt(chars * 2 / 13)} kata · $chapters bab. " +
                "Perlu setidaknya ${chapters + 1} panggilan ke model, bisa beberapa kali lipat bila modelnya suka menulis pendek.",
            style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText
        )
        StoryLabel("Genre")
        WrapRow { GENRES.forEach { g -> StoryChip(g, genre == g) { genre = g } } }
        StoryLabel("Sudut pandang")
        WrapRow { VIEWS.forEach { v -> StoryChip(v, view == v) { view = v } } }
    }
}

@Composable
private fun StoryLabel(text: String) =
    Text(text, style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText, modifier = Modifier.padding(top = 8.dp))

@Composable
private fun StoryChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.background(if (selected) NineColors.InverseGround else NineColors.Surface, Radius.Pill)
            .pressable(scaleTo = 0.97f, onClick = onClick).padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (selected) NineColors.InverseText else NineColors.SecondaryText)
    }
}

/** Pembaca dokumen panjang: dirender per potongan, jadi 200 ribu karakter pun tetap ringan. Bab bisa dilompati. */
@Composable
internal fun LongReader(title: String, content: String, onDismiss: () -> Unit) {
    val parts = remember(content) { splitForReading(content) }
    val chapters = remember(parts) {
        parts.mapIndexedNotNull { i, p -> p.lineSequence().first().takeIf { it.startsWith("## ") }?.let { i to it.removePrefix("## ").trim() } }
    }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    FullScreenDialog(onDismiss) {
        Column(Modifier.fillMaxSize()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconCircleButton(NineIcons.Back, "Tutup", onDismiss)
                Column(Modifier.weight(1f).padding(start = 8.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, color = NineColors.PrimaryText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${StoryText.fmt(content.length)} karakter", style = MaterialTheme.typography.labelSmall, color = NineColors.TertiaryText)
                }
            }
            if (chapters.size > 1) Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                chapters.forEach { (at, name) -> StoryChip(name.take(34), false) { scope.launch { list.scrollToItem(at) } } }
            }
            LazyColumn(
                state = list, modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 22.dp, end = 22.dp, top = 8.dp, bottom = 40.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                items(parts) { MarkdownText(it) }
            }
        }
    }
}

/** Potongan ±2.500 karakter di batas paragraf; judul bab selalu memulai potongan baru. */
private fun splitForReading(text: String): List<String> {
    val out = mutableListOf<String>()
    val cur = StringBuilder()
    fun flush() { if (cur.isNotBlank()) out += cur.toString().trim(); cur.setLength(0) }
    for (p in text.split(Regex("\n{2,}"))) {
        if (p.startsWith("## ") || cur.length + p.length > 2_500) flush()
        cur.append(p).append("\n\n")
    }
    flush()
    return out
}
