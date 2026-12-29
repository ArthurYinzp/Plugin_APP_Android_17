package com.zpyin.tools.plugin.fx_991cnx

import java.math.BigDecimal

/** The 47 scientific constants, CODATA 2010 recommended values. */
object Constants {
    class Const(val id: String, val label: String, val value: String)
    private fun c(id: String, label: String, value: String) = Const("k:$id", label, value)
    private fun s(a: String, b: String, value: String) = Const("k:$a$b", a + Ch.sub(b), value)

    val groups: List<Pair<String, List<Const>>> = listOf(
        "通用常数" to listOf(
            c("h", "h", "6.62606957e-34"), c("ħ", "ħ", "1.054571726e-34"), s("c", "0", "299792458"),
            s("ε", "0", "8.854187817620389850537e-12"), s("µ", "0", "1.256637061435917295385e-6"), s("Z", "0", "376.7303134617706554682"),
            c("G", "G", "6.67384e-11"), s("l", "P", "1.616199e-35"), s("t", "P", "5.39106e-44"),
        ),
        "电磁常数" to listOf(
            s("µ", "N", "5.05078353e-27"), s("µ", "B", "9.27400968e-24"), c("e", "e", "1.602176565e-19"),
            s("Φ", "0", "2.067833758e-15"), s("G", "0", "7.7480917346e-5"),
            s("K", "J", "4.8359787e14"), s("R", "K", "25812.8074434"),
        ),
        "原子与核常数" to listOf(
            s("m", "p", "1.672621777e-27"), s("m", "n", "1.674927351e-27"), s("m", "e", "9.10938291e-31"),
            s("m", "µ", "1.883531475e-28"), s("a", "0", "5.2917721092e-11"), c("α", "α", "7.2973525698e-3"),
            s("r", "e", "2.8179403267e-15"), s("λ", "C", "2.4263102389e-12"), s("γ", "p", "2.675222005e8"),
            s("λ", "Cp", "1.32140985623e-15"), s("λ", "Cn", "1.3195909068e-15"), s("R", "∞", "10973731.568539"),
            s("µ", "p", "1.410606743e-26"), s("µ", "e", "-9.28476430e-24"), s("µ", "n", "-9.6623647e-27"),
            s("µ", "µ", "-4.49044807e-26"), s("m", "τ", "3.16747e-27"),
        ),
        "物理化学常数" to listOf(
            c("u", "u", "1.660538921e-27"), c("F", "F", "96485.3365"), s("N", "A", "6.02214129e23"),
            c("k", "k", "1.3806488e-23"), s("V", "m", "0.022710953"), c("R", "R", "8.3144621"),
            s("C", "1", "3.74177153e-16"), s("C", "2", "0.014387770"), c("σ", "σ", "5.670373e-8"),
        ),
        "采用值" to listOf(
            c("g", "g", "9.80665"), c("atm", "atm", "101325"), s("R", "K-90", "25812.807"), s("K", "J-90", "4.835979e14"),
        ),
        "其他" to listOf(c("t", "t", "273.15")),
    )
    val byId = groups.flatMap { it.second }.associateBy { it.id }
}

/** Unit conversions after NIST Special Publication 811. */
object Units {
    class Unit(val id: String, val label: String, val convert: (Real) -> Real)
    private fun times(from: String, to: String, k: String): List<Unit> {
        val f = Real.exact(BigDecimal(k))
        val a = "$from▸$to"; val b = "$to▸$from"
        return listOf(Unit("u:$a", a) { Real.approx(Dec.mul(it.v, f.v)) }, Unit("u:$b", b) { Real.approx(Dec.div(it.v, f.v)) })
    }
    val groups: List<Pair<String, List<Unit>>> = listOf(
        "长度" to times("in", "cm", "2.54") + times("ft", "m", "0.3048") + times("yd", "m", "0.9144") +
            times("mile", "km", "1.609344") + times("n mile", "m", "1852") + times("pc", "km", "3.085678e13"),
        "面积" to times("acre", "m²", "4046.873"),
        "体积" to times("gal(US)", "L", "3.785412") + times("gal(UK)", "L", "4.54609"),
        "质量" to times("oz", "g", "28.34952") + times("lb", "kg", "0.4535924"),
        "速度" to listOf(
            Unit("u:km/h▸m/s", "km/h▸m/s") { it / Real.of(18, 5) }, Unit("u:m/s▸km/h", "m/s▸km/h") { it * Real.of(18, 5) },
        ),
        "压力" to times("atm", "Pa", "101325") + times("mmHg", "Pa", "133.3224") +
            times("kgf/cm²", "Pa", "98066.5") + times("lbf/in²", "kPa", "6.894757"),
        "能量" to times("kgf·m", "J", "9.80665") +
            listOf(Unit("u:J▸cal15", "J▸cal") { Real.approx(Dec.div(it.v, BigDecimal("4.1858"))) },
                Unit("u:cal15▸J", "cal▸J") { Real.approx(Dec.mul(it.v, BigDecimal("4.1858"))) }),
        "功率" to times("hp", "kW", "0.7457"),
        "温度" to listOf(
            Unit("u:°F▸°C", "°F▸°C") { (it - Real.of(32)) / Real.of(9, 5) }, Unit("u:°C▸°F", "°C▸°F") { it * Real.of(9, 5) + Real.of(32) },
        ),
    )
    val byId = groups.flatMap { it.second }.associateBy { it.id }
}
