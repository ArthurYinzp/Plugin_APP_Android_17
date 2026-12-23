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

    /** ln C(n, k). */
    fun lnChoose(n: Double, k: Double) = lnGamma(n + 1) - lnGamma(k + 1) - lnGamma(n - k + 1)

    /** Regularised lower incomplete gamma P(a, x). */
    fun gammaP(a: Double, x: Double): Double {
        if (x < 0 || a <= 0) throw MathError()
        if (x == 0.0) return 0.0
        return if (x < a + 1) gammaSeries(a, x) else 1 - gammaFraction(a, x)
    }

    /** Regularised upper incomplete gamma Q(a, x) = 1 − P(a, x), accurate in the tail. */
    fun gammaQ(a: Double, x: Double): Double {
        if (x < 0 || a <= 0) throw MathError()
        if (x == 0.0) return 1.0
        return if (x < a + 1) 1 - gammaSeries(a, x) else gammaFraction(a, x)
    }

    private fun gammaSeries(a: Double, x: Double): Double {
        var sum = 1 / a
        var del = sum
        var ap = a
        repeat(10_000) {
            ap += 1
            del *= x / ap
            sum += del
            if (abs(del) < abs(sum) * 1e-16) return sum * exp(-x + a * ln(x) - lnGamma(a))
        }
        return sum * exp(-x + a * ln(x) - lnGamma(a))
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
            if (abs(del - 1) < 1e-16) break
        }
        return exp(-x + a * ln(x) - lnGamma(a)) * h
    }

    /** Regularised incomplete beta I_x(a, b). */
    fun betaI(a: Double, b: Double, x: Double): Double {
        if (a <= 0 || b <= 0 || x < 0 || x > 1) throw MathError()
        if (x == 0.0 || x == 1.0) return x
        val front = exp(lnGamma(a + b) - lnGamma(a) - lnGamma(b) + a * ln(x) + b * ln(1 - x))
        return if (x < (a + 1) / (a + b + 2)) front * betaFraction(a, b, x) / a
        else 1 - front * betaFraction(b, a, 1 - x) / b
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
        for (m in 1..10_000) {
            val m2 = 2 * m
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
            if (abs(del - 1) < 1e-16) break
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
        val p = when (tail) {
            Tail.LEFT -> area
            Tail.RIGHT -> 1 - area
            Tail.CENTER -> 0.5 + area / 2
        }
        return mu + sigma * probit(p)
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
        return exp(Special.lnChoose(n, x) + x * ln(p) + (n - x) * ln(1 - p))
    }

    /** P(X ≤ x). */
    fun binomialCdf(x: Double, n: Double, p: Double): Double {
        checkTrials(n); checkP(p)
        val k = floor(x)
        if (k < 0) return 0.0
        if (k >= n) return 1.0
        if (p == 0.0) return 1.0
        if (p == 1.0) return 0.0
        return Special.betaI(n - k, k + 1, 1 - p)
    }

    /** P(lower ≤ X ≤ upper). */
    fun binomialCd(lower: Double, upper: Double, n: Double, p: Double): Double =
        (binomialCdf(upper, n, p) - binomialCdf(kotlin.math.ceil(lower) - 1, n, p)).coerceIn(0.0, 1.0)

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
        return exp(x * ln(lambda) - lambda - Special.lnGamma(x + 1))
    }

    fun poissonCdf(x: Double, lambda: Double): Double {
        checkPos(lambda)
        val k = floor(x)
        if (k < 0) return 0.0
        return Special.gammaQ(k + 1, lambda)
    }

    fun poissonCd(lower: Double, upper: Double, lambda: Double): Double =
        (poissonCdf(upper, lambda) - poissonCdf(kotlin.math.ceil(lower) - 1, lambda)).coerceIn(0.0, 1.0)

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
        return exp(Special.lnGamma((df + 1) / 2) - Special.lnGamma(df / 2) - 0.5 * ln(df * PI) - (df + 1) / 2 * ln(1 + x * x / df))
    }

    fun studentTCdf(x: Double, df: Double): Double {
        checkPos(df)
        val ib = Special.betaI(df / 2, 0.5, df / (df + x * x))
        return if (x >= 0) 1 - ib / 2 else ib / 2
    }

    fun chiSquarePd(x: Double, df: Double): Double {
        checkPos(df)
        if (x < 0) return 0.0
        if (x == 0.0) return if (df == 2.0) 0.5 else if (df < 2) Double.POSITIVE_INFINITY else 0.0
        return exp((df / 2 - 1) * ln(x) - x / 2 - df / 2 * ln(2.0) - Special.lnGamma(df / 2))
    }

    fun chiSquareCdf(x: Double, df: Double): Double {
        checkPos(df)
        return if (x <= 0) 0.0 else Special.gammaP(df / 2, x / 2)
    }

    fun fPd(x: Double, d1: Double, d2: Double): Double {
        checkPos(d1); checkPos(d2)
        if (x <= 0) return 0.0
        return exp(0.5 * (d1 * ln(d1 * x) + d2 * ln(d2) - (d1 + d2) * ln(d1 * x + d2)) - ln(x) -
            (Special.lnGamma(d1 / 2) + Special.lnGamma(d2 / 2) - Special.lnGamma((d1 + d2) / 2)))
    }

    fun fCdf(x: Double, d1: Double, d2: Double): Double {
        checkPos(d1); checkPos(d2)
        return if (x <= 0) 0.0 else Special.betaI(d1 / 2, d2 / 2, d1 * x / (d1 * x + d2))
    }
}
