package __PKG__.ui.screens.template

// Template layar Profil — dibuat 9droid.

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import __PKG__.ui.components.BrandAvatar
import __PKG__.ui.components.BrandButton
import __PKG__.ui.components.BrandButtonStyle
import __PKG__.ui.components.BrandCard
import __PKG__.ui.components.BrandIcons
import __PKG__.ui.components.BrandListItem
import __PKG__.ui.components.BrandSectionTitle

@Composable
fun ProfileScreen(
    name: String = "Andi Pratama",
    email: String = "andi@contoh.com",
    stats: List<Pair<String, String>> = listOf("12" to "Pesanan", "4" to "Ulasan", "250" to "Poin"),
    onEditProfile: () -> Unit = {},
    onMenu: (String) -> Unit = {},
    onLogout: () -> Unit = {},
) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                BrandAvatar(name, size = 84.dp)
                Spacer(Modifier.height(12.dp))
                Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(email, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(12.dp))
                BrandButton("Ubah profil", onEditProfile, style = BrandButtonStyle.Secondary, icon = BrandIcons.Edit)
            }
            BrandCard(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    stats.forEach { (value, label) ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            BrandSectionTitle("Akun")
            BrandListItem("Pesanan saya", subtitle = "Lacak & riwayat pesanan", icon = BrandIcons.Cart, onClick = { onMenu("pesanan") })
            BrandListItem("Favorit", icon = BrandIcons.Heart, onClick = { onMenu("favorit") })
            BrandListItem("Notifikasi", icon = BrandIcons.Bell, onClick = { onMenu("notifikasi") })
            BrandSectionTitle("Lainnya")
            BrandListItem("Pengaturan", icon = BrandIcons.Settings, onClick = { onMenu("pengaturan") })
            BrandListItem("Bantuan", icon = BrandIcons.Chat, onClick = { onMenu("bantuan") })
            Spacer(Modifier.height(20.dp))
            BrandButton("Keluar", onLogout, style = BrandButtonStyle.Ghost, icon = BrandIcons.Logout, modifier = Modifier.fillMaxWidth())
        }
    }
}
