package com.zpyin.tools.plugin.fx_991cw

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext

/** Roots of polynomials with exact results where the calculator shows them. */
object Poly {
    private val mc = MathContext(40)

    /** Roots of a₀xⁿ + … + aₙ: the real ones from large to small, then pairs of complex ones. */
    fun roots(a: List<Real>): List<Num> {
        val real = ArrayList<Real>(); val complex = ArrayList<Num>()
        var p = a
        // Rational roots are divided out exactly; what is left may be a quadratic with exact roots.
        while (p.size > 3) {
            val q = numeric(p).filter { it.isReal }.firstNotNullOfOrNull { z -> rational(p, z.re.v) } ?: break
            real += q; p = divide(p, q)
        }
        if (p.size == 3) {
            val (x, y, z) = p
            val d = y * y - Real.of(4) * x * z; val t = Real.of(2) * x
            when {
                d.sign > 0 -> { val s = Fn.sqrt(d); real += (-y + s) / t; real += (-y - s) / t }
                d.sign == 0 -> real += -y / t
                else -> { val s = Fn.sqrt(-d) / t; complex += Num(-y / t, s); complex += Num(-y / t, -s) }
            }
            if (a.size == 3) return real.map { Num(it) } + complex
        } else numeric(p).forEach { if (it.isReal) real += it.re else complex += it }
        val out = ArrayList<Num>()
        for (r in real.sortedWith { m, n -> n.v.compareTo(m.v) }) if (out.none { (it.re.v - r.v).abs() <= r.v.abs().max(BigDecimal.ONE).multiply(BigDecimal("1e-9")) }) out += Num(r)
        for (z in complex.sortedWith(compareByDescending<Num> { it.re.v.round(MathContext(8)) }.thenByDescending { it.im.v })) out += z
        return out
    }

    fun at(p: List<Real>, x: Real): Real { var s = p[0]; for (k in 1 until p.size) s = s * x + p[k]; return s }

    private fun divide(p: List<Real>, r: Real): List<Real> { val q = ArrayList<Real>(); var s = Real.ZERO; for (k in 0 until p.size - 1) { s = s * r + p[k]; q += s }; return q }

    /** A fraction near [v] at which [p] is exactly zero. */
    private fun rational(p: List<Real>, v: BigDecimal): Real? {
        var x = v; var h0 = BigInteger.ZERO; var h1 = BigInteger.ONE; var k0 = BigInteger.ONE; var k1 = BigInteger.ZERO
        repeat(12) {
            val f = x.setScale(0, java.math.RoundingMode.FLOOR).toBigInteger()
            val h = f * h1 + h0; val k = f * k1 + k0
            h0 = h1; h1 = h; k0 = k1; k1 = k
            if (k.bitLength() > 34) return null
            val c = Real.of(Rat.of(h, k))
            if (c.ex != null && at(p, c).let { it.isZero }) return c
            val rest = x.subtract(BigDecimal(f))
            if (rest.abs() < BigDecimal("1e-15")) return null
            x = BigDecimal.ONE.divide(rest, mc)
        }
        return null
    }

    /** All roots by the Durand-Kerner method, then Newton steps in long arithmetic. */
    private fun numeric(p: List<Real>): List<Num> {
        val n = p.size - 1
        val a = p.map { it.v.divide(p[0].v, mc) }
        val d = a.map { it.toDouble() }
        val radius = 1 + d.drop(1).maxOf { Math.abs(it) }
        val re = DoubleArray(n) { Math.cos(0.4 + 2 * Math.PI * it / n) * radius * 0.6 }; val im = DoubleArray(n) { Math.sin(0.4 + 2 * Math.PI * it / n) * radius * 0.6 }
        repeat(600) {
            for (i in 0 until n) {
                var x = 1.0; var y = 0.0
                for (k in 1..n) { val t = x * re[i] - y * im[i] + d[k]; y = x * im[i] + y * re[i]; x = t }
                var u = 1.0; var w = 0.0
                for (j in 0 until n) if (j != i) { val s = re[i] - re[j]; val t = im[i] - im[j]; val o = u * s - w * t; w = u * t + w * s; u = o }
                val q = u * u + w * w
                if (q == 0.0) { re[i] += 1e-7; continue }
                re[i] -= (x * u + y * w) / q; im[i] -= (y * u - x * w) / q
            }
        }
        return (0 until n).map { i -> polish(a, BigDecimal(re[i]), BigDecimal(im[i])) }
    }

    private fun polish(a: List<BigDecimal>, x0: BigDecimal, y0: BigDecimal): Num {
        var x = x0; var y = y0
        repeat(8) {
            var pr = a[0]; var pi = BigDecimal.ZERO; var qr = BigDecimal.ZERO; var qi = BigDecimal.ZERO
            for (k in 1 until a.size) {
                val r = qr.multiply(x).subtract(qi.multiply(y)).add(pr).round(mc); qi = qr.multiply(y).add(qi.multiply(x)).add(pi).round(mc); qr = r
                val s = pr.multiply(x).subtract(pi.multiply(y)).add(a[k]).round(mc); pi = pr.multiply(y).add(pi.multiply(x)).round(mc); pr = s
            }
            val n = qr.multiply(qr).add(qi.multiply(qi))
            if (n.signum() == 0) return@repeat
            val dx = pr.multiply(qr).add(pi.multiply(qi)).divide(n, mc); val dy = pi.multiply(qr).subtract(pr.multiply(qi)).divide(n, mc)
            if (dx.abs().max(dy.abs()) > BigDecimal("0.01").multiply(BigDecimal.ONE.max(x.abs()).max(y.abs()))) return@repeat
            x = x.subtract(dx).round(mc); y = y.subtract(dy).round(mc)
        }
        val size = x.abs().max(y.abs())
        fun clean(v: BigDecimal) = if (v.abs() <= size.multiply(BigDecimal("1e-9"))) Real.ZERO else Real.approx(v)
        return Num(clean(x), clean(y))
    }
}

/** An editor of coefficients in up to four columns; columns that do not fit are scrolled. */
abstract class CoefScreen(m: Machine) : GridScreen(m) {
    override val functions get() = false
    override val wraps get() = true
    protected var left = 0
    abstract val v: Array<Array<Real>>
    override val rows get() = v.size
    override val cols get() = v[0].size
    override fun cell(r: Int, c: Int) = v[r][c]
    override fun put(v: Real) { this.v[r][c] = v }
    override fun next() { if (c < cols - 1) c++ else if (r < rows - 1) { r++; c = 0 } }
    override fun clear() { for (a in v) a.fill(Real.ZERO); r = 0; c = 0 }
    override fun back() = m.pop()

    /** The name after the value of column [k]. */
    abstract fun name(k: Int): String
    /** The sign before column [k] is part of the display except before the first and after "=". */
    open fun signed(k: Int) = k > 0

    protected fun grid(l: Lcd, top: Int, pitch: Int, brace: Boolean) {
        if (c < left) left = c
        if (c > left + 2) left = c - 2
        for (i in 0 until rows) {
            val y = top + pitch * i
            for (s in 0 until minOf(3, cols - left)) {
                val k = left + s
                val x = v[i][k]
                val minus = signed(k) && x.sign < 0
                val t = Layout(true).small(m.flat.cell(if (signed(k)) x.v.abs() else x.v, 6))
                t.draw(Pen(l, null, false), END[s] - t.w, y)
                if (signed(k)) l.text(if (minus) "−" else "+", SIGN[s], y, Glyphs.MID)
                val t1 = name(k).removeSuffix("=")
                if (t1 == "z") l.picture(Z, END[s], y + 2) else l.text(t1, END[s], y, Glyphs.MID)
                if (s < 2 && name(k).endsWith("=")) l.text("=", END[s] + 7, y, Glyphs.MID)
                if (i == r && k == c) { val from = if (signed(k) && s > 0) SIGN[s] - 1 else if (s == 2) 126 else END[s] - 43; l.invert(from, y, END[s] - 1 - from, 10) }
            }
        }
        if (brace && left == 0) brace(l, top, pitch * (rows - 1) + 10)
    }

    private fun brace(l: Lcd, y: Int, h: Int) {
        l.rect(6, y, 2, 1); l.rect(5, y + 1, 2, 1); l.rect(4, y + 2, 2, h - 4); l.rect(5, y + h - 2, 2, 1); l.rect(6, y + h - 1, 2, 1)
        val c = y + h / 2 - 2
        l.rect(3, c, 3, 3); l.rect(5, c, 1, 1); l.set(2, c + 1, Lcd.BLACK)
        l.set(5, c + 1, Lcd.WHITE)
    }

    companion object { private val Z = arrayOf("#####", "....#", "...#", "..#", ".#", "#", "#####"); val END = intArrayOf(52, 114, 176); val SIGN = intArrayOf(10, 65, 127) }
}

/** The solutions one after another, moved through with ▼ and ▲. */
class Solutions(m: Machine, private val all: List<Item>, private val complex: Boolean) : Screen(m) {
    /** [title] above, [name] on the next line and the value at the bottom; a message when [v] is null. */
    class Item(val title: String?, val name: String, val v: Num?)
    private var i = 0
    private var shown = Shown.AUTO
    override val status get() = plain(i > 0, i < all.size - 1, true, complex)
    override val value get() = all[i].v
    override fun key(k: Key, shift: Boolean) {
        when (k) {
            Key.DOWN, Key.EXE, Key.OK -> if (i < all.size - 1) { i++; shown = Shown.AUTO } else if (k != Key.DOWN) m.pop()
            Key.UP -> if (i > 0) { i--; shown = Shown.AUTO }
            Key.BACK -> if (i > 0) { i--; shown = Shown.AUTO } else m.pop()
            Key.AC -> m.pop()
            Key.VARIABLE -> m.push(VariableScreen(m))
            Key.SETTINGS -> m.push(Menus.settings(m))
            Key.FORMAT -> all[i].v?.let { v ->
                m.push(MenuScreen(m, m.format.choices(NumV(v), false).filter { it != Shown.ENG }.map { f -> Item(f.label) { m.closeMenus(); shown = f } }))
            }
            else -> {}
        }
    }
    private fun Item(label: String, action: () -> Unit) = com.zpyin.tools.plugin.fx_991cw.Item(label, action = action)
    override fun draw(l: Lcd) {
        val s = all[i]
        var y = 0
        s.title?.let { l.text(it, 1, 0); y = 14 }
        l.text(s.name, 1, y)
        val v = s.v ?: return
        var t = 62
        for (r in m.format.lines(NumV(v), shown).asReversed()) { val b = Layout(!m.set.view.math).row(r); t -= b.down; b.draw(Pen(l, null, false), Lcd.W + 1 - b.w, t); t -= b.up + 1 }
    }
}

object Equations {
    val POLYNOMIALS = listOf("ax²+bx+c", "ax³+bx²+cx+d", "ax⁴+bx³+cx²+dx+e")

    fun start(m: Machine): Screen = MenuScreen(m, listOf(
        Item("Simul Equation") { m.push(MenuScreen(m, (2..4).map { n -> Item("$n Unknowns") { m.push(Simultaneous(m, n)) } }, inApp = true)) },
        Item("Polynomial") { m.push(MenuScreen(m, (2..4).map { n -> Item(POLYNOMIALS[n - 2]) { m.push(Polynomial(m, n)) } }, inApp = true)) },
        Item("Solver") { m.push(SolverScreen(m)) },
    ), onBack = {}, inApp = true)
}

class Simultaneous(m: Machine, private val n: Int) : CoefScreen(m) {
    override val v = Array(n) { Array(n + 1) { Real.ZERO } }
    private val names = listOf("x", "y", "z", "t").take(n)
    override fun name(k: Int) = when { k == n -> ""; k == n - 1 -> names[k] + "="; else -> names[k] }
    override fun signed(k: Int) = k in 1 until n
    override fun enter(k: Key) {
        when (val s = Ops.solve(v.map { it.toList() })) {
            is Ops.Linear.One -> m.push(Solutions(m, names.mapIndexed { i, t -> Solutions.Item(null, "$t=", Num(s.x[i])) }, false))
            Ops.Linear.None -> m.push(MessageScreen(m, listOf("No Solution"), plain()))
            Ops.Linear.Many -> m.push(MessageScreen(m, listOf("Infinite", "Solution"), plain()))
        }
    }
    override fun draw(l: Lcd) {
        if (n < 4) grid(l, 2, 12, true) else grid(l, 0, 12, true)
        bottom(l)
    }
}

class Polynomial(m: Machine, private val n: Int) : CoefScreen(m) {
    override val v = arrayOf(Array(n + 1) { Real.ZERO })
    private val title = Equations.POLYNOMIALS[n - 2]
    override val status get() = plain(complex = m.memory.complexRoots)
    override fun name(k: Int) = when (n - k) { 0 -> ""; 1 -> "x"; 2 -> "x²"; 3 -> "x³"; else -> "x⁴" }
    override fun tools() = m.push(MenuScreen(m, listOf(Item("Complex Roots", true) { Menus.onOff(m, { m.memory.complexRoots }) { m.memory.complexRoots = it } })))
    override fun enter(k: Key) {
        val a = v[0].toList()
        if (a[0].isZero) { m.error(Err.MATH); return }
        val all = try { Poly.roots(a) } catch (e: CalcError) { m.error(e.kind); return }
        val roots = if (m.memory.complexRoots) all else all.filter { it.isReal }
        val out = ArrayList<Solutions.Item>()
        if (roots.isEmpty()) out += Solutions.Item("$title=0", "No Real Roots", null)
        roots.forEachIndexed { i, z -> out += Solutions.Item("$title=0", if (roots.size == 1) "x=" else "x${SUB[i]}=", z) }
        fun extreme(name: String, x: Real) { val t = "$name of y=$title"; out += Solutions.Item(t, "x=", Num(x)); out += Solutions.Item(t, "y=", Num(Poly.at(a, x))) }
        if (n == 2) extreme(if (a[0].sign > 0) "Min" else "Max", -a[1] / (Real.of(2) * a[0]))
        if (n == 3) {
            val d = Poly.roots(listOf(Real.of(3) * a[0], Real.of(2) * a[1], a[2])).filter { it.isReal }
            if (d.size < 2) out += Solutions.Item(null, "No Local Max/Min", null)
            // The second derivative 6ax + 2b tells the two apart.
            else for (z in d) extreme(if ((Real.of(6) * a[0] * z.re + Real.of(2) * a[1]).sign > 0) "LocalMin" else "LocalMax", z.re)
        }
        m.push(Solutions(m, out, m.memory.complexRoots))
    }
    override fun draw(l: Lcd) { l.text(title, 1, 0, Glyphs.MID); grid(l, 14, 12, false); bottom(l) }
    companion object { val SUB = listOf("1", "2", "3", "4").map { Ch.sub(it) } }
}

object Inequalities {
    val SIGNS = listOf(">", "<", "≥", "≤")
    fun start(m: Machine): Screen = MenuScreen(m, (2..4).map { n ->
        Item(Equations.POLYNOMIALS[n - 2]) { m.push(MenuScreen(m, SIGNS.map { s -> Item(Equations.POLYNOMIALS[n - 2] + s + "0") { m.push(Inequality(m, n, s)) } }, inApp = true)) }
    }, onBack = {}, inApp = true)
}

class Inequality(m: Machine, private val n: Int, private val sign: String) : CoefScreen(m) {
    override val v = arrayOf(Array(n + 1) { Real.ZERO })
    private val title = Equations.POLYNOMIALS[n - 2] + sign + "0"
    override fun name(k: Int) = when (n - k) { 0 -> ""; 1 -> "x"; 2 -> "x²"; 3 -> "x³"; else -> "x⁴" }

    override fun enter(k: Key) {
        val a = v[0].toList()
        if (a[0].isZero) { m.error(Err.MATH); return }
        val roots = try { Poly.roots(a).filter { it.isReal }.map { it.re }.sortedWith { x, y -> x.v.compareTo(y.v) } } catch (e: CalcError) { m.error(e.kind); return }
        val open = sign == ">" || sign == "<"
        val want = if (sign == ">" || sign == "≥") 1 else -1
        // The sign on each stretch between neighbouring roots.
        val holds = (0..roots.size).map { i ->
            val x = when {
                roots.isEmpty() -> Real.ZERO
                i == 0 -> roots[0] - Real.ONE - roots[0].abs(); i == roots.size -> roots.last() + Real.ONE + roots.last().abs()
                else -> (roots[i - 1] + roots[i]) / Real.of(2)
            }
            Poly.at(a, x).sign == want
        }
        val rel = if (open) "<" else "≤"
        // Each part is written once with letters and once with values.
        val parts = ArrayList<(List<Row>) -> Row>(); val bounds = ArrayList<Real>()
        fun text(vararg p: Any): (List<Row>) -> Row = { b -> Row(p.flatMapTo(mutableListOf<Node>()) { if (it is Int) b[it].nodes else (it as String).map { c -> Tok(c.toString()) } }) }
        fun bound(x: Real): Int { bounds += x; return bounds.size - 1 }
        var i = 0
        while (i <= roots.size) {
            if (!holds[i]) {
                if (!open && i < roots.size && !holds[i + 1]) parts += text("x=", bound(roots[i]))
                i++; continue
            }
            var j = i
            while (!open && j < roots.size && holds[j + 1]) j++
            when {
                i == 0 && j == roots.size -> {}
                i == 0 -> parts += text("x$rel", bound(roots[j]))
                j == roots.size -> parts += text(bound(roots[i - 1]), "${rel}x")
                else -> parts += text(bound(roots[i - 1]), "${rel}x$rel", bound(roots[j]))
            }
            i = j + 1
        }
        if (parts.isEmpty()) { m.push(MessageScreen(m, if (holds.any { it }) listOf("All Real", "Numbers") else listOf("No Solution"), plain())); return }
        m.push(Result(m, parts, bounds))
    }

    override fun draw(l: Lcd) {
        l.text(title, 1, 0, Glyphs.MID)
        grid(l, 14, 12, false)
        if (left + 3 >= cols) { l.text(sign, 178, 14, Glyphs.MID); l.text("0", 186, 14, Glyphs.MID) }
        bottom(l)
    }

    private class Result(m: Machine, private val parts: List<(List<Row>) -> Row>, private val bounds: List<Real>) : Screen(m) {
        private var scroll = 0
        override val status get() = plain()
        private fun join(b: List<Row>) = Row(parts.flatMapIndexedTo(mutableListOf()) { i, p -> (if (i > 0) listOf<Node>(Tok(m.format.comma)) else emptyList()) + p(b).nodes })
        private fun letters() = join(bounds.indices.map { Row.of("abcdef"[it].toString()) })
        override fun key(k: Key, shift: Boolean) {
            when (k) {
                Key.BACK, Key.AC, Key.EXE, Key.OK -> m.pop()
                Key.RIGHT -> scroll += 11
                Key.LEFT -> scroll = maxOf(0, scroll - 11)
                Key.SETTINGS -> m.push(Menus.settings(m))
                else -> {}
            }
        }
        override fun draw(l: Lcd) {
            if (m.set.view == Io.MATH_MATH) {
                val lay = Layout()
                lay.row(letters()).draw(Pen(l, null, false), 1, 0)
                val b = lay.row(join(bounds.map { m.format.one(it) }))
                val wide = b.w - (Lcd.W - 1)
                scroll = scroll.coerceIn(0, maxOf(0, wide + 12))
                val t = 62 - b.down
                if (wide <= 0) b.draw(Pen(l, null, false), Lcd.W + 1 - b.w, t) else {
                    val more = b.w - scroll > Lcd.W - 1
                    Draw.line(l, b, 1, t - b.up, scroll, if (scroll > 0) 11 else 0, if (more) 179 else Lcd.W)
                    if (more) l.picture(Art.MORE_SOLID, 180, t + 3)
                    if (scroll > 0) l.picture(Art.MORE_SOLID_LEFT, 0, t + 3)
                }
            } else {
                val lay = Layout(true)
                lay.small(letters()).draw(Pen(l, null, false), 0, 0)
                bounds.forEachIndexed { i, x ->
                    l.text("abcdef"[i] + "=", 0, 12 + 12 * i, Glyphs.MID)
                    val b = lay.small(m.format.one(x)); b.draw(Pen(l, null, false), Lcd.W - b.w, 12 + 12 * i)
                }
            }
        }
    }
}

/** The equation of Solver; EXE goes on to the variable and its first value. */
class SolverScreen(m: Machine) : Screen(m) {
    private var field = Draw.Field(Editor(m.set.view.math))
    override val status get() = plain()
    override fun ioChanged() { field = Draw.Field(Editor(m.set.view.math)) }
    override fun edit(f: (Editor) -> Unit): Boolean { f(field.editor); return true }
    override fun draw(l: Lcd) = field.draw(l, 1, 0, m.blink)
    override fun key(k: Key, shift: Boolean) {
        val e = field.editor
        when (k) {
            Key.EXE, Key.OK -> if (!e.empty) solve(e)
            Key.AC -> e.set(Row())
            Key.BACK -> m.pop()
            Key.VARIABLE, Key.SETTINGS, Key.FUNCTION, Key.CATALOG -> m.common(k, { Menus.catalog(m, listOf(Item("Equation", true) { m.push(MenuScreen(m, listOf(Item("=") { m.type("=") }))) })) })
            else -> if (!Typing.key(e, k, shift)) { if (k == Key.UP) e.home() else if (k == Key.DOWN) e.end() }
        }
    }

    private fun solve(e: Editor) {
        val r = e.root
        val at = r.nodes.indexOfFirst { (it as? Tok)?.id == "=" }
        val sides = try {
            if (at < 0) listOf(Parser(r).parse()) else listOf(Parser(r, 0, at).parse(), Parser(r, at + 1).parse())
        } catch (x: CalcError) { m.error(x.kind) { x.row?.let { e.moveTo(it, x.index) } }; return }
        val found = HashSet<String>()
        fun scan(x: Row, bound: Boolean) {
            x.nodes.forEach { n ->
                if (n is Tok) { if (n.id in Lex.VARS && !(bound && n.id == Ch.X)) found += n.id; if (n.id == "f(" || n.id == "g(") m.defined[n.id]?.let { scan(it, true) } }
                else if (n is Tmpl) n.slots.forEachIndexed { i, s -> scan(s, bound || i == 0 && n.kind in setOf(Kind.INT, Kind.SUM, Kind.DERIV)) }
            }
        }
        scan(r, false)
        val names = Lex.VARS.filter { it in found }
        if (names.isEmpty()) { m.error(Err.VARIABLE); return }
        val first = listOf(Ch.X, Ch.Y, "z").firstOrNull { it in names } ?: names[0]
        m.push(MenuScreen(m, names.map { n -> Item(n) { start(n, sides) } }, names.indexOf(first), "Solve Target", inApp = true))
    }

    private fun start(n: String, sides: List<Ev>) {
        m.push(object : ParamScreen(m, listOf("Enter Initial", "Value"), listOf(
            Param("$n =", { m.flat.one(m.variable(n).re, Shown.DECIMAL) }, set = { m.vars[n] = Num(m.evaluateReal(it)) }),
        ), "Execute", wide = true, go = { run(n, sides, m.variable(n).re) }) {
            override val value: Num get() = m.variable(n)
        })
    }

    private fun run(n: String, sides: List<Ev>, x0: Real) {
        val keep = m.variable(n)
        val env = m.env()
        fun f(x: BigDecimal): BigDecimal {
            env.tick()
            m.vars[n] = Num(Real.approx(x))
            val a = sides[0].ev(env).real().v
            return if (sides.size == 1) a else Dec.sub(a, sides[1].ev(env).real().v)
        }
        try {
            var x = x0.v
            var y = f(x)
            var good = y.signum() == 0
            var steps = 0
            while (!good && steps++ < 60) {
                val h = x.abs().max(BigDecimal.ONE).multiply(BigDecimal("1e-8"))
                val slope = f(x.add(h)).subtract(f(x.subtract(h))).divide(h.multiply(BigDecimal(2)), Dec.MC)
                if (slope.signum() == 0) { x = x.add(x.abs().max(BigDecimal.ONE).multiply(BigDecimal("0.1"))); y = f(x); continue }
                var step = y.divide(slope, Dec.MC)
                var next: BigDecimal? = null; var fy: BigDecimal? = null
                // Shorter steps when the full one leaves the domain.
                for (k in 0 until 30) {
                    try { next = Dec.fit(x.subtract(step)); fy = f(next); break } catch (_: CalcError) { step = step.divide(BigDecimal(2)); next = null }
                }
                if (next == null || fy == null) throw CalcError(Err.CANNOT_SOLVE)
                val moved = next.subtract(x).abs()
                x = next; y = fy
                good = y.signum() == 0 || moved <= x.abs().multiply(BigDecimal("1e-20")) || moved <= BigDecimal("1e-30")
            }
            // Rounding noise of the last digits is not shown.
            val nice = x.round(MathContext(14)).stripTrailingZeros()
            if (good) { val t = f(nice); if (t.abs() <= y.abs() || t.signum() == 0) { x = nice; y = t } }
            m.vars[n] = Num(Real.approx(x))
            m.push(SolverResult(m, n, x, y, good, { run(n, sides, Real.approx(x)) }, this))
        } catch (e: CalcError) {
            m.vars[n] = keep; m.error(if (e.kind == Err.MATH) Err.CANNOT_SOLVE else e.kind)
        } catch (_: Stopped) { m.vars[n] = keep }
    }
}

class SolverResult(m: Machine, private val n: String, private val x: BigDecimal, private val rest: BigDecimal, private val good: Boolean, private val more: () -> Unit, private val home: Screen) : Screen(m) {
    private var at = 0
    override val status get() = plain()
    override val value get() = Num(Real.approx(x))
    override fun key(k: Key, shift: Boolean) {
        when (k) {
            Key.UP, Key.DOWN -> if (!good) at = 1 - at
            Key.EXE, Key.OK -> if (good) m.backTo(home) else if (at == 0) { m.stack.removeLast(); more() } else m.backTo(home)
            Key.AC -> m.backTo(home)
            // Back over the initial value to the list of variables.
            Key.BACK -> { m.pop(); m.pop() }
            Key.VARIABLE -> m.push(VariableScreen(m))
            else -> {}
        }
    }
    override fun draw(l: Lcd) {
        val lay = Layout(true)
        l.text("$n=", 1, 0); l.text("L−R=", 1, 14)
        listOf(x, rest).forEachIndexed { i, v -> val b = lay.row(m.flat.one(Real.approx(v), Shown.DECIMAL)); b.draw(Pen(l, null, false), Lcd.W + 1 - b.w, 14 * i) }
        if (!good) { Draw.menuRow(l, 2, "Continue", at == 0); Draw.menuRow(l, 3, "Exit", at == 1) }
    }
}
