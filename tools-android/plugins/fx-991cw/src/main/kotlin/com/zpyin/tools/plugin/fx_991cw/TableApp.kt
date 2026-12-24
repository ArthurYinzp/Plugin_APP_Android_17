package com.zpyin.tools.plugin.fx_991cw

/** The number table of f(x) and g(x). */
class TableScreen(m: Machine) : GridScreen(m) {
    private val t get() = m.memory.table
    private val names get() = listOf(listOf("f(", "g("), listOf("f("), listOf("g("))[m.memory.tableType]
    private val limit get() = if (names.size == 2) 30 else 45
    override val rows get() = minOf(limit, t.size + 1)
    override val cols get() = 1 + names.size
    override fun cell(r: Int, c: Int): Real? = t.getOrNull(r)?.let { if (c == 0) it[0] else it[if (names[c - 1] == "f(") 1 else 2] }
    override fun canEdit() = c == 0
    private fun f(n: String, x: Real): Real? {
        if (m.defined[n] == null) return null
        return try { m.env().function(n, Num(x)).real() } catch (_: CalcError) { null }
    }
    private fun fill(x: Real): Array<Real?> = arrayOf(x, f("f(", x), f("g(", x))
    override fun put(v: Real) { m.vars[Ch.X] = Num(v); if (r == t.size) t += fill(v) else t[r] = fill(v) }
    override fun key(k: Key, shift: Boolean) {
        // + and − continue the column with the step of the table.
        if (field == null && c == 0 && r > 0 && !shift && (k == Key.PLUS || k == Key.MINUS || k == Key.EXE)) {
            val s = m.memory.range[2]; val x = t[r - 1][0]!!
            put(if (k == Key.MINUS) x - s else x + s); next(); return
        }
        super.key(k, shift)
    }
    override fun enter(k: Key) { if (c == 0 && r < t.size) next() }
    override fun back() {}
    override fun clear() {}
    override fun delete() { if (r < t.size) t.removeAt(r) }
    override fun shown() { r = r.coerceIn(0, rows - 1); c = c.coerceIn(0, cols - 1) }
    override fun ioChanged() { r = 0; c = 0; first = 0 }
    private fun recalculate() { for (i in t.indices) t[i] = fill(t[i][0]!!) }
    private fun define(n: String) { m.closeMenus(); Menus.define(m, n) { recalculate() } }

    override fun tools() = m.push(MenuScreen(m, listOf(
        Item("Table Range") { m.closeMenus(); range() },
        Item("Define f(${Ch.X})/g(${Ch.X})", true) { m.push(MenuScreen(m, listOf(Item("Define f(${Ch.X})") { define("f(") }, Item("Define g(${Ch.X})") { define("g(") }))) },
        Item("Table Type", true) { type() },
        Item("Edit", true) {
            m.push(MenuScreen(m, listOf(
                Item("Insert Row") { m.closeMenus(); if (r < t.size && t.size < limit) t.add(r, fill(Real.ZERO)) },
                Item("Delete All") { m.closeMenus(); t.clear(); r = 0; c = 0; first = 0 },
            )))
        },
        Item("Recalculate") { m.closeMenus(); recalculate() },
    )))

    private fun type() {
        val labels = listOf("f(${Ch.X})/g(${Ch.X})", "f(${Ch.X})", "g(${Ch.X})")
        fun items(): List<Item> = labels.mapIndexed { i, s ->
            Item(s, mark = if (m.memory.tableType == i) '◉' else '○') {
                if (m.memory.tableType != i) { t.clear(); r = 0; c = 0; first = 0 }
                m.memory.tableType = i; m.replace(MenuScreen(m, items(), i))
            }
        }
        m.push(MenuScreen(m, items(), m.memory.tableType))
    }

    private fun range() {
        val v = m.memory.range
        m.push(ParamScreen(m, listOf("Table Range"), listOf(" Start:", " End  :", " Step :").mapIndexed { i, s ->
            Param(s, { m.flat.one(v[i]) }, set = { v[i] = m.input(it) })
        }, "Execute") {
            val n = try { if (v[2].isZero) null else ((v[1] - v[0]) / v[2]) } catch (_: CalcError) { null }
            when {
                n == null || n.sign < 0 -> m.error(Err.MATH)
                n.toDouble() + 1 > limit + 1e-9 -> m.error(Err.RANGE)
                else -> {
                    t.clear()
                    for (k in 0..Math.floor(n.toDouble() + 1e-12).toInt()) t += fill(v[0] + v[2] * Real.of(k.toLong()))
                    m.vars[Ch.X] = Num(t.last()[0]!!)
                    r = 0; c = 0; first = 0
                    m.pop()
                }
            }
        })
    }

    override fun draw(l: Lcd) {
        table(l, listOf(Ch.X) + names.map { "$it${Ch.X})" }) { i, k ->
            if (i >= t.size) null else cell(i, k)?.let { m.flat.cell(it.v, 6) } ?: if (m.defined[names.getOrNull(k - 1)] == null) null else Row.of("E", "R", "R", "O", "R")
        }
        val none = names.filter { m.defined[it] == null }
        if (field == null && r == t.size && none.isNotEmpty()) l.text(none.joinToString("/") { "$it${Ch.X})" } + ":None", 1, 49) else bottom(l)
    }
}
