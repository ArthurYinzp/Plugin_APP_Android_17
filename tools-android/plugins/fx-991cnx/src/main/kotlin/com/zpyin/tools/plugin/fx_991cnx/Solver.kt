package com.zpyin.tools.plugin.fx_991cnx

import java.math.BigDecimal
import java.math.MathContext

/** SOLVE: Newton's method for one variable of an equation. */
object Solver {
    /** Both sides of the equation, or one side that has to become 0. */
    fun sides(r: Row): List<Ev> {
        val at = r.nodes.indexOfFirst { (it as? Tok)?.id == "=" }
        return if (at < 0) listOf(Parser(r).parse()) else listOf(Parser(r, 0, at).parse(), Parser(r, at + 1).parse())
    }

    /** A solution near [x0] where the sign changes, for equations Newton's method runs away from. */
    private fun between(x0: BigDecimal, f: (BigDecimal) -> BigDecimal): BigDecimal? {
        fun at(x: BigDecimal) = try { f(x) } catch (_: CalcError) { null }
        val y0 = at(x0)
        var up = x0 to y0; var down = x0 to y0; var step = BigDecimal("0.1")
        repeat(120) {
            for (dir in intArrayOf(1, -1)) {
                val from = if (dir > 0) up else down
                val x = Dec.fit(from.first + step * BigDecimal(dir)); val y = at(x)
                val a = from.second
                if (a != null && y != null && a.signum() * y.signum() <= 0 && (a.signum() != 0 || y.signum() != 0)) {
                    var lo = from.first; var hi = x; val s = a.signum()
                    if (s == 0) return lo
                    repeat(90) { val mid = Dec.fit((lo + hi).divide(BigDecimal(2))); val v = at(mid) ?: return null; if (v.signum() == s) lo = mid else hi = mid }
                    // A pole changes the sign too, but the value there is not small.
                    val end = at(hi); if (end != null && end.abs() <= a.abs().max(y.abs()) * BigDecimal("1e-9")) return hi
                }
                if (dir > 0) up = x to y else down = x to y
            }
            step = step.multiply(BigDecimal("1.06"), Dec.MC)
        }
        return null
    }

    fun run(m: Machine, expr: Row, n: String, sides: List<Ev>, home: Screen) {
        val keep = m.variable(n)
        val env = m.env()
        fun f(x: BigDecimal): BigDecimal {
            env.tick()
            m.vars[n] = Num(Real.approx(x))
            val a = sides[0].ev(env).real().v
            return if (sides.size == 1) a else Dec.sub(a, sides[1].ev(env).real().v)
        }
        try {
            if (!keep.isReal) throw CalcError(Err.MATH)
            var x = keep.re.v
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
            if (!good) between(keep.re.v, ::f)?.let { x = it; y = f(it); good = true }
            // Rounding noise of the last digits is not shown.
            val nice = x.round(MathContext(14)).stripTrailingZeros()
            if (good) { val t = f(nice); if (t.abs() <= y.abs() || t.signum() == 0) { x = nice; y = t } }
            m.vars[n] = Num(Real.approx(x))
            m.push(SolverResult(m, expr, n, x, y, good, home) { run(m, expr, n, sides, home) })
        } catch (e: CalcError) {
            m.vars[n] = keep; m.error(if (e.kind == Err.MATH) Err.CANNOT_SOLVE else e.kind)
        } catch (_: Stopped) { m.vars[n] = keep; m.error(Err.BREAK) }
    }
}

/** The solution, or the question whether to go on looking for one. */
class SolverResult(m: Machine, private val expr: Row, private val n: String, private val x: BigDecimal, private val rest: BigDecimal, private val good: Boolean, private val home: Screen, private val more: () -> Unit) : Screen(m) {
    private val box = if (m.set.view.math) Layout().row(expr) else null
    override val status get() = plain()
    override val storable get() = true
    override fun store(name: String) { m.vars[name] = Num(Real.approx(x)) }
    override fun key(k: Key, mod: Mod) {
        when (k) {
            Key.EXE -> { m.backTo(home); if (!good) more() }
            Key.AC -> { m.backTo(home); home.key(Key.AC, Mod.NONE) }
            Key.LEFT, Key.RIGHT -> { m.backTo(home); m.pop() }
            else -> {}
        }
    }
    override fun draw(l: Lcd) {
        if (good) Above.expression(l, m, expr, box) else l.text(m.say("继续") + ":[=]", 1, 0)
        l.rect(0, 34, Lcd.W, 29, Lcd.WHITE)
        l.text("$n=", 1, 35); l.text("L−R=", 1, 49)
        listOf(x, rest).forEachIndexed { i, v -> val b = Layout(true).row(m.flat.one(Real.approx(v), Shown.DECIMAL)); b.draw(Pen(l, null, false), Lcd.W + 1 - b.w, 35 + 14 * i) }
    }
    override val spoken get() = "$n = " + x.round(MathContext(10)).toPlainString()
}
