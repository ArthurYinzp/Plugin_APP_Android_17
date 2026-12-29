package com.zpyin.tools.plugin.axiom

import com.zpyin.tools.plugin.axiom.engine.*
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** Compares the engine with reference values computed by mpmath (src/test/oracle/make_oracle.py). */
class OracleTest {
    private val rows = javaClass.classLoader!!.getResourceAsStream("oracle.tsv")!!.bufferedReader().readLines()
        .filter { it.isNotEmpty() }.map { it.split('\t') }

    private fun dist(fn: String, a: List<Double>): Double = when (fn) {
        "normalPd" -> Distributions.normalPd(a[0], a[1], a[2])
        "normalCdf" -> Distributions.normalCdf(a[0], a[1], a[2])
        "normalInv" -> Distributions.normalInv(a[0], a[1], a[2])
        "binomialPd" -> Distributions.binomialPd(a[0], a[1], a[2])
        "binomialCdf" -> Distributions.binomialCdf(a[0], a[1], a[2])
        "poissonPd" -> Distributions.poissonPd(a[0], a[1])
        "poissonCdf" -> Distributions.poissonCdf(a[0], a[1])
        "studentTPd" -> Distributions.studentTPd(a[0], a[1])
        "studentTCdf" -> Distributions.studentTCdf(a[0], a[1])
        "chiSquarePd" -> Distributions.chiSquarePd(a[0], a[1])
        "chiSquareCdf" -> Distributions.chiSquareCdf(a[0], a[1])
        "fPd" -> Distributions.fPd(a[0], a[1], a[2])
        "fCdf" -> Distributions.fCdf(a[0], a[1], a[2])
        else -> error(fn)
    }

    private fun check(section: String) {
        val used = rows.filter { it[0] == section }
        assertTrue("no rows for $section", used.isNotEmpty())
        val bad = used.mapNotNull { (_, unit, expr, value, tol) ->
            val want = value.toDouble()
            val got = runCatching {
                if (section == "dist") dist(unit, expr.split(' ').map { it.toDouble() })
                else Evaluator(Env().also { it.angle = Angle.valueOf(unit) }).eval(Parser(expr).parse()).toDouble()
            }
            val ok = got.getOrNull()?.let { if (want == 0.0) abs(it) < 1e-15 else abs(it / want - 1) <= tol.toDouble() } == true
            if (ok) null else "$unit $expr: expected $value, got ${got.getOrElse { it.message }}"
        }
        assertTrue("${bad.size} of ${used.size} differ\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun calculator() = check("calc")
    @Test fun derivatives() = check("deriv")
    @Test fun integrals() = check("integ")
    @Test fun sums() = check("sum")
    @Test fun distributions() = check("dist")
    @Test fun randomExpressions() = check("fuzz")

    private fun close(want: List<Double>, got: List<Double>, tol: Double) =
        want.size == got.size && want.indices.all { abs(want[it] - got[it]) <= tol * maxOf(abs(want[it]), 1e-3) }

    @Test fun polynomialRoots() {
        val used = rows.filter { it[0] == "solve" }
        val bad = used.mapNotNull { (_, _, expr, value, tol) ->
            val want = value.split(' ').filter { it.isNotEmpty() }.map { it.toDouble() }
            val got = runCatching {
                Solver(Evaluator(Env())).solve(Parser(expr).parse(), 0.0).roots.map { it.value }.filter { it !is Cplx }.map { it.toDouble() }.sorted()
            }
            if (got.getOrNull()?.let { close(want, it, tol.toDouble()) } == true) null else "$expr: expected $want, got $got"
        }
        assertTrue("${bad.size} of ${used.size} differ\n" + bad.joinToString("\n"), used.size > 100 && bad.isEmpty())
    }

    @Test fun regressions() {
        val used = rows.filter { it[0] == "stats" }
        val bad = used.mapNotNull { (_, model, data, value, tol) ->
            val (xs, ys) = data.split('|').map { c -> c.split(' ').map { it.toDouble() } }
            val ones = xs.map { 1.0 }
            if ("inf" in value.lowercase() || value.split(' ').any { it.toDouble().isInfinite() }) {
                val refused = runCatching { Stats.fit(Model.valueOf(model), xs, ys, ones) }.exceptionOrNull() is MathError
                return@mapNotNull if (refused) null else "$model $data: an overflowing coefficient must be a Math ERROR"
            }
            val f = Stats.fit(Model.valueOf(model), xs, ys, ones)
            val got = listOf(f.a, f.b, f.c, Stats.oneVar(xs, ones).sampleSd)
            val want = value.split(' ').map { it.toDouble() }
            if (want.indices.all { abs(want[it] - got[it]) <= tol.toDouble() * abs(want[it]) }) null else "$model $data: expected $want, got $got"
        }
        assertTrue(bad.joinToString("\n"), used.isNotEmpty() && bad.isEmpty())
    }

    /** Identities on random matrices with fractions: exact arithmetic must satisfy them exactly. */
    @Test fun matrixIdentities() {
        val rnd = java.util.Random(7)
        val lin = Linear()
        repeat(200) {
            val n = 1 + rnd.nextInt(4)
            fun m() = MV.M(List(n) { List(n) { Q(Rational.of(rnd.nextInt(19) - 9L, 1L + rnd.nextInt(4))) } })
            val a = m()
            val b = m()
            val ops = Ops()
            assertTrue(lin.det(lin.mul(a, b)) == ops.mul(lin.det(a), lin.det(b)))
            assertTrue(lin.mul(a, lin.adjugate(a)) == lin.scale(lin.det(a), lin.identity(n)))
            assertTrue(lin.transpose(lin.mul(a, b)) == lin.mul(lin.transpose(b), lin.transpose(a)))
            if (lin.det(a) != ZERO) {
                assertTrue(lin.mul(a, lin.inverse(a)) == lin.identity(n))
                assertTrue(lin.rank(a) == Q(n.toLong()))
            } else assertTrue(lin.rank(a).toDouble() < n)
        }
    }
}
