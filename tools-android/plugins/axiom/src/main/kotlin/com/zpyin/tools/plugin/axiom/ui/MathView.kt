package com.zpyin.tools.plugin.axiom.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.Density
import com.zpyin.tools.plugin.axiom.edit.Cursor
import com.zpyin.tools.plugin.axiom.edit.Kind
import com.zpyin.tools.plugin.axiom.edit.Node
import com.zpyin.tools.plugin.axiom.edit.Row
import com.zpyin.tools.plugin.axiom.edit.Struct
import com.zpyin.tools.plugin.axiom.edit.Sym
import kotlin.math.max

/**
 * Draws a [Row] in textbook form: stacked fractions, radicals with a bar over the radicand, raised
 * exponents, ∫ and Σ with their bounds. With [cursor] set it is an editor: empty slots show as dashed
 * boxes, the cursor is a static bar (no blinking, so nothing redraws while idle) and taps move it.
 * Layout is recomputed only when [version] changes.
 */
@Composable
fun MathView(
    row: Row,
    version: Int,
    fontSize: TextUnit,
    color: Color,
    modifier: Modifier = Modifier,
    cursor: Cursor? = null,
    cursorColor: Color = color,
    onTap: ((Cursor) -> Unit)? = null,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val px = with(density) { fontSize.toPx() }
    val laid = remember(row, version, px, color, cursor != null, density) {
        MathLayout(measurer, density, px, color, editable = cursor != null).lay(row)
    }
    val wDp = with(density) { laid.width.toDp() }
    val hDp = with(density) { laid.height.toDp() }
    val currentOnTap by rememberUpdatedState(onTap)
    val tap = if (onTap != null) Modifier.pointerInput(laid) {
        detectTapGestures { p -> laid.nearest(p)?.let { currentOnTap?.invoke(Cursor(it.row, it.index)) } }
    } else Modifier
    Canvas(modifier.then(tap).size(wDp, hDp)) {
        laid.ops.forEach { it(this) }
        if (cursor != null) {
            val s = laid.stops.firstOrNull { it.row === cursor.row && it.index == cursor.index } ?: return@Canvas
            drawLine(cursorColor, Offset(s.x, s.top), Offset(s.x, s.bottom), strokeWidth = max(2f, px * 0.07f))
        }
    }
}

/** A cursor position on screen. */
class Stop(val row: Row, val index: Int, val x: Float, val top: Float, val bottom: Float)

class Laid(val width: Float, val height: Float, val baseline: Float, val ops: List<DrawScope.() -> Unit>, val stops: List<Stop>) {
    fun nearest(p: Offset): Stop? = stops.minByOrNull { s ->
        val dy = when {
            p.y < s.top -> s.top - p.y
            p.y > s.bottom -> p.y - s.bottom
            else -> 0f
        }
        val dx = p.x - s.x
        dx * dx + 4 * dy * dy + (s.bottom - s.top) * 0.01f // prefer the innermost (smaller) row on ties
    }
}

private class Box(val w: Float, val asc: Float, val desc: Float, val paint: Painter.(x: Float, base: Float) -> Unit)

private class Painter {
    val ops = ArrayList<DrawScope.() -> Unit>()
    val stops = ArrayList<Stop>()
}

private class MathLayout(
    private val measurer: TextMeasurer,
    private val density: Density,
    private val base: Float,
    private val color: Color,
    private val editable: Boolean,
) {
    private val cache = HashMap<Pair<String, Float>, TextLayoutResult>()
    private val stroke get() = max(1.5f, base * 0.055f)

    fun lay(r: Row): Laid {
        val b = row(r, base, top = true)
        val pad = base * 0.08f
        val p = Painter()
        b.paint(p, pad, pad + b.asc)
        return Laid(b.w + 2 * pad, b.asc + b.desc + 2 * pad, pad + b.asc, p.ops, p.stops)
    }

    private fun measure(text: String, s: Float): TextLayoutResult = cache.getOrPut(text to s) {
        measurer.measure(AnnotatedString(text), TextStyle(fontSize = with(density) { s.toSp() }, fontFeatureSettings = "tnum"))
    }

    private fun text(t: String, s: Float, c: Color = color): Box {
        if (t.isEmpty()) return Box(0f, 0f, 0f) { _, _ -> }
        val l = measure(t, s)
        val asc = l.firstBaseline
        return Box(l.size.width.toFloat(), asc, l.size.height - asc) { x, b ->
            ops += { drawText(l, c, topLeft = Offset(x, b - asc)) }
        }
    }

    private fun hcat(boxes: List<Box>): Box {
        val w = boxes.sumOf { it.w.toDouble() }.toFloat()
        val asc = boxes.maxOfOrNull { it.asc } ?: 0f
        val desc = boxes.maxOfOrNull { it.desc } ?: 0f
        return Box(w, asc, desc) { x, b ->
            var cx = x
            for (bx in boxes) {
                bx.paint(this, cx, b)
                cx += bx.w
            }
        }
    }

    private fun row(r: Row, s: Float, top: Boolean = false): Box {
        if (r.items.isEmpty()) {
            if (!editable) return Box(0f, s * 0.7f, s * 0.1f) { _, _ -> }
            val w = if (top) s * 0.1f else s * 0.55f
            val asc = s * 0.72f
            val desc = s * 0.08f
            return Box(w, asc, desc) { x, b ->
                stops += Stop(r, 0, x + if (top) 0f else w / 2, b - asc, b + desc)
                if (!top) {
                    val sw = stroke
                    val dashColor = color.copy(alpha = 0.45f)
                    val dashStyle = Stroke(sw, pathEffect = PathEffect.dashPathEffect(floatArrayOf(sw * 2, sw * 2)))
                    val topLeft = Offset(x + w * 0.1f, b - asc * 0.92f)
                    val boxSize = Size(w * 0.8f, asc * 0.92f + desc)
                    ops += { drawRect(dashColor, topLeft, boxSize, style = dashStyle) }
                }
            }
        }
        val boxes = ArrayList<Box>()
        var prev: Box? = null
        for (n in r.items) {
            val b = node(n, s, prev)
            boxes += b
            prev = b
        }
        val w = boxes.sumOf { it.w.toDouble() }.toFloat()
        val asc = max(boxes.maxOf { it.asc }, s * 0.72f)
        val desc = max(boxes.maxOf { it.desc }, s * 0.08f)
        return Box(w, asc, desc) { x, b ->
            var cx = x
            boxes.forEachIndexed { i, bx ->
                stops += Stop(r, i, cx, b - asc, b + desc)
                bx.paint(this, cx, b)
                cx += bx.w
            }
            stops += Stop(r, boxes.size, cx, b - asc, b + desc)
        }
    }

    private fun small(s: Float, k: Float) = max(s * k, base * 0.42f)

    private fun node(n: Node, s: Float, prev: Box?): Box = when (n) {
        is Sym -> text(n.label, s)
        is Struct -> when (n.kind) {
            Kind.FRAC -> frac(row(n.slots[0], small(s, 0.88f)), row(n.slots[1], small(s, 0.88f)), s)
            Kind.SQRT -> radical(row(n.slots[0], s), null, s)
            Kind.ROOT -> radical(row(n.slots[1], s), row(n.slots[0], small(s, 0.55f)), s)
            Kind.POW -> power(row(n.slots[0], small(s, 0.7f)), prev, s)
            Kind.ABS -> abs(row(n.slots[0], s), s)
            Kind.LOGB -> hcat(listOf(text("log", s), lowered(row(n.slots[0], small(s, 0.65f)), s * 0.28f),
                text("(", s), row(n.slots[1], s), text(")", s)))
            Kind.INTEG -> integral(n, s)
            Kind.SUM, Kind.PROD -> bigOp(n, s)
            Kind.DERIV -> hcat(listOf(frac(text("d", small(s, 0.8f)), text("dx", small(s, 0.8f)), s), text("(", s),
                row(n.slots[0], s), text(")", s), bar(s),
                lowered(hcat(listOf(text("x=", small(s, 0.6f)), row(n.slots[1], small(s, 0.6f)))), s * 0.35f)))
        }
    }

    private fun frac(num: Box, den: Box, s: Float): Box {
        val axis = s * 0.3f
        val gap = s * 0.12f
        val pad = s * 0.12f
        val w = max(num.w, den.w) + 2 * pad
        val asc = axis + gap + num.desc + num.asc
        val desc = gap - axis + den.asc + den.desc
        return Box(w, asc, max(desc, 0f)) { x, b ->
            num.paint(this, x + (w - num.w) / 2, b - axis - gap - num.desc)
            den.paint(this, x + (w - den.w) / 2, b - axis + gap + den.asc)
            val sw = stroke
            ops += { drawLine(color, Offset(x + pad * 0.5f, b - axis), Offset(x + w - pad * 0.5f, b - axis), sw) }
        }
    }

    private fun radical(rad: Box, index: Box?, s: Float): Box {
        val sign = s * 0.6f
        val lead = index?.let { max(0f, it.w - sign * 0.45f) } ?: 0f
        val over = s * 0.16f
        val asc = max(rad.asc + over, index?.let { s * 0.35f + it.asc + it.desc } ?: 0f)
        val desc = rad.desc + s * 0.04f
        val w = lead + sign + rad.w + s * 0.1f
        return Box(w, asc, desc) { x, b ->
            index?.paint(this, x, b - s * 0.35f - index.desc)
            rad.paint(this, x + lead + sign, b)
            val sw = stroke
            val topY = b - rad.asc - over + sw
            val p = Path().apply {
                moveTo(x + lead + sign * 0.05f, b - s * 0.28f)
                lineTo(x + lead + sign * 0.25f, b - s * 0.36f)
                lineTo(x + lead + sign * 0.5f, b + rad.desc)
                lineTo(x + lead + sign * 0.92f, topY)
                lineTo(x + w, topY)
            }
            val strokeStyle = Stroke(sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
            ops += { drawPath(p, color, style = strokeStyle) }
        }
    }

    private fun power(e: Box, prev: Box?, s: Float): Box {
        val raise = max(s * 0.42f, (prev?.asc ?: s * 0.72f) - e.asc * 0.55f)
        return Box(e.w + s * 0.04f, raise + e.asc, max(0f, e.desc - raise)) { x, b -> e.paint(this, x + s * 0.02f, b - raise) }
    }

    private fun lowered(e: Box, by: Float) = Box(e.w, max(0f, e.asc - by), e.desc + by) { x, b -> e.paint(this, x, b + by) }

    private fun abs(c: Box, s: Float): Box {
        val pad = s * 0.16f
        return Box(c.w + 2 * pad, c.asc + s * 0.04f, c.desc + s * 0.04f) { x, b ->
            c.paint(this, x + pad, b)
            val sw = stroke
            val top = b - c.asc
            val bottom = b + c.desc
            ops += {
                drawLine(color, Offset(x + pad * 0.45f, top), Offset(x + pad * 0.45f, bottom), sw)
                drawLine(color, Offset(x + c.w + pad * 1.55f, top), Offset(x + c.w + pad * 1.55f, bottom), sw)
            }
        }
    }

    private fun bar(s: Float) = Box(s * 0.2f, s * 0.85f, s * 0.35f) { x, b ->
        val sw = stroke
        ops += { drawLine(color, Offset(x + s * 0.1f, b - s * 0.85f), Offset(x + s * 0.1f, b + s * 0.35f), sw) }
    }

    private fun integral(n: Struct, s: Float): Box {
        val sign = text("∫", s * 1.5f)
        val hi = row(n.slots[1], small(s, 0.6f))
        val lo = row(n.slots[0], small(s, 0.6f))
        val bounds = Box(max(hi.w, lo.w), s * 0.8f + hi.asc, s * 0.45f + lo.desc + lo.asc * 0.2f) { x, b ->
            hi.paint(this, x, b - s * 0.8f)
            lo.paint(this, x, b + s * 0.45f)
        }
        return hcat(listOf(lowered(sign, s * 0.12f), bounds, text(" ", s * 0.5f), row(n.slots[2], s), text(" dx", s)))
    }

    private fun bigOp(n: Struct, s: Float): Box {
        val sign = text(if (n.kind == Kind.SUM) "Σ" else "Π", s * 1.3f)
        val hi = row(n.slots[1], small(s, 0.6f))
        val lo = hcat(listOf(text("x=", small(s, 0.6f)), row(n.slots[0], small(s, 0.6f))))
        val w = maxOf(sign.w, hi.w, lo.w)
        val gap = s * 0.06f
        val col = Box(w, sign.asc + gap + hi.desc + hi.asc, sign.desc + gap + lo.asc + lo.desc) { x, b ->
            sign.paint(this, x + (w - sign.w) / 2, b)
            hi.paint(this, x + (w - hi.w) / 2, b - sign.asc - gap - hi.desc)
            lo.paint(this, x + (w - lo.w) / 2, b + sign.desc + gap + lo.asc)
        }
        return hcat(listOf(col, text("(", s), row(n.slots[2], s), text(")", s)))
    }

}
