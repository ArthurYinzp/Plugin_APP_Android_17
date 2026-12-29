package com.zpyin.tools.plugin.fx_991cnx

/** "f(x)=" and "g(x)=": the functions of the table. */
class TableEntry(m: Machine, private val which: Int) : Screen(m) {
    private val name = if (which == 0) "f" else "g"
    private var field = make()
    private fun make() = Draw.Field(Editor(m.set.view.math, m.memory.functions[name]?.copy() ?: Row()))
    override val status get() = plain()
    override val types get() = true
    override fun ioChanged() { field = make() }
    override fun edit(f: (Editor) -> Unit): Boolean { f(field.editor); return true }
    override fun key(k: Key, mod: Mod) {
        val e = field.editor
        when (k) {
            Key.EXE -> {
                if (e.empty) m.memory.functions.remove(name) else {
                    Parser.bracketDivisors(e.root)
                    try { Parser(e.root).parse() } catch (x: CalcError) { m.error(x.kind, { x.row?.let { e.moveTo(it, x.index) } }) { e.set(Row()) }; return }
                    m.memory.functions[name] = e.root.copy()
                }
                if (which == 0 && m.set.twoFunctions) m.push(TableEntry(m, 1)) else if (m.memory.functions.isNotEmpty()) m.push(RangeScreen(m))
            }
            Key.AC -> if (e.empty && which == 1) m.pop() else e.set(Row())
            Key.OPTN -> m.push(MenuScreen(m, listOf(Menus.common(m))))
            else -> Typing.key(e, k, mod)
        }
    }
    override fun draw(l: Lcd) {
        val e = field.editor
        if (e.math) { l.text("$name(${Ch.X})=", 1, Layout().row(e.root).up); field.draw(l, 56, 0, m.blink, 55, end = 15); return }
        val all = Row(("$name(${Ch.X})=".map { Tok(it.toString()) } + e.root.nodes).toMutableList())
        val w = Wrapped(all); val c = e.caret(m.blink); val (line, col) = w.place(c.index + 5)
        val first = maxOf(0, w.size - 4).coerceAtMost(line)
        for (k in first until minOf(w.size, first + 4)) { w.draw(l, k, 14 * (k - first)); if (k == line) w.caret(l, c, 14 * (k - first), col) }
    }
    override val spoken get() = "$name(x)="
}

/** The first and last x and the step between them. */
class RangeScreen(m: Machine) : Screen(m) {
    private var at = 0
    private var field: Draw.Field? = null
    private val v get() = m.memory.range
    override val status get() = plain()
    override val types get() = true
    override fun edit(f: (Editor) -> Unit): Boolean { f((field ?: Draw.Field(Editor(false, limit = 99)).also { field = it }).editor); return true }
    override fun key(k: Key, mod: Mod) {
        val e = field?.editor
        when {
            k == Key.EXE && e != null -> {
                if (!e.empty) try { v[at] = m.input(e.root) } catch (x: CalcError) { m.error(x.kind, { x.row?.let { e.moveTo(it, x.index) } }) { field = null }; return } catch (_: Stopped) { return }
                field = null
                if (at < 2) at++
            }
            k == Key.EXE -> if (at < 2) at++ else generate()
            k == Key.AC -> if (e != null) field = null else m.backTo(m.stack.first())
            k == Key.OPTN -> m.push(MenuScreen(m, listOf(Menus.common(m))))
            e != null -> Typing.key(e, k, mod)
            k == Key.UP -> if (at > 0) at--
            k == Key.DOWN -> if (at < 2) at++
            k == Key.DEL -> {}
            else -> Typing.typed(k, mod)?.let { edit(it) }
        }
    }

    private fun generate() {
        val n = try { if (v[2].isZero) null else ((v[1] - v[0]) / v[2]) } catch (_: CalcError) { null }
        if (n == null || n.sign < 0) { m.error(Err.MATH); return }
        if (n.toDouble() + 1 > (if (m.memory.functions.size > 1) 30 else 45) + 1e-9) { m.error(Err.RANGE); return }
        val t = TableScreen(m)
        try {
            m.memory.table.clear()
            for (k in 0..Math.floor(n.toDouble() + 1e-12).toInt()) m.memory.table += t.fill(v[0] + v[2] * Real.of(k.toLong()))
        } catch (_: Stopped) { m.memory.table.clear(); return }
        m.push(t)
    }

    override fun draw(l: Lcd) {
        l.text(m.say("表格范围"), 1, 0)
        listOf("开始值", "终止值", "步长").forEachIndexed { i, t ->
            val y = 16 + 16 * i
            l.text(m.say(t), 12, y); l.text(":", 67, y)
            val f = field
            if (i == at && f != null) f.draw(l, 78, y, m.blink, 78) else {
                Draw.value(l, m.flat.one(v[i]), 78, y)
                if (i == at) l.invert(0, y, Lcd.W, 14)
            }
        }
    }
    override val spoken get() = "表格范围 " + listOf("开始值", "终止值", "步长")[at]
}

/** The number table of f(x) and g(x); the values of x can be changed. */
class TableScreen(m: Machine) : GridScreen(m) {
    private val t get() = m.memory.table
    private val names = listOf("f", "g").filter { it in m.memory.functions }
    private val parsed = names.map { val r = m.memory.functions[it]!!; Parser(r).parse() }
    private val limit = if (names.size > 1) 30 else 45
    override val rows get() = minOf(limit, t.size + 1)
    override val cols get() = 1 + names.size
    override fun cell(r: Int, c: Int): Real? = t.getOrNull(r)?.get(c)
    override fun canEdit() = c == 0
    fun fill(x: Real): Array<Real?> {
        m.vars[Ch.X] = Num(x)
        val env = m.env()
        return arrayOf<Real?>(x) + parsed.map { p -> try { p.ev(env).real() } catch (_: CalcError) { null } }
    }
    override fun put(v: Real) { if (r < t.size) t[r] = fill(v) else t += fill(v) }
    override fun enter() { if (r < rows - 1) r++ }
    override fun clear() = m.backTo(m.stack.first())
    override fun delete() { if (r < t.size) t.removeAt(r) }
    override fun ioChanged() { m.backTo(m.stack.first()) }
    override fun draw(l: Lcd) {
        table(l, listOf(Ch.X) + names.map { "$it(${Ch.X})" }) { i, k -> if (i >= t.size) null else cell(i, k)?.let { m.flat.cell(it.v, 6) } ?: ERROR }
        bottom(l, if (r < t.size && cell(r, c) == null) ERROR else cell(r, c)?.let { m.flat.one(it) })
    }
    private companion object { val ERROR = Row.of("E", "R", "R", "O", "R") }
}
