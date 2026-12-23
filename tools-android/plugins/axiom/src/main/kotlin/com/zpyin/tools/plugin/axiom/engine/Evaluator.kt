package com.zpyin.tools.plugin.axiom.engine

import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.acosh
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
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sinh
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
        return ev(ast, null).also { if (!displayable(it)) throw MathError() }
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
            "sinh" -> real(sinh(v!!.toDouble()))
            "cosh" -> real(cosh(v!!.toDouble()))
            "tanh" -> real(tanh(v!!.toDouble()))
            "asinh" -> real(asinh(v!!.toDouble()))
            "acosh" -> v!!.toDouble().let { if (it < 1) throw MathError() else real(acosh(it)) }
            "atanh" -> v!!.toDouble().let { if (abs(it) >= 1) throw MathError() else real(atanh(it)) }
            "log" -> log10(v!!)
            "log2" -> logb(Q(2), v!!)
            "ln" -> ln(v!!)
            "logb" -> logb(args[0], args[1])
            "dms" -> {
                val deg = args[0].toDouble()
                val min = args[1].toDouble()
                val sec = args.getOrNull(2)?.toDouble() ?: 0.0
                if (!deg.isFinite() || !min.isFinite() || !sec.isFinite()) throw MathError()
                val sign = if (deg < 0.0) -1.0 else 1.0
                real(sign * (abs(deg) + min / 60.0 + sec / 3600.0))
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
        val r = toRad(v.toDouble())
        return when (name) {
            "sin" -> real(sin(r))
            "cos" -> real(cos(r))
            else -> {
                if (abs(cos(r)) < 1e-15) throw MathError()
                real(tan(r))
            }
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
            "acos" -> if (abs(d) > 1) throw MathError() else fromRad(acos(d))
            else -> fromRad(atan(d))
        }
    }

    // ---------------------------------------------------------------- logs and misc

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
        return real(log10(d))
    }

    private fun ln(v: Num): Num {
        if (v == ONE) return ZERO
        if (v is Real && v.v == Math.E) return ONE
        if (v is Cplx || (env.complex && v.toDouble() < 0)) return ops.cln(v.toComplex())
        val d = v.toDouble()
        if (d <= 0) throw MathError()
        return real(ln(d))
    }

    private fun logb(b: Num, a: Num): Num {
        if (b is Q && a is Q && b.v.signum > 0 && a.v.signum > 0 && b.v != Rational.ONE) {
            val ratio = ln(a.v.toDouble()) / ln(b.v.toDouble())
            if (ratio.isFinite() && abs(ratio) <= 4000.0) {
                val guess = ratio.roundToLong()
                if (b.v.bits.toLong() * abs(guess) <= 20_000 && b.v.pow(guess.toInt()) == a.v) return Q(guess)
            }
        }
        val bd = b.toDouble()
        val ad = a.toDouble()
        if (bd <= 0 || bd == 1.0 || ad <= 0) throw MathError()
        return real(ln(ad) / ln(bd))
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
        return exact(Rational.of(f(Rational.fromDouble(d))))
    }

    private fun round(v: Num, digits: Num?): Num {
        val n = digits?.let {
            val d = int(it)
            when {
                d.signum() < 0 -> 0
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
        val d = v.toDouble()
        if (d != Math.rint(d) || abs(d) > 1e15) throw MathError()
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
        for (k in 0 until r.toInt()) p *= n - BigInteger.valueOf(k.toLong())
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

    /**
     * d/dx at [at]: complex-step differentiation (exact to rounding) when the body is analytic, otherwise
     * Ridders' extrapolated central differences.
     */
    private fun derivative(body: Ast, at: Double): Num {
        if (analytic(body)) {
            val saved = ops.complex
            // Complex-step only applies when f is real-valued at [at]; verify domain in real mode first.
            val realVal = try {
                ops.complex = false
                ev(body, Real(at)).toDouble()
            } finally {
                ops.complex = saved
            }
            if (!realVal.isFinite()) throw MathError()
            val h = 1e-30 * max(1.0, abs(at))
            try {
                ops.complex = true
                val v = ev(body, Cplx(at, h)).toComplex()
                return real(v.im / h)
            } catch (_: MathError) {
                // fall through to finite differences
            } finally {
                ops.complex = saved
            }
        }
        val f = { t: Double -> ev(body, Real(t)).toDouble() }
        return real(ridders(f, at))
    }

    private fun analytic(a: Ast): Boolean = when (a) {
        is Lit -> a.v !is Cplx
        is Ref -> a.name != "i" && (a.name == "x" || env[a.name] !is Cplx)
        is Un -> a.op == "-" && analytic(a.x)
        is Post -> a.op != "!" && a.op != "%" && analytic(a.x)
        is Bin -> a.op in listOf("+", "-", "×", "÷", "^") && analytic(a.a) && analytic(a.b)
        is Call -> a.name in listOf("sin", "cos", "tan", "exp", "ln", "log", "sqrt", "frac", "tenpow") &&
            a.args.all(::analytic)
        is Eq -> false
    }

    private fun ridders(f: (Double) -> Double, x: Double): Double {
        val con = 1.4
        val con2 = con * con
        val n = 10
        var hh = 0.1 * max(1.0, abs(x))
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
        if (!ans.isFinite()) throw MathError()
        return ans
    }

    /** ∫ from [a] to [b]: adaptive Gauss–Kronrod (7/15 points). */
    private fun integral(body: Ast, a: Double, b: Double): Num {
        if (a == b) return ZERO
        val f = { t: Double -> ev(body, Real(t)).toDouble() }
        val stack = ArrayDeque<DoubleArray>()
        val first = gk15(f, a, b)
        stack.addLast(doubleArrayOf(a, b, first[0], first[1]))
        var total = 0.0
        var intervals = 0
        val tol = 1e-11 * max(1.0, abs(first[0]))
        while (stack.isNotEmpty()) {
            if ((intervals and 255) == 0 && env.cancelled()) throw java.util.concurrent.CancellationException()
            val (lo, hi, value, err) = stack.removeLast()
            if (err <= tol * (hi - lo) / (b - a) || abs(hi - lo) < 1e-12 * abs(b - a) || intervals > 4000) {
                total += value
                continue
            }
            intervals++
            val mid = (lo + hi) / 2
            val l = gk15(f, lo, mid)
            val r = gk15(f, mid, hi)
            stack.addLast(doubleArrayOf(lo, mid, l[0], l[1]))
            stack.addLast(doubleArrayOf(mid, hi, r[0], r[1]))
        }
        return real(total)
    }

    private fun gk15(f: (Double) -> Double, a: Double, b: Double): DoubleArray {
        val c = (a + b) / 2
        val h = (b - a) / 2
        val fc = f(c)
        var k = fc * WGK[7]
        var g = fc * WG[3]
        for (j in 0 until 7) {
            val dx = h * XGK[j]
            val s = f(c - dx) + f(c + dx)
            k += WGK[j] * s
            if (j % 2 == 1) g += WG[j / 2] * s
        }
        val value = k * h
        if (!value.isFinite()) throw MathError()
        return doubleArrayOf(value, abs((k - g) * h))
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
