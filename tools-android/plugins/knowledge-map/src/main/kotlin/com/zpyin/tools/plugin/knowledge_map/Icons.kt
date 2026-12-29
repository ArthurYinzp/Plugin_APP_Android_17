package com.zpyin.tools.plugin.knowledge_map

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Line icons on a 24-unit grid, tinted by Icon. */
internal object Icons {
    private fun icon(name: String, mirror: Boolean = false, stroke: PathBuilder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f, autoMirror = mirror).apply {
            path(
                stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round, pathBuilder = stroke,
            )
        }.build()

    val close = icon("Close") { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }
    val back = icon("Back", true) { moveTo(19f, 12f); lineTo(5f, 12f); moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f) }
    val previous = icon("Previous", true) { moveTo(14.5f, 6f); lineTo(8.5f, 12f); lineTo(14.5f, 18f) }
    val next = icon("Next", true) { moveTo(9.5f, 6f); lineTo(15.5f, 12f); lineTo(9.5f, 18f) }
    val list = icon("Contents") { for (y in listOf(6f, 12f, 18f)) { moveTo(4.5f, y); lineTo(4.5f, y + 0.01f); moveTo(9f, y); lineTo(20f, y) } }
    val look = icon("Theme") { // a half-filled disc, as on the web page
        moveTo(20f, 12f); arcToRelative(8f, 8f, 0f, true, true, -16f, 0f); arcToRelative(8f, 8f, 0f, true, true, 16f, 0f)
        for (x in listOf(12f, 13.6f, 15.2f, 16.8f, 18.4f)) { val h = kotlin.math.sqrt(64f - (x - 12f) * (x - 12f)); moveTo(x, 12f - h); lineTo(x, 12f + h) }
    }
    val search = icon("Search") {
        moveTo(17f, 11f); arcToRelative(6f, 6f, 0f, true, true, -12f, 0f); arcToRelative(6f, 6f, 0f, true, true, 12f, 0f)
        moveTo(15.5f, 15.5f); lineTo(20f, 20f)
    }
    val more = icon("More") { for (y in listOf(6f, 12f, 18f)) { moveTo(12f, y); lineTo(12f, y + 0.01f) } }
    val flag = icon("Gap") { moveTo(6f, 21f); lineTo(6f, 4f); lineTo(18f, 4f); lineTo(15f, 8.5f); lineTo(18f, 13f); lineTo(6f, 13f) }
    val check = icon("Known") { moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19.5f, 7f) }
    val fit = icon("Fit") {
        moveTo(4f, 9f); lineTo(4f, 4f); lineTo(9f, 4f); moveTo(15f, 4f); lineTo(20f, 4f); lineTo(20f, 9f)
        moveTo(20f, 15f); lineTo(20f, 20f); lineTo(15f, 20f); moveTo(9f, 20f); lineTo(4f, 20f); lineTo(4f, 15f)
    }
    val reset = icon("Reset") {
        moveTo(5f, 5f); lineTo(5f, 10f); lineTo(10f, 10f)
        moveTo(5.5f, 10f); arcToRelative(7f, 7f, 0f, true, true, -0.6f, 4.5f)
    }
}
