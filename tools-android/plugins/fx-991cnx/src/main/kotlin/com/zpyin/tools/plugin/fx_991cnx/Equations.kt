package com.zpyin.tools.plugin.fx_991cnx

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

/** An editor of coefficients in three slots; what does not fit is scrolled or goes to the next line. */
abstract class CoefScreen(m: Machine) : GridScreen(m) {
    override val wraps get() = true
    protected var left = 0
    abstract val v: Array<Array<Real>>
    override val rows get() = v.size
    override val cols get() = v[0].size
    override fun cell(r: Int, c: Int) = v[r][c]
    override fun put(v: Real) { this.v[r][c] = v }
    override fun next() { if (c < cols - 1) c++ else if (r < rows - 1) { r++; c = 0 } }
    override fun clear() { for (a in v) a.fill(Real.ZERO); r = 0; c = 0 }

    /** The name after the value of column [k]. */
    abstract fun name(k: Int): String

    /** The value of column [k] in slot [s]; the sign stands apart from it. */
    protected fun slot(l: Lcd, i: Int, k: Int, s: Int, y: Int, plus: Boolean) {
        val x = v[i][k]
        val t = Layout(true).small(m.flat.cell(x.v.abs(), 6))
        t.draw(Pen(l, null, false), END[s] - t.w, y)
        val at = if (s == 0) signs else SIGN[s]
        if (x.sign < 0) l.text("−", if (s == 0) SIGN[0] - 1 else at, y, Glyphs.MID) else if (plus) l.text("+", at, y, Glyphs.MID)
        name(k).let { n -> l.text(n.removeSuffix("="), END[s], y, Glyphs.MID); if (n.endsWith("=")) l.text("=", END[s] + 7, y, Glyphs.MID) }
        if (i == r && k == c) { val from = SIGN[s] - 1; l.invert(from, y, END[s] - 1 - from, 10) }
    }
    /** The coefficients as fractions: solutions of decimal ones can be shown as fractions too. */
    protected fun exact(a: Array<Real>) = a.map { if (it.ex == null && it.v.stripTrailingZeros().precision() <= 10) Real.exact(it.v) else it }
    /** Where the sign of the first column stands. */
    protected open val signs get() = SIGN[0]
    companion object { val END = intArrayOf(52, 114, 176); val SIGN = intArrayOf(10, 65, 127) }
}

/** The solutions one after another, moved through with ▼ and ▲. */
class Solutions(m: Machine, private val all: List<Item>, private val complex: Boolean) : Screen(m) {
    /** [title] above, [name] on the next line and the value at the bottom; a message when [v] is null. */
    class Item(val title: String?, val name: String, val v: Num?, val surds: Boolean = true)
    private var i = 0
    private var shown = Shown.AUTO
    override val status get() = plain(i > 0, i < all.size - 1, if (!complex) null else if (m.set.polar) '∠' else 'i')
    override val storable get() = all[i].v != null
    override fun store(name: String) { all[i].v?.let { m.vars[name] = it } }
    private fun go(k: Int) { i = k; shown = Shown.AUTO }
    override fun key(k: Key, mod: Mod) {
        when (k) {
            Key.DOWN -> if (i < all.size - 1) go(i + 1)
            Key.EXE -> if (i < all.size - 1) go(i + 1) else m.pop()
            Key.UP -> if (i > 0) go(i - 1)
            Key.AC -> m.pop()
            Key.SD -> all[i].v?.let { v ->
                fun text(s: Shown) = lines(v, s).joinToString { it.toString() }
                val now = text(shown)
                if (mod == Mod.NONE) shown = if (now == text(Shown.DECIMAL)) Shown.STANDARD else Shown.DECIMAL
                else if (mod == Mod.SHIFT && v.isReal && v.re.rat?.let { m.format.fractionFits(it) } == true) shown = if (now == text(Shown.IMPROPER)) Shown.MIXED else if (now == text(Shown.MIXED)) Shown.IMPROPER else if (m.set.mixed) Shown.IMPROPER else Shown.MIXED
            }
            Key.DMS -> if (mod == Mod.NONE) all[i].v?.let { v -> if (v.isReal && m.format.sexaAllowed(v.re)) shown = if (shown == Shown.SEXA) Shown.AUTO else Shown.SEXA }
            else -> {}
        }
    }
    private fun lines(v: Num, how: Shown): List<Row> {
        // Solutions of simultaneous equations are never shown with roots or π.
        val z = if (all[i].surds || v.re.rat != null) v else Num(Real.approx(v.re.v))
        val one = m.format.lines(NumV(z), how)
        return (if (one.any { Layout(!m.set.view.math).row(it.row).w > Lcd.W - 1 }) m.format.lines(NumV(z), how, split = true) else one).map { it.row }
    }
    override fun draw(l: Lcd) {
        val s = all[i]
        var y = 0
        s.title?.let { l.text(it, 1, 0); y = 14 }
        val v = s.v
        if (v == null) { val t = m.say(s.name); Draw.right(l, t, 49); return }
        l.text(s.name, 1, y)
        var t = 62
        for (r in lines(v, shown).asReversed()) { val b = Layout(!m.set.view.math).row(r); t -= b.down; b.draw(Pen(l, null, false), Lcd.W + 1 - b.w, t); t -= b.up + 1 }
    }
    override val spoken get() = all[i].let { s -> s.name + (s.v?.let { v -> lines(v, shown).joinToString("") { it.toString() } } ?: "") }
}

object Equations {
    val POLYNOMIALS = listOf("ax²+bx+c", "ax³+bx²+cx+d", "ax⁴+bx³+cx²+dx+e")

    fun start(m: Machine): Screen = menu(m, true)
    fun menu(m: Machine, root: Boolean = false) = MenuScreen.rows(m, listOf(
        "联立方程" to { m.push(PickScreen(m, listOf("联立方程", "未知数个数?"), 2..4, root) { open(m, Simultaneous(m, it)) }) },
        "多项式方程" to { m.push(PickScreen(m, listOf("多项式方程", "次数?"), 2..4, root) { open(m, Polynomial(m, it)) }) },
    ), root = root)
    fun open(m: Machine, s: Screen) { m.backTo(m.stack.first()); m.push(s) }
    fun power(n: Int) = when (n) { 0 -> ""; 1 -> "x"; 2 -> "x²"; 3 -> "x³"; else -> "x⁴" }
}

class Simultaneous(m: Machine, private val n: Int) : CoefScreen(m) {
    override val v = Array(n) { Array(n + 1) { Real.ZERO } }
    private val names = listOf("x", "y", "z", "t").take(n)
    override fun name(k: Int) = when { k == n -> ""; k == n - 1 -> names[k] + "="; else -> names[k] }
    override fun options() = m.push(Equations.menu(m))
    override fun enter() {
        val items = try {
            when (val s = Ops.solve(v.map(::exact))) {
                is Ops.Linear.One -> names.mapIndexed { i, t -> Solutions.Item(null, "$t=", Num(s.x[i]), false) }
                Ops.Linear.None -> listOf(Solutions.Item(null, "无解", null))
                Ops.Linear.Many -> listOf(Solutions.Item(null, "无穷解", null))
            }
        } catch (e: CalcError) { m.error(e.kind); return }
        m.push(Solutions(m, items, false))
    }
    override fun draw(l: Lcd) {
        val top = if (n < 4) 2 else 0
        if (c < left) left = c
        if (c > left + 2) left = c - 2
        for (i in 0 until n) for (s in 0..2) slot(l, i, left + s, s, top + 12 * i, left + s in 1 until n)
        if (left == 0) brace(l, top, 12 * (n - 1) + 10)
        bottom(l)
    }

    private fun brace(l: Lcd, y: Int, h: Int) {
        l.rect(6, y, 2, 1); l.rect(5, y + 1, 2, 1); l.rect(4, y + 2, 2, h - 4); l.rect(5, y + h - 2, 2, 1); l.rect(6, y + h - 1, 2, 1)
        val c = y + h / 2 - 2
        l.rect(3, c, 3, 3); l.rect(5, c, 1, 1); l.set(2, c + 1, Lcd.BLACK)
        l.set(5, c + 1, Lcd.WHITE)
    }
}

class Polynomial(m: Machine, private val n: Int) : CoefScreen(m) {
    override val v = arrayOf(Array(n + 1) { Real.ZERO })
    private val title = Equations.POLYNOMIALS[n - 2]
    override val status get() = plain(complex = if (!m.set.complexRoots) null else if (m.set.polar) '∠' else 'i')
    override fun name(k: Int) = Equations.power(n - k)
    override fun options() = m.push(Equations.menu(m))
    override fun enter() {
        val a = exact(v[0])
        if (a[0].isZero) { m.error(Err.MATH); return }
        val all = try { Poly.roots(a) } catch (e: CalcError) { m.error(e.kind); return }
        val roots = if (m.set.complexRoots) all else all.filter { it.isReal }
        val out = ArrayList<Solutions.Item>()
        if (roots.isEmpty()) out += Solutions.Item("$title=0", "无实根", null)
        roots.forEachIndexed { i, z -> out += Solutions.Item("$title=0", if (roots.size == 1) "x=" else "x" + Ch.sub("${i + 1}") + "=", z) }
        if (n == 2) {
            val x = -a[1] / (Real.of(2) * a[0]); val t = "y=$title" + m.say(if (a[0].sign > 0) "最小值" else "最大值")
            out += Solutions.Item(t, "x=", Num(x)); out += Solutions.Item(t, "y=", Num(Poly.at(a, x)))
        }
        m.push(Solutions(m, out, m.set.complexRoots))
    }
    override fun draw(l: Lcd) {
        l.text(title, 1, 0, Glyphs.MID)
        for (k in 0..n) slot(l, 0, k, k % 3, 14 + 12 * (k / 3), k > 0)
        bottom(l)
    }
}

object Inequalities {
    private val SIGNS = listOf(">", "<", "≥", "≤")
    fun start(m: Machine): Screen = degree(m, true)
    private fun degree(m: Machine, root: Boolean) = PickScreen(m, listOf("多项式方程", "次数?"), 2..4, root) { n ->
        m.push(MenuScreen.rows(m, SIGNS.map { s -> Equations.POLYNOMIALS[n - 2] + s + "0" to { Equations.open(m, Inequality(m, n, s)) } }, root = root))
    }
    fun options(m: Machine) = m.push(MenuScreen.rows(m, listOf("多项式方程" to { m.push(degree(m, false)) })))
}

class Inequality(m: Machine, private val n: Int, private val sign: String) : CoefScreen(m) {
    override val v = arrayOf(Array(n + 1) { Real.ZERO })
    private val title = Equations.POLYNOMIALS[n - 2] + sign + "0"
    override fun name(k: Int) = Equations.power(n - k)
    override val signs get() = SIGN[0] - 1
    override fun options() = Inequalities.options(m)

    override fun enter() {
        val a = exact(v[0])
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
        if (parts.isEmpty()) { m.push(Solutions(m, listOf(Solutions.Item(null, if (holds.any { it }) "所有实数" else "无解", null)), false)); return }
        m.push(Result(m, parts, bounds))
    }

    override fun draw(l: Lcd) {
        l.text(title, 1, 0, Glyphs.MID)
        for (k in 0..n) slot(l, 0, k, k % 3, 14 + 12 * (k / 3), k > 0)
        val x = END[n % 3] + 14; val y = 14 + 12 * (n / 3)
        l.text(sign, minOf(x - 1, 178), y, Glyphs.MID); l.text("0", minOf(x + 9, 187), y, Glyphs.MID)
        bottom(l)
    }

    private class Result(m: Machine, private val parts: List<(List<Row>) -> Row>, private val bounds: List<Real>) : Screen(m) {
        private var scroll = 0
        private var decimal = false
        private fun value(x: Real) = m.format.one(x, if (decimal) Shown.DECIMAL else Shown.AUTO)
        override val status get() = plain()
        private fun join(b: List<Row>) = Row(parts.flatMapIndexedTo(mutableListOf()) { i, p -> (if (i > 0) listOf<Node>(Tok(m.format.comma)) else emptyList()) + p(b).nodes })
        private fun letters() = join(bounds.indices.map { Row.of("abcdef"[it].toString()) })
        override fun key(k: Key, mod: Mod) {
            when (k) {
                Key.AC, Key.EXE -> m.pop()
                Key.RIGHT -> scroll += 11
                Key.LEFT -> scroll = maxOf(0, scroll - 11)
                Key.SD -> if (mod == Mod.NONE) decimal = !decimal
                else -> {}
            }
        }
        override fun draw(l: Lcd) {
            if (m.set.view == Io.MATH_MATH) {
                val lay = Layout()
                lay.row(letters()).draw(Pen(l, null, false), 1, 0)
                val b = lay.row(join(bounds.map { value(it) }))
                val wide = b.w - (Lcd.W - 1)
                scroll = scroll.coerceIn(0, maxOf(0, wide + 12))
                val t = 62 - b.down
                if (wide <= 0) b.draw(Pen(l, null, false), Lcd.W + 1 - b.w, t) else {
                    val more = b.w - scroll > Lcd.W - 1
                    Draw.line(l, b, 1, t - b.up, scroll, if (scroll > 0) 11 else 0, Lcd.W)
                    if (more) { l.rect(181, t, Lcd.W - 181, 14, Lcd.WHITE); l.picture(Art.MORE_SOLID, 180, t + 2) }
                    if (scroll > 0) l.picture(Art.MORE_SOLID_LEFT, 0, t + 2)
                }
            } else {
                val lay = Layout(true)
                lay.small(letters()).draw(Pen(l, null, false), 0, 0)
                bounds.forEachIndexed { i, x ->
                    l.text("abcdef"[i] + "=", 0, 12 + 12 * i, Glyphs.MID)
                    val b = lay.small(value(x)); b.draw(Pen(l, null, false), Lcd.W - b.w, 12 + 12 * i)
                }
            }
        }
    }
}
