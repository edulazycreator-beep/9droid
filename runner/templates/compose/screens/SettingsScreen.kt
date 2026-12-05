package __PKG__.ui.screens.template

// Template layar Pengaturan — dibuat 9droid. Hubungkan nilai saklar ke DataStore/SharedPreferences.

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import __PKG__.ui.components.BrandDialog
import __PKG__.ui.components.BrandIcons
import __PKG__.ui.components.BrandListItem
import __PKG__.ui.components.BrandSectionTitle
import __PKG__.ui.components.BrandSwitchItem
import __PKG__.ui.components.BrandTopBar

@Composable
fun SettingsScreen(
    version: String = "1.0.0",
    darkMode: Boolean = false,
    onDarkMode: (Boolean) -> Unit = {},
    onBack: (() -> Unit)? = null,
    onOpen: (String) -> Unit = {},
    onDeleteAccount: () -> Unit = {},
) {
    var notif by remember { mutableStateOf(true) }
    var promo by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    Scaffold(topBar = { BrandTopBar("Pengaturan", onBack = onBack) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            BrandSectionTitle("Tampilan")
            BrandSwitchItem("Mode gelap", darkMode, onDarkMode, icon = BrandIcons.Moon)
            BrandListItem("Bahasa", subtitle = "Indonesia", icon = BrandIcons.Globe, onClick = { onOpen("bahasa") })
            BrandSectionTitle("Notifikasi")
            BrandSwitchItem("Pemberitahuan", notif, { notif = it }, subtitle = "Pesanan & pesan masuk", icon = BrandIcons.Bell)
            BrandSwitchItem("Promo", promo, { promo = it }, icon = BrandIcons.Star)
            BrandSectionTitle("Privasi")
            BrandListItem("Keamanan akun", icon = BrandIcons.Lock, onClick = { onOpen("keamanan") })
            BrandListItem("Hapus akun", icon = BrandIcons.Trash, onClick = { confirmDelete = true })
            BrandSectionTitle("Tentang")
            BrandListItem("Bantuan & kontak", icon = BrandIcons.Mail, onClick = { onOpen("bantuan") })
            Text(
                "Versi $version", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(24.dp),
            )
        }
    }
    if (confirmDelete) {
        BrandDialog(
            title = "Hapus akun?", message = "Semua data akan dihapus permanen dan tidak bisa dikembalikan.",
            confirmText = "Hapus", danger = true,
            onConfirm = { confirmDelete = false; onDeleteAccount() }, onDismiss = { confirmDelete = false },
        )
    }
}
