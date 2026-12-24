package com.zpyin.tools.plugin.axiom.engine

import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.atanh
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.cosh
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.IEEErem
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.math.tanh

/** [perPi]: the rational number of units in π (unused for radians, where it is π itself). */
enum class Angle(val label: String, val perPi: Rational) {
    DEG("DEG", Rational.of(180)), RAD("RAD", Rational.ONE), GRA("GRA", Rational.of(200));

    fun toRad(d: Double) = if (this == RAD) d else d * PI / perPi.toDouble()
    fun fromRad(r: Double) = if (this == RAD) r else r * perPi.toDouble() / PI
}

/** Calculator state the evaluator reads and writes: angle unit, complex results, variables. */
class Env {
    var angle = Angle.DEG
    var complex = false
    val vars = HashMap<String, Num>()
    var random = java.util.Random()
    var cancelled: () -> Boolean = { false }

    operator fun get(name: String): Num = vars[name] ?: ZERO

    /** Isolated copy for background evaluation so UI mutations never race with worker threads. */
    fun snapshot(complexOverride: Boolean = complex, cancelled: () -> Boolean = { false }): Env = Env().also {
        it.angle = angle
        it.complex = complexOverride
        it.vars.putAll(vars)
        it.cancelled = cancelled
    }
}

/** Evaluates [Ast]s. Calculus templates bind the variable x while they evaluate their body. */
class Evaluator(private val env: Env) {
    private val ops = Ops()

    fun eval(ast: Ast): Num {
        ops.complex = env.complex
        if (ast is Eq) throw SyntaxError(ast.pos)
        return tidy(ev(ast, null)).also { if (!displayable(it)) throw MathError() }
    }

    /** e^(iπ) is −1: a part that is only rounding noise next to the other one is dropped. */
    private fun tidy(n: Num): Num {
        if (n !is Cplx) return n
        val eps = 1e-15 * hypot(n.re, n.im)
        return if (abs(n.im) <= eps) Real(n.re) else if (abs(n.re) <= eps) Cplx(0.0, n.im) else n
    }

    /** Overflow (10^400, 200!) must end as Math ERROR, not as an infinite value the display cannot show. */
    private fun displayable(n: Num): Boolean = when (n) {
        is Pair2 -> displayable(n.a) && displayable(n.b)
        is Cplx -> n.re.isFinite() && n.im.isFinite()
        else -> n.toDouble().isFinite()
    }

    /** [ast] with x = [x] (for SOLVE and calculus). */
    fun evalAt(ast: Ast, x: Num): Num {
        ops.complex = env.complex
        return ev(ast, x)
    }

    fun evalDouble(ast: Ast, x: Double): Double = evalAt(ast, Real(x)).toDouble()

    private fun ev(a: Ast, x: Num?): Num = when (a) {
        is Lit -> a.v
        is Ref -> when (a.name) {
            "π" -> PiQ(Rational.ONE)
            "e" -> Real(Math.E)
            "i" -> Cplx(0.0, 1.0)
            "x" -> x ?: env["x"]
            else -> if (a.name.startsWith("Mat") || a.name.startsWith("Vct")) throw MathError("Use Matrix / Vector mode") else env[a.name]
        }
        is Un -> when (a.op) {
            "-" -> ops.neg(ev(a.x, x))
            else -> throw MathError() // not / neg: Base-N only
        }
        is Post -> {
            val v = ev(a.x, x)
            when (a.op) {
                "!" -> factorial(v)
                "%" -> ops.div(v, Q(100))
                "²" -> ops.pow(v, Q(2))
                "³" -> ops.pow(v, Q(3))
                else -> ops.div(ONE, v) // ⁻¹
            }
        }
        is Bin -> {
            val l = ev(a.a, x)
            val r = ev(a.b, x)
            when (a.op) {
                "+" -> ops.add(l, r)
                "-" -> ops.sub(l, r)
                "×" -> ops.mul(l, r)
                "÷" -> ops.div(l, r)
                "^" -> ops.pow(l, r)
                "nPr" -> perm(l, r)
                "nCr" -> comb(l, r)
                "∠" -> polar(l, r)
                else -> throw MathError()
            }
        }
        is Call -> call(a, x)
        is Eq -> throw SyntaxError(a.pos)
    }

    private fun call(c: Call, x: Num?): Num {
        val name = c.name
        when (name) {
            "deriv" -> return derivative(c.args[0], ev(c.args[1], x).toDouble())
            "integ" -> return integral(c.args[0], ev(c.args[1], x).toDouble(), ev(c.args[2], x).toDouble())
            "sum", "prod" -> return series(c.args[0], ev(c.args[1], x), ev(c.args[2], x), name == "prod")
            "Rand" -> return Q(Rational.of(env.random.nextInt(1000).toLong(), 1000))
        }
        val args = c.args.map { ev(it, x) }
        val v = args.firstOrNull()
        return when (name) {
            "sin", "cos", "tan" -> trig(name, v!!)
            "sec" -> ops.div(ONE, trig("cos", v!!))
            "csc" -> ops.div(ONE, trig("sin", v!!))
            "cot" -> {
                val s = trig("sin", v!!)
                if (s == ZERO) throw MathError()
                ops.div(trig("cos", v), s)
            }
            "asin", "acos", "atan" -> invTrig(name, v!!)
            "sinh" -> if (v is Cplx) ops.csinh(v) else real(sinh(v!!.toDouble()))
            "cosh" -> if (v is Cplx) ops.ccosh(v) else real(cosh(v!!.toDouble()))
            "tanh" -> if (v is Cplx) ops.div(ops.csinh(v), ops.ccosh(v)) else real(tanh(v!!.toDouble()))
            "asinh" -> real(asinh(v!!.toDouble()))
            "acosh" -> minusOne(v!!).let { t -> if (t < 0) throw MathError() else real(ln1p(t + sqrt(t * (t + 2)))) }
            "atanh" -> v!!.toDouble().let { if (abs(it) >= 1) throw MathError() else real(atanh(it)) }
            "log" -> log10(v!!)
            "log2" -> logb(Q(2), v!!)
            "ln" -> ln(v!!)
            "logb" -> logb(args[0], args[1])
            "dms" -> {
                val sign = if (args[0].toDouble() < 0.0) Q(-1) else ONE
                val rest = ops.add(ops.div(args[1], Q(60)), ops.div(args.getOrNull(2) ?: ZERO, Q(3600)))
                ops.mul(sign, ops.add(abs(args[0]), rest))
            }
            "exp" -> if (v is Q && v.v.isZero) ONE else if (v is Cplx) ops.cexp(v) else real(Math.exp(v!!.toDouble()))
            "tenpow" -> ops.pow(Q(10), v!!)
            "sqrt" -> ops.sqrt(v!!)
            "cbrt" -> ops.pow(v!!, Q(Rational.of(1, 3)))
            "root" -> {
                val n = args[0]
                if (n is Q && n.v.isZero) throw MathError()
                ops.pow(args[1], ops.div(ONE, n))
            }
            "abs" -> abs(v!!)
            "floor" -> rounding(v!!) { it.floor() }
            "ceil" -> rounding(v!!) { -(-it).floor() }
            "round" -> round(v!!, args.getOrNull(1))
            "gcd" -> exact(Rational.of(int(args[0]).gcd(int(args[1]))))
            "lcm" -> {
                val p = int(args[0])
                val q = int(args[1])
                if (p.signum() == 0 || q.signum() == 0) ZERO else exact(Rational.of((p * q).abs() / p.gcd(q)))
            }
            "mod" -> mod(args[0], args[1])
            "fact" -> factorial(v!!)
            "RanInt" -> {
                val lo = int(args[0])
                val hi = int(args[1])
                val span = hi - lo
                if (hi < lo || span >= BigInteger.valueOf(Int.MAX_VALUE.toLong())) throw MathError()
                exact(Rational.of(lo + BigInteger.valueOf(env.random.nextInt(span.toInt() + 1).toLong())))
            }
            "Pol" -> {
                val r = ops.sqrt(ops.add(ops.mul(args[0], args[0]), ops.mul(args[1], args[1])))
                val th = fromRad(atan2(args[1].toDouble(), args[0].toDouble()))
                env.vars["x"] = r
                env.vars["y"] = th
                Pair2(r, th, "r", "θ")
            }
            "Rec" -> {
                val px = ops.mul(args[0], trig("cos", args[1]))
                val py = ops.mul(args[0], trig("sin", args[1]))
                env.vars["x"] = px
                env.vars["y"] = py
                Pair2(px, py, "x", "y")
            }
            "frac" -> ops.div(args[0], args[1])
            "arg" -> v!!.toComplex().let { fromRad(atan2(it.im, it.re)) }
            "conj" -> v!!.let { if (it is Cplx) Cplx(it.re, -it.im) else it }
            "Re" -> v!!.let { if (it is Cplx) real(it.re) else it }
            "Im" -> v!!.let { if (it is Cplx) real(it.im) else ZERO }
            in LinearEvaluator.LINEAR_FUNCTIONS -> throw MathError("Use Matrix / Vector mode")
            else -> throw SyntaxError(c.pos)
        }
    }

    // ---------------------------------------------------------------- trigonometry

    private fun toRad(d: Double) = env.angle.toRad(d)
    private fun fromRad(r: Double): Num = real(env.angle.fromRad(r))

    /** The angle as a rational multiple of π, when it is one. */
    private fun piFraction(v: Num): Rational? = when (env.angle) {
        Angle.RAD -> when (v) {
            is PiQ -> v.c
            is Q -> if (v.v.isZero) Rational.ZERO else null
            else -> null
        }
        else -> (v as? Q)?.v?.div(env.angle.perPi)
    }

    private fun angleOf(piMultiple: Rational): Num = when (env.angle) {
        Angle.RAD -> piq(piMultiple)
        else -> exact(piMultiple * env.angle.perPi)
    }

    private fun trig(name: String, v: Num): Num {
        val t = piFraction(v)
        if (t != null) {
            val k = t * Rational.of(12)
            if (k.isInteger) {
                val n = k.num.mod(BigInteger.valueOf(24)).toInt()
                val s = sinTable(n)
                val c = sinTable((n + 6) % 24)
                if (s != null && c != null) return when (name) {
                    "sin" -> s
                    "cos" -> c
                    else -> if (c == ZERO) throw MathError() else ops.div(s, c)
                }
            }
        }
        if (v is Cplx) {
            val z = Cplx(toRad(v.re), toRad(v.im))
            return when (name) {
                "sin" -> ops.csin(z)
                "cos" -> ops.ccos(z)
                else -> ops.div(ops.csin(z), ops.ccos(z))
            }
        }
        val (s, c) = sinCos(v)
        return when (name) {
            "sin" -> real(s)
            "cos" -> real(c)
            // In radians a decimal π/2 is never exact, so its cosine is only noise.
            else -> if (c == 0.0 || env.angle == Angle.RAD && abs(c) < 1e-15) throw MathError() else real(s / c)
        }
    }

    /** sin and cos, with whole quarter turns taken off before anything is rounded: sin 123456789.5° keeps every digit. */
    private fun sinCos(v: Num): Pair<Double, Double> {
        val turn = piFraction(v)
        val r: Double
        val k: Int
        when {
            turn != null -> {
                val quarters = turn * Rational.of(2)
                val n = (quarters + Rational.of(1, 2)).floor()
                r = (quarters - Rational.of(n)).toDouble() * (PI / 2)
                k = n.mod(BigInteger.valueOf(4)).toInt()
            }
            env.angle != Angle.RAD -> {
                val quarter = env.angle.perPi.toDouble() / 2
                val d = v.toDouble().IEEErem(4 * quarter)
                val rest = d.IEEErem(quarter)
                r = rest / quarter * (PI / 2)
                k = Math.rint((d - rest) / quarter).toInt()
            }
            v is Q && abs(v.toDouble()) in 10.0..1e30 -> {
                val mc = MathContext(90)
                val half = BIG_PI.divide(java.math.BigDecimal(2), mc)
                val x = v.v.toBigDecimal(mc)
                val n = x.divide(half, mc).setScale(0, RoundingMode.HALF_EVEN)
                r = x.subtract(n.multiply(half)).toDouble()
                k = n.toBigInteger().mod(BigInteger.valueOf(4)).toInt()
            }
            else -> {
                r = v.toDouble()
                k = 0
            }
        }
        val s = sin(r)
        val c = cos(r)
        return when (k and 3) {
            0 -> s to c
            1 -> c to -s
            2 -> -s to -c
            else -> -c to s
        }
    }

    private fun invTrig(name: String, v: Num): Num {
        val k = when (name) {
            "asin" -> SIN_VALUES.indexOfFirst { it == v }.takeIf { it >= 0 }?.let { SIN_K[it] }
                ?: SIN_VALUES.indexOfFirst { ops.neg(it) == v && it != ZERO }.takeIf { it >= 0 }?.let { -SIN_K[it] }
            "acos" -> SIN_VALUES.indexOfFirst { it == v }.takeIf { it >= 0 }?.let { 6 - SIN_K[it] }
                ?: SIN_VALUES.indexOfFirst { ops.neg(it) == v && it != ZERO }.takeIf { it >= 0 }?.let { 6 + SIN_K[it] }
            else -> TAN_VALUES.indexOfFirst { it == v }.takeIf { it >= 0 }?.let { TAN_K[it] }
                ?: TAN_VALUES.indexOfFirst { ops.neg(it) == v && it != ZERO }.takeIf { it >= 0 }?.let { -TAN_K[it] }
        }
        if (k != null) return angleOf(Rational.of(k.toLong(), 12))
        val d = v.toDouble()
        return when (name) {
            "asin" -> if (abs(d) > 1) throw MathError() else fromRad(asin(d))
            "acos" -> if (abs(d) > 1) throw MathError() else fromRad(2 * atan2(sqrt(-minusOne(v)), sqrt(1 + d)))
            else -> fromRad(atan(d))
        }
    }

    // ---------------------------------------------------------------- logs and misc

    /** v − 1, exact for fractions, so values close to 1 keep their digits. */
    private fun minusOne(v: Num): Double = if (v is Q) (v.v - Rational.ONE).toDouble() else v.toDouble() - 1

    private fun lnOf(v: Num): Double = if (v is Q && abs(v.toDouble() - 1) < 0.5) ln1p(minusOne(v)) else ln(v.toDouble())

    private fun log10(v: Num): Num {
        if (v is Q && v.v.signum > 0) {
            val p = powerOf(v.v, BigInteger.TEN)
            if (p != null) return Q(p.toLong())
        }
        if (v is Cplx || (env.complex && v.toDouble() < 0)) {
            val l = ops.cln(v.toComplex())
            return ops.div(l, Real(ln(10.0)))
        }
        val d = v.toDouble()
        if (d <= 0) throw MathError()
        return real(if (abs(d - 1) < 0.1) lnOf(v) / ln(10.0) else log10(d))
    }

    private fun ln(v: Num): Num {
        if (v == ONE) return ZERO
        if (v is Real && v.v == Math.E) return ONE
        if (v is Cplx || (env.complex && v.toDouble() < 0)) return ops.cln(v.toComplex())
        val d = v.toDouble()
        if (d <= 0) throw MathError()
        return real(lnOf(v))
    }

    private fun logb(b: Num, a: Num): Num {
        if (b is Q && a is Q && b.v.signum > 0 && a.v.signum > 0 && b.v != Rational.ONE) {
            val ratio = ln(a.v.toDouble()) / ln(b.v.toDouble())
            if (ratio.isFinite() && abs(ratio) <= 4000.0) {
                val guess = ratio.roundToLong()
                if (b.v.bits.toLong() * abs(guess) <= 20_000 && b.v.pow(guess.toInt()) == a.v) return Q(guess)
            }
        }
        if (a is Cplx || b is Cplx || env.complex && (a.toDouble() < 0 || b.toDouble() < 0)) {
            return ops.div(ops.cln(a.toComplex()), ops.cln(b.toComplex()))
        }
        val bd = b.toDouble()
        val ad = a.toDouble()
        if (bd <= 0 || bd == 1.0 || ad <= 0) throw MathError()
        return real(lnOf(a) / lnOf(b))
    }

    /** k with [q] = [base]^k (k may be negative), or null. */
    private fun powerOf(q: Rational, base: BigInteger): Int? {
        fun exp(n: BigInteger): Int? {
            var m = n
            var k = 0
            while (m > BigInteger.ONE) {
                val (d, r) = m.divideAndRemainder(base)
                if (r.signum() != 0) return null
                m = d
                k++
            }
            return k
        }
        return when {
            q.den == BigInteger.ONE -> exp(q.num)
            q.num == BigInteger.ONE -> exp(q.den)?.let { -it }
            else -> null
        }
    }

    private fun abs(v: Num): Num = when (v) {
        is Q -> Q(v.v.abs())
        is PiQ -> PiQ(v.c.abs())
        is Surd -> if (v.toDouble() < 0) ops.neg(v) else v
        is Real -> Real(abs(v.v))
        is Cplx -> real(hypot(v.re, v.im))
        is Pair2 -> throw MathError()
    }

    private fun rounding(v: Num, f: (Rational) -> BigInteger): Num {
        if (v is Q) return exact(Rational.of(f(v.v)))
        val d = v.toDouble()
        if (abs(d) > 1e15) return real(d)
        return exact(Rational.of(f(Rational.fromDouble(whole(d) ?: d))))
    }

    /** The integer [d] stands for when only rounding noise separates them: ln(e³) is 2.9999999999999996. */
    private fun whole(d: Double): Double? = Math.rint(d).takeIf { abs(d - it) <= 1e-14 * max(1.0, abs(d)) }

    private fun round(v: Num, digits: Num?): Num {
        val n = digits?.let {
            val d = int(it)
            when {
                d < BigInteger.valueOf(-300) -> -300
                d > BigInteger.valueOf(15) -> 15
                else -> d.toInt()
            }
        } ?: 0
        val q = if (v is Q) v.v else Rational.fromDouble(v.toDouble())
        val bd = q.toBigDecimal(MathContext(60)).setScale(n, RoundingMode.HALF_UP)
        return exact(Rational.parse(bd.toPlainString()))
    }

    private fun mod(a: Num, b: Num): Num {
        if (a is Q && b is Q) {
            if (b.v.isZero) throw MathError()
            return exact(a.v - b.v * Rational.of((a.v / b.v).floor()))
        }
        val x = a.toDouble()
        val y = b.toDouble()
        if (y == 0.0) throw MathError()
        return real(x - y * floor(x / y))
    }

    private fun int(v: Num): BigInteger {
        if (v is Q && v.v.isInteger) return v.v.num
        val d = whole(v.toDouble()) ?: throw MathError()
        if (abs(d) > 1e15) throw MathError()
        return BigInteger.valueOf(d.toLong())
    }

    private fun factorial(v: Num): Num {
        val n = int(v)
        if (n.signum() < 0 || n > BigInteger.valueOf(3000)) throw MathError()
        var f = BigInteger.ONE
        for (k in 2..n.toInt()) f *= BigInteger.valueOf(k.toLong())
        return exact(Rational.of(f))
    }

    private fun perm(nv: Num, rv: Num): Num {
        val n = int(nv)
        val r = int(rv)
        if (r.signum() < 0 || n < r || r > BigInteger.valueOf(100_000)) throw MathError()
        var p = BigInteger.ONE
        for (k in 0 until r.toInt()) {
            p *= n - BigInteger.valueOf(k.toLong())
            if (p.bitLength() > MAX_COUNT_BITS) throw MathError()
        }
        return exact(Rational.of(p))
    }

    private fun comb(nv: Num, rv: Num): Num {
        val n = int(nv)
        var r = int(rv)
        if (r.signum() < 0 || n < r) throw MathError()
        if (r > n - r) r = n - r
        if (r > BigInteger.valueOf(100_000)) throw MathError()
        var c = BigInteger.ONE
        for (k in 0 until r.toInt()) {
            c = c * (n - BigInteger.valueOf(k.toLong())) / BigInteger.valueOf(k + 1L)
            if (c.bitLength() > MAX_COUNT_BITS) throw MathError()
        }
        return exact(Rational.of(c))
    }

    private fun polar(r: Num, th: Num): Num {
        val c = trig("cos", th)
        val s = trig("sin", th)
        val re = ops.mul(r, c)
        val im = ops.mul(r, s)
        val imD = im.toDouble()
        return if (imD == 0.0) re else cplx(re.toDouble(), imD)
    }

    // ---------------------------------------------------------------- calculus

    /** d/dx at [at]: by the differentiation rules, exact to rounding; Ridders' differences where those do not apply. */
    private fun derivative(body: Ast, at: Double): Num {
        if (!ev(body, Real(at)).toDouble().isFinite()) throw MathError()
        val d = try {
            slope(body, at)[1]
        } catch (e: VerticalError) {
            throw e
        } catch (_: NotSmooth) {
            Double.NaN
        } catch (_: MathError) {
            Double.NaN // a complex step on the way, for example
        }
        return real(if (d.isFinite()) d else ridders({ t -> ev(body, Real(t)).toDouble() }, at))
    }

    /** A vertical tangent: there is no derivative. */
    private class VerticalError : MathError()
    private class NotSmooth : RuntimeException()

    private fun dependsOnX(a: Ast): Boolean = when (a) {
        is Ref -> a.name == "x"
        is Lit -> false
        is Un -> dependsOnX(a.x)
        is Post -> dependsOnX(a.x)
        is Bin -> dependsOnX(a.a) || dependsOnX(a.b)
        is Eq -> dependsOnX(a.l) || dependsOnX(a.r)
        // The body of ∫, Σ, Π and d/dx has an x of its own.
        is Call -> (if (a.name in CALCULUS) a.args.drop(1) else a.args).any(::dependsOnX)
    }

    /** The value of [a] at [x] and its derivative there (forward-mode differentiation). */
    private fun slope(a: Ast, x: Double): DoubleArray {
        if (!dependsOnX(a)) return doubleArrayOf(ev(a, Real(x)).toDouble(), 0.0)
        val r = when (a) {
            is Ref -> doubleArrayOf(x, 1.0)
            is Un -> if (a.op == "-") slope(a.x, x).let { doubleArrayOf(-it[0], -it[1]) } else throw NotSmooth()
            is Post -> {
                val (v, d) = slope(a.x, x)
                when (a.op) {
                    "²" -> doubleArrayOf(v * v, 2 * v * d)
                    "³" -> doubleArrayOf(v * v * v, 3 * v * v * d)
                    "%" -> doubleArrayOf(v / 100, d / 100)
                    "⁻¹" -> doubleArrayOf(1 / v, -d / v / v)
                    else -> throw NotSmooth()
                }
            }
            is Bin -> {
                val l = slope(a.a, x)
                val r = slope(a.b, x)
                when (a.op) {
                    "+" -> doubleArrayOf(l[0] + r[0], l[1] + r[1])
                    "-" -> doubleArrayOf(l[0] - r[0], l[1] - r[1])
                    "×" -> doubleArrayOf(l[0] * r[0], l[1] * r[0] + l[0] * r[1])
                    "÷" -> quotient(l, r)
                    "^" -> powerSlope(l, r, ev(a, Real(x)).toDouble())
                    else -> throw NotSmooth()
                }
            }
            is Call -> callSlope(a, x)
            is Lit, is Eq -> throw NotSmooth()
        }
        if (r[1].isNaN()) throw NotSmooth()
        if (r[1].isInfinite()) throw VerticalError()
        return r
    }

    private fun quotient(l: DoubleArray, r: DoubleArray) = doubleArrayOf(l[0] / r[0], (l[1] - l[0] / r[0] * r[1]) / r[0])

    /** u^p with value [v]. */
    private fun powerSlope(u: DoubleArray, p: DoubleArray, v: Double): DoubleArray = doubleArrayOf(v, when {
        p[1] == 0.0 && u[0] != 0.0 -> p[0] * v / u[0] * u[1]
        p[1] == 0.0 -> if (p[0] == 1.0) u[1] else if (p[0] > 1 || p[0] == 0.0) 0.0 else if (u[1] == 0.0) throw NotSmooth() else throw VerticalError()
        u[0] > 0 -> v * (p[1] * ln(u[0]) + p[0] * u[1] / u[0])
        else -> throw NotSmooth()
    })

    private fun callSlope(c: Call, x: Double): DoubleArray {
        val here = { ev(c, Real(x)).toDouble() }
        when (c.name) {
            "frac" -> return quotient(slope(c.args[0], x), slope(c.args[1], x))
            "root" -> {
                val n = slope(c.args[0], x)
                return powerSlope(slope(c.args[1], x), doubleArrayOf(1 / n[0], -n[1] / n[0] / n[0]), here())
            }
            "logb" -> {
                val (b, a) = c.args.map { slope(it, x).let { s -> doubleArrayOf(ln(s[0]), s[1] / s[0]) } }
                return doubleArrayOf(here(), quotient(a, b)[1])
            }
            "integ" -> {
                val (lo, hi) = c.args.drop(1).map { slope(it, x) }
                fun rate(end: DoubleArray) = if (end[1] == 0.0) 0.0 else ev(c.args[0], Real(end[0])).toDouble() * end[1]
                return doubleArrayOf(here(), rate(hi) - rate(lo))
            }
        }
        if (c.args.size != 1) throw NotSmooth()
        val (u, du) = slope(c.args[0], x)
        val v = here()
        val k = env.angle.toRad(1.0)
        fun other(name: String) = trig(name, Real(u)).toDouble()
        val d = when (c.name) {
            "sin" -> k * other("cos")
            "cos" -> -k * other("sin")
            "tan" -> k * (1 + v * v)
            "sec" -> k * v * v * other("sin")
            "csc" -> -k * v * v * other("cos")
            "cot" -> -k * (1 + v * v)
            "asin" -> 1 / sqrt((1 - u) * (1 + u)) / k
            "acos" -> -1 / sqrt((1 - u) * (1 + u)) / k
            "atan" -> 1 / (1 + u * u) / k
            "sinh" -> cosh(u)
            "cosh" -> sinh(u)
            "tanh" -> 1 / cosh(u) / cosh(u)
            "asinh" -> 1 / hypot(1.0, u)
            "acosh" -> 1 / sqrt((u - 1) * (u + 1))
            "atanh" -> 1 / ((1 - u) * (1 + u))
            "ln" -> 1 / u
            "log" -> 1 / u / ln(10.0)
            "log2" -> 1 / u / ln(2.0)
            "exp" -> v
            "tenpow" -> v * ln(10.0)
            "sqrt" -> 0.5 / v
            "cbrt" -> v / u / 3
            "abs" -> if (u == 0.0) throw NotSmooth() else kotlin.math.sign(u)
            else -> throw NotSmooth()
        }
        return doubleArrayOf(v, if (c.name == "cbrt" && u == 0.0 && du != 0.0) throw VerticalError() else d * du)
    }

    /** Ridders' method with a smaller first step where the function ends close to [x] (√ at 0.01). */
    private fun ridders(f: (Double) -> Double, x: Double): Double {
        var h = 0.1 * max(1.0, abs(x))
        repeat(8) {
            try {
                return ridders(f, x, h)
            } catch (_: MathError) {
                h /= 10
            }
        }
        throw MathError()
    }

    private fun ridders(f: (Double) -> Double, x: Double, h: Double): Double {
        val con = 1.4
        val con2 = con * con
        val n = 10
        var hh = h
        val t = Array(n) { DoubleArray(n) }
        t[0][0] = (f(x + hh) - f(x - hh)) / (2 * hh)
        var err = Double.MAX_VALUE
        var ans = t[0][0]
        for (i in 1 until n) {
            hh /= con
            t[0][i] = (f(x + hh) - f(x - hh)) / (2 * hh)
            var fac = con2
            for (j in 1..i) {
                t[j][i] = (t[j - 1][i] * fac - t[j - 1][i - 1]) / (fac - 1)
                fac *= con2
                val e = max(abs(t[j][i] - t[j - 1][i]), abs(t[j][i] - t[j - 1][i - 1]))
                if (e <= err) {
                    err = e
                    ans = t[j][i]
                }
            }
            if (abs(t[i][i] - t[i - 1][i - 1]) >= 2 * err) break
        }
        // Differences that never settle: a jump, or no derivative at all.
        if (!ans.isFinite() || err > 1e-3 * max(1.0, abs(ans))) throw MathError()
        return ans
    }

    /**
     * ∫ from [a] to [b]: globally adaptive Gauss–Kronrod (7/15 points). Each half of the range is measured from
     * its own end by x = end ± w·s²(3 − s), which flattens end-point singularities such as 1/√x at 0.
     * A range that never settles (∫ 1/x through 0) is a Math ERROR instead of a meaningless number.
     */
    private fun integral(body: Ast, a: Double, b: Double): Num {
        if (a == b) return ZERO
        val w = (b - a) / 4
        fun f(end: Double, dir: Double, s: Double): Double {
            val x = end + dir * s * s * (3 - s)
            val y = try {
                ev(body, Real(x)).toDouble()
            } catch (e: MathError) {
                if (x == end) 0.0 else throw e
            }
            return if (y == 0.0) 0.0 else y * w * 3 * s * (2 - s)
        }
        val left = { s: Double -> f(a, w, s) }
        val right = { s: Double -> f(b, -w, s) }
        val open = java.util.PriorityQueue<Piece>(compareByDescending { it.err })
        val done = ArrayList<Piece>()
        for (g in listOf(left, right)) for (i in 0 until 4) open += gk15(g, i / 4.0, (i + 1) / 4.0)
        var value = open.sumOf { it.value }
        var size = open.sumOf { it.size }
        var err = open.sumOf { it.err }
        var splits = 0
        while (open.isNotEmpty() && splits < 2000 && err > max(1e-12 * abs(value), 2e-14 * size)) {
            if ((splits++ and 63) == 0 && env.cancelled()) throw java.util.concurrent.CancellationException()
            val p = open.poll()!!
            val mid = (p.lo + p.hi) / 2
            if (p.hi - p.lo < 1e-60 || mid <= p.lo || mid >= p.hi) {
                done += p
                continue
            }
            val l = gk15(p.f, p.lo, mid)
            val r = gk15(p.f, mid, p.hi)
            open += l
            open += r
            value += l.value + r.value - p.value
            size += l.size + r.size - p.size
            err += l.err + r.err - p.err
        }
        val all = (open + done).sortedBy { abs(it.value) }
        if (all.sumOf { it.err } > 1e-4 * all.sumOf { it.size }) throw MathError()
        return real(all.sumOf { it.value })
    }

    /** One interval: its integral, the integral of |f| and an error estimate. */
    private class Piece(val f: (Double) -> Double, val lo: Double, val hi: Double, val value: Double, val size: Double, val err: Double)

    private fun gk15(f: (Double) -> Double, a: Double, b: Double): Piece {
        val c = (a + b) / 2
        val h = (b - a) / 2
        val fc = f(c)
        val lo = DoubleArray(7) { f(c - h * XGK[it]) }
        val hi = DoubleArray(7) { f(c + h * XGK[it]) }
        var k = fc * WGK[7]
        var g = fc * WG[3]
        var size = abs(fc) * WGK[7]
        for (j in 0 until 7) {
            k += WGK[j] * (lo[j] + hi[j])
            size += WGK[j] * (abs(lo[j]) + abs(hi[j]))
            if (j % 2 == 1) g += WG[j / 2] * (lo[j] + hi[j])
        }
        if (!(k * h).isFinite()) throw MathError()
        // QUADPACK's estimate: |K − G| is far too pessimistic for a smooth function.
        var spread = WGK[7] * abs(fc - k / 2)
        for (j in 0 until 7) spread += WGK[j] * (abs(lo[j] - k / 2) + abs(hi[j] - k / 2))
        val diff = abs(k - g)
        val err = if (spread == 0.0 || diff == 0.0) diff else spread * minOf(1.0, Math.pow(200 * diff / spread, 1.5))
        return Piece(f, a, b, k * h, size * h, err * h)
    }

    /** Σ or Π of the body for integer x from [lo] to [hi], evaluated exactly where possible. */
    private fun series(body: Ast, lo: Num, hi: Num, product: Boolean): Num {
        val a = int(lo)
        val b = int(hi)
        if (b - a > BigInteger.valueOf(1_000_000)) throw MathError()
        var acc: Num = if (product) ONE else ZERO
        var k = a
        var step = 0
        while (k <= b) {
            if ((step++ and 1023) == 0 && env.cancelled()) throw java.util.concurrent.CancellationException()
            val v = ev(body, Q(Rational.of(k)))
            acc = if (product) ops.mul(acc, v) else ops.add(acc, v)
            k += BigInteger.ONE
        }
        return acc
    }

    private companion object {
        /** Far beyond the largest double; stops a hopeless count early. */
        const val MAX_COUNT_BITS = 8192
        val CALCULUS = setOf("deriv", "integ", "sum", "prod")

        /** sin(kπ/12) for k = 0…12 where it is a single surd. */
        val HALF = Rational.of(1, 2)
        val SIN_VALUES: List<Num> = listOf(ZERO, Q(HALF), Surd(Rational.ZERO, HALF, BigInteger.TWO),
            Surd(Rational.ZERO, HALF, BigInteger.valueOf(3)), ONE)
        val SIN_K = intArrayOf(0, 2, 3, 4, 6)
        val TAN_VALUES: List<Num> = listOf(ZERO, Surd(Rational.ZERO, Rational.of(1, 3), BigInteger.valueOf(3)), ONE,
            Surd(Rational.ZERO, Rational.ONE, BigInteger.valueOf(3)))
        val TAN_K = intArrayOf(0, 2, 3, 4)

        fun sinTable(n: Int): Num? {
            val neg = n >= 12
            val s = n % 12
            val idx = SIN_K.indexOf(if (s > 6) 12 - s else s)
            if (idx < 0) return null
            val v = SIN_VALUES[idx]
            return if (neg && v != ZERO) Ops().neg(v) else v
        }

        val XGK = doubleArrayOf(0.991455371120812639, 0.949107912342758525, 0.864864423359769073,
            0.741531185599394440, 0.586087235467691130, 0.405845151377397167, 0.207784955007898468, 0.0)
        val WGK = doubleArrayOf(0.022935322010529225, 0.063092092629978553, 0.104790010322250184,
            0.140653259715525919, 0.169004726639267903, 0.190350578064785410, 0.204432940075298892, 0.209482141084727828)
        val WG = doubleArrayOf(0.129484966168869693, 0.279705391489276668, 0.381830050505118945, 0.417959183673469388)
    }
}
