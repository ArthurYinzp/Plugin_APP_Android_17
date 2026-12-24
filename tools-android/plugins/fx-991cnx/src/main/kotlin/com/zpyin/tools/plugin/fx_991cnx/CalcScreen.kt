package com.zpyin.tools.plugin.fx_991cnx

/** What a mode adds to the calculation screen. */
abstract class CalcApp(val m: Machine) {
    open val complex get() = false
    /** Whether ▲ reaches past calculations. */
    open val history get() = false
    /** CALC works here. */
    open val calc get() = false
    open val solve get() = false
    /** The OPTN menu. */
    abstract fun options(c: CalcScreen)
    open fun opened(c: CalcScreen) {}
    open fun value(id: String): Val? = null
    open fun call(id: String, v: List<Val>): Val? = null
    /** Shown at the lower right while nothing has been typed. */
    open val hint: List<String> get() = emptyList()
    /** Takes over the display of a result, as matrices do. */
    open fun show(v: Val, c: CalcScreen): Boolean = false
}

class Calculate(m: Machine) : CalcApp(m) {
    override val history get() = true
    override val calc get() = true
    override val solve get() = true
    override fun options(c: CalcScreen) = m.push(MenuScreen(m, listOf(Menus.common(m))))
}

class ComplexApp(m: Machine) : CalcApp(m) {
    override val complex get() = true
    override val history get() = true
    override val calc get() = true
    override fun options(c: CalcScreen) = m.push(MenuScreen(m, listOf(
        Page(listOf("辐角" to "Arg(", "共轭" to "Conjg(", "实部提取" to "ReP(", "虚部提取" to "ImP(").mapIndexed { i, (t, id) -> Item('1' + i, t, i) { m.type(id) } }),
        Page(listOf(Calc.POLAR, Calc.RECT).mapIndexed { i, t -> Item('1' + i, t, i) { m.type(t) } }),
        Menus.common(m),
    )))
}

/** Tokens that may end a calculation. */
object Calc {
    const val POLAR = "▸r∠θ"
    const val RECT = "▸a+b${Ch.I}"

    /** The variables of [r] that are not bound by ∫, Σ or d/dx, in the order they appear. */
    fun variables(r: Row): List<String> {
        val found = LinkedHashSet<String>()
        fun scan(x: Row, bound: Boolean) {
            // In linear input everything up to the first comma of these functions belongs to the bound x.
            var depth = 0; val inner = ArrayDeque<Int>()
            for (n in x.nodes) when (n) {
                is Tmpl -> n.slots.forEachIndexed { i, s -> scan(s, bound || inner.isNotEmpty() || i == 0 && n.kind in setOf(Kind.INT, Kind.SUM, Kind.DERIV)) }
                is Tok -> when {
                    n.id == "∫(" || n.id == "Σ(" || n.id == "d/d${Ch.X}(" -> { depth++; inner.addLast(depth) }
                    n.id.endsWith("(") -> depth++
                    n.id == ")" -> { if (inner.lastOrNull() == depth) inner.removeLast(); depth-- }
                    n.id == "," && inner.lastOrNull() == depth -> inner.removeLast()
                    n.id in Lex.VARS && !(n.id == Ch.X && (bound || inner.isNotEmpty())) -> found += n.id
                }
            }
        }
        scan(r, false)
        return found.toList()
    }

    /** Where the statements between colons begin and end. */
    fun statements(r: Row): List<IntRange> {
        val cuts = r.nodes.indices.filter { (r.nodes[it] as? Tok)?.id == ":" }
        return (listOf(-1) + cuts).zip(cuts + r.size) { a, b -> a + 1 until b }
    }
}

/** The screen where expressions are typed and results appear. */
class CalcScreen(m: Machine, val app: CalcApp) : Screen(m), Recalls {
    private class Entry(val row: Row, val v: Val, val fractions: Boolean, val auto: Shown, val polar: Boolean?, val decimal: Boolean)

    /** A calculation of several statements, or one that CALC repeats. */
    private class Program(val root: Row, val parts: List<IntRange>, val calc: Boolean) { var next = 0 }

    private var editor = Editor(m.set.view.math)
    private var field = Draw.Field(editor)
    private val log = ArrayList<Entry>()
    /** The entry whose result is shown, or −1 while typing. */
    private var at = -1
    private var shown = Shown.AUTO
    /** The exponent that ENG has reached. */
    private var engAt = 0
    /** The first entry linear input still shows above the current one. */
    private var from = 0
    private var scroll = 0
    private var exprScroll = 0
    /** AC was pressed on a wide result, so that ◀ and ▶ move the expression. */
    private var free = false
    private var undo: State? = null
    private var program: Program? = null

    private class State(val editor: Editor.Snapshot, val at: Int, val shown: Shown, val from: Int)

    private val math get() = m.set.view.math
    private val lay get() = Layout(!math)
    private val entry get() = log.getOrNull(at)
    private val sign: Char? get() = if (!app.complex) null else if (m.set.polar) '∠' else 'i'
    private val pausing get() = program?.let { it.next < it.parts.size } == true

    override val status get() = plain(
        app.history && (if (at >= 0) at > 0 || log.size == 1 else log.isNotEmpty()), app.history && at >= 0 && at < log.size - 1, sign, at >= 0 && pausing,
    )
    override fun opened() = app.opened(this)
    override val types get() = true
    override val storable get() = at >= 0 || !editor.empty || "Ans" in m.vars
    override val spoken get() = entry?.let { e -> speak(e.row) + " = " + lines(e).joinToString(" ") { it.label + speak(it.row) } } ?: speak(editor.root)

    private fun speak(r: Row): String = r.nodes.joinToString("") { n ->
        when (n) {
            is Tok -> if (n.id.startsWith("e:")) "×10^" + n.id.substring(2) else if (n.id == Ch.TEN) "×10^" else if (n.id == Ch.GAP) "" else if (n.id == Ch.BASE10) "10"
                else n.id.substringAfter(':').replace(Ch.X, "x").replace(Ch.Y, "y").replace(Ch.E, "e").replace(Ch.I, "i").replace("⁻¹", "^-1")
            is Tmpl -> n.kind.name.lowercase() + n.slots.joinToString(",", "(", ")") { speak(it) }
        }
    }

    private fun state() = State(editor.snapshot(), at, shown, from)
    private fun undo() {
        undo?.let { u -> val now = state(); editor = Editor(math); field = Draw.Field(editor); editor.restore(u.editor); at = minOf(u.at, log.size - 1); shown = u.shown; from = minOf(u.from, log.size); program = null; undo = now }
    }

    fun clearHistory() { log.clear(); at = -1; from = 0; keep = -1; undo = null; program = null }
    override fun ioChanged() { clearHistory(); start() }

    private fun start(r: Row = Row(), end: Boolean = true) {
        editor = Editor(math, r); field = Draw.Field(editor)
        if (!end) editor.home()
        at = -1; free = false; program = null
        shown = Shown.AUTO
    }

    /** While an old entry is edited, the entries after it are not shown. */
    private var keep = -1
    private fun reedit(end: Boolean = true) {
        val e = entry ?: return; val k = at
        val r = program?.root?.takeIf { k == log.size - 1 } ?: e.row
        start(r.copy(), end); from = minOf(from, k).coerceAtLeast(0); keep = k
    }

    override fun edit(f: (Editor) -> Unit): Boolean {
        undo = state()
        if (at >= 0) {
            fresh(); f(editor)
            // A command that acts on what stands before it takes the last result.
            if (!postfix(editor.root.nodes.firstOrNull())) return true
            start(); editor.type("Ans")
        }
        f(editor)
        return true
    }

    private fun postfix(n: Node?) = n is Tok && ("▸" in n.id || n.id in POSTFIX || n.id.length == 1 && n.id[0] in Ch.ENG)

    /** A new expression below the results that linear input still shows. */
    private fun fresh() { start(); if (math) from = log.size }

    /** Begins a line with the answer [name] of a matrix calculation and what [k] adds to it. */
    fun follow(name: String, k: Key, mod: Mod) { start(); editor.type(name); Typing.typed(k, mod)?.invoke(editor) }
    fun clear() { start(); from = log.size; keep = -1 }

    override fun recall(name: String) {
        undo = state()
        if (at >= 0) fresh()
        val alone = editor.empty
        editor.type(name)
        if (alone) execute(false)
    }

    override fun store(name: String) = finish(Ch.STORE, name)

    /** STO, M+ and M−: the calculation runs with [ids] behind it. */
    private fun finish(vararg ids: String) {
        undo = state()
        if (at >= 0) fresh()
        if (editor.empty) { if ("Ans" !in m.vars) return; editor.type("Ans") }
        editor.end()
        val n = editor.root.size
        editor.type(*ids)
        if (!execute(false)) taken = n
    }
    /** Where a store command begins that has to go when an error is corrected. */
    private var taken = -1

    override fun key(k: Key, mod: Mod) {
        if (k == Key.OPTN) { if (mod == Mod.NONE) app.options(this); return }
        if (k == Key.DEL && mod == Mod.ALPHA) { undo(); return }
        if (k == Key.MPLUS && mod != Mod.ALPHA) { finish(if (mod == Mod.SHIFT) "M−" else "M+"); return }
        if (k == Key.CALC && mod != Mod.ALPHA) { calc(mod == Mod.SHIFT); return }
        if (k != Key.EXE || at < 0) undo = state()
        if (at >= 0) result(k, mod) else typing(k, mod)
    }

    private fun typing(k: Key, mod: Mod) {
        when (k) {
            Key.EXE -> if (!editor.empty) execute(mod == Mod.SHIFT)
            Key.AC -> clear()
            Key.UP -> if (!editor.vertical(true) && app.history && log.isNotEmpty()) look(log.size - 1)
            else -> Typing.key(editor, k, mod, app.complex)
        }
    }

    private fun result(k: Key, mod: Mod) {
        val e = entry!!
        val width = lines(e).maxOfOrNull { wideOf(it) } ?: 0
        val wide = !free && width > Lcd.W - 1
        when {
            k == Key.EXE -> when {
                mod == Mod.SHIFT -> { shown = Shown.DECIMAL; scroll = 0 }
                pausing -> run()
                shown == Shown.PRIME -> { shown = e.auto; scroll = 0 }
                program?.calc == true -> prompt(program!!.root, false)
                else -> { start(e.row.copy()); execute(e.decimal) }
            }
            k == Key.AC -> if (wide) free = true else clear()
            k == Key.LEFT -> if (wide) scroll = maxOf(0, scroll - 11) else reedit()
            k == Key.RIGHT -> if (wide) scroll = minOf(width - 178, scroll + 11) else reedit(false)
            k == Key.UP -> if (app.history && at > 0) look(at - 1)
            k == Key.DOWN -> if (app.history && at < log.size - 1) look(at + 1)
            k == Key.DEL -> if (mod == Mod.NONE) reedit()
            k == Key.SD && mod != Mod.ALPHA -> turn(e, mod == Mod.SHIFT)
            k == Key.ENG && !app.complex -> engineering(e, mod == Mod.SHIFT)
            k == Key.DMS && mod == Mod.NONE -> real(e)?.let { if (m.format.sexaAllowed(it)) change(if (shown == Shown.SEXA) (if (e.auto == Shown.SEXA) Shown.DECIMAL else e.auto) else Shown.SEXA) }
            k == Key.DMS && mod == Mod.SHIFT -> if (app is Calculate) {
                val v = real(e) ?: return
                if (shown == Shown.PRIME) change(e.auto) else if (m.format.primeAllowed(v)) change(Shown.PRIME) else m.error(Err.MATH)
            }
            else -> {
                val f = Typing.typed(k, mod, app.complex) ?: return
                fresh()
                if (Typing.continues(k, mod)) editor.type("Ans")
                f(editor)
            }
        }
    }

    private fun real(e: Entry) = (e.v as? NumV)?.n?.takeIf { it.isReal }?.re
    private fun change(s: Shown) { shown = s; scroll = 0; free = false }

    /** S⇔D between the exact form and the decimal one, or with SHIFT between mixed and improper fractions. */
    private fun turn(e: Entry, shift: Boolean) {
        fun text(s: Shown) = lines(e, s).joinToString { it.label + it.row }
        val now = text(shown)
        if (shift) {
            val q = real(e)?.rat ?: return
            if (!m.format.fractionFits(q)) return
            change(if (now == text(Shown.IMPROPER)) Shown.MIXED else if (now == text(Shown.MIXED)) Shown.IMPROPER else if (m.set.mixed) Shown.IMPROPER else Shown.MIXED)
        } else change(if (now == text(Shown.DECIMAL)) Shown.STANDARD else Shown.DECIMAL)
    }

    private fun engineering(e: Entry, back: Boolean) {
        val x = real(e) ?: return
        engAt = when {
            shown == Shown.ENG -> engAt + if (back) 3 else -3
            m.set.engineering -> m.format.engExponent(x.v) + if (back) 3 else -3
            back -> (if (m.format.digits(x.v).second == null) 0 else m.format.engExponent(x.v)) + 3
            else -> m.format.engExponent(x.v)
        }.coerceIn(-99, 99)
        change(Shown.ENG)
    }

    private fun look(i: Int) { at = i; shown = log[i].auto; scroll = 0; exprScroll = 0; free = false; from = minOf(from, i); if (i != log.size - 1) program = null }

    // --- CALC and SOLVE ------------------------------------------------------------------------------------------

    private fun calc(solve: Boolean) {
        if (if (solve) !app.solve else !app.calc) return
        val r = if (at >= 0) program?.root ?: entry!!.row else editor.root
        if (r.size == 0) return
        prompt(r.copy(), solve)
    }

    private fun prompt(r: Row, solve: Boolean) {
        undo = state()
        start(r)
        val fail = { x: CalcError -> m.error(x.kind, { x.row?.let { editor.moveTo(it, x.index) } }, ::clear) }
        if (solve) {
            val s = try { Solver.sides(r) } catch (x: CalcError) { fail(x); return }
            val names = Calc.variables(r)
            if (names.isEmpty()) { m.error(Err.VARIABLE, {}, ::clear); return }
            m.push(PromptScreen(m, r, names, true) { n -> Solver.run(m, r, n, s, m.top) })
            return
        }
        val parts = Calc.statements(r)
        val names = parts.flatMap { p -> Calc.variables(Row(r.nodes.subList(if (assigned(r, p) != null) p.first + 2 else p.first, p.last + 1).toMutableList())) }.distinct()
        if (names.isEmpty()) execute(false, true) else m.push(PromptScreen(m, r, names, false) { m.pop(); execute(false, true) })
    }

    /** The variable on the left of "A=..." in the statement [p]. */
    private fun assigned(r: Row, p: IntRange): String? =
        if (p.last > p.first && (r.nodes[p.first + 1] as? Tok)?.id == "=") (r.nodes[p.first] as? Tok)?.id?.takeIf { it in Lex.VARS } else null

    // --- calculation ---------------------------------------------------------------------------------------------

    /** Runs what has been typed; false after an error. */
    private fun execute(decimal: Boolean, calc: Boolean = false): Boolean {
        taken = -1
        val r = editor.root
        Parser.bracketDivisors(r)
        program = Program(r, Calc.statements(r), calc)
        return run(decimal)
    }

    private fun run(decimal: Boolean = false): Boolean {
        val p = program!!
        val r = p.root; val span = p.parts[p.next]
        val v: Val; var polar: Boolean? = null
        try {
            var end = span.last + 1
            val name = if (p.calc) assigned(r, span) else null
            var target: String? = null; var sum = 0
            fun id(i: Int) = if (i in span) (r.nodes[i] as? Tok)?.id else null
            if (id(end - 2) == Ch.STORE && id(end - 1) in Lex.VARS) { target = id(end - 1); end -= 2 }
            else if (id(end - 1) == "M+") { sum = 1; end-- } else if (id(end - 1) == "M−") { sum = -1; end-- }
            if (app.complex && id(end - 1) == Calc.POLAR) { polar = true; end-- } else if (app.complex && id(end - 1) == Calc.RECT) { polar = false; end-- }
            v = m.evaluate(r, m.env(app.complex, app::value, app::call), if (name != null) span.first + 2 else span.first, end)
            if (v is Mat && (target != null || sum != 0)) throw CalcError(Err.SYNTAX, r, end)
            (target ?: name)?.let { m.vars[it] = v.num() }
            if (sum != 0) m.vars["M"] = if (sum > 0) m.variable("M") + v.num() else m.variable("M") - v.num()
        } catch (x: CalcError) {
            val place = x.row
            program = null
            at = -1
            if (editor.root !== r) { editor = Editor(math, r); field = Draw.Field(editor) }
            m.error(x.kind, {
                if (place != null) editor.moveTo(place, x.index) else editor.end()
                if (taken >= 0 && taken < editor.root.size) { val here = editor.row === editor.root; val i = editor.at; editor.cut(taken); if (here) editor.moveTo(editor.root, i) }
            }, ::clear)
            return false
        } catch (_: Stopped) { program = null; at = -1; if (editor.root !== r) { editor = Editor(math, r); field = Draw.Field(editor) }; m.error(Err.BREAK, {}, ::clear); return false }
        if (v !is Mat) m.vars["Ans"] = v.num()
        p.next++
        val row = if (p.parts.size == 1) r.copy() else Row(r.nodes.subList(span.first, span.last + 1).toMutableList()).copy()
        fun has(vararg ids: String) = row.any { it is Tok && it.id in ids }
        if (app.show(if (v is Mat && has(".")) Mat(v.rows, v.cols, v.a.map { it.plain() }, v.vector) else v, this)) return true
        // Linear input shows a fraction only when one was typed, and no decimal with it.
        val fraction = math || has("⌟") && !has(".", "π", Ch.TEN)
        val sexagesimal = has("▫") && v is NumV && v.n.isReal && m.format.sexaAllowed(v.n.re)
        // A changed calculation takes the place of the one it came from.
        if (keep >= 0) from = log.size
        keep = -1
        log += Entry(row, v, fraction, if (sexagesimal) Shown.SEXA else if (decimal) Shown.DECIMAL else Shown.AUTO, polar, decimal)
        if (log.size > 60) { log.removeAt(0); from = maxOf(0, from - 1) }
        at = log.size - 1
        change(log[at].auto); exprScroll = 0
        return true
    }

    // --- display -------------------------------------------------------------------------------------------------

    private fun lines(e: Entry, how: Shown = if (e === entry) shown else e.auto): List<Line> {
        val f = m.format
        if (how == Shown.ENG) return listOf(Line("", f.engineering((e.v as NumV).n.re, engAt)))
        f.polarOnce = e.polar
        try {
            val one = f.lines(e.v, how, e.fractions)
            // A complex number too wide for one line of the textbook display takes two.
            return if (math && e.v is NumV && !e.v.n.isReal && one.any { wideOf(it) > Lcd.W - 1 }) f.lines(e.v, how, e.fractions, true) else one
        } finally { f.polarOnce = null }
    }
    private fun wideOf(x: Line) = lay.row(x.row).w + (if (x.label.isEmpty()) 0 else 11 * x.label.length)

    override fun draw(l: Lcd) = if (math) drawMath(l) else drawLines(l)

    /** A line that may be too long for the display, with the arrow that says so. */
    private fun wide(l: Lcd, box: Layout.RowBox, top: Int, shift: Int, solid: Boolean) {
        val more = box.w - shift > Lcd.W - 1
        Draw.line(l, box, 1, top, shift, if (shift > 0) 11 else 0, Lcd.W)
        val y = top + box.up + 2
        if (more) l.rect(181, y - 2, Lcd.W - 181, 14, Lcd.WHITE)
        if (more) l.picture(if (solid) Art.MORE_SOLID else Art.MORE, 180, y)
        if (shift > 0) l.picture(if (solid) Art.MORE_SOLID_LEFT else Art.MORE_LEFT, 0, y)
    }

    private fun drawMath(l: Lcd) {
        val e = entry
        if (e == null) {
            field.draw(l, 1, 0, m.blink)
            if (editor.empty) hints(l)
            return
        }
        val expr = lay.row(e.row)
        wide(l, expr, 0, exprScroll, false)
        val out = lines(e).map { lay.row(it.row) }
        var top = 62 - out.sumOf { it.up + it.down } - (out.size - 1)
        if (expr.up + expr.down > top) (Lcd.W - 2 - out.maxOf { it.w }).coerceAtLeast(0).let { l.rect(it, top - 1, Lcd.W - it, Lcd.H, Lcd.WHITE) }
        for (b in out) {
            if (b.w > Lcd.W - 1 && !free) wide(l, b, top, scroll, true) else if (b.w > Lcd.W - 1) wide(l, b, top, 0, false) else Draw.line(l, b, Lcd.W + 1 - b.w, top)
            top += b.up + b.down + 1
        }
    }

    private fun hints(l: Lcd) = app.hint.map(m::say).let { h -> h.forEachIndexed { i, t -> Draw.right(l, t, 49 - 14 * (h.size - 1 - i)) } }

    private fun drawLines(l: Lcd) {
        val small = m.set.smallFont && app.history
        val pitch = if (small) 10 else 14; val room = if (small) 6 else 4
        val out = ArrayList<(Int) -> Unit>()
        val last = if (at >= 0) at else if (keep >= 0) keep - 1 else log.size - 1
        for (i in from.coerceAtMost(last + 1)..last) {
            val w = Wrapped(log[i].row, small)
            for (k in 0 until w.size) out += { y -> w.draw(l, k, y) }
            for (x in lines(log[i])) out += { y ->
                val b = if (small) lay.small(x.row) else lay.row(x.row)
                l.text(x.label, 1, y, if (small) Glyphs.MID else Glyphs.BIG)
                Draw.line(l, b, Lcd.W + 1 - b.w, y)
            }
        }
        var first = maxOf(0, out.size - room)
        if (at < 0) {
            val w = Wrapped(editor.root, small)
            val c = editor.caret(m.blink); val (line, col) = w.place(c.index)
            val here = out.size + line
            for (k in 0 until w.size) out += { y -> w.draw(l, k, y); if (k == line) w.caret(l, c, y, col) }
            first = maxOf(0, out.size - room).coerceAtMost(here)
            if (editor.empty && out.size == 1) hints(l)
        }
        for (i in first until minOf(out.size, first + room)) out[i]((i - first) * pitch)
    }

    private companion object { val POSTFIX = setOf("!", "%", "°", "ʳ", "ᵍ", "∠", "•") }
}

/** CALC and SOLVE ask for the values of the variables in [names], one at a time at the bottom. */
class PromptScreen(m: Machine, private val expr: Row, private val names: List<String>, private val solve: Boolean, private val go: (String) -> Unit) : Screen(m) {
    private var at = 0
    private var field: Draw.Field? = null
    private val box = if (m.set.view.math) Layout().row(expr) else null
    override val status get() = plain()
    override val types get() = true
    override fun edit(f: (Editor) -> Unit): Boolean { f((field ?: Draw.Field(Editor(false, limit = 99)).also { field = it }).editor); return true }
    override fun key(k: Key, mod: Mod) {
        val e = field?.editor
        when {
            k == Key.AC -> { m.pop(); (m.top as? CalcScreen)?.clear() }
            k == Key.EXE && e != null -> {
                if (e.empty) { field = null; return }
                try { m.vars[names[at]] = m.evaluate(e.root, m.env(m.app == App.COMPLEX)).num() } catch (x: CalcError) { m.error(x.kind, { x.row?.let { e.moveTo(it, x.index) } }) { field = null }; return } catch (_: Stopped) { return }
                field = null
                if (!solve && at < names.size - 1) at++
            }
            k == Key.EXE -> if (!solve && at < names.size - 1) at++ else go(names[at])
            e != null -> Typing.key(e, k, mod, m.app == App.COMPLEX)
            k == Key.UP -> if (at > 0) at--
            k == Key.DOWN -> if (at < names.size - 1) at++
            k == Key.DEL -> {}
            else -> Typing.typed(k, mod, m.app == App.COMPLEX)?.let { edit(it) }
        }
    }
    override fun draw(l: Lcd) {
        Above.expression(l, m, expr, box)
        l.rect(0, 48, Lcd.W, 15, Lcd.WHITE)
        l.text("${names[at]} =", 1, 49)
        val f = field
        if (f != null) { f.draw(l, 34, 49, m.blink, 34); return }
        Draw.value(l, m.flat.lines(m.variable(names[at]).let { NumV(it) }, Shown.DECIMAL, split = false)[0].row, 34, 49)
        l.invert(0, 49, Lcd.W, 14)
    }
    override val spoken get() = "${names[at]} ="
}

/** Drawing the expression above the prompts of CALC and SOLVE. */
object Above {
    fun expression(l: Lcd, m: Machine, r: Row, box: Layout.RowBox?) {
        if (box == null) { val w = Wrapped(r); for (k in 0 until minOf(3, w.size)) w.draw(l, k, 14 * k); return }
        val more = box.w > Lcd.W - 1
        Draw.line(l, box, 1, 0, right = if (more) 181 else Lcd.W)
        if (more) l.picture(Art.MORE, 180, box.up + 2)
    }
}
