package com.ninedroid.app.ui.screens.onboarding

import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.ninedroid.app.ui.components.AmbientGlowBox
import com.ninedroid.app.ui.components.GhostButton
import com.ninedroid.app.ui.components.PrimaryButton
import com.ninedroid.app.ui.theme.NineColors
import com.ninedroid.app.ui.theme.NineIcons
import com.ninedroid.app.ui.theme.NineSpacing
import com.ninedroid.app.ui.theme.Radius

/** Pengenalan singkat 4 layar untuk pengguna baru, sebelum pengaturan awal. */
@Composable
fun IntroScreen(onDone: () -> Unit) {
    data class Page(val emoji: String, val title: String, val body: String, val points: List<String>)
    val pages = remember {
        listOf(
            Page(
                "💬", "Agent yang bekerja untukmu",
                "Ngobrol biasa — agent berpikir, mencari di web, membaca file, menulis kode, lalu menjawab mengalir kata demi kata.",
                listOf(
                    "Lihat langkah & lama berpikirnya — ketuk untuk detail",
                    "Hentikan kapan saja, lalu tekan Lanjutkan",
                    "Ketik / untuk skill · ＋ untuk lampiran, suara & mode rencana"
                )
            ),
            Page(
                "🎨", "Bikin aplikasi, web & aset",
                "Aplikasi Android, website, ikon, brand kit, dan gambar dibuat agent — hasilnya langsung bisa dibuka di kanvas.",
                listOf(
                    "Pasang APK langsung dari HP, lengkap dengan riwayat versi",
                    "Ikon aplikasi, font & brand kit siap pakai",
                    "Kanvas & Playground untuk melihat dan mengubah hasil"
                )
            ),
            Page(
                "🔑", "Semua API key-mu bekerja bersama",
                "Router memakai banyak key & provider bergantian — pindah otomatis saat satu kena limit dan memilih yang tercepat.",
                listOf(
                    "Key dienkripsi di Android Keystore",
                    "Model ringan untuk tugas kecil, model besar untuk tugas berat",
                    "Ada juga AI offline langsung di HP"
                )
            ),
            Page(
                "🖥️", "Kerja tetap jalan di VPS",
                "Sambungkan VPS (opsional) agar agent punya komputer sendiri: build lebih cepat dan tetap bekerja walau HP ditutup.",
                listOf(
                    "Jawaban dari VPS tetap mengalir realtime",
                    "Notifikasi saat selesai & sinkron chat antar-HP",
                    "Bisa diatur nanti di Pengaturan"
                )
            )
        )
    }
    // Bisa digeser kiri/kanan seperti aplikasi pada umumnya; tombol Lanjut tetap ada.
    val pager = androidx.compose.foundation.pager.rememberPagerState { pages.size }
    val index = pager.currentPage
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column(
        Modifier
            .fillMaxSize()
            .background(NineColors.PageGround)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp), horizontalArrangement = Arrangement.End) {
            GhostButton("Lewati", onClick = onDone, color = NineColors.TertiaryText)
        }
        androidx.compose.foundation.pager.HorizontalPager(
            state = pager,
            modifier = Modifier.weight(1f)
        ) { i ->
            val p = pages[i]
            AmbientGlowBox(Modifier.fillMaxSize(), intensity = 0.18f, spread = 0.9f, bias = Offset(0.85f, 0.15f)) {
                Column(
                    Modifier.fillMaxSize().padding(horizontal = NineSpacing.ScreenHWide),
                    verticalArrangement = Arrangement.Center
                ) {
                    Box(Modifier.size(72.dp).background(NineColors.Surface, Radius.Panel), contentAlignment = Alignment.Center) {
                        Text(p.emoji, style = MaterialTheme.typography.headlineLarge)
                    }
                    Spacer(Modifier.height(28.dp))
                    Text(p.title, style = MaterialTheme.typography.displaySmall, color = NineColors.PrimaryText)
                    Spacer(Modifier.height(12.dp))
                    Text(p.body, style = MaterialTheme.typography.bodyLarge, color = NineColors.TertiaryText)
                    Spacer(Modifier.height(24.dp))
                    p.points.forEach { pt ->
                        Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(6.dp).background(NineColors.PrimaryText, Radius.Pill))
                            Spacer(Modifier.width(12.dp))
                            Text(pt, style = MaterialTheme.typography.bodyMedium, color = NineColors.SecondaryText)
                        }
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = NineSpacing.ScreenHWide, vertical = 20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            pages.indices.forEach { i ->
                Box(
                    Modifier
                        .padding(end = 6.dp)
                        .size(width = if (i == index) 22.dp else 7.dp, height = 7.dp)
                        .background(if (i == index) NineColors.PrimaryText else NineColors.FaintText, Radius.Pill)
                )
            }
            Spacer(Modifier.weight(1f))
            PrimaryButton(
                if (index < pages.lastIndex) "Lanjut" else "Mulai",
                icon = NineIcons.ChevronRight,
                onClick = {
                    if (index < pages.lastIndex) scope.launch { pager.animateScrollToPage(index + 1) } else onDone()
                }
            )
        }
    }
}
