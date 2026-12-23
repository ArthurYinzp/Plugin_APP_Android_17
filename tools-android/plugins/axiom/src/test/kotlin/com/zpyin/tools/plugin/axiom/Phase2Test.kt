package com.zpyin.tools.plugin.axiom

import com.zpyin.tools.plugin.axiom.edit.Editor
import com.zpyin.tools.plugin.axiom.edit.Format
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.engine.Angle
import com.zpyin.tools.plugin.axiom.engine.Cell
import com.zpyin.tools.plugin.axiom.engine.Constants
import com.zpyin.tools.plugin.axiom.engine.DimensionError
import com.zpyin.tools.plugin.axiom.engine.Distributions
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.Evaluator
import com.zpyin.tools.plugin.axiom.engine.FunctionTable
import com.zpyin.tools.plugin.axiom.engine.LinearEvaluator
import com.zpyin.tools.plugin.axiom.engine.MV
import com.zpyin.tools.plugin.axiom.engine.MathError
import com.zpyin.tools.plugin.axiom.engine.Model
import com.zpyin.tools.plugin.axiom.engine.Num
import com.zpyin.tools.plugin.axiom.engine.Parser
import com.zpyin.tools.plugin.axiom.engine.Q
import com.zpyin.tools.plugin.axiom.engine.SheetEngine
import com.zpyin.tools.plugin.axiom.engine.Special
import com.zpyin.tools.plugin.axiom.engine.Stats
import com.zpyin.tools.plugin.axiom.engine.Tail
import com.zpyin.tools.plugin.axiom.engine.Units
import com.zpyin.tools.plugin.axiom.engine.toDouble
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class Phase2Test {
    private val env = Env()
    private val o = FormatOptions()

    private fun q(n: Long) = Q(n)
    private fun m(vararg rows: List<Long>) = MV.M(rows.map { r -> r.map { Q(it) as Num } })
    private fun v(vararg xs: Long) = MV.V(xs.map { Q(it) as Num })

    private val values = mapOf(
        "MatA" to m(listOf(1, 2), listOf(3, 4)),
        "MatB" to m(listOf(0, 1), listOf(1, 0)),
        "MatC" to m(listOf(1, 2, 3), listOf(4, 5, 6)),
        "MatD" to m(listOf(2, 0, 0), listOf(0, 3, 0), listOf(0, 0, 4)),
        "VctA" to v(1, 2, 3),
        "VctB" to v(4, 5, 6),
        "VctC" to v(3, 4),
    )

    private fun text(n: Num) = Format.text(Format.row(n, o, false))

    private fun lin(src: String): String = when (val r = LinearEvaluator(env, values).eval(Parser(src).parse())) {
        is MV.S -> text(r.v)
        is MV.M -> r.rows.joinToString(";") { row -> row.joinToString(",") { text(it) } }
        is MV.V -> "[" + r.xs.joinToString(",") { text(it) } + "]"
    }

    private fun fails(src: String) {
        try {
            lin(src)
            fail("$src should fail")
        } catch (_: MathError) {
        } catch (_: DimensionError) {
        }
    }

    private fun near(expected: Double, actual: Double, tol: Double = 1e-9) =
        assertTrue("expected $expected, got $actual", abs(expected - actual) <= tol * maxOf(1.0, abs(expected)))

    @Test fun matrices() {
        assertEquals("3,7;5,5", lin("MatA+MatB×MatA-MatB×MatB+MatB"))
        assertEquals("2,1;4,3", lin("MatA×MatB"))
        assertEquals("−2", lin("det(MatA)"))
        assertEquals("24", lin("det(MatD)"))
        assertEquals("−2,1;3/2,−1/2", lin("MatA⁻¹"))
        assertEquals("1,0;0,1", lin("MatA×MatA⁻¹"))
        assertEquals("7,10;15,22", lin("MatA²"))
        assertEquals("37,54;81,118", lin("MatA^3"))
        assertEquals("−2,1;3/2,−1/2", lin("MatA^(-1)"))
        assertEquals("1,4;2,5;3,6", lin("trn(MatC)"))
        assertEquals("1,0,−1;0,1,2", lin("rref(MatC)"))
        assertEquals("2", lin("rank(MatC)"))
        assertEquals("1,0,0;0,1,0;0,0,1", lin("iden(3)"))
        assertEquals("3,6;9,12", lin("3MatA"))
        assertEquals("1/2,1;3/2,2", lin("MatA÷2"))
        assertEquals("1,2;3,4", lin("abs(-MatA)"))
        assertEquals("√2", lin("√(-det(MatA))"))
        assertEquals("9,12,15;19,26,33", lin("MatA×MatC"))
        fails("MatA+MatC")
        fails("MatC×MatA")
        fails("det(MatC)")
        fails("(MatA-MatA)⁻¹")
        fails("MatC⁻¹")
        // Decimal matrices pivot on the largest entry.
        val dec = mapOf("MatA" to MV.M(listOf(listOf(com.zpyin.tools.plugin.axiom.engine.Real(0.5), q(2)), listOf(q(3), q(4)))))
        val d = LinearEvaluator(env, dec).eval(Parser("det(MatA)").parse()) as MV.S
        near(-4.0, d.v.toDouble())
    }

    @Test fun vectors() {
        assertEquals("[5,7,9]", lin("VctA+VctB"))
        assertEquals("32", lin("dot(VctA,VctB)"))
        assertEquals("[−3,6,−3]", lin("cross(VctA,VctB)"))
        assertEquals("5", lin("norm(VctC)"))
        assertEquals("[3/5,4/5]", lin("unitV(VctC)"))
        assertEquals("[2,4,6]", lin("2VctA"))
        assertEquals("[11,25]", lin("MatA×VctC"))
        assertEquals("[15,22]", lin("VctC×MatA"))
        env.angle = Angle.DEG
        near(90.0, LinearEvaluator(env, mapOf("VctA" to v(1, 0), "VctB" to v(0, 3))).eval(Parser("angle(VctA,VctB)").parse()).let { (it as MV.S).v.toDouble() })
        near(12.933154491899135, LinearEvaluator(env, values).eval(Parser("angle(VctA,VctB)").parse()).let { (it as MV.S).v.toDouble() })
        fails("VctA×VctB")
        fails("dot(VctA,VctC)")
        fails("unitV(VctA-VctA)")
        // The normal calculator refuses linear values.
        try {
            Evaluator(env).eval(Parser("det(MatA)").parse())
            fail()
        } catch (_: MathError) {
        }
    }

    @Test fun oneVariableStatistics() {
        val s = Stats.oneVar(listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0), List(7) { 1.0 })
        near(7.0, s.n); near(4.0, s.mean); near(28.0, s.sum); near(140.0, s.sumSq)
        near(2.0, s.popSd); near(sqrt(28.0 / 6), s.sampleSd)
        near(1.0, s.min); near(2.0, s.q1); near(4.0, s.median); near(6.0, s.q3); near(7.0, s.max)
        // Even n and frequencies: 1,1,2,3,3,3,4,9.
        val t = Stats.oneVar(listOf(3.0, 1.0, 9.0, 2.0, 4.0), listOf(3.0, 2.0, 1.0, 1.0, 1.0))
        near(8.0, t.n); near(3.25, t.mean); near(1.5, t.q1); near(3.0, t.median); near(3.5, t.q3)
        try {
            Stats.oneVar(emptyList(), emptyList())
            fail()
        } catch (_: MathError) {
        }
    }

    @Test fun regressions() {
        val xs = listOf(1.0, 2.0, 3.0, 4.0, 5.0)
        val ones = List(5) { 1.0 }
        val lin = Stats.fit(Model.LINEAR, xs, xs.map { 3 + 2 * it }, ones)
        near(3.0, lin.a); near(2.0, lin.b); near(1.0, lin.r!!); near(13.0, lin.y(5.0)); near(5.0, lin.x(13.0)[0])
        val quad = Stats.fit(Model.QUADRATIC, xs, xs.map { 1 - it + 0.5 * it * it }, ones)
        near(1.0, quad.a); near(-1.0, quad.b); near(0.5, quad.c); near(1.0, quad.r2)
        assertEquals(2, quad.x(1.0).size) // 0 and 2
        near(0.0, quad.x(1.0)[0]); near(2.0, quad.x(1.0)[1])
        val lg = Stats.fit(Model.LOG, xs, xs.map { 2 + 3 * kotlin.math.ln(it) }, ones)
        near(2.0, lg.a); near(3.0, lg.b)
        val ee = Stats.fit(Model.E_EXP, xs, xs.map { 2 * kotlin.math.exp(0.3 * it) }, ones)
        near(2.0, ee.a); near(0.3, ee.b); near(1.0, ee.r!!)
        val ab = Stats.fit(Model.AB_EXP, xs, xs.map { 5 * Math.pow(1.5, it) }, ones)
        near(5.0, ab.a); near(1.5, ab.b)
        val pw = Stats.fit(Model.POWER, xs, xs.map { 4 * Math.pow(it, 1.7) }, ones)
        near(4.0, pw.a); near(1.7, pw.b); near(2.0, pw.x(pw.y(2.0))[0])
        val inv = Stats.fit(Model.INVERSE, xs, xs.map { 1 + 6 / it }, ones)
        near(1.0, inv.a); near(6.0, inv.b)
        // Known textbook r for noisy data.
        val noisy = Stats.fit(Model.LINEAR, listOf(1.0, 2.0, 3.0, 4.0), listOf(2.0, 4.0, 5.0, 4.0), List(4) { 1.0 })
        near(2.0, noisy.a); near(0.7, noisy.b); near(3.5 / sqrt(23.75), noisy.r!!)
        // Frequencies are weights.
        val w = Stats.fit(Model.LINEAR, listOf(1.0, 2.0, 3.0), listOf(1.0, 2.0, 4.0), listOf(1.0, 2.0, 1.0))
        val e = Stats.fit(Model.LINEAR, listOf(1.0, 2.0, 2.0, 3.0), listOf(1.0, 2.0, 2.0, 4.0), List(4) { 1.0 })
        near(e.a, w.a); near(e.b, w.b); near(e.r!!, w.r!!)
        try {
            Stats.fit(Model.LOG, listOf(-1.0, 2.0), listOf(1.0, 2.0), listOf(1.0, 1.0))
            fail()
        } catch (_: MathError) {
        }
    }

    @Test fun specialFunctions() {
        near(kotlin.math.ln(24.0), Special.lnGamma(5.0), 1e-13)
        near(kotlin.math.ln(sqrt(Math.PI)), Special.lnGamma(0.5), 1e-13)
        near(0.8427007929497149, Special.erf(1.0), 1e-14)
        near(1.5374597944280349e-12, Special.erfc(5.0), 1e-12)
        near(0.6321205588285577, Special.gammaP(1.0, 1.0), 1e-14)
        near(0.5, Special.betaI(2.0, 2.0, 0.5), 1e-14)
    }

    @Test fun distributions() {
        near(0.3989422804014327, Distributions.normalPd(0.0), 1e-14)
        near(0.6826894921370859, Distributions.normalCd(-1.0, 1.0), 1e-13)
        near(0.9772498680518208, Distributions.normalCdf(2.0), 1e-13)
        near(2.866515718791939e-7, Distributions.normalCd(5.0, Double.POSITIVE_INFINITY), 1e-9)
        near(0.4772498680518208, Distributions.normalCd(50.0, 70.0, 10.0, 50.0), 1e-13)
        near(1.6448536269514722, Distributions.normalInv(0.95), 1e-12)
        near(-1.6448536269514722, Distributions.normalInv(0.95, tail = Tail.RIGHT), 1e-12)
        near(1.959963984540054, Distributions.normalInv(0.95, tail = Tail.CENTER), 1e-12)
        near(-4.264890793922825, Distributions.probit(1e-5), 1e-10)
        near(119.6, Distributions.normalInv(0.975, 10.0, 100.0), 1e-3)
        near(0.24609375, Distributions.binomialPd(5.0, 10.0, 0.5), 1e-14)
        near(0.623046875, Distributions.binomialCdf(5.0, 10.0, 0.5), 1e-13)
        near(792.0 / 1024, Distributions.binomialCd(3.0, 6.0, 10.0, 0.5), 1e-13)
        assertEquals(5.0, Distributions.binomialInv(0.6, 10.0, 0.5), 0.0)
        near(0.168031355741541, Distributions.poissonPd(4.0, 3.0), 1e-12)
        near(0.8152632445237722, Distributions.poissonCdf(4.0, 3.0), 1e-13)
        assertEquals(4.0, Distributions.poissonInv(0.8, 3.0), 0.0)
        near(0.963306, Distributions.studentTCdf(2.0, 10.0), 2e-6)
        near(0.5, Distributions.studentTCdf(0.0, 3.0), 1e-15)
        near(0.75, Distributions.studentTCdf(1.0, 1.0), 1e-13) // Cauchy
        near(0.950212931632136, Distributions.chiSquareCdf(6.0, 2.0), 1e-13)
        near(2 * Distributions.studentTCdf(2.0, 10.0) - 1, Distributions.fCdf(4.0, 1.0, 10.0), 1e-12)
        try {
            Distributions.normalPd(0.0, -1.0)
            fail()
        } catch (_: MathError) {
        }
    }

    @Test fun unitsAndConstants() {
        fun cat(n: String) = Units.categories.first { it.name == n }
        fun unit(c: String, s: String) = cat(c).units.first { it.symbol == s }
        near(2.54, Units.convert(1.0, unit("Length", "in"), unit("Length", "cm")))
        near(212.0, Units.convert(100.0, unit("Temperature", "°C"), unit("Temperature", "°F")))
        near(-40.0, Units.convert(-40.0, unit("Temperature", "°F"), unit("Temperature", "°C")))
        near(273.15, Units.convert(0.0, unit("Temperature", "°C"), unit("Temperature", "K")))
        near(1.0, Units.convert(3.6e6, unit("Energy", "J"), unit("Energy", "kWh")))
        near(180.0, Units.convert(Math.PI, unit("Angle", "rad"), unit("Angle", "°")))
        near(1024.0, Units.convert(1.0, unit("Data", "MiB"), unit("Data", "KiB")))
        near(14.503773773, Units.convert(1.0, unit("Pressure", "bar"), unit("Pressure", "psi")))
        assertEquals(12, Units.categories.size)
        assertTrue(Constants.all.size >= 40)
        assertEquals(Constants.all.size, Constants.all.map { it.name }.toSet().size)
        // Internal consistency of the 2018 values.
        fun c(s: String) = Constants.all.first { it.symbol == s }.value
        near(c("h") / (2 * Math.PI), c("ħ"), 1e-9)
        near(c("N_A") * c("k"), c("R"), 1e-9)
        near(c("N_A") * c("e"), c("F"), 1e-9)
        near(2 * c("e") / c("h"), c("K_J"), 1e-9)
        near(1 / (c("μ₀") * c("c") * c("c")), c("ε₀"), 1e-9)
    }

    @Test fun spreadsheet() {
        val sheet = SheetEngine(Env())
        val cells = mapOf(
            Cell(0, 0) to "1", Cell(0, 1) to "2", Cell(0, 2) to "3",
            Cell(1, 0) to "Sum(A1:A3)", Cell(1, 1) to "Mean(A1:A3)", Cell(1, 2) to "B1×A2÷3",
            Cell(2, 0) to "Max(A1:B3)", Cell(2, 1) to "Min(A1:A3)+frac(1,2)", Cell(2, 2) to "A9+1",
            Cell(3, 0) to "D2+1", Cell(3, 1) to "D3+1", Cell(3, 2) to "D1+1", Cell(3, 3) to "D1",
            Cell(4, 0) to "1÷0", Cell(4, 1) to "E1+1", Cell(4, 2) to "2(", Cell(4, 3) to "sqrt(8)+A1",
        )
        val r = sheet.evaluate(cells)
        fun t(c: String): String {
            val v = r.getValue(Cell(c[0] - 'A', c.drop(1).toInt() - 1))
            return v.error ?: text(v.num!!)
        }
        assertEquals("6", t("B1"))
        assertEquals("2", t("B2"))
        assertEquals("4", t("B3"))
        assertEquals("6", t("C1"))
        assertEquals("3/2", t("C2"))
        assertEquals("1", t("C3"))
        assertEquals(SheetEngine.CYCLE, t("D1"))
        assertEquals(SheetEngine.CYCLE, t("D2"))
        assertEquals(SheetEngine.CYCLE, t("D3"))
        assertEquals(SheetEngine.CYCLE, t("D4"))
        assertEquals("Math ERROR", t("E1"))
        assertEquals("Ref ERROR", t("E2"))
        assertEquals("Syntax ERROR", t("E3"))
        assertEquals("1+2√2", t("E4"))
        assertEquals(setOf(Cell(0, 0), Cell(0, 1), Cell(1, 4)), SheetEngine.references("Sum(A1:A2)+B5"))
    }

    @Test fun functionTable() {
        val ev = Evaluator(Env())
        val rows = FunctionTable.table(ev, Parser("x^2").parse(), Parser("1÷x").parse(), -1.0, 1.0, 0.5)
        assertEquals(5, rows.size)
        near(0.25, rows[1].f!!)
        assertEquals(null, rows[2].g) // 1/0
        near(2.0, rows[3].g!!)
        assertEquals(45, FunctionTable.rows(1.0, 45.0, 1.0).size)
        try {
            FunctionTable.rows(1.0, 46.0, 1.0)
            fail()
        } catch (_: MathError) {
        }
    }

    /** Matrix cells and copied results go through the editor: their display rows must parse back. */
    @Test fun formattedValuesParseBack() {
        val ev = Evaluator(Env())
        for (src in listOf("3÷4", "-5÷7", "2√3", "1+√2", "π÷3", "1.25ᴇ-7", "123456789012")) {
            val v = ev.eval(Parser(src).parse())
            val back = ev.eval(Parser(Editor.serialize(Format.row(v, o, false)).first).parse())
            near(v.toDouble(), back.toDouble(), 1e-9)
        }
    }
}
