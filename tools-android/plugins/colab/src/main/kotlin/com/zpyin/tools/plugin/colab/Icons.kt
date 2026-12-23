package com.zpyin.tools.plugin.colab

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
    private fun icon(name: String, stroke: PathBuilder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(
                stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round, pathBuilder = stroke,
            )
        }.build()

    val close = icon("Close") { moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f) }
    val add = icon("Add") { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) }
    val open = icon("Open") {
        moveTo(3.5f, 18.5f); lineTo(3.5f, 5.5f); lineTo(9.5f, 5.5f); lineTo(11.5f, 8f); lineTo(20.5f, 8f); lineTo(20.5f, 18.5f); close()
    }
    val code = icon("Code") {
        moveTo(8f, 7f); lineTo(3f, 12f); lineTo(8f, 17f)
        moveTo(16f, 7f); lineTo(21f, 12f); lineTo(16f, 17f)
        moveTo(13.5f, 5f); lineTo(10.5f, 19f)
    }
    val bolt = icon("Compute") { moveTo(13f, 3f); lineTo(5f, 13.5f); lineTo(11.5f, 13.5f); lineTo(10.5f, 21f); lineTo(19f, 10f); lineTo(12.5f, 10f); close() }
    val more = icon("More") {
        for (y in listOf(6f, 12f, 18f)) { moveTo(12f, y); lineTo(12f, y + 0.01f) }
    }
}
