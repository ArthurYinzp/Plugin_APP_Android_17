package com.zpyin.tools.plugin.fx_991cw

import com.zpyin.tools.plugin.fx_991cw.Real.Companion.ONE
import com.zpyin.tools.plugin.fx_991cw.Real.Companion.ZERO
import java.math.BigDecimal
import java.math.RoundingMode

/** Regression types with their menu names. */
enum class Reg(val label: String) {
    LINEAR("y=a+bx"), QUADRATIC("y=a+bx+cx²"), LOG("y=a+b•ln(x)"), EXP_E("y=a•${Ch.E}^(bx)"), EXP_AB("y=a•b^x"), POWER("y=a•x^b"), INVERSE("y=a+b/x")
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
            s.x + ZERO
        } else {
            val tx = when (reg) { Reg.LOG, Reg.POWER -> x.map(Fn::ln); Reg.INVERSE -> x.map { ONE / it }; else -> x }
            val ty = when (reg) { Reg.EXP_E, Reg.EXP_AB, Reg.POWER -> y.map(Fn::ln); else -> y }
            val t = Stats(tx, ty, w)
            val dx = t.sxx - t.sx * t.sx / n; val dy = t.syy - t.sy * t.sy / n; val dxy = t.sxy - t.sx * t.sy / n
            if (dx.isZero) math()
            val b = dxy / dx
            val a = (t.sy - b * t.sx) / n
            val r = if (dy.isZero) null else dxy / Fn.sqrt(dx * dy)
            listOf(if (reg == Reg.EXP_E || reg == Reg.EXP_AB || reg == Reg.POWER) Fn.exp(a) else a, if (reg == Reg.EXP_AB) Fn.exp(b) else b, ZERO, r ?: ZERO)
        }
    }

    fun estimate(id: String, v: Real): Real {
        val (a, b, c) = fit
        if (id == "s:" + Ch.YHAT) return when (reg) {
            Reg.LINEAR -> a + b * v
            Reg.QUADRATIC -> a + b * v + c * v * v
            Reg.LOG -> a + b * Fn.ln(v)
            Reg.EXP_E -> a * Fn.exp(b * v)
            Reg.EXP_AB -> a * Fn.pow(b, v)
            Reg.POWER -> a * Fn.pow(v, b)
            Reg.INVERSE -> a + b / v
        }
        return when (reg) {
            Reg.LINEAR -> (v - a) / b
            Reg.QUADRATIC -> {
                val d = Fn.sqrt(b * b - Real.of(4) * c * (a - v))
                (if (id.endsWith(Ch.sub("2"))) -b - d else -b + d) / (Real.of(2) * c)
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
    fun start(m: Machine): Screen = MenuScreen(m, listOf(
        Item("1−Variable") { choose(m, false) }, Item("2−Variable") { choose(m, true) },
    ), if (m.memory.paired) 1 else 0, onBack = {}, inApp = true)

    private fun choose(m: Machine, paired: Boolean) {
        if (m.memory.paired != paired) m.memory.data.clear()
        m.memory.paired = paired
        m.push(StatEditor(m))
    }

    fun stats(m: Machine, reg: Reg = Reg.LINEAR): Stats {
        val d = m.memory.data
        val last = if (m.memory.paired) 2 else 1
        return Stats(d.map { it[0] }, d.map { it[1] }, d.map { if (m.memory.freq) it[last] else ONE }, reg)
    }

    val ONE_VAR = listOf(Ch.XBAR, "Σx", "Σx²", "σ²x", "σx", "s²x", "sx", "n", "min(x)", Stats.Q1, "Med", Stats.Q3, "max(x)")
    val TWO_VAR = listOf(Ch.XBAR, "Σx", "Σx²", "σ²x", "σx", "s²x", "sx", "n", Ch.YBAR, "Σy", "Σy²", "σ²y", "σy", "s²y", "sy", "Σxy", "Σx³", "Σx²y", "Σx⁴", "min(x)", "max(x)", "min(y)", "max(y)")

    fun results(m: Machine) { if (check(m)) m.push(StatResults(m, null, if (m.memory.paired) TWO_VAR else ONE_VAR, stats(m))) }
    private fun check(m: Machine): Boolean { if (m.memory.data.isEmpty()) { m.error(Err.MATH); return false }; return true }

    fun regMenu(m: Machine, f: (Reg) -> Unit) = m.push(MenuScreen(m, Reg.entries.map { r -> Item(r.label) { f(r) } }))
    fun regResults(m: Machine, r: Reg) {
        val s = stats(m, r)
        try { s.value("a") } catch (e: CalcError) { m.error(e.kind); return }
        m.push(StatResults(m, r.label, if (r == Reg.QUADRATIC) listOf("a", "b", "c") else listOf("a", "b", "r"), s))
    }

    /** The menu that OK opens on the editor. */
    fun menu(m: Machine) {
        val calc: (Reg?) -> Unit = { m.closeMenus(); m.push(CalcScreen(m, StatCalc(m, it))) }
        m.push(MenuScreen(m, if (!m.memory.paired) listOf(
            Item("1−Var Results") { m.closeMenus(); results(m) }, Item("Statistics Calc") { calc(null) },
        ) else listOf(
            Item("2−Var Results") { m.closeMenus(); results(m) },
            Item("Reg Results", true) { regMenu(m) { m.closeMenus(); regResults(m, it) } },
            Item("Statistics Calc", true) { regMenu(m) { calc(it) } },
        )))
    }
}

class StatEditor(m: Machine) : GridScreen(m) {
    private val d get() = m.memory.data
    private val limit get() = when (cols) { 1 -> 160; 2 -> 80; else -> 53 }
    override val rows get() = minOf(limit, d.size + 1)
    override val cols get() = 1 + (if (m.memory.paired) 1 else 0) + (if (m.memory.freq) 1 else 0)
    override fun cell(r: Int, c: Int) = d.getOrNull(r)?.get(c)
    private fun blank() = Array(3) { if (m.memory.freq && it == cols - 1) ONE else ZERO }
    override fun put(v: Real) {
        if (r == d.size) d += blank()
        d[r][c] = if (v.v.precision() > 10) Real.exact(v.v.round(java.math.MathContext(10))) else v
    }
    override fun enter(k: Key) { if (k == Key.OK) Statistics.menu(m) else next() }
    override fun back() = m.pop()
    override fun clear() {}
    override fun delete() { if (r < d.size) d.removeAt(r) }
    override fun draw(l: Lcd) {
        table(l, listOfNotNull("x", if (m.memory.paired) "y" else null, if (m.memory.freq) "Freq" else null)) { i, k -> cell(i, k)?.let { m.flat.cell(it.v, 6) } }
        bottom(l)
    }
    override fun tools() = m.push(MenuScreen(m, buildList {
        add(Item("Frequency", true) {
            Menus.onOff(m, { m.memory.freq }) { if (m.memory.freq != it) { m.memory.freq = it; d.clear(); r = 0; c = 0; first = 0 } }
        })
        val names = listOfNotNull("x", if (m.memory.paired) "y" else null, if (m.memory.freq) "Freq" else null)
        add(Item("Sort", true) {
            m.push(MenuScreen(m, names.flatMapIndexed { k, n ->
                listOf(
                    Item("$n Ascending") { sort(k, false) },
                    Item("$n Descending") { sort(k, true) },
                )
            }))
        })
        add(Item("Edit", true) {
            m.push(MenuScreen(m, listOf(
                Item("Insert Row") { m.closeMenus(); if (r < d.size && d.size < limit) d.add(r, blank()) },
                Item("Delete All") { m.closeMenus(); d.clear(); r = 0; c = 0; first = 0 },
            )))
        })
    }))
    private fun sort(k: Int, down: Boolean) {
        m.closeMenus()
        d.sortWith { a, b -> a[k].v.compareTo(b[k].v) * (if (down) -1 else 1) }
        r = 0; c = k; first = 0
    }
}

/** A page of names and values. */
class StatResults(m: Machine, private val title: String?, private val ids: List<String>, private val s: Stats) : Screen(m) {
    private var page = 0
    override val status get() = plain()
    override fun key(k: Key, shift: Boolean) {
        val last = (ids.size - 1) / 6
        when (k) {
            Key.DOWN, Key.PAGE_DOWN -> if (page < last) page++
            Key.UP, Key.PAGE_UP -> if (page > 0) page--
            Key.BACK, Key.AC, Key.OK, Key.EXE -> m.pop()
            Key.SETTINGS -> m.push(Menus.settings(m))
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
            val v = try { s.value("s:$id").let { x ->
                // Values below 1 have ten decimal places here.
                val v = if (x.v.abs() < BigDecimal.ONE && x.v.abs() >= BigDecimal("0.01")) Real.approx(x.v.setScale(10, java.math.RoundingMode.HALF_UP)) else x
                m.flat.one(v, Shown.DECIMAL)
            } } catch (_: CalcError) { Row.of("E", "R", "R", "O", "R") }
            Layout(true).small(v).draw(Pen(l, null, false), eq + 6, y)
        }
        Draw.bar(l, page, 1, (ids.size + 5) / 6)
    }
}

/** The calculation screen of the Statistics app. */
class StatCalc(m: Machine, private var reg: Reg?) : CalcApp(m) {
    private var s = Statistics.stats(m, reg ?: Reg.LINEAR)
    override val hint get() = listOf("Statistics", reg?.label ?: "1−Variable")
    override fun value(id: String): Val? = if (id.startsWith("s:")) NumV(Num(s.value(id))) else null
    override fun call(id: String, v: List<Val>): Val? {
        if (v.size != 1) return null
        val x = v[0].real()
        fun p(z: Double) = NumV(Num(Real.exact(BigDecimal(z).setScale(5, RoundingMode.HALF_UP))))
        return when (id) {
            "s:▸t" -> NumV(Num((x - s.value(Ch.XBAR)) / s.value("σx")))
            "P(" -> p(Distributions.normalCdf(x.toDouble()))
            "Q(" -> p(Distributions.normalCd(minOf(0.0, x.toDouble()), maxOf(0.0, x.toDouble())))
            "R(" -> p(Distributions.normalCdf(-x.toDouble()))
            in Parser.ESTIMATES -> NumV(Num(s.estimate(id, x)))
            else -> null
        }
    }
    override fun back(): Boolean { m.pop(); return true }
    override fun catalog() = Menus.catalog(m, listOf(Item("Statistics", true) {
        fun g(label: String, vararg id: String) = Item(label, true) { m.push(MenuScreen(m, id.map { t -> Item(t.removePrefix("s:")) { m.type(t) } })) }
        fun v(vararg id: String) = id.map { "s:$it" }.toTypedArray()
        val one = reg == null
        m.push(MenuScreen(m, if (one) listOf(
            g("Summation", *v("Σx", "Σx²")), g("Mean/Var/Dev...", *v(Ch.XBAR, "σ²x", "σx", "s²x", "sx", "n")),
            g("Min/Max/Quartile", *v("min(x)", Stats.Q1, "Med", Stats.Q3, "max(x)")), g("Norm Dist", "P(", "Q(", "R(", "s:▸t"),
        ) else listOf(
            g("Summation", *v("Σx", "Σx²", "Σy", "Σy²", "Σxy", "Σx³", "Σx²y", "Σx⁴")),
            g("Mean/Var/Dev...", *v(Ch.XBAR, "σ²x", "σx", "s²x", "sx", "n", Ch.YBAR, "σ²y", "σy", "s²y", "sy")),
            g("Min/Max", *v("min(x)", "max(x)", "min(y)", "max(y)")),
            if (reg == Reg.QUADRATIC) g("Regression", *v("a", "b", "c", Ch.XHAT + Ch.sub("1"), Ch.XHAT + Ch.sub("2"), Ch.YHAT)) else g("Regression", *v("a", "b", "r", Ch.XHAT, Ch.YHAT)),
        )))
    }))
    override fun tools(c: CalcScreen) = m.push(MenuScreen(m, buildList {
        if (reg == null) add(Item("1−Var Results") { m.closeMenus(); Statistics.results(m) }) else {
            add(Item("2−Var Results") { m.closeMenus(); Statistics.results(m) })
            add(Item("Reg Results") { m.closeMenus(); Statistics.regResults(m, reg!!) })
            add(Item("Select Reg Type", true) { Statistics.regMenu(m) { r -> reg = r; s = Statistics.stats(m, r); m.closeMenus(); c.clear() } })
        }
        add(c.undoItem())
    }))
}
