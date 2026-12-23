package com.zpyin.tools.plugin.axiom

import com.zpyin.tools.plugin.axiom.Action.Ins
import com.zpyin.tools.plugin.axiom.Action.Seq
import com.zpyin.tools.plugin.axiom.Action.Tpl
import com.zpyin.tools.plugin.axiom.edit.Format
import com.zpyin.tools.plugin.axiom.edit.Kind
import com.zpyin.tools.plugin.axiom.engine.Angle
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.Evaluator
import com.zpyin.tools.plugin.axiom.engine.FeatureKind
import com.zpyin.tools.plugin.axiom.engine.GraphEngine
import com.zpyin.tools.plugin.axiom.engine.LinearEvaluator
import com.zpyin.tools.plugin.axiom.engine.MV
import com.zpyin.tools.plugin.axiom.engine.NumberTheory
import com.zpyin.tools.plugin.axiom.engine.Parser
import com.zpyin.tools.plugin.axiom.engine.Q
import com.zpyin.tools.plugin.axiom.engine.Rational
import com.zpyin.tools.plugin.axiom.engine.toDouble
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Tests for the Axiom upgrade: expression-preserving continuation (no Ans replacement),
 * undo/redo, prime factorisation, mixed fractions, DMS, new functions, matrix trace/adjugate,
 * and interactive graph analysis.
 */
class UpgradeTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun withCalc(block: (CalcState) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val calc = CalcState(FileStore(tmp.newFolder("calc"), scope), scope)
            block(calc)
        } finally {
            scope.cancel()
        }
    }

    private fun evalSync(calc: CalcState, vararg actions: Action) {
        actions.forEach(calc::act)
        calc.act(Action.Equals)
        // Wait briefly for Dispatchers.Default worker to deliver result back to Unconfined scope.
        val deadline = System.currentTimeMillis() + 3000L
        while (calc.busy && System.currentTimeMillis() < deadline) Thread.sleep(5)
        assertFalse("Evaluation timed out", calc.busy)
    }

    private fun pow(n: String) = Seq(listOf(Tpl(Kind.POW), Ins(n), Action.Right))

    @Test
    fun secondEqualsAlwaysGivesDecimalWithDecimalPoint() {
        withCalc { c ->
            // 1 ÷ 3 = 1/3 -> press = again -> 0.3333333333 (contains '.', no duplicate history)
            evalSync(c, Ins("1"), Ins("÷"), Ins("3"))
            assertEquals("1/3", c.currentResultText())
            val historyCount = c.history.size
            c.act(Action.Equals)
            val decFrac = c.currentResultText()!!
            assertTrue("Expected decimal point, got: $decFrac", '.' in decFrac)
            assertTrue(decFrac.startsWith("0.333333"))
            assertEquals("Second = must not duplicate history", historyCount, c.history.size)

            // Pressing = a 3rd time toggles back to exact fraction
            c.act(Action.Equals)
            assertEquals("1/3", c.currentResultText())

            // √2 = √2 -> press = again -> 1.414213562
            c.act(Action.Clear)
            evalSync(c, Tpl(Kind.SQRT), Ins("2"), Action.Right)
            assertEquals("√2", c.currentResultText())
            c.act(Action.Equals)
            val decSurd = c.currentResultText()!!
            assertTrue("Expected decimal point, got: $decSurd", '.' in decSurd)
            assertTrue(decSurd.startsWith("1.4142135"))

            // Integer result 2 + 3 = 5 -> press = again -> 5.0 (guaranteed decimal point!)
            c.act(Action.Clear)
            evalSync(c, Ins("2"), Ins("+"), Ins("3"))
            assertEquals("5", c.currentResultText())
            c.act(Action.Equals)
            assertEquals("5.0", c.currentResultText())
        }
    }

    @Test
    fun continuationPreservesExpressionInsteadOfAns() {
        withCalc { c ->
            // 2 + 3 = 5, then + 4 -> "2+3+4" = 9 (no Ans, no unnecessary parens)
            evalSync(c, Ins("2"), Ins("+"), Ins("3"))
            assertEquals("5", c.currentResultText())
            c.act(Ins("+"))
            assertEquals("2+3+", c.editor.serialize().first)
            assertFalse("Must not replace expression with Ans", "Ans" in c.editor.serialize().first)
            evalSync(c, Ins("4"))
            assertEquals("9", c.currentResultText())

            // 2 + 3 + 4 = 9, then × 2 -> "(2+3+4)×2" = 18 (smart parens preserve precedence!)
            c.act(Ins("×"))
            assertEquals("(2+3+4)×", c.editor.serialize().first)
            evalSync(c, Ins("2"))
            assertEquals("18", c.currentResultText())

            // Same precedence ÷ 3 -> "(2+3+4)×2÷3" = 6 (no double parens!)
            c.act(Ins("÷"))
            assertEquals("(2+3+4)×2÷", c.editor.serialize().first)
            evalSync(c, Ins("3"))
            assertEquals("6", c.currentResultText())
        }
    }

    @Test
    fun continuationWithPowerPostfixAndFraction() {
        withCalc { c ->
            // 2 + 3 = 5, then x² -> (2+3)^(2) = 25
            evalSync(c, Ins("2"), Ins("+"), Ins("3"))
            c.act(pow("2"))
            assertEquals("(2+3)^(2)", c.editor.serialize().first)
            evalSync(c)
            assertEquals("25", c.currentResultText())

            // −5 = -5, then x² -> (−5)^(2) = 25 (protects unary minus)
            c.act(Action.Clear)
            evalSync(c, Ins("−"), Ins("5"))
            c.act(pow("2"))
            assertEquals("(−5)^(2)", c.editor.serialize().first)
            evalSync(c)
            assertEquals("25", c.currentResultText())

            // Single number 5 = 5, then x² -> 5^(2) = 25 (no superfluous parens)
            c.act(Action.Clear)
            evalSync(c, Ins("5"))
            c.act(pow("2"))
            assertEquals("5^(2)", c.editor.serialize().first)
            evalSync(c)
            assertEquals("25", c.currentResultText())

            // 2 + 3 = 5, then ▭⁄▭ then 5 -> frac(2+3,5) = 1
            c.act(Action.Clear)
            evalSync(c, Ins("2"), Ins("+"), Ins("3"))
            c.act(Tpl(Kind.FRAC))
            evalSync(c, Ins("5"))
            assertEquals("frac(2+3,5)", c.editor.serialize().first)
            assertEquals("1", c.currentResultText())

            // 2 + 3 = 5, then ! -> (2+3)! = 120
            c.act(Action.Clear)
            evalSync(c, Ins("2"), Ins("+"), Ins("3"))
            evalSync(c, Ins("!"))
            assertEquals("(2+3)!", c.editor.serialize().first)
            assertEquals("120", c.currentResultText())

            // Typing a new digit after "=" still starts a fresh expression
            c.act(Ins("7"))
            assertEquals("7", c.editor.serialize().first)
        }
    }

    @Test
    fun continuationAfterSolveDoesNotUseAnsOrBreakSyntax() {
        withCalc { c ->
            listOf(Ins("x"), Ins("−"), Ins("4"), Ins("="), Ins("0")).forEach(c::act)
            c.act(Action.Solve)
            val deadline = System.currentTimeMillis() + 3000L
            while (c.busy && System.currentTimeMillis() < deadline) Thread.sleep(5)
            assertEquals("x = 4", c.currentResultText())

            c.act(Ins("+"))
            assertFalse("Ans" in c.editor.serialize().first)
            assertEquals("4+", c.editor.serialize().first)
            evalSync(c, Ins("1"))
            assertEquals("5", c.currentResultText())
        }
    }

    @Test
    fun undoAndRedoWorkIncludingClearAndSequences() {
        withCalc { c ->
            assertFalse(c.canUndo)
            c.act(Ins("1"))
            c.act(Ins("+"))
            c.act(Ins("2"))
            assertEquals("1+2", c.editor.serialize().first)
            assertTrue(c.canUndo)

            // Sequence x² undoes in one step
            c.act(pow("2"))
            assertEquals("1+2^(2)", c.editor.serialize().first)
            c.undo()
            assertEquals("1+2", c.editor.serialize().first)
            assertTrue(c.canRedo)
            c.redo()
            assertEquals("1+2^(2)", c.editor.serialize().first)

            // Accidental AC is undoable
            c.act(Action.Clear)
            assertTrue(c.editor.isEmpty)
            c.undo()
            assertEquals("1+2^(2)", c.editor.serialize().first)
        }
    }

    @Test
    fun primeFactorizationAndFormatting() {
        assertEquals(listOf(2L to 3, 3L to 2, 5L to 1), NumberTheory.factorize(360))
        assertEquals(listOf(17L to 1), NumberTheory.factorize(17))
        assertEquals(listOf(999_979L to 1, 999_983L to 1), NumberTheory.factorize(999_979L * 999_983L))
        assertTrue(NumberTheory.factorize(1).isEmpty())
        assertTrue(NumberTheory.factorize(0).isEmpty())

        assertEquals("2³×3²×5", Format.text(Format.factors(360)!!))
        assertEquals("−2²×3", Format.text(Format.factors(-12)!!))
        assertEquals("17", Format.text(Format.factors(17)!!))
        assertNull(Format.factors(1))
    }

    @Test
    fun mixedFractionsAndDmsFormattingAndEval() {
        assertEquals("2 1/3", Format.text(Format.mixed(Rational.of(7, 3))!!))
        assertEquals("−2 1/3", Format.text(Format.mixed(Rational.of(-7, 3))!!))
        assertNull(Format.mixed(Rational.of(2, 3)))
        assertNull(Format.mixed(Rational.of(6, 3)))

        assertEquals("12° 30′ 18″", Format.text(Format.dms(12.505)!!))
        assertEquals("−1° 30′ 0″", Format.text(Format.dms(-1.5)!!))
        assertEquals("1° 0′ 0″", Format.text(Format.dms(0.9999999)!!))

        val ev = Evaluator(Env())
        assertEquals(12.505, ev.eval(Parser("dms(12,30,18)").parse()).toDouble(), 1e-12)
        assertEquals(-1.5, ev.eval(Parser("dms(−1,30)").parse()).toDouble(), 1e-12)
    }

    @Test
    fun newTrigLog2AndMatrixTraceAdjugate() {
        val env = Env().also { it.angle = Angle.DEG }
        val ev = Evaluator(env)
        assertEquals(3.0, ev.eval(Parser("log2(8)").parse()).toDouble(), 1e-12)
        assertEquals(2.0, ev.eval(Parser("sec(60)").parse()).toDouble(), 1e-12)
        assertEquals(2.0, ev.eval(Parser("csc(30)").parse()).toDouble(), 1e-12)
        assertEquals(1.0, ev.eval(Parser("cot(45)").parse()).toDouble(), 1e-12)

        val a = MV.M(listOf(listOf(Q(1), Q(2)), listOf(Q(3), Q(4))))
        val lin = LinearEvaluator(env, mapOf("MatA" to a))
        assertEquals(5.0, (lin.eval(Parser("tr(MatA)").parse()) as MV.S).v.toDouble(), 1e-12)
        // adj([[1,2],[3,4]]) = [[4,-2],[-3,1]]; A * adj(A) = det(A) * I = -2 * I
        val adj = lin.eval(Parser("adj(MatA)").parse()) as MV.M
        assertEquals(4.0, adj.rows[0][0].toDouble(), 1e-12)
        assertEquals(-2.0, adj.rows[0][1].toDouble(), 1e-12)
        assertEquals(-3.0, adj.rows[1][0].toDouble(), 1e-12)
        assertEquals(1.0, adj.rows[1][1].toDouble(), 1e-12)
    }

    @Test
    fun graphEngineFindsRootsExtremaIntersectionsAndRejectsPoles() {
        val env = Env().also { it.angle = Angle.RAD }
        val ev = Evaluator(env)

        // f(x) = x² - 4 -> roots at -2 and 2, y-intercept and local min at (0, -4)
        val parabola = Parser("x^2−4").parse()
        val f1 = GraphEngine.analyzeCurve(ev, parabola, 0, -5.0, 5.0)
        val roots = f1.filter { it.kind == FeatureKind.ROOT }.map { it.x }.sorted()
        assertEquals(2, roots.size)
        assertEquals(-2.0, roots[0], 1e-4)
        assertEquals(2.0, roots[1], 1e-4)
        val minPt = f1.firstOrNull { it.kind == FeatureKind.MIN }
        assertNotNull(minPt)
        assertEquals(0.0, minPt!!.x, 1e-4)
        assertEquals(-4.0, minPt.y, 1e-4)

        // 1/x has a pole at 0, NOT a root
        val pole = Parser("1÷x").parse()
        val poleRoots = GraphEngine.analyzeCurve(ev, pole, 0, -5.0, 5.0).filter { it.kind == FeatureKind.ROOT }
        assertTrue("Vertical asymptote must not be reported as a root", poleRoots.isEmpty())

        // Intersections of x² and x + 2 -> (-1, 1) and (2, 4)
        val f = Parser("x^2").parse()
        val g = Parser("x+2").parse()
        val hits = GraphEngine.findIntersections(ev, f, g, 0, 1, -5.0, 5.0).sortedBy { it.x }
        assertEquals(2, hits.size)
        assertEquals(-1.0, hits[0].x, 1e-4)
        assertEquals(1.0, hits[0].y, 1e-4)
        assertEquals(2.0, hits[1].x, 1e-4)
        assertEquals(4.0, hits[1].y, 1e-4)
    }
}
