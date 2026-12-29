package com.zpyin.tools.plugin.fx_991cw

enum class Dist(val label: String, val list: Boolean, val params: List<String>) {
    BINOMIAL_PD("Binomial PD", true, listOf("x", "N", "p")), BINOMIAL_CD("Binomial CD", true, listOf("x", "N", "p")),
    NORMAL_PD("Normal PD", false, listOf("x", "μ", "σ")), NORMAL_CD("Normal CD", false, listOf("Lower", "Upper", "μ", "σ")),
    INVERSE("Inverse Normal", false, listOf("Area", "μ", "σ")),
    POISSON_PD("Poisson PD", true, listOf("x", "λ")), POISSON_CD("Poisson CD", true, listOf("x", "λ"));

    fun calc(p: (String) -> Double): Double = when (this) {
        BINOMIAL_PD, BINOMIAL_CD -> {
            val x = whole(p("x")); val n = whole(p("N"))
            if (x > n) throw CalcError(Err.MATH)
            if (this == BINOMIAL_PD) Distributions.binomialPd(x, n, p("p")) else Distributions.binomialCdf(x, n, p("p"))
        }
        NORMAL_PD -> Distributions.normalPd(p("x"), p("σ"), p("μ"))
        NORMAL_CD -> Distributions.normalCd(p("Lower"), p("Upper"), p("σ"), p("μ"))
        INVERSE -> Distributions.normalInv(p("Area"), p("σ"), p("μ"))
        POISSON_PD -> Distributions.poissonPd(whole(p("x")), p("λ"))
        POISSON_CD -> Distributions.poissonCdf(whole(p("x")), p("λ"))
    }
    private fun whole(v: Double): Double { if (v < 0 || v != Math.floor(v) || v >= 1e10) throw CalcError(Err.MATH); return v }

    companion object { val DEFAULTS = mapOf("N" to 1L, "σ" to 1L, "λ" to 1L) }
}

object Distribution {
    fun start(m: Machine): Screen = MenuScreen(m, Dist.entries.map { d ->
        Item(d.label, d.list) {
            if (!d.list) params(m, d, false) else m.push(MenuScreen(m, listOf(
                Item("List") { m.pop(); m.push(DistList(m, d)) }, Item("Variable") { m.pop(); params(m, d, false) },
            )))
        }
    }, onBack = {}, inApp = true)

    fun param(m: Machine, n: String): Real = m.memory.params[n] ?: Real.of(Dist.DEFAULTS[n] ?: 0)

    /** Asks for the parameters; with [list] x comes from the list and [done] gets the results. */
    fun params(m: Machine, d: Dist, list: Boolean, done: (() -> Unit)? = null) {
        val names = if (list) d.params.drop(1) else d.params
        m.push(object : ParamScreen(m, listOf(d.label), names.map { n ->
            Param(" ${if (n == "σ") "\uE190" else n}".padEnd(6) + ":", { m.flat.one(param(m, n)) }, set = { r -> m.memory.params[n] = m.input(r) })
        }, "Execute", go = {
            if (list) done!!() else try {
                val v = Real.approx(d.calc { param(m, it).toDouble() })
                m.vars["Ans"] = Num(v)
                m.push(ValueScreen(m, listOf((if (d == Dist.INVERSE) "xInv" else "p") + "="), Num(v)))
            } catch (e: CalcError) { m.error(e.kind) }
        }) {
            override val value: Num? get() = if (at < names.size) Num(param(m, names[at])) else null
        })
    }
}

/** A value at the lower right with a name at the top. */
open class ValueScreen(m: Machine, private val title: List<String>, private val v: Num, private val how: Shown = Shown.AUTO) : Screen(m) {
    override val status get() = plain()
    override val value get() = v
    override fun key(k: Key, shift: Boolean) {
        when (k) {
            Key.OK, Key.EXE, Key.BACK, Key.AC -> m.pop()
            Key.VARIABLE -> m.push(VariableScreen(m))
            Key.SETTINGS -> m.push(Menus.settings(m))
            else -> {}
        }
    }
    override fun draw(l: Lcd) {
        title.forEachIndexed { i, t -> l.text(t, 1, 14 * i) }
        var y = 62
        for (r in m.format.lines(NumV(v), how).asReversed()) { val b = Layout(!m.set.view.math).row(r); y -= b.down; b.draw(Pen(l, null, false), Lcd.W + 1 - b.w, y); y -= b.up + 1 }
    }
}

/** The list of x values and probabilities. */
class DistList(m: Machine, private val d: Dist) : GridScreen(m) {
    private val x get() = m.memory.list
    private var p: List<Real?>? = null
    override val rows get() = minOf(45, x.size + 1)
    override val cols get() = if (p == null) 1 else 2
    override val functions get() = false
    override fun cell(r: Int, c: Int) = if (c == 0) x.getOrNull(r) else p?.getOrNull(r)
    override fun canEdit() = c == 0
    override fun put(v: Real) { p = null; if (r == x.size) x += v else x[r] = v }
    override fun enter(k: Key) {
        if (k == Key.EXE) { next(); return }
        if (x.isEmpty()) { m.error(Err.MATH); return }
        val here = this
        Distribution.params(m, d, true) {
            p = x.map { v -> try { Real.approx(d.calc { if (it == "x") v.toDouble() else Distribution.param(m, it).toDouble() }) } catch (_: CalcError) { null } }
            r = 0; c = 0; first = 0
            m.backTo(here)
        }
    }
    override fun back() = m.pop()
    override fun clear() {}
    override fun delete() { p = null; c = 0; if (r < x.size) x.removeAt(r) }
    override fun tools() = m.push(MenuScreen(m, listOf(Item("Edit", true) {
        m.push(MenuScreen(m, listOf(
            Item("Insert Row") { m.closeMenus(); if (r < x.size && x.size < 45) { p = null; c = 0; x.add(r, Real.ZERO) } },
            Item("Delete All") { m.closeMenus(); p = null; x.clear(); r = 0; c = 0; first = 0 },
        )))
    })))
    override fun draw(l: Lcd) {
        table(l, listOf("x", "P"), -1) { i, k ->
            if (k == 1 && p != null && i < x.size) p!![i]?.let { m.flat.cell(it.v, 6) } ?: Row.of("E", "R", "R", "O", "R") else cell(i, k)?.let { m.flat.cell(it.v, 6) }
        }
        d.label.split(' ').forEachIndexed { i, t -> l.text(t, 105, 16 * i) }
        bottom(l)
    }
}
