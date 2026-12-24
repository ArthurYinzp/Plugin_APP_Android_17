package com.zpyin.tools.plugin.fx_991cw

import java.math.BigDecimal

/** The 47 scientific constants, CODATA 2018 recommended values. */
object Constants {
    class Const(val id: String, val label: String, val value: String)
    private fun c(id: String, label: String, value: String) = Const("k:$id", label, value)
    private fun s(a: String, b: String, value: String) = Const("k:$a$b", a + Ch.sub(b), value)

    val groups: List<Pair<String, List<Const>>> = listOf(
        "Universal" to listOf(
            c("h", "h", "6.62607015e-34"), c("ħ", "ħ", "1.054571817646156391262e-34"), c("c", "c", "299792458"),
            s("ε", "0", "8.8541878128e-12"), s("µ", "0", "1.25663706212e-6"), s("Z", "0", "376.730313668"),
            c("G", "G", "6.67430e-11"), s("l", "P", "1.616255e-35"), s("t", "P", "5.391247e-44"),
        ),
        "Electromagnetic" to listOf(
            s("µ", "N", "5.0507837461e-27"), s("µ", "B", "9.2740100783e-24"), c("e", "e", "1.602176634e-19"),
            s("Φ", "0", "2.067833848461929323081e-15"), s("G", "0", "7.748091729863650646681e-5"),
            s("K", "J", "483597848416983.6324476"), s("R", "K", "25812.80745930450666005"),
        ),
        "Atomic&Nuclear" to listOf(
            s("m", "p", "1.67262192369e-27"), s("m", "n", "1.67492749804e-27"), s("m", "e", "9.1093837015e-31"),
            s("m", "µ", "1.883531627e-28"), s("a", "0", "5.29177210903e-11"), c("α", "α", "7.2973525693e-3"),
            s("r", "e", "2.8179403262e-15"), s("λ", "C", "2.42631023867e-12"), s("γ", "p", "2.6752218744e8"),
            s("λ", "Cp", "1.32140985539e-15"), s("λ", "Cn", "1.31959090581e-15"), s("R", "∞", "10973731.568160"),
            s("µ", "p", "1.41060679736e-26"), s("µ", "e", "-9.2847647043e-24"), s("µ", "n", "-9.6623651e-27"),
            s("µ", "µ", "-4.49044830e-26"), s("m", "τ", "3.16754e-27"),
        ),
        "Physico−Chem" to listOf(
            s("m", "u", "1.66053906660e-27"), c("F", "F", "96485.33212331001840"), s("N", "A", "6.02214076e23"),
            c("k", "k", "1.380649e-23"), s("V", "m", "0.02271095464148557506"), c("R", "R", "8.31446261815324"),
            s("c", "1", "3.741771852192757580367e-16"), s("c", "2", "0.01438776877503933802147"),
            c("σ", "σ", "5.670374419184429453971e-8"),
        ),
        "Adopted Values" to listOf(
            s("g", "n", "9.80665"), c("atm", "atm", "101325"), s("R", "K-90", "25812.807"), s("K", "J-90", "4.835979e14"),
        ),
        "Other" to listOf(c("t", "t", "273.15")),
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
        "Length" to times("in", "cm", "2.54") + times("ft", "m", "0.3048") + times("yd", "m", "0.9144") +
            times("mile", "km", "1.609344") + times("n mile", "m", "1852") + times("pc", "km", "3.085678e13"),
        "Area" to times("acre", "m²", "4046.873"),
        "Volume" to times("gal(US)", "L", "3.785412") + times("gal(UK)", "L", "4.54609"),
        "Mass" to times("oz", "g", "28.34952") + times("lb", "kg", "0.4535924"),
        "Velocity" to listOf(
            Unit("u:km/h▸m/s", "km/h▸m/s") { it / Real.of(18, 5) }, Unit("u:m/s▸km/h", "m/s▸km/h") { it * Real.of(18, 5) },
        ),
        "Pressure" to times("atm", "Pa", "101325") + times("mmHg", "Pa", "133.3224") +
            times("kgf/cm²", "Pa", "98066.5") + times("lbf/in²", "kPa", "6.894757"),
        "Energy" to times("kgf·m", "J", "9.80665") +
            listOf(Unit("u:J▸cal15", "J▸cal" + Ch.sub("15")) { Real.approx(Dec.div(it.v, BigDecimal("4.1858"))) },
                Unit("u:cal15▸J", "cal" + Ch.sub("15") + "▸J") { Real.approx(Dec.mul(it.v, BigDecimal("4.1858"))) }),
        "Power" to times("hp", "kW", "0.7457"),
        "Temperature" to listOf(
            Unit("u:°F▸°C", "°F▸°C") { (it - Real.of(32)) / Real.of(9, 5) }, Unit("u:°C▸°F", "°C▸°F") { it * Real.of(9, 5) + Real.of(32) },
        ),
    )
    val byId = groups.flatMap { it.second }.associateBy { it.id }
}
