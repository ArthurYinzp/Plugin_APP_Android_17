package com.zpyin.tools.plugin.fx_991cw

import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode

/** The items of the FORMAT menu; [AUTO] is what EXE shows. */
enum class Shown(val label: String) {
    AUTO(""), STANDARD("Standard"), DECIMAL("Decimal"), PRIME("Prime Factor"), RECT("Rectangular Coord"), POLAR("Polar Coord"),
    IMPROPER("Improper Fraction"), MIXED("Mixed Fraction"), ENG("ENG Notation"), SEXA("Sexagesimal"),
}

/** Turns values into what the result line shows. */
class Format(private val s: Settings, private val flat: Boolean = false) {
    private val math get() = s.view.math && !flat
    private val dot get() = if (s.comma) "," else "."
    val comma get() = if (s.comma) ";" else ","

    private fun MutableList<Node>.text(t: String) { for (c in t) add(Tok(c.toString())) }
    private fun row(f: MutableList<Node>.() -> Unit) = Row(mutableListOf<Node>().apply(f))

    // --- decimal numbers ---------------------------------------------------------------------------------------

    /** [v] rounded for the display: the digits and, when it is needed, the exponent. */
    fun digits(v: BigDecimal, kind: Digits = s.digits, count: Int = s.count, max: Int = 10): Pair<String, Int?> {
        if (v.signum() == 0) return when (kind) {
            Digits.FIX -> BigDecimal.ZERO.setScale(count).toPlainString() to null
            Digits.SCI -> BigDecimal.ZERO.setScale(count - 1).toPlainString() to 0
            Digits.NORM -> "0" to null
        }
        val r = v.round(MathContext(max, RoundingMode.HALF_UP))
        fun order(x: BigDecimal) = x.precision() - x.scale() - 1
        when (kind) {
            Digits.SCI -> {
                val q = v.round(MathContext(count, RoundingMode.HALF_UP)); val e = order(q)
                return q.scaleByPowerOfTen(-e).setScale(count - 1).toPlainString() to e
            }
            Digits.FIX -> if (order(r) < 10) {
                val places = minOf(count, 9 - maxOf(0, order(r)))
                return v.setScale(places, RoundingMode.HALF_UP).toPlainString() to null
            }
            Digits.NORM -> {
                val low = if (count == 1) -2 else -9
                if (order(r) in low until 10) return r.stripTrailingZeros().toPlainString() to null
            }
        }
        val e = order(r)
        return r.scaleByPowerOfTen(-e).stripTrailingZeros().toPlainString() to e
    }

    private fun MutableList<Node>.number(m: String, e: Int?) {
        val t = m.removePrefix("-")
        if (m.startsWith("-")) add(Tok("-"))
        val whole = t.substringBefore('.')
        text(if (s.separator && whole.length > 3) whole.reversed().chunked(3).joinToString(if (s.comma) "." else ",").reversed() else whole)
        if ('.' in t) { text(dot); text(t.substringAfter('.')) }
        if (e != null) add(Tok("e:$e"))
    }

    private fun MutableList<Node>.decimal(v: BigDecimal) {
        if (s.engineering) { val e = engExponent(v); if (e != 0 && symbol(e) != null) { eng(v, e); return } }
        val (m, e) = digits(v)
        number(m, e)
    }

    fun decimal(v: Real) = row { decimal(v.v) }

    /** A value in the small font of tables, cut to [width] characters. */
    fun cell(v: BigDecimal, width: Int, norm1: Boolean = false): Row {
        fun size(m: String, e: Int?) = m.length + (if (e == null) 0 else 2 + "$e".length)
        val (m, e) = if (norm1) digits(v, Digits.NORM, 1) else digits(v)
        if (size(m, e) <= width) return row { number(m, e) }
        // Too long for the cell: the last digits are cut off, as the calculator does in its tables.
        for (n in 10 downTo 1) {
            val q = v.round(MathContext(n, RoundingMode.DOWN)).let { if (it.signum() == 0) BigDecimal.ZERO else it.stripTrailingZeros() }
            val order = q.precision() - q.scale() - 1
            val plain = q.signum() == 0 || order in -2 until 10
            val t = if (plain) q.toPlainString() else q.scaleByPowerOfTen(-order).toPlainString()
            if (size(t, if (plain) null else order) <= width) return row { number(t, if (plain) null else order) }
        }
        return row { text("ERROR") }
    }

    // --- engineering notation ----------------------------------------------------------------------------------

    fun engExponent(v: BigDecimal): Int {
        if (v.signum() == 0) return 0
        val r = v.round(MathContext(10, RoundingMode.HALF_UP))
        return Math.floorDiv(r.precision() - r.scale() - 1, 3) * 3
    }

    private fun symbol(e: Int): String? = Ch.ENG_POWER.indexOf(e).let { if (it < 0) null else Ch.ENG[it].toString() }

    private fun MutableList<Node>.eng(v: BigDecimal, e: Int) {
        val q = v.round(MathContext(if (s.digits == Digits.SCI) s.count.coerceAtLeast(1) else 10, RoundingMode.HALF_UP)).scaleByPowerOfTen(-e)
        number(if (q.signum() == 0) "0" else q.stripTrailingZeros().toPlainString(), null)
        val c = symbol(e)
        if (s.engineering && (c != null || e == 0)) { if (c != null) add(Tok(c)) } else add(Tok("e:$e"))
    }

    /** The mantissa and exponent of the ENG conversion mode; [marked] adds the ▶◀ sign. */
    fun engineering(v: Real, e: Int, marked: Boolean): Row = row {
        eng(v.v, e)
        if (marked) { if (s.engineering && e == 0) add(Tok(" ")); add(Tok(Ch.SHIFTS)) }
    }

    // --- exact forms -------------------------------------------------------------------------------------------

    private fun MutableList<Node>.fraction(n: BigInteger, d: BigInteger, mixed: Boolean) {
        val m = mixed && n > d
        val whole = n / d; val rest = n % d
        if (math) {
            if (m) text(whole.toString())
            add(Tmpl(Kind.FRAC, listOf(row { text((if (m) rest else n).toString()) }, row { text(d.toString()) })))
        } else {
            if (m) text("$whole⌟$rest⌟$d") else text("$n⌟$d")
        }
    }

    fun fractionFits(q: Rat): Boolean {
        if (q.isInt) return false
        val n = q.n.abs(); val w = n / q.d
        val digits = (if (w.signum() == 0) 0 else w.toString().length + 1) + (n % q.d).toString().length + 1 + q.d.toString().length
        return digits <= 10
    }

    /** One term of an exact value: sign, numerator, denominator. */
    private class Term(val minus: Boolean, val num: List<Node>, val den: BigInteger)

    private fun terms(x: Exact): List<Term>? {
        if (x.isZero) return listOf(Term(false, row { text("0") }.nodes, BigInteger.ONE))
        if (x.pi) {
            val q = x.terms[1]!!
            if (q.n.abs() > BigInteger.valueOf(999_999) || !(q.isInt || fractionFits(q))) return null
            return null
        }
        val order = x.terms.entries.sortedWith(compareBy({ if (it.key == 1) 0 else 1 }, { -it.key }))
        if (order.all { it.key == 1 }) {
            val q = order[0].value
            if (!q.isInt && !fractionFits(q) || q.isInt && q.n.abs().toString().length > 10) return null
        } else for ((r, q) in order) {
            val n = q.n.abs().toLong2()
            if (r == 1 && order.size > 1 && (q.d > HUNDRED || n >= (if (q.isInt) 100 else 1000)) || r != 1 && (n >= 100 || r >= 1000 || q.d >= HUNDRED)) return null
        }
        return order.map { (r, q) ->
            Term(q.sign < 0, row {
                val n = q.n.abs()
                if (r == 1 || n != BigInteger.ONE) text(n.toString())
                if (r != 1) add(Tmpl(Kind.SQRT, listOf(row { text(r.toString()) })))
            }.nodes, q.d)
        }
    }

    private fun BigInteger.toLong2() = if (bitLength() > 62) Long.MAX_VALUE else toLong()

    private fun MutableList<Node>.sum(t: List<Term>) {
        val d = t[0].den
        if (t.size > 1 && d > BigInteger.ONE && t.all { it.den == d }) {
            add(Tmpl(Kind.FRAC, listOf(row { signed(t.map { Term(it.minus, it.num, BigInteger.ONE) }) }, row { text(d.toString()) })))
        } else signed(t)
    }

    private fun MutableList<Node>.signed(t: List<Term>) = t.forEachIndexed { i, x ->
        if (x.minus) add(Tok(if (i == 0) "-" else "−")) else if (i > 0) add(Tok("+"))
        if (x.den == BigInteger.ONE) addAll(x.num) else add(Tmpl(Kind.FRAC, listOf(Row(x.num.toMutableList()), row { text(x.den.toString()) })))
    }

    /** The exact form of [v], or null when it has none the display can hold. */
    private fun exact(v: Real, mixed: Boolean, roots: Boolean): Row? {
        val x = v.ex ?: return null
        x.rat?.let { q ->
            if (q.isInt) return null
            return if (fractionFits(q)) row { if (q.sign < 0) add(Tok("-")); fraction(q.n.abs(), q.d, mixed) } else null
        }
        if (!roots) return null
        if (x.pi) {
            val q = x.terms[1]!!
            if (v.v.abs() >= BigDecimal(1_000_000) || !(q.isInt || fractionFits(q))) return null
            return row {
                if (q.sign < 0) add(Tok("-"))
                if (q.isInt) { if (q.n.abs() != BigInteger.ONE) text(q.n.abs().toString()) } else fraction(q.n.abs(), q.d, mixed)
                add(Tok("π"))
            }
        }
        return terms(x)?.let { row { sum(it) } }
    }

    // --- everything --------------------------------------------------------------------------------------------

    /** Whether EXE shows exact forms; [fractions] is false when linear input had no fraction in it. */
    private fun real(v: Real, how: Shown, fractions: Boolean): Row {
        val auto = how == Shown.AUTO && s.view.exact && !s.engineering && fractions
        val e = when {
            how == Shown.IMPROPER -> exact(v, false, false)
            how == Shown.MIXED -> exact(v, true, false)
            how == Shown.STANDARD || auto -> exact(v, s.mixed, math)
            else -> null
        }
        return e ?: decimal(v)
    }

    /** A real value on one line. */
    fun one(v: Real, how: Shown = Shown.AUTO): Row = real(v, how, true)

    /** The lines of a result, usually one. */
    fun lines(v: Val, how: Shown = Shown.AUTO, fractions: Boolean = true): List<Row> = when (v) {
        is Mat -> emptyList()
        is PairV -> {
            val a = row { text(if (v.polar) "r=" else Ch.X + "="); addAll(real(v.a, how, fractions).nodes) }
            val b = row { text(if (v.polar) "θ=" else Ch.Y + "="); addAll(real(v.b, how, fractions).nodes) }
            if (math) listOf(row { addAll(a.nodes); text(comma); addAll(b.nodes) }) else listOf(a, b)
        }
        is NumV -> if (v.n.isReal) listOf(when (how) {
            Shown.PRIME -> prime(v.n.re)
            Shown.SEXA -> sexagesimal(v.n.re)
            else -> real(v.n.re, how, fractions)
        }) else complex(v.n, how, fractions)
    }

    private fun complex(z: Num, how: Shown, fractions: Boolean): List<Row> {
        val polar = if (how == Shown.POLAR) true else if (how == Shown.RECT) false else s.polar
        val h = if (how == Shown.POLAR || how == Shown.RECT) Shown.AUTO else how
        if (polar) {
            val r = real(Fn.abs(z), h, fractions); val t = real(Fn.arg(z.re, z.im, s.angle), h, fractions)
            return if (math) listOf(row { addAll(r.nodes); text("∠"); addAll(t.nodes) }) else listOf(r, row { text("∠"); addAll(t.nodes) })
        }
        if (math && s.view == Io.MATH_MATH && (h == Shown.AUTO || h == Shown.STANDARD) && !s.engineering) {
            val a = z.re.ex?.let(::terms); val b = z.im.ex?.let(::terms)
            if (a != null && b != null && b.size == 1) {
                val i = b.map { t -> Term(t.minus, (if (t.den == BigInteger.ONE && isOne(t.num)) emptyList() else t.num) + Tok(Ch.I), t.den) }
                // A fraction keeps the i outside unless both parts share the denominator.
                if (z.re.isZero || b[0].den != a[0].den) return listOf(row {
                    if (!z.re.isZero) sum(a)
                    val t = b[0]
                    if (t.minus) add(Tok(if (z.re.isZero) "-" else "−")) else if (!z.re.isZero) add(Tok("+"))
                    if (t.den == BigInteger.ONE) addAll(i[0].num) else { signed(listOf(Term(false, t.num, t.den))); add(Tok(Ch.I)) }
                })
                return listOf(row { sum(a + i) })
            }
        }
        val im = row {
            addAll(real(z.im.abs(), h, fractions).nodes.let { if (isOne(it)) emptyList() else it }); add(Tok(Ch.I))
        }
        if (z.re.isZero) return listOf(row { if (z.im.sign < 0) add(Tok("-")); addAll(im.nodes) })
        val re = real(z.re, h, fractions)
        val sign = Tok(if (z.im.sign < 0) "−" else "+")
        return if (math) listOf(row { addAll(re.nodes); add(sign); addAll(im.nodes) }) else listOf(re, row { add(sign); addAll(im.nodes) })
    }

    private fun isOne(n: List<Node>) = n.size == 1 && (n[0] as? Tok)?.id == "1"

    private fun prime(v: Real): Row = row {
        var n = v.int!!.toLong()
        val f = ArrayList<Pair<Long, Int>>()
        var p = 2L
        while (p < 1000 && n > 1) { var k = 0; while (n % p == 0L) { n /= p; k++ }; if (k > 0) f += p to k; p++ }
        var first = true
        fun times() { if (!first) add(Tok("×")); first = false }
        for ((q, k) in f) {
            times(); text(q.toString())
            if (k > 1) { if (math) add(Tmpl(Kind.POW, listOf(row { text(k.toString()) }))) else text("^($k)") }
        }
        if (n > 1 || f.isEmpty()) { times(); text(if (n >= 1_018_081) "($n)" else "$n") }
    }

    fun primeAllowed(v: Real) = v.sign > 0 && v.int != null && v.int!!.toString().length <= 10

    fun sexaAllowed(v: Real) = v.v.abs() < BigDecimal(10_000_000)

    private fun sexagesimal(v: Real): Row = row {
        val sec = v.v.abs().multiply(BigDecimal(3600)).let {
            val whole = v.v.abs().toBigInteger().toString().length
            it.setScale((8 - whole).coerceIn(0, 2), RoundingMode.HALF_UP)
        }
        val d = sec.divideToIntegralValue(BigDecimal(3600)); val r = sec.subtract(d.multiply(BigDecimal(3600)))
        val m = r.divideToIntegralValue(BigDecimal(60)); val t = r.subtract(m.multiply(BigDecimal(60))).stripTrailingZeros()
        if (v.sign < 0) add(Tok("-"))
        text(d.toBigInteger().toString() + "°" + m.toBigInteger() + "'")
        text((if (t.signum() == 0) "0" else t.toPlainString()).replace(".", dot) + "\"")
    }

    /** A value on one line for the variable list: always Norm 1, with fractions and single roots kept. */
    fun inline(z: Num): Row = row {
        fun part(v: Real) {
            val x = v.ex
            val t = x?.takeIf { !it.pi && it.terms.size == 1 }?.terms?.entries?.first()
            if (t != null && t.key == 1 && fractionFits(t.value)) { text((if (t.value.sign < 0) "-" else "") + t.value.n.abs() + "⌟" + t.value.d); return }
            if (t != null && t.key != 1 && t.value.isInt) { text(t.value.n.toString().let { if (it == "1") "" else if (it == "-1") "-" else it } + "√(${t.key})"); return }
            addAll(cell(v.v, 10, true).nodes)
        }
        if (z.isReal) part(z.re) else { if (!z.re.isZero) part(z.re); if (z.im.sign >= 0 && !z.re.isZero) text("+"); part(z.im); add(Tok(Ch.I)) }
    }

    /** The FORMAT menu for a result. */
    fun choices(v: Val, app: Boolean): List<Shown> {
        if (v is PairV) return listOf(Shown.STANDARD, Shown.DECIMAL)
        val z = (v as? NumV)?.n ?: return emptyList()
        if (!z.isReal) return listOf(Shown.STANDARD, Shown.DECIMAL, Shown.RECT, Shown.POLAR)
        val x = z.re
        return buildList {
            add(Shown.STANDARD); add(Shown.DECIMAL)
            if (app && primeAllowed(x)) add(Shown.PRIME)
            val q = x.rat
            if (q != null && fractionFits(q)) { add(Shown.IMPROPER); if (q.n.abs() > q.d) add(Shown.MIXED) }
            add(Shown.ENG)
            if (sexaAllowed(x)) add(Shown.SEXA)
        }
    }

    /** Rnd(: the value as the current Number Format shows it. */
    fun round(v: Real): Real = when (s.digits) {
        Digits.FIX -> Real.exact(v.v.setScale(s.count, RoundingMode.HALF_UP))
        Digits.SCI -> Real.exact(v.v.round(MathContext(s.count, RoundingMode.HALF_UP)))
        Digits.NORM -> if (v.rat?.isInt == true) v else Real.exact(v.v.round(MathContext(10, RoundingMode.HALF_UP)))
    }

    private companion object { val HUNDRED: BigInteger = BigInteger.valueOf(100) }
}
