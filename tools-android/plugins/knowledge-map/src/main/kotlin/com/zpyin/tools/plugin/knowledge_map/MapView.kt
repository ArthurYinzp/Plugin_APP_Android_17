package com.zpyin.tools.plugin.knowledge_map

import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot

/** What part of the map is on screen: screen px = [pan] + map px × [zoom]. */
internal class Camera {
    var zoom by mutableFloatStateOf(0f) // 0 until placed
    var pan by mutableStateOf(Offset.Zero)
    var selected by mutableStateOf<String?>(null)
    var viewport = Size.Zero
    /** The selected page changed while the map was away: centre it when the map is back. */
    var follow = false
    private var motion: Job? = null

    fun stop() { motion?.cancel(); motion = null }

    fun zoomBy(factor: Float, around: Offset) {
        val next = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        pan = around - (around - pan) * (next / zoom)
        zoom = next
    }

    /** Keeps some of the map ([bounds], map px) under the middle of the screen, so it cannot get lost. */
    fun clamp(bounds: Rect) {
        val c = Offset(viewport.width / 2, viewport.height / 2)
        pan = Offset(
            pan.x.coerceIn(c.x - bounds.right * zoom, c.x - bounds.left * zoom),
            pan.y.coerceIn(c.y - bounds.bottom * zoom, c.y - bounds.top * zoom),
        )
    }

    fun fitZoom(bounds: Rect): Float =
        (minOf(viewport.width / bounds.width, viewport.height / bounds.height) * 0.94f).coerceIn(MIN_ZOOM, 1f)

    fun panTo(point: Offset, zoom: Float) = Offset(viewport.width / 2, viewport.height / 2) - point * zoom

    fun glide(scope: CoroutineScope, point: Offset, toZoom: Float) {
        stop()
        val z0 = zoom
        val p0 = pan
        val p1 = panTo(point, toZoom)
        motion = scope.launch { animate(0f, 1f) { t, _ -> zoom = z0 + (toZoom - z0) * t; pan = p0 + (p1 - p0) * t } }
    }

    fun fling(scope: CoroutineScope, density: Density, velocity: Offset, bounds: Rect) { // the map cannot change size during a fling
        val speed = hypot(velocity.x, velocity.y)
        if (speed < 200f) return
        val direction = velocity / speed
        stop()
        motion = scope.launch {
            var before = 0f
            AnimationState(0f, speed).animateDecay(splineBasedDecay(density)) {
                val wanted = pan + direction * (value - before)
                before = value
                pan = wanted
                clamp(bounds)
                if (pan != wanted) cancelAnimation()
            }
        }
    }

    companion object {
        const val MIN_ZOOM = 0.12f
        const val MAX_ZOOM = 2.5f
    }
}

/** Colours of chapters: an accent strip on every node, readable on both backgrounds. */
private val CHAPTERS = listOf(0xFF6366F1, 0xFF0891B2, 0xFFDB2777, 0xFF7C3AED, 0xFF0D9488, 0xFF2563EB, 0xFFC026D3, 0xFF64748B).map(::Color)

private class NodeText(val title: TextLayoutResult, val number: TextLayoutResult, val big: TextLayoutResult)

/**
 * The map: drag a node to move it, drag the background to pan, pinch to zoom, tap to select, tap again to open.
 * Everything is drawn in one canvas that only reads state while drawing, so nothing runs while it is still.
 */
@Composable
internal fun MapView(app: AppState, course: Course, layout: MapLayout, camera: Camera, modifier: Modifier = Modifier, onOpen: (Topic) -> Unit) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer(0)
    val type = MaterialTheme.typography
    val d = density.density
    val lang = app.lang
    // Nodes have a fixed size, so very large system text is capped here; Contents and the card below follow it fully.
    val textDensity = Density(d, density.fontScale.coerceAtMost(1.2f))
    val texts = remember(course, lang, density, type) {
        val room = Constraints(maxWidth = ((MapLayout.NODE.width - 28) * d).toInt())
        course.topics.associate { t ->
            t.id to NodeText(
                measurer.measure(title(app.main(t.title)), type.bodyMedium.copy(fontWeight = FontWeight.Medium, lineHeight = 17.sp, fontSize = 13.sp), TextOverflow.Ellipsis, maxLines = 2, constraints = room, density = textDensity),
                measurer.measure(t.no, type.labelSmall.copy(fontWeight = FontWeight.Bold), density = textDensity),
                measurer.measure(t.no, type.headlineSmall.copy(fontWeight = FontWeight.Bold), density = textDensity),
            )
        }
    }
    val headings = remember(course, lang, density, type) {
        layout.headings.map { (c, at) -> Triple(measurer.measure(app.main(c.title!!), type.titleLarge, density = textDensity), at, CHAPTERS[course.chapters.indexOf(c) % CHAPTERS.size]) }
    }
    fun bounds() = layout.bounds(course, app.moved).let { Rect(it.topLeft * d, it.size * d) }
    fun place(t: Topic) = app.moved[t.key] ?: layout.nodes.getValue(t.id)
    val open by rememberUpdatedState(onOpen)
    val arrow = remember { Path() }

    Canvas(
        modifier.fillMaxSize().clipToBounds()
            .semantics { contentDescription = app.tr("Map of ${course.name.en}. The Contents tab lists the same pages.", "${course.name.zh}图谱，“目录”里有同样的页面") }
            .onSizeChanged { size ->
                if (size.width == 0 || size.height == 0) return@onSizeChanged
                val was = camera.viewport
                camera.viewport = size.toSize()
                val bounds = bounds()
                if (camera.zoom == 0f) {
                    val start = app.last?.let(app.atlas!!::topic)?.takeIf { it.course == course.code }
                    val fit = camera.fitZoom(bounds)
                    camera.zoom = fit.coerceAtLeast(0.72f)
                    val at = start?.let(::place)?.let { center(it, d) }
                    camera.pan = if (at != null) camera.panTo(at, camera.zoom) else if (fit >= 0.72f) camera.panTo(bounds.center, camera.zoom) else Offset(20f, 12f) * d
                    camera.selected = start?.id
                } else if (camera.follow) {
                    camera.selected?.let(course::topic)?.let { camera.panTo(center(place(it), d), camera.zoom) }?.let { camera.pan = it }
                } else {
                    camera.pan += Offset(size.width - was.width, size.height - was.height) / 2f // rotated: keep the middle in the middle
                }
                camera.follow = false
                camera.clamp(bounds)
            }
            .pointerInput(course, layout, d) {
                fun hit(at: Offset): Topic? {
                    val p = (at - camera.pan) / (camera.zoom * d)
                    val slack = ((48f / camera.zoom - MapLayout.NODE.height) / 2).coerceIn(0f, 11f) // at least 48 dp tall when it fits
                    return course.topics.lastOrNull { t ->
                        val o = place(t)
                        p.x in o.x..o.x + MapLayout.NODE.width && p.y in o.y - slack..o.y + MapLayout.NODE.height + slack
                    }
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    camera.stop()
                    val node = hit(down.position)
                    val tracker = VelocityTracker().apply { addPointerInputChange(down) }
                    var travelled = Offset.Zero
                    var moving = false
                    var pinched = false
                    var nodeMoved = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.filter { it.pressed }
                        if (fingers.isEmpty()) break
                        if (fingers.size > 1 || pinched) {
                            pinched = true
                            camera.zoomBy(event.calculateZoom(), event.calculateCentroid(useCurrent = false).let { if (it == Offset.Unspecified) fingers[0].position else it })
                            camera.pan += event.calculatePan()
                            camera.clamp(bounds())
                        } else {
                            val finger = fingers[0]
                            tracker.addPointerInputChange(finger)
                            var step = finger.positionChange()
                            if (!moving) {
                                travelled += step
                                if (travelled.getDistance() <= viewConfiguration.touchSlop) continue
                                moving = true
                                step = travelled
                            }
                            if (node != null) {
                                nodeMoved = true
                                app.moved[node.key] = place(node) + step / (camera.zoom * d)
                            } else {
                                camera.pan += step
                                camera.clamp(bounds())
                            }
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                    when {
                        nodeMoved -> app.save()
                        pinched -> Unit
                        moving -> tracker.calculateVelocity().let { camera.fling(scope, density, Offset(it.x, it.y), bounds()) }
                        node == null -> camera.selected = null
                        node.id == camera.selected -> open(node)
                        else -> camera.selected = node.id
                    }
                }
            },
    ) {
        val zoom = camera.zoom
        if (zoom == 0f) return@Canvas
        val chosen = camera.selected?.let(course::topic)
        val near = chosen?.let { c -> course.unlockedBy(c.id).mapTo(HashSet()) { it.id } + c.needs + c.id }
        val seen = Rect(-camera.pan / zoom, size / zoom) // the visible part, in map px
        val node = MapLayout.NODE * d
        val radius = CornerRadius(14f * d)
        withTransform({ translate(camera.pan.x, camera.pan.y); scale(zoom, zoom, Offset.Zero) }) {
            headings.forEach { (text, at, color) ->
                // Headings stay legible when zoomed out: they shrink more slowly than the map.
                val grow = (0.5f / zoom).coerceIn(1f, 2.2f)
                withTransform({ translate(at.x * d, (at.y + MapLayout.HEADING - 12) * d); scale(grow, grow, Offset.Zero) }) {
                    drawText(text, color, Offset(0f, -text.size.height.toFloat()))
                }
            }
            fun edges(strong: Boolean) = course.topics.forEach { t ->
                t.needs.forEach { id ->
                    val from = course.topic(id) ?: return@forEach
                    val active = chosen != null && (t.id == chosen.id || id == chosen.id)
                    if (active == strong) edge(
                        arrow, Rect(place(from) * d, node), Rect(place(t) * d, node), d,
                        when { active -> colors.primary; chosen != null -> colors.outline.copy(alpha = 0.25f); else -> colors.outline },
                        if (active) 2.4f else 1.4f,
                    )
                }
            }
            edges(false)
            edges(true)
            course.topics.forEach { t ->
                val at = place(t) * d
                if (!seen.overlaps(Rect(at, node))) return@forEach
                val alpha = if (near == null || t.id in near) 1f else 0.35f
                val text = texts.getValue(t.id)
                val accent = CHAPTERS[t.chapter % CHAPTERS.size]
                val mark = app.marks[t.key]
                val status = when (mark) { Mark.GAP -> GAP; Mark.KNOWN -> KNOWN; null -> null }
                drawRoundRect(colors.background, at, node, radius) // hides edges behind a dimmed node
                drawRoundRect(colors.surfaceContainerHigh, at, node, radius, alpha = alpha)
                if (status != null) drawRoundRect(status, at, node, radius, alpha = 0.14f * alpha)
                val picked = t.id == chosen?.id
                drawRoundRect(if (picked) colors.primary else status ?: colors.outline, at, node, radius, Stroke((if (picked) 2.6f else 1.2f) * d), alpha = alpha)
                drawLine(accent, at + Offset(9f, 14f) * d, at + Offset(9f, MapLayout.NODE.height - 14f) * d, 3.5f * d, StrokeCap.Round, alpha = alpha)
                if (zoom < 0.42f && t.no.isNotEmpty()) { // too small to read a title
                    drawText(text.big, colors.onSurface, at + Offset((node.width - text.big.size.width) / 2, (node.height - text.big.size.height) / 2), alpha)
                } else {
                    val number = if (t.no.isEmpty()) 0 else text.number.size.height
                    val top = (node.height - number - text.title.size.height) / 2
                    if (number > 0) {
                        drawText(text.number, accent, at + Offset(19f * d, top), alpha)
                        if ((t.level ?: 0) >= 2) star(at + Offset(19f * d + text.number.size.width + 11f * d, top + number / 2f), 5.5f * d, alpha, filled = t.level == 3)
                    }
                    drawText(text.title, colors.onSurface, at + Offset(19f * d, top + number), alpha)
                }
                if (mark == null && t.key in app.opened) drawCircle(colors.primary, 3.5f * d, at + Offset(MapLayout.NODE.width - 13f, 13f) * d, alpha)
            }
        }
    }
}

internal val STAR = Color(0xFFEA580C)
internal val GAP = Color(0xFFD97706)
internal val KNOWN = Color(0xFF16A34A)

internal fun center(at: Offset, density: Float) = Offset(at.x + MapLayout.NODE.width / 2, at.y + MapLayout.NODE.height / 2) * density

/** A curve with an arrowhead, leaving and entering on the sides that face each other. */
private fun DrawScope.edge(path: Path, from: Rect, to: Rect, d: Float, color: Color, width: Float) {
    val dx = to.center.x - from.center.x
    val dy = to.center.y - from.center.y
    val sideways = abs(dx) > from.width * 1.05f
    val s: Offset
    val e: Offset
    val out: Offset
    if (sideways) {
        val sign = if (dx > 0) 1f else -1f
        s = Offset(if (dx > 0) from.right else from.left, from.center.y)
        e = Offset(if (dx > 0) to.left else to.right, to.center.y)
        out = Offset(sign * maxOf(28f * d, abs(e.x - s.x) * 0.45f), 0f)
    } else {
        val sign = if (dy > 0) 1f else -1f
        s = Offset(from.center.x, if (dy > 0) from.bottom else from.top)
        e = Offset(to.center.x, if (dy > 0) to.top else to.bottom)
        out = Offset(0f, sign * maxOf(8f * d, abs(e.y - s.y) * 0.45f))
    }
    path.rewind()
    path.moveTo(s.x, s.y)
    path.cubicTo(s.x + out.x, s.y + out.y, e.x - out.x, e.y - out.y, e.x, e.y)
    val along = out / out.getDistance() * (6f * d)
    val across = Offset(-along.y, along.x) * 0.6f
    path.moveTo(e.x - along.x + across.x, e.y - along.y + across.y)
    path.lineTo(e.x, e.y)
    path.lineTo(e.x - along.x - across.x, e.y - along.y - across.y)
    drawPath(path, color, style = Stroke(width * d, cap = StrokeCap.Round))
}

/** Marks pages that past papers or sample questions examine. */
private fun DrawScope.star(at: Offset, r: Float, alpha: Float, filled: Boolean) {
    val path = Path()
    for (i in 0 until 10) {
        val a = Math.PI * (i / 5.0 - 0.5)
        val q = if (i % 2 == 0) r else r * 0.45f
        val x = at.x + (q * kotlin.math.cos(a)).toFloat()
        val y = at.y + (q * kotlin.math.sin(a)).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, STAR, alpha, if (filled) Fill else Stroke(r * 0.22f))
}
