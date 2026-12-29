package com.zpyin.tools.plugin.fx_991cnx

object RatioApp {
    fun start(m: Machine): Screen = types(m, true)
    private fun types(m: Machine, root: Boolean) = MenuScreen.rows(m, listOf("A:B=X:D" to { Equations.open(m, RatioScreen(m, 2)) }, "A:B=C:X" to { Equations.open(m, RatioScreen(m, 3)) }), root = root)
    fun options(m: Machine) = m.push(MenuScreen.rows(m, listOf("选择类型" to { m.push(types(m, false)) })))
}

/** Three known values of a proportion; [unknown] is the place of X. */
class RatioScreen(m: Machine, private val unknown: Int) : GridScreen(m) {
    private val v = Array(3) { Real.ZERO }
    override val rows get() = 1
    override val cols get() = 3
    override fun cell(r: Int, c: Int) = v[c]
    override fun put(v: Real) { this.v[c] = v }
    override fun next() { if (c < 2) c++ }
    override fun options() = RatioApp.options(m)
    override fun clear() { v.fill(Real.ZERO); c = 0 }
    override fun enter() {
        try {
            if (v.any { it.isZero }) throw CalcError(Err.MATH)
            m.push(Solutions(m, listOf(Solutions.Item(null, "X=", Num(if (unknown == 2) v[0] * v[2] / v[1] else v[1] * v[2] / v[0]))), false))
        } catch (e: CalcError) { m.error(e.kind) }
    }
    override fun draw(l: Lcd) {
        fun colon(x: Int) { l.rect(x, 21, 2, 2); l.rect(x, 25, 2, 2) }
        val slots = listOf(9 to 45, 51 to 87) + (if (unknown == 2) 147 to 183 else 107 to 143)
        slots.forEachIndexed { i, (a, b) ->
            val t = Layout(true).small(m.flat.cell(v[i].v, 6)); t.draw(Pen(l, null, false), b + 1 - t.w, 20)
            l.rect(a, 30, 36, 1, Lcd.DARK)
            if (i == c) l.invert(a, 20, 36, 10)
        }
        colon(47); l.text("=", 94, 20, Glyphs.MID)
        if (unknown == 2) { l.text("X", 136, 20, Glyphs.MID); colon(143) } else l.text(":X", 143, 20, Glyphs.MID)
        bottom(l)
    }
}
