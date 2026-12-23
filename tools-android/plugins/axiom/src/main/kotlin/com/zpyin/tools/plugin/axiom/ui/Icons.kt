package com.zpyin.tools.plugin.axiom.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Line icons on a 24-unit grid, drawn black and tinted by Icon. */
object AxIcons {
    private fun icon(name: String, fills: List<PathBuilder.() -> Unit> = emptyList(), stroke: PathBuilder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
            path(stroke = SolidColor(Color.Black), strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round, pathBuilder = stroke)
            fills.forEach { path(fill = SolidColor(Color.Black), pathBuilder = it) }
        }.build()

    private fun PathBuilder.rect(l: Float, t: Float, r: Float, b: Float, rad: Float) {
        moveTo(l + rad, t); lineTo(r - rad, t); arcTo(rad, rad, 0f, false, true, r, t + rad)
        lineTo(r, b - rad); arcTo(rad, rad, 0f, false, true, r - rad, b)
        lineTo(l + rad, b); arcTo(rad, rad, 0f, false, true, l, b - rad)
        lineTo(l, t + rad); arcTo(rad, rad, 0f, false, true, l + rad, t); close()
    }

    private fun PathBuilder.circle(x: Float, y: Float, r: Float) {
        moveTo(x - r, y); arcTo(r, r, 0f, true, true, x + r, y); arcTo(r, r, 0f, true, true, x - r, y); close()
    }

    private fun dot(x: Float, y: Float, r: Float = 1.25f): PathBuilder.() -> Unit = { circle(x, y, r) }

    val calc = icon("Calculate", listOf(dot(9f, 12.5f), dot(15f, 12.5f), dot(9f, 17f), dot(15f, 17f))) {
        rect(5f, 3f, 19f, 21f, 3f)
        moveTo(8.5f, 7.5f); lineTo(15.5f, 7.5f)
    }

    val matrix = icon("Matrix", listOf(dot(9.5f, 9.5f), dot(14.5f, 9.5f), dot(9.5f, 14.5f), dot(14.5f, 14.5f))) {
        moveTo(7f, 4f); lineTo(4.5f, 4f); lineTo(4.5f, 20f); lineTo(7f, 20f)
        moveTo(17f, 4f); lineTo(19.5f, 4f); lineTo(19.5f, 20f); lineTo(17f, 20f)
    }

    val vector = icon("Vector") {
        moveTo(5f, 19f); lineTo(18.5f, 5.5f)
        moveTo(11f, 5f); lineTo(19f, 5f); lineTo(19f, 13f)
    }

    val stats = icon("Statistics") {
        moveTo(4f, 20f); lineTo(20f, 20f)
        moveTo(7f, 20f); lineTo(7f, 13f)
        moveTo(12f, 20f); lineTo(12f, 6f)
        moveTo(17f, 20f); lineTo(17f, 10f)
    }

    val dist = icon("Distribution") {
        moveTo(3f, 19f)
        curveTo(7f, 19f, 8.5f, 5f, 12f, 5f)
        curveTo(15.5f, 5f, 17f, 19f, 21f, 19f)
        moveTo(12f, 9f); lineTo(12f, 19f)
    }

    val table = icon("Table") {
        rect(3.5f, 4.5f, 20.5f, 19.5f, 2.5f)
        moveTo(10f, 4.5f); lineTo(10f, 19.5f)
        moveTo(3.5f, 9.5f); lineTo(20.5f, 9.5f)
        moveTo(3.5f, 14.5f); lineTo(20.5f, 14.5f)
    }

    val units = icon("Units") {
        moveTo(4f, 8f); lineTo(19f, 8f); moveTo(15f, 4f); lineTo(19f, 8f); lineTo(15f, 12f)
        moveTo(20f, 16f); lineTo(5f, 16f); moveTo(9f, 12f); lineTo(5f, 16f); lineTo(9f, 20f)
    }

    val sheet = icon("Sheet", listOf({ rect(4f, 4f, 20f, 9f, 2f) })) {
        rect(4f, 4f, 20f, 20f, 2.5f)
        moveTo(4f, 14.5f); lineTo(20f, 14.5f)
        moveTo(9.5f, 9f); lineTo(9.5f, 20f)
        moveTo(14.75f, 9f); lineTo(14.75f, 20f)
    }

    val settings = icon("Settings", listOf(dot(9f, 7f, 2.6f), dot(15f, 17f, 2.6f))) {
        moveTo(4f, 7f); lineTo(20f, 7f); moveTo(4f, 17f); lineTo(20f, 17f)
    }

    val close = icon("Close") {
        moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f)
    }

    val clear = icon("Clear") {
        moveTo(5f, 7f); lineTo(19f, 7f)
        moveTo(9.5f, 7f); lineTo(9.5f, 4.5f); lineTo(14.5f, 4.5f); lineTo(14.5f, 7f)
        moveTo(7f, 7f); lineTo(8f, 20f); lineTo(16f, 20f); lineTo(17f, 7f)
    }

    val copy = icon("Copy") {
        rect(8.5f, 8.5f, 19.5f, 19.5f, 2.5f)
        moveTo(15.5f, 8.5f); lineTo(15.5f, 6.5f); quadTo(15.5f, 4.5f, 13.5f, 4.5f); lineTo(6.5f, 4.5f)
        quadTo(4.5f, 4.5f, 4.5f, 6.5f); lineTo(4.5f, 13.5f); quadTo(4.5f, 15.5f, 6.5f, 15.5f); lineTo(8.5f, 15.5f)
    }

    val paste = icon("Paste") {
        rect(5f, 5.5f, 19f, 20.5f, 2.5f)
        rect(9f, 3.5f, 15f, 7.5f, 1.5f)
        moveTo(9f, 12f); lineTo(15f, 12f); moveTo(9f, 16f); lineTo(13f, 16f)
    }

    val fillDown = icon("Fill down") {
        rect(5f, 4f, 19f, 9f, 2f)
        moveTo(12f, 11.5f); lineTo(12f, 20f); moveTo(8.5f, 16.5f); lineTo(12f, 20f); lineTo(15.5f, 16.5f)
    }

    val fillRight = icon("Fill right") {
        rect(4f, 5f, 9f, 19f, 2f)
        moveTo(11.5f, 12f); lineTo(20f, 12f); moveTo(16.5f, 8.5f); lineTo(20f, 12f); lineTo(16.5f, 15.5f)
    }

    val cut = icon("Cut") {
        circle(7f, 17.5f, 2.6f); circle(17f, 17.5f, 2.6f)
        moveTo(8.8f, 15.6f); lineTo(17.5f, 4.5f); moveTo(15.2f, 15.6f); lineTo(6.5f, 4.5f)
    }

    val insert = icon("Insert") {
        moveTo(7f, 17f); lineTo(17f, 7f); moveTo(9f, 7f); lineTo(17f, 7f); lineTo(17f, 15f)
    }

    val plus = icon("Add") { moveTo(12f, 5f); lineTo(12f, 19f); moveTo(5f, 12f); lineTo(19f, 12f) }
    val minus = icon("Remove") { moveTo(5f, 12f); lineTo(19f, 12f) }

    val graph = icon("Graph") {
        moveTo(4f, 19f); lineTo(20f, 19f)
        moveTo(5f, 4f); lineTo(5f, 20f)
        moveTo(6f, 15f)
        curveTo(9f, 5f, 12f, 5f, 14f, 12f)
        curveTo(16f, 19f, 18.5f, 15f, 20f, 7f)
    }

    val undo = icon("Undo") {
        moveTo(9f, 7f); lineTo(4.5f, 11.5f); lineTo(9f, 16f)
        moveTo(5f, 11.5f); lineTo(14.5f, 11.5f)
        arcTo(4.5f, 4.5f, 0f, false, true, 14.5f, 20.5f)
        lineTo(12f, 20.5f)
    }

    val redo = icon("Redo") {
        moveTo(15f, 7f); lineTo(19.5f, 11.5f); lineTo(15f, 16f)
        moveTo(19f, 11.5f); lineTo(9.5f, 11.5f)
        arcTo(4.5f, 4.5f, 0f, false, false, 9.5f, 20.5f)
        lineTo(12f, 20.5f)
    }

    val vars = icon("Variables") {
        moveTo(5f, 8f); lineTo(11f, 16f)
        moveTo(11f, 8f); lineTo(5f, 16f)
        moveTo(14.5f, 10.5f); lineTo(19.5f, 10.5f)
        moveTo(14.5f, 14f); lineTo(19.5f, 14f)
    }

    val history = icon("History") {
        moveTo(4.5f, 12f)
        arcTo(7.5f, 7.5f, 0f, true, true, 7f, 17.6f)
        moveTo(4.5f, 7.5f); lineTo(4.5f, 12f); lineTo(9f, 12f)
        moveTo(12f, 8.5f); lineTo(12f, 12.5f); lineTo(15f, 14.5f)
    }

    val keyboard = icon("Keyboard", listOf(
        dot(7.5f, 9.5f, 0.9f), dot(12f, 9.5f, 0.9f), dot(16.5f, 9.5f, 0.9f),
        dot(7.5f, 13f, 0.9f), dot(12f, 13f, 0.9f), dot(16.5f, 13f, 0.9f),
    )) {
        rect(3.5f, 5.5f, 20.5f, 18.5f, 2.5f)
        moveTo(8f, 16f); lineTo(16f, 16f)
    }
}
