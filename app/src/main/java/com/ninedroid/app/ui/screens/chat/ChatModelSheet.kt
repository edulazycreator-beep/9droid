package com.ninedroid.app.ui.screens.chat

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.data.local.entity.ProviderEntity
import com.ninedroid.app.domain.pricing.PricingCatalog
import com.ninedroid.app.domain.router.ModelPick
import com.ninedroid.app.ui.components.ChoiceRow
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.ListRow
import com.ninedroid.app.ui.components.Sheet
import com.ninedroid.app.ui.components.SkeletonLines
import com.ninedroid.app.ui.components.SoftTextField
import com.ninedroid.app.ui.components.pressable
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.CancellationException

/** Daftar model per provider selama aplikasi terbuka, supaya tidak diunduh ulang tiap kali sheet dibuka. */
private val modelCache = java.util.concurrent.ConcurrentHashMap<String, List<String>>()

/** Bukan model percakapan: embedding, suara, moderasi, dsb. */
private val NOT_CHAT = Regex("(?i)embed|whisper|tts|moderation|rerank|transcri|speech|realtime|-audio|(^|[/_-])(bge|veo|sora|lyria)")

/** Model aktif chat ini sebagai tombol kecil; ketuk untuk memilih provider & model. */
@Composable
internal fun ChatModelPill(sessionId: String?, autoName: String?) {
    val c = (LocalContext.current.applicationContext as NineDroidApplication).container
    val pick = c.modelPicks.picks.collectAsState().value[sessionId.orEmpty()]
    val providers by c.providerRepository.providers.collectAsState(emptyList())
    var open by remember { mutableStateOf(false) }
    if (open) ChatModelSheet(sessionId, autoName) { open = false }
    Row(
        Modifier
            .background(NineColors.Surface, Radius.Pill)
            .pressable(scaleTo = 0.97f) { open = true }
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(NineIcons.Router, null, tint = NineColors.SecondaryText, modifier = Modifier.size(16.dp))
        Text(
            if (pick == null) "Model: Otomatis" else
                listOfNotNull(providers.firstOrNull { it.id == pick.providerId }?.name, pick.shortName).joinToString(" · "),
            style = MaterialTheme.typography.labelLarge, color = NineColors.PrimaryText,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
        )
        Icon(NineIcons.ChevronDown, "Ganti model", tint = NineColors.TertiaryText, modifier = Modifier.size(14.dp))
    }
}

/** Pilih provider lalu model, khusus untuk satu chat. */
@Composable
internal fun ChatModelSheet(sessionId: String?, autoName: String?, onDismiss: () -> Unit) {
    val c = (LocalContext.current.applicationContext as NineDroidApplication).container
    val pick = c.modelPicks.picks.collectAsState().value[sessionId.orEmpty()]
    val recent by c.modelPicks.recent.collectAsState()
    val allProviders by c.providerRepository.providers.collectAsState(emptyList())
    val keys by c.providerRepository.keys.collectAsState(emptyList())
    val keyCount = keys.groupingBy { it.providerId }.eachCount()
    val providers = allProviders.filter { it.enabled && (keyCount[it.id] ?: 0) > 0 }
    var provider by remember { mutableStateOf<ProviderEntity?>(null) }
    fun choose(p: ModelPick?) { c.modelPicks.set(sessionId, p); onDismiss() }

    val chosen = provider
    Sheet(
        title = chosen?.name ?: "Model untuk chat ini",
        subtitle = if (chosen == null) "Hanya berlaku di chat ini. Chat lain dan pengaturan agent tidak berubah." else "Pilih model",
        onDismiss = onDismiss
    ) {
        if (chosen == null) {
            ChoiceRow(
                "Otomatis", pick == null, { choose(null) },
                subtitle = "Pakai model bawaan agent" + (autoName?.let { " (grup $it)" } ?: "")
            )
            val known = recent.filter { r -> providers.any { it.id == r.providerId } }
            if (known.isNotEmpty()) {
                SectionLabel("Terakhir dipakai")
                known.forEach { r ->
                    ChoiceRow(r.shortName, pick == r, { choose(r) }, subtitle = providers.first { it.id == r.providerId }.name)
                }
            }
            SectionLabel("Provider")
            if (providers.isEmpty()) Text(
                "Belum ada provider yang punya API key aktif.",
                style = MaterialTheme.typography.bodyMedium, color = NineColors.TertiaryText
            )
            providers.forEach { p ->
                ListRow(
                    title = p.name,
                    subtitle = "${keyCount[p.id]} key" + p.defaultModel.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty(),
                    trailing = { Icon(NineIcons.ChevronRight, null, tint = NineColors.FaintText, modifier = Modifier.size(16.dp)) },
                    horizontalPadding = 4.dp,
                    onClick = { provider = p }
                )
            }
        } else {
            BackHandler { provider = null }
            // Model yang sudah dipasang di key provider ini selalu ditawarkan, walau daftar dari API gagal dimuat.
            val own = (keys.filter { it.providerId == chosen.id }.mapNotNull { it.modelOverride?.trim() } + chosen.defaultModel.trim())
                .filter { it.isNotEmpty() && !PricingCatalog.isImageModel(it) }.distinct()
            var list by remember(chosen.id) { mutableStateOf(modelCache[chosen.id]) }
            var error by remember(chosen.id) { mutableStateOf<String?>(null) }
            var query by remember(chosen.id) { mutableStateOf("") }
            LaunchedEffect(chosen.id) {
                if (list != null) return@LaunchedEffect
                try {
                    val got = c.routerEngine.listModels(chosen.id).filter { !PricingCatalog.isImageModel(it) && !NOT_CHAT.containsMatchIn(it) }.sorted()
                    modelCache[chosen.id] = got
                    list = got
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message ?: "tidak diketahui"
                    list = PricingCatalog.suggestions(chosen.type)
                }
            }
            GhostButton("Provider lain", onClick = { provider = null }, icon = NineIcons.Back)
            SoftTextField(value = query, onValueChange = { query = it }, label = "Cari atau ketik ID model", placeholder = "mis. gpt-4o", monospace = true)
            error?.let {
                Text("Daftar model tidak bisa dimuat ($it). Kamu tetap bisa mengetik ID modelnya.",
                    style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
            }
            val q = query.trim()
            val all = (own + list.orEmpty()).distinct()
            val shown = all.filter { q.isEmpty() || it.contains(q, ignoreCase = true) }
            Column {
                if (q.isNotEmpty() && all.none { it.equals(q, ignoreCase = true) }) {
                    ListRow(title = "Pakai \"$q\"", subtitle = "ID model yang kamu ketik", horizontalPadding = 4.dp, onClick = { choose(ModelPick(chosen.id, q)) })
                }
                shown.take(150).forEach { id ->
                    val p = ModelPick(chosen.id, id)
                    ChoiceRow(id, pick == p, { choose(p) }, subtitle = if (id in own) "Terpasang di key kamu" else null)
                }
            }
            if (shown.size > 150) Text("${shown.size - 150} model lain — ketik nama untuk mencari.",
                style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
            if (list == null) SkeletonLines()
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = NineColors.PrimaryText, modifier = Modifier.padding(top = 10.dp))
}
