package com.ninedroid.app.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.ui.unit.dp

/** Sharp corners di SEMUA komponen. */
val SharpShape = RoundedCornerShape(0.dp)

val NineShapes = Shapes(
    extraSmall = SharpShape,
    small = SharpShape,
    medium = SharpShape,
    large = SharpShape,
    extraLarge = SharpShape
)

/** Ritme spasi: margin layar 20–24.dp, jarak antar blok lega. */
object NineSpacing {
    val ScreenH = 20.dp
    val ScreenHWide = 24.dp
    val Block = 28.dp
    val Section = 20.dp
    val Item = 12.dp
    val Tight = 8.dp
    val Hairline = 1.dp
}
