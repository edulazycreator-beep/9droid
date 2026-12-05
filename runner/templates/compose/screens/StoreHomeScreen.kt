package __PKG__.ui.screens.template

// Template beranda toko — dibuat 9droid. Ganti sampleProducts dengan data sungguhan (ViewModel/Repository).

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import __PKG__.ui.components.BrandBottomBar
import __PKG__.ui.components.BrandCard
import __PKG__.ui.components.BrandChip
import __PKG__.ui.components.BrandEmptyState
import __PKG__.ui.components.BrandIcons
import __PKG__.ui.components.BrandNavItem
import __PKG__.ui.components.BrandTextField
import __PKG__.ui.components.BrandTopBar
import java.text.NumberFormat
import java.util.Locale

data class Product(val id: Int, val name: String, val category: String, val price: Long)

val sampleProducts = listOf(
    Product(1, "Bolu Pandan", "Bolu", 45_000), Product(2, "Tart Cokelat", "Tart", 120_000),
    Product(3, "Brownies Lumer", "Brownies", 55_000), Product(4, "Bolu Gulung Keju", "Bolu", 60_000),
    Product(5, "Tart Buah", "Tart", 135_000), Product(6, "Brownies Kukus", "Brownies", 50_000),
)

fun rupiah(v: Long): String = NumberFormat.getCurrencyInstance(Locale("in", "ID")).apply { maximumFractionDigits = 0 }.format(v)

@Composable
fun StoreHomeScreen(
    storeName: String = "__NAME__",
    products: List<Product> = sampleProducts,
    onProduct: (Product) -> Unit = {},
    onAddToCart: (Product) -> Unit = {},
    onCart: () -> Unit = {},
) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("Semua") }
    var tab by remember { mutableIntStateOf(0) }
    val categories = listOf("Semua") + products.map { it.category }.distinct()
    val shown = products.filter { (category == "Semua" || it.category == category) && it.name.contains(query, ignoreCase = true) }
    Scaffold(
        topBar = {
            BrandTopBar(storeName, actions = {
                IconButton(onClick = onCart) { Icon(BrandIcons.Cart, contentDescription = "Keranjang") }
            })
        },
        bottomBar = {
            BrandBottomBar(
                listOf(BrandNavItem("Beranda", BrandIcons.Home), BrandNavItem("Favorit", BrandIcons.Heart), BrandNavItem("Profil", BrandIcons.User)),
                selected = tab, onSelect = { tab = it },
            )
        },
        containerColor = MaterialTheme.colorScheme.background,
    ) { pad ->
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize().padding(pad),
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                BrandTextField(query, { query = it }, label = "Cari", placeholder = "Cari produk…", leading = BrandIcons.Search)
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(categories) { cat -> BrandChip(cat, selected = cat == category, onClick = { category = cat }) }
                }
            }
            if (shown.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    BrandEmptyState(BrandIcons.Search, "Tidak ditemukan", "Coba kata kunci atau kategori lain.")
                }
            }
            items(shown, key = { it.id }) { p ->
                BrandCard(onClick = { onProduct(p) }) {
                    Box(
                        Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) { Text(p.name.take(1), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary) }
                    Spacer(Modifier.height(10.dp))
                    Text(p.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(rupiah(p.price), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                        FilledIconButton(onClick = { onAddToCart(p) }, modifier = Modifier.size(32.dp)) {
                            Icon(BrandIcons.Plus, contentDescription = "Tambah", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }
}
