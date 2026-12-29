package com.zpyin.tools.plugin.fx_991cw

enum class Base(val label: String, val radix: Int, val prefix: String) {
    DEC("[Decimal]", 10, "d"), HEX("[Hexadecimal]", 16, "h"), BIN("[Binary]", 2, "b"), OCT("[Octal]", 8, "o");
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

class BaseScreen(m: Machine) : Screen(m) {
    private class Entry(val row: Row, val v: Long)
    private var base = Base.DEC
    private var field = Draw.Field(Editor(false))
    private val log = ArrayList<Entry>()
    private var at = -1
    private var undo: Pair<Editor.Snapshot, Int>? = null
    private val entry get() = log.getOrNull(at)

    override val status get() = Status(false, null, up = at > 0 || at == 0 && log.size == 1 || at < 0 && log.isNotEmpty() && field.editor.empty, down = at >= 0 && at < log.size - 1)
    override val value: Num? get() = entry?.let { Num.of(it.v) }
    override fun edit(f: (Editor) -> Unit): Boolean { if (at >= 0) start(); f(field.editor); return true }
    private fun start(r: Row = Row(), end: Boolean = true) { field = Draw.Field(Editor(false, r)); if (!end) field.editor.home(); at = -1 }

    private fun catalog(): List<Item> {
        fun t(label: String, id: String) = Item(label) { m.type(id) }
        return listOfNotNull(
            Item("Logic Operation", true) { m.push(MenuScreen(m, listOf(t("Neg", "Neg("), t("Not", "Not("), t("and", "and"), t("or", "or"), t("xor", "xor"), t("xnor", "xnor")))) },
            Item("Base Prefix", true) { m.push(MenuScreen(m, listOf(t("Decimal(d)", "d"), t("Hexadecimal(h)", "h"), t("Binary(b)", "b"), t("Octal(o)", "o")))) },
            if (base == Base.HEX) Item("Hex Value", true) { m.push(MenuScreen(m, ('A'..'F').map { t("$it", "x:$it") })) } else null,
            Item("Other", true) { m.push(MenuScreen(m, listOf(t("Ans", "Ans"), t("-", "-"), t("(", "("), t(")", ")")))) },
        )
    }

    override fun key(k: Key, shift: Boolean) {
        val e = field.editor
        when (k) {
            Key.VARIABLE, Key.CATALOG, Key.SETTINGS -> { m.common(k, ::catalog); return }
            Key.FUNCTION -> return
            Key.TOOLS -> { m.push(MenuScreen(m, listOf(Item("Undo") { m.closeMenus(); undo?.let { (s, a) -> val now = field.editor.snapshot() to at; field.editor.restore(s); at = a; undo = now } }))); return }
            Key.FORMAT -> { base = Base.entries[(base.ordinal + 1) % 4]; return }
            else -> {}
        }
        undo = e.snapshot() to at
        if (at >= 0) when (k) {
            Key.EXE, Key.OK -> { start(entry!!.row.copy()); execute() }
            Key.AC -> start()
            Key.BACK, Key.LEFT, Key.DEL -> start(entry!!.row.copy())
            Key.RIGHT -> start(entry!!.row.copy(), false)
            Key.UP -> if (at > 0) at--
            Key.DOWN -> if (at < log.size - 1) at++
            else -> typed(k, shift)?.let { t -> start(); if (t in setOf("+", "−", "×", "÷")) field.editor.type("Ans"); field.editor.type(t) }
        } else when (k) {
            Key.EXE, Key.OK -> if (!e.empty) execute()
            Key.AC -> start()
            Key.UP -> if (e.empty && log.isNotEmpty()) at = log.size - 1
            Key.LEFT, Key.RIGHT, Key.PAGE_UP, Key.PAGE_DOWN, Key.DEL -> Typing.key(e, k, shift)
            else -> typed(k, shift)?.let { e.type(it) }
        }
    }

    private fun typed(k: Key, shift: Boolean): String? = when {
        shift && k in HEX -> if (base == Base.HEX) "x:" + "ABCDEF"[HEX.indexOf(k)] else k.second
        shift -> when (k) { Key.MINUS -> "-"; Key.D0 -> Ch.X; Key.DOT -> Ch.Y; Key.EXP -> "z"; else -> null }
        k.ordinal in Key.D7.ordinal..Key.D9.ordinal || k in DIGITS -> k.face
        else -> when (k) { Key.PLUS -> "+"; Key.MINUS -> "−"; Key.TIMES -> "×"; Key.DIVIDE -> "÷"; Key.OPEN -> "("; Key.CLOSE -> ")"; Key.ANS -> "Ans"; Key.X -> Ch.X; else -> null }
    }

    private fun execute() {
        val e = field.editor
        val v = try { BaseParser(m, e.root, base).value() } catch (x: CalcError) { m.error(x.kind) { e.moveTo(e.root, x.index) }; return }
        m.vars["Ans"] = Num.of(v)
        log += Entry(e.root.copy(), v)
        if (log.size > 60) log.removeAt(0)
        at = log.size - 1
    }

    override fun draw(l: Lcd) {
        l.text(base.label, 1, 0)
        val e = entry
        if (e == null) {
            field.draw(l, 1, 14, m.blink)
            if (field.editor.empty) { l.text("Press [FORMAT]", 193 - 11 * 14, 35); l.text("to change format.", 193 - 11 * 17, 49) }
            return
        }
        val b = Layout(true).row(e.row)
        Draw.line(l, b, 1, 14, 0, 0, if (b.w > Lcd.W - 1) 178 else Lcd.W)
        if (b.w > Lcd.W - 1) l.picture(Art.MORE, 178, 15)
        fun right(t: String, y: Int) = l.text(t, 193 - 11 * t.length, y)
        val u = e.v and 0xFFFFFFFFL
        when (base) {
            Base.DEC -> right(e.v.toString().replace('-', '-'), 28)
            Base.HEX -> right(u.toString(16).uppercase().padStart(8, '0').map { if (it in 'A'..'F') Ch.hex(it) else it }.joinToString(""), 28)
            Base.OCT -> right(u.toString(8).padStart(11, '0'), 28)
            Base.BIN -> u.toString(2).padStart(32, '0').chunked(16).forEachIndexed { i, half ->
                half.chunked(4).forEachIndexed { g, t -> l.text(t, 5 + 48 * g, 28 + 14 * i) }
            }
        }
    }

    private companion object {
        val HEX = listOf(Key.D4, Key.D5, Key.D6, Key.D1, Key.D2, Key.D3)
        val DIGITS = setOf(Key.D0, Key.D1, Key.D2, Key.D3, Key.D4, Key.D5, Key.D6)
    }
}
