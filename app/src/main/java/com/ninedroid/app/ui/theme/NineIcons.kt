package com.ninedroid.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Set ikon vektor 9droid: grid 24×24, stroke seragam 1.7, cap & join membulat,
 * cap height konsisten 4→20. Warna diatur oleh `tint` pada Icon.
 */
object NineIcons {
    private const val STROKE = 1.7f

    private fun icon(name: String, block: PathBuilder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block
            )
        }.build()

    private fun PathBuilder.rect(l: Float, t: Float, r: Float, b: Float) {
        moveTo(l, t); lineTo(r, t); lineTo(r, b); lineTo(l, b); close()
    }

    private fun PathBuilder.line(x1: Float, y1: Float, x2: Float, y2: Float) {
        moveTo(x1, y1); lineTo(x2, y2)
    }

    val Chat: ImageVector by lazy {
        icon("Chat") {
            moveTo(4f, 4.5f); lineTo(20f, 4.5f); lineTo(20f, 16f); lineTo(10f, 16f)
            lineTo(6f, 19.5f); lineTo(6f, 16f); lineTo(4f, 16f); close()
            line(8f, 9f, 16f, 9f)
            line(8f, 12f, 13f, 12f)
        }
    }

    val Router: ImageVector by lazy {
        icon("Router") {
            rect(9.5f, 9.5f, 14.5f, 14.5f)
            rect(10.5f, 3f, 13.5f, 6f)
            rect(3f, 17f, 6f, 20f)
            rect(18f, 17f, 21f, 20f)
            line(12f, 6f, 12f, 9.5f)
            line(9.5f, 14.5f, 6f, 17f)
            line(14.5f, 14.5f, 18f, 17f)
        }
    }

    val Agents: ImageVector by lazy {
        icon("Agents") {
            moveTo(12f, 4f); lineTo(14f, 10f); lineTo(20f, 12f); lineTo(14f, 14f)
            lineTo(12f, 20f); lineTo(10f, 14f); lineTo(4f, 12f); lineTo(10f, 10f); close()
        }
    }

    val Settings: ImageVector by lazy {
        icon("Settings") {
            line(4f, 7f, 8f, 7f); line(11f, 7f, 20f, 7f)
            rect(8f, 5f, 11f, 9f)
            line(4f, 17f, 13f, 17f); line(16f, 17f, 20f, 17f)
            rect(13f, 15f, 16f, 19f)
            line(4f, 12f, 15f, 12f)
        }
    }

    val Key: ImageVector by lazy {
        icon("Key") {
            rect(3.5f, 8.5f, 9.5f, 15.5f)
            line(9.5f, 12f, 20.5f, 12f)
            line(17f, 12f, 17f, 15f)
            line(20.5f, 12f, 20.5f, 14.5f)
        }
    }

    val Send: ImageVector by lazy {
        icon("Send") {
            line(4f, 12f, 19f, 12f)
            moveTo(13f, 6f); lineTo(19f, 12f); lineTo(13f, 18f)
        }
    }

    val Plus: ImageVector by lazy { icon("Plus") { line(12f, 5f, 12f, 19f); line(5f, 12f, 19f, 12f) } }

    val Close: ImageVector by lazy { icon("Close") { line(6f, 6f, 18f, 18f); line(18f, 6f, 6f, 18f) } }

    val Copy: ImageVector by lazy {
        icon("Copy") {
            rect(8.5f, 8.5f, 19.5f, 19.5f)
            moveTo(5f, 15.5f); lineTo(4.5f, 15.5f); lineTo(4.5f, 4.5f); lineTo(15.5f, 4.5f); lineTo(15.5f, 5f)
        }
    }

    val Check: ImageVector by lazy { icon("Check") { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f) } }

    val ChevronDown: ImageVector by lazy { icon("ChevronDown") { moveTo(6f, 9f); lineTo(12f, 15f); lineTo(18f, 9f) } }

    val ChevronUp: ImageVector by lazy { icon("ChevronUp") { moveTo(6f, 15f); lineTo(12f, 9f); lineTo(18f, 15f) } }

    val ChevronRight: ImageVector by lazy { icon("ChevronRight") { moveTo(9f, 6f); lineTo(15f, 12f); lineTo(9f, 18f) } }

    val Back: ImageVector by lazy {
        icon("Back") {
            line(20f, 12f, 5f, 12f)
            moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f)
        }
    }

    val Trash: ImageVector by lazy {
        icon("Trash") {
            line(4f, 7f, 20f, 7f)
            moveTo(9f, 7f); lineTo(9f, 4f); lineTo(15f, 4f); lineTo(15f, 7f)
            moveTo(6f, 7f); lineTo(7f, 20f); lineTo(17f, 20f); lineTo(18f, 7f)
            line(10.5f, 11f, 10.5f, 16f); line(13.5f, 11f, 13.5f, 16f)
        }
    }

    val Refresh: ImageVector by lazy {
        icon("Refresh") {
            moveTo(19f, 12f)
            arcTo(7f, 7f, 0f, isMoreThanHalf = true, isPositiveArc = true, x1 = 16.5f, y1 = 6.6f)
            moveTo(19.5f, 4f); lineTo(19.5f, 8f); lineTo(15.5f, 8f)
        }
    }

    val Stop: ImageVector by lazy { icon("Stop") { rect(7f, 7f, 17f, 17f) } }

    val Menu: ImageVector by lazy {
        icon("Menu") { line(4f, 7f, 20f, 7f); line(4f, 12f, 20f, 12f); line(4f, 17f, 14f, 17f) }
    }

    val Pulse: ImageVector by lazy {
        icon("Pulse") {
            moveTo(3f, 12f); lineTo(7f, 12f); lineTo(10f, 5f); lineTo(14f, 19f); lineTo(17f, 12f); lineTo(21f, 12f)
        }
    }

    val Download: ImageVector by lazy {
        icon("Download") {
            line(12f, 4f, 12f, 15f)
            moveTo(7f, 10f); lineTo(12f, 15f); lineTo(17f, 10f)
            line(5f, 20f, 19f, 20f)
        }
    }

    val Upload: ImageVector by lazy {
        icon("Upload") {
            line(12f, 20f, 12f, 9f)
            moveTo(7f, 14f); lineTo(12f, 9f); lineTo(17f, 14f)
            line(5f, 4f, 19f, 4f)
        }
    }

    val Lock: ImageVector by lazy {
        icon("Lock") {
            rect(5.5f, 11f, 18.5f, 20f)
            moveTo(8.5f, 11f); lineTo(8.5f, 7.5f); lineTo(15.5f, 7.5f); lineTo(15.5f, 11f)
            line(12f, 14.5f, 12f, 16.5f)
        }
    }

    val Edit: ImageVector by lazy {
        icon("Edit") {
            moveTo(4f, 20f); lineTo(8f, 20f); lineTo(19f, 9f); lineTo(15f, 5f); lineTo(4f, 16f); close()
            line(13f, 7f, 17f, 11f)
        }
    }

    val Bolt: ImageVector by lazy {
        icon("Bolt") {
            moveTo(13f, 3.5f); lineTo(5.5f, 13f); lineTo(11f, 13f); lineTo(10f, 20.5f)
            lineTo(18.5f, 10.5f); lineTo(13f, 10.5f); close()
        }
    }

    val Swap: ImageVector by lazy {
        icon("Swap") {
            line(4f, 8f, 18f, 8f); moveTo(14f, 4f); lineTo(18f, 8f); lineTo(14f, 12f)
            line(20f, 16f, 6f, 16f); moveTo(10f, 12f); lineTo(6f, 16f); lineTo(10f, 20f)
        }
    }

    val Minus: ImageVector by lazy { icon("Minus") { line(5f, 12f, 19f, 12f) } }

    val Alert: ImageVector by lazy {
        icon("Alert") {
            moveTo(12f, 4f); lineTo(21f, 20f); lineTo(3f, 20f); close()
            line(12f, 10f, 12f, 14f)
            line(12f, 16.8f, 12f, 17.2f)
        }
    }

    val Star: ImageVector by lazy {
        icon("Star") {
            moveTo(12f, 4f); lineTo(14.3f, 9.2f); lineTo(20f, 9.6f); lineTo(15.6f, 13.3f)
            lineTo(17f, 19f); lineTo(12f, 16f); lineTo(7f, 19f); lineTo(8.4f, 13.3f)
            lineTo(4f, 9.6f); lineTo(9.7f, 9.2f); close()
        }
    }

    val History: ImageVector by lazy {
        icon("History") {
            moveTo(4f, 12f)
            arcTo(8f, 8f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 20f, y1 = 12f)
            arcTo(8f, 8f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 4f, y1 = 12f)
            moveTo(12f, 8f); lineTo(12f, 12f); lineTo(14.8f, 13.8f)
        }
    }

    val More: ImageVector by lazy {
        icon("More") {
            moveTo(5.5f, 12f); lineTo(5.6f, 12f)
            moveTo(12f, 12f); lineTo(12.1f, 12f)
            moveTo(18.5f, 12f); lineTo(18.6f, 12f)
        }
    }

    val Mic: ImageVector by lazy {
        icon("Mic") {
            moveTo(9f, 6f)
            arcTo(3f, 3f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 15f, y1 = 6f)
            lineTo(15f, 11f)
            arcTo(3f, 3f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 9f, y1 = 11f)
            close()
            moveTo(5.5f, 11f)
            arcTo(6.5f, 6.5f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 18.5f, y1 = 11f)
            line(12f, 17.5f, 12f, 20.5f)
        }
    }

    val Speaker: ImageVector by lazy {
        icon("Speaker") {
            moveTo(4f, 9.5f); lineTo(7.5f, 9.5f); lineTo(12f, 5.5f); lineTo(12f, 18.5f); lineTo(7.5f, 14.5f); lineTo(4f, 14.5f); close()
            moveTo(15.5f, 9f)
            arcTo(4f, 4f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 15.5f, y1 = 15f)
            moveTo(18f, 6.5f)
            arcTo(7.5f, 7.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 18f, y1 = 17.5f)
        }
    }

    val Phone: ImageVector by lazy {
        icon("Phone") {
            moveTo(6.5f, 4f); lineTo(9.5f, 4f); lineTo(11f, 8f); lineTo(9f, 9.5f)
            curveTo(10f, 11.8f, 12.2f, 14f, 14.5f, 15f)
            lineTo(16f, 13f); lineTo(20f, 14.5f); lineTo(20f, 17.5f)
            curveTo(20f, 18.9f, 18.9f, 20f, 17.5f, 20f)
            curveTo(10.6f, 19.6f, 4.4f, 13.4f, 4f, 6.5f)
            curveTo(4f, 5.1f, 5.1f, 4f, 6.5f, 4f); close()
        }
    }

    val Paperclip: ImageVector by lazy {
        icon("Paperclip") {
            moveTo(15.5f, 7f)
            lineTo(8.6f, 13.9f)
            arcTo(1.9f, 1.9f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 11.3f, y1 = 16.6f)
            lineTo(18.2f, 9.7f)
            arcTo(3.6f, 3.6f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 13.1f, y1 = 4.6f)
            lineTo(6.2f, 11.5f)
            arcTo(5.3f, 5.3f, 0f, isMoreThanHalf = false, isPositiveArc = false, x1 = 13.7f, y1 = 19f)
            lineTo(19.5f, 13.2f)
        }
    }

    val Pin: ImageVector by lazy {
        icon("Pin") {
            moveTo(9f, 4f); lineTo(15f, 4f)
            moveTo(10f, 4f); lineTo(10f, 9.5f); lineTo(7f, 13f); lineTo(17f, 13f); lineTo(14f, 9.5f); lineTo(14f, 4f)
            line(12f, 13f, 12f, 20f)
        }
    }

    val Folder: ImageVector by lazy {
        icon("Folder") {
            moveTo(3f, 7f)
            lineTo(3f, 18f)
            curveTo(3f, 19.1f, 3.9f, 20f, 5f, 20f)
            lineTo(19f, 20f)
            curveTo(20.1f, 20f, 21f, 19.1f, 21f, 18f)
            lineTo(21f, 9f)
            curveTo(21f, 7.9f, 20.1f, 7f, 19f, 7f)
            lineTo(12f, 7f)
            lineTo(10f, 4.5f)
            lineTo(5f, 4.5f)
            curveTo(3.9f, 4.5f, 3f, 5.4f, 3f, 6.5f)
            close()
        }
    }

    val Eye: ImageVector by lazy {
        icon("Eye") {
            moveTo(2.5f, 12f)
            curveTo(5f, 7f, 8.5f, 5f, 12f, 5f)
            curveTo(15.5f, 5f, 19f, 7f, 21.5f, 12f)
            curveTo(19f, 17f, 15.5f, 19f, 12f, 19f)
            curveTo(8.5f, 19f, 5f, 17f, 2.5f, 12f)
            close()
            moveTo(9f, 12f)
            arcTo(3f, 3f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 15f, y1 = 12f)
            arcTo(3f, 3f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 9f, y1 = 12f)
        }
    }

    /** Arsip: kotak dengan tutup. */
    val Archive: ImageVector by lazy {
        icon("Archive") {
            rect(3f, 4.5f, 21f, 9f)
            moveTo(5f, 9f); lineTo(5f, 19.5f); lineTo(19f, 19.5f); lineTo(19f, 9f)
            line(10f, 13f, 14f, 13f)
        }
    }

    /** Chat samaran: hantu kecil. */
    val Incognito: ImageVector by lazy {
        icon("Incognito") {
            moveTo(5f, 20f)
            lineTo(5f, 11f)
            arcTo(7f, 7f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 19f, y1 = 11f)
            lineTo(19f, 20f); lineTo(16.7f, 18f); lineTo(14.3f, 20f); lineTo(12f, 18f); lineTo(9.7f, 20f); lineTo(7.3f, 18f)
            close()
            line(9.5f, 10.5f, 9.5f, 11.8f)
            line(14.5f, 10.5f, 14.5f, 11.8f)
        }
    }

    val Branch: ImageVector by lazy {
        icon("Branch") {
            line(7f, 4f, 7f, 20f)
            moveTo(5f, 6f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 9f, y1 = 6f)
            moveTo(17f, 4f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 17f, y1 = 8f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 17f, y1 = 4f)
            moveTo(17f, 8f)
            curveTo(17f, 13f, 7f, 11f, 7f, 16f)
        }
    }

    val Search: ImageVector by lazy {
        icon("Search") {
            moveTo(4f, 10.5f)
            arcTo(6.5f, 6.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 17f, y1 = 10.5f)
            arcTo(6.5f, 6.5f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 4f, y1 = 10.5f)
            line(15.2f, 15.2f, 20f, 20f)
        }
    }

    val Share: ImageVector by lazy {
        icon("Share") {
            line(12f, 3.5f, 12f, 15f)
            moveTo(7.5f, 8f); lineTo(12f, 3.5f); lineTo(16.5f, 8f)
            moveTo(8f, 11f); lineTo(5f, 11f); lineTo(5f, 20f); lineTo(19f, 20f); lineTo(19f, 11f); lineTo(16f, 11f)
        }
    }

    val File: ImageVector by lazy {
        icon("File") {
            moveTo(6f, 3.5f); lineTo(14f, 3.5f); lineTo(18f, 7.5f); lineTo(18f, 20.5f); lineTo(6f, 20.5f); close()
            moveTo(14f, 3.5f); lineTo(14f, 7.5f); lineTo(18f, 7.5f)
            line(9f, 12f, 15f, 12f)
            line(9f, 15.5f, 15f, 15.5f)
        }
    }

    val Shield: ImageVector by lazy {
        icon("Shield") {
            moveTo(12f, 3.5f); lineTo(19f, 6.5f); lineTo(19f, 11.5f)
            curveTo(19f, 15.8f, 16f, 19f, 12f, 20.5f)
            curveTo(8f, 19f, 5f, 15.8f, 5f, 11.5f)
            lineTo(5f, 6.5f); close()
        }
    }

    val Server: ImageVector by lazy {
        icon("Server") {
            rect(4f, 4.5f, 20f, 10.5f)
            rect(4f, 13.5f, 20f, 19.5f)
            line(7.5f, 7.5f, 7.6f, 7.5f)
            line(7.5f, 16.5f, 7.6f, 16.5f)
        }
    }

    val Bell: ImageVector by lazy {
        icon("Bell") {
            moveTo(6f, 16.5f); lineTo(6f, 10.5f)
            curveTo(6f, 7.2f, 8.7f, 4.5f, 12f, 4.5f)
            curveTo(15.3f, 4.5f, 18f, 7.2f, 18f, 10.5f)
            lineTo(18f, 16.5f); lineTo(19.5f, 18f); lineTo(4.5f, 18f); close()
            moveTo(10f, 20.5f); lineTo(14f, 20.5f)
        }
    }

    val ThumbUp: ImageVector by lazy {
        icon("ThumbUp") {
            rect(3.5f, 10.5f, 7f, 20f)
            moveTo(7f, 10.5f); lineTo(10.5f, 4f)
            curveTo(12f, 4f, 13f, 5f, 12.7f, 6.6f)
            lineTo(12f, 9.5f); lineTo(18.5f, 9.5f)
            curveTo(19.6f, 9.5f, 20.4f, 10.5f, 20.2f, 11.6f)
            lineTo(19f, 18.3f)
            curveTo(18.8f, 19.3f, 18f, 20f, 17f, 20f)
            lineTo(7f, 20f)
        }
    }

    val ThumbDown: ImageVector by lazy {
        icon("ThumbDown") {
            rect(3.5f, 4f, 7f, 13.5f)
            moveTo(7f, 13.5f); lineTo(10.5f, 20f)
            curveTo(12f, 20f, 13f, 19f, 12.7f, 17.4f)
            lineTo(12f, 14.5f); lineTo(18.5f, 14.5f)
            curveTo(19.6f, 14.5f, 20.4f, 13.5f, 20.2f, 12.4f)
            lineTo(19f, 5.7f)
            curveTo(18.8f, 4.7f, 18f, 4f, 17f, 4f)
            lineTo(7f, 4f)
        }
    }

    val Qr: ImageVector by lazy {
        icon("Qr") {
            rect(4f, 4f, 10f, 10f)
            rect(14f, 4f, 20f, 10f)
            rect(4f, 14f, 10f, 20f)
            line(14f, 14f, 14f, 16.5f)
            line(17f, 14f, 20f, 14f)
            line(17f, 17f, 17f, 20f)
            line(20f, 17.5f, 20f, 20f)
            line(14f, 19.5f, 14.1f, 19.5f)
        }
    }

    val Terminal: ImageVector by lazy {
        icon("Terminal") {
            rect(3f, 4.5f, 21f, 19.5f)
            moveTo(7f, 9.5f); lineTo(10f, 12f); lineTo(7f, 14.5f)
            line(12.5f, 15f, 16.5f, 15f)
        }
    }

    val Sparkle: ImageVector by lazy {
        icon("Sparkle") {
            moveTo(12f, 3.5f)
            curveTo(12.6f, 8.5f, 14f, 10f, 19f, 11.5f)
            curveTo(14f, 13f, 12.6f, 14.5f, 12f, 20.5f)
            curveTo(11.4f, 14.5f, 10f, 13f, 5f, 11.5f)
            curveTo(10f, 10f, 11.4f, 8.5f, 12f, 3.5f)
            close()
        }
    }

    val Sliders: ImageVector by lazy {
        icon("Sliders") {
            line(4f, 7f, 7f, 7f); line(11f, 7f, 20f, 7f)
            line(4f, 17f, 13f, 17f); line(17f, 17f, 20f, 17f)
            moveTo(7f, 7f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 11f, y1 = 7f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 7f, y1 = 7f)
            moveTo(13f, 17f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 17f, y1 = 17f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, x1 = 13f, y1 = 17f)
        }
    }

    val Image: ImageVector by lazy {
        icon("Image") {
            rect(3.5f, 4.5f, 20.5f, 19.5f)
            moveTo(3.5f, 16f); lineTo(9f, 11f); lineTo(13f, 15f); lineTo(16f, 12.5f); lineTo(20.5f, 16.5f)
            line(15.5f, 8.5f, 15.6f, 8.5f)
        }
    }
}
