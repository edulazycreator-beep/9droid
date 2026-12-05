package __PKG__.ui.screens.template

// Template layar Chat — dibuat 9droid. Ganti sampleMessages & onSend dengan data sungguhan.

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import __PKG__.ui.components.BrandIcons
import __PKG__.ui.components.BrandTextField
import __PKG__.ui.components.BrandTopBar

data class ChatMessage(val id: Long, val text: String, val mine: Boolean)

val sampleMessages = listOf(
    ChatMessage(1, "Halo! Ada yang bisa kami bantu?", false),
    ChatMessage(2, "Kuenya bisa diantar hari ini?", true),
    ChatMessage(3, "Bisa, pesanan sebelum jam 3 sore diantar hari ini juga 🙂", false),
)

@Composable
fun ChatScreen(
    title: String = "Layanan pelanggan",
    initial: List<ChatMessage> = sampleMessages,
    onBack: (() -> Unit)? = null,
    onSend: (String) -> Unit = {},
) {
    val messages = remember { mutableStateListOf<ChatMessage>().apply { addAll(initial) } }
    var draft by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.lastIndex) }
    val c = MaterialTheme.colorScheme
    Scaffold(topBar = { BrandTopBar(title, onBack = onBack) }, containerColor = c.background) { pad ->
        androidx.compose.foundation.layout.Column(Modifier.fillMaxSize().padding(pad).imePadding()) {
            LazyColumn(
                state = list, modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(messages, key = { it.id }) { m ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (m.mine) Arrangement.End else Arrangement.Start) {
                        Box(
                            Modifier.widthIn(max = 280.dp)
                                .clip(RoundedCornerShape(18.dp, 18.dp, if (m.mine) 4.dp else 18.dp, if (m.mine) 18.dp else 4.dp))
                                .background(if (m.mine) c.primary else c.surfaceVariant)
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) { Text(m.text, color = if (m.mine) c.onPrimary else c.onSurface) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                BrandTextField(draft, { draft = it }, label = "Pesan", modifier = Modifier.weight(1f), singleLine = false)
                FilledIconButton(
                    onClick = {
                        val t = draft.trim()
                        if (t.isNotEmpty()) {
                            messages.add(ChatMessage(System.currentTimeMillis(), t, true))
                            onSend(t)
                            draft = ""
                        }
                    },
                    modifier = Modifier.padding(start = 8.dp),
                ) { Icon(BrandIcons.Send, contentDescription = "Kirim") }
            }
        }
    }
}
