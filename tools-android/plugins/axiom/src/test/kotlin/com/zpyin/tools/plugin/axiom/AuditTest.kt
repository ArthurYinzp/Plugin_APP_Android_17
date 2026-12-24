package com.zpyin.tools.plugin.axiom

import com.zpyin.tools.plugin.axiom.edit.Editor
import com.zpyin.tools.plugin.axiom.edit.Kind
import com.zpyin.tools.plugin.axiom.engine.Angle
import com.zpyin.tools.plugin.axiom.engine.BaseN
import com.zpyin.tools.plugin.axiom.engine.Cell
import com.zpyin.tools.plugin.axiom.engine.Distributions
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.Evaluator
import com.zpyin.tools.plugin.axiom.engine.FeatureKind
import com.zpyin.tools.plugin.axiom.engine.GraphEngine
import com.zpyin.tools.plugin.axiom.engine.MathError
import com.zpyin.tools.plugin.axiom.engine.MV
import com.zpyin.tools.plugin.axiom.engine.Model
import com.zpyin.tools.plugin.axiom.engine.Parser
import com.zpyin.tools.plugin.axiom.engine.Q
import com.zpyin.tools.plugin.axiom.engine.Radix
import com.zpyin.tools.plugin.axiom.engine.SheetEngine
import com.zpyin.tools.plugin.axiom.engine.SolveError
import com.zpyin.tools.plugin.axiom.engine.Solver
import com.zpyin.tools.plugin.axiom.engine.Stats
import com.zpyin.tools.plugin.axiom.engine.Tail
import com.zpyin.tools.plugin.axiom.engine.toDouble
import com.zpyin.tools.plugin.axiom.modes.LinearState
import com.zpyin.tools.plugin.axiom.modes.StatsState
import com.zpyin.tools.plugin.axiom.modes.tick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.abs
import kotlin.math.ln

/** Regressions for the 1.1.1 audit. */
class AuditTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val env = Env().also { it.angle = Angle.RAD }
    private fun num(s: String) = Evaluator(env).eval(Parser(s).parse()).toDouble()
    private fun near(expected: Double, actual: Double, tol: Double = 1e-9) =
        assertTrue("expected $expected, got $actual", abs(expected - actual) <= tol * maxOf(1.0, abs(expected)))

    private fun withCalc(block: (CalcState) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            block(CalcState(FileStore(tmp.newFolder(), scope), scope))
        } finally {
            scope.cancel()
        }
    }

    private fun CalcState.run(vararg actions: Action) {
        actions.forEach(::act)
        act(Action.Equals)
        val deadline = System.currentTimeMillis() + 3000
        while (busy && System.currentTimeMillis() < deadline) Thread.sleep(5)
        Thread.sleep(20)
    }

    @Test fun savesHoldTheScopeUntilWritten() = runBlocking {
        // The host waits for the plugin scope before it ends the process, so a save must belong to it.
        repeat(20) { round ->
            val dir = tmp.newFolder()
            val scope = CoroutineScope(Job() + Dispatchers.Default)
            val store = FileStore(dir, scope)
            val text = "x".repeat(200_000)
            for (i in 0..5) store.write("draft", "$i$text")
            scope.cancel()
            scope.coroutineContext.job.join()
            assertEquals("round $round", "5$text", File(dir, "draft").takeIf { it.isFile }?.readText())
        }
    }

    @Test fun hexDigitsStopAtWords() {
        assertEquals(0x0F, BaseN.eval("FFand0F", Radix.HEX, env))
        assertEquals(0xFA, BaseN.eval("F0orA", Radix.HEX, env))
        assertEquals(0xF5, BaseN.eval("FFxorA", Radix.HEX, env))
        assertEquals(0b1000, BaseN.eval("1010and1100", Radix.BIN, env))
        env.vars["Ans"] = Q(3)
        assertEquals(8, BaseN.eval("5+Ans", Radix.HEX, env))
        assertEquals(6, BaseN.eval("Ans+Ans", Radix.HEX, env))
    }

    @Test fun derivativeAtNegativePoints() {
        near(-4.0, num("deriv(x^2,-2)"))
        near(12.0, num("deriv(x^3,-2)"))
        near(-0.25, num("deriv(1÷x,-2)"))
        near(2.0 / 8, num("deriv(x^(-2),-2)"))
        near(-3.0, num("deriv(x²+x,-2)"))
        near(1.0 / 12, num("deriv(x^(1÷3),8)"))
        near(1.0 / 12, num("deriv(x^(1÷3),-8)"), 1e-7)
    }

    @Test fun oddRootsOfNegativeDecimals() {
        val f = Parser("cbrt(x)").parse()
        near(-2.0, Evaluator(env).evalDouble(f, -8.0))
        near(-1.5, Evaluator(env).evalDouble(Parser("x^(1÷3)").parse(), -3.375))
        near(4.0, Evaluator(env).evalDouble(Parser("x^(2÷3)").parse(), -8.0))
        try { Evaluator(env).evalDouble(Parser("x^(1÷2)").parse(), -4.0); fail() } catch (_: MathError) {}
    }

    @Test fun errorDisappearsAfterASuccessfulResult() = withCalc { c ->
        c.run(Action.Tpl(Kind.SQRT), Action.Ins("−"), Action.Ins("4"))
        assertEquals("Math ERROR", c.error)
        c.act(Action.ToggleComplex)
        c.run()
        assertEquals("2i", c.currentResultText())
        assertNull(c.error)
    }

    @Test fun distributionsAcceptOpenLimits() {
        val inf = Double.POSITIVE_INFINITY
        near(1.0, Distributions.poissonCdf(inf, 3.0))
        near(1.0, Distributions.chiSquareCdf(inf, 3.0))
        near(1.0, Distributions.fCdf(inf, 3.0, 4.0))
        near(1.0, Distributions.studentTCdf(inf, 3.0))
        near(0.0, Distributions.studentTCdf(-inf, 3.0))
        near(1.0, Distributions.binomialCdf(inf, 10.0, 0.5))
        near(1.0, Distributions.poissonCd(-inf, inf, 3.0))
        near(8.222082216130435, Distributions.normalInv(1e-16, tail = Tail.RIGHT), 1e-9)
        near(0.5, Distributions.poissonCdf(4e6, 4e6), 1e-3)
        near(0.5, Distributions.binomialCdf(5e8, 1e9, 0.5), 1e-3)
    }

    @Test fun solvesSteepEquations() {
        fun root(s: String, g: Double) = Solver(Evaluator(env)).solve(Parser(s).parse(), g).roots[0].value.toDouble()
        near(10 * ln(10.0), root("e^(x)=10^10", 0.0))
        near(30 * ln(10.0), root("e^(x)=10^30", 0.0))
        near(20.0, root("10^(x)=10^20", 1.0))
        for (s in listOf("1÷x=0", "floor(x)=0.5", "1÷(x−0.123456)=0")) {
            try { root(s, 0.2); fail(s) } catch (_: SolveError) {}
        }
        val dbl = Solver(Evaluator(env)).solve(Parser("(x²−2)²=0").parse(), 0.0).roots
        assertTrue(dbl.toString(), dbl.all { it.value !is com.zpyin.tools.plugin.axiom.engine.Cplx })
    }

    @Test fun axisLabelsStayDistinct() {
        for ((a, b) in listOf(100000.0 to 120000.0, 0.0002 to 0.00025, 1.001 to 1.0015, 250000.0 to 300000.0)) {
            assertTrue("$a $b → ${tick(a)} ${tick(b)}", tick(a) != tick(b))
        }
    }

    @Test fun regressionWithLargeX() {
        val xs = (2018..2026).map { it.toDouble() }
        val ones = xs.map { 1.0 }
        val q = Stats.fit(Model.QUADRATIC, xs, xs.map { 3 + 2 * (it - 2022) + 0.5 * (it - 2022) * (it - 2022) }, ones)
        near(0.5, q.c, 1e-8)
        near(3.0, q.y(2022.0), 1e-5)
        val big = listOf(1e9 + 1, 1e9 + 2, 1e9 + 3)
        near(2.0, Stats.fit(Model.LINEAR, big, listOf(2.0, 4.0, 6.0), listOf(1.0, 1.0, 1.0)).b)
        try {
            Stats.fit(Model.LINEAR, List(3) { 0.1 }, listOf(1.0, 2.0, 3.0), List(3) { 1.0 })
            fail()
        } catch (_: MathError) {}
    }

    @Test fun stepsAreNotExtrema() {
        val ev = Evaluator(env)
        val found = GraphEngine.analyzeCurve(ev, Parser("floor(x)").parse(), 0, -5.0, 5.0)
        assertTrue(found.toString(), found.none { it.kind == FeatureKind.MIN || it.kind == FeatureKind.MAX })
        val sin = GraphEngine.analyzeCurve(ev, Parser("sin(x)").parse(), 0, -5.0, 5.0)
        assertEquals(2, sin.count { it.kind == FeatureKind.MAX } )
        val a = GraphEngine.analyzeCurve(ev, Parser("abs(x)").parse(), 0, -5.0, 5.0)
        assertEquals(1, a.count { it.kind == FeatureKind.MIN })
    }

    @Test fun smallTailProbabilitiesSurvive() {
        val inf = Double.POSITIVE_INFINITY
        near(1.0, Distributions.chiSquareCd(80.0, inf, 2.0) / kotlin.math.exp(-40.0), 1e-10)
        near(1.0, Distributions.studentTCd(1e6, inf, 1.0) / (1e-6 / Math.PI), 1e-6) // Cauchy tail
        near(1.0, Distributions.fCd(1e8, inf, 2.0, 2.0) / (1 / (1 + 1e8)), 1e-10)
        near(1.0, Distributions.binomialCd(100.0, 100.0, 100.0, 0.5) / Math.pow(0.5, 100.0), 1e-9)
        near(0.5, Distributions.studentTCd(0.0, inf, 4.0))
        near(Distributions.poissonCdf(6.0, 3.0) - Distributions.poissonCdf(3.0, 3.0), Distributions.poissonCd(4.0, 6.0, 3.0), 1e-13)
    }

    /** Above the switch to the uniform expansion the value must agree with a direct sum of the probabilities. */
    @Test fun largePoissonMatchesTheSum() {
        val lambda = 1.2e6
        for (k in listOf(1_198_000, 1_200_000, 1_201_500)) {
            var sum = 0.0
            var peak = 1.0 // relative to P(X = k)
            for (j in k downTo k - 40_000) { sum += peak; peak *= j / lambda }
            val term = kotlin.math.exp(k * ln(lambda / k) + (k - lambda) - 0.5 * ln(2 * Math.PI * k) - 1.0 / (12.0 * k))
            near(sum * term, Distributions.poissonCdf(k.toDouble(), lambda), 1e-7)
        }
    }

    @Test fun engStartsAtTheNaturalExponent() = withCalc { c ->
        c.run(Action.Ins("1"), Action.Ins("2"), Action.Ins("3"), Action.Ins("4"), Action.Ins("5"))
        c.act(Action.Eng(-1)) // ENG
        assertEquals("12.345×10³", c.currentResultText())
        c.act(Action.Eng(-1))
        assertEquals("12345×10⁰", c.currentResultText())
        c.act(Action.Eng(1)) // ←ENG
        c.act(Action.Eng(1))
        assertEquals("0.012345×10⁶", c.currentResultText())
    }

    @Test fun baseHistoryReopensInItsBase() = withCalc { c ->
        c.act(Action.SetRadix(Radix.HEX))
        c.run(Action.Ins("F"), Action.Ins("F"))
        c.act(Action.SetRadix(null))
        c.act(Action.Ins("7"))
        c.recall(c.history.first())
        assertEquals(Radix.HEX, c.radix)
        assertEquals("FF", c.editor.serialize().first)
        c.undo()
        assertNull(c.radix)
        assertEquals("7", c.editor.serialize().first)
    }

    @Test fun baseDraftReopensInItsBase() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val dir = tmp.newFolder()
        val a = CalcState(FileStore(dir, scope), scope)
        a.act(Action.SetRadix(Radix.HEX)); a.act(Action.Ins("F")); a.act(Action.Ins("1")); a.flushDraft()
        runBlocking { scope.coroutineContext.job.children.forEach { it.join() } }
        val b = CalcState(FileStore(dir, scope), scope)
        runBlocking { b.load() }
        assertEquals(Radix.HEX, b.radix)
        assertEquals("F1", b.editor.serialize().first)
        scope.cancel()
    }

    @Test fun tenToThePowerAfterANumberMultiplies() = withCalc { c ->
        val key = Action.Seq(listOf(Action.Times, Action.Ins("1"), Action.Ins("0"), Action.Tpl(Kind.POW)))
        c.act(Action.Ins("5")); c.act(key)
        assertEquals("5×10^()", c.editor.serialize().first)
        c.act(Action.Clear); c.act(key)
        assertEquals("10^()", c.editor.serialize().first)
        c.act(Action.Clear); c.act(Action.Ins("2")); c.act(Action.Ins("+")); c.act(key)
        assertEquals("2+10^()", c.editor.serialize().first)
    }

    @Test fun fractionKeyTakesTheWholeOperand() {
        fun frac(vararg codes: String): String {
            val e = Editor()
            codes.forEach(e::insert)
            e.insertStruct(Kind.FRAC)
            return e.serialize().first
        }
        assertEquals("frac(1.5ᴇ3,)", frac("1", ".", "5", "ᴇ", "3"))
        assertEquals("2+frac(1.5ᴇ−3,)", frac("2", "+", "1", ".", "5", "ᴇ", "−", "3"))
        assertEquals("2−frac(3,)", frac("2", "−", "3"))
        assertEquals("2+frac(5!,)", frac("2", "+", "5", "!"))
        assertEquals("frac((1+2)²,)", frac("(", "1", "+", "2", ")", "²"))
        assertEquals("2+frac(A12,)", frac("2", "+", "A", "1", "2"))
        assertEquals("2+frac(\$A\$1,)", frac("2", "+", "\$", "A", "\$", "1"))
        assertEquals("+frac(,)", frac("+"))
    }

    @Test fun referencesPastTheSheetAreErrors() {
        val e = SheetEngine(Env())
        val r = e.evaluate(mapOf(Cell(0, 0) to "A100+1", Cell(1, 0) to "Sum(A2:A100)", Cell(2, 0) to "A45+1"))
        assertEquals("Ref ERROR", r.getValue(Cell(0, 0)).error)
        assertEquals("Ref ERROR", r.getValue(Cell(1, 0)).error)
        assertNull(r.getValue(Cell(2, 0)).error)
    }

    @Test fun hiddenStatisticsColumnsLoseTheKeyboard() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val s = StatsState(FileStore(tmp.newFolder(), scope), scope) { env }
        s.chooseModel(Model.LINEAR)
        s.active = s.rows[1].y
        s.chooseModel(null)
        assertTrue(s.active === s.rows[1].x)
        s.toggleFreq(true)
        s.active = s.rows[0].f
        s.toggleFreq(false)
        assertTrue(s.active === s.rows[0].x)
        s.chooseModel(Model.LINEAR)
        s.active = s.estX
        s.chooseModel(null)
        assertNull(s.active)
        scope.cancel()
    }

    @Test fun changedMatrixIsComputedAgain() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val l = LinearState(FileStore(tmp.newFolder(), scope), scope) { env }
        fun eq(): Double {
            l.compute(vector = true)
            Thread.sleep(150)
            return (l.resultFor(true) as MV.S).v.toDouble()
        }
        l.matrices[0].cells[0][0].setPlain("2"); l.matrices[0].cells[1][1].setPlain("3")
        l.vectorExpr.act(Action.Ins("det(")); l.vectorExpr.act(Action.Ins("MatA"))
        near(6.0, eq())
        l.compute(vector = true)
        assertTrue(l.decimalFor(true)) // the second "=" still toggles
        l.matrices[0].cells[0][0].act(Action.Ins("0"))
        near(60.0, eq())
        l.resize(l.matrices[0], 1, 1)
        near(20.0, eq())
        scope.cancel()
    }

    @Test fun closeTicksGetEnoughDigits() {
        assertTrue(tick(1.0000001, 1e-7) != tick(1.0000002, 1e-7))
        assertEquals("0.3", tick(0.1 + 0.2, 0.1))
        assertEquals("−1.2e5", tick(-120000.0))
        assertEquals("250", tick(250.0, 50.0))
        assertEquals("2e−4", tick(0.0002))
    }

    @Test fun polynomialRootsOnceAndExact() {
        fun roots(s: String) = Solver(Evaluator(env)).solve(Parser(s).parse(), 0.0).roots
        assertEquals(listOf(1.0, 2.0), roots("(x−1)²(x−2)=0").map { it.value.toDouble() })
        assertEquals(2, roots("(x²−2)²=0").size)
        assertEquals(1, roots("x^4=0").size)
        near(kotlin.math.sqrt(2.0), roots("(x−√2)²=0").single().value.toDouble())
        near(kotlin.math.sqrt(2.0), roots("√2x=2").single().value.toDouble())
        assertEquals(2, roots("πx²−5x+1=0").size)
        roots("πx²−5x+1=0").forEach { near(0.0, Math.PI * it.value.toDouble() * it.value.toDouble() - 5 * it.value.toDouble() + 1) }
    }
}
