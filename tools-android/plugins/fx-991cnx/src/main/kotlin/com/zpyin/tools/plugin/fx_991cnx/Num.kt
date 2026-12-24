package com.zpyin.tools.plugin.fx_991cnx

import java.math.BigDecimal
import java.math.BigInteger

/** A reduced fraction with a positive denominator. */
class Rat private constructor(val n: BigInteger, val d: BigInteger) {
    operator fun plus(o: Rat) = of(n * o.d + o.n * d, d * o.d)
    operator fun minus(o: Rat) = of(n * o.d - o.n * d, d * o.d)
    operator fun times(o: Rat) = of(n * o.n, d * o.d)
    operator fun div(o: Rat) = of(n * o.d, d * o.n)
    operator fun unaryMinus() = Rat(-n, d)
    val sign get() = n.signum()
    val isInt get() = d == BigInteger.ONE
    fun toDec(): BigDecimal = if (isInt) BigDecimal(n) else BigDecimal(n).divide(BigDecimal(d), Dec.MC)
    val small get() = n.bitLength() < 77 && d.bitLength() < 77
    override fun equals(other: Any?) = other is Rat && n == other.n && d == other.d
    override fun hashCode() = n.hashCode() * 31 + d.hashCode()
    override fun toString() = if (isInt) "$n" else "$n/$d"

    companion object {
        fun of(n: BigInteger, d: BigInteger = BigInteger.ONE): Rat {
            if (d.signum() == 0) throw CalcError(Err.MATH)
            val g = n.gcd(d).let { if (d.signum() < 0) -it else it }
            return if (g == BigInteger.ONE) Rat(n, d) else Rat(n / g, d / g)
        }
        fun of(n: Long, d: Long = 1) = of(BigInteger.valueOf(n), BigInteger.valueOf(d))
        fun of(v: BigDecimal): Rat = if (v.scale() <= 0) of(v.toBigInteger()) else of(v.unscaledValue(), BigInteger.TEN.pow(v.scale()))
        val ZERO = of(0)
        val ONE = of(1)
    }
}

/** An exact value: a sum of at most two terms q·√r with square-free r, or a rational multiple of π. */
class Exact private constructor(val terms: Map<Int, Rat>, val pi: Boolean) {
    val isZero get() = terms.isEmpty()
    /** The value as a fraction, or null when it has a root or π. */
    val rat: Rat? get() = when {
        isZero -> Rat.ZERO
        !pi && terms.size == 1 -> terms[1]
        else -> null
    }

    operator fun unaryMinus() = Exact(terms.mapValues { -it.value }, pi)

    fun plus(o: Exact): Exact? {
        if (isZero) return o
        if (o.isZero) return this
        if (pi != o.pi) return null
        val m = LinkedHashMap(terms)
        for ((r, q) in o.terms) m[r] = (m[r] ?: Rat.ZERO) + q
        return make(m, pi)
    }

    fun times(o: Exact): Exact? {
        if (isZero || o.isZero) return ZERO
        if (pi || o.pi) {
            if (pi && o.pi) return null
            val a = terms[1]!!; val b = o.terms[1] ?: return null
            if (terms.size > 1 || o.terms.size > 1) return null
            return make(mapOf(1 to a * b), true)
        }
        val m = LinkedHashMap<Int, Rat>()
        for ((r, q) in terms) for ((s, p) in o.terms) {
            val g = gcd(r, s)
            val rad = (r / g).toLong() * (s / g)
            if (rad > MAX_RADICAND) return null
            m[rad.toInt()] = (m[rad.toInt()] ?: Rat.ZERO) + q * p * Rat.of(g.toLong())
        }
        return make(m, false)
    }

    fun inverse(): Exact? {
        if (isZero) throw CalcError(Err.MATH)
        if (pi) return null
        val e = terms.entries.toList()
        if (e.size == 1) { val (r, q) = e[0]; return make(mapOf(r to Rat.ONE / (q * Rat.of(r.toLong()))), false) }
        // (a√p + b√q)⁻¹ = (a√p − b√q) / (a²p − b²q)
        val (p, a) = e[0]; val (q, b) = e[1]
        val den = a * a * Rat.of(p.toLong()) - b * b * Rat.of(q.toLong())
        return make(mapOf(p to a / den, q to -b / den), false)
    }

    fun div(o: Exact): Exact? {
        if (pi && o.pi) return make(mapOf(1 to terms[1]!! / o.terms[1]!!), false)
        if (o.pi && isZero) return ZERO
        return o.inverse()?.let(::times)
    }

    fun toDec(): BigDecimal {
        var s = Dec.ZERO
        for ((r, q) in terms) {
            val t = if (r == 1) q.toDec() else Dec.mul(q.toDec(), Dec.sqrt(BigDecimal(r)))
            s = Dec.add(s, t)
        }
        return if (pi) Dec.mul(s, Dec.PI) else s
    }

    override fun equals(other: Any?) = other is Exact && pi == other.pi && terms == other.terms
    override fun hashCode() = terms.hashCode()

    companion object {
        const val MAX_RADICAND = 1_000_000L
        val ZERO = Exact(emptyMap(), false)
        val ONE = of(Rat.ONE)
        val PI = Exact(mapOf(1 to Rat.ONE), true)
        fun of(q: Rat) = if (q.sign == 0) ZERO else Exact(mapOf(1 to q), false)
        fun of(q: Rat, r: Int, q2: Rat = Rat.ZERO, r2: Int = 1) = make(linkedMapOf(r to q).also { if (q2.sign != 0) it[r2] = q2 }, false)!!
        fun pi(q: Rat) = if (q.sign == 0) ZERO else Exact(mapOf(1 to q), true)

        private fun make(m: Map<Int, Rat>, pi: Boolean): Exact? {
            val t = m.filterValues { it.sign != 0 }
            if (t.size > 2 || t.values.any { !it.small }) return null
            return if (t.isEmpty()) ZERO else Exact(t, pi)
        }

        private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

        /** √q in simplest form, or null when the radicand is out of reach. */
        fun sqrt(q: Rat): Exact? {
            if (q.sign == 0) return ZERO
            val m = q.n * q.d
            if (m.bitLength() > 62) {
                val a = q.n.sqrt(); val b = q.d.sqrt()
                return if (a * a == q.n && b * b == q.d) of(Rat.of(a, b)) else null
            }
            var rest = m.toLong(); var out = 1L; var rad = 1L
            var p = 2L
            while (p * p * p <= rest && p < 2_000_000) {
                while (rest % (p * p) == 0L) { out *= p; rest /= p * p }
                if (rest % p == 0L) { rad *= p; rest /= p }
                p += if (p == 2L) 1 else 2
            }
            val s = kotlin.math.sqrt(rest.toDouble()).toLong()
            val root = (s - 1..s + 1).firstOrNull { it > 0 && it * it == rest }
            if (root != null) out *= root else { if (rest > MAX_RADICAND) return null; rad *= rest }
            if (rad > MAX_RADICAND) return null
            return make(mapOf(rad.toInt() to Rat.of(BigInteger.valueOf(out), q.d)), false)
        }
    }
}

/** A real number: 23 decimal digits and, while it is known, the exact form. */
class Real private constructor(val v: BigDecimal, val ex: Exact?) {
    val isZero get() = v.signum() == 0
    val sign get() = v.signum()
    val rat: Rat? get() = ex?.rat
    /** The integer value, or null. */
    /** The same as a decimal fraction, which results never show as a fraction. */
    fun plain() = if (int != null) this else approx(v)
    val int: BigInteger? get() = if (v.signum() == 0) BigInteger.ZERO else v.stripTrailingZeros().let { if (it.scale() <= 0) it.toBigInteger() else null }
    fun toDouble() = v.toDouble()

    operator fun plus(o: Real) = both(o, { a, b -> a.plus(b) }) { Dec.add(v, o.v) }
    operator fun minus(o: Real) = both(o, { a, b -> a.plus(-b) }) { Dec.sub(v, o.v) }
    operator fun times(o: Real) = both(o, { a, b -> a.times(b) }) { Dec.mul(v, o.v) }
    operator fun div(o: Real): Real { if (o.isZero) throw CalcError(Err.MATH); return both(o, { a, b -> a.div(b) }) { Dec.div(v, o.v) } }
    operator fun unaryMinus() = Real(v.negate(), ex?.let { -it })
    fun abs() = if (sign < 0) -this else this
    operator fun compareTo(o: Real) = v.compareTo(o.v)

    private inline fun both(o: Real, f: (Exact, Exact) -> Exact?, g: () -> BigDecimal): Real {
        val e = if (ex != null && o.ex != null) f(ex, o.ex) else null
        return if (e != null) of(e) else Real(g(), null)
    }

    override fun toString() = v.toString()

    companion object {
        fun of(e: Exact): Real = Real(Dec.fit(e.toDec()), e)
        fun of(q: Rat) = if (q.small) of(Exact.of(q)) else Real(Dec.fit(q.toDec()), null)
        fun of(n: Long, d: Long = 1) = of(Rat.of(n, d))
        /** A value typed in or computed exactly in decimal. */
        fun exact(v: BigDecimal): Real { val f = Dec.fit(v); return if (kotlin.math.abs(f.scale()) > 60) Real(f, null) else of(Rat.of(f)) }
        fun approx(v: BigDecimal) = Real(Dec.fit(v), null)
        fun approx(v: Double): Real { if (!v.isFinite()) throw CalcError(Err.MATH); return approx(BigDecimal(v)) }
        val ZERO = of(0)
        val ONE = of(1)
        val PI = of(Exact.PI)
        val E = approx(Dec.E)

        /**
         * Gives a numerically found value its exact form when it agrees with a short fraction to
         * within the accuracy of the method, the way the calculator shows an integral as a fraction.
         */
        fun snap(x: Real, tol: Double = 1e-13): Real {
            if (x.ex != null) return x
            val t = x.v.abs().toDouble()
            if (t < tol) return ZERO
            if (t > 1e9) return x
            var h0 = BigInteger.ZERO; var h1 = BigInteger.ONE; var k0 = BigInteger.ONE; var k1 = BigInteger.ZERO
            var y = x.v.abs()
            repeat(12) {
                val a = y.toBigInteger()
                val h2 = a * h1 + h0; val k2 = a * k1 + k0
                h0 = h1; h1 = h2; k0 = k1; k1 = k2
                if (h1.toString().length + k1.toString().length > 8) return x
                val q = BigDecimal(h1).divide(BigDecimal(k1), Dec.MC)
                if (q.subtract(x.v.abs()).abs().toDouble() <= tol * t) return of(Rat.of(if (x.sign < 0) -h1 else h1, k1))
                val f = y.subtract(BigDecimal(a))
                if (f.signum() == 0) return x
                y = BigDecimal.ONE.divide(f, Dec.MC)
            }
            return x
        }
    }
}

/** A complex number; ordinary results have a zero imaginary part. */
class Num(val re: Real, val im: Real = Real.ZERO) {
    val isReal get() = im.isZero
    val isZero get() = re.isZero && im.isZero
    operator fun plus(o: Num) = Num(re + o.re, im + o.im)
    operator fun minus(o: Num) = Num(re - o.re, im - o.im)
    operator fun times(o: Num) = if (isReal && o.isReal) Num(re * o.re) else Num(re * o.re - im * o.im, re * o.im + im * o.re)
    operator fun div(o: Num): Num {
        if (o.isReal) return Num(re / o.re, if (isReal) Real.ZERO else im / o.re)
        val d = o.re * o.re + o.im * o.im
        return Num((re * o.re + im * o.im) / d, (im * o.re - re * o.im) / d)
    }
    operator fun unaryMinus() = Num(-re, -im)

    companion object {
        val ZERO = Num(Real.ZERO)
        val ONE = Num(Real.ONE)
        val I = Num(Real.ZERO, Real.ONE)
        fun of(n: Long, d: Long = 1) = Num(Real.of(n, d))
    }
}
