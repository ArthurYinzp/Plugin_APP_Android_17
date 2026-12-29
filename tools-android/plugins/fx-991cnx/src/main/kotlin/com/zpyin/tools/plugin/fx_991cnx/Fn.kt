package com.zpyin.tools.plugin.fx_991cnx

import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode

enum class Angle(val halfTurn: Int) { DEG(180), RAD(0), GRA(200) }

/** The calculator's functions of real and complex numbers, with their input ranges. */
object Fn {
    private fun math(): Nothing = throw CalcError(Err.MATH)

    // --- trigonometry -----------------------------------------------------------------------------------------

    /** The angle as a multiple of 15°, when it is exactly one. */
    private fun fifteenths(x: Real, a: Angle): Int? {
        val e = x.ex ?: return null
        val turns = when {
            e.isZero -> return 0
            a == Angle.RAD -> if (e.pi) e.terms[1]!! else return null
            else -> (e.rat ?: return null) / Rat.of(a.halfTurn.toLong())
        }
        val k = turns * Rat.of(12)
        return if (k.isInt) k.n.mod(BigInteger.valueOf(24)).toInt() else null
    }

    private fun radians(x: Real, a: Angle): BigDecimal {
        val limit = when (a) { Angle.DEG -> 9e9; Angle.RAD -> 157079632.7; Angle.GRA -> 1e10 }
        if (x.v.abs().toDouble() >= limit) math()
        return if (a == Angle.RAD) x.v else Dec.toRadians(x.v, a.halfTurn)
    }

    private val SIN: Array<Exact> = run {
        val half = Rat.of(1, 2); val q = Rat.of(1, 4)
        val first = arrayOf(
            Exact.ZERO, Exact.of(q, 6, -q, 2), Exact.of(half), Exact.of(half, 2), Exact.of(half, 3), Exact.of(q, 6, q, 2), Exact.ONE,
        )
        Array(24) { k -> val m = k % 12; val e = first[if (m <= 6) m else 12 - m]; if (k < 12) e else -e }
    }

    fun sin(x: Real, a: Angle): Real {
        val r = radians(x, a)
        fifteenths(x, a)?.let { return Real.of(SIN[it]) }
        return Real.approx(Dec.sinCos(r).first)
    }

    fun cos(x: Real, a: Angle): Real {
        val r = radians(x, a)
        fifteenths(x, a)?.let { return Real.of(SIN[(it + 6) % 24]) }
        return Real.approx(Dec.sinCos(r).second)
    }

    fun tan(x: Real, a: Angle): Real {
        val r = radians(x, a)
        fifteenths(x, a)?.let { val c = SIN[(it + 6) % 24]; if (c.isZero) math(); return Real.of(SIN[it]) / Real.of(c) }
        val (s, c) = Dec.sinCos(r)
        if (c.signum() == 0) math()
        return Real.approx(Dec.div(s, c))
    }

    /** Turns [k]·15° into an exact value in the current unit. */
    private fun angle(k: Int, a: Angle) = when (a) {
        Angle.RAD -> Real.of(Exact.pi(Rat.of(k.toLong(), 12)))
        else -> Real.of(Rat.of(k.toLong() * a.halfTurn, 12))
    }

    private fun fromRadians(v: BigDecimal, a: Angle) =
        if (a == Angle.RAD) Real.approx(v) else Real.approx(Dec.div(Dec.mul(v, BigDecimal(a.halfTurn)), Dec.PI))

    fun asin(x: Real, a: Angle): Real {
        if (x.v.abs() > Dec.ONE) math()
        if (x.ex != null) for (k in -6..6) if (SIN[(k + 24) % 24] == x.ex) return angle(k, a)
        return fromRadians(Dec.asin(x.v), a)
    }

    fun acos(x: Real, a: Angle): Real {
        if (x.v.abs() > Dec.ONE) math()
        if (x.ex != null) for (k in 0..12) if (SIN[(k + 6) % 24] == x.ex) return angle(k, a)
        return fromRadians(Dec.acos(x.v), a)
    }

    fun atan(x: Real, a: Angle): Real {
        if (x.ex != null) for (k in -5..5) {
            val t = Real.of(SIN[(k + 24) % 24]) / Real.of(SIN[(k + 30) % 24])
            if (t.ex == x.ex) return angle(k, a)
        }
        return fromRadians(Dec.atan(x.v), a)
    }

    /** The angle of the point (x, y), −180° < θ ≤ 180°. */
    fun arg(x: Real, y: Real, a: Angle): Real {
        if (x.isZero) return angle(6 * y.sign, a)
        if (y.isZero) return angle(if (x.sign < 0) 12 else 0, a)
        val t = atan(y / x, a)
        return if (x.sign > 0) t else t + angle(12 * y.sign, a)
    }

    fun toUnit(x: Real, from: Angle, to: Angle): Real = if (from == to) x else x * halfTurn(to) / halfTurn(from)
    private fun halfTurn(a: Angle) = if (a == Angle.RAD) Real.PI else Real.of(a.halfTurn.toLong())

    // --- exponentials ----------------------------------------------------------------------------------------

    fun exp(x: Real): Real = if (x.isZero) Real.ONE else Real.approx(Dec.exp(x.v))
    fun ln(x: Real): Real = if (x.sign > 0 && x.v.compareTo(Dec.ONE) == 0) Real.ZERO else Real.approx(Dec.ln(x.v)).let {
        // ln e = 1 although e itself is only stored to 23 digits.
        if (it.v.subtract(Dec.ONE).abs() < BigDecimal("1e-21")) Real.ONE else it
    }
    fun log(x: Real): Real { val l = Dec.log10(x.v); return if (l.scale() <= 0) Real.exact(l) else Real.approx(l) }

    fun log(base: Real, x: Real): Real {
        if (base.sign <= 0 || x.sign <= 0 || base.v.compareTo(Dec.ONE) == 0) math()
        val q = Dec.div(Dec.ln(x.v), Dec.ln(base.v))
        val n = q.setScale(0, RoundingMode.HALF_EVEN)
        if (q.subtract(n).abs() < BigDecimal("1e-18")) return Real.exact(n)
        // A fractional exponent such as log₄ 2 = 1/2.
        val b = base.rat; val y = x.rat
        if (b != null && y != null) for (d in 2..6) {
            val m = q.multiply(BigDecimal(d)); val k = m.setScale(0, RoundingMode.HALF_EVEN)
            if (m.subtract(k).abs() < BigDecimal("1e-18")) return Real.of(Rat.of(k.toBigInteger(), BigInteger.valueOf(d.toLong())))
        }
        return Real.snap(Real.approx(q), 1e-18)
    }

    fun sinh(x: Real): Real = hyper(x) { p, m -> (p - m) / Real.of(2) }
    fun cosh(x: Real): Real = hyper(x) { p, m -> (p + m) / Real.of(2) }
    fun tanh(x: Real): Real {
        if (x.isZero) return Real.ZERO
        if (x.v.abs().toDouble() > 60) return Real.of(x.sign.toLong())
        return hyper(x) { p, m -> (p - m) / (p + m) }
    }
    private inline fun hyper(x: Real, f: (Real, Real) -> Real): Real {
        if (x.v.abs().toDouble() > 230.2585092) math()
        if (x.v.abs().toDouble() < 1e-7 && !x.isZero) {
            // The two exponentials nearly cancel: use the first terms of the series.
            val c = f(Real.of(2), Real.of(1))
            if (c.v < Dec.ONE) return Real.approx(x.v.add(x.v.pow(3).divide(BigDecimal(if (c.v.toDouble() == 0.5) 6 else -3), Dec.MC)))
        }
        val p = exp(x)
        return f(p, Real.ONE / p)
    }

    fun asinh(x: Real): Real {
        if (x.isZero) return Real.ZERO
        if (x.v.abs().toDouble() >= 5e99) math()
        val a = x.abs()
        if (a.v.toDouble() < 1e-7) return Real.approx(x.v.subtract(x.v.pow(3).divide(BigDecimal(6), Dec.MC)))
        val l = ln(Real.approx(Dec.add(a.v, if (a.v.toDouble() > 1e15) a.v else Dec.sqrt(Dec.add(Dec.mul(a.v, a.v), Dec.ONE)))))
        return if (x.sign < 0) -l else l
    }
    fun acosh(x: Real): Real {
        if (x.v < Dec.ONE || x.v.toDouble() >= 5e99) math()
        if (x.v.toDouble() > 1e15) return ln(Real.approx(Dec.add(x.v, x.v)))
        return ln(Real.approx(Dec.add(x.v, Dec.sqrt(Dec.sub(Dec.mul(x.v, x.v), Dec.ONE)))))
    }
    fun atanh(x: Real): Real {
        if (x.isZero) return Real.ZERO
        if (x.v.abs().toDouble() > 0.9999999999) math()
        return Real.approx(Dec.div(Dec.ln(Dec.div(Dec.add(Dec.ONE, x.v), Dec.sub(Dec.ONE, x.v))), Dec.TWO))
    }

    // --- powers and roots ------------------------------------------------------------------------------------

    fun sqrt(x: Real): Real {
        if (x.sign < 0) math()
        x.rat?.let { q -> Exact.sqrt(q)?.let { return Real.of(it) } }
        return Real.approx(Dec.sqrt(x.v))
    }

    private fun powInt(x: Real, n: Int): Real {
        if (x.isZero) return if (n > 0) Real.ZERO else math()
        val e = x.ex
        if (e != null && !e.pi && kotlin.math.abs(n) <= 400) {
            var acc: Exact? = Exact.ONE; var b: Exact? = e; var k = kotlin.math.abs(n)
            while (k > 0 && acc != null) {
                if (k and 1 == 1) acc = b?.let { acc!!.times(it) }
                k = k shr 1
                if (k > 0) b = b?.let { it.times(it) }
            }
            if (acc != null && n < 0) acc = acc.inverse()
            if (acc != null) return Real.of(acc)
        }
        return Real.approx(Dec.powInt(x.v, n))
    }

    fun pow(x: Real, y: Real): Real {
        if (y.isZero) return if (x.isZero) math() else Real.ONE
        if (y.v.compareTo(Dec.ONE) == 0) return x
        val n = y.int
        if (n != null) {
            if (n.bitLength() < 31) return powInt(x, n.toInt())
            if (x.isZero) return if (n.signum() > 0) Real.ZERO else math()
            val a = Real.approx(Dec.pow(x.abs().v, y.v))
            return if (x.sign < 0 && n.testBit(0)) -a else a
        }
        if (x.isZero) return if (y.sign > 0) Real.ZERO else math()
        val q = y.rat
        if (q != null && q.d.bitLength() < 31) {
            val d = q.d.toInt()
            if (d == 2 && x.sign > 0) { val s = sqrt(x); if (s.ex != null && q.n.bitLength() < 10) return powInt(s, q.n.toInt()) }
            if (x.sign > 0) exactRoot(x, d)?.let { return pow(it, Real.of(Rat.of(q.n))) }
            if (x.sign < 0) {
                if (d % 2 == 0) math()
                exactRoot(x, d)?.let { return pow(it, Real.of(Rat.of(q.n))) }
                val a = Real.approx(Dec.pow(x.v.negate(), y.v))
                return if (q.n.testBit(0)) -a else a
            }
        }
        if (x.sign < 0) math()
        return Real.approx(Dec.pow(x.v, y.v))
    }

    /** ⁿ√x as a fraction, when it is one. */
    private fun exactRoot(x: Real, n: Int): Real? {
        val q = x.rat ?: return null
        if (n > 400) return null
        fun root(b: BigInteger): BigInteger? {
            val g = Math.pow(b.abs().toDouble(), 1.0 / n)
            if (g > 1e15) return null
            val r = BigInteger.valueOf(Math.round(g))
            if (r.pow(n) != b.abs()) return null
            return if (b.signum() < 0) if (n % 2 == 1) -r else null else r
        }
        val a = root(q.n) ?: return null
        val b = root(q.d) ?: return null
        return Real.of(Rat.of(a, b))
    }

    fun root(n: Real, x: Real): Real {
        if (n.isZero) math()
        if (x.isZero) return if (n.sign > 0) Real.ZERO else math()
        val k = n.int
        if (k != null && k.bitLength() < 31) {
            val i = k.toInt()
            if (i == 2) return sqrt(x)
            if (i > 0) exactRoot(x, i)?.let { return it }
            if (x.sign < 0) {
                if (i % 2 == 0) math()
                return -Real.approx(Dec.pow(x.v.negate(), Dec.div(Dec.ONE, n.v)))
            }
        }
        if (x.sign < 0) return pow(x, Real.ONE / n)
        return Real.approx(Dec.pow(x.v, Dec.div(Dec.ONE, n.v)))
    }

    // --- counting --------------------------------------------------------------------------------------------

    fun factorial(x: Real): Real {
        val n = x.int ?: math()
        if (n.signum() < 0 || n > BigInteger.valueOf(69)) math()
        var p = BigInteger.ONE
        for (i in 2..n.toInt()) p *= BigInteger.valueOf(i.toLong())
        return big(p)
    }

    private fun big(p: BigInteger) = Real.of(Rat.of(p))

    private fun counts(n: Real, r: Real): Pair<BigInteger, Int> {
        val a = n.int ?: math(); val b = r.int ?: math()
        if (a.signum() < 0 || b.signum() < 0 || b > a || a >= BigInteger.TEN.pow(10)) math()
        return a to (if (b.bitLength() < 31) b.toInt() else math())
    }

    private val E100 = BigInteger.TEN.pow(100)

    fun permutations(n: Real, r: Real): Real {
        val (a, b) = counts(n, r)
        var p = BigInteger.ONE
        for (i in 0 until b) { p *= a - BigInteger.valueOf(i.toLong()); if (p >= E100) math() }
        return big(p)
    }

    fun combinations(n: Real, r: Real): Real {
        val (a, b0) = counts(n, r)
        val other = a - BigInteger.valueOf(b0.toLong())
        val b = if (other < BigInteger.valueOf(b0.toLong())) other.toInt() else b0
        var p = BigInteger.ONE
        for (i in 1..b) { p = p * (a - BigInteger.valueOf(i - 1L)) / BigInteger.valueOf(i.toLong()); if (p >= E100) math() }
        return big(p)
    }

    // --- complex numbers -------------------------------------------------------------------------------------

    fun abs(z: Num): Real = when {
        z.isReal -> z.re.abs()
        z.re.isZero -> z.im.abs()
        else -> sqrt(z.re * z.re + z.im * z.im)
    }

    fun polar(r: Real, theta: Real, a: Angle) = Num(r * cos(theta, a), r * sin(theta, a))

    fun sqrt(z: Num, a: Angle): Num {
        if (z.isReal) return if (z.re.sign >= 0) Num(sqrt(z.re)) else Num(Real.ZERO, sqrt(-z.re))
        return polar(sqrt(abs(z)), arg(z.re, z.im, a) / Real.of(2), a)
    }

    /** An integer power of a complex number; other exponents are not defined on this calculator. */
    fun pow(z: Num, y: Num): Num {
        if (!y.isReal) math()
        if (z.isReal) return Num(pow(z.re, y.re))
        val n = y.re.int ?: math()
        if (n.abs().bitLength() > 30) math()
        var acc = Num.ONE; var b = z; var k = n.abs().toInt()
        while (k > 0) { if (k and 1 == 1) acc *= b; k = k shr 1; if (k > 0) b *= b }
        return if (n.signum() < 0) Num.ONE / acc else acc
    }
}
