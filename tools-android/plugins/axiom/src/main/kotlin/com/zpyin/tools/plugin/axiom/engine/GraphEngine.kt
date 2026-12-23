package com.zpyin.tools.plugin.axiom.engine

import kotlin.math.abs
import kotlin.math.max

/** Kind of notable feature detected on a plotted curve. */
enum class FeatureKind { ROOT, Y_INTERCEPT, MIN, MAX, INTERSECTION }

/** A point of interest on a plotted curve (or pair of curves). */
data class GraphFeature(
    val kind: FeatureKind,
    val x: Double,
    val y: Double,
    val curveIndex: Int,
    val otherIndex: Int = -1,
)

/**
 * Numerical sampler and feature finder for interactive graphing: adaptive discontinuity detection,
 * roots (zeros), y-intercept, local minima/maxima, and curve-curve intersections.
 */
object GraphEngine {
    /** Evaluates [ast] at [x]; returns null on domain/math errors or non-real results. */
    fun evalAt(ev: Evaluator, ast: Ast, x: Double): Double? = try {
        val v = ev.evalAt(ast, Real(x))
        if (v is Cplx) {
            if (abs(v.im) < 1e-10 && v.re.isFinite()) v.re else null
        } else {
            val d = v.toDouble()
            if (d.isFinite()) d else null
        }
    } catch (_: RuntimeException) {
        null
    }

    /** Samples [ast] across [xMin]..[xMax]; poles/jumps are separated by NaN so lines do not connect asymptotes. */
    fun sample(ev: Evaluator, ast: Ast, xMin: Double, xMax: Double, count: Int = 360): Pair<DoubleArray, DoubleArray> {
        val n = count.coerceAtLeast(16)
        val xs = DoubleArray(n) { i -> xMin + (xMax - xMin) * i / (n - 1) }
        val ys = DoubleArray(n) { i -> evalAt(ev, ast, xs[i]) ?: Double.NaN }
        // Break vertical jumps caused by poles (e.g. tan(x), 1/x) where the midpoint blows up or reverses sign sharply.
        val span = max(1e-9, xMax - xMin)
        for (i in 1 until n) {
            val y0 = ys[i - 1]
            val y1 = ys[i]
            if (y0.isFinite() && y1.isFinite() && abs(y1 - y0) > span * 12.0 && y0 * y1 < 0.0) {
                val mid = evalAt(ev, ast, 0.5 * (xs[i - 1] + xs[i]))
                if (mid == null || abs(mid) > max(abs(y0), abs(y1)) * 2.0) {
                    ys[i] = Double.NaN
                }
            }
        }
        return xs to ys
    }

    /** Finds real roots, y-intercept, and local extrema of [ast] within [xMin]..[xMax]. */
    fun analyzeCurve(ev: Evaluator, ast: Ast, curveIndex: Int, xMin: Double, xMax: Double): List<GraphFeature> {
        val out = ArrayList<GraphFeature>()
        val tol = (xMax - xMin) * 1e-4

        // Y-intercept
        if (0.0 in xMin..xMax) {
            evalAt(ev, ast, 0.0)?.let { y0 ->
                out += GraphFeature(FeatureKind.Y_INTERCEPT, 0.0, tidyZero(y0), curveIndex)
            }
        }

        // Scan grid for sign changes and turning points
        val n = 200
        val xs = DoubleArray(n) { i -> xMin + (xMax - xMin) * i / (n - 1) }
        val ys = DoubleArray(n) { i -> evalAt(ev, ast, xs[i]) ?: Double.NaN }

        val roots = ArrayList<Double>()
        for (i in 0 until n - 1) {
            val y0 = ys[i]
            val y1 = ys[i + 1]
            if (!y0.isFinite() || !y1.isFinite()) continue
            if (abs(y0) < 1e-12) addUnique(roots, xs[i], tol)
            else if (y0 * y1 < 0.0) {
                bisectRoot(xs[i], xs[i + 1], y0) { evalAt(ev, ast, it) }?.let { r ->
                    addUnique(roots, r, tol)
                }
            }
        }
        if (ys.last().isFinite() && abs(ys.last()) < 1e-12) addUnique(roots, xs.last(), tol)

        // Also catch even-multiplicity tangent roots (e.g. x² = 0) and local extrema.
        val extrema = ArrayList<GraphFeature>()
        for (i in 1 until n - 1) {
            val yl = ys[i - 1]
            val ym = ys[i]
            val yr = ys[i + 1]
            if (!yl.isFinite() || !ym.isFinite() || !yr.isFinite()) continue
            val isMin = ym <= yl && ym <= yr && (ym < yl || ym < yr)
            val isMax = ym >= yl && ym >= yr && (ym > yl || ym > yr)
            if (isMin || isMax) {
                val (ex, ey) = goldenSearch(xs[i - 1], xs[i + 1], findMin = isMin) { evalAt(ev, ast, it) } ?: continue
                // Reject spurious jump near a pole
                val edgeSpan = max(abs(yl - ym), abs(yr - ym))
                if (abs(ey - ym) > max(1.0, edgeSpan) * 20.0) continue
                if (abs(ey) < 1e-7) {
                    addUnique(roots, ex, tol)
                }
                if (extrema.none { abs(it.x - ex) < tol }) {
                    extrema += GraphFeature(if (isMin) FeatureKind.MIN else FeatureKind.MAX, tidyZero(ex), tidyZero(ey), curveIndex)
                }
            }
        }

        roots.take(12).forEach { r ->
            out += GraphFeature(FeatureKind.ROOT, tidyZero(r), 0.0, curveIndex)
        }
        out += extrema.take(12)
        return out
    }

    /** Finds intersections between two curves f and g in [xMin]..[xMax]. */
    fun findIntersections(
        ev: Evaluator,
        fAst: Ast,
        gAst: Ast,
        fIdx: Int,
        gIdx: Int,
        xMin: Double,
        xMax: Double,
    ): List<GraphFeature> {
        val n = 200
        val tol = (xMax - xMin) * 1e-4
        val xs = DoubleArray(n) { i -> xMin + (xMax - xMin) * i / (n - 1) }
        val diff: (Double) -> Double? = { x ->
            val fv = evalAt(ev, fAst, x)
            val gv = evalAt(ev, gAst, x)
            if (fv != null && gv != null) fv - gv else null
        }
        val ds = DoubleArray(n) { i -> diff(xs[i]) ?: Double.NaN }
        val found = ArrayList<Double>()
        for (i in 0 until n - 1) {
            val d0 = ds[i]
            val d1 = ds[i + 1]
            if (!d0.isFinite() || !d1.isFinite()) continue
            if (abs(d0) < 1e-12) addUnique(found, xs[i], tol)
            else if (d0 * d1 < 0.0) {
                bisectRoot(xs[i], xs[i + 1], d0, diff)?.let { r -> addUnique(found, r, tol) }
            }
        }
        return found.take(12).mapNotNull { x ->
            val y = evalAt(ev, fAst, x) ?: return@mapNotNull null
            GraphFeature(FeatureKind.INTERSECTION, tidyZero(x), tidyZero(y), fIdx, gIdx)
        }
    }

    private fun bisectRoot(a0: Double, b0: Double, fa0: Double, f: (Double) -> Double?): Double? {
        var a = a0
        var b = b0
        var fa = fa0
        repeat(52) {
            val mid = 0.5 * (a + b)
            if (mid == a || mid == b) return@repeat
            val fm = f(mid) ?: return null
            if (abs(fm) < 1e-13) return mid
            if (fa * fm <= 0.0) b = mid else { a = mid; fa = fm }
        }
        val x = 0.5 * (a + b)
        val fx = f(x) ?: return null
        // Guard against vertical asymptotes (odd poles change sign but |f(x)| blows up instead of vanishing)
        return if (abs(fx) < 1e-5) x else null
    }

    private fun goldenSearch(a0: Double, b0: Double, findMin: Boolean, f: (Double) -> Double?): Pair<Double, Double>? {
        val phi = 0.6180339887498949
        var a = a0
        var b = b0
        var c = b - phi * (b - a)
        var d = a + phi * (b - a)
        var fc = f(c) ?: return null
        var fd = f(d) ?: return null
        repeat(42) {
            val pickLeft = if (findMin) fc < fd else fc > fd
            if (pickLeft) {
                b = d; d = c; fd = fc
                c = b - phi * (b - a)
                fc = f(c) ?: return null
            } else {
                a = c; c = d; fc = fd
                d = a + phi * (b - a)
                fd = f(d) ?: return null
            }
        }
        val x = 0.5 * (a + b)
        val y = f(x) ?: return null
        return x to y
    }

    private fun addUnique(list: MutableList<Double>, x: Double, tol: Double) {
        if (list.none { abs(it - x) < tol }) list += x
    }

    private fun tidyZero(v: Double): Double = if (abs(v) < 1e-12) 0.0 else v
}
