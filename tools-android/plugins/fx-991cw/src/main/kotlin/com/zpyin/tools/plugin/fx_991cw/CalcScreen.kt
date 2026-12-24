package com.zpyin.tools.plugin.fx_991cw

import java.math.BigDecimal

/** What an app adds to the calculation screen. */
abstract class CalcApp(val m: Machine) {
    open val complex get() = false
    /** Whether ▲ reaches past calculations. */
    open val history get() = false
    open val primes get() = false
    open fun catalog(): List<Item> = Menus.catalog(m, emptyList())
    open fun tools(c: CalcScreen): Unit { m.push(MenuScreen(m, listOf(c.undoItem()))) }
    open fun value(id: String): Val? = null
    open fun call(id: String, v: List<Val>): Val? = null
    /** Shown at the lower right while nothing has been typed. */
    open val hint: List<String> get() = emptyList()
    /** BACK on an empty screen; false when it does nothing. */
    open fun back() = false
    /** Takes over the display of a result, as matrices do. */
    open fun show(v: Val, c: CalcScreen): Boolean = false
}

class Calculate(m: Machine) : CalcApp(m) {
    override val history get() = true
    override val primes get() = true
}

class ComplexApp(m: Machine) : CalcApp(m) {
    override val complex get() = true
    override val history get() = true
    override fun catalog() = Menus.catalog(m, listOf(Item("Complex", true) {
        fun t(label: String, id: String) = Item(label) { m.type(id) }
        m.push(MenuScreen(m, listOf(t(Ch.I, Ch.I), t("∠", "∠"), t("Conjugate", "Conjg("), t("Argument", "Arg("), t("Real Part", "ReP("), t("Imaginary Part", "ImP("))))
    }), percent = false)
}

/** The screen where expressions are typed and results appear. */
class CalcScreen(m: Machine, val app: CalcApp) : Screen(m) {
    private class Entry(val row: Row, val v: Val, val fractions: Boolean, val auto: Shown)

    private var editor = Editor(m.set.view.math)
    private var field = Draw.Field(editor)
    private val log = ArrayList<Entry>()
    /** The entry whose result is shown, or −1 while typing. */
    private var at = -1
    private var shown = Shown.AUTO
    /** The exponent of the ENG conversion mode and whether the mode is on. */
    private var engAt = 0
    private var engOn = false
    /** The first entry linear input still shows above the current one. */
    private var from = 0
    private var scroll = 0
    private var exprScroll = 0
    private var free = false
    private var undo: State? = null

    private class State(val editor: Editor.Snapshot, val at: Int, val shown: Shown, val from: Int)

    private val math get() = m.set.view.math
    private val lay get() = Layout(!math)
    private val entry get() = log.getOrNull(at)

    override val status get() = plain(if (at >= 0) app.history && (at > 0 || log.size == 1) else app.history && log.isNotEmpty() && editor.empty, app.history && at >= 0 && at < log.size - 1, true, app.complex)
    override val value: Num? get() = (entry?.v as? NumV)?.n ?: (entry?.v as? PairV)?.let { Num(it.a) }
    override val qr: String? get() = entry?.let { e -> plainText(e.row) + "=" + lines(e).joinToString(" ") { plainText(it) } }

    private fun plainText(r: Row): String = r.nodes.joinToString("") { n ->
        when (n) {
            is Tok -> if (n.id.startsWith("e:")) "×10^" + n.id.substring(2) else n.id.substringAfter(':').replace(Ch.X, "x").replace(Ch.Y, "y").replace(Ch.E, "e").replace(Ch.I, "i").replace("⁻¹", "^-1")
            is Tmpl -> n.kind.name.lowercase() + n.slots.joinToString(",", "(", ")") { plainText(it) }
        }
    }

    fun undoItem() = Item("Undo") {
        m.closeMenus()
        undo?.let { u -> val now = state(); editor.restore(u.editor); at = minOf(u.at, log.size - 1); shown = u.shown; from = minOf(u.from, log.size); engOn = false; undo = now }
    }
    private fun state() = State(editor.snapshot(), at, shown, from)

    fun clearHistory() { log.clear(); at = -1; from = 0; keep = -1; undo = null }
    override fun ioChanged() { clearHistory(); start(); undo = null }

    private fun start(r: Row = Row(), end: Boolean = true) {
        editor = Editor(math, r); field = Draw.Field(editor)
        if (!end) editor.home()
        at = -1; engOn = false; free = false
        shown = Shown.AUTO
    }

    private fun reedit(end: Boolean = true) { val e = entry ?: return; val k = at; start(e.row.copy(), end); from = minOf(from, k).coerceAtLeast(0); keep = k }
    /** While an old entry is edited, the entries after it are not shown. */
    private var keep = -1

    override fun edit(f: (Editor) -> Unit): Boolean {
        undo = state()
        if (at >= 0) start()
        f(editor)
        return true
    }

    /** Begins a new line with [ids] after an answer of a matrix, or continues with Ans. */
    fun follow(name: String, k: Key, shift: Boolean) { start(); editor.type(name); Typing.typed(k, shift)?.invoke(editor) }
    fun clear() { start(); from = log.size; keep = -1 }
    /** Back to the expression after a result screen of its own. */
    fun again(r: Row) { start(r.copy()) }

    override fun key(k: Key, shift: Boolean) {
        if (engOn) {
            when (k) {
                Key.LEFT -> { if (engAt < 99) engAt += 3 }
                Key.RIGHT -> { if (engAt > -99) engAt -= 3 }
                Key.BACK, Key.OK, Key.AC -> engOn = false
                Key.VARIABLE -> m.push(VariableScreen(m))
                else -> {}
            }
            return
        }
        when (k) {
            Key.VARIABLE, Key.SETTINGS, Key.FUNCTION, Key.CATALOG -> { m.common(k, app::catalog); return }
            Key.TOOLS -> { app.tools(this); return }
            Key.FORMAT -> { formats(); return }
            else -> {}
        }
        if (k != Key.EXE || at < 0) undo = state()
        if (at >= 0) result(k, shift) else typing(k, shift)
    }

    private fun typing(k: Key, shift: Boolean) {
        when (k) {
            Key.EXE, Key.OK -> if (!editor.empty) execute(shift && k == Key.EXE)
            Key.AC -> clear()
            Key.BACK -> if (editor.empty) app.back()
            Key.UP -> if (!editor.vertical(true) && (editor.empty || keep >= 0) && app.history && log.isNotEmpty()) look(log.size - 1)
            else -> Typing.key(editor, k, shift)
        }
    }

    private fun result(k: Key, shift: Boolean) {
        val e = entry!!
        val wide = !free && lines(e).any { lay.row(it).w > Lcd.W - 1 }
        when (k) {
            Key.EXE, Key.OK -> if (shift && k == Key.EXE) { shown = Shown.DECIMAL } else if (shown != e.auto) { shown = e.auto; scroll = 0 } else { val r = e.row.copy(); start(r); execute(false) }
            Key.AC -> if (wide && !free) free = true else clear()
            Key.BACK -> if (wide && !free) free = true else reedit()
            Key.LEFT -> if (wide) scroll = maxOf(0, scroll - 11) else reedit()
            Key.RIGHT -> if (wide) scroll = minOf(widest(e) - 178, scroll + 11) else reedit(false)
            Key.PAGE_UP -> if (wide) scroll = 0 else if (app.history) look(0)
            Key.PAGE_DOWN -> if (wide) scroll = widest(e) - 178 else if (app.history) look(log.size - 1)
            Key.UP -> if (app.history && at > 0) look(at - 1)
            Key.DOWN -> if (app.history && at < log.size - 1) look(at + 1)
            Key.DEL -> if (!shift) reedit()
            else -> {
                val f = Typing.typed(k, shift) ?: return
                start(); from = if (math) log.size else from
                if (Typing.continues(k, shift)) editor.type("Ans")
                f(editor)
            }
        }
    }

    private fun widest(e: Entry) = lines(e).maxOf { lay.row(it).w }

    private fun look(i: Int) { at = i; shown = log[i].auto; scroll = 0; exprScroll = 0; free = false; from = minOf(from, i) }

    private fun execute(decimal: Boolean) {
        val r = editor.root
        val before = r.copy()
        Parser.bracketDivisors(r)
        val v = try { m.evaluate(r, m.env(app.complex, app::value, app::call)) } catch (x: CalcError) {
            val place = x.row
            m.error(x.kind) { if (place != null) editor.moveTo(place, x.index) else editor.end() }
            return
        } catch (_: Stopped) { editor.set(before); return }
        if (v is NumV) m.vars["Ans"] = v.n
        if (v is PairV) m.vars["Ans"] = Num(v.a)
        if (app.show(v, this)) return
        val line = !math
        val fraction = !line || r.any { it is Tok && it.id == "⌟" } && !r.any { it is Tok && (it.id == "." || it.id == "π") }
        val sexagesimal = r.any { it is Tok && it.id == "▫" } && v is NumV && v.n.isReal && m.format.sexaAllowed(v.n.re)
        if (keep >= 0) keep = -1
        log += Entry(r.copy(), v, fraction, if (sexagesimal) Shown.SEXA else Shown.AUTO)
        if (log.size > 60) { log.removeAt(0); from = maxOf(0, from - 1) }
        at = log.size - 1
        shown = if (decimal) Shown.DECIMAL else log[at].auto
        scroll = 0; exprScroll = 0; free = false; engOn = false
    }

    private fun formats() {
        val e = entry ?: return
        val c = m.format.choices(e.v, app.primes)
        if (c.isEmpty()) return
        val now = when (shown) { Shown.AUTO -> if (m.set.view.exact) Shown.STANDARD else Shown.DECIMAL; Shown.DECIMAL -> Shown.STANDARD; else -> Shown.STANDARD }
        m.push(MenuScreen(m, c.map { f ->
            Item(f.label) {
                m.closeMenus()
                undo = state()
                if (f == Shown.ENG) {
                    val x = (e.v as NumV).n.re
                    engAt = m.format.engExponent(x.v)
                    if (m.set.engineering && shown == Shown.AUTO && engAt != 0) engAt -= 3
                    engOn = true
                }
                shown = f; scroll = 0; free = false
            }
        }, c.indexOf(now).coerceAtLeast(0)))
    }

    private fun lines(e: Entry, how: Shown = if (e === entry) shown else e.auto): List<Row> =
        if (how == Shown.ENG) listOf(m.format.engineering((e.v as NumV).n.re, engAt, engOn && e === entry)) else m.format.lines(e.v, how, e.fractions)

    override fun draw(l: Lcd) = if (math) drawMath(l) else drawLines(l)

    /** A line that may be too long for the display, with the arrow that says so. */
    private fun wide(l: Lcd, box: Layout.RowBox, top: Int, shift: Int, solid: Boolean) {
        val more = box.w - shift > Lcd.W - 1
        Draw.line(l, box, 1, top, shift, if (shift > 0) 11 else 0, if (more) (if (solid) 179 else 178) else Lcd.W)
        val y = top + box.up + (if (solid) 3 else 1)
        if (more) l.picture(if (solid) Art.MORE_SOLID else Art.MORE, if (solid) 180 else 178, y)
        if (shift > 0) l.picture(if (solid) Art.MORE_SOLID_LEFT else Art.MORE_LEFT, 0, y)
    }

    private fun drawMath(l: Lcd) {
        val e = entry
        if (e == null) {
            field.draw(l, 1, 0, m.blink)
            if (editor.empty) hints(l)
            return
        }
        wide(l, lay.row(e.row), 0, exprScroll, false)
        for (r in lines(e)) {
            val b = lay.row(r)
            val top = 62 - b.up - b.down
            if (lay.row(e.row).let { it.up + it.down } > top) l.rect(0, top - 1, Lcd.W, Lcd.H, Lcd.WHITE)
            if (b.w > Lcd.W - 1 && !free) wide(l, b, top, scroll, true)
            else if (b.w > Lcd.W - 1) wide(l, b, top, 0, false)
            else Draw.line(l, b, Lcd.W + 1 - b.w, top)
        }
    }

    private fun hints(l: Lcd) = app.hint.let { h -> h.forEachIndexed { i, t -> l.text(t, 193 - 11 * t.length, 62 - 14 * (h.size - i) + 1) } }

    private fun drawLines(l: Lcd) {
        val small = m.set.smallFont && app.history
        val pitch = if (small) 10 else 14; val room = if (small) 6 else 4
        fun box(r: Row) = if (small) lay.small(r) else lay.row(r)
        class Line(val box: Layout.RowBox, val right: Boolean, val current: Boolean)
        val out = ArrayList<Line>()
        val last = if (at >= 0) at else if (keep >= 0) keep - 1 else log.size - 1
        for (i in from.coerceAtMost(last + 1)..last) {
            out += Line(box(log[i].row), false, false)
            lines(log[i]).forEach { out += Line(box(it), true, i == at) }
        }
        val edit = at < 0
        val seen = if (edit) room - 1 else room
        val top = out.drop(maxOf(0, if (out.size <= seen) 0 else out.size - seen).let { if (it % 2 == 1 && out.size % 2 == 0) it + 1 else it })
        top.forEachIndexed { i, x ->
            val y = i * pitch
            if (!x.right) wide(l, x.box, y, 0, false)
            else if (x.current && x.box.w > Lcd.W - 1 && !free) wide(l, x.box, y, scroll, true)
            else Draw.line(l, x.box, Lcd.W + 1 - x.box.w, y)
        }
        if (edit) {
            field.draw(l, 1, top.size * pitch, m.blink)
            if (editor.empty && top.isEmpty()) hints(l)
        }
    }
}
