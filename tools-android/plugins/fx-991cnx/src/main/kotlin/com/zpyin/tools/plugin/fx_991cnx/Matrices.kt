package com.zpyin.tools.plugin.fx_991cnx

/** Matrices and vectors: both keep four named values and an answer. */
class MatrixApp(m: Machine, private val vector: Boolean) : CalcApp(m) {
    private val word = if (vector) "Vct" else "Mat"
    private val long = if (vector) "向量" else "矩阵"
    private val names = "ABCD".map { "$word$it" }
    private val ans = "${word}Ans"
    override val hint get() = listOf(long)
    override fun value(id: String): Val? = if (!id.startsWith(word)) null else m.memory.mats[id] ?: throw CalcError(Err.DIMENSION)

    override fun opened(c: CalcScreen) = m.push(list(c, true))

    private fun lines(vararg i: Pair<String, () -> Unit>, from: Int = 0) = i.mapIndexed { k, (t, f) -> Item('1' + from + k, t, from + k, action = f) }
    private fun editing(c: CalcScreen) = arrayOf("定义$long" to { m.push(list(c, true)) }, "编辑$long" to { m.push(list(c, false)) })

    override fun options(c: CalcScreen) {
        fun t(id: String): Pair<String, () -> Unit> = id to { m.type(id) }
        m.push(MenuScreen(m, listOf(
            Page(lines(*editing(c)) + MenuScreen.grid(names.map(::t), 2, 2, start = '3')),
            Page(if (vector) lines(t(ans), "向量内积" to { m.type("•") }, "两个向量形成的角" to { m.type("Angle(") }, "单位向量" to { m.type("UnitV(") })
                else lines(t(ans), "行列式" to { m.type("Det(") }, "转置矩阵" to { m.type("Trn(") }, "单位矩阵" to { m.type("Identity(") })),
            Menus.common(m),
        )))
    }

    /** The four variables, to be defined anew or edited. */
    private fun list(c: CalcScreen, define: Boolean, root: Boolean = false) = MenuScreen(m, listOf(Page(MenuScreen.grid(names.map { n ->
        n to { if (define) size(n, c, root) else if (m.memory.mats[n] == null) { m.closeMenus(); m.error(Err.DIMENSION) } else show(n, c) }
    }, 2, title = listOf("")), listOf((if (define) "定义" else "编辑") + long))), root)

    private fun show(n: String, c: CalcScreen) { m.backTo(c); m.push(MatScreen(m, n, this, c)) }

    private fun size(n: String, c: CalcScreen, root: Boolean) {
        fun make(rows: Int, cols: Int) { m.memory.mats[n] = Mat(rows, cols, List(rows * cols) { Real.ZERO }, vector); show(n, c) }
        if (vector) m.push(PickScreen(m, listOf(n, "维数?"), 2..3, root) { make(it, 1) })
        else m.push(PickScreen(m, listOf(n, "行数?"), 1..4, root) { a -> m.push(PickScreen(m, listOf(n, "列数?"), 1..4, root) { b -> make(a, b) }) })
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
        override val status: Status? get() = Status(angle = m.set.angle, digits = m.set.digits, engineering = m.set.engineering, memory = !m.variable("M").isZero)
        override val rows get() = v.rows
        override val cols get() = v.cols
        override val wraps get() = true
        override fun cell(r: Int, c: Int): Real? = m.memory.mats[name]?.let { it[r, c] }
        override fun canEdit() = !fixed
        override fun edit(f: (Editor) -> Unit): Boolean { if (!fixed) return super.edit(f); m.pop(); return calc.edit { it.set(Row()); f(it) } }
        override fun put(v: Real) { val o = this.v; m.memory.mats[name] = Mat(o.rows, o.cols, o.a.toMutableList().also { it[r * o.cols + c] = v }, o.vector) }
        override fun next() { if (c < cols - 1) c++ else if (r < rows - 1) { r++; c = 0 } }
        override fun enter() { if (fixed) { m.pop(); calc.clear() } else next() }
        override fun clear() { m.pop(); calc.clear() }
        override val storable get() = field == null
        /** STO copies the whole value into another variable. */
        override fun store(name: String) { val n = app.word + name; if (n in app.names) { m.memory.mats[n] = v; app.show(n, calc) } }
        override fun key(k: Key, mod: Mod) {
            if (fixed && (mod == Mod.NONE && k in FOLLOW || mod == Mod.SHIFT && k == Key.SQUARE)) { m.pop(); calc.follow(name, k, mod); return }
            super.key(k, mod)
        }
        override fun options() {
            if (fixed) app.options(calc) else m.push(MenuScreen(m, listOf(Page(app.lines(*app.editing(calc), "${app.long}计算" to { m.closeMenus(); clear() })), Menus.common(m))))
        }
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
        private companion object { val FOLLOW = setOf(Key.PLUS, Key.MINUS, Key.TIMES, Key.DIVIDE, Key.INV, Key.SQUARE) }
    }

    companion object { fun start(m: Machine, vector: Boolean): Screen = CalcScreen(m, MatrixApp(m, vector)) }
}
