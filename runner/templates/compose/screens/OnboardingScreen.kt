package __PKG__.ui.screens.template

// Template layar Onboarding — dibuat 9droid. Ubah isi halaman di daftar pages.

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import __PKG__.ui.components.BrandButton
import __PKG__.ui.components.BrandIcons

data class OnboardingPage(val icon: ImageVector, val title: String, val body: String)

val defaultOnboardingPages = listOf(
    OnboardingPage(BrandIcons.Star, "Selamat datang", "Semua yang kamu butuhkan, dalam satu aplikasi yang ringan."),
    OnboardingPage(BrandIcons.Bell, "Selalu terkabar", "Dapatkan pemberitahuan penting tanpa ketinggalan."),
    OnboardingPage(BrandIcons.Lock, "Aman & pribadi", "Datamu tersimpan aman dan hanya untukmu."),
)

@Composable
fun OnboardingScreen(pages: List<OnboardingPage> = defaultOnboardingPages, onFinish: () -> Unit = {}) {
    var index by remember { mutableIntStateOf(0) }
    val c = MaterialTheme.colorScheme
    Surface(color = c.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().padding(24.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                if (index < pages.lastIndex) TextButton(onClick = onFinish) { Text("Lewati") }
            }
            Crossfade(targetState = index, label = "onboarding", modifier = Modifier.weight(1f)) { i ->
                val page = pages[i]
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(Modifier.size(150.dp).clip(CircleShape).background(c.surfaceVariant), contentAlignment = Alignment.Center) {
                        Icon(page.icon, contentDescription = null, tint = c.primary, modifier = Modifier.size(64.dp))
                    }
                    Spacer(Modifier.height(32.dp))
                    Text(page.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(10.dp))
                    Text(page.body, style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 20.dp), horizontalArrangement = Arrangement.Center) {
                pages.indices.forEach { i ->
                    Box(
                        Modifier.padding(horizontal = 4.dp).height(8.dp).width(if (i == index) 22.dp else 8.dp)
                            .clip(CircleShape).background(if (i == index) c.primary else c.outline.copy(alpha = 0.4f))
                    )
                }
            }
            BrandButton(
                if (index == pages.lastIndex) "Mulai" else "Lanjut",
                onClick = { if (index == pages.lastIndex) onFinish() else index++ },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
