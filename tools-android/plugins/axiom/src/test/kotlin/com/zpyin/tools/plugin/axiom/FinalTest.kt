package com.zpyin.tools.plugin.axiom

import com.zpyin.tools.plugin.axiom.edit.DisplayMode
import com.zpyin.tools.plugin.axiom.edit.Format
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.edit.Kind
import com.zpyin.tools.plugin.axiom.engine.*
import com.zpyin.tools.plugin.axiom.modes.Dist
import com.zpyin.tools.plugin.axiom.modes.DistFn
import com.zpyin.tools.plugin.axiom.modes.DistState
import com.zpyin.tools.plugin.axiom.modes.LinearState
import com.zpyin.tools.plugin.axiom.modes.TableState
import com.zpyin.tools.plugin.axiom.ui.Key
import com.zpyin.tools.plugin.axiom.ui.Tab
import com.zpyin.tools.plugin.axiom.ui.mainKeys
import com.zpyin.tools.plugin.axiom.ui.tabKeys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.math.abs

/** Behaviour fixed or added in 1.2.0. */
class FinalTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun env(angle: Angle = Angle.DEG, complex: Boolean = false) = Env().also { it.angle = angle; it.complex = complex }
    private fun text(s: String, e: Env = env(), decimal: Boolean = false, o: FormatOptions = FormatOptions(angle = e.angle)) =
        Format.text(Format.row(Evaluator(e).eval(Parser(s).parse()), o, decimal))
    private fun mathError(block: () -> Unit) { try { block(); fail("expected Math ERROR") } catch (_: MathError) {} }

    private fun <T> scoped(block: (CoroutineScope) -> T): T {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        return try { block(scope) } finally { scope.cancel() }
    }

    private fun wait(what: String, until: () -> Boolean) {
        val end = System.nanoTime() + 5_000_000_000
        while (!until()) { if (System.nanoTime() > end) fail("timed out: $what"); Thread.sleep(3) }
    }

    private fun withCalc(block: (CalcState) -> Unit) = scoped { s -> block(CalcState(FileStore(tmp.newFolder(), s), s)) }
    private fun CalcState.type(vararg codes: String) = codes.forEach { act(Action.Ins(it)) }
    private fun CalcState.go(a: Action) { act(a); wait("$a") { !busy } }

    // ---------------------------------------------------------------- calculator screen

    @Test fun storeComputesTheTypedExpressionFirst() = withCalc { c ->
        c.type("2"); c.go(Action.Equals)
        c.type("7")
        c.act(Action.Store); c.go(Action.Var("A"))
        wait("A") { c.env["A"] == Q(7) }
    }

    @Test fun equalsRecomputesAfterTheAngleOrAVariableChanged() = withCalc { c ->
        c.type("sin(", "3", "0", ")"); c.go(Action.Equals)
        assertEquals("1/2", c.currentResultText())
        c.cycleAngle() // RAD
        c.go(Action.Equals)
        assertEquals("−0.9880316241", c.currentResultText())
        c.go(Action.Equals) // unchanged now: toggles the form
        assertEquals(ResultView.DECIMAL, c.resultView)
    }

    @Test fun repeatedEqualsIteratesAns() = withCalc { c ->
        c.type("3"); c.go(Action.Equals)
        c.act(Action.Var("Ans")); c.type("×", "2")
        repeat(3) { c.go(Action.Equals) }
        assertEquals("24", c.currentResultText())
    }

    @Test fun editingRemovesTheOldResultAndShowsThePreview() = withCalc { c ->
        c.type("2", "+", "2"); c.go(Action.Equals)
        c.type("9")
        assertTrue(c.lines.isEmpty())
        wait("preview") { c.preview != null }
        assertEquals("9", Format.text(c.preview!!))
    }

    @Test fun acStopsALongCalculation() = withCalc { c ->
        c.act(Action.Tpl(Kind.SUM)); c.act(Action.Tpl(Kind.SUM)); c.type("x")
        c.act(Action.Left); c.type("9", "9", "9", "9", "9", "9")
        c.act(Action.Left); c.type("1")
        c.editor.cursor = com.zpyin.tools.plugin.axiom.edit.Cursor((c.editor.root.items[0] as com.zpyin.tools.plugin.axiom.edit.Struct).slots[0], 0)
        c.type("1")
        c.editor.cursor = com.zpyin.tools.plugin.axiom.edit.Cursor((c.editor.root.items[0] as com.zpyin.tools.plugin.axiom.edit.Struct).slots[1], 0)
        c.type("9", "9", "9", "9", "9", "9")
        c.act(Action.Equals)
        assertTrue(c.busy)
        c.act(Action.Clear)
        wait("stop") { !c.busy }
        assertTrue(c.history.isEmpty())
    }

    @Test fun polKeepsPreAnsAndStoresR() = withCalc { c ->
        c.type("5"); c.go(Action.Equals)
        c.type("6"); c.go(Action.Equals)
        c.type("Pol(", "3", ",", "4", ")"); c.go(Action.Equals)
        assertEquals(Q(5), c.env["PreAns"])
        c.act(Action.Store); c.act(Action.Var("B"))
        assertEquals(Q(5), c.env["B"])
    }

    @Test fun insertedNumbersDoNotMergeWithTheExpression() = withCalc { c ->
        c.type("2"); c.insertNumber("3")
        assertEquals("2×3", c.editor.serialize().first)
        c.insertNumber("-1.5E-7")
        assertEquals("2×3×(−1.5ᴇ−7)", c.editor.serialize().first)
    }

    @Test fun systemKeepsItsCellsAndTakesKeyboardNumbers() = withCalc { c ->
        c.systemCells(2)[0] = "1"
        assertEquals("1", c.systemCells(2)[0])
        c.type("8")
        c.solveSystem(listOf(listOf("1e-13", "0", "2e-13"), listOf("0", "0,5", "2")))
        wait("system") { !c.busy }
        assertEquals("x = 2   y = 4", c.currentResultText())
        assertTrue(c.editor.isEmpty)
        c.recall(c.history.first())
        assertEquals(2, c.lines.size)
    }

    // ---------------------------------------------------------------- engine

    @Test fun solverHandlesLargeCoefficientsAndUnderflow() {
        fun solve(s: String) = Solver(Evaluator(env(Angle.RAD))).solve(Parser(s).parse(), 0.0).roots.map { it.value }
        val start = System.nanoTime()
        solve("963761198400x³+x²-7x+963761198400=0")
        assertTrue("too slow", System.nanoTime() - start < 5_000_000_000)
        assertEquals(listOf<Num>(Q(-3), Q(Rational.of(2, 7)), Q(1000003)), solve("(7x-2)(x+3)(x-1000003)=0"))
        for (s in listOf("e^(-x)=0", "e^(-x^(2))=0")) try { fail("$s gave ${solve(s)}") } catch (_: SolveError) {}
        assertNotNull(solve("floor(x)=0"))
    }

    @Test fun meaninglessCalculusIsAnError() {
        for (s in listOf("integ(1÷x,0,1)", "integ(1÷x,-1,2)", "integ(1÷x²,-1,2)", "deriv(√(x),0)", "deriv(floor(x),2)", "deriv(x^(1÷3),0)")) mathError { text(s) }
    }

    @Test fun baseNRejectsMoreThan32Bits() {
        mathError { BaseN.eval("4294967296", Radix.DEC, env()) }
        assertEquals(-1, BaseN.eval("FFFFFFFF", Radix.HEX, env()))
        mathError { BaseN.eval("1FFFFFFFF", Radix.HEX, env()) }
    }

    @Test fun complexFunctionsAndDisplay() {
        val c = env(Angle.RAD, complex = true)
        assertEquals("−1", text("e^(iπ)", c))
        assertEquals("0.8414709848i", text("sinh(i)", c))
        assertEquals("i", text("√(-1)", c))
        assertEquals("5∠−60", text("10∠0÷2∠60", o = FormatOptions(polar = true)))
        assertEquals("3", text("log2(8)", c))
        assertEquals("3+4.532360142i", text("log2(-8)", c))
    }

    @Test fun fixZeroHasNoDecimals() {
        assertEquals("3", Format.text(Format.row(Q(3), FormatOptions(mode = DisplayMode.Fix(0)), true, ensureDecimalPoint = true)))
        assertEquals("3.0", Format.text(Format.row(Q(3), FormatOptions(), true, ensureDecimalPoint = true)))
    }

    @Test fun zeroCelsiusIsZero() {
        val t = Units.categories.first { it.name == "Temperature" }.units.associateBy { it.symbol }
        fun conv(v: Double, a: String, b: String) = Units.convert(v, t.getValue(a), t.getValue(b))
        assertEquals(0.0, conv(32.0, "°F", "°C"), 0.0)
        assertEquals(0.0, conv(-459.67, "°F", "K"), 0.0)
        assertEquals(212.0, conv(100.0, "°C", "°F"), 1e-9)
    }

    @Test fun matrixFractionsAndScalarPostfixes() {
        val m = mapOf("MatA" to MV.M(listOf(listOf(Q(1), Q(2)), listOf(Q(3), Q(7)))) as MV)
        fun lin(s: String) = LinearEvaluator(env(), m).eval(Parser(s).parse())
        assertEquals(MV.M(listOf(listOf(Q(Rational.of(1, 2)), Q(1)), listOf(Q(Rational.of(3, 2)), Q(Rational.of(7, 2))))), lin("frac(MatA,2)"))
        assertEquals(MV.S(Q(24)), lin("(det(MatA)+3)!"))
    }

    @Test fun sheetAggregatesTakeSeveralArguments() {
        fun cell(s: String): CellValue {
            val cells = mapOf(Cell(0, 0) to "2", Cell(0, 1) to "3", Cell(1, 0) to "10", Cell(3, 0) to s)
            return SheetEngine(env()).evaluate(cells).getValue(Cell(3, 0))
        }
        assertEquals(Q(15), cell("Sum(A1:A2,B1)").num)
        assertEquals(Q(21), cell("Sum(A1,frac(B1,2),2×(3+4))").num)
        assertEquals(Q(10), cell("Max(A1:B2)").num)
        assertEquals(Q(8), cell("Sum(A1:A2)+A2").num)
        assertEquals(Q(5), cell("Mean(A1:A2)×2").num)
        assertEquals("Circular ERROR", cell("Sum(A1:D1)").error)
        assertEquals("Ref ERROR", cell("Sum(A1:A99)").error)
    }

    @Test fun polesAreNotJoined() {
        val (_, ys) = GraphEngine.sample(Evaluator(env(Angle.RAD)), Parser("0.01÷x").parse(), -10.0, 10.0)
        assertTrue(ys.any { it.isNaN() })
        val (_, line) = GraphEngine.sample(Evaluator(env(Angle.RAD)), Parser("x³").parse(), -10.0, 10.0)
        assertFalse(line.any { it.isNaN() })
    }

    // ---------------------------------------------------------------- distributions

    @Test fun inverseDistributionsMatchTheTables() {
        fun near(want: Double, got: Double) = assertTrue("$want / $got", abs(want / got - 1) < 1e-9)
        near(2.2281388519649385, Distributions.studentTInv(0.975, 10.0))
        near(-2.2281388519649385, Distributions.studentTInv(0.975, 10.0, Tail.RIGHT))
        near(2.2281388519649385, Distributions.studentTInv(0.95, 10.0, Tail.CENTER))
        near(18.307038053275146, Distributions.chiSquareInv(0.95, 10.0))
        near(3.940299136146, Distributions.chiSquareInv(0.95, 10.0, Tail.RIGHT))
        near(3.325834529923155, Distributions.fInv(0.95, 5.0, 10.0))
        for (p in listOf(1e-9, 0.2, 0.7, 1 - 1e-9)) {
            near(p, Distributions.chiSquareCdf(Distributions.chiSquareInv(p, 0.7), 0.7))
            near(p, Distributions.fCdf(Distributions.fInv(p, 1.5, 4.0), 1.5, 4.0))
            near(p, Distributions.studentTCdf(Distributions.studentTInv(p, 1.0), 1.0))
        }
    }

    @Test fun distributionInputsSurviveAReopen() {
        val dir = tmp.newFolder()
        scoped { s ->
            val d = DistState(FileStore(dir, s), s) { env() }
            d.select(Dist.CHI2); d.select(DistFn.INV)
            d.field("df").act(Action.Clear); d.field("df").act(Action.Ins("4"))
            wait("χ²") { d.outcome?.text == "x = 9.487729037" }
        }
        scoped { s ->
            val d = DistState(FileStore(dir, s), s) { env() }
            wait("file") { java.io.File(dir, "dist").let { it.exists() && "CHI2.df\t4;" in it.readText() } }
            runBlocking { d.load() }
            assertEquals(Dist.CHI2 to DistFn.INV, d.dist to d.fn)
            assertEquals("4", d.field("df").text())
        }
    }

    // ---------------------------------------------------------------- matrix, table

    @Test fun matrixResultLeavesWithItsExpressionWhichIsSaved() {
        val dir = tmp.newFolder()
        scoped { s ->
            val l = LinearState(FileStore(dir, s), s) { env() }
            l.matrixExpr.act(Action.Ins("det(")); l.matrixExpr.act(Action.Ins("MatA")); l.matrixExpr.act(Action.Equals)
            wait("det") { l.resultFor(false) != null }
            l.matrixExpr.act(Action.Ins(")"))
            assertNull(l.resultFor(false))
            wait("file") { java.io.File(dir, "linear").let { it.exists() && "MatExpr\tdet(;MatA;);" in it.readText() } }
        }
        scoped { s ->
            val l = LinearState(FileStore(dir, s), s) { env() }
            runBlocking { l.load() }
            assertEquals("det(MatA)", l.matrixExpr.text())
        }
    }

    @Test fun tableFollowsTheAngleUnit() = scoped { s ->
        val e = env()
        val t = TableState(FileStore(tmp.newFolder(), s), s) { e }
        t.f.setPlain("sin(x)"); t.compute()
        wait("DEG") { t.outcome != null }
        val before = t.outcome!!.rows[0].f!!
        e.angle = Angle.RAD
        t.refresh()
        wait("RAD") { abs(t.outcome!!.rows[0].f!! - before) > 0.5 }
    }

    // ---------------------------------------------------------------- every key

    /** Every key of every tab types something the parser understands (with an operand on each side where it needs one). */
    @Test fun everyKeyIsUnderstood() {
        val bad = ArrayList<String>()
        fun codes(k: Key): List<Pair<String, Action>> = listOfNotNull(k.action?.let { k.label to it }) + (k.alt?.let(::codes) ?: emptyList())
        for (tab in Tab.entries - Tab.BASE - Tab.SHEET) for ((label, a) in (tabKeys(tab, null, false, false) {} + mainKeys()).flatten().flatMap(::codes)) {
            if (a !is Action.Ins || a.code in setOf(",", "=", ".", "(", ")")) continue
            val tries = listOf(a.code, "3${a.code}2", "2${a.code}", a.code + "2)", a.code + "2,3)", a.code + "MatA)", a.code + "VctA,VctB)")
            if (tries.none { runCatching { Parser(it).parse() }.isSuccess }) bad += "$tab $label"
        }
        assertEquals(emptyList<String>(), bad)
    }
}
