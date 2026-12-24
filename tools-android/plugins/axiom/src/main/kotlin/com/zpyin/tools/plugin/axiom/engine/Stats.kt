package com.zpyin.tools.plugin.axiom.engine

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

/** Regression models; [formula] is shown above the coefficients. */
enum class Model(val label: String, val formula: String) {
    LINEAR("a+bx", "y = a + bx"),
    QUADRATIC("_+cx²", "y = a + bx + cx²"),
    LOG("ln x", "y = a + b·ln x"),
    E_EXP("e^x", "y = a·e^(bx)"),
    AB_EXP("ab^x", "y = a·b^x"),
    POWER("ax^b", "y = a·x^b"),
    INVERSE("1/x", "y = a + b/x"),
}

class OneVar(
    val n: Double, val mean: Double, val sum: Double, val sumSq: Double, val popSd: Double, val sampleSd: Double,
    val min: Double, val q1: Double, val median: Double, val q3: Double, val max: Double,
)

class Fit(val model: Model, val a: Double, val b: Double, val c: Double, val r: Double?, val r2: Double) {
    fun y(x: Double): Double = when (model) {
        Model.LINEAR -> a + b * x
        Model.QUADRATIC -> a + b * x + c * x * x
        Model.LOG -> a + b * ln(x)
        Model.E_EXP -> a * exp(b * x)
        Model.AB_EXP -> a * b.pow(x)
        Model.POWER -> a * x.pow(b)
        Model.INVERSE -> a + b / x
    }

    /** x̂ for a given y: one value, or two for the quadratic. */
    fun x(y: Double): List<Double> {
        val out = when (model) {
            Model.LINEAR -> listOf((y - a) / b)
            Model.QUADRATIC -> {
                val d = b * b - 4 * c * (a - y)
                if (c == 0.0) listOf((y - a) / b) else if (d < 0) emptyList()
                else listOf((-b + sqrt(d)) / (2 * c), (-b - sqrt(d)) / (2 * c)).sorted()
            }
            Model.LOG -> listOf(exp((y - a) / b))
            Model.E_EXP -> listOf(ln(y / a) / b)
            Model.AB_EXP -> listOf(ln(y / a) / ln(b))
            Model.POWER -> listOf((y / a).pow(1 / b))
            Model.INVERSE -> listOf(b / (y - a))
        }
        return out.filter { it.isFinite() }
    }
}

/**
 * Statistics over (x, freq) or (x, y, freq) data. With whole-number frequencies the quartiles follow the
 * median-of-halves rule (the median itself is left out of both halves when n is odd); with fractional
 * frequencies they are weighted quantiles at 1/4, 1/2 and 3/4 of the total weight.
 */
object Stats {
    fun oneVar(xs: List<Double>, fs: List<Double>): OneVar {
        if (xs.isEmpty() || xs.size != fs.size) throw MathError()
        if (fs.any { it < 0 || !it.isFinite() }) throw MathError()
        val n = fs.sum()
        if (n <= 0) throw MathError()
        val sum = xs.indices.sumOf { xs[it] * fs[it] }
        val sumSq = xs.indices.sumOf { xs[it] * xs[it] * fs[it] }
        val mean = sum / n
        val ss = xs.indices.sumOf { (xs[it] - mean).let { d -> d * d } * fs[it] }
        val pop = sqrt(ss / n)
        val sample = if (n > 1) sqrt(ss / (n - 1)) else Double.NaN
        val data = xs.indices.filter { fs[it] > 0 }.map { xs[it] to fs[it] }.sortedBy { it.first }
        val whole = fs.all { abs(it - Math.rint(it)) < 1e-9 }
        val (q1, med, q3) = if (whole) quartiles(data, Math.rint(n).toLong()) else Triple(weighted(data, n / 4), weighted(data, n / 2), weighted(data, 3 * n / 4))
        return OneVar(n, mean, sum, sumSq, pop, sample, data.first().first, q1, med, q3, data.last().first)
    }

    /**
     * Weighted quantile: the first value whose cumulative weight passes [t]; when the cumulative weight
     * lands exactly on [t], the mean of that value and the next (as for an even-sized median).
     */
    private fun weighted(data: List<Pair<Double, Double>>, t: Double): Double {
        val eps = 1e-12 * data.sumOf { it.second }
        var acc = 0.0
        for ((i, p) in data.withIndex()) {
            acc += p.second
            if (abs(acc - t) <= eps) return (p.first + data.getOrElse(i + 1) { p }.first) / 2
            if (acc > t) return p.first
        }
        return data.last().first
    }

    /** The k-th smallest value (1-based) with frequencies. */
    private fun kth(data: List<Pair<Double, Double>>, k: Long): Double {
        var acc = 0.0
        for ((x, f) in data) {
            acc += f
            if (acc >= k - 1e-9) return x
        }
        return data.last().first
    }

    /** Median of the values at positions from..to (1-based, inclusive). */
    private fun medianOf(data: List<Pair<Double, Double>>, from: Long, to: Long): Double {
        val len = to - from + 1
        if (len <= 0) return kth(data, from)
        val mid = from + (len - 1) / 2
        return if (len % 2 == 1L) kth(data, mid) else (kth(data, mid) + kth(data, mid + 1)) / 2
    }

    private fun quartiles(data: List<Pair<Double, Double>>, n: Long): Triple<Double, Double, Double> {
        val med = medianOf(data, 1, n)
        if (n == 1L) return Triple(med, med, med)
        val half = n / 2
        val q1 = medianOf(data, 1, half)
        val q3 = medianOf(data, n - half + 1, n)
        return Triple(q1, med, q3)
    }

    class Sums(
        val n: Double, val sx: Double, val sy: Double, val sxx: Double, val syy: Double, val sxy: Double,
        val sx3: Double, val sx4: Double, val sx2y: Double,
    )

    fun sums(xs: List<Double>, ys: List<Double>, fs: List<Double>) = Sums(
        fs.sum(),
        xs.indices.sumOf { xs[it] * fs[it] },
        xs.indices.sumOf { ys[it] * fs[it] },
        xs.indices.sumOf { xs[it] * xs[it] * fs[it] },
        xs.indices.sumOf { ys[it] * ys[it] * fs[it] },
        xs.indices.sumOf { xs[it] * ys[it] * fs[it] },
        xs.indices.sumOf { xs[it].pow(3) * fs[it] },
        xs.indices.sumOf { xs[it].pow(4) * fs[it] },
        xs.indices.sumOf { xs[it] * xs[it] * ys[it] * fs[it] },
    )

    /** How many different values have a positive frequency. */
    private fun distinct(v: List<Double>, fs: List<Double>) = v.indices.filter { fs[it] > 0 }.map { v[it] + 0.0 }.distinct().size

    /** Least squares y = A + Bx with r, on centred data: raw sums lose everything for x like 2026 or 1e9. */
    private fun line(xs: List<Double>, ys: List<Double>, fs: List<Double>): Triple<Double, Double, Double> {
        val n = fs.sum()
        if (n < 2 || distinct(xs, fs) < 2) throw MathError()
        val mx = xs.indices.sumOf { xs[it] * fs[it] } / n
        val my = ys.indices.sumOf { ys[it] * fs[it] } / n
        val sxx = xs.indices.sumOf { (xs[it] - mx) * (xs[it] - mx) * fs[it] }
        val syy = xs.indices.sumOf { (ys[it] - my) * (ys[it] - my) * fs[it] }
        val sxy = xs.indices.sumOf { (xs[it] - mx) * (ys[it] - my) * fs[it] }
        if (!(sxx > 0)) throw MathError()
        val b = sxy / sxx
        val r = if (distinct(ys, fs) < 2 || !(syy > 0)) Double.NaN else (sxy / sqrt(sxx) / sqrt(syy)).coerceIn(-1.0, 1.0)
        return Triple(my - b * mx, b, r)
    }

    fun fit(model: Model, xs: List<Double>, ys: List<Double>, fs: List<Double>): Fit {
        if (xs.size != ys.size || xs.size != fs.size || xs.isEmpty()) throw MathError()
        if (fs.any { it < 0 || !it.isFinite() } || xs.any { !it.isFinite() } || ys.any { !it.isFinite() }) throw MathError()
        fun need(ok: Boolean) { if (!ok) throw MathError() }
        val fit = when (model) {
            Model.LINEAR -> line(xs, ys, fs).let { (a, b, r) -> Fit(model, a, b, 0.0, r, r * r) }
            Model.QUADRATIC -> quadratic(xs, ys, fs)
            Model.LOG -> {
                need(xs.all { it > 0 })
                line(xs.map(::ln), ys, fs).let { (a, b, r) -> Fit(model, a, b, 0.0, r, r * r) }
            }
            Model.E_EXP -> {
                need(ys.all { it > 0 })
                line(xs, ys.map(::ln), fs).let { (a, b, r) -> Fit(model, exp(a), b, 0.0, r, r * r) }
            }
            Model.AB_EXP -> {
                need(ys.all { it > 0 })
                line(xs, ys.map(::ln), fs).let { (a, b, r) -> Fit(model, exp(a), exp(b), 0.0, r, r * r) }
            }
            Model.POWER -> {
                need(xs.all { it > 0 } && ys.all { it > 0 })
                line(xs.map(::ln), ys.map(::ln), fs).let { (a, b, r) -> Fit(model, exp(a), b, 0.0, r, r * r) }
            }
            Model.INVERSE -> {
                need(xs.all { it != 0.0 })
                line(xs.map { 1 / it }, ys, fs).let { (a, b, r) -> Fit(model, a, b, 0.0, r, r * r) }
            }
        }
        need(fit.a.isFinite() && fit.b.isFinite() && fit.c.isFinite()) // e^a can overflow
        return fit
    }

    private fun quadratic(xs: List<Double>, ys: List<Double>, fs: List<Double>): Fit {
        if (fs.sum() < 3 || distinct(xs, fs) < 3) throw MathError()
        // Normal equations for y = α + βu + γu² with u = (x − mid) / h in −1..1, which keeps them well conditioned.
        val used = xs.indices.filter { fs[it] > 0 }.map { xs[it] }
        val mid = used.min() / 2 + used.max() / 2
        val h = used.maxOf { abs(it - mid) }
        val us = xs.map { (it - mid) / h }
        val s = sums(us, ys, fs)
        val m = arrayOf(
            doubleArrayOf(s.n, s.sx, s.sxx, s.sy),
            doubleArrayOf(s.sx, s.sxx, s.sx3, s.sxy),
            doubleArrayOf(s.sxx, s.sx3, s.sx4, s.sx2y),
        )
        val scale = m.maxOf { row -> row.take(3).maxOf(::abs) }
        val tol = if (scale > 0.0) scale * 1e-13 else 1e-300
        for (col in 0 until 3) {
            val p = (col until 3).maxBy { abs(m[it][col]) }
            if (abs(m[p][col]) <= tol) throw MathError()
            val t = m[p]; m[p] = m[col]; m[col] = t
            for (i in 0 until 3) if (i != col) {
                val f = m[i][col] / m[col][col]
                for (j in col until 4) m[i][j] -= f * m[col][j]
            }
        }
        val al = m[0][3] / m[0][0]
        val be = m[1][3] / m[1][1]
        val ga = m[2][3] / m[2][2]
        val c = ga / h / h
        val b = be / h - 2 * c * mid
        val a = al - be / h * mid + c * mid * mid
        val mean = s.sy / s.n
        val ssTot = ys.indices.sumOf { (ys[it] - mean).pow(2) * fs[it] }
        val ssRes = us.indices.sumOf { (ys[it] - (al + be * us[it] + ga * us[it] * us[it])).pow(2) * fs[it] }
        return Fit(Model.QUADRATIC, a, b, c, null, if (ssTot <= 0) 1.0 else 1 - ssRes / ssTot)
    }
}
