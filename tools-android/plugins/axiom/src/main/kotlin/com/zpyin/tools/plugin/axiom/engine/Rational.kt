package com.zpyin.tools.plugin.axiom.engine

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext

/** Exact fraction [num]/[den] in lowest terms, [den] > 0. */
class Rational private constructor(val num: BigInteger, val den: BigInteger) : Comparable<Rational> {
    val isInteger get() = den == BigInteger.ONE
    val signum get() = num.signum()
    val isZero get() = num.signum() == 0

    operator fun plus(o: Rational) = of(num * o.den + o.num * den, den * o.den)
    operator fun minus(o: Rational) = of(num * o.den - o.num * den, den * o.den)
    operator fun times(o: Rational) = of(num * o.num, den * o.den)
    operator fun div(o: Rational): Rational {
        if (o.isZero) throw MathError()
        return of(num * o.den, den * o.num)
    }
    operator fun unaryMinus() = Rational(num.negate(), den)
    fun abs() = if (signum < 0) -this else this

    fun pow(n: Int): Rational = when {
        n == Int.MIN_VALUE -> throw MathError()
        n >= 0 -> Rational(num.pow(n), den.pow(n))
        isZero -> throw MathError()
        else -> of(den.pow(-n), num.pow(-n))
    }

    /** Bits of the larger part: a guard against exact arithmetic that would run away. */
    val bits get() = maxOf(num.bitLength(), den.bitLength())

    fun toDouble(): Double {
        if (num.bitLength() < 1000 && den.bitLength() < 1000) {
            val d = num.toDouble() / den.toDouble()
            if (d.isFinite() && d != 0.0) return d
        }
        return BigDecimal(num).divide(BigDecimal(den), MathContext.DECIMAL64).toDouble()
    }

    fun toBigDecimal(mc: MathContext): BigDecimal = BigDecimal(num).divide(BigDecimal(den), mc)

    fun floor(): BigInteger {
        val (q, r) = num.divideAndRemainder(den)
        return if (r.signum() < 0) q - BigInteger.ONE else q
    }

    override fun compareTo(other: Rational) = (num * other.den).compareTo(other.num * den)
    override fun equals(other: Any?) = other is Rational && num == other.num && den == other.den
    override fun hashCode() = num.hashCode() * 31 + den.hashCode()
    override fun toString() = if (isInteger) num.toString() else "$num/$den"

    companion object {
        val ZERO = Rational(BigInteger.ZERO, BigInteger.ONE)
        val ONE = Rational(BigInteger.ONE, BigInteger.ONE)

        fun of(n: BigInteger, d: BigInteger = BigInteger.ONE): Rational {
            if (d.signum() == 0) throw MathError()
            var a = n
            var b = d
            if (b.signum() < 0) { a = a.negate(); b = b.negate() }
            val g = a.gcd(b)
            return if (g == BigInteger.ONE || g.signum() == 0) Rational(a, b) else Rational(a / g, b / g)
        }

        fun of(n: Long, d: Long = 1) = of(BigInteger.valueOf(n), BigInteger.valueOf(d))

        /** Exact value of a decimal literal such as "12.5" (scaled by 10^[exp]). */
        fun parse(text: String, exp: Int = 0): Rational {
            val bd = BigDecimal(text).scaleByPowerOfTen(exp)
            return if (bd.scale() <= 0) of(bd.toBigIntegerExact()) else of(bd.unscaledValue(), BigInteger.TEN.pow(bd.scale()))
        }

        /** Exact binary value of [d]: only used to detect results that are really integers. */
        fun fromDouble(d: Double): Rational {
            if (!d.isFinite()) throw MathError()
            return parse(BigDecimal(d).toPlainString())
        }
    }
}
