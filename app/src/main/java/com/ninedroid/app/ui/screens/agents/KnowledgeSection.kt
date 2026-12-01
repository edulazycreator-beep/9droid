package com.ninedroid.app.ui.screens.agents

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ninedroid.app.NineDroidApplication
import com.ninedroid.app.ui.components.IconCircleButton
import com.ninedroid.app.ui.components.SecondaryButton
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.Radius
import kotlinx.coroutines.launch

/** Dokumen pengetahuan agent: impor PDF/teks, lihat, hapus. Dicari lewat tool search_knowledge. */
@Composable
fun KnowledgeSection(agentId: String) {
    val context = LocalContext.current
    val store = (context.applicationContext as NineDroidApplication).container.knowledgeStore
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    val docs = remember(agentId, version) { store.list(agentId) }
    var busy by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val results = uris.map { uri ->
                runCatching { store.import(agentId, uri) }.fold(
                    { "✓ ${it.name} (${it.pages} hal.)" },
                    { "✗ ${it.message}" }
                )
            }
            busy = false
            version++
            Toast.makeText(context, results.joinToString("\n"), Toast.LENGTH_LONG).show()
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .background(NineColors.Surface, Radius.Panel)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            "Unggah PDF, TXT, MD, CSV, atau HTML. Agent akan mencari di dokumen ini (tool search_knowledge) dan " +
                "mengutip halamannya. Semua disimpan & dicari di HP.",
            style = MaterialTheme.typography.bodySmall,
            color = NineColors.TertiaryText
        )
        docs.forEach { d ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(d.name, style = MaterialTheme.typography.bodyMedium, color = NineColors.PrimaryText,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${d.pages} hal. · ${d.chunks} potongan · ${d.chars / 1000}k karakter",
                        style = MaterialTheme.typography.labelSmall, color = NineColors.FaintText)
                }
                IconCircleButton(NineIcons.Trash, "Hapus ${d.name}", {
                    store.delete(agentId, d.id)
                    version++
                }, size = 34.dp, iconSize = 15.dp, tint = NineColors.TertiaryText)
            }
        }
        if (docs.isNotEmpty()) {
            // Uji cepat: apa yang akan ditemukan agent untuk sebuah pertanyaan.
            var q by remember { mutableStateOf("") }
            var hits by remember { mutableStateOf<List<com.ninedroid.app.domain.knowledge.KnowledgeStore.Hit>?>(null) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                com.ninedroid.app.ui.components.SoftTextField(
                    value = q, onValueChange = { q = it }, label = "Tes cari di dokumen", modifier = Modifier.weight(1f)
                )
                IconCircleButton(NineIcons.Search, "Cari", {
                    hits = if (q.isBlank()) null else store.search(agentId, q, 3)
                }, tint = NineColors.SecondaryText)
            }
            hits?.let { list ->
                if (list.isEmpty()) {
                    Text("Tidak ada yang cocok.", style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText)
                }
                list.forEach { h ->
                    Text(
                        "${h.doc} · hal. ${h.page}",
                        style = MaterialTheme.typography.labelSmall, color = NineColors.SecondaryText
                    )
                    Text(
                        h.text.replace(Regex("\\s+"), " ").take(220) + "…",
                        style = MaterialTheme.typography.bodySmall, color = NineColors.TertiaryText, maxLines = 4
                    )
                }
            }
        }
        SecondaryButton(
            if (busy) "Memproses dokumen…" else "Tambah dokumen",
            icon = NineIcons.Paperclip,
            loading = busy,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                picker.launch(
                    arrayOf("application/pdf", "text/plain", "text/markdown", "text/csv", "text/html", "application/json", "text/*")
                )
            }
        )
    }
}

/** Untuk agent bawaan yang sudah diubah pengguna: tampilkan info + tombol "Kembalikan ke bawaan". */
@Composable
fun BuiltinRestoreRow(agentId: String, onRestored: () -> Unit) {
    val context = LocalContext.current
    val builtin = (context.applicationContext as NineDroidApplication).container.builtinAgents
    val scope = rememberCoroutineScope()
    var version by remember { mutableIntStateOf(0) }
    val modified by androidx.compose.runtime.produceState(initialValue = false, agentId, version) {
        value = builtin.isModified(agentId)
    }
    if (!builtin.isBuiltin(agentId)) return
    Column(
        Modifier
            .fillMaxWidth()
            .background(NineColors.Surface, Radius.Panel)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            if (modified) "Agent bawaan · sudah kamu ubah, jadi tidak ikut pembaruan otomatis."
            else "Agent bawaan · diperbarui otomatis selama belum kamu ubah.",
            style = MaterialTheme.typography.bodySmall,
            color = NineColors.TertiaryText
        )
        if (modified) {
            SecondaryButton("Kembalikan ke bawaan", icon = NineIcons.Refresh, onClick = {
                scope.launch {
                    builtin.restore(agentId)
                    version++
                    Toast.makeText(context, "Instruksi & kemampuan dikembalikan ke versi bawaan terbaru", Toast.LENGTH_SHORT).show()
                    onRestored()
                }
            })
        }
    }
}
