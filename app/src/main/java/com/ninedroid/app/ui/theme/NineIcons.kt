package com.ninedroid.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx - r, cy)
    arcToRelative(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, dx1 = r * 2, dy1 = 0f)
    arcToRelative(r, r, 0f, isMoreThanHalf = true, isPositiveArc = true, dx1 = -r * 2, dy1 = 0f)
    close()
}

/** Custom vector icons 9droid. Warna diganti oleh `tint` Icon. */
object NineIcons {

    /** Hub router: node tengah dengan 3 satelit. */
    val RouterHub: ImageVector by lazy {
        ImageVector.Builder(
            name = "RouterHub",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 9f); lineTo(12f, 5f)
                moveTo(9.4f, 13.5f); lineTo(5.8f, 15.6f)
                moveTo(14.6f, 13.5f); lineTo(18.2f, 15.6f)
            }
            path(fill = SolidColor(Color.Black)) {
                // Node tengah
                circle(12.0f, 12.0f, 3.5f)
                // Satelit atas
                circle(12.0f, 3.5f, 2.0f)
                // Satelit kiri bawah
                circle(4.5f, 16.5f, 2.0f)
                // Satelit kanan bawah
                circle(19.5f, 16.5f, 2.0f)
            }
        }.build()
    }

    /** Spark agent: bintang 4 titik. */
    val AgentSpark: ImageVector by lazy {
        ImageVector.Builder(
            name = "AgentSpark",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 2f)
                curveTo(12.6f, 7.2f, 14.8f, 9.4f, 20f, 10f)
                curveTo(14.8f, 10.6f, 12.6f, 12.8f, 12f, 18f)
                curveTo(11.4f, 12.8f, 9.2f, 10.6f, 4f, 10f)
                curveTo(9.2f, 9.4f, 11.4f, 7.2f, 12f, 2f)
                close()
                moveTo(18.5f, 15f)
                curveTo(18.8f, 17.2f, 19.8f, 18.2f, 22f, 18.5f)
                curveTo(19.8f, 18.8f, 18.8f, 19.8f, 18.5f, 22f)
                curveTo(18.2f, 19.8f, 17.2f, 18.8f, 15f, 18.5f)
                curveTo(17.2f, 18.2f, 18.2f, 17.2f, 18.5f, 15f)
                close()
            }
        }.build()
    }

    /** Kunci dengan gerigi. */
    val KeyPool: ImageVector by lazy {
        ImageVector.Builder(
            name = "KeyPool",
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                circle(7.5f, 12.8f, 3.7f)
                moveTo(11.2f, 12.8f); lineTo(21f, 12.8f)
                moveTo(17.5f, 12.8f); lineTo(17.5f, 16f)
                moveTo(20.5f, 12.8f); lineTo(20.5f, 15f)
            }
        }.build()
    }
}
