package com.zpyin.tools.plugin.knowledge_map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt

/** Default places of a course's nodes, in dp: each chapter is a block of columns, and blocks wrap into rows. */
internal class MapLayout(course: Course) {
    val nodes: Map<String, Offset>
    /** Top-left corner of each chapter's heading; chapters without a title have none. */
    val headings: List<Pair<Chapter, Offset>>
    val bounds: Rect

    init {
        val columns = course.chapters.map { ceil(it.topics.size / ROWS.toFloat()).toInt().coerceAtLeast(1) }
        val widths = columns.map { it * NODE.width + (it - 1) * COLUMN_GAP }
        val heights = course.chapters.map { HEADING + minOf(it.topics.size, ROWS) * (NODE.height + ROW_GAP) }
        // Roughly as wide as it is tall, so the whole map is readable both upright and sideways.
        val area = widths.indices.sumOf { ((widths[it] + BLOCK_GAP) * (heights[it] + BLOCK_GAP)).toDouble() }
        val limit = max(widths.maxOrNull() ?: 0f, sqrt(area).toFloat() * 1.15f)
        val places = LinkedHashMap<String, Offset>()
        val titles = ArrayList<Pair<Chapter, Offset>>()
        var x = 0f
        var y = 0f
        var tallest = 0f
        course.chapters.forEachIndexed { c, chapter ->
            if (x > 0f && x + widths[c] > limit) { x = 0f; y += tallest + BLOCK_GAP; tallest = 0f }
            if (chapter.title != null) titles += chapter to Offset(x, y)
            chapter.topics.forEachIndexed { i, topic ->
                places[topic.id] = Offset(x + i / ROWS * (NODE.width + COLUMN_GAP), y + HEADING + i % ROWS * (NODE.height + ROW_GAP))
            }
            x += widths[c] + BLOCK_GAP
            tallest = max(tallest, heights[c])
        }
        nodes = places
        headings = titles
        bounds = places.values.fold(Rect(0f, 0f, 1f, 1f)) { r, p ->
            Rect(0f, 0f, max(r.right, p.x + NODE.width), max(r.bottom, p.y + NODE.height))
        }
    }

    /** [bounds] with the nodes the user dragged past the edge, so they can still be reached. */
    fun bounds(course: Course, moved: Map<String, Offset>): Rect = course.topics.fold(bounds) { r, t ->
        val p = moved[t.key] ?: return@fold r
        Rect(minOf(r.left, p.x), minOf(r.top, p.y), max(r.right, p.x + NODE.width), max(r.bottom, p.y + NODE.height))
    }

    companion object {
        val NODE = Size(208f, 68f)
        const val HEADING = 44f
        private const val ROWS = 8
        private const val ROW_GAP = 24f
        private const val COLUMN_GAP = 48f
        private const val BLOCK_GAP = 88f
    }
}
