package com.zpyin.tools.plugin.axiom

import com.zpyin.tools.plugin.axiom.edit.DisplayMode
import com.zpyin.tools.plugin.axiom.edit.Editor
import com.zpyin.tools.plugin.axiom.edit.Format
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.edit.Kind
import com.zpyin.tools.plugin.axiom.engine.Angle
import com.zpyin.tools.plugin.axiom.engine.BaseN
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.Evaluator
import com.zpyin.tools.plugin.axiom.engine.MathError
import com.zpyin.tools.plugin.axiom.engine.Parser
import com.zpyin.tools.plugin.axiom.engine.Q
import com.zpyin.tools.plugin.axiom.engine.Radix
import com.zpyin.tools.plugin.axiom.engine.Solver
import com.zpyin.tools.plugin.axiom.engine.SolveError
import com.zpyin.tools.plugin.axiom.engine.SyntaxError
import com.zpyin.tools.plugin.axiom.engine.toDouble
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EngineTest {
    private val env = Env()

    private fun num(s: String) = Evaluator(env).eval(Parser(s).parse())
    private fun exact(s: String, o: FormatOptions = FormatOptions(angle = env.angle)) = Format.text(Format.row(num(s), o, false))
    private fun dec(s: String, o: FormatOptions = FormatOptions(angle = env.angle)) = Format.text(Format.row(num(s), o, true))
    private fun approx(expected: Double, s: String, tol: Double = 1e-9) {
        val v = num(s).toDouble()
        assertEquals(s, expected, v, tol * maxOf(1.0, kotlin.math.abs(expected)))
    }

    @Test fun precedenceAndImplicitMultiplication() {
        assertEquals("14", exact("2+3×4"))
        assertEquals("−4", exact("-2^2"))
        assertEquals("512", exact("2^3^2"))
        assertEquals("14", exact("2(3+4)"))
        assertEquals("0.1591549431", exact("1÷2π"))
        assertEquals("6π", exact("2π3"))
        assertEquals("120", exact("5!"))
        assertEquals("3/20", exact("15%"))
        assertEquals("1500", exact("1.5ᴇ3"))
        assertEquals("1/1000", exact("1ᴇ-3"))
        assertEquals("9", exact("(1+2)²"))
        assertEquals("1/4", exact("4⁻¹"))
        assertEquals("7", exact("(3+4"))
        approx(3 * Math.sin(Math.toRadians(30.0)), "3sin(30)")
    }

    @Test fun exactArithmetic() {
        assertEquals("1/2", exact("1/3+1/6"))
        assertEquals("3/10", exact("0.1+0.2"))
        assertEquals("2√2", exact("√8"))
        assertEquals("√2/2", exact("1/√2"))
        assertEquals("−1+√2", exact("1/(1+√2)"))
        assertEquals("3+2√2", exact("(1+√2)^2"))
        assertEquals("2", exact("√8÷√2"))
        assertEquals("3", exact("27^(1/3)"))
        assertEquals("−2", exact("cbrt(-8)"))
        assertEquals("2", exact("root(4,16)"))
        assertEquals("π/2", exact("π/2"))
        assertEquals("0.5", dec("1/2"))
        assertEquals("1.414213562", dec("√2"))
        assertEquals("3", exact("log(1000)"))
        assertEquals("−2", exact("log(0.01)"))
        assertEquals("5", exact("logb(2,32)"))
        assertEquals("1024", exact("10^(log(1024))"))
    }

    @Test fun trigonometryExactAndUnits() {
        env.angle = Angle.DEG
        assertEquals("1/2", exact("sin(30)"))
        assertEquals("√3/2", exact("cos(30)"))
        assertEquals("√3", exact("tan(60)"))
        assertEquals("−√2/2", exact("sin(225)"))
        assertEquals("30", exact("asin(1/2)"))
        assertEquals("135", exact("acos(-√2/2)"))
        assertEquals("60", exact("atan(√3)"))
        try { num("tan(90)"); fail() } catch (_: MathError) {}
        env.angle = Angle.RAD
        assertEquals("1/2", exact("sin(π/6)"))
        assertEquals("−1", exact("cos(π)"))
        assertEquals("π/3", exact("acos(1/2)"))
        approx(Math.sin(1.0), "sin(1)")
        env.angle = Angle.GRA
        assertEquals("1", exact("sin(100)"))
        env.angle = Angle.DEG
    }

    @Test fun functions() {
        assertEquals("20", exact("5nPr2"))
        assertEquals("10", exact("5nCr2"))
        assertEquals("6", exact("gcd(12,18)"))
        assertEquals("36", exact("lcm(12,18)"))
        assertEquals("2", exact("mod(17,5)"))
        assertEquals("3", exact("floor(3.7)"))
        assertEquals("−3", exact("ceil(-3.7)"))
        assertEquals("3", exact("round(2.5)"))
        assertEquals("2.35", dec("round(2.346,2)"))
        assertEquals("7", exact("abs(-7)"))
        approx(Math.sinh(1.0), "sinh(1)")
        approx(Math.log(2.0), "ln(2)")
        approx(Math.E * Math.E, "e^(2)")
        assertEquals("0", exact("ln(1)"))
        val r = num("RanInt(1,6)").toDouble()
        assertTrue(r in 1.0..6.0 && r == Math.rint(r))
        assertEquals("r=√2,  θ=45", exact("Pol(1,1)"))
        assertEquals("x=1/2,  y=√3/2", exact("Rec(1,60)"))
        try { num("(-1)!"); fail() } catch (_: MathError) {}
        try { num("1÷0"); fail() } catch (_: MathError) {}
    }

    @Test fun complexNumbers() {
        env.complex = true
        assertEquals("i", exact("√(-1)"))
        assertEquals("3+4i", exact("(2+i)^2"))
        assertEquals("5", exact("abs(3+4i)"))
        assertEquals("3−4i", exact("conj(3+4i)"))
        assertEquals("1+1.732050808i", exact("2∠60"))
        assertEquals("2∠60", exact("1+√3i", FormatOptions(polar = true)))
        assertEquals("−1", dec("e^(iπ)"))
        approx(Math.atan2(1.0, 1.0) * 180 / Math.PI, "arg(1+i)")
        env.complex = false
        try { num("√(-1)"); fail() } catch (_: MathError) {}
    }

    @Test fun displayModes() {
        val o = FormatOptions()
        assertEquals("1.234567890×10¹⁰".replace("0×", "×"), dec("12345678900"))
        assertEquals("0.001", dec("0.001", o.copy(mode = DisplayMode.Norm(2))))
        assertEquals("1×10⁻³", dec("0.001", o))
        assertEquals("3.14", dec("π", o.copy(mode = DisplayMode.Fix(2))))
        assertEquals("3.142×10⁰", dec("π", o.copy(mode = DisplayMode.Sci(4))))
        assertEquals("12.3456×10³", dec("12345.6", o.copy(eng = 0)))
        assertEquals("0.3333333333", dec("1/3"))
    }

    @Test fun calculus() {
        env.angle = Angle.RAD
        approx(Math.cos(1.0), "deriv(sin(x),1)", 1e-12)
        approx(12.0, "deriv(x^3,2)", 1e-10)
        approx(1.0, "deriv(abs(x),3)", 1e-7)
        approx(2.0, "integ(sin(x),0,π)", 1e-12)
        approx(1.0 / 3, "integ(x^2,0,1)", 1e-12)
        approx(Math.sqrt(Math.PI), "integ(e^(-x^2),-10,10)", 1e-10)
        assertEquals("55", exact("sum(x,1,10)"))
        assertEquals("7381/2520", exact("sum(1/x,1,10)"))
        assertEquals("120", exact("prod(x,1,5)"))
        env.angle = Angle.DEG
    }

    private fun solve(s: String, guess: Double = 0.0) = Solver(Evaluator(env)).solve(Parser(s).parse(), guess)
    private fun rootsText(s: String, decimal: Boolean = false) =
        solve(s).roots.joinToString("; ") { Format.text(Format.root(it, FormatOptions(), decimal)) }

    @Test fun solving() {
        assertEquals("−√2; √2", rootsText("x^2=2"))
        assertEquals("2; 3", rootsText("x²−5x+6"))
        assertEquals("−1/2+√3/2i; −1/2−√3/2i", rootsText("x^2+x+1=0"))
        assertEquals("1; 2; 3", rootsText("(x−1)(x−2)(x−3)=0"))
        assertEquals("−2; −1; 1; 2", rootsText("x^4−5x^2+4"))
        assertEquals("3/2", rootsText("2x=3"))
        val cubic = solve("x^3+x+1").roots
        assertEquals(3, cubic.size)
        assertEquals(-0.6823278038, cubic[0].value.toDouble(), 1e-9)
        env.angle = Angle.RAD
        val n2 = solve("cos(x)=x", 1.0)
        assertEquals(0.7390851332, n2.roots[0].value.toDouble(), 1e-9)
        assertEquals(0.0, n2.residual!!, 1e-9)
        assertEquals(1.0, solve("e^(x)=e", 3.0).roots[0].value.toDouble(), 1e-9)
        env.angle = Angle.DEG
        try { solve("x=x+1"); fail() } catch (_: SolveError) {}
    }

    @Test fun linearSystems() {
        val s = Solver(Evaluator(env))
        fun q(vararg v: Long) = v.map { Q(it) }
        assertEquals(listOf(Q(1), Q(2)), s.linear(listOf(q(1, 1), q(1, -1)), q(3, -1)))
        val r = s.linear(listOf(q(2, 1, -1), q(-3, -1, 2), q(-2, 1, 2)), q(8, -11, -3))
        assertEquals(listOf(Q(2), Q(3), Q(-1)), r)
        try { s.linear(listOf(q(1, 1), q(2, 2)), q(1, 3)); fail() } catch (e: SolveError) { assertEquals("No solution", e.message) }
        try { s.linear(listOf(q(1, 1), q(2, 2)), q(1, 2)); fail() } catch (e: SolveError) { assertEquals("Infinitely many solutions", e.message) }
    }

    @Test fun baseN() {
        assertEquals(255, BaseN.eval("FF", Radix.HEX, env))
        assertEquals(-1, BaseN.eval("FFFFFFFF", Radix.HEX, env))
        assertEquals("FFFFFFFF", BaseN.format(-1, Radix.HEX))
        assertEquals(0b1000, BaseN.eval("1010 and 1100", Radix.BIN, env))
        assertEquals(0b0110, BaseN.eval("1010 xor 1100", Radix.BIN, env))
        assertEquals(-11, BaseN.eval("not 1010", Radix.BIN, env))
        assertEquals(-10, BaseN.eval("neg 10", Radix.DEC, env))
        assertEquals(3, BaseN.eval("7÷2", Radix.DEC, env))
        assertEquals("1 0110", BaseN.format(22, Radix.BIN))
        assertEquals("777", BaseN.format(511, Radix.OCT))
        assertEquals(-4, BaseN.eval("1 xnor 2", Radix.DEC, env))
    }

    @Test fun variablesAndErrors() {
        env.vars["A"] = Q(3)
        assertEquals("6", exact("2A"))
        env.vars["Ans"] = Q(5)
        assertEquals("25", exact("Ans²"))
        try { Parser("2+").parse(); fail() } catch (e: SyntaxError) { assertEquals(2, e.pos) }
        try { Parser("2+×3").parse(); fail() } catch (e: SyntaxError) { assertEquals(2, e.pos) }
        try { Parser("sin(1,2)").parse(); fail() } catch (_: SyntaxError) {}
    }

    @Test fun editorTemplatesAndErrorPositions() {
        val e = Editor()
        e.insert("1"); e.insert("2")
        e.insertStruct(Kind.FRAC) // 12 becomes the numerator
        e.insert("5")
        assertEquals("frac(12,5)", e.serialize().first)
        e.right()
        e.insert("+")
        e.insertStruct(Kind.SQRT)
        e.insert("8")
        assertEquals("frac(12,5)+sqrt(8)", e.serialize().first)
        e.right()
        e.insertStruct(Kind.POW)
        val (text, pos) = e.serialize()
        assertEquals("frac(12,5)+sqrt(8)^()", text)
        try { Parser(text).parse(); fail() } catch (err: SyntaxError) {
            val c = pos[err.pos]
            assertEquals(Kind.POW, c.row.owner?.kind) // the cursor goes into the empty exponent
        }
        val round = Editor.decode(Editor.encode(e.root))
        assertEquals(text, Editor.serialize(round).first)
        e.delete() // the empty exponent goes
        assertEquals("frac(12,5)+sqrt(8)", e.serialize().first)
        repeat(2) { e.left() }
        assertEquals(Kind.SQRT, e.cursor.row.owner?.kind)
    }
}
