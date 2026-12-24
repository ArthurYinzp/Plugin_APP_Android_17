package com.zpyin.tools.plugin.fx_991cnx

import com.zpyin.tools.plugin.fx_991cnx.Real.Companion.ONE
import com.zpyin.tools.plugin.fx_991cnx.Real.Companion.ZERO
import java.math.BigDecimal
import java.math.RoundingMode

/** Regression types with their menu names. */
enum class Reg(val label: String) {
    NONE("单变量统计"), LINEAR("y=ax+b"), QUADRATIC("y=ax²+bx+c"), LOG("y=a+b•ln(x)"), EXP_E("y=a•${Ch.E}^(bx)"), EXP_AB("y=a•b^x"), POWER("y=a•x^b"), INVERSE("y=a+b/x");
    val paired get() = this != NONE
}

/** The statistical values of a list of samples; [w] are the frequencies. */
class Stats(private val x: List<Real>, private val y: List<Real>, private val w: List<Real>, private val reg: Reg = Reg.LINEAR) {
    private val sums = HashMap<String, Real>()
    private fun sum(k: String, f: (Int) -> Real) = sums.getOrPut(k) { var s = ZERO; for (i in x.indices) s += f(i) * w[i]; s }
    private fun math(): Nothing = throw CalcError(Err.MATH)

    val n get() = sum("n") { ONE }
    private val sx get() = sum("x") { x[it] }
    private val sy get() = sum("y") { y[it] }
    private val sxx get() = sum("xx") { x[it] * x[it] }
    private val syy get() = sum("yy") { y[it] * y[it] }
    private val sxy get() = sum("xy") { x[it] * y[it] }
    private val sx3 get() = sum("x3") { x[it] * x[it] * x[it] }
    private val sx4 get() = sum("x4") { x[it] * x[it] * x[it] * x[it] }
    private val sxxy get() = sum("xxy") { x[it] * x[it] * y[it] }

    private fun variance(s: Real, ss: Real) = ((ss - s * s / n) / n).let { if (it.sign < 0) ZERO else it }
    private fun sample(s: Real, ss: Real): Real { if (n <= ONE) math(); return ((ss - s * s / n) / (n - ONE)).let { if (it.sign < 0) ZERO else it } }

    private val used get() = x.indices.filter { w[it].sign > 0 }
    private fun quartile(q: Int): Real {
        if (w.any { it.int == null || it.sign < 0 }) math()
        val s = used.sortedWith { a, b -> x[a].v.compareTo(x[b].v) }
        val total = n.int!!.toLong()
        if (total == 0L) math()
        fun at(k: Long): Real { var c = 0L; for (i in s) { c += w[i].int!!.toLong(); if (k < c) return x[i] }; return x[s.last()] }
        fun median(from: Long, count: Long) = if (count % 2 == 1L) at(from + count / 2) else (at(from + count / 2 - 1) + at(from + count / 2)) / Real.of(2)
        if (q == 2 || total == 1L) return median(0, total)
        val half = total / 2
        return median(if (q == 1) 0 else total - half, half)
    }

    fun value(id: String): Real {
        if (x.isEmpty() || n.isZero) math()
        return when (id.removePrefix("s:")) {
            "Σx" -> sx; "Σx²" -> sxx; "Σy" -> sy; "Σy²" -> syy; "Σxy" -> sxy; "Σx³" -> sx3; "Σx²y" -> sxxy; "Σx⁴" -> sx4
            Ch.XBAR -> sx / n; Ch.YBAR -> sy / n
            "σ²x" -> variance(sx, sxx); "σ²y" -> variance(sy, syy)
            "σx" -> Fn.sqrt(variance(sx, sxx)); "σy" -> Fn.sqrt(variance(sy, syy))
            "s²x" -> sample(sx, sxx); "s²y" -> sample(sy, syy)
            "sx" -> Fn.sqrt(sample(sx, sxx)); "sy" -> Fn.sqrt(sample(sy, syy))
            "n" -> n
            "min(x)" -> used.map { x[it] }.minWith { a, b -> a.v.compareTo(b.v) }; "max(x)" -> used.map { x[it] }.maxWith { a, b -> a.v.compareTo(b.v) }
            "min(y)" -> used.map { y[it] }.minWith { a, b -> a.v.compareTo(b.v) }; "max(y)" -> used.map { y[it] }.maxWith { a, b -> a.v.compareTo(b.v) }
            Q1 -> quartile(1); "Med" -> quartile(2); Q3 -> quartile(3)
            "a" -> fit[0]; "b" -> fit[1]; "c" -> fit[2]; "r" -> fit[3]
            else -> throw CalcError(Err.SYNTAX)
        }
    }

    /** a, b, c and r of the chosen regression. */
    private val fit: List<Real> by lazy {
        if (reg == Reg.QUADRATIC) {
            val s = Ops.solve(listOf(listOf(n, sx, sxx, sy), listOf(sx, sxx, sx3, sxy), listOf(sxx, sx3, sx4, sxxy)))
            if (s !is Ops.Linear.One) math()
            s.x.reversed() + ZERO
        } else {
            val tx = when (reg) { Reg.LOG, Reg.POWER -> x.map(Fn::ln); Reg.INVERSE -> x.map { ONE / it }; else -> x }
            val ty = when (reg) { Reg.EXP_E, Reg.EXP_AB, Reg.POWER -> y.map(Fn::ln); else -> y }
            val t = Stats(tx, ty, w)
            val dx = t.sxx - t.sx * t.sx / n; val dy = t.syy - t.sy * t.sy / n; val dxy = t.sxy - t.sx * t.sy / n
            if (dx.isZero) math()
            val b = dxy / dx
            val a = (t.sy - b * t.sx) / n
            val r = if (dy.isZero) null else dxy / Fn.sqrt(dx * dy)
            if (reg == Reg.LINEAR) listOf(b, a, ZERO, r ?: ZERO) else listOf(if (reg == Reg.EXP_E || reg == Reg.EXP_AB || reg == Reg.POWER) Fn.exp(a) else a, if (reg == Reg.EXP_AB) Fn.exp(b) else b, ZERO, r ?: ZERO)
        }
    }

    fun estimate(id: String, v: Real): Real {
        val (a, b, c) = fit
        if (id == "s:" + Ch.YHAT) return when (reg) {
            Reg.LINEAR, Reg.NONE -> a * v + b
            Reg.QUADRATIC -> a * v * v + b * v + c
            Reg.LOG -> a + b * Fn.ln(v)
            Reg.EXP_E -> a * Fn.exp(b * v)
            Reg.EXP_AB -> a * Fn.pow(b, v)
            Reg.POWER -> a * Fn.pow(v, b)
            Reg.INVERSE -> a + b / v
        }
        return when (reg) {
            Reg.LINEAR, Reg.NONE -> (v - b) / a
            Reg.QUADRATIC -> {
                val d = Fn.sqrt(b * b - Real.of(4) * a * (c - v))
                (if (id.endsWith(Ch.sub("2"))) -b - d else -b + d) / (Real.of(2) * a)
            }
            Reg.LOG -> Fn.exp((v - a) / b)
            Reg.EXP_E -> Fn.ln(v / a) / b
            Reg.EXP_AB -> Fn.ln(v / a) / Fn.ln(b)
            Reg.POWER -> Fn.exp(Fn.ln(v / a) / b)
            Reg.INVERSE -> b / (v - a)
        }
    }

    companion object { val Q1 = "Q" + Ch.sub("1"); val Q3 = "Q" + Ch.sub("3") }
}

object Statistics {
    fun start(m: Machine): Screen = types(m, true)

    private fun types(m: Machine, root: Boolean) = MenuScreen.rows(m, Reg.entries.map { r -> r.label to { choose(m, r) } }, root = root)

    private fun choose(m: Machine, r: Reg) {
        fun go() { m.memory.type = r; m.backTo(m.stack.first()); m.push(StatEditor(m)) }
        if (r.paired == m.memory.type.paired || m.memory.data.isEmpty()) go() else m.push(AskScreen(m, "清除存储器?") { m.memory.data.clear(); go() })
    }

    fun stats(m: Machine): Stats {
        val d = m.memory.data
        val last = if (m.memory.type.paired) 2 else 1
        return Stats(d.map { it[0] }, d.map { it[1] }, d.map { if (m.set.frequency) it[last] else ONE }, m.memory.type)
    }

    private val ONE_VAR = listOf(Ch.XBAR, "Σx", "Σx²", "σ²x", "σx", "s²x", "sx", "n", "min(x)", Stats.Q1, "Med", Stats.Q3, "max(x)")
    private val TWO_VAR = listOf(Ch.XBAR, "Σx", "Σx²", "σ²x", "σx", "s²x", "sx", "n", Ch.YBAR, "Σy", "Σy²", "σ²y", "σy", "s²y", "sy", "Σxy", "Σx³", "Σx²y", "Σx⁴", "min(x)", "max(x)", "min(y)", "max(y)")

    private fun results(m: Machine) { if (m.memory.data.isEmpty()) fail(m, Err.MATH) else m.push(StatResults(m, null, if (m.memory.type.paired) TWO_VAR else ONE_VAR, stats(m))) }
    private fun regression(m: Machine) {
        val s = stats(m); val r = m.memory.type
        try { s.value("a") } catch (e: CalcError) { fail(m, e.kind); return }
        m.push(StatResults(m, r.label, if (r == Reg.QUADRATIC) listOf("a", "b", "c") else listOf("a", "b", "r"), s))
    }
    private fun fail(m: Machine, e: Err) { m.closeMenus(); m.error(e) }
    private fun page(vararg i: Pair<String, () -> Unit>) = Page(i.mapIndexed { k, (t, f) -> Item('1' + k, t, k, action = f) })
    private fun calc(m: Machine) { m.closeMenus(); m.push(CalcScreen(m, StatCalc(m))) }
    fun calculate(m: Machine) = calc(m)

    /** OPTN in the editor. */
    fun options(m: Machine, e: StatEditor) {
        val two = m.memory.type.paired
        m.push(MenuScreen(m, listOfNotNull(page(
            "选择类型" to { m.push(types(m, false)) },
            "编辑" to { m.push(MenuScreen.rows(m, listOf("插入行" to { m.closeMenus(); e.insert() }, "全部删除" to { m.closeMenus(); m.memory.data.clear(); e.home() }))) },
            (if (two) "双变量计算" else "单变量计算") to { results(m) },
            if (two) "回归计算" to { regression(m) } else "统计计算" to { calc(m) },
        ), if (two) page("统计计算" to { calc(m) }) else null, Menus.common(m))))
    }

    /** OPTN on the calculation screen. */
    fun options(m: Machine) {
        val two = m.memory.type.paired
        fun grid(vararg pages: List<String>) = { m.push(MenuScreen(m, pages.map { p -> Page(MenuScreen.grid(p.map { t -> t.removeSuffix("(") to { m.type(if (t.endsWith("(")) t else "s:$t") } }, 2)) })) }
        val data = "数据" to { m.closeMenus(); m.backTo(m.stack.last { it is StatEditor }) }
        val first = if (two) page("选择类型" to { m.push(types(m, false)) }, "双变量计算" to { results(m) }, "回归计算" to { regression(m) }, data)
            else page("选择类型" to { m.push(types(m, false)) }, "单变量计算" to { results(m) }, data)
        val second = if (two) page(
            "求和" to grid(listOf("Σx", "Σx²", "Σy", "Σy²", "Σxy", "Σx³", "Σx²y", "Σx⁴")),
            "变量" to grid(listOf(Ch.XBAR, "σ²x", "σx", "s²x", "sx", "n", Ch.YBAR, "σ²y"), listOf("σy", "s²y", "sy")),
            "最小/最大" to grid(listOf("min(x)", "max(x)", "min(y)", "max(y)")),
            "回归" to grid(if (m.memory.type == Reg.QUADRATIC) listOf("a", "b", "c", Ch.XHAT + Ch.sub("1"), Ch.XHAT + Ch.sub("2"), Ch.YHAT) else listOf("a", "b", "r", Ch.XHAT, Ch.YHAT)),
        ) else page(
            "求和" to grid(listOf("Σx", "Σx²")), "变量" to grid(listOf(Ch.XBAR, "σ²x", "σx", "s²x", "sx", "n")),
            "最小/最大" to grid(listOf("min(x)", Stats.Q1, "Med", Stats.Q3, "max(x)")), "正态分布" to grid(listOf("P(", "Q(", "R(", "▸t")),
        )
        m.push(MenuScreen(m, listOf(first, second, Menus.common(m))))
    }
}

class StatEditor(m: Machine) : GridScreen(m) {
    private val d get() = m.memory.data
    private val two get() = m.memory.type.paired
    private val limit get() = when (cols) { 1 -> 160; 2 -> 80; else -> 53 }
    override val status: Status? get() = Status(angle = m.set.angle, digits = m.set.digits, engineering = m.set.engineering, memory = !m.variable("M").isZero)
    override val rows get() = minOf(limit, d.size + 1)
    override val cols get() = 1 + (if (two) 1 else 0) + (if (m.set.frequency) 1 else 0)
    override fun cell(r: Int, c: Int) = d.getOrNull(r)?.get(c)
    private fun blank() = Array(3) { if (m.set.frequency && it == cols - 1) ONE else ZERO }
    fun home() { r = 0; c = 0; first = 0; field = null }
    override fun shown() { r = r.coerceIn(0, rows - 1); c = c.coerceIn(0, cols - 1) }
    override fun put(v: Real) {
        if (r == d.size) d += blank()
        d[r][c] = if (v.v.precision() > 10) Real.exact(v.v.round(java.math.MathContext(10))) else v
    }
    override fun enter() = next()
    override fun clear() = Statistics.calculate(m)
    override fun delete() { if (r < d.size) d.removeAt(r) }
    fun insert() { if (r < d.size && d.size < limit) d.add(r, blank()) }
    override fun options() = Statistics.options(m, this)
    override fun draw(l: Lcd) {
        table(l, listOfNotNull("x", if (two) "y" else null, if (m.set.frequency) "Freq" else null)) { i, k -> cell(i, k)?.let { m.flat.cell(it.v, 6) } }
        bottom(l)
    }
}

/** A page of names and values. */
class StatResults(m: Machine, private val title: String?, private val ids: List<String>, private val s: Stats) : Screen(m), Overlay {
    private var page = 0
    override val status get() = nested()
    override fun key(k: Key, mod: Mod) {
        val last = (ids.size - 1) / 6
        when (k) {
            Key.DOWN -> if (page < last) page++
            Key.UP -> if (page > 0) page--
            Key.LEFT -> m.pop()
            Key.AC, Key.EXE -> m.closeMenus()
            else -> {}
        }
    }
    override fun draw(l: Lcd) {
        val x = if (title == null) 37 else 67
        title?.let { l.text(it.replace('•', '·'), 37, 0, Glyphs.MID) }
        val top = if (title == null) 0 else 10
        ids.drop(6 * page).take(6).forEachIndexed { i, id ->
            val y = top + 10 * i
            val eq = if (title == null) 79 else 73
            l.text(id, x, y, Glyphs.MID)
            l.text("=", eq, y, Glyphs.MID)
            val v = try { m.flat.one(s.value("s:$id"), Shown.DECIMAL) } catch (_: CalcError) { Row.of("E", "R", "R", "O", "R") }
            Layout(true).small(v).draw(Pen(l, null, false), eq + 6, y)
        }
        Draw.bar(l, page, (ids.size + 5) / 6)
    }
}

/** The calculation screen of the statistics mode. */
class StatCalc(m: Machine) : CalcApp(m) {
    private val s by lazy { Statistics.stats(m) }
    override val hint get() = listOf("统计", if (m.memory.type.paired) m.memory.type.label else "单变量统计计算")
    override fun value(id: String): Val? = if (id.startsWith("s:")) NumV(Num(s.value(id))) else null
    override fun options(c: CalcScreen) = Statistics.options(m)
    override fun call(id: String, v: List<Val>): Val? {
        if (v.size != 1) return null
        val x = v[0].real()
        fun p(z: Double) = NumV(Num(Real.exact(BigDecimal(z).setScale(5, RoundingMode.HALF_UP))))
        return when (id) {
            "s:▸t" -> NumV(Num((x - s.value(Ch.XBAR)) / s.value("σx")))
            "P(" -> p(Normal.below(x.toDouble()))
            "Q(" -> p(Math.abs(Normal.below(x.toDouble()) - 0.5))
            "R(" -> p(Normal.below(-x.toDouble()))
            in Parser.ESTIMATES -> NumV(Num(s.estimate(id, x)))
            else -> null
        }
    }
}

/** The standard normal distribution. */
object Normal {
    /** The area to the left of [z], by the series for small and the continued fraction for large values. */
    fun below(z: Double): Double {
        val a = Math.abs(z)
        val d = Math.exp(-a * a / 2) / Math.sqrt(2 * Math.PI)
        val tail = if (a > 38) 0.0 else if (a < 3) {
            var term = a; var sum = a; var k = 1
            while (Math.abs(term) > 1e-17) { term *= a * a / (2 * k + 1); sum += term; k++ }
            0.5 - d * sum
        } else { var f = a; for (k in 200 downTo 1) f = a + k / f; d / f }
        return if (z < 0) tail else 1 - tail
    }
}
