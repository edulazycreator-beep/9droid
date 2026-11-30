package com.ninedroid.app.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/**
 * Bentuk lembut & konsisten: sudut kecil untuk elemen padat, besar untuk panel,
 * pill untuk aksi. Tetap minimal — tanpa bayangan, tanpa border berat.
 */
object Radius {
    val Tiny = RoundedCornerShape(6.dp)
    val Small = RoundedCornerShape(10.dp)
    val Field = RoundedCornerShape(14.dp)
    val Panel = RoundedCornerShape(20.dp)
    val Sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val Pill = CircleShape
}

/** Alias lama — dipertahankan agar komponen lain tetap konsisten. */
val SharpShape = Radius.Small

val NineShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/** Ritme spasi lapang. */
object NineSpacing {
    val ScreenH = 22.dp
    val ScreenHWide = 24.dp
    val Block = 36.dp
    val Section = 22.dp
    val Item = 12.dp
    val Tight = 8.dp
    val Hairline = 1.dp
}
