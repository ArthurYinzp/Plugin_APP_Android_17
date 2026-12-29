package com.zpyin.tools.plugin.fx_991cw

/** Matrix and Vector: both keep four named values and an answer. */
class MatrixApp(m: Machine, private val vector: Boolean) : CalcApp(m) {
    private val word = if (vector) "Vct" else "Mat"
    private val long = if (vector) "Vector" else "Matrix"
    private val names = "ABCD".map { "$word$it" }
    private val ans = "${word}Ans"
    override val hint get() = listOf("Press [TOOLS]", "to define $long.")
    override fun value(id: String): Val? = if (!id.startsWith(word)) null else m.memory.mats[id] ?: throw CalcError(Err.NOT_DEFINED)

    override fun catalog() = Menus.catalog(m, listOf(Item(long, true) {
        fun t(label: String, id: String) = Item(label) { m.type(id) }
        m.push(MenuScreen(m, names.map { t(it, it) } + t(ans, ans) + Item("$long Calc", true) {
            m.push(MenuScreen(m, if (vector) listOf(t("Dot Product", "•"), t("Cross Product", "×"), t("Angle", "Angle("), t("Unit Vector", "UnitV(")) else listOf(
                t("Determinant", "Det("), t("Transposition", "Trn("), t("Identity", "Identity("), t("Matrix Squared", "²"), t("Matrix Cubed", "³"), t("Inverse Matrix", "⁻¹"),
            )))
        }))
    }))

    override fun tools(c: CalcScreen) = define(c)

    /** The list of variables from which a value is defined or edited. */
    private fun define(c: CalcScreen) {
        m.push(MenuScreen(m, names.map { n ->
            val v = m.memory.mats[n]
            Item("$n:" + (if (v == null) "None" else if (vector) "${v.rows}" else "${v.rows}×${v.cols}")) {
                if (v == null) { m.closeMenus(); size(n) } else m.push(MenuScreen(m, listOf(
                    Item("Edit") { m.closeMenus(); m.push(MatScreen(m, n, this, c)) }, Item("Define New") { m.closeMenus(); size(n) },
                )))
            }
        }))
    }

    private fun size(n: String) {
        var rows = 2; var cols = 2
        fun num(v: Int) = Row.of("$v")
        lateinit var s: ParamScreen
        fun pick(label: String, range: IntRange, set: (Int) -> Unit) {
            m.push(MenuScreen(m, range.map { k -> Item("$k $label") { set(k); m.pop() } }, 0, inApp = true))
        }
        val c = m.top as CalcScreen
        val lines = if (vector) listOf(Param("Dimensions  :", { num(rows) }, true, { pick("Dimensions", 2..3) { rows = it } })) else listOf(
            Param("Rows        :", { num(rows) }, true, { pick("Rows", 1..4) { rows = it } }),
            Param("Columns     :", { num(cols) }, true, { pick("Columns", 1..4) { cols = it } }),
        )
        s = ParamScreen(m, listOf(if (vector) "Vector Dimension?" else "Matrix Size?"), lines, "Confirm", bare = true) {
            val k = if (vector) 1 else cols
            m.memory.mats[n] = Mat(rows, k, List(rows * k) { Real.ZERO }, vector)
            m.replace(MatScreen(m, n, this, c))
        }
        m.push(s)
    }

    override fun show(v: Val, c: CalcScreen): Boolean {
        if (v !is Mat) return false
        m.memory.mats[ans] = v
        m.push(MatScreen(m, ans, this, c))
        return true
    }

    /** The editor of a variable, or the answer, which cannot be changed. */
    private class MatScreen(m: Machine, private val name: String, private val app: MatrixApp, private val calc: CalcScreen) : GridScreen(m) {
        private val v get() = m.memory.mats[name]!!
        private val fixed = name.endsWith("Ans")
        override val rows get() = v.rows
        override val cols get() = v.cols
        override val wraps get() = true
        override fun cell(r: Int, c: Int): Real? = m.memory.mats[name]?.let { it[r, c] }
        override fun canEdit() = !fixed
        override fun put(v: Real) { val o = this.v; m.memory.mats[name] = Mat(o.rows, o.cols, o.a.toMutableList().also { it[r * o.cols + c] = v }, o.vector) }
        override fun next() { if (c < cols - 1) c++ else if (r < rows - 1) { r++; c = 0 } }
        override fun enter(k: Key) = if (k == Key.OK) m.pop() else next()
        override fun back() = m.pop()
        override fun clear() { m.pop(); if (fixed) calc.clear() }
        override fun key(k: Key, shift: Boolean) {
            if (fixed && (k in FOLLOW && !shift || shift && (k == Key.ROOT || k == Key.POWER))) { m.pop(); calc.follow(name, k, shift); return }
            super.key(k, shift)
        }
        override fun tools() = m.push(MenuScreen(m, listOf(
            Item("Define ${app.long}", true) { m.closeMenus(); m.pop(); app.define(calc) },
            Item("Store", true) {
                m.push(MenuScreen(m, app.names.map { n -> Item(n) { m.memory.mats[n] = v; m.closeMenus(); m.replace(MatScreen(m, n, app, calc)) } }))
            },
        )))
        override fun draw(l: Lcd) {
            l.text("$name=", 1, 1, Glyphs.SMALL)
            val h = 10 * rows - 2
            fun bracket(x: Int, body: Int) { l.rect(x, 10, 4, 2); l.rect(x, 10 + h - 2, 4, 2); l.rect(body, 10, 2, h) }
            bracket(17, 17); bracket(18 + 42 * cols, 20 + 42 * cols)
            for (i in 0 until rows) for (k in 0 until cols) {
                small(l, m.flat.cell(v[i, k].v, 6), 59 + 42 * k, 10 + 10 * i)
                if (i == r && k == c) l.invert(22 + 42 * k, 10 + 10 * i, 36, 8)
            }
            bottom(l)
        }
        private companion object { val FOLLOW = setOf(Key.PLUS, Key.MINUS, Key.TIMES, Key.DIVIDE, Key.FRAC, Key.POWER, Key.SQUARE) }
    }
}
