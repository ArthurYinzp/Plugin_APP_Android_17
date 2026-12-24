package com.zpyin.tools.plugin.fx_991cw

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
    /** EXE or OK without anything typed. */
    abstract fun enter(k: Key)
    abstract fun back()
    abstract fun clear()
    open fun tools() {}
    open fun delete() {}
    open val functions get() = true

    override val status get() = plain()
    override val value: Num? get() = cell(r, c)?.let { Num(it) }

    override fun edit(f: (Editor) -> Unit): Boolean {
        if (!canEdit()) return false
        f((field ?: Draw.Field(Editor(false, limit = 99)).also { field = it }).editor)
        return true
    }

    protected fun commit() {
        val e = field!!.editor
        if (e.empty) { field = null; return }
        try { put(m.input(e.root)) } catch (x: CalcError) { m.error(x.kind) { x.row?.let { e.moveTo(it, x.index) } }; return } catch (_: Stopped) { return }
        field = null
        next()
    }

    override fun key(k: Key, shift: Boolean) {
        val e = field?.editor
        when (k) {
            Key.VARIABLE, Key.CATALOG, Key.SETTINGS, Key.FUNCTION -> { m.common(k, { Menus.catalog(m, emptyList()) }, functions); return }
            else -> {}
        }
        if (e != null) {
            when (k) {
                Key.EXE, Key.OK -> commit()
                Key.BACK -> field = null
                Key.AC -> if (e.empty) field = null else e.set(Row())
                Key.TOOLS, Key.FORMAT -> {}
                else -> Typing.key(e, k, shift)
            }
            return
        }
        when (k) {
            Key.UP -> r = (r + rows - 1) % rows
            Key.DOWN -> r = (r + 1) % rows
            Key.LEFT -> if (c > 0) c-- else if (r > 0 && wraps) { r--; c = cols - 1 }
            Key.RIGHT -> if (c < cols - 1) c++ else if (r < rows - 1 && wraps) { r++; c = 0 }
            Key.PAGE_UP -> r = maxOf(0, r - 4)
            Key.PAGE_DOWN -> r = minOf(rows - 1, r + 4)
            Key.EXE, Key.OK -> enter(k)
            Key.BACK -> back()
            Key.AC -> clear()
            Key.TOOLS -> tools()
            Key.DEL -> if (!shift) delete()
            else -> Typing.typed(k, shift)?.let { edit(it) }
        }
    }
    protected open val wraps get() = false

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

/** What the apps keep while the calculator is on. */
class Memory {
    // Statistics
    var paired = false
    var freq = false
    val data = ArrayList<Array<Real>>()
    // Distribution
    val params = HashMap<String, Real>()
    val list = ArrayList<Real>()
    // Spreadsheet
    val sheet = Sheet()
    // Table
    var tableType = 0
    val table = ArrayList<Array<Real?>>()
    val range = arrayOf(Real.of(1), Real.of(5), Real.of(1))
    // Matrix and Vector
    val mats = HashMap<String, Mat>()
    // Ratio
    val ratio = arrayOf(Real.ONE, Real.ONE, Real.ONE)
    var complexRoots = true

    fun ratioReset() = ratio.fill(Real.ONE)
    fun tableClear() = table.clear()

    /** Another app is started: some data of [app] is given up. */
    fun left(app: App) {
        data.clear(); list.clear(); table.clear()
        range[0] = Real.of(1); range[1] = Real.of(5); range[2] = Real.of(1)
        mats.remove("MatAns"); mats.remove("VctAns")
    }

    fun clear() {
        left(App.CALCULATE)
        paired = false; freq = false; params.clear(); sheet.clear(); sheet.auto = true; sheet.formula = true
        tableType = 0; mats.clear(); ratioReset(); complexRoots = true
    }
}
