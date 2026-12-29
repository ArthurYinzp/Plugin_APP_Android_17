package com.zpyin.tools.plugin.axiom.engine

import java.math.BigInteger
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max

/** "No solution", "Infinitely many solutions" and the like. */
class SolveError(message: String) : RuntimeException(message)

/** One root. A complex root of a rational quadratic also carries its exact real and imaginary parts. */
data class Root(val value: Num, val re: Num? = null, val im: Num? = null)

/** All roots of a polynomial ([residual] null), or one numeric root with its residual L − R. */
data class Solution(val roots: List<Root>, val residual: Double? = null)

/**
 * SOLVE in x: polynomial equations up to degree 4 get every root (exact where the rational-root search
 * and the quadratic formula allow, Durand–Kerner otherwise); anything else gets one root by damped
 * Newton from [guess], falling back to a sign-change scan and bisection.
 */
class Solver(private val ev: Evaluator) {
    private val ops = Ops(complex = true)

    fun solve(ast: Ast, guess: Double): Solution {
        val f = if (ast is Eq) Bin("-", ast.l, ast.r, ast.pos) else ast
        val poly = try {
            toPoly(f)
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            null
        }
        if (poly != null && poly.size >= 2) return Solution(polyRoots(poly))
        if (poly != null) throw SolveError(if (poly.isEmpty() || isZero(poly[0])) "Any x is a solution" else "No solution")
        val x = numeric({ ev.evalDouble(f, it) }, guess)
        return Solution(listOf(Root(snap(x))), ev.evalDouble(f, x))
    }

    // ---------------------------------------------------------------- polynomials

    /** Coefficients (index = power) with trailing zeros removed, or null if [a] is not a polynomial of degree ≤ 4. */
    private fun toPoly(a: Ast): List<Num>? {
        if (!hasX(a)) return trim(listOf(ev.eval(a)))
        val p: List<Num> = when (a) {
            is Ref -> listOf(ZERO, ONE)
            is Un -> if (a.op == "-") toPoly(a.x)?.map(ops::neg) else null
            is Bin -> when (a.op) {
                "+", "-" -> {
                    val l = toPoly(a.a) ?: return null
                    val r = toPoly(a.b) ?: return null
                    List(max(l.size, r.size)) { i ->
                        val x = l.getOrElse(i) { ZERO }
                        val y = r.getOrElse(i) { ZERO }
                        if (a.op == "+") ops.add(x, y) else ops.sub(x, y)
                    }
                }
                "×" -> mul(toPoly(a.a) ?: return null, toPoly(a.b) ?: return null)
                "÷" -> if (hasX(a.b)) null else {
                    val d = ev.eval(a.b)
                    toPoly(a.a)?.map { ops.div(it, d) }
                }
                "^" -> if (hasX(a.b)) null else power(toPoly(a.a), ev.eval(a.b))
                else -> null
            }
            is Post -> when (a.op) {
                "²" -> power(toPoly(a.x), Q(2))
                "³" -> power(toPoly(a.x), Q(3))
                else -> null
            }
            is Call -> if (a.name == "frac") toPoly(Bin("÷", a.args[0], a.args[1], a.pos)) else null
            else -> null
        } ?: return null
        return trim(p).takeIf { it.size <= 5 }
    }

    private fun hasX(a: Ast): Boolean = when (a) {
        is Ref -> a.name == "x"
        is Lit -> false
        is Un -> hasX(a.x)
        is Post -> hasX(a.x)
        is Bin -> hasX(a.a) || hasX(a.b)
        is Eq -> hasX(a.l) || hasX(a.r)
        is Call -> (if (a.name in CALCULUS) a.args.drop(1) else a.args).any(::hasX)
    }

    private fun mul(p: List<Num>, q: List<Num>): List<Num>? {
        if (p.size + q.size - 1 > 5) return null
        val out = MutableList<Num>(p.size + q.size - 1) { ZERO }
        for (i in p.indices) for (j in q.indices) out[i + j] = ops.add(out[i + j], ops.mul(p[i], q[j]))
        return out
    }

    private fun power(p: List<Num>?, e: Num): List<Num>? {
        if (p == null) return null
        val n = (e as? Q)?.v?.takeIf { it.isInteger && it.signum >= 0 && it.num < BigInteger.valueOf(5) }?.num?.toInt()
            ?: return null
        var acc: List<Num> = listOf(ONE)
        repeat(n) { acc = mul(acc, p) ?: return null }
        return acc
    }

    private fun isZero(n: Num) = (n is Q && n.v.isZero) || (n is Real && n.v == 0.0)

    private fun trim(p: List<Num>): List<Num> {
        var n = p.size
        while (n > 0 && isZero(p[n - 1])) n--
        return p.subList(0, n)
    }

    fun polyRoots(p: List<Num>): List<Root> {
        val roots = ArrayList<Root>()
        if (p.size == 2) return listOf(Root(ops.div(ops.neg(p[0]), p[1])))
        if (p.all { it is Q }) {
            // Every root once: repeated factors would also make the numeric search inaccurate.
            var c = squareFree(p.map { (it as Q).v })
            // Rational root theorem on the integer-scaled polynomial; deflate exactly.
            while (c.size > 3) {
                val r = rationalRoot(c) ?: break
                roots += Root(exact(r))
                c = deflate(c, r)
            }
            if (c.size == 3) roots += quadratic(c[2], c[1], c[0])
            else if (c.size == 2) roots += Root(exact(-c[0] / c[1]))
            else if (c.size > 3) roots += durandKerner(c.map { it.toDouble() })
        } else if (p.size == 3) {
            roots += quadratic(p[2].toDouble(), p[1].toDouble(), p[0].toDouble())
        } else {
            roots += durandKerner(p.map { it.toDouble() })
        }
        return roots.sortedWith(compareBy({ it.value is Cplx }, { it.value.toComplex().re }, { -it.value.toComplex().im }))
    }

    private fun quadratic(a: Rational, b: Rational, c: Rational): List<Root> {
        val d = b * b - Rational.of(4) * a * c
        val twoA = Rational.of(2) * a
        val re = Q(-b / twoA)
        if (d.signum >= 0) {
            val s = ops.div(sqrtExact(d), Q(twoA))
            val r1 = ops.sub(re, s)
            val r2 = ops.add(re, s)
            return if (d.isZero) listOf(Root(re)) else listOf(Root(r1), Root(r2))
        }
        val im = ops.div(sqrtExact(-d), Q(twoA.abs()))
        val reD = re.toDouble()
        val imD = im.toDouble()
        return listOf(Root(Cplx(reD, imD), re, im), Root(Cplx(reD, -imD), re, ops.neg(im)))
    }

    /** The same for decimal coefficients; a discriminant that is only rounding noise is a double root. */
    private fun quadratic(a: Double, b: Double, c: Double): List<Root> {
        val d = b * b - 4 * a * c
        if (abs(d) <= 1e-14 * max(b * b, abs(4 * a * c))) return listOf(Root(snap(-b / (2 * a))))
        if (d < 0) {
            val re = -b / (2 * a)
            val im = abs(kotlin.math.sqrt(-d) / (2 * a))
            return listOf(Root(cplx(re, im)), Root(cplx(re, -im)))
        }
        // Adding numbers of the same sign keeps the small root accurate.
        val q = -(b + if (b < 0) -kotlin.math.sqrt(d) else kotlin.math.sqrt(d)) / 2
        return listOf(Root(snap(q / a)), Root(snap(c / q)))
    }

    /** [c] without repeated factors: c / gcd(c, c′). */
    private fun squareFree(c: List<Rational>): List<Rational> {
        fun strip(p: List<Rational>) = p.dropLastWhile { it.isZero }
        /** Quotient and remainder. */
        fun divide(n: List<Rational>, d: List<Rational>): Pair<List<Rational>, List<Rational>> {
            val rem = n.toMutableList()
            val quo = MutableList(max(1, n.size - d.size + 1)) { Rational.ZERO }
            for (k in n.size - d.size downTo 0) {
                val f = rem[k + d.size - 1] / d.last()
                quo[k] = f
                for (j in d.indices) rem[k + j] = rem[k + j] - f * d[j]
            }
            return quo to strip(rem)
        }
        var a = c
        var b = strip(c.drop(1).mapIndexed { i, v -> v * Rational.of((i + 1).toLong()) })
        while (b.isNotEmpty()) {
            val r = divide(a, b).second
            a = b
            b = r
        }
        return if (a.size <= 1) c else divide(c, a).first
    }

    private fun rationalRoot(c: List<Rational>): Rational? {
        val lcm = c.fold(BigInteger.ONE) { acc, r -> acc / acc.gcd(r.den) * r.den }
        val ints = c.map { (it * Rational.of(lcm)).num }
        if (ints[0].signum() == 0) return Rational.ZERO
        val a0 = ints[0].abs()
        val an = ints.last().abs()
        if (a0.bitLength() > 40 || an.bitLength() > 40) return null
        // Candidates p/q with q dividing the leading coefficient, taken next to the numeric roots: trying every
        // pair of divisors would take minutes for large coefficients.
        val near = durandKerner(c.map { it.toDouble() }).map { it.value }.filter { it !is Cplx }.map { it.toDouble() }
        for (q in divisors(an.toLong())) for (x in near) {
            val p = Math.rint(x * q)
            if (abs(p) > 1e15) continue
            for (k in -1L..1L) {
                val r = Rational.of(p.toLong() + k, q)
                if (evalPoly(c, r).isZero) return r
            }
        }
        return null
    }

    private fun divisors(n: Long): List<Long> {
        val out = ArrayList<Long>()
        var i = 1L
        while (i * i <= n) {
            if (n % i == 0L) {
                out += i
                if (i != n / i) out += n / i
            }
            i++
        }
        return out
    }

    private fun evalPoly(c: List<Rational>, x: Rational) = c.foldRight(Rational.ZERO) { k, acc -> acc * x + k }

    /** c / (x − r) by synthetic division. */
    private fun deflate(c: List<Rational>, r: Rational): List<Rational> {
        val n = c.size - 1
        val out = MutableList(n) { Rational.ZERO }
        var carry = Rational.ZERO
        for (i in n downTo 1) {
            carry = carry * r + c[i]
            out[i - 1] = carry
        }
        return out
    }

    /** All complex roots of a real polynomial (coefficients by power). */
    private fun durandKerner(c: List<Double>): List<Root> {
        val n = c.size - 1
        val lead = c[n]
        val re = DoubleArray(n)
        val im = DoubleArray(n)
        // Starting points spread on a circle of the Cauchy bound.
        val bound = 1 + (0 until n).maxOf { abs(c[it] / lead) }
        for (k in 0 until n) {
            val t = 2 * Math.PI * k / n + 0.4
            re[k] = bound * 0.7 * kotlin.math.cos(t)
            im[k] = bound * 0.7 * kotlin.math.sin(t)
        }
        for (iter in 0 until 1000) {
            var moved = 0.0
            for (k in 0 until n) {
                // p(z) / lead
                var pr = 1.0
                var pi = 0.0
                for (j in n - 1 downTo 0) {
                    val nr = pr * re[k] - pi * im[k] + c[j] / lead
                    pi = pr * im[k] + pi * re[k]
                    pr = nr
                }
                var dr = 1.0
                var di = 0.0
                for (j in 0 until n) if (j != k) {
                    val ar = re[k] - re[j]
                    val ai = im[k] - im[j]
                    val nr = dr * ar - di * ai
                    di = dr * ai + di * ar
                    dr = nr
                }
                val m = dr * dr + di * di
                if (m == 0.0) continue
                val qr = (pr * dr + pi * di) / m
                val qi = (pi * dr - pr * di) / m
                re[k] -= qr
                im[k] -= qi
                moved = max(moved, hypot(qr, qi))
            }
            if (moved < 1e-15) break
        }
        return (0 until n).map { k ->
            val scale = max(1.0, hypot(re[k], im[k]))
            if (abs(im[k]) < 1e-9 * scale) Root(snap(re[k])) else Root(Cplx(re[k], im[k]))
        }
    }

    // ---------------------------------------------------------------- numeric

    private fun numeric(f: (Double) -> Double, x0: Double): Double {
        fun safe(x: Double) = try {
            f(x)
        } catch (e: java.util.concurrent.CancellationException) {
            throw e
        } catch (_: RuntimeException) {
            Double.NaN
        }
        var x = x0
        var lastStep = Double.POSITIVE_INFINITY
        for (iter in 0 until 100) {
            val fx = safe(x)
            if (fx == 0.0) return x
            if (!fx.isFinite()) break
            val h = 1e-6 * max(1.0, abs(x))
            val d = (safe(x + h) - safe(x - h)) / (2 * h)
            if (d == 0.0 || !d.isFinite()) break
            var step = fx / d
            var nx = x - step
            var k = 0
            while (k < 30 && !(abs(safe(nx)) <= abs(fx))) {
                step /= 2
                nx = x - step
                k++
            }
            lastStep = abs(nx - x)
            if (lastStep <= 1e-14 * max(1.0, abs(x))) {
                x = nx
                if (abs(safe(x)) < 1e-9 * max(1.0, abs(fx))) return x
                break
            }
            x = nx
            if (abs(x) > 1e15) break
        }
        // Only accept Newton's endpoint when the iterates actually converged (not an asymptotic tail like 1/x → 0 at ∞).
        if (lastStep <= 1e-6 * max(1.0, abs(x)) && abs(safe(x)) < 1e-12) return x
        for (range in doubleArrayOf(1.0, 10.0, 100.0, 1e3, 1e4, 1e6)) {
            val n = 400
            var best: Pair<Double, Double>? = null
            var prevX = x0 - range
            var prevF = safe(prevX)
            var before = Double.NaN
            for (i in 1..n) {
                val cx = x0 - range + 2 * range * i / n
                val cf = safe(cx)
                if (prevF.isFinite() && cf.isFinite() && (prevF == 0.0 && !fadesOut(::safe, prevX, before, cf, 2 * range / n) || prevF * cf < 0)) {
                    if (best == null || abs((prevX + cx) / 2 - x0) < abs((best.first + best.second) / 2 - x0)) best = prevX to cx
                }
                before = prevF
                prevX = cx
                prevF = cf
            }
            if (best != null) return bisect(::safe, best.first, best.second)
        }
        throw SolveError("Can't solve")
    }

    /**
     * True when f is 0 at [x] only because it underflows, as e^(−x) does at 750, or when [x] lies inside a flat
     * stretch of zeros already seen: [before] and [after] are the neighbouring samples, [step] apart.
     */
    private fun fadesOut(f: (Double) -> Double, x: Double, before: Double, after: Double, step: Double): Boolean {
        if (after == 0.0 && !(abs(before) > 0)) return true
        for ((side, value) in listOf(x - step to before, x + step to after)) {
            if (value == 0.0 || !value.isFinite()) continue
            // Walk to the edge of the zero stretch and look at the last value before it.
            var out = side
            var zero = x
            var last = value
            repeat(200) {
                val m = (out + zero) / 2
                val fm = f(m)
                if (fm == 0.0) zero = m else { out = m; last = fm }
            }
            if (abs(last) < 1e-200) return true
        }
        return false
    }

    private fun bisect(f: (Double) -> Double, a0: Double, b0: Double): Double {
        var a = a0
        var b = b0
        var fa = f(a)
        if (fa == 0.0) return a
        val size = max(abs(fa), abs(f(b)))
        for (i in 0 until 200) {
            val m = (a + b) / 2
            val fm = f(m)
            if (fm == 0.0) return m
            if (!fm.isFinite()) throw SolveError("Can't solve")
            if (b - a < 1e-15 * max(1.0, abs(m))) break
            if (fa * fm < 0) b = m else { a = m; fa = fm }
        }
        val m = (a + b) / 2
        // A sign change across a pole or a jump is not a root; a steep curve only gets small relative to its surroundings.
        val fm = f(m)
        if (!fm.isFinite() || abs(fm) > 1e-6 * max(1.0, size)) throw SolveError("Can't solve")
        return m
    }

    /** A double that is (to rounding) an integer becomes exact. */
    private fun snap(x: Double): Num {
        val r = Math.rint(x)
        return if (abs(x - r) < 1e-12 * max(1.0, abs(x)) && abs(r) < 1e15) Q(r.toLong()) else real(x)
    }

    // ---------------------------------------------------------------- linear systems

    /** Solves A·v = b (2–4 unknowns); exact when every coefficient is rational. */
    fun linear(a: List<List<Num>>, b: List<Num>): List<Num> {
        val n = b.size
        if (a.all { row -> row.all { it is Q } } && b.all { it is Q }) {
            val m = Array(n) { i -> Array(n + 1) { j -> if (j < n) (a[i][j] as Q).v else (b[i] as Q).v } }
            for (col in 0 until n) {
                val pivot = (col until n).firstOrNull { !m[it][col].isZero } ?: throw singular(m, n, col)
                val t = m[col]; m[col] = m[pivot]; m[pivot] = t
                for (r in 0 until n) if (r != col && !m[r][col].isZero) {
                    val f = m[r][col] / m[col][col]
                    for (k in col..n) m[r][k] = m[r][k] - f * m[col][k]
                }
            }
            return (0 until n).map { exact(m[it][n] / m[it][it]) }
        }
        val m = Array(n) { i -> DoubleArray(n + 1) { j -> if (j < n) a[i][j].toDouble() else b[i].toDouble() } }
        // Rows scaled to size 1, so tiny coefficients are not mistaken for zeros.
        for (row in m) {
            val size = (0 until n).maxOf { abs(row[it]) }
            if (size > 0) for (j in row.indices) row[j] /= size
        }
        for (col in 0 until n) {
            val pivot = (col until n).maxBy { abs(m[it][col]) }
            if (abs(m[pivot][col]) < 1e-12) throw SolveError("No unique solution")
            val t = m[col]; m[col] = m[pivot]; m[pivot] = t
            for (r in 0 until n) if (r != col) {
                val f = m[r][col] / m[col][col]
                for (k in col..n) m[r][k] -= f * m[col][k]
            }
        }
        return (0 until n).map { snap(m[it][n] / m[it][it]) }
    }

    private fun singular(m: Array<Array<Rational>>, n: Int, col: Int): SolveError {
        // Eliminate the rest; a row 0 = c ≠ 0 means no solution, otherwise infinitely many.
        for (c in col until n) {
            val p = (0 until n).firstOrNull { r -> !m[r][c].isZero && (0 until c).all { m[r][it].isZero } } ?: continue
            for (r in 0 until n) if (r != p && !m[r][c].isZero) {
                val f = m[r][c] / m[p][c]
                for (k in c..n) m[r][k] = m[r][k] - f * m[p][k]
            }
        }
        val inconsistent = m.any { row -> (0 until n).all { row[it].isZero } && !row[n].isZero }
        return SolveError(if (inconsistent) "No solution" else "Infinitely many solutions")
    }

    private companion object {
        val CALCULUS = setOf("deriv", "integ", "sum", "prod")
    }
}
