package com.zpyin.tools.plugin.axiom.edit

import com.zpyin.tools.plugin.axiom.engine.Area
import com.zpyin.tools.plugin.axiom.engine.Cell

/** Marks a reference that a copy moved off the sheet; the sheet reports it as Ref ERROR. */
const val BAD_REF = "#REF"

/**
 * A copy of [row] with its A1 references moved by [dCol] columns and [dRow] rows, as when a formula is
 * copied to another cell. A `$` before the column letter or the row number keeps that part fixed. A
 * reference pushed outside [cols] × [rows] becomes [BAD_REF].
 */
fun shiftReferences(row: Row, dCol: Int, dRow: Int, cols: Int, rows: Int): Row {
    val out = Row()
    val items = row.items
    var i = 0
    while (i < items.size) {
        val n = items[i]
        if (n is Struct) {
            out.insert(out.items.size, Struct(n.kind, n.slots.map { shiftReferences(it, dCol, dRow, cols, rows) }))
            i++
            continue
        }
        val ref = readRef(items, i, cols)
        if (ref == null) {
            out.insert(out.items.size, n.copy())
            i++
            continue
        }
        val col = if (ref.fixedCol) ref.col else ref.col + dCol
        val r = if (ref.fixedRow) ref.row else ref.row + dRow
        if (col !in 0 until cols || r !in 1..rows) {
            out.insert(out.items.size, Sym(BAD_REF, "#REF!"))
        } else {
            val text = (if (ref.fixedCol) "$" else "") + ('A' + col) + (if (ref.fixedRow) "$" else "") + r
            for (ch in text) out.insert(out.items.size, Sym(ch.toString()))
        }
        i = ref.end
    }
    return out
}

private class Ref(val col: Int, val fixedCol: Boolean, val row: Int, val fixedRow: Boolean, val end: Int)

private fun Node.code() = (this as? Sym)?.code

/** An A1 / $A$1 reference starting at [start], not glued to a preceding letter or a following digit. */
private fun readRef(items: List<Node>, start: Int, cols: Int): Ref? {
    val before = items.getOrNull(start - 1)?.code()
    if (before != null && before.length == 1 && before[0].isLetter()) return null
    var i = start
    val fixedCol = items.getOrNull(i)?.code() == "$"
    if (fixedCol) i++
    val letter = items.getOrNull(i)?.code()?.singleOrNull() ?: return null
    if (letter - 'A' !in 0 until cols) return null
    i++
    val fixedRow = items.getOrNull(i)?.code() == "$"
    if (fixedRow) i++
    val digits = StringBuilder()
    while (true) {
        val d = items.getOrNull(i)?.code()?.singleOrNull()
        if (d == null || !d.isDigit()) break
        digits.append(d)
        i++
    }
    if (digits.isEmpty() || digits.length > 2 || digits[0] == '0') return null
    return Ref(letter - 'A', fixedCol, digits.toString().toInt(), fixedRow, i)
}

/**
 * Copy / paste / fill on a sheet held as encoded editor rows. A copied block is kept with its origin so
 * pasting can move relative references by the distance between origin and destination.
 */
object Grid {
    class Block(val origin: Cell, val width: Int, val height: Int, val cells: Map<Cell, String>, val moved: Boolean)

    /** [area] of [sheet] as a block; [cut] pastes without moving references (the formulas just move). */
    fun copy(sheet: Map<Cell, String>, area: Area, cut: Boolean = false) = Block(
        area.corner, area.width, area.height,
        area.cells().mapNotNull { c -> sheet[c]?.let { Cell(c.col - area.left, c.row - area.top) to it } }.toMap(),
        cut,
    )

    /** Writes [block] with its top-left corner at [at]; cells falling off the sheet are dropped. */
    fun paste(sheet: MutableMap<Cell, String>, block: Block, at: Cell) {
        for (dr in 0 until block.height) for (dc in 0 until block.width) {
            val to = Cell(at.col + dc, at.row + dr)
            if (to.col >= Cell.COLS || to.row >= Cell.ROWS) continue
            val enc = block.cells[Cell(dc, dr)]
            val from = Cell(block.origin.col + dc, block.origin.row + dr)
            put(sheet, to, if (enc == null || block.moved) enc.orEmpty() else moved(enc, from, to))
        }
    }

    fun clear(sheet: MutableMap<Cell, String>, area: Area) = area.cells().forEach { sheet.remove(it) }

    /**
     * Fill down: over a taller selection, its top row is copied into the rows below it. A single cell fills
     * down to the end of the filled block in the next column to the left (to the right in column A), or
     * one cell when that column is empty there. Returns the filled area.
     */
    fun fillDown(sheet: MutableMap<Cell, String>, area: Area): Area {
        val target = if (area.height > 1) area else {
            val c = area.corner
            val guide = if (c.col > 0) c.col - 1 else c.col + 1
            var last = c.row
            while (last + 1 < Cell.ROWS && sheet[Cell(guide, last + 1)].orEmpty().isNotEmpty()) last++
            Area(c, Cell(c.col, if (last == c.row) (c.row + 1).coerceAtMost(Cell.ROWS - 1) else last))
        }
        for (col in target.left..target.right) {
            val from = Cell(col, target.top)
            val enc = sheet[from].orEmpty()
            for (r in target.top + 1..target.bottom) put(sheet, Cell(col, r), if (enc.isEmpty()) "" else moved(enc, from, Cell(col, r)))
        }
        return target
    }

    /** Fill right: the left column of a wider selection, or one cell to the right of a single cell. */
    fun fillRight(sheet: MutableMap<Cell, String>, area: Area): Area {
        val target = if (area.width > 1) area else Area(area.corner, Cell((area.left + 1).coerceAtMost(Cell.COLS - 1), area.bottom))
        for (row in target.top..target.bottom) {
            val from = Cell(target.left, row)
            val enc = sheet[from].orEmpty()
            for (c in target.left + 1..target.right) put(sheet, Cell(c, row), if (enc.isEmpty()) "" else moved(enc, from, Cell(c, row)))
        }
        return target
    }

    private fun moved(enc: String, from: Cell, to: Cell): String =
        Editor.encode(shiftReferences(Editor.decode(enc), to.col - from.col, to.row - from.row, Cell.COLS, Cell.ROWS))

    private fun put(sheet: MutableMap<Cell, String>, c: Cell, enc: String) {
        if (enc.isEmpty()) sheet.remove(c) else sheet[c] = enc
    }
}
