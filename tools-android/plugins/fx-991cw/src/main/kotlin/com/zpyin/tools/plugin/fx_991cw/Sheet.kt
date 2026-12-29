package com.zpyin.tools.plugin.fx_991cw

import java.math.MathContext
import java.math.RoundingMode

/** 45 rows and 5 columns of constants and formulas. */
class Sheet {
    /** [formula] is null for constants. */
    class Cell(val formula: Row?, var value: Real?, var error: Err? = null)
    val cells = HashMap<Int, Cell>()
    var auto = true
    /** Show Cell: the formula itself or its value. */
    var formula = true

    fun clear() = cells.clear()
    operator fun get(r: Int, c: Int) = cells[r * COLS + c]
    fun bytes() = cells.values.sumOf { if (it.formula == null) 14 else it.formula.size + 15 }

    /** Replaces cell names such as A1 and ranges such as Sum(A1:A3) by single tokens; [places] maps back to the typed row. */
    fun compile(r: Row, places: MutableList<Int>): Row {
        val out = Row()
        var i = if ((r.nodes.firstOrNull() as? Tok)?.id == "=") 1 else 0
        fun id(k: Int) = (r.nodes.getOrNull(k) as? Tok)?.id
        fun ref(k0: Int): Pair<Int, Int>? {
            var k = k0
            if (id(k) == "$") k++
            val c = id(k)?.let { "ABCDE".indexOf(it) } ?: return null
            if (c < 0) return null
            k++
            if (id(k) == "$") k++
            var n = 0; var d = 0
            while (d < 2 && id(k)?.let(Lex::isDigit) == true) { n = n * 10 + id(k)!!.toInt(); k++; d++ }
            if (d == 0) return null
            if (n !in 1..ROWS) throw CalcError(Err.SYNTAX, r, k)
            return (n - 1) * COLS + c to k
        }
        while (i < r.size) {
            val f = id(i)
            if (f in RANGES) {
                val a = ref(i + 1) ?: throw CalcError(Err.SYNTAX, r, i + 1)
                if (id(a.second) != ":") throw CalcError(Err.SYNTAX, r, a.second)
                val b = ref(a.second + 1) ?: throw CalcError(Err.SYNTAX, r, a.second + 1)
                out.nodes += Tok("s:$f${a.first}:${b.first}"); places += i
                i = b.second
                if (id(i) == ")") i++ else if (i < r.size) throw CalcError(Err.SYNTAX, r, i)
                continue
            }
            if (f == "?") throw CalcError(Err.SYNTAX, r, i)
            val a = ref(i)
            if (a != null) { out.nodes += Tok("s:#${a.first}"); places += i; i = a.second } else { out.nodes += r.nodes[i]; places += i; i++ }
        }
        places += r.size
        return out
    }

    /** The value of an input; [busy] holds the cells being worked out, to find circles. */
    fun evaluate(m: Machine, r: Row, busy: MutableSet<Int> = HashSet()): Real {
        val places = ArrayList<Int>()
        val c = compile(r, places)
        fun number(k: Int): Real {
            val x = cells[k] ?: return Real.ZERO
            x.error?.let { throw CalcError(if (it == Err.CIRCULAR) it else Err.MATH) }
            if (x.value == null) work(m, k, x, busy)
            return x.value ?: throw CalcError(x.error ?: Err.MATH)
        }
        val env = m.env(false, { id ->
            if (id.startsWith("s:#")) NumV(Num(number(id.substring(3).toInt()))) else if (id.startsWith("s:")) {
                val f = id.substring(2, id.indexOf('(') + 1); val (a, b) = id.substring(id.indexOf('(') + 1).split(':').map { it.toInt() }
                val rs = minOf(a / COLS, b / COLS)..maxOf(a / COLS, b / COLS); val cs = minOf(a % COLS, b % COLS)..maxOf(a % COLS, b % COLS)
                val v = rs.flatMap { y -> cs.map { y * COLS + it } }.filter { it in cells || it in busy }.map { if (it in busy) throw CalcError(Err.CIRCULAR); number(it) }
                if (v.isEmpty() && f != "Sum(") throw CalcError(Err.MATH)
                NumV(Num(when (f) {
                    "Min(" -> v.minWith { x, y -> x.v.compareTo(y.v) }; "Max(" -> v.maxWith { x, y -> x.v.compareTo(y.v) }
                    "Sum(" -> v.fold(Real.ZERO, Real::plus); else -> v.fold(Real.ZERO, Real::plus) / Real.of(v.size.toLong())
                }))
            } else null
        })
        try { return m.evaluate(c, env).real() } catch (x: CalcError) {
            if (x.row === c) { x.row = r; x.index = places[x.index.coerceIn(0, places.size - 1)] }
            throw x
        }
    }

    private fun work(m: Machine, k: Int, x: Cell, busy: MutableSet<Int>) {
        if (!busy.add(k)) throw CalcError(Err.CIRCULAR)
        try { x.value = round(evaluate(m, x.formula!!, busy)) } catch (e: CalcError) { x.error = e.kind; if (e.kind == Err.CIRCULAR) throw e } finally { busy.remove(k) }
    }

    fun recalculate(m: Machine) {
        for (x in cells.values) if (x.formula != null) { x.value = null; x.error = null }
        for ((k, x) in cells) if (x.formula != null && x.value == null && x.error == null) try { work(m, k, x, HashSet()) } catch (_: CalcError) { }
    }

    fun round(v: Real) = if (v.v.precision() > 10) Real.approx(v.v.round(MathContext(10, RoundingMode.HALF_UP))).let { if (v.ex != null) Real.exact(it.v) else it } else v

    companion object {
        const val ROWS = 45; const val COLS = 5
        val RANGES = setOf("Min(", "Max(", "Mean(", "Sum(")

        /** [f] as it reads after moving by [dr] rows and [dc] columns; names with $ stay. */
        fun shift(f: Row, dr: Int, dc: Int): Row {
            val out = Row(); var i = 0
            fun id(k: Int) = (f.nodes.getOrNull(k) as? Tok)?.id
            while (i < f.size) {
                var k = i
                val fixC = id(k) == "$"; if (fixC) k++
                val c = id(k)?.let { "ABCDE".indexOf(it) } ?: -1
                var j = k + 1
                val fixR = id(j) == "$"; if (fixR) j++
                var n = 0; var d = 0
                while (d < 2 && id(j)?.let(Lex::isDigit) == true) { n = n * 10 + id(j)!!.toInt(); j++; d++ }
                if (c < 0 || d == 0) { out.nodes += f.nodes[i]; i++; continue }
                val nc = if (fixC) c else c + dc; val nr = if (fixR) n else n + dr
                if (fixC) out.nodes += Tok("$")
                out.nodes += Tok(if (nc in 0 until COLS) "ABCDE"[nc].toString() else "?")
                if (fixR) out.nodes += Tok("$")
                if (nr in 1..ROWS) nr.toString().forEach { out.nodes += Tok(it.toString()) } else out.nodes += Tok("?")
                i = j
            }
            return out
        }
    }
}

class SheetScreen(m: Machine) : Screen(m) {
    private val s get() = m.memory.sheet
    private var r = 0; private var c = 0
    private var topRow = 0; private var leftCol = 0
    private var field: Draw.Field? = null
    /** Choosing a cell for the formula, with where the cursor was. */
    private var grab: Pair<Int, Int>? = null
    private var paste: Triple<Int, Int, Boolean>? = null

    override val status get() = if (field != null && grab != null) null else plain()
    override val value: Num? get() = s[r, c]?.value?.let { Num(it) }
    override fun edit(f: (Editor) -> Unit): Boolean { f((field ?: Draw.Field(Editor(false, limit = 49)).also { field = it }).editor); return true }

    private fun move(k: Key): Boolean {
        when (k) {
            Key.UP -> r = (r + 44) % 45; Key.DOWN -> r = (r + 1) % 45
            Key.LEFT -> if (c > 0) c-- ; Key.RIGHT -> if (c < 4) c++
            Key.PAGE_UP -> r = maxOf(0, r - 4); Key.PAGE_DOWN -> r = minOf(44, r + 4)
            else -> return false
        }
        return true
    }

    private fun catalog() = Menus.catalog(m, listOf(Item("Spreadsheet", true) {
        fun t(label: String, id: String) = Item(label) { m.type(id) }
        m.push(MenuScreen(m, listOf(
            t("Min", "Min("), t("Max", "Max("), t("Mean", "Mean("), t("Sum", "Sum("),
            Item("Grab") { m.closeMenus(); if (field == null) edit {}; grab = r to c }, t("$", "$"), t(":", ":"), t("=", "="),
        )))
    }))

    override fun key(k: Key, shift: Boolean) {
        val g = grab
        if (g != null) {
            if (move(k)) return
            if (k == Key.OK || k == Key.EXE) { val name = "ABCDE"[c].toString() + (r + 1); edit { e -> e.type(*name.map { it.toString() }.toTypedArray()) } }
            if (k == Key.OK || k == Key.EXE || k == Key.BACK || k == Key.AC) { grab = null; r = g.first; c = g.second }
            return
        }
        val p = paste
        if (p != null) {
            if (move(k)) return
            if (k == Key.OK || k == Key.EXE) paste(p) else if (k == Key.BACK || k == Key.AC) paste = null
            return
        }
        when (k) {
            Key.VARIABLE, Key.CATALOG, Key.SETTINGS, Key.FUNCTION -> { m.common(k, ::catalog); return }
            else -> {}
        }
        val e = field?.editor
        if (e != null) {
            when (k) {
                Key.EXE, Key.OK -> commit(e)
                Key.BACK -> field = null
                Key.AC -> if (e.empty) field = null else e.set(Row())
                Key.TOOLS, Key.FORMAT -> {}
                else -> Typing.key(e, k, shift)
            }
            return
        }
        if (move(k)) return
        when (k) {
            Key.OK -> editCell()
            Key.EXE -> r = (r + 1) % 45
            Key.DEL -> if (!shift) { s.cells.remove(r * 5 + c); if (s.auto) s.recalculate(m) }
            Key.TOOLS -> tools()
            Key.BACK, Key.AC, Key.FORMAT -> {}
            else -> Typing.typed(k, shift)?.let { edit(it) }
        }
    }

    private fun editCell() {
        val x = s[r, c]
        field = Draw.Field(Editor(false, x?.let { it.formula?.copy() ?: Row(m.flat.one(it.value!!, Shown.DECIMAL).nodes.flatMapTo(mutableListOf()) { n -> plain(n) }) } ?: Row(), 49)).also { it.editor.home() }
    }
    /** A power of ten of a shown number as something that can be typed. */
    private fun plain(n: Node): List<Node> = (n as Tok).id.let { id -> if (id.startsWith("e:")) listOf("×", "1", "0", "^(").map { Tok(it) } + id.substring(2).map { Tok(it.toString()) } + Tok(")") else listOf(n) }

    private fun put(k: Int, input: Row, formula: Boolean) {
        val size = if (formula) input.size + 15 else 14
        if (s.bytes() - (s.cells[k]?.let { if (it.formula == null) 14 else it.formula.size + 15 } ?: 0) + size > 1700) throw CalcError(Err.MEMORY)
        if (!formula) { s.cells[k] = Sheet.Cell(null, s.round(s.evaluate(m, input))); return }
        val old = s.cells[k]
        val x = Sheet.Cell(input, null); s.cells[k] = x
        try {
            // A formula may hold a mathematical error, but not one of syntax or a circle.
            try { x.value = s.round(s.evaluate(m, input, hashSetOf(k))) } catch (e: CalcError) { if (e.kind != Err.MATH) throw e; x.error = e.kind }
        } catch (e: CalcError) { if (old == null) s.cells.remove(k) else s.cells[k] = old; throw e }
    }

    private fun commit(e: Editor) {
        if (e.empty) { field = null; return }
        val row = e.root
        try { put(r * 5 + c, row.copy(), (row.nodes[0] as? Tok)?.id == "=") } catch (x: CalcError) {
            m.error(x.kind) { if (x.row != null) e.moveTo(e.root, x.index) }; return
        } catch (_: Stopped) { return }
        if (s.auto) s.recalculate(m)
        field = null
        r = (r + 1) % 45
    }

    private fun paste(p: Triple<Int, Int, Boolean>) {
        val x = s[p.first, p.second]
        val to = r * 5 + c
        if (x == null) s.cells.remove(to) else {
            val f = x.formula?.let { if (p.third) it.copy() else Sheet.shift(it, r - p.first, c - p.second) }
            if (p.third) s.cells.remove(p.first * 5 + p.second)
            s.cells[to] = Sheet.Cell(f, if (f == null) x.value else null)
        }
        if (p.third) paste = null
        for ((k, y) in s.cells) if (y.formula != null && y.value == null && y.error == null && k == to) s.recalculate(m)
        if (s.auto) s.recalculate(m)
    }

    private fun tools() = m.push(MenuScreen(m, listOf(
        Item("Fill Formula") { fill(true) }, Item("Fill Value") { fill(false) },
        Item("Edit Cell") { m.closeMenus(); editCell() },
        Item("Available Memory") { m.closeMenus(); m.push(MessageScreen(m, listOf("Available", "Memory", "", "${1700 - s.bytes()} Bytes"), plain())) },
        Item("Cut & Paste") { m.closeMenus(); paste = Triple(r, c, true) }, Item("Copy & Paste") { m.closeMenus(); paste = Triple(r, c, false) },
        Item("Delete All") { m.closeMenus(); s.clear(); r = 0; c = 0 },
        Item("Recalculate") { m.closeMenus(); s.recalculate(m) },
        Item("Auto Calc", true) { Menus.onOff(m, { s.auto }) { s.auto = it } },
        Item("Show Cell", true) { show() },
    )))

    private fun show() {
        fun items(): List<Item> = listOf(true to "Formula", false to "Value").map { (v, t) -> Item(t, mark = if (s.formula == v) '◉' else '○') { s.formula = v; m.replace(MenuScreen(m, items(), if (v) 0 else 1)) } }
        m.push(MenuScreen(m, items(), if (s.formula) 0 else 1))
    }

    private fun fill(formula: Boolean) {
        m.closeMenus()
        var input = Row()
        val here = "ABCDE"[c].toString() + (r + 1)
        var range = Row.of(*"$here:$here".map { it.toString() }.toTypedArray())
        fun corner(from: Int): Pair<Int, Int>? {
            val t = range.nodes.joinToString("").split(':'); val x = t.getOrNull(from) ?: return null
            val col = "ABCDE".indexOf(x.firstOrNull() ?: return null); val n = x.drop(1).toIntOrNull() ?: return null
            return if (col < 0 || n !in 1..45 || t.size != 2) null else n - 1 to col
        }
        m.push(ParamScreen(m, listOf(if (formula) "Fill Formula" else "Fill Value"), listOf(
            Param(if (formula) "Form  =" else "Value :", { input }, set = { input = it.copy(); s.compile(it, ArrayList()).let { x -> Parser(x).parse() } }),
            Param("Range :", { range }, set = { range = it.copy() }),
        ), "Confirm") {
            val a = corner(0); val b = corner(1)
            if (a == null || b == null || b.first < a.first || b.second < a.second) { m.error(Err.RANGE); return@ParamScreen }
            if (input.size == 0) { m.error(Err.SYNTAX); return@ParamScreen }
            try {
                for (y in a.first..b.first) for (x in a.second..b.second) {
                    val moved = Sheet.shift(input, y - a.first, x - a.second)
                    if (formula) moved.nodes.add(0, Tok("="))
                    put(y * 5 + x, moved, formula)
                }
            } catch (e: CalcError) { m.error(e.kind); return@ParamScreen }
            if (s.auto) s.recalculate(m)
            m.pop()
        })
    }

    override fun draw(l: Lcd) {
        if (r < topRow) topRow = r
        if (r > topRow + 3) topRow = r - 3
        if (c < leftCol) leftCol = c
        if (c > leftCol + 3) leftCol = c - 3
        for (k in 0..4) {
            val x = 20 + 42 * k; val col = leftCol + k
            if (col < 5) {
                l.rect(x, 0, 41, 9, if (col == c) Lcd.BLACK else Lcd.DARK)
                l.text("ABCDE"[col].toString(), x + 19, 1, Glyphs.SMALL, Lcd.WHITE)
            }
        }
        for (k in 0..3) l.rect(61 + 42 * k, 0, 1, 9, Lcd.LIGHT)
        for (i in 0..3) {
            val row = topRow + i
            if (row >= 45) break
            val y = 9 + 10 * i
            l.rect(0, y, 20, 9, if (row == r) Lcd.BLACK else Lcd.DARK)
            val t = "${row + 1}"
            l.text(t, 19 - 6 * t.length, y + 1, Glyphs.SMALL, Lcd.WHITE)
            for (k in 0..4) {
                val col = leftCol + k
                if (col >= 5) break
                val x = 20 + 42 * k
                s[row, col]?.let { v ->
                    val w = if (v.error != null || v.value == null) Row.of("E", "R", "R", "O", "R") else m.flat.cell(v.value!!.v, 6)
                    val b = Layout(true).tiny(w); b.draw(Pen(l, null, false), x + 39 - b.w, y + 1)
                }
                l.rect(x + 41, y, 1, 9, Lcd.DARK)
                if (row == r && col == c) l.invert(x, y, 41, 9)
            }
            l.rect(0, y + 9, 20, 1, Lcd.LIGHT); l.rect(20, y + 9, 172, 1, Lcd.DARK)
        }
        l.rect(0, 8, 19, 1, Lcd.DARK); l.rect(19, 0, 1, 9, Lcd.DARK)
        l.rect(0, 48, Lcd.W, 15, Lcd.WHITE)
        val f = field
        when {
            grab != null -> l.text("Set:[OK]", 1, 49)
            f != null -> f.draw(l, 1, 49, m.blink)
            paste != null -> l.text("Paste:[OK]", 1, 49)
            else -> s[r, c]?.let { x ->
                val row = if (x.formula != null && s.formula) x.formula else x.value?.let { m.flat.one(it) } ?: Row.of("E", "R", "R", "O", "R")
                val b = Layout(true).row(row)
                if (b.w < Lcd.W) b.draw(Pen(l, null, false), Lcd.W + 1 - b.w, 49) else { Draw.line(l, b, 1, 49, 0, 0, 179); l.picture(Art.MORE_SOLID, 180, 51) }
            }
        }
    }
}
