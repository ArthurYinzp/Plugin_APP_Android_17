package com.zpyin.tools.plugin.axiom.modes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zpyin.tools.plugin.axiom.Field
import com.zpyin.tools.plugin.axiom.FileStore
import com.zpyin.tools.plugin.axiom.InputTarget
import com.zpyin.tools.plugin.axiom.LocalStrings
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.Evaluator
import com.zpyin.tools.plugin.axiom.engine.FeatureKind
import com.zpyin.tools.plugin.axiom.engine.GraphEngine
import com.zpyin.tools.plugin.axiom.engine.GraphFeature
import com.zpyin.tools.plugin.axiom.engine.Parser
import com.zpyin.tools.plugin.axiom.ui.Card
import com.zpyin.tools.plugin.axiom.ui.Chip
import com.zpyin.tools.plugin.axiom.ui.ChipRow
import com.zpyin.tools.plugin.axiom.ui.FieldBox
import com.zpyin.tools.plugin.axiom.ui.Hint
import com.zpyin.tools.plugin.axiom.ui.Palette
import com.zpyin.tools.plugin.axiom.ui.PillButton
import com.zpyin.tools.plugin.axiom.ui.SectionLabel
import com.zpyin.tools.plugin.axiom.ui.Type
import com.zpyin.tools.plugin.axiom.ui.numText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class GraphCurve(val index: Int, val xs: DoubleArray, val ys: DoubleArray)
class GraphSnapshot(val curves: List<GraphCurve>, val features: List<GraphFeature>, val errors: Map<Int, String>)
data class TracePoint(val curveIndex: Int, val x: Double, val y: Double, val label: String? = null)

class GraphSlot(val index: Int) {
    val field = Field()
    var enabled by mutableStateOf(true)
}

/**
 * Interactive 2D graphing mode: up to 4 simultaneous functions f₁–f₄, pan & pinch-to-zoom,
 * curve tracing, and automatic root / y-intercept / extremum / intersection detection.
 */
class GraphState(private val store: FileStore, private val scope: CoroutineScope, private val env: () -> Env) {
    val slots = mutableStateListOf(GraphSlot(0), GraphSlot(1))
    var activeIndex by mutableIntStateOf(0)
    var xMin by mutableDoubleStateOf(-10.0)
        private set
    var xMax by mutableDoubleStateOf(10.0)
        private set
    var yMin by mutableDoubleStateOf(-6.5)
        private set
    var yMax by mutableDoubleStateOf(6.5)
        private set
    var traceMode by mutableStateOf(false)
    var tracePoint by mutableStateOf<TracePoint?>(null)
    var snapshot by mutableStateOf(GraphSnapshot(emptyList(), emptyList(), emptyMap()))
        private set

    private var job: Job? = null

    init {
        slots.forEach(::wire)
    }

    private fun wire(slot: GraphSlot) {
        slot.field.onEdit = {
            save()
            scheduleCompute(80)
        }
        slot.field.onEnter = {
            save()
            scheduleCompute(0)
        }
    }

    fun target(): InputTarget = slots.getOrElse(activeIndex) { slots.first() }.field

    fun addSlot() {
        if (slots.size >= MAX_SLOTS) return
        val s = GraphSlot(slots.size)
        wire(s)
        slots += s
        activeIndex = s.index
        save()
    }

    fun toggleSlot(i: Int) {
        val s = slots.getOrNull(i) ?: return
        s.enabled = !s.enabled
        tracePoint = null
        save()
        scheduleCompute(0)
    }

    fun pan(dxUnits: Double, dyUnits: Double) {
        xMin += dxUnits
        xMax += dxUnits
        yMin += dyUnits
        yMax += dyUnits
        tracePoint = null
        scheduleCompute(35)
    }

    fun zoom(factor: Double, cx: Double = 0.5 * (xMin + xMax), cy: Double = 0.5 * (yMin + yMax)) {
        val f = factor.coerceIn(0.25, 4.0)
        val halfX = ((xMax - xMin) * 0.5 / f).coerceIn(1e-5, 1e6)
        val halfY = ((yMax - yMin) * 0.5 / f).coerceIn(1e-5, 1e6)
        val rx = (cx - xMin) / (xMax - xMin)
        val ry = (cy - yMin) / (yMax - yMin)
        xMin = cx - 2.0 * halfX * rx
        xMax = cx + 2.0 * halfX * (1.0 - rx)
        yMin = cy - 2.0 * halfY * ry
        yMax = cy + 2.0 * halfY * (1.0 - ry)
        tracePoint = null
        scheduleCompute(35)
    }

    fun resetView() {
        xMin = -10.0; xMax = 10.0
        yMin = -6.5; yMax = 6.5
        tracePoint = null
        scheduleCompute(0)
    }

    fun fitY() {
        val allY = snapshot.curves.flatMap { c -> c.ys.filter { it.isFinite() } }
        if (allY.isEmpty()) return
        val axis = Axis.fit(allY, includeZero = true)
        yMin = axis.min
        yMax = axis.max
        tracePoint = null
    }

    fun focusFeature(f: GraphFeature) {
        tracePoint = TracePoint(
            curveIndex = f.curveIndex,
            x = f.x,
            y = f.y,
            label = featureTag(f),
        )
        // Gently bring off-screen features into view if outside current Y bounds.
        if (f.y < yMin || f.y > yMax) {
            val half = max(2.0, (yMax - yMin) * 0.5)
            yMin = f.y - half
            yMax = f.y + half
        }
    }

    /** Snaps a finger position (in graph coordinates) to the closest sampled curve point. */
    fun traceAt(gx: Double, gy: Double) {
        var best: TracePoint? = null
        var bestDist = Double.POSITIVE_INFINITY
        val yScale = max(1e-9, yMax - yMin)
        for (c in snapshot.curves) {
            if (c.xs.isEmpty()) continue
            val idx = nearestIndex(c.xs, gx)
            val y = c.ys[idx]
            if (!y.isFinite()) continue
            val d = abs(y - gy) / yScale
            if (d < bestDist) {
                bestDist = d
                best = TracePoint(c.index, c.xs[idx], y)
            }
        }
        tracePoint = best
    }

    fun scheduleCompute(delayMs: Long = 0L) {
        job?.cancel()
        val entries = slots.map { it.index to (if (it.enabled && !it.field.isEmpty) it.field.text() else null) }
        val lo = xMin
        val hi = xMax
        val baseEnv = env().snapshot()
        job = scope.launch {
            if (delayMs > 0) delay(delayMs)
            val result = withContext(Dispatchers.Default) {
                val e = baseEnv.snapshot(cancelled = { !isActive })
                val ev = Evaluator(e)
                val curves = ArrayList<GraphCurve>()
                val parsed = ArrayList<Pair<Int, com.zpyin.tools.plugin.axiom.engine.Ast>>()
                val features = ArrayList<GraphFeature>()
                val errors = HashMap<Int, String>()
                for ((idx, src) in entries) {
                    if (src == null) continue
                    try {
                        val ast = Parser(src).parse()
                        val (xs, ys) = GraphEngine.sample(ev, ast, lo, hi, count = 360)
                        curves += GraphCurve(idx, xs, ys)
                        parsed += idx to ast
                        features += GraphEngine.analyzeCurve(ev, ast, idx, lo, hi)
                    } catch (c: CancellationException) {
                        throw c
                    } catch (ex: RuntimeException) {
                        errors[idx] = ex.message ?: "Error"
                    }
                }
                for (i in parsed.indices) {
                    for (j in i + 1 until parsed.size) {
                        features += GraphEngine.findIntersections(
                            ev, parsed[i].second, parsed[j].second, parsed[i].first, parsed[j].first, lo, hi,
                        )
                    }
                }
                GraphSnapshot(curves, features, errors)
            }
            snapshot = result
        }
    }

    suspend fun load() {
        val text = store.read("graph")
        if (text.isNullOrEmpty()) {
            // A starter curve that looks right in every angle unit (sin x in degrees is almost a flat line).
            slots[0].field.setPlain("x²−2")
            scheduleCompute(0)
            return
        }
        val lines = text.lines().filter { it.isNotEmpty() }
        if (lines.isEmpty()) return
        slots.clear()
        lines.take(MAX_SLOTS).forEachIndexed { i, line ->
            val enabled = line.substringBefore('\t', "true") == "true"
            val enc = line.substringAfter('\t', "")
            val s = GraphSlot(i).also {
                it.enabled = enabled
                if (enc.isNotEmpty()) it.field.load(enc)
                wire(it)
            }
            slots += s
        }
        while (slots.size < 2) {
            val s = GraphSlot(slots.size)
            wire(s)
            slots += s
        }
        activeIndex = 0
        scheduleCompute(0)
    }

    private fun save() {
        val text = slots.joinToString("\n") { "${it.enabled}\t${it.field.encoded()}" }
        store.write("graph", text)
    }

    private fun nearestIndex(xs: DoubleArray, target: Double): Int {
        var lo = 0
        var hi = xs.lastIndex
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (xs[mid] < target) lo = mid + 1 else hi = mid
        }
        return if (lo > 0 && abs(xs[lo - 1] - target) < abs(xs[lo] - target)) lo - 1 else lo
    }

    companion object {
        const val MAX_SLOTS = 4
        val SUB = arrayOf("₁", "₂", "₃", "₄")
    }
}

private fun featureTag(f: GraphFeature): String = when (f.kind) {
    FeatureKind.ROOT -> "Root"
    FeatureKind.Y_INTERCEPT -> "Y-int"
    FeatureKind.MIN -> "Min"
    FeatureKind.MAX -> "Max"
    FeatureKind.INTERSECTION -> "f${GraphState.SUB[f.curveIndex]}∩f${GraphState.SUB[f.otherIndex]}"
}

@Composable
private fun curveColors(): List<Color> = listOf(
    Palette.accent,
    Palette.cyan,
    Color(0xFFF59E0B), // amber
    Color(0xFF10B981), // emerald
)

@Composable
fun GraphScreen(state: GraphState, options: FormatOptions, wide: Boolean, modifier: Modifier = Modifier, onAngle: () -> Unit = {}) {
    val s = LocalStrings.current
    val colors = curveColors()

    val functionsCard: @Composable (Modifier) -> Unit = { m ->
        Card(m) {
            SectionLabel(s.functions) {
                if (state.slots.size < GraphState.MAX_SLOTS) {
                    PillButton("+ f${GraphState.SUB[state.slots.size]}", onClick = state::addSlot)
                }
            }
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.slots.forEachIndexed { idx, slot ->
                    val col = colors[idx % colors.size]
                    val hasErr = state.snapshot.errors[idx] != null
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            Modifier.size(28.dp).clip(CircleShape)
                                .background(if (slot.enabled) col else Palette.func)
                                .border(1.5.dp, col, CircleShape)
                                .clickable(role = Role.Checkbox) { state.toggleSlot(idx) },
                        )
                        FieldBox(
                            field = slot.field,
                            active = state.activeIndex == idx,
                            onActivate = { state.activeIndex = idx },
                            modifier = Modifier.weight(1f),
                            label = "f${GraphState.SUB[idx]}(x) =",
                            fontSize = 19.sp,
                            error = hasErr,
                            minHeight = 48.dp,
                            placeholder = if (idx == 0) s.functionExample else null,
                        )
                    }
                }
            }
        }
    }

    val canvasCard: @Composable (Modifier) -> Unit = { m ->
        Card(m) {
            ChipRow {
                Chip(s.trace, state.traceMode) {
                    state.traceMode = !state.traceMode
                    if (!state.traceMode) state.tracePoint = null
                }
                Chip("−", false) { state.zoom(0.65) }
                Chip("+", false) { state.zoom(1.5) }
                Chip(s.fitY, false) { state.fitY() }
                Chip(s.reset, false) { state.resetView() }
                Chip(options.angle.label, false) { onAngle() }
            }
            Spacer(Modifier.height(8.dp))
            InteractiveGraphCanvas(
                state = state,
                colors = colors,
                modifier = Modifier.fillMaxWidth().height(if (wide) 320.dp else 190.dp),
            )
            state.tracePoint?.let { tp ->
                Spacer(Modifier.height(8.dp))
                val c = colors[tp.curveIndex % colors.size]
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.func).padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(c))
                    Text(
                        (tp.label?.let { "$it · " } ?: "f${GraphState.SUB[tp.curveIndex]} · ") +
                            "x = ${numText(tp.x, options)},  y = ${numText(tp.y, options)}",
                        style = Type.mono,
                        color = Palette.text,
                    )
                }
            }
            val feats = state.snapshot.features
            if (feats.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                ChipRow {
                    feats.take(12).forEach { f ->
                        val selected = state.tracePoint?.let { abs(it.x - f.x) < 1e-6 && abs(it.y - f.y) < 1e-6 } == true
                        Chip("${featureTag(f)} (${tick(f.x)}, ${tick(f.y)})", selected) { state.focusFeature(f) }
                    }
                }
            } else {
                Spacer(Modifier.height(6.dp))
                Hint(s.graphHint)
            }
        }
    }

    if (wide) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(0.95f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                functionsCard(Modifier.fillMaxWidth())
            }
            Column(Modifier.weight(1.35f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                canvasCard(Modifier.fillMaxWidth())
            }
        }
    } else {
        Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            canvasCard(Modifier.fillMaxWidth())
            functionsCard(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun InteractiveGraphCanvas(state: GraphState, colors: List<Color>, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    val grid = Palette.grid
    val axisColor = Palette.faint
    val textColor = Palette.dim
    val bg = Palette.bg
    val highlightFill = Palette.text
    val style = remember(textColor) { TextStyle(fontSize = 10.sp, color = textColor, fontFeatureSettings = "tnum") }

    val xAxis = remember(state.xMin, state.xMax) { Axis(state.xMin, state.xMax) }
    val yAxis = remember(state.yMin, state.yMax) { Axis(state.yMin, state.yMax) }
    val snap = state.snapshot
    val trace = state.tracePoint
    val traceOn = state.traceMode

    val gestureMod = if (traceOn) {
        Modifier.pointerInput(state.xMin, state.xMax, state.yMin, state.yMax, snap) {
            awaitEachGesture {
                val left = 40.dp.toPx()
                val top = 8.dp.toPx()
                val bottom = 22.dp.toPx()
                val w = (size.width - left - 8.dp.toPx()).coerceAtLeast(1f)
                val h = (size.height - top - bottom).coerceAtLeast(1f)
                fun update(pos: Offset) {
                    val gx = state.xMin + ((pos.x - left) / w).coerceIn(0f, 1f) * (state.xMax - state.xMin)
                    val gy = state.yMax - ((pos.y - top) / h).coerceIn(0f, 1f) * (state.yMax - state.yMin)
                    state.traceAt(gx, gy)
                }
                val down = awaitFirstDown(requireUnconsumed = false)
                update(down.position)
                while (true) {
                    val ev = awaitPointerEvent()
                    val change = ev.changes.firstOrNull() ?: break
                    if (!change.pressed) break
                    update(change.position)
                    change.consume()
                }
            }
        }
    } else {
        Modifier.pointerInput(Unit) {
            detectTransformGestures { centroid, pan, zoom, _ ->
                val left = 40.dp.toPx()
                val top = 8.dp.toPx()
                val bottom = 22.dp.toPx()
                val w = (size.width - left - 8.dp.toPx()).coerceAtLeast(1f)
                val h = (size.height - top - bottom).coerceAtLeast(1f)
                if (zoom != 1f) {
                    val cx = state.xMin + ((centroid.x - left) / w).coerceIn(0f, 1f) * (state.xMax - state.xMin)
                    val cy = state.yMax - ((centroid.y - top) / h).coerceIn(0f, 1f) * (state.yMax - state.yMin)
                    state.zoom(zoom.toDouble(), cx, cy)
                }
                if (pan != Offset.Zero) {
                    val dx = -pan.x.toDouble() / w * (state.xMax - state.xMin)
                    val dy = pan.y.toDouble() / h * (state.yMax - state.yMin)
                    state.pan(dx, dy)
                }
            }
        }
    }

    Box(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(bg)
            .then(gestureMod)
            .drawWithCache {
                val left = 40.dp.toPx()
                val bottom = 22.dp.toPx()
                val top = 8.dp.toPx()
                val w = size.width - left - 8.dp.toPx()
                val h = size.height - bottom - top
                val xSpan = (xAxis.max - xAxis.min).takeIf { it > 0 && it.isFinite() } ?: 1.0
                val ySpan = (yAxis.max - yAxis.min).takeIf { it > 0 && it.isFinite() } ?: 1.0
                if (w <= 0 || h <= 0) return@drawWithCache onDrawBehind { }

                fun px(v: Double) = (left + (v - xAxis.min) / xSpan * w).toFloat()
                fun py(v: Double) = (top + (yAxis.max - v) / ySpan * h).toFloat()

                val xTicks = xAxis.ticks().map { t -> px(t) to measurer.measure(tick(t, xAxis.step), style) }
                val yTicks = yAxis.ticks().map { t -> py(t) to measurer.measure(tick(t, yAxis.step), style) }
                val lineStroke = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                val borderStroke = Stroke(1f)
                val dotR = 3.5.dp.toPx()
                val traceR = 5.5.dp.toPx()
                val labelGapX = 4.dp.toPx()
                val labelGapY = 6.dp.toPx()

                val paths = snap.curves.map { curve ->
                    val path = Path()
                    var pen = false
                    for (i in curve.xs.indices) {
                        val yv = curve.ys[i]
                        if (!yv.isFinite() || yv > yAxis.max + ySpan * 4 || yv < yAxis.min - ySpan * 4) {
                            pen = false
                            continue
                        }
                        val xPos = px(curve.xs[i])
                        val yPos = py(yv)
                        if (pen) path.lineTo(xPos, yPos) else path.moveTo(xPos, yPos)
                        pen = true
                    }
                    colors[curve.index % colors.size] to path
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
                    if (0.0 in xAxis.min..xAxis.max) drawLine(axisColor, Offset(px(0.0), top), Offset(px(0.0), top + h), 1.5f)
                    if (0.0 in yAxis.min..yAxis.max) drawLine(axisColor, Offset(left, py(0.0)), Offset(left + w, py(0.0)), 1.5f)

                    clipRect(left, top, left + w, top + h) {
                        for ((c, path) in paths) {
                            drawPath(path, c, style = lineStroke)
                        }
                        // Points of interest (roots, extrema, intercepts, intersections)
                        for (f in snap.features) {
                            if (f.y !in yAxis.min..yAxis.max) continue
                            val pt = Offset(px(f.x), py(f.y))
                            val fc = colors[f.curveIndex % colors.size]
                            drawCircle(bg, dotR + 1.5f, pt)
                            drawCircle(fc, dotR, pt)
                        }
                        // Active trace crosshair
                        trace?.let { tp ->
                            val tx = px(tp.x)
                            val ty = py(tp.y)
                            val tc = colors[tp.curveIndex % colors.size]
                            drawLine(axisColor.copy(alpha = 0.6f), Offset(tx, top), Offset(tx, top + h), 1f)
                            drawLine(axisColor.copy(alpha = 0.6f), Offset(left, ty), Offset(left + w, ty), 1f)
                            drawCircle(highlightFill, traceR + 1.5f, Offset(tx, ty))
                            drawCircle(tc, traceR, Offset(tx, ty))
                        }
                    }
                    drawRect(grid, Offset(left, top), Size(w, h), style = borderStroke)
                }
            },
    )
}
