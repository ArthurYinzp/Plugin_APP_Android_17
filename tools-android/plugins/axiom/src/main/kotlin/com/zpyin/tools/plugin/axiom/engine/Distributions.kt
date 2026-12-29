package com.zpyin.tools.plugin.axiom.engine

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Special functions and probability distributions. lnΓ by Lanczos (g = 7, 9 terms, ~1e-15), the
 * regularised incomplete gamma by series / Lentz continued fraction, the regularised incomplete beta by
 * Lentz's continued fraction; erf from the incomplete gamma. Accurate to about 1e-14 relative.
 */
object Special {
    private val LANCZOS = doubleArrayOf(
        0.99999999999980993, 676.5203681218851, -1259.1392167224028, 771.32342877765313,
        -176.61502916214059, 12.507343278686905, -0.13857109526572012, 9.9843695780195716e-6, 1.5056327351493116e-7,
    )

    fun lnGamma(x: Double): Double {
        if (x <= 0 && x == floor(x)) throw MathError()
        if (x < 0.5) return ln(PI / abs(kotlin.math.sin(PI * x))) - lnGamma(1 - x)
        val z = x - 1
        var a = LANCZOS[0]
        val t = z + 7.5
        for (i in 1 until 9) a += LANCZOS[i] / (z + i)
        return 0.5 * ln(2 * PI) + (z + 0.5) * ln(t) - t + ln(a)
    }

    // Loader's saddle-point form of the binomial and Poisson terms: differences of large lnΓ values would lose
    // up to half of the digits for big n.

    /** lnΓ(n + 1) minus Stirling's formula. */
    internal fun stirlingError(n: Double): Double {
        if (n <= 15) return lnGamma(n + 1) - (n + 0.5) * ln(n) + n - 0.5 * ln(2 * PI)
        val nn = n * n
        return (1.0 / 12 - (1.0 / 360 - (1.0 / 1260 - (1.0 / 1680 - 1.0 / 1188 / nn) / nn) / nn) / nn) / n
    }

    /** x·ln(x/m) + m − x. */
    internal fun deviance(x: Double, m: Double): Double {
        if (abs(x - m) >= 0.1 * (x + m)) return x * ln(x / m) + m - x
        val v = (x - m) / (x + m)
        var s = (x - m) * v
        var e = 2 * x * v
        for (j in 1..1000) {
            e *= v * v
            val t = s + e / (2 * j + 1)
            if (t == s) break
            s = t
        }
        return s
    }

    /** C(n, x) pˣ qⁿ⁻ˣ for real x and n, with q = 1 − p. */
    internal fun binomialTerm(x: Double, n: Double, p: Double, q: Double): Double = when {
        x == 0.0 -> exp(n * if (p < 0.5) kotlin.math.ln1p(-p) else ln(q))
        x == n -> exp(n * if (q < 0.5) kotlin.math.ln1p(-q) else ln(p))
        else -> exp(stirlingError(n) - stirlingError(x) - stirlingError(n - x) - deviance(x, n * p) - deviance(n - x, n * q)) *
            sqrt(n / (2 * PI * x * (n - x)))
    }

    /** λˣ e^−λ / Γ(x + 1) for real x. */
    internal fun poissonTerm(x: Double, lambda: Double): Double =
        if (x == 0.0) exp(-lambda) else exp(-stirlingError(x) - deviance(x, lambda)) / sqrt(2 * PI * x)

    /** Regularised lower incomplete gamma P(a, x). */
    fun gammaP(a: Double, x: Double): Double {
        if (x < 0 || a <= 0) throw MathError()
        if (x == 0.0) return 0.0
        if (x == Double.POSITIVE_INFINITY) return 1.0
        if (a > LARGE_A) return gammaLarge(a, x, upper = false)
        return if (x < a + 1) gammaSeries(a, x) else 1 - gammaFraction(a, x)
    }

    /** Regularised upper incomplete gamma Q(a, x) = 1 − P(a, x), accurate in the tail. */
    fun gammaQ(a: Double, x: Double): Double {
        if (x < 0 || a <= 0) throw MathError()
        if (x == 0.0) return 1.0
        if (x == Double.POSITIVE_INFINITY) return 0.0
        if (a > LARGE_A) return gammaLarge(a, x, upper = true)
        return if (x < a + 1) 1 - gammaSeries(a, x) else gammaFraction(a, x)
    }

    /** Temme's uniform expansion (leading term): for a > [LARGE_A] accurate to about 1e-9 and independent of a's size. */
    private fun gammaLarge(a: Double, x: Double, upper: Boolean): Double {
        val mu = (x - a) / a
        val eta = if (abs(mu) < 1e-3) mu * (1 - mu / 3 + 7 * mu * mu / 36 - 73 * mu * mu * mu / 540)
        else kotlin.math.sign(mu) * sqrt(2 * (mu - kotlin.math.ln1p(mu)))
        val c0 = if (abs(eta) < 1e-3) -1.0 / 3 + eta / 12 - 2 * eta * eta / 135 else 1 / mu - 1 / eta
        val rest = exp(-a * eta * eta / 2) / sqrt(2 * PI * a) * c0
        val z = eta * sqrt(a / 2)
        return (if (upper) 0.5 * erfc(z) + rest else 0.5 * erfc(-z) - rest).coerceIn(0.0, 1.0)
    }

    private const val LARGE_A = 1e6

    private fun gammaSeries(a: Double, x: Double): Double {
        var sum = 1 / a
        var del = sum
        var ap = a
        repeat(10_000) {
            ap += 1
            del *= x / ap
            sum += del
            if (abs(del) < abs(sum) * 1e-16) return sum * poissonTerm(a, x) * a
        }
        return sum * poissonTerm(a, x) * a
    }

    private fun gammaFraction(a: Double, x: Double): Double {
        val tiny = 1e-300
        var b = x + 1 - a
        var c = 1 / tiny
        var d = 1 / b
        var h = d
        for (i in 1..10_000) {
            val an = -i * (i - a)
            b += 2
            d = an * d + b
            if (abs(d) < tiny) d = tiny
            c = b + an / c
            if (abs(c) < tiny) c = tiny
            d = 1 / d
            val del = d * c
            h *= del
            if (abs(del - 1) < 3e-16) break
        }
        return poissonTerm(a, x) * a * h
    }

    /** Regularised incomplete beta I_x(a, b); [y] = 1 − x, given separately when it is known more precisely. */
    fun betaI(a: Double, b: Double, x: Double, y: Double = 1 - x): Double {
        if (a <= 0 || b <= 0 || x < 0 || x > 1) throw MathError()
        if (x == 0.0 || x == 1.0) return x
        if (y <= 0.0) return 1.0
        val front = binomialTerm(a, a + b, x, y) * a * (b / (a + b))
        return if (x < (a + 1) / (a + b + 2)) front * betaFraction(a, b, x) / a
        else 1 - front * betaFraction(b, a, y) / b
    }

    private fun betaFraction(a: Double, b: Double, x: Double): Double {
        val tiny = 1e-300
        val qab = a + b
        val qap = a + 1
        val qam = a - 1
        var c = 1.0
        var d = 1 - qab * x / qap
        if (abs(d) < tiny) d = tiny
        d = 1 / d
        var h = d
        // About √max(a, b) steps are needed.
        for (m in 1..10_000 + (10 * sqrt(max(a, b))).coerceAtMost(1e7).toInt()) {
            val m2 = 2.0 * m
            var aa = m * (b - m) * x / ((qam + m2) * (a + m2))
            d = 1 + aa * d
            if (abs(d) < tiny) d = tiny
            c = 1 + aa / c
            if (abs(c) < tiny) c = tiny
            d = 1 / d
            h *= d * c
            aa = -(a + m) * (qab + m) * x / ((a + m2) * (qap + m2))
            d = 1 + aa * d
            if (abs(d) < tiny) d = tiny
            c = 1 + aa / c
            if (abs(c) < tiny) c = tiny
            d = 1 / d
            val del = d * c
            h *= del
            if (abs(del - 1) < 3e-16) break
        }
        return h
    }

    fun erf(x: Double): Double = if (x >= 0) gammaP(0.5, x * x) else -gammaP(0.5, x * x)

    fun erfc(x: Double): Double = if (x >= 0) gammaQ(0.5, x * x) else 1 + gammaP(0.5, x * x)
}

enum class Tail { LEFT, RIGHT, CENTER }

object Distributions {
    private fun checkSigma(s: Double) { if (!s.isFinite() || !(s > 0)) throw MathError() }
    private fun checkP(p: Double) { if (!p.isFinite() || p !in 0.0..1.0) throw MathError() }
    private fun checkPos(v: Double) { if (!v.isFinite() || !(v > 0)) throw MathError() }

    private val PROBIT_A = doubleArrayOf(-39.69683028665376, 220.9460984245205, -275.9285104469687, 138.3577518672690, -30.66479806614716, 2.506628277459239)
    private val PROBIT_B = doubleArrayOf(-54.47609879822406, 161.5858368580409, -155.6989798598866, 66.80131188771972, -13.28068155288572)
    private val PROBIT_C = doubleArrayOf(-0.007784894002430293, -0.3223964580411365, -2.400758277161838, -2.549732539343734, 4.374664141464968, 2.938163982698783)
    private val PROBIT_D = doubleArrayOf(0.007784695709041462, 0.3224671290700398, 2.445134137142996, 3.754408661907416)

    // ---------------------------------------------------------------- normal

    fun normalPd(x: Double, sigma: Double = 1.0, mu: Double = 0.0): Double {
        checkSigma(sigma)
        val z = (x - mu) / sigma
        return exp(-z * z / 2) / (sigma * sqrt(2 * PI))
    }

    /** P(X ≤ x). */
    fun normalCdf(x: Double, sigma: Double = 1.0, mu: Double = 0.0): Double {
        checkSigma(sigma)
        if (x == Double.NEGATIVE_INFINITY) return 0.0
        if (x == Double.POSITIVE_INFINITY) return 1.0
        return 0.5 * Special.erfc(-(x - mu) / (sigma * sqrt(2.0)))
    }

    /** P(lower ≤ X ≤ upper), accurate also in the far tails. */
    fun normalCd(lower: Double, upper: Double, sigma: Double = 1.0, mu: Double = 0.0): Double {
        checkSigma(sigma)
        val lo = min(lower, upper)
        val hi = max(lower, upper)
        val zl = (lo - mu) / sigma
        val zh = (hi - mu) / sigma
        return if (zl > 0) upperTail(zl) - upperTail(zh) else normalCdf(zh) - normalCdf(zl)
    }

    private fun upperTail(z: Double) = if (z == Double.POSITIVE_INFINITY) 0.0 else 0.5 * Special.erfc(z / sqrt(2.0))

    /** The x with the given area: left tail P(X ≤ x), right tail P(X ≥ x), or centre (returns the upper bound). */
    fun normalInv(area: Double, sigma: Double = 1.0, mu: Double = 0.0, tail: Tail = Tail.LEFT): Double {
        checkSigma(sigma)
        if (!(area > 0 && area < 1)) throw MathError()
        // Through the small tail: 1 − area would round tiny areas away.
        return when (tail) {
            Tail.LEFT -> mu + sigma * probit(area)
            Tail.RIGHT -> mu - sigma * probit(area)
            Tail.CENTER -> mu - sigma * probit((1 - area) / 2)
        }
    }

    /**
     * P(lower ≤ X ≤ upper) from P(X ≤ x) and P(X > x), taking the difference on the side where the numbers
     * are small: a p-value such as P(X ≥ 100) must not disappear in 1 − 1.
     */
    private fun between(lower: Double, upper: Double, cdf: (Double) -> Double, sf: (Double) -> Double): Double {
        val below = cdf(lower)
        return (if (below > 0.5) sf(lower) - sf(upper) else cdf(upper) - below).coerceIn(0.0, 1.0)
    }

    /** Standard normal quantile: Acklam's rational approximation polished by two Halley steps. */
    fun probit(p: Double): Double {
        if (!p.isFinite() || !(p > 0 && p < 1)) throw MathError()
        val a = PROBIT_A
        val b = PROBIT_B
        val c = PROBIT_C
        val d = PROBIT_D
        val lowP = 0.02425
        var x = when {
            p < lowP -> {
                val q = sqrt(-2 * ln(p))
                (((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5]) / ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1)
            }
            p <= 1 - lowP -> {
                val q = p - 0.5
                val r = q * q
                (((((a[0] * r + a[1]) * r + a[2]) * r + a[3]) * r + a[4]) * r + a[5]) * q /
                    (((((b[0] * r + b[1]) * r + b[2]) * r + b[3]) * r + b[4]) * r + 1)
            }
            else -> {
                val q = sqrt(-2 * ln(1 - p))
                -(((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5]) / ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1)
            }
        }
        repeat(2) {
            // Φ(x) − p, from whichever tail keeps precision.
            val err = if (p < 0.5) normalCdf(x) - p else (1 - p) - upperTail(x)
            val u = err * sqrt(2 * PI) * exp(x * x / 2)
            x -= u / (1 + x * u / 2)
        }
        return x
    }

    // ---------------------------------------------------------------- binomial

    private fun checkTrials(n: Double) { if (!n.isFinite() || n < 0 || n != floor(n) || n > 1e9) throw MathError() }

    fun binomialPd(x: Double, n: Double, p: Double): Double {
        checkTrials(n); checkP(p)
        if (x != floor(x) || x < 0 || x > n) return 0.0
        if (p == 0.0) return if (x == 0.0) 1.0 else 0.0
        if (p == 1.0) return if (x == n) 1.0 else 0.0
        return Special.binomialTerm(x, n, p, 1 - p)
    }

    /** P(X ≤ x). */
    fun binomialCdf(x: Double, n: Double, p: Double): Double {
        checkTrials(n); checkP(p)
        val k = floor(x)
        if (k < 0) return 0.0
        if (k >= n) return 1.0
        if (p == 0.0) return 1.0
        if (p == 1.0) return 0.0
        return Special.betaI(n - k, k + 1, 1 - p, p)
    }

    /** P(lower ≤ X ≤ upper). */
    fun binomialCd(lower: Double, upper: Double, n: Double, p: Double): Double =
        if (lower > upper) 0.0
        else between(kotlin.math.ceil(lower) - 1, upper, { binomialCdf(it, n, p) }, { binomialSf(it, n, p) })

    /** P(X > x). */
    private fun binomialSf(x: Double, n: Double, p: Double): Double {
        val k = floor(x)
        if (k < 0) return 1.0
        if (k >= n || p == 0.0) return 0.0
        if (p == 1.0) return 1.0
        return Special.betaI(k + 1, n - k, p)
    }

    /** Smallest x with P(X ≤ x) ≥ area (bisection over 0..n). */
    fun binomialInv(area: Double, n: Double, p: Double): Double {
        checkTrials(n); checkP(p)
        if (!area.isFinite() || !(area >= 0 && area <= 1)) throw MathError()
        return smallestK(area, n.toLong()) { binomialCdf(it.toDouble(), n, p) }.toDouble()
    }

    // ---------------------------------------------------------------- Poisson

    fun poissonPd(x: Double, lambda: Double): Double {
        checkPos(lambda)
        if (x != floor(x) || x < 0) return 0.0
        return Special.poissonTerm(x, lambda)
    }

    fun poissonCdf(x: Double, lambda: Double): Double {
        checkPos(lambda)
        val k = floor(x)
        if (k < 0) return 0.0
        if (k == Double.POSITIVE_INFINITY) return 1.0
        return Special.gammaQ(k + 1, lambda)
    }

    fun poissonCd(lower: Double, upper: Double, lambda: Double): Double =
        if (lower > upper) 0.0
        else between(kotlin.math.ceil(lower) - 1, upper, { poissonCdf(it, lambda) }, {
            val k = floor(it)
            if (k < 0) 1.0 else if (k == Double.POSITIVE_INFINITY) 0.0 else Special.gammaP(k + 1, lambda)
        })

    fun poissonInv(area: Double, lambda: Double): Double {
        checkPos(lambda)
        if (!area.isFinite() || !(area >= 0 && area < 1) || lambda > 1e12) throw MathError()
        val initial = lambda + 20 * sqrt(lambda) + 20
        var hi = max(16L, initial.toLong())
        while (poissonCdf(hi.toDouble(), lambda) < area) {
            if (hi > Long.MAX_VALUE / 2) throw MathError()
            hi *= 2
        }
        return smallestK(area, hi) { poissonCdf(it.toDouble(), lambda) }.toDouble()
    }

    private fun smallestK(area: Double, hi0: Long, cdf: (Long) -> Double): Long {
        var lo = 0L
        var hi = hi0
        if (cdf(0) >= area) return 0
        while (hi - lo > 1) {
            val mid = lo + (hi - lo) / 2
            if (cdf(mid) >= area - 1e-15) hi = mid else lo = mid
        }
        return hi
    }

    // ---------------------------------------------------------------- t, χ², F

    fun studentTPd(x: Double, df: Double): Double {
        checkPos(df)
        val t = Special.stirlingError((df + 1) / 2) - Special.stirlingError(df / 2) - Special.deviance(df / 2, (df + 1) / 2)
        return exp(t - df / 2 * kotlin.math.ln1p(x * x / df)) / sqrt(2 * PI * (1 + x * x / df))
    }

    fun studentTCdf(x: Double, df: Double): Double {
        checkPos(df)
        if (x.isInfinite()) return if (x > 0) 1.0 else 0.0
        val ib = Special.betaI(df / 2, 0.5, df / (df + x * x), x * x / (df + x * x))
        return if (x >= 0) 1 - ib / 2 else ib / 2
    }

    /** P(lower ≤ X ≤ upper) for lower ≤ upper; the same for χ² and F below. */
    fun studentTCd(lower: Double, upper: Double, df: Double): Double =
        between(lower, upper, { studentTCdf(it, df) }, { studentTCdf(-it, df) })

    fun chiSquareCd(lower: Double, upper: Double, df: Double): Double =
        between(lower, upper, { chiSquareCdf(it, df) }, { if (it <= 0) 1.0 else Special.gammaQ(df / 2, it / 2) })

    fun fCd(lower: Double, upper: Double, d1: Double, d2: Double): Double =
        between(lower, upper, { fCdf(it, d1, d2) }, {
            if (it <= 0) 1.0 else if (it == Double.POSITIVE_INFINITY) 0.0 else Special.betaI(d2 / 2, d1 / 2, d2 / (d1 * it + d2), d1 * it / (d1 * it + d2))
        })

    fun chiSquarePd(x: Double, df: Double): Double {
        checkPos(df)
        if (x < 0) return 0.0
        if (x == 0.0) return if (df == 2.0) 0.5 else if (df < 2) Double.POSITIVE_INFINITY else 0.0
        if (x == Double.POSITIVE_INFINITY) return 0.0
        return if (df >= 2) Special.poissonTerm(df / 2 - 1, x / 2) / 2 else Special.poissonTerm(df / 2, x / 2) * df / 2 / x
    }

    fun chiSquareCdf(x: Double, df: Double): Double {
        checkPos(df)
        return if (x <= 0) 0.0 else Special.gammaP(df / 2, x / 2)
    }

    fun fPd(x: Double, d1: Double, d2: Double): Double {
        checkPos(d1); checkPos(d2)
        if (x < 0 || x == Double.POSITIVE_INFINITY) return 0.0
        if (x == 0.0) return if (d1 == 2.0) 1.0 else if (d1 < 2) Double.POSITIVE_INFINITY else 0.0
        val p = d1 * x / (d1 * x + d2)
        val q = d2 / (d1 * x + d2)
        return if (d1 >= 2) d1 * q / 2 * Special.binomialTerm((d1 - 2) / 2, (d1 + d2 - 2) / 2, p, q)
        else d1 * d1 * q / (2 * p * (d1 + d2)) * Special.binomialTerm(d1 / 2, (d1 + d2) / 2, p, q)
    }

    fun fCdf(x: Double, d1: Double, d2: Double): Double {
        checkPos(d1); checkPos(d2)
        return if (x <= 0) 0.0 else if (x == Double.POSITIVE_INFINITY) 1.0 else Special.betaI(d1 / 2, d2 / 2, d1 * x / (d1 * x + d2), d2 / (d1 * x + d2))
    }

    /** The x > 0 where the rising [cdf] (or its complement [sf]) leaves [area] on the [tail] side; by bisection on ln x. */
    private fun positiveInv(area: Double, tail: Tail, cdf: (Double) -> Double, sf: (Double) -> Double): Double {
        if (!(area > 0 && area < 1) || tail == Tail.CENTER) throw MathError()
        // Compare on the side with the small number, where the digits are.
        val small = min(area, 1 - area)
        val below = (tail == Tail.LEFT) == (area <= 0.5)
        fun tooFar(x: Double) = if (below) cdf(x) >= small else sf(x) <= small
        var lo = 1.0
        var hi = 1.0
        while (tooFar(lo)) { lo /= 4; if (lo < 1e-300) throw MathError() }
        while (!tooFar(hi)) { hi *= 4; if (hi > 1e300) throw MathError() }
        repeat(200) {
            val mid = sqrt(lo) * sqrt(hi)
            if (mid <= lo || mid >= hi) return mid
            if (tooFar(mid)) hi = mid else lo = mid
        }
        return sqrt(lo) * sqrt(hi)
    }

    /** The t with the given area to its left, to its right, or between −t and t. */
    fun studentTInv(area: Double, df: Double, tail: Tail = Tail.LEFT): Double {
        checkPos(df)
        if (!(area > 0 && area < 1)) throw MathError()
        if (tail != Tail.CENTER && area == 0.5) return 0.0
        val upper = if (tail == Tail.CENTER) (1 - area) / 2 else min(area, 1 - area)
        val t = positiveInv(upper, Tail.RIGHT, { studentTCdf(it, df) }, { studentTCdf(-it, df) })
        return if (tail == Tail.CENTER || (tail == Tail.LEFT) == (area > 0.5)) t else -t
    }

    fun chiSquareInv(area: Double, df: Double, tail: Tail = Tail.LEFT): Double {
        checkPos(df)
        return positiveInv(area, tail, { chiSquareCdf(it, df) }, { chiSquareCd(it, Double.POSITIVE_INFINITY, df) })
    }

    fun fInv(area: Double, d1: Double, d2: Double, tail: Tail = Tail.LEFT): Double {
        checkPos(d1); checkPos(d2)
        return positiveInv(area, tail, { fCdf(it, d1, d2) }, { fCd(it, Double.POSITIVE_INFINITY, d1, d2) })
    }
}
