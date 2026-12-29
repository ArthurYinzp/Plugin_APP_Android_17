package com.zpyin.tools.plugin.axiom.engine

import java.math.BigInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt

/** "Math ERROR": a value outside a function's domain, overflow, division by zero, no solution. */
open class MathError(message: String = "Math ERROR") : RuntimeException(message)

/** "Syntax ERROR" at character [pos] of the serialised expression. */
class SyntaxError(val pos: Int, message: String = "Syntax ERROR") : RuntimeException(message)

/**
 * A calculator value. Exact values ([Q], [Surd], [PiQ]) stay exact through arithmetic as long as the
 * result fits one of those shapes; anything else falls back to a double ([Real]) or a complex double ([Cplx]).
 */
sealed interface Num

data class Q(val v: Rational) : Num {
    constructor(n: Long) : this(Rational.of(n))
}

/** a + b·√r with r > 1 and not a perfect square (square factors are pulled out as far as cheap), b ≠ 0. */
data class Surd(val a: Rational, val b: Rational, val r: BigInteger) : Num

/** c·π, c ≠ 0. */
data class PiQ(val c: Rational) : Num

data class Real(val v: Double) : Num

data class Cplx(val re: Double, val im: Double) : Num

/** Two labelled results (Pol, Rec). Only valid as a final result. */
data class Pair2(val a: Num, val b: Num, val la: String, val lb: String) : Num

val ZERO = Q(Rational.ZERO)
val ONE = Q(Rational.ONE)

val Num.isExact get() = this is Q || this is Surd || this is PiQ

fun Num.toDouble(): Double = when (this) {
    is Q -> v.toDouble()
    is Surd -> surdValue(this)
    is PiQ -> c.toDouble() * PI
    is Real -> v
    is Cplx -> if (im == 0.0) re else throw MathError()
    is Pair2 -> throw MathError()
}

/** a + b√r; when the two parts nearly cancel, as in (√2 − 1)^20, through (a² − b²r) / (a − b√r). */
private fun surdValue(s: Surd): Double {
    val x = s.a.toDouble()
    val y = s.b.toDouble() * sqrt(s.r.toDouble())
    if (x == 0.0 || (x < 0) == (y < 0)) return x + y
    return (s.a * s.a - s.b * s.b * Rational.of(s.r)).toDouble() / (x - y)
}

/** π to 100 digits, for results a double π cannot give to ten figures (355÷113 − π, sin of a large angle). */
internal val BIG_PI = java.math.BigDecimal(
    "3.141592653589793238462643383279502884197169399375105820974944592307816406286208998628034825342117068",
)

/** x + y as doubles, where rounding noise left over by a full cancellation counts as 0. */
private fun plus(x: Double, y: Double): Double {
    val s = x + y
    return if (abs(s) <= 1e-15 * abs(x)) 0.0 else s
}

/** c·π + q. */
private fun piPlus(c: Rational, q: Rational): Num {
    val d = c.toDouble() * PI + q.toDouble()
    if (abs(d) > 0.01 * abs(q.toDouble())) return real(d)
    val mc = java.math.MathContext(60)
    return real(c.toBigDecimal(mc).multiply(BIG_PI, mc).add(q.toBigDecimal(mc)).toDouble())
}

fun Num.toComplex(): Cplx = if (this is Cplx) this else Cplx(toDouble(), 0.0)

/** A finite double, or Math ERROR. */
fun real(d: Double): Real = if (d.isFinite()) Real(d) else throw MathError()

fun cplx(re: Double, im: Double): Num = when {
    !re.isFinite() || !im.isFinite() -> throw MathError()
    im == 0.0 -> Real(re)
    else -> Cplx(re, im)
}

/** Builds the simplest exact value; huge numbers fall back to doubles. */
fun exact(v: Rational): Num = if (v.bits > MAX_BITS) real(v.toDouble()) else Q(v)

fun surd(a: Rational, b: Rational, r: BigInteger): Num = when {
    b.isZero || r == BigInteger.ONE -> exact(a + b * Rational.of(r))
    r.signum() == 0 -> exact(a)
    a.bits > MAX_BITS || b.bits > MAX_BITS -> real(surdValue(Surd(a, b, r)))
    else -> Surd(a, b, r)
}

fun piq(c: Rational): Num = if (c.isZero) ZERO else PiQ(c)

private const val MAX_BITS = 4096

/** n = k²·s with s as square-free as trial division up to 10⁵ can make it. */
fun sqrtSplit(n: BigInteger): Pair<BigInteger, BigInteger> {
    if (n.signum() == 0) return BigInteger.ZERO to BigInteger.ONE
    val root = n.sqrt()
    if (root * root == n) return root to BigInteger.ONE
    var k = BigInteger.ONE
    var s = n
    var p = 2L
    while (p <= 100_000) {
        val pp = BigInteger.valueOf(p * p)
        if (pp > s) break
        while (s.mod(pp).signum() == 0) { s /= pp; k *= BigInteger.valueOf(p) }
        p += if (p == 2L) 1 else 2
    }
    val t = s.sqrt()
    if (t * t == s) { k *= t; s = BigInteger.ONE }
    return k to s
}

/** Exact square root of a non-negative rational: √(n/d) = √(n·d)/d. */
fun sqrtExact(q: Rational): Num {
    val (k, s) = sqrtSplit(q.num * q.den)
    return surd(Rational.ZERO, Rational.of(k, q.den), s)
}

/** Exact k-th root of a non-negative rational if numerator and denominator are perfect powers. */
fun rootExact(q: Rational, k: Int): Rational? {
    fun iroot(n: BigInteger): BigInteger? {
        if (n.signum() == 0) return n
        val d = n.toDouble()
        if (!d.isFinite()) return null
        val x = BigInteger.valueOf(Math.round(d.pow(1.0 / k)))
        for (delta in -2L..2L) {
            val c = x + BigInteger.valueOf(delta)
            if (c.signum() >= 0 && c.pow(k) == n) return c
        }
        return null
    }
    val n = iroot(q.num) ?: return null
    val d = iroot(q.den) ?: return null
    return Rational.of(n, d)
}

/** Arithmetic on [Num]. [complex] allows results such as √−1 = i; otherwise they are Math ERROR. */
class Ops(var complex: Boolean = false) {

    fun neg(x: Num): Num = when (x) {
        is Q -> Q(-x.v)
        is Surd -> Surd(-x.a, -x.b, x.r)
        is PiQ -> PiQ(-x.c)
        is Real -> Real(-x.v)
        is Cplx -> Cplx(-x.re, -x.im)
        is Pair2 -> throw MathError()
    }

    fun add(x: Num, y: Num): Num {
        if (x is Pair2 || y is Pair2) throw MathError()
        if (x is Q && y is Q) return exact(x.v + y.v)
        if (x is PiQ && y is PiQ) return piq(x.c + y.c)
        if (x is PiQ && y is Q) return piPlus(x.c, y.v)
        if (x is Q && y is PiQ) return piPlus(y.c, x.v)
        val sx = x.surdParts()
        val sy = y.surdParts()
        if (sx != null && sy != null) {
            val r = if (sx.third == BigInteger.ONE) sy.third else sx.third
            if ((sx.third == r || sx.second.isZero) && (sy.third == r || sy.second.isZero)) {
                return surd(sx.first + sy.first, sx.second + sy.second, r)
            }
        }
        if (x is Cplx || y is Cplx) {
            val a = x.toComplex()
            val b = y.toComplex()
            return cplx(plus(a.re, b.re), plus(a.im, b.im))
        }
        return real(plus(x.toDouble(), y.toDouble()))
    }

    fun sub(x: Num, y: Num) = add(x, neg(y))

    fun mul(x: Num, y: Num): Num {
        if (x is Pair2 || y is Pair2) throw MathError()
        if (x is Q && y is Q) return exact(x.v * y.v)
        if (x is PiQ && y is Q) return piq(x.c * y.v)
        if (x is Q && y is PiQ) return piq(x.v * y.c)
        val sx = x.surdParts()
        val sy = y.surdParts()
        if (sx != null && sy != null) {
            val (a1, b1, r1) = sx
            val (a2, b2, r2) = sy
            when {
                b1.isZero -> return surd(a1 * a2, a1 * b2, r2)
                b2.isZero -> return surd(a1 * a2, a2 * b1, r1)
                r1 == r2 -> return surd(a1 * a2 + b1 * b2 * Rational.of(r1), a1 * b2 + a2 * b1, r1)
                a1.isZero && a2.isZero -> {
                    val (k, s) = sqrtSplit(r1 * r2)
                    return surd(Rational.ZERO, b1 * b2 * Rational.of(k), s)
                }
            }
        }
        if (x is Cplx || y is Cplx) {
            val a = x.toComplex()
            val b = y.toComplex()
            return cplx(a.re * b.re - a.im * b.im, a.re * b.im + a.im * b.re)
        }
        return real(x.toDouble() * y.toDouble())
    }

    fun div(x: Num, y: Num): Num {
        if (x is Pair2 || y is Pair2) throw MathError()
        if (y is Q && y.v.isZero) throw MathError()
        if (x is Q && y is Q) return exact(x.v / y.v)
        if (x is PiQ && y is PiQ) return exact(x.c / y.c)
        if (x is PiQ && y is Q) return piq(x.c / y.v)
        val sx = x.surdParts()
        val sy = y.surdParts()
        if (sx != null && sy != null) {
            val (a, b, r) = sy
            if (b.isZero) return mul(x, Q(Rational.ONE / a))
            if (sx.second.isZero || sx.third == r || a.isZero) {
                // Multiply by the conjugate: 1/(a + b√r) = (a − b√r)/(a² − b²r).
                val d = a * a - b * b * Rational.of(r)
                if (d.isZero) throw MathError()
                return mul(x, surd(a / d, -b / d, r))
            }
        }
        if (x is Cplx || y is Cplx) {
            val a = x.toComplex()
            val b = y.toComplex()
            if (b.re == 0.0 && b.im == 0.0) throw MathError()
            // Smith's formula: avoids spurious overflow/underflow in b.re² + b.im² for extreme magnitudes.
            return if (kotlin.math.abs(b.re) >= kotlin.math.abs(b.im)) {
                val r = b.im / b.re
                val d = b.re + b.im * r
                cplx((a.re + a.im * r) / d, (a.im - a.re * r) / d)
            } else {
                val r = b.re / b.im
                val d = b.im + b.re * r
                cplx((a.re * r + a.im) / d, (a.im * r - a.re) / d)
            }
        }
        val d = y.toDouble()
        if (d == 0.0) throw MathError()
        return real(x.toDouble() / d)
    }

    fun pow(x: Num, y: Num): Num {
        if (x is Pair2 || y is Pair2) throw MathError()
        if (y is Q) {
            val e = y.v
            if (e.isInteger && e.num.bitLength() < 31) {
                val n = e.num.toInt()
                powInt(x, n)?.let { return it }
            } else if (x is Q && e.den.bitLength() < 8) {
                // Rational exponent p/q: exact when the q-th root is exact (or a square root).
                val q = e.den.toInt()
                val p = e.num
                val base = x.v
                if (p.bitLength() < 31) {
                    val neg = base.signum < 0
                    if (!neg || q % 2 == 1) {
                        val root = rootExact(base.abs(), q)
                        if (root != null) {
                            val r = if (neg) -root else root
                            powInt(Q(r), p.toInt())?.let { return it }
                        } else if (q == 2 && !neg) {
                            powInt(sqrtExact(base), p.toInt())?.let { return it }
                        }
                    }
                }
            }
            // An odd root of a negative value is real: ∛−8 = −2, also for decimals.
            if (x !is Cplx && !e.isInteger && e.den.testBit(0) && e.den.bitLength() < 8 && x.toDouble() < 0) {
                val v = (-x.toDouble()).pow(e.toDouble())
                return real(if (e.num.testBit(0)) -v else v)
            }
        }
        if (x is Cplx && y !is Cplx) {
            // A whole exponent kept as a decimal (2.0): multiply out as well, cpow would add rounding noise.
            val n = y.toDouble()
            if (n == Math.rint(n) && abs(n) < Int.MAX_VALUE) powInt(x, n.toInt())?.let { return it }
        }
        if (x is Cplx || y is Cplx) return cpow(x.toComplex(), y.toComplex())
        val a = x.toDouble()
        val b = y.toDouble()
        if (a == 0.0 && b < 0) throw MathError()
        if (a < 0 && b != Math.rint(b)) {
            if (!complex) throw MathError()
            return cpow(Cplx(a, 0.0), Cplx(b, 0.0))
        }
        return real(a.pow(b))
    }

    private fun powInt(x: Num, n: Int): Num? {
        if (n == 0) {
            if (x is Q && x.v.isZero) throw MathError()
            return ONE
        }
        // Complex: invert first, so a large power underflows to 0 instead of overflowing.
        if (n < 0) return if (x is Cplx) powInt(div(ONE, x), -n) else powInt(x, -n)?.let { div(ONE, it) }
        return when (x) {
            is Q -> if (x.v.bits.toLong() * n > 20_000) real(x.v.toDouble().pow(n)) else exact(x.v.pow(n))
            is PiQ -> if (n == 1) x else null
            is Surd -> if (n > 64) null else squaring(x, n)
            is Cplx -> squaring(x, n)
            else -> null
        }
    }

    private fun squaring(x: Num, n: Int): Num {
        var acc: Num = ONE
        var base: Num = x
        var k = n
        while (true) {
            if (k and 1 == 1) acc = mul(acc, base)
            k = k shr 1
            if (k == 0) return acc
            base = mul(base, base)
        }
    }

    fun sqrt(x: Num): Num {
        if (x is Q) {
            if (x.v.signum >= 0) return sqrtExact(x.v)
            if (!complex) throw MathError()
            val s = sqrtExact(-x.v)
            return if (s is Q) Cplx(0.0, s.v.toDouble()) else Cplx(0.0, s.toDouble())
        }
        if (x is Cplx) return cpow(x, Cplx(0.5, 0.0))
        val d = x.toDouble()
        if (d < 0) {
            if (!complex) throw MathError()
            return Cplx(0.0, sqrt(-d))
        }
        return real(sqrt(d))
    }

    fun cpow(a: Cplx, b: Cplx): Num {
        if (a.re == 0.0 && a.im == 0.0) {
            if (b.re > 0) return ZERO
            throw MathError()
        }
        val lr = ln(hypot(a.re, a.im))
        val th = atan2(a.im, a.re)
        val re = b.re * lr - b.im * th
        val im = b.im * lr + b.re * th
        val m = exp(re)
        return cplx(m * cos(im), m * sin(im))
    }

    fun cexp(z: Cplx): Num {
        val m = exp(z.re)
        return cplx(m * cos(z.im), m * sin(z.im))
    }

    fun cln(z: Cplx): Num {
        if (z.re == 0.0 && z.im == 0.0) throw MathError()
        return cplx(ln(hypot(z.re, z.im)), atan2(z.im, z.re))
    }

    fun csin(z: Cplx) = cplx(sin(z.re) * cosh(z.im), cos(z.re) * sinh(z.im))
    fun csinh(z: Cplx) = cplx(sinh(z.re) * cos(z.im), cosh(z.re) * sin(z.im))
    fun ccosh(z: Cplx) = cplx(cosh(z.re) * cos(z.im), sinh(z.re) * sin(z.im))
    fun ccos(z: Cplx) = cplx(cos(z.re) * cosh(z.im), -sin(z.re) * sinh(z.im))
}

/** (a, b, r) for a + b√r when [this] is a rational or a surd. */
private fun Num.surdParts(): Triple<Rational, Rational, BigInteger>? = when (this) {
    is Q -> Triple(v, Rational.ZERO, BigInteger.ONE)
    is Surd -> Triple(a, b, r)
    else -> null
}
