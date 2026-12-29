package com.zpyin.tools.plugin.axiom.engine

/** A spreadsheet cell, column 0–4 (A–E), row 0–44 (1–45). */
data class Cell(val col: Int, val row: Int) {
    val name get() = "${'A' + col}${row + 1}"

    companion object {
        const val COLS = 5
        const val ROWS = 45

        fun parse(col: Char, row: String): Cell? {
            val c = col - 'A'
            val r = row.toIntOrNull()?.minus(1) ?: return null
            return if (c in 0 until COLS && r in 0 until ROWS) Cell(c, r) else null
        }
    }
}

/** A rectangle of cells between two corners, in any order. */
data class Area(val a: Cell, val b: Cell = a) {
    val left get() = minOf(a.col, b.col)
    val right get() = maxOf(a.col, b.col)
    val top get() = minOf(a.row, b.row)
    val bottom get() = maxOf(a.row, b.row)
    val width get() = right - left + 1
    val height get() = bottom - top + 1
    val corner get() = Cell(left, top)
    val name get() = if (a == b) a.name else "${corner.name}:${Cell(right, bottom).name}"

    operator fun contains(c: Cell) = c.col in left..right && c.row in top..bottom
    fun cells(): List<Cell> = (top..bottom).flatMap { r -> (left..right).map { c -> Cell(c, r) } }
}

/** A cell's value, or the error that stopped it. */
data class CellValue(val num: Num?, val error: String?)

/**
 * Spreadsheet-lite. Cells hold calculator expressions; A1-style references and Sum / Mean / Min / Max over
 * ranges (A1:B3) are replaced by their values before parsing. Empty cells count as 0 in references and are
 * skipped by the aggregates. `$` (absolute references) only matters when copying, so it is ignored here.
 * Cycles are reported on every cell that takes part in them.
 */
class SheetEngine(private val env: Env) {
    private val ev = Evaluator(env)

    fun evaluate(cells: Map<Cell, String>): Map<Cell, CellValue> {
        val out = HashMap<Cell, CellValue>()
        val visiting = LinkedHashSet<Cell>()

        fun value(c: Cell): CellValue {
            out[c]?.let { return it }
            val text = cells[c]?.takeIf { it.isNotBlank() } ?: return CellValue(null, null).also { out[c] = it }
            if (c in visiting) {
                // Mark the whole loop.
                val loop = visiting.toList().dropWhile { it != c }
                loop.forEach { out[it] = CellValue(null, CYCLE) }
                return CellValue(null, CYCLE)
            }
            visiting += c
            val result = try {
                val expr = substitute(text) { ref ->
                    val v = value(ref)
                    if (v.error != null) throw CellError(if (v.error == CYCLE) CYCLE else "Ref ERROR")
                    v.num
                }
                CellValue(ev.eval(Parser(expr).parse()), null)
            } catch (e: java.util.concurrent.CancellationException) {
                throw e
            } catch (e: CellError) {
                CellValue(null, e.message)
            } catch (_: SyntaxError) {
                CellValue(null, "Syntax ERROR")
            } catch (e: MathError) {
                CellValue(null, e.message ?: "Math ERROR")
            } catch (_: RuntimeException) {
                CellValue(null, "Math ERROR")
            }
            visiting -= c
            // A cycle found deeper down has already marked this cell.
            return out.getOrPut(c) { result }
        }

        for (c in cells.keys) value(c)
        return out
    }

    private class CellError(message: String) : RuntimeException(message)

    /** [text] with references and aggregates replaced by parenthesised literals. */
    fun substitute(source: String, lookup: (Cell) -> Num?): String {
        if ("#REF" in source) throw CellError("Ref ERROR")
        val text = source.replace("$", "")
        return REFERENCE.replace(aggregates(text, lookup)) { m ->
            val c = Cell.parse(m.groupValues[1][0], m.groupValues[2]) ?: throw CellError("Ref ERROR")
            literal(lookup(c) ?: ZERO)
        }
    }

    /** [text] with every Sum / Mean / Min / Max(…) replaced by its value. Arguments: ranges, cells, expressions. */
    private fun aggregates(text: String, lookup: (Cell) -> Num?): String {
        val m = AGGREGATE.find(text) ?: return text
        val args = ArrayList<String>()
        var depth = 0
        var from = m.range.last + 1
        var i = from
        while (i < text.length) {
            val c = text[i]
            if (c == ')' && depth == 0) break
            if (c == '(') depth++ else if (c == ')') depth--
            if (c == ',' && depth == 0) { args += text.substring(from, i); from = i + 1 }
            i++
        }
        args += text.substring(from, i)
        val values = args.flatMap { raw ->
            val a = raw.trim()
            val range = RANGE.matchEntire(a)
            val cell = REFERENCE.matchEntire(a)
            when {
                range != null -> {
                    val p = Cell.parse(range.groupValues[1][0], range.groupValues[2]) ?: throw CellError("Ref ERROR")
                    val q = Cell.parse(range.groupValues[3][0], range.groupValues[4]) ?: throw CellError("Ref ERROR")
                    Area(p, q).cells().mapNotNull(lookup)
                }
                cell != null -> listOfNotNull(lookup(Cell.parse(cell.groupValues[1][0], cell.groupValues[2]) ?: throw CellError("Ref ERROR")))
                else -> listOf(ev.eval(Parser(substitute(a, lookup)).parse()))
            }
        }
        val value = literal(aggregate(m.groupValues[1], values))
        return text.substring(0, m.range.first) + value + aggregates(text.substring((i + 1).coerceAtMost(text.length)), lookup)
    }

    private fun aggregate(fn: String, values: List<Num>): Num {
        val ops = Ops(env.complex)
        return when (fn) {
            "Sum" -> values.fold(ZERO as Num) { s, v -> ops.add(s, v) }
            "Mean" -> if (values.isEmpty()) throw MathError() else ops.div(values.fold(ZERO as Num) { s, v -> ops.add(s, v) }, Q(values.size.toLong()))
            "Min" -> values.minByOrNull { it.toDouble() } ?: throw MathError()
            else -> values.maxByOrNull { it.toDouble() } ?: throw MathError()
        }
    }

    companion object {
        const val CYCLE = "Circular ERROR"
        private val AGGREGATE = Regex("(Sum|Mean|Min|Max)\\(")
        private val RANGE = Regex("([A-E])([1-9][0-9]*):([A-E])([1-9][0-9]*)")
        private val REFERENCE = Regex("(?<![A-Za-z])([A-E])([1-9][0-9]*)") // A46 and beyond: Ref ERROR, not A × 46

        /** A literal the parser reads back as the same value. */
        fun literal(n: Num): String = when (n) {
            is Q -> if (n.v.isInteger) "(${n.v.num})" else "(${n.v.num}÷${n.v.den})"
            is Surd -> "(${literal(Q(n.a))}+${literal(Q(n.b))}×sqrt(${n.r}))"
            is PiQ -> "(${literal(Q(n.c))}×π)"
            is Real -> "(" + n.v.toString().replace("E", "ᴇ") + ")"
            is Cplx -> "(" + literal(Real(n.re)) + "+" + literal(Real(n.im)) + "×i)"
            is Pair2 -> throw MathError()
        }

        /** The cells [text] refers to, directly or through a range. */
        fun references(source: String): Set<Cell> {
            val text = source.replace("$", "")
            val out = HashSet<Cell>()
            RANGE.findAll(text).forEach { m ->
                val a = Cell.parse(m.groupValues[1][0], m.groupValues[2]) ?: return@forEach
                val b = Cell.parse(m.groupValues[3][0], m.groupValues[4]) ?: return@forEach
                for (c in minOf(a.col, b.col)..maxOf(a.col, b.col)) for (r in minOf(a.row, b.row)..maxOf(a.row, b.row)) out += Cell(c, r)
            }
            REFERENCE.findAll(RANGE.replace(text, "")).forEach { m -> Cell.parse(m.groupValues[1][0], m.groupValues[2])?.let(out::add) }
            return out
        }
    }
}

/** One row of the function table; a null value is an error at that x. */
class TableRow(val x: Double, val f: Double?, val g: Double?)

object FunctionTable {
    const val MAX_ROWS = 45

    fun rows(start: Double, end: Double, step: Double): List<Double> {
        if (step == 0.0 || !step.isFinite() || !start.isFinite() || !end.isFinite()) throw MathError()
        val span = (end - start) / step
        if (!span.isFinite() || span < -1e-9) throw MathError()
        val count = kotlin.math.floor(span + 1e-9) + 1.0
        if (!count.isFinite() || count < 1.0 || count > MAX_ROWS) throw MathError("Max $MAX_ROWS rows")
        return List(count.toInt()) { i -> (start + i * step).let { if (kotlin.math.abs(it) < kotlin.math.abs(step) * 1e-12) 0.0 else it } }
    }

    fun table(ev: Evaluator, f: Ast, g: Ast?, start: Double, end: Double, step: Double): List<TableRow> =
        rows(start, end, step).map { x -> TableRow(x, at(ev, f, x), g?.let { at(ev, it, x) }) }

    fun at(ev: Evaluator, f: Ast, x: Double): Double? = try {
        ev.evalDouble(f, x).takeIf { it.isFinite() }
    } catch (e: java.util.concurrent.CancellationException) {
        throw e
    } catch (_: RuntimeException) {
        null
    }
}
