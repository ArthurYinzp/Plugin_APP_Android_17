package com.zpyin.tools.plugin.axiom.modes

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zpyin.tools.plugin.axiom.ui.Palette
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

enum class SeriesStyle { LINE, DOTS, BARS }

/** Data to draw; NaN y breaks a line. [highlight] marks bars / the shaded area of a line. */
class Series(
    val xs: DoubleArray,
    val ys: DoubleArray,
    val color: Color,
    val style: SeriesStyle = SeriesStyle.LINE,
    val highlight: ((Double) -> Boolean)? = null,
)

/** Range with a little air around it, and "nice" tick steps. */
class Axis(val min: Double, val max: Double) {
    val step: Double = niceStep((max - min) / 5)
    fun ticks(): List<Double> {
        val out = ArrayList<Double>()
        var t = ceil(min / step) * step
        while (t <= max + step * 1e-9 && out.size < 20) {
            out += if (abs(t) < step * 1e-9) 0.0 else t
            t += step
        }
        return out
    }

    companion object {
        fun niceStep(raw: Double): Double {
            if (!(raw > 0) || !raw.isFinite()) return 1.0
            val p = 10.0.pow(floor(log10(raw)))
            val m = raw / p
            return p * when {
                m < 1.5 -> 1.0
                m < 3.5 -> 2.0
                m < 7.5 -> 5.0
                else -> 10.0
            }
        }

        /** Fits the finite values (ignoring the most extreme 2 % on each side when there are many, so poles do not flatten everything). */
        fun fit(values: List<Double>, includeZero: Boolean = false): Axis {
            val v = values.filter { it.isFinite() }.sorted()
            if (v.isEmpty()) return Axis(-1.0, 1.0)
            val cut = if (v.size > 50) v.size / 50 else 0
            var lo = v[cut]
            var hi = v[v.size - 1 - cut]
            if (includeZero) { lo = min(lo, 0.0); hi = max(hi, 0.0) }
            if (hi - lo < 1e-12) { lo -= 1; hi += 1 }
            val pad = (hi - lo) * 0.08
            return Axis(lo - pad, hi + pad)
        }
    }
}

/** A static chart: paths and tick layouts are cached per input/size (no per-frame allocations). */
@Composable
fun Plot(x: Axis, y: Axis, series: List<Series>, modifier: Modifier = Modifier, label: (Double) -> String = ::tick) {
    val measurer = rememberTextMeasurer()
    val grid = Palette.grid
    val axis = Palette.faint
    val textColor = Palette.dim
    val style = remember(textColor) { TextStyle(fontSize = 10.sp, color = textColor, fontFeatureSettings = "tnum") }
    Box(
        modifier.drawWithCache {
            val left = 40.dp.toPx()
            val bottom = 22.dp.toPx()
            val w = size.width - left - 8.dp.toPx()
            val h = size.height - bottom - 8.dp.toPx()
            val top = 8.dp.toPx()
            val xSpan = (x.max - x.min).takeIf { it > 0 && it.isFinite() } ?: 1.0
            val ySpan = (y.max - y.min).takeIf { it > 0 && it.isFinite() } ?: 1.0
            if (w <= 0 || h <= 0) return@drawWithCache onDrawBehind { }

            fun px(v: Double) = (left + (v - x.min) / xSpan * w).toFloat()
            fun py(v: Double) = (top + (y.max - v) / ySpan * h).toFloat()

            val xTicks = x.ticks().map { t -> px(t) to measurer.measure(label(t), style) }
            val yTicks = y.ticks().map { t -> py(t) to measurer.measure(label(t), style) }
            val lineStroke = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            val borderStroke = Stroke(1f)
            val dotR = 4.dp.toPx()
            val innerDotR = 1.6.dp.toPx()
            val labelGapX = 4.dp.toPx()
            val labelGapY = 6.dp.toPx()
            val defaultBarW = 12.dp.toPx()
            val baselineY = py(max(y.min, min(0.0, y.max)))

            val lineCache = ArrayList<Triple<Color, Path, Path>>()
            for (s in series) if (s.style == SeriesStyle.LINE) {
                val path = Path()
                var pen = false
                val fill = Path()
                var filling = false
                var lastFillX = left
                for (i in s.xs.indices) {
                    val yv = s.ys[i]
                    if (!yv.isFinite() || yv > y.max + ySpan * 4 || yv < y.min - ySpan * 4) {
                        if (filling) {
                            fill.lineTo(lastFillX, baselineY)
                            fill.close()
                            filling = false
                        }
                        pen = false
                        continue
                    }
                    val pxv = px(s.xs[i])
                    val pyv = py(yv)
                    if (pen) path.lineTo(pxv, pyv) else path.moveTo(pxv, pyv)
                    pen = true
                    val hl = s.highlight?.invoke(s.xs[i]) == true
                    if (hl) {
                        if (!filling) { fill.moveTo(pxv, baselineY); filling = true }
                        fill.lineTo(pxv, pyv)
                        lastFillX = pxv
                    } else if (filling) {
                        fill.lineTo(lastFillX, baselineY)
                        fill.close()
                        filling = false
                    }
                }
                if (filling) {
                    fill.lineTo(lastFillX, baselineY)
                    fill.close()
                }
                lineCache += Triple(s.color, path, fill)
            }

            onDrawBehind {
                for ((X, l) in xTicks) {
                    drawLine(grid, Offset(X, top), Offset(X, top + h), 1f)
                    drawText(l, topLeft = Offset((X - l.size.width / 2f).coerceIn(left - 6f, size.width - l.size.width.toFloat()), top + h + labelGapX))
                }
                for ((Y, l) in yTicks) {
                    drawLine(grid, Offset(left, Y), Offset(left + w, Y), 1f)
                    drawText(l, topLeft = Offset(left - l.size.width - labelGapY, Y - l.size.height / 2f))
                }
                if (0.0 in x.min..x.max) drawLine(axis, Offset(px(0.0), top), Offset(px(0.0), top + h), 1.5f)
                if (0.0 in y.min..y.max) drawLine(axis, Offset(left, py(0.0)), Offset(left + w, py(0.0)), 1.5f)

                clipRect(left, top, left + w, top + h) {
                    var lineIdx = 0
                    for (s in series) when (s.style) {
                        SeriesStyle.LINE -> {
                            val (c, path, fill) = lineCache[lineIdx++]
                            drawPath(fill, c.copy(alpha = 0.22f))
                            drawPath(path, c, style = lineStroke)
                        }
                        SeriesStyle.DOTS -> for (i in s.xs.indices) if (s.ys[i].isFinite()) {
                            val P = Offset(px(s.xs[i]), py(s.ys[i]))
                            drawCircle(s.color, dotR, P)
                            drawCircle(Color.White.copy(alpha = 0.25f), innerDotR, P)
                        }
                        SeriesStyle.BARS -> {
                            val bw = if (s.xs.size > 1) max(1.5f, (px(s.xs[1]) - px(s.xs[0])) * 0.72f) else defaultBarW
                            val base = py(0.0)
                            for (i in s.xs.indices) if (s.ys[i].isFinite()) {
                                val Y = py(s.ys[i])
                                val hl = s.highlight?.invoke(s.xs[i]) == true
                                drawRect(if (hl) s.color else s.color.copy(alpha = 0.28f), Offset(px(s.xs[i]) - bw / 2, min(Y, base)),
                                    Size(bw, abs(base - Y)))
                            }
                        }
                    }
                }
                drawRect(grid, Offset(left, top), Size(w, h), style = borderStroke)
            }
        },
    )
}

/** Compact label with 6 significant digits, or as many as neighbours [step] apart need to differ. */
fun tick(v: Double, step: Double = 0.0): String {
    if (v == 0.0 || !v.isFinite()) return if (v == 0.0) "0" else "—"
    val a = abs(v)
    val digits = if (step > 0) (floor(log10(a)) - floor(log10(step)) + 2).toInt().coerceIn(2, 15) else 6
    val b = java.math.BigDecimal(v).round(java.math.MathContext(digits)).stripTrailingZeros()
    val text = if (a >= 1e5 || a < 1e-3) {
        val e = b.precision() - b.scale() - 1
        b.movePointLeft(e).stripTrailingZeros().toPlainString() + "e" + e
    } else b.toPlainString()
    return text.replace("-", "−")
}
