package com.zpyin.tools.plugin.fx_991cnx

/** A screen of cells with a value line at the bottom. */
abstract class GridScreen(m: Machine) : Screen(m) {
    var r = 0; var c = 0
    protected var field: Draw.Field? = null
    protected var first = 0

    abstract val rows: Int
    abstract val cols: Int
    abstract fun cell(r: Int, c: Int): Real?
    abstract fun put(v: Real)
    /** Where the cursor goes after an input. */
    open fun next() { if (r < rows - 1) r++ }
    open fun canEdit() = true
    /** = without anything typed. */
    abstract fun enter()
    abstract fun clear()
    open fun options() {}
    open fun delete() {}
    /** Where ▼ goes from the last row, and ▲ from the first. */
    protected open val wraps get() = false

    override val status: Status? get() = plain()
    override val types get() = canEdit()
    override val storable get() = field == null && cell(r, c) != null
    override fun store(name: String) { cell(r, c)?.let { m.vars[name] = Num(it) } }
    override val spoken get() = cell(r, c)?.v?.toPlainString() ?: ""

    override fun edit(f: (Editor) -> Unit): Boolean {
        if (!canEdit()) return false
        f((field ?: Draw.Field(Editor(false, limit = 99)).also { field = it }).editor)
        return true
    }

    protected fun commit() {
        val e = field!!.editor
        if (e.empty) { field = null; return }
        try { put(m.input(e.root)) } catch (x: CalcError) { m.error(x.kind, { x.row?.let { e.moveTo(it, x.index) } }) { field = null }; return } catch (_: Stopped) { return }
        field = null
        next()
    }

    override fun key(k: Key, mod: Mod) {
        val e = field?.editor
        if (e != null) {
            when (k) {
                Key.EXE -> commit()
                Key.AC -> field = null
                Key.OPTN -> m.push(MenuScreen(m, listOf(Menus.common(m))))
                else -> Typing.key(e, k, mod)
            }
            return
        }
        when (k) {
            Key.UP -> r = (r + rows - 1) % rows
            Key.DOWN -> r = (r + 1) % rows
            Key.LEFT -> if (c > 0) c-- else if (r > 0 && wraps) { r--; c = cols - 1 }
            Key.RIGHT -> if (c < cols - 1) c++ else if (r < rows - 1 && wraps) { r++; c = 0 }
            Key.EXE -> enter()
            Key.AC -> clear()
            Key.OPTN -> options()
            Key.DEL -> if (mod == Mod.NONE) delete()
            else -> Typing.typed(k, mod)?.let { edit(it) }
        }
    }

    /** The value of the current cell, or what is being typed, at the bottom. */
    protected fun bottom(l: Lcd, row: Row? = cell(r, c)?.let { m.flat.one(it) }) {
        val f = field
        if (f != null) { l.rect(0, 48, Lcd.W, 15, Lcd.WHITE); f.draw(l, 1, 49, m.blink); return }
        val b = Layout(true).row(row ?: return)
        Draw.line(l, b, Lcd.W + 1 - b.w, 49)
    }

    protected fun small(l: Lcd, row: Row, right: Int, y: Int) { val b = Layout(true).tiny(row); b.draw(Pen(l, null, false), right - b.w, y) }
    protected fun small(l: Lcd, t: String, right: Int, y: Int) = l.text(t, right - 6 * t.length, y, Glyphs.SMALL)

    /** Keeps the current row among the four that are shown. */
    protected fun follow(seen: Int = 4) { if (r < first) first = r; if (r >= first + seen) first = r - seen + 1 }

    /** The table with row numbers and columns of 42 dots that several apps use. */
    protected fun table(l: Lcd, heads: List<String>, dx: Int = 0, body: (Int, Int) -> Row?) {
        follow()
        for (k in 0..heads.size) l.rect(19 + 42 * k, 0, 1, 48, Lcd.DARK)
        heads.forEachIndexed { k, h ->
            val p = when (h) { "x" -> Art.HEAD_X; Ch.X -> Art.HEAD_CHI; "f(${Ch.X})" -> Art.HEAD_F; "g(${Ch.X})" -> Art.HEAD_G; else -> null }
            if (p != null) l.picture(p, 20 + 42 * k, 1) else l.text(h, 21 + dx + 42 * k + (40 - 6 * h.length) / 2, 1, Glyphs.SMALL) }
        for (i in 0 until 4) {
            val y = 10 + 10 * i
            small(l, "${first + i + 1}", 19, y)
            if (first + i >= rows) continue
            for (k in heads.indices) {
                body(first + i, k)?.let { small(l, it, 59 + 42 * k, y) }
                if (first + i == r && k == c) l.invert(22 + 42 * k, y, 36, 8)
            }
        }
    }
}

/** What the modes keep while the calculator is on. */
class Memory {
    // Statistics: two variables or one, and the kind of regression.
    var type = Reg.NONE
    val data = ArrayList<Array<Real>>()
    // Table
    val functions = HashMap<String, Row>()
    val table = ArrayList<Array<Real?>>()
    val range = arrayOf(Real.of(1), Real.of(5), Real.of(1))
    // Matrix and vector
    val mats = HashMap<String, Mat>()

    /** Another mode is started: the data of the one before is given up. */
    fun left(app: App) {
        data.clear(); table.clear(); functions.clear()
        range[0] = Real.of(1); range[1] = Real.of(5); range[2] = Real.of(1)
        mats.remove("MatAns"); mats.remove("VctAns")
    }
    fun clear() { left(App.CALCULATE); mats.clear(); type = Reg.NONE }
}
