package com.zpyin.tools.plugin.fx_991cw

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode

/** Decimal arithmetic with the 23 significant digits the calculator works in, and the elementary functions for it. */
object Dec {
    val MC = MathContext(23, RoundingMode.HALF_UP)
    private val WIDE = MathContext(34, RoundingMode.HALF_EVEN)
    val ZERO: BigDecimal = BigDecimal.ZERO
    val ONE: BigDecimal = BigDecimal.ONE
    val TWO: BigDecimal = BigDecimal(2)
    val TEN: BigDecimal = BigDecimal.TEN

    private val PI_LONG = BigDecimal("3.14159265358979323846264338327950288419716939937510582097494459230781640628620899")
    private val LN10 = BigDecimal("2.302585092994045684017991454684364207601101488628772976033327900967572609677352480235997205")

    /** The values the manual gives for internal calculation. */
    val PI = BigDecimal("3.1415926535897932384626")
    val E = BigDecimal("2.7182818284590452353602")

    private val LIMIT = BigDecimal("1e100")
    private val TINY = BigDecimal("1e-99")

    /** Rounds to 23 digits and applies the calculation range: overflow is an error, underflow is zero. */
    fun fit(v: BigDecimal): BigDecimal {
        val r = v.round(MC)
        val a = r.abs()
        if (a >= LIMIT) throw CalcError(Err.MATH)
        return if (a < TINY) ZERO else r
    }

    fun add(a: BigDecimal, b: BigDecimal): BigDecimal {
        val r = a.add(b, WIDE)
        // Digits lost to cancellation leave a remainder that is only rounding noise.
        if (r.signum() != 0 && a.signum() != 0 && r.abs() < a.abs().scaleByPowerOfTen(-21)) return ZERO
        return fit(r)
    }

    fun sub(a: BigDecimal, b: BigDecimal) = add(a, b.negate())
    fun mul(a: BigDecimal, b: BigDecimal) = fit(a.multiply(b, WIDE))
    fun div(a: BigDecimal, b: BigDecimal): BigDecimal {
        if (b.signum() == 0) throw CalcError(Err.MATH)
        return fit(a.divide(b, WIDE))
    }

    fun sqrt(a: BigDecimal): BigDecimal {
        if (a.signum() < 0) throw CalcError(Err.MATH)
        return if (a.signum() == 0) ZERO else fit(a.sqrt(WIDE))
    }

    fun exp(x: BigDecimal): BigDecimal {
        if (x.toDouble() > 231) throw CalcError(Err.MATH)
        if (x.toDouble() < -235) return ZERO
        return fit(expWide(x))
    }

    private fun expWide(x: BigDecimal): BigDecimal {
        if (x.signum() == 0) return ONE
        val k = x.divide(LN10, 0, RoundingMode.HALF_EVEN).toInt()
        val r = x.subtract(LN10.multiply(BigDecimal(k))).divide(BigDecimal(64), WIDE)
        var term = ONE
        var sum = ONE
        var n = 1
        while (n < 40) {
            term = term.multiply(r, WIDE).divide(BigDecimal(n), WIDE)
            if (term.signum() == 0 || term.abs() < BigDecimal("1e-36")) break
            sum = sum.add(term, WIDE)
            n++
        }
        repeat(6) { sum = sum.multiply(sum, WIDE) }
        return sum.scaleByPowerOfTen(k)
    }

    fun ln(x: BigDecimal): BigDecimal {
        if (x.signum() <= 0) throw CalcError(Err.MATH)
        return fit(lnWide(x))
    }

    private fun lnWide(x: BigDecimal): BigDecimal {
        var e = x.precision() - x.scale() - 1
        var m = x.scaleByPowerOfTen(-e)
        if (m > BigDecimal("3.2")) { m = m.scaleByPowerOfTen(-1); e++ }
        if (m.compareTo(ONE) == 0) return LN10.multiply(BigDecimal(e), WIDE)
        val d = m.subtract(ONE)
        val y = if (d.abs() < BigDecimal("1e-8")) {
            // ln(1+d) by its series: the Newton step would lose the leading digits.
            var t = d; var s = d
            for (n in 2..6) { t = t.multiply(d, WIDE).negate(); s = s.add(t.divide(BigDecimal(n), WIDE), WIDE) }
            s
        } else {
            val y0 = BigDecimal(kotlin.math.ln(m.toDouble()))
            val ey = expWide(y0)
            y0.add(TWO.multiply(m.subtract(ey)).divide(m.add(ey), WIDE), WIDE)
        }
        return y.add(LN10.multiply(BigDecimal(e)), WIDE)
    }

    fun log10(x: BigDecimal): BigDecimal {
        if (x.signum() <= 0) throw CalcError(Err.MATH)
        val s = x.stripTrailingZeros()
        if (s.unscaledValue() == BigInteger.ONE) return BigDecimal(-s.scale())
        return fit(lnWide(x).divide(LN10, WIDE))
    }

    /** sine and cosine of an angle in radians. */
    fun sinCos(x: BigDecimal): Pair<BigDecimal, BigDecimal> {
        val half = PI_LONG.divide(TWO)
        val q = x.divide(half, 0, RoundingMode.HALF_EVEN)
        val r = x.subtract(half.multiply(q)).round(WIDE)
        val r2 = r.multiply(r, WIDE)
        var s = r; var c = ONE
        var ts = r; var tc = ONE
        var n = 1
        while (n < 40) {
            tc = tc.multiply(r2, WIDE).divide(BigDecimal((2 * n - 1) * (2 * n)), WIDE).negate()
            ts = ts.multiply(r2, WIDE).divide(BigDecimal((2 * n) * (2 * n + 1)), WIDE).negate()
            c = c.add(tc, WIDE); s = s.add(ts, WIDE)
            if (tc.abs() < BigDecimal("1e-36")) break
            n++
        }
        return when (q.toBigInteger().mod(BigInteger.valueOf(4)).toInt()) {
            0 -> s to c
            1 -> c to s.negate()
            2 -> s.negate() to c.negate()
            else -> c.negate() to s
        }
    }

    fun atan(x: BigDecimal): BigDecimal {
        if (x.signum() == 0) return ZERO
        if (x.abs() > ONE) {
            val r = PI_LONG.divide(TWO).multiply(BigDecimal(x.signum())).subtract(atan(ONE.divide(x, WIDE)))
            return r.round(MC)
        }
        if (x.abs() < BigDecimal("1e-12")) return x.subtract(x.multiply(x).multiply(x, WIDE).divide(BigDecimal(3), WIDE)).round(MC)
        val y0 = BigDecimal(kotlin.math.atan(x.toDouble()))
        val (s, c) = sinCos(y0)
        val t = x.multiply(c, WIDE).subtract(s).divide(c.add(x.multiply(s, WIDE)), WIDE)
        return y0.add(t).round(MC)
    }

    fun atan2(y: BigDecimal, x: BigDecimal): BigDecimal = when {
        x.signum() == 0 && y.signum() == 0 -> ZERO
        x.signum() == 0 -> PI_LONG.divide(TWO).multiply(BigDecimal(y.signum())).round(MC)
        x.signum() > 0 -> atan(y.divide(x, WIDE))
        y.signum() >= 0 -> atan(y.divide(x, WIDE)).add(PI_LONG).round(MC)
        else -> atan(y.divide(x, WIDE)).subtract(PI_LONG).round(MC)
    }

    fun asin(x: BigDecimal): BigDecimal {
        val a = x.abs()
        if (a > ONE) throw CalcError(Err.MATH)
        if (a.compareTo(ONE) == 0) return PI_LONG.divide(TWO).multiply(BigDecimal(x.signum())).round(MC)
        return atan(x.divide(ONE.subtract(x.multiply(x)).sqrt(WIDE), WIDE))
    }

    fun acos(x: BigDecimal): BigDecimal = PI_LONG.divide(TWO).subtract(asin(x)).round(MC)

    fun pow(a: BigDecimal, b: BigDecimal): BigDecimal = fitExp(b.multiply(lnWide(a), WIDE))

    private fun fitExp(x: BigDecimal): BigDecimal {
        if (x.toDouble() >= 230.26) throw CalcError(Err.MATH)
        return if (x.toDouble() < -235) ZERO else fit(expWide(x))
    }

    fun powInt(a: BigDecimal, n: Int): BigDecimal {
        if (a.signum() == 0) return if (n > 0) ZERO else throw CalcError(Err.MATH)
        val lg = n * (a.precision() - a.scale() - 1).toDouble()
        if (lg > 200) throw CalcError(Err.MATH)
        if (lg < -300) return ZERO
        val p = a.pow(kotlin.math.abs(n), WIDE)
        return fit(if (n < 0) ONE.divide(p, WIDE) else p)
    }

    /** Pi with more digits than a calculation keeps, for turning angles into radians. */
    fun toRadians(x: BigDecimal, halfTurn: Int): BigDecimal = x.multiply(PI_LONG).divide(BigDecimal(halfTurn), MathContext(50))
}

enum class Err(val text: String) {
    SYNTAX("Syntax ERROR"), MATH("Math ERROR"), STACK("Stack ERROR"), ARGUMENT("Argument ERROR"),
    DIMENSION("Dimension ERROR"), VARIABLE("Variable ERROR"), CANNOT_SOLVE("Cannot Solve"), RANGE("Range ERROR"),
    TIME_OUT("Time Out"), CIRCULAR("Circular ERROR"), MEMORY("Memory ERROR"), NOT_DEFINED("Not Defined"),
}

/** A calculator error; [row] and [index] tell where in the expression it happened. */
class CalcError(val kind: Err, var row: Row? = null, var index: Int = 0) : RuntimeException(kind.text) {
    override fun fillInStackTrace(): Throwable = this
}
