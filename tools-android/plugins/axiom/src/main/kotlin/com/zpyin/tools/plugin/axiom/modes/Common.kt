package com.zpyin.tools.plugin.axiom.modes

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import com.zpyin.tools.plugin.axiom.edit.Format
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.engine.Num
import com.zpyin.tools.plugin.axiom.ui.AxIcons
import com.zpyin.tools.plugin.axiom.ui.MathView
import com.zpyin.tools.plugin.axiom.ui.Tab

/** The calculator's modes; each brings its own keypad tabs. [enter] labels the "=" key. */
enum class Mode(val icon: ImageVector, val tabs: List<Tab>, val enter: String = "=") {
    CALC(AxIcons.calc, listOf(Tab.FUNC, Tab.CALC, Tab.SOLVE, Tab.COMPLEX, Tab.BASE, Tab.VARS)),
    GRAPH(AxIcons.graph, listOf(Tab.FUNC, Tab.CALC)),
    MATRIX(AxIcons.matrix, listOf(Tab.MATRIX, Tab.FUNC)),
    VECTOR(AxIcons.vector, listOf(Tab.VECTOR, Tab.FUNC)),
    STATS(AxIcons.stats, listOf(Tab.FUNC), enter = "Next"),
    DIST(AxIcons.dist, listOf(Tab.FUNC)),
    TABLE(AxIcons.table, listOf(Tab.FUNC, Tab.CALC)),
    UNITS(AxIcons.units, listOf(Tab.FUNC)),
    SHEET(AxIcons.sheet, listOf(Tab.SHEET, Tab.FUNC), enter = "Enter"),
}

/** A grid of values between square brackets; columns and rows size to their largest entry. */
@Composable
fun BracketGrid(
    cells: List<List<Num>>,
    options: FormatOptions,
    fontSize: TextUnit,
    color: Color,
    modifier: Modifier = Modifier,
    decimal: Boolean = false,
) {
    val rows = cells.size
    val cols = cells.firstOrNull()?.size ?: 0
    Box(
        modifier.drawBehind {
            val w = 1.6.dp.toPx()
            val arm = 6.dp.toPx()
            val inset = w / 2
            fun bracket(x: Float, dir: Float) {
                drawLine(color, Offset(x, inset), Offset(x, size.height - inset), w, StrokeCap.Round)
                drawLine(color, Offset(x, inset), Offset(x + dir * arm, inset), w, StrokeCap.Round)
                drawLine(color, Offset(x, size.height - inset), Offset(x + dir * arm, size.height - inset), w, StrokeCap.Round)
            }
            bracket(inset, 1f)
            bracket(size.width - inset, -1f)
        }.padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        val formatted = remember(cells, options, decimal) {
            cells.map { r -> r.map { Format.row(it, options, decimal, ensureDecimalPoint = decimal) } }
        }
        Layout(content = {
            for (r in formatted) for (row in r) {
                MathView(row, 0, fontSize, color)
            }
        }) { measurables, constraints ->
            val loose = Constraints()
            val ps = measurables.map { it.measure(loose) }
            val gapX = 20.dp.roundToPx()
            val gapY = 8.dp.roundToPx()
            val colW = IntArray(cols) { c -> (0 until rows).maxOf { ps[it * cols + c].width } }
            val rowH = IntArray(rows) { r -> (0 until cols).maxOf { ps[r * cols + it].height } }
            val width = colW.sum() + gapX * (cols - 1).coerceAtLeast(0)
            val height = rowH.sum() + gapY * (rows - 1).coerceAtLeast(0)
            layout(constraints.constrainWidth(width), constraints.constrainHeight(height)) {
                var y = 0
                for (r in 0 until rows) {
                    var x = 0
                    for (c in 0 until cols) {
                        val p = ps[r * cols + c]
                        // Right-align numbers in their column, centre vertically in the row.
                        p.place(x + colW[c] - p.width, y + (rowH[r] - p.height) / 2)
                        x += colW[c] + gapX
                    }
                    y += rowH[r] + gapY
                }
            }
        }
    }
}
