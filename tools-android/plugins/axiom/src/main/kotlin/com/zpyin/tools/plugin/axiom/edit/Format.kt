package com.zpyin.tools.plugin.axiom.edit

import com.zpyin.tools.plugin.axiom.engine.Angle
import com.zpyin.tools.plugin.axiom.engine.Cplx
import com.zpyin.tools.plugin.axiom.engine.MathError
import com.zpyin.tools.plugin.axiom.engine.Num
import com.zpyin.tools.plugin.axiom.engine.NumberTheory
import com.zpyin.tools.plugin.axiom.engine.Ops
import kotlin.math.floor
import kotlin.math.roundToLong
import com.zpyin.tools.plugin.axiom.engine.Pair2
import com.zpyin.tools.plugin.axiom.engine.PiQ
import com.zpyin.tools.plugin.axiom.engine.Q
import com.zpyin.tools.plugin.axiom.engine.Rational
import com.zpyin.tools.plugin.axiom.engine.Root
import com.zpyin.tools.plugin.axiom.engine.Surd
import com.zpyin.tools.plugin.axiom.engine.toDouble
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** Norm 1 / Norm 2 (when to switch to scientific notation), Fix n decimals, Sci n significant digits. */
sealed interface DisplayMode {
    data class Norm(val n: Int) : DisplayMode
    data class Fix(val n: Int) : DisplayMode
    data class Sci(val n: Int) : DisplayMode
}

data class FormatOptions(
    val mode: DisplayMode = DisplayMode.Norm(1),
    val polar: Boolean = false,
    val angle: Angle = Angle.DEG,
    /** Engineering notation: exponent a multiple of 3, shifted by this many steps of 3. */
    val eng: Int? = null,
)

/** Results as natural-display rows: fractions stacked, surds under a root sign, ×10ⁿ as a power. */
object Format {
    private const val DIGITS = 10

    /** [decimal] = the D side of S⇔D; [ensureDecimalPoint] appends ".0" to integer decimals when requested. */
    fun row(n: Num, o: FormatOptions, decimal: Boolean, ensureDecimalPoint: Boolean = false): Row {
        val r = Row()
        build(r, n, o, decimal, ensureDecimalPoint)
        return r
    }

    /** Improper rational as a mixed fraction (e.g. 7/3 → 2 1/3), or null if not applicable. */
    fun mixed(q: Rational): Row? {
        if (q.isInteger || q.num.abs() <= q.den) return null
        val whole = q.num.abs() / q.den
        val rem = q.num.abs() % q.den
        if (digits(whole) + digits(rem) + digits(q.den) > DIGITS + 2) return null
        val r = Row()
        if (q.signum < 0) add(r, "−")
        add(r, whole.toString())
        add(r, " ")
        r.insert(r.items.size, frac(Row().also { add(it, rem.toString()) }, Row().also { add(it, q.den.toString()) }))
        return r
    }

    /** Prime factorisation row (e.g. 360 → 2³×3²×5), or null when not factorable. */
    fun factors(n: Long): Row? {
        val fs = NumberTheory.factorize(n)
        if (fs.isEmpty()) return null
        val r = Row()
        if (n < 0) add(r, "−")
        fs.forEachIndexed { idx, (p, exp) ->
            if (idx > 0) add(r, "×")
            add(r, p.toString())
            if (exp > 1) {
                r.insert(r.items.size, Struct(Kind.POW, listOf(Row().also { add(it, exp.toString()) })))
            }
        }
        return r
    }

    /** Sexagesimal (degrees-minutes-seconds) row, e.g. 12.505 → 12° 30′ 18″. */
    fun dms(d: Double): Row? {
        if (!d.isFinite() || abs(d) >= 1e7) return null
        val neg = d < 0
        val mag = abs(d)
        var totalHundredths = (mag * 360_000.0).roundToLong() // 0.01″ resolution
        val deg = totalHundredths / 360_000L
        totalHundredths %= 360_000L
        val min = totalHundredths / 6_000L
        totalHundredths %= 6_000L
        val secInt = totalHundredths / 100L
        val secFrac = totalHundredths % 100L
        val secStr = when {
            secFrac == 0L -> secInt.toString()
            secFrac % 10L == 0L -> "$secInt.${secFrac / 10L}"
            else -> "$secInt.${secFrac.toString().padStart(2, '0')}"
        }
        val r = Row()
        if (neg && (deg > 0 || min > 0 || secInt > 0 || secFrac > 0)) add(r, "−")
        add(r, "${deg}° ${min}′ ${secStr}″")
        return r
    }

    fun root(root: Root, o: FormatOptions, decimal: Boolean, ensureDecimalPoint: Boolean = false): Row {
        val re = root.re
        val im = root.im
        if (decimal || o.polar || re == null || im == null) return row(root.value, o, decimal, ensureDecimalPoint)
        val r = Row()
        if (re.toDouble() != 0.0) build(r, re, o, false, false)
        val neg = im.toDouble() < 0
        if (neg || r.items.isNotEmpty()) add(r, if (neg) "−" else "+")
        val mag = if (neg) Ops().neg(im) else im
        if (mag != Q(1)) build(r, mag, o, false, false)
        add(r, "i")
        return r
    }

    /** One-line text (history, accessibility). */
    fun text(r: Row): String = buildString {
        for (n in r.items) when (n) {
            is Sym -> append(n.label)
            is Struct -> when (n.kind) {
                Kind.FRAC -> {
                    val num = text(n.slots[0])
                    val den = text(n.slots[1])
                    append(if (num.any { it in "+−×÷ ," }) "($num)" else num).append('/')
                    append(if (den.all { it.isDigit() }) den else "($den)")
                }
                Kind.SQRT -> append("√").append(paren(text(n.slots[0])))
                Kind.POW -> append(superscript(text(n.slots[0])))
                else -> append(n.kind.fn).append('(').append(n.slots.joinToString(",") { text(it) }).append(')')
            }
        }
    }

    private fun paren(s: String) = if (s.length <= 1 || s.all { it.isDigit() }) s else "($s)"

    private fun superscript(s: String) = s.map { SUPER[it] ?: it }.joinToString("")

    private fun add(r: Row, code: String) = r.insert(r.items.size, Sym(code))

    private fun build(r: Row, n: Num, o: FormatOptions, decimal: Boolean, ensureDecimalPoint: Boolean = false) {
        if (!decimal && o.eng == null) when (n) {
            is Q -> if (exactQ(r, n.v)) return
            is Surd -> if (exactSurd(r, n)) return
            is PiQ -> if (exactPi(r, n.c)) return
            else -> Unit
        }
        when (n) {
            is Cplx -> complex(r, n, o, ensureDecimalPoint)
            is Pair2 -> {
                add(r, n.la + "=")
                build(r, n.a, o, decimal, ensureDecimalPoint)
                add(r, ",  " + n.lb + "=")
                build(r, n.b, o, decimal, ensureDecimalPoint)
            }
            else -> decimal(r, n.toDouble(), o, ensureDecimalPoint)
        }
    }

    private fun digits(b: BigInteger) = b.abs().toString().length

    private fun exactQ(r: Row, q: Rational): Boolean {
        if (q.isInteger) {
            if (digits(q.num) > DIGITS) return false
            add(r, (if (q.signum < 0) "−" else "") + q.num.abs())
            return true
        }
        if (digits(q.num) + digits(q.den) > DIGITS) return false
        if (q.signum < 0) add(r, "−")
        r.insert(r.items.size, frac(Row().also { add(it, q.num.abs().toString()) }, Row().also { add(it, q.den.toString()) }))
        return true
    }

    /** (A + B√r)/D with integers A, B, D. */
    private fun exactSurd(r: Row, s: Surd): Boolean {
        val d = s.a.den / s.a.den.gcd(s.b.den) * s.b.den
        val a = (s.a * Rational.of(d)).num
        val b = (s.b * Rational.of(d)).num
        if (digits(a) + digits(b) + digits(s.r) + digits(d) > DIGITS + 2) return false
        val top = Row()
        var neg = false
        if (a.signum() != 0) {
            if (d == BigInteger.ONE) add(top, (if (a.signum() < 0) "−" else "") + a.abs())
            else add(top, a.toString().replace("-", "−"))
            add(top, if (b.signum() < 0) "−" else "+")
        } else if (b.signum() < 0) {
            neg = true
        }
        if (b.abs() != BigInteger.ONE) add(top, b.abs().toString())
        top.insert(top.items.size, Struct(Kind.SQRT, listOf(Row().also { add(it, s.r.toString()) })))
        if (d == BigInteger.ONE) {
            if (neg) add(r, "−")
            top.copy().items.forEach { r.insert(r.items.size, it) }
        } else {
            if (neg) add(r, "−")
            r.insert(r.items.size, frac(top, Row().also { add(it, d.toString()) }))
        }
        return true
    }

    private fun exactPi(r: Row, c: Rational): Boolean {
        if (digits(c.num) + digits(c.den) > DIGITS) return false
        if (c.signum < 0) add(r, "−")
        val top = Row()
        if (c.num.abs() != BigInteger.ONE) add(top, c.num.abs().toString())
        add(top, "π")
        if (c.isInteger) top.copy().items.forEach { r.insert(r.items.size, it) }
        else r.insert(r.items.size, frac(top, Row().also { add(it, c.den.toString()) }))
        return true
    }

    private fun frac(a: Row, b: Row) = Struct(Kind.FRAC, listOf(a, b))

    private fun complex(r: Row, z: Cplx, o: FormatOptions, ensureDecimalPoint: Boolean = false) {
        val scale = hypot(z.re, z.im)
        val re = if (abs(z.re) < 1e-12 * scale) 0.0 else z.re
        val im = if (abs(z.im) < 1e-12 * scale) 0.0 else z.im
        if (o.polar) {
            decimal(r, scale, o, ensureDecimalPoint)
            add(r, "∠")
            decimal(r, o.angle.fromRad(atan2(im, re)), o, ensureDecimalPoint)
            return
        }
        if (im == 0.0) return decimal(r, re, o, ensureDecimalPoint)
        if (re != 0.0) {
            decimal(r, re, o, ensureDecimalPoint)
            add(r, if (im < 0) "−" else "+")
        } else if (im < 0) add(r, "−")
        if (decimalParts(abs(im), o) != ("1" to null)) decimal(r, abs(im), o, ensureDecimalPoint)
        add(r, "i")
    }

    private fun decimal(r: Row, d: Double, o: FormatOptions, ensureDecimalPoint: Boolean = false) {
        val (rawMant, exp) = decimalParts(d, o)
        val mant = if (ensureDecimalPoint && o.mode is DisplayMode.Norm && o.eng == null && '.' !in rawMant) "$rawMant.0" else rawMant
        add(r, mant.replace("-", "−"))
        if (exp != null) {
            add(r, "×10")
            r.insert(r.items.size, Struct(Kind.POW, listOf(Row().also { add(it, exp.toString().replace("-", "−")) })))
        }
    }

    /** Mantissa text and exponent (null without scientific notation). */
    fun decimalParts(d: Double, o: FormatOptions): Pair<String, Int?> {
        if (!d.isFinite()) throw MathError()
        if (d == 0.0) return (if (o.mode is DisplayMode.Fix) BigDecimal.ZERO.setScale(o.mode.n).toPlainString() else "0") to null
        val bd = BigDecimal.valueOf(d)
        o.eng?.let { shift ->
            val rounded = bd.round(MathContext(DIGITS))
            val e = Math.floorDiv(exponent(rounded), 3) * 3 + 3 * shift
            return rounded.movePointLeft(e).stripTrailingZeros().toPlainString() to e
        }
        return when (val m = o.mode) {
            is DisplayMode.Norm -> {
                val rounded = bd.round(MathContext(DIGITS))
                val a = rounded.abs()
                val sci = a >= BigDecimal("1E10") || a < BigDecimal(if (m.n == 1) "0.01" else "1E-9")
                if (sci) {
                    val e = exponent(rounded)
                    rounded.movePointLeft(e).stripTrailingZeros().toPlainString() to e
                } else rounded.stripTrailingZeros().toPlainString() to null
            }
            is DisplayMode.Fix -> {
                if (bd.abs() >= BigDecimal("1E10")) decimalParts(d, o.copy(mode = DisplayMode.Sci(DIGITS)))
                else bd.setScale(m.n, RoundingMode.HALF_UP).toPlainString() to null
            }
            is DisplayMode.Sci -> {
                val rounded = bd.round(MathContext(m.n))
                val e = exponent(rounded)
                rounded.movePointLeft(e).setScale(m.n - 1, RoundingMode.HALF_UP).toPlainString() to e
            }
        }
    }

    private fun exponent(b: BigDecimal) = b.precision() - b.scale() - 1

    private val SUPER = mapOf('0' to '⁰', '1' to '¹', '2' to '²', '3' to '³', '4' to '⁴', '5' to '⁵', '6' to '⁶',
        '7' to '⁷', '8' to '⁸', '9' to '⁹', '−' to '⁻', '-' to '⁻')
}
