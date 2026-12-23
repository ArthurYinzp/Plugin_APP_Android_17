package com.zpyin.tools.plugin.axiom

import com.zpyin.tools.plugin.axiom.edit.DisplayMode
import com.zpyin.tools.plugin.axiom.edit.Editor
import com.zpyin.tools.plugin.axiom.edit.Format
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.edit.Kind
import com.zpyin.tools.plugin.axiom.edit.Row
import com.zpyin.tools.plugin.axiom.edit.Struct
import com.zpyin.tools.plugin.axiom.edit.Sym
import com.zpyin.tools.plugin.axiom.edit.shiftReferences
import com.zpyin.tools.plugin.axiom.edit.Grid
import com.zpyin.tools.plugin.axiom.engine.Area
import com.zpyin.tools.plugin.axiom.engine.Cell
import com.zpyin.tools.plugin.axiom.engine.Cplx
import com.zpyin.tools.plugin.axiom.engine.DimensionError
import com.zpyin.tools.plugin.axiom.engine.Distributions
import com.zpyin.tools.plugin.axiom.engine.LinearEvaluator
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.Evaluator
import com.zpyin.tools.plugin.axiom.engine.FunctionTable
import com.zpyin.tools.plugin.axiom.engine.MathError
import com.zpyin.tools.plugin.axiom.engine.Model
import com.zpyin.tools.plugin.axiom.engine.Ops
import com.zpyin.tools.plugin.axiom.engine.Parser
import com.zpyin.tools.plugin.axiom.engine.Real
import com.zpyin.tools.plugin.axiom.engine.SolveError
import com.zpyin.tools.plugin.axiom.engine.Solver
import com.zpyin.tools.plugin.axiom.engine.toDouble
import com.zpyin.tools.plugin.axiom.engine.MV
import com.zpyin.tools.plugin.axiom.engine.Num
import com.zpyin.tools.plugin.axiom.engine.Q
import com.zpyin.tools.plugin.axiom.engine.Rational
import com.zpyin.tools.plugin.axiom.engine.SheetEngine
import com.zpyin.tools.plugin.axiom.engine.Stats
import com.zpyin.tools.plugin.axiom.engine.SyntaxError
import com.zpyin.tools.plugin.axiom.modes.describe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Spreadsheet copy / fill references, weighted quartiles, history text and damaged saved state. */
class PolishTest {
    private fun row(s: String) = Row().also { r -> s.forEach { r.insert(r.items.size, Sym(it.toString())) } }
    private fun text(r: Row) = Editor.serialize(r).first
    private fun shift(s: String, dc: Int, dr: Int) = text(shiftReferences(row(s), dc, dr, Cell.COLS, Cell.ROWS))

    @Test fun relativeAndAbsoluteReferences() {
        assertEquals("B2+C3", shift("A1+B2", 1, 1))
        assertEquals("\$A\$1+B3", shift("\$A\$1+A2", 1, 1))
        assertEquals("\$A2×C\$1", shift("\$A1×B\$1", 1, 1))
        // Ranges move as two references; the function name is left alone.
        val sum = Row().also { r ->
            r.insert(0, Sym("Sum("))
            "A1:A5)".forEach { r.insert(r.items.size, Sym(it.toString())) }
        }
        assertEquals("Sum(A3:A7)", text(shiftReferences(sum, 0, 2, Cell.COLS, Cell.ROWS)))
        // Inside templates too.
        val frac = Row().also { it.insert(0, Struct(Kind.FRAC, listOf(row("A1"), row("2")))) }
        assertEquals("frac(B1,2)", text(shiftReferences(frac, 1, 0, Cell.COLS, Cell.ROWS)))
        // Off the sheet.
        assertEquals("#REF+1", shift("A1+1", -1, 0))
        assertEquals("#REF", shift("A45", 0, 1))
        // Numbers and variables that only look like references stay.
        assertEquals("2×A+10", shift("2×A+10", 1, 1))
    }

    @Test fun absoluteReferencesEvaluate() {
        val r = SheetEngine(Env()).evaluate(mapOf(Cell(0, 0) to "4", Cell(1, 0) to "\$A\$1×2", Cell(1, 1) to "#REF+1"))
        assertEquals(8.0, r.getValue(Cell(1, 0)).num!!.let { (it as Q).v.num.toDouble() }, 0.0)
        assertEquals("Ref ERROR", r.getValue(Cell(1, 1)).error)
        assertEquals(setOf(Cell(0, 0)), SheetEngine.references("\$A\$1×2"))
    }

    @Test fun weightedQuartiles() {
        // Weights 0.5, 1.5, 1, 1 (total 4): Q1 at 1 → 2; the median lands on 2 exactly → (2+3)/2; Q3 → (3+4)/2.
        val s = Stats.oneVar(listOf(1.0, 2.0, 3.0, 4.0), listOf(0.5, 1.5, 1.0, 1.0))
        assertEquals(2.0, s.q1, 1e-12)
        assertEquals(2.5, s.median, 1e-12)
        assertEquals(3.5, s.q3, 1e-12)
        assertEquals(2.625, s.mean, 1e-12)
        // A single weighted value.
        val one = Stats.oneVar(listOf(7.0), listOf(0.3))
        assertTrue(one.q1 == 7.0 && one.median == 7.0 && one.q3 == 7.0)
    }

    @Test fun historyText() {
        val o = FormatOptions()
        val m = MV.M(listOf(listOf(Q(1), Q(-2)), listOf(Q(Rational.of(1, 2)) as Num, Q(3))))
        assertEquals("[[1,−2],[1/2,3]]", describe(m, o))
        assertEquals("[1,2,3]", describe(MV.V(listOf(Q(1), Q(2), Q(3))), o))
        assertEquals("5", describe(MV.S(Q(5)), o))
    }

    @Test fun damagedSavedStateLoadsEmpty() {
        assertTrue(Editor.decode("{NOPE|1;}").items.isEmpty())
        val good = Editor.encode(row("A1+2"))
        assertEquals("A1+2", text(Editor.decode(good)))
    }

    @Test fun overflowIsMathError() {
        val e = Env()
        for (s in listOf("10^400", "200!", "1ᴇ400", "1ᴇ300×1ᴇ300")) {
            try {
                Evaluator(e).eval(Parser(s).parse())
                fail(s)
            } catch (_: MathError) {
            }
        }
        // Underflow is just zero.
        assertEquals(0.0, Evaluator(e).eval(Parser("10^(−400)").parse()).toDouble(), 0.0)
    }

    private fun enc(s: String) = Editor.encode(row(s))
    private fun plain(sheet: Map<Cell, String>, c: String) = sheet[Cell(c[0] - 'A', c.drop(1).toInt() - 1)]?.let { text(Editor.decode(it)) }
    private fun cell(c: String) = Cell(c[0] - 'A', c.drop(1).toInt() - 1)

    @Test fun rangeCopyCutPasteFill() {
        val sheet = HashMap<Cell, String>()
        sheet[cell("A1")] = enc("1"); sheet[cell("A2")] = enc("2"); sheet[cell("A3")] = enc("3")
        sheet[cell("B1")] = enc("A1×2"); sheet[cell("B2")] = enc("\$A\$1+A2")
        // Copy A1:B2 to C3: relative references move two columns and two rows.
        Grid.paste(sheet, Grid.copy(sheet, Area(cell("A1"), cell("B2"))), cell("C3"))
        assertEquals("1", plain(sheet, "C3")); assertEquals("C3×2", plain(sheet, "D3")); assertEquals("\$A\$1+C4", plain(sheet, "D4"))
        // Cut B1:B2 to E1: formulas move unchanged and the source is emptied.
        val cut = Grid.copy(sheet, Area(cell("B1"), cell("B2")), cut = true)
        Grid.clear(sheet, Area(cell("B1"), cell("B2")))
        Grid.paste(sheet, cut, cell("E1"))
        assertEquals(null, plain(sheet, "B1")); assertEquals("A1×2", plain(sheet, "E1")); assertEquals("\$A\$1+A2", plain(sheet, "E2"))
        // Fill down over a selection, and from a single cell guided by the column to the left.
        sheet[cell("B1")] = enc("A1^2")
        assertEquals(Area(cell("B1"), cell("B3")), Grid.fillDown(sheet, Area(cell("B1"))))
        assertEquals("A3^2", plain(sheet, "B3"))
        Grid.fillDown(sheet, Area(cell("A1"), cell("A5")))
        assertEquals("1", plain(sheet, "A5"))
        // Fill right: one cell, then over a wider selection.
        sheet[cell("A6")] = enc("A5+1")
        Grid.fillRight(sheet, Area(cell("A6")))
        assertEquals("B5+1", plain(sheet, "B6"))
        Grid.fillRight(sheet, Area(cell("A6"), cell("D6")))
        assertEquals("D5+1", plain(sheet, "D6"))
        // Pasting near the edge drops what falls off.
        Grid.paste(sheet, Grid.copy(sheet, Area(cell("A1"), cell("B1"))), cell("E45"))
        assertEquals("1", plain(sheet, "E45"))
        assertEquals("C1:D4", Area(cell("D4"), cell("C1")).name)
    }

    @Test fun complexMatrices() {
        val env = Env().also { it.complex = true }
        val i = Cplx(0.0, 1.0)
        val a = MV.M(listOf(listOf(Q(1), i), listOf(Cplx(2.0, -1.0), Q(3))))
        val vals = mapOf("MatA" to a, "VctA" to MV.V(listOf(Cplx(3.0, 4.0), Q(0))))
        fun ev(src: String) = LinearEvaluator(env, vals).eval(Parser(src).parse())
        // det = 3 − i(2 − i) = 3 − 2i − 1 = 2 − 2i
        val det = (ev("det(MatA)") as MV.S).v as Cplx
        assertEquals(2.0, det.re, 1e-12); assertEquals(-2.0, det.im, 1e-12)
        // A·A⁻¹ = I
        val id = ev("MatA×MatA⁻¹") as MV.M
        for (r in 0..1) for (c in 0..1) assertEquals(if (r == c) 1.0 else 0.0, id.rows[r][c].toDouble(), 1e-12)
        // Conjugate transpose.
        val h = ev("trnH(MatA)") as MV.M
        assertEquals(Cplx(0.0, -1.0), h.rows[1][0]); assertEquals(Cplx(2.0, 1.0), h.rows[0][1])
        assertEquals(5.0, (ev("norm(VctA)") as MV.S).v.toDouble(), 1e-12)
        assertEquals(2.0, (ev("rank(MatA)") as MV.S).v.toDouble(), 0.0)
    }

    @Test fun cursorSurvivesSaving() {
        val e = Editor()
        e.insert("2"); e.insertNode(Struct(Kind.FRAC)); e.insert("1"); e.right(); e.insert("4"); e.left()
        val enc = Editor.encode(e.root)
        val path = e.cursorPath()
        val back = Editor().also { it.load(Editor.decode(enc)); it.restoreCursor(path) }
        assertEquals(e.cursor.index, back.cursor.index)
        assertEquals(1, back.cursor.row.owner!!.parent!!.items.indexOf(back.cursor.row.owner!!))
        assertEquals(1, back.cursor.row.owner!!.slots.indexOf(back.cursor.row))
        // A stale path leaves the cursor at the end.
        val other = Editor().also { it.load(row("12")); it.restoreCursor("5.0:1") }
        assertEquals(2, other.cursor.index)
    }

    @Test fun edgeCaseRegressions() {
        val env = Env()
        val ev = Evaluator(env)
        // 1. poissonInv must reject huge lambda instead of overflowing Long into an infinite loop.
        try { Distributions.poissonInv(0.5, 1e20); fail() } catch (_: MathError) {}
        // 2. FunctionTable.rows must reject overflowing span instead of wrapping Long.MAX_VALUE + 1.
        try { FunctionTable.rows(-1e308, 1e308, 1.0); fail() } catch (_: MathError) {}
        // 3. RanInt must reject span == Int.MAX_VALUE instead of throwing IllegalArgumentException.
        try { ev.eval(Parser("RanInt(0,2147483647)").parse()); fail() } catch (_: MathError) {}
        // 4. round with huge second argument must clamp instead of truncating 32 bits.
        assertEquals("1.23", Format.text(Format.row(ev.eval(Parser("round(1.23,10^20)").parse()), FormatOptions(), true)))
        // 5. Complex-step derivative must not return garbage outside real domain or with i.
        try { ev.eval(Parser("deriv(ln(x),-1)").parse()); fail() } catch (_: MathError) {}
        try { ev.eval(Parser("deriv(sqrt(x),-1)").parse()); fail() } catch (_: MathError) {}
        try { ev.eval(Parser("deriv(x^2+i,1)").parse()); fail() } catch (_: MathError) {}
        // 6. Solver must reject poles and runaway asymptotic tails (1/x = 0 and 1/(x - 0.123456) = 0 have no solution).
        try { Solver(ev).solve(Parser("1÷x=0").parse(), 0.5); fail() } catch (_: SolveError) {}
        try { Solver(ev).solve(Parser("1÷(x-0.123456)=0").parse(), 0.0); fail() } catch (_: SolveError) {}
        // 7. Linear: scalar norm returns |x|, non-integer iden fails, tiny scientific matrix is not singular.
        val lin = LinearEvaluator(env, mapOf("MatA" to MV.M(listOf(listOf(Real(1e-13), Q(0)), listOf(Q(0), Real(1e-13))))))
        assertEquals(5.0, (lin.eval(Parser("norm(-5)").parse()) as MV.S).v.toDouble(), 0.0)
        assertEquals(5.0, (lin.eval(Parser("norm(3+4i)").parse()) as MV.S).v.toDouble(), 1e-12)
        try { lin.eval(Parser("iden(2.7)").parse()); fail() } catch (_: DimensionError) {}
        assertEquals(2.0, (lin.eval(Parser("rank(MatA)").parse()) as MV.S).v.toDouble(), 0.0)
        assertEquals(1e-26, (lin.eval(Parser("det(MatA)").parse()) as MV.S).v.toDouble(), 1e-38)
        // 8. Complex division avoids spurious overflow via Smith's formula.
        val q = Ops(complex = true).div(Cplx(1e200, 1e200), Cplx(1e200, 1e200))
        assertEquals(1.0, q.toDouble(), 1e-12)
        // 9. Format.decimalParts uses BigDecimal.valueOf (1.005 in Fix 2 rounds to 1.01) and rejects NaN/Inf.
        assertEquals("1.01", Format.decimalParts(1.005, FormatOptions(mode = DisplayMode.Fix(2))).first)
        try { Format.decimalParts(Double.POSITIVE_INFINITY, FormatOptions()); fail() } catch (_: MathError) {}
        // 10. Stats.fit rejects negative frequencies.
        try { Stats.fit(Model.LINEAR, listOf(1.0, 2.0), listOf(1.0, 2.0), listOf(1.0, -1.0)); fail() } catch (_: MathError) {}
        // 11. Deeply nested damaged editor data does not StackOverflow.
        assertTrue(Editor.decode("{FRAC|".repeat(200) + "1;").items.isEmpty())
        // 12. Deeply nested expressions in Parser throw SyntaxError instead of StackOverflowError.
        try { Parser("(".repeat(200) + "1" + ")".repeat(200)).parse(); fail() } catch (_: SyntaxError) {}
        try { Parser("-".repeat(200) + "1").parse(); fail() } catch (_: SyntaxError) {}
        // 13. Rational guards Int.MIN_VALUE exponent and non-finite doubles.
        try { Rational.of(2).pow(Int.MIN_VALUE); fail() } catch (_: MathError) {}
        try { Rational.fromDouble(Double.NaN); fail() } catch (_: MathError) {}
        try { Rational.fromDouble(Double.POSITIVE_INFINITY); fail() } catch (_: MathError) {}
    }
}
