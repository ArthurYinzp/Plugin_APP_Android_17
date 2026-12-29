package com.zpyin.tools.plugin.fx_991cnx

enum class Base(val label: String, val radix: Int, val prefix: String) {
    DEC("[Dec]", 10, "d"), HEX("[Hex]", 16, "h"), BIN("[Bin]", 2, "b"), OCT("[Oct]", 8, "o");
}

/** Integer arithmetic on 32 bits. */
class BaseParser(private val m: Machine, private val row: Row, private val base: Base) {
    private var i = 0
    private fun id(k: Int = i) = (row.nodes.getOrNull(k) as? Tok)?.id
    private fun fail(e: Err = Err.SYNTAX): Nothing = throw CalcError(e, row, i)
    private fun fit(v: Long): Long { if (v !in Int.MIN_VALUE..Int.MAX_VALUE) fail(Err.MATH); return v }

    fun value(): Long { val v = or(); if (i < row.size) fail(); return v }
    private fun or(): Long { var a = and(); while (true) a = when (id()) { "or" -> { i++; a or and() }; "xor" -> { i++; a xor and() }; "xnor" -> { i++; (a xor and()).inv() }; else -> return a } }
    private fun and(): Long { var a = sum(); while (id() == "and") { i++; a = a and sum() }; return a }
    private fun sum(): Long { var a = product(); while (true) a = when (id()) { "+" -> { i++; fit(a + product()) }; "−" -> { i++; fit(a - product()) }; else -> return a } }
    private fun product(): Long {
        var a = implied()
        while (true) a = when (id()) {
            "×" -> { i++; fit(a * implied()) }
            "÷" -> { i++; val b = implied(); if (b == 0L) fail(Err.MATH); fit(a / b) }
            else -> return a
        }
    }
    private fun implied(): Long { var a = unary(); while (id()?.let { it == "(" || it == "Not(" || it == "Neg(" || it in Lex.VARS || it == "Ans" } == true) a = fit(a * unary()); return a }
    private fun unary(): Long { if (id() == "-" || id() == "−") { i++; return fit(-unary()) }; return primary() }
    private fun primary(): Long {
        val t = id() ?: fail()
        Base.entries.find { it.prefix == t }?.let { i++; return number(it) }
        if (t == "(" || t == "Not(" || t == "Neg(") {
            i++
            val v = or()
            if (id() == ")") i++ else if (i < row.size) fail()
            return if (t == "Not(") v.inv() else if (t == "Neg(") fit(-v) else v
        }
        if (t in Lex.VARS || t == "Ans") {
            i++
            val z = m.variable(t)
            if (!z.isReal) fail(Err.MATH)
            return fit(z.re.v.toBigInteger().let { if (it.bitLength() > 40) Long.MAX_VALUE else it.toLong() })
        }
        return number(base)
    }
    private fun number(b: Base): Long {
        val s = StringBuilder()
        while (true) { val t = id() ?: break; val c = if (Lex.isDigit(t)) t[0] else if (t.startsWith("x:")) t[2] else break; if (c.digitToInt(16) >= b.radix) fail(); s.append(c); i++ }
        if (s.isEmpty()) fail()
        val v = s.toString().toBigInteger(b.radix)
        if (b == Base.DEC) return fit(if (v.bitLength() > 40) Long.MAX_VALUE else v.toLong())
        if (v.bitLength() > 32) fail(Err.MATH)
        return v.toLong().toInt().toLong()
    }
}

class BaseScreen(m: Machine) : Screen(m), Recalls {
    private class Entry(val row: Row, val v: Long)
    private var base = Base.DEC
    private var editor = Editor(false)
    private val log = ArrayList<Entry>()
    private var at = -1
    private var undo: Pair<Editor.Snapshot, Int>? = null
    private val entry get() = log.getOrNull(at)

    override val status get() = Status(up = at > 0 || at == 0 && log.size == 1 || at < 0 && log.isNotEmpty(), down = at >= 0 && at < log.size - 1, memory = !m.variable("M").isZero)
    override val types get() = true
    override val storable get() = true
    override fun edit(f: (Editor) -> Unit): Boolean { if (at >= 0) start(); f(editor); return true }
    private fun start(r: Row = Row(), end: Boolean = true) { editor = Editor(false, r); if (!end) editor.home(); at = -1 }
    fun clearHistory() { log.clear(); undo = null; start() }

    override fun recall(name: String) { if (at >= 0) start(); val alone = editor.empty; editor.type(name); if (alone) execute() }
    override fun store(name: String) = finish(Ch.STORE, name)
    private fun finish(vararg ids: String) {
        if (at >= 0) start()
        if (editor.empty) editor.type("Ans")
        editor.end(); val n = editor.root.size
        editor.type(*ids)
        if (!execute()) taken = n
    }
    private var taken = -1

    private fun options() {
        fun t(vararg id: String) = Page(MenuScreen.grid(id.map { it.removeSuffix("(") to { m.type(it) } }, 2))
        m.push(MenuScreen(m, listOf(t("Neg(", "Not(", "and", "or", "xor", "xnor"), t("d", "h", "b", "o"))))
    }

    override fun key(k: Key, mod: Mod) {
        if (k == Key.OPTN) { if (mod == Mod.NONE) options(); return }
        BASES[k]?.let { if (mod == Mod.NONE) { base = it; return } }
        if (k == Key.MPLUS && mod != Mod.ALPHA) { finish(if (mod == Mod.SHIFT) "M−" else "M+"); return }
        if (k == Key.DEL && mod == Mod.ALPHA) { undo?.let { (s, a) -> val now = editor.snapshot() to at; editor.restore(s); at = minOf(a, log.size - 1); undo = now }; return }
        undo = editor.snapshot() to at
        if (at >= 0) when (k) {
            Key.EXE -> { start(entry!!.row.copy()); execute() }
            Key.AC -> start()
            Key.LEFT, Key.DEL -> start(entry!!.row.copy())
            Key.RIGHT -> start(entry!!.row.copy(), false)
            Key.UP -> if (at > 0) at--
            Key.DOWN -> if (at < log.size - 1) at++
            else -> typed(k, mod)?.let { t -> start(); if (t in setOf("+", "−", "×", "÷")) editor.type("Ans"); editor.type(t) }
        } else when (k) {
            Key.EXE -> if (!editor.empty) execute()
            Key.AC -> start()
            Key.UP -> if (log.isNotEmpty()) at = log.size - 1
            Key.LEFT, Key.RIGHT, Key.DEL -> Typing.key(editor, k, mod)
            else -> typed(k, mod)?.let { editor.type(it) }
        }
    }

    private fun typed(k: Key, mod: Mod): String? = when (mod) {
        Mod.SHIFT -> null
        Mod.ALPHA -> k.variable?.takeIf { k != Key.X }
        Mod.NONE -> if (k.digit != null) k.face else when (k) {
            Key.PLUS -> "+"; Key.MINUS -> "−"; Key.TIMES -> "×"; Key.DIVIDE -> "÷"; Key.OPEN -> "("; Key.CLOSE -> ")"; Key.ANS -> "Ans"; Key.X -> Ch.X
            // The red letters above these keys are digits; the sign key is one only in hexadecimal.
            in HEX -> "x:" + "ABCDEF"[HEX.indexOf(k)]
            else -> null
        }
    }

    private fun execute(): Boolean {
        taken = -1
        val r = editor.root
        var end = r.size
        fun id(i: Int) = (r.nodes.getOrNull(i) as? Tok)?.id
        var to: String? = null; var sum = 0
        if (id(end - 2) == Ch.STORE) { to = id(end - 1); end -= 2 } else if (id(end - 1) == "M+") { sum = 1; end-- } else if (id(end - 1) == "M−") { sum = -1; end-- }
        val v = try { BaseParser(m, if (end == r.size) r else Row(r.nodes.subList(0, end).toMutableList()), base).value() } catch (x: CalcError) {
            m.error(x.kind, { editor.moveTo(r, minOf(x.index, r.size)); if (taken >= 0) { val i = editor.at; editor.cut(taken); editor.moveTo(r, minOf(i, r.size)) } }, { start() })
            return false
        }
        m.vars["Ans"] = Num.of(v)
        to?.let { m.vars[it] = Num.of(v) }
        if (sum != 0) m.vars["M"] = m.variable("M") + Num.of(v * sum)
        log += Entry(r.copy(), v)
        if (log.size > 60) log.removeAt(0)
        at = log.size - 1
        return true
    }

    override fun draw(l: Lcd) {
        l.text(base.label, 1, 0)
        val e = entry
        if (e == null) {
            val w = Wrapped(editor.root); val c = editor.caret(m.blink); val (line, col) = w.place(c.index)
            val first = maxOf(0, w.size - 3).coerceAtMost(line)
            for (k in first until minOf(w.size, first + 3)) { w.draw(l, k, 14 + 14 * (k - first)); if (k == line) w.caret(l, c, 14 + 14 * (k - first), col) }
            return
        }
        val u = e.v and 0xFFFFFFFFL
        val out = when (base) {
            Base.DEC -> listOf(e.v.toString())
            Base.HEX -> listOf(u.toString(16).uppercase().padStart(8, '0').map { if (it in 'A'..'F') Ch.hex(it) else it }.joinToString(""))
            Base.OCT -> listOf(u.toString(8).padStart(11, '0'))
            Base.BIN -> u.toString(2).padStart(32, '0').chunked(16)
        }
        val w = Wrapped(e.row); val first = maxOf(0, w.size + out.size - 3)
        for (k in first until w.size) w.draw(l, k, 14 + 14 * (k - first))
        out.forEachIndexed { i, t ->
            val y = 14 + 14 * (w.size - first + i)
            if (base == Base.BIN) t.chunked(4).forEachIndexed { g, q -> l.text(q, 5 + 48 * g, y) } else Draw.right(l, t, y)
        }
    }
    override val spoken get() = entry?.v?.toString() ?: base.label

    private companion object {
        val HEX = listOf(Key.NEG, Key.DMS, Key.INV, Key.SIN, Key.COS, Key.TAN)
        val BASES = mapOf(Key.SQUARE to Base.DEC, Key.POWER to Base.HEX, Key.LOGB to Base.BIN, Key.LN to Base.OCT)
    }
}
