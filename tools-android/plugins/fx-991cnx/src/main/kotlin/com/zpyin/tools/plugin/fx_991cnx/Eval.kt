package com.zpyin.tools.plugin.fx_991cnx

import java.math.BigDecimal
import java.math.BigInteger

sealed interface Val
class NumV(val n: Num) : Val
/** A matrix, or a vector stored as one column. */
class Mat(val rows: Int, val cols: Int, val a: List<Real>, val vector: Boolean = false) : Val {
    operator fun get(r: Int, c: Int) = a[r * cols + c]
    override fun equals(other: Any?) = this === other
    override fun hashCode() = super.hashCode()
}
/** The two results of Pol( (r, θ) or Rec( (x, y). */
class PairV(val polar: Boolean, val a: Real, val b: Real) : Val

/** The quotient and the remainder of ÷R; only the quotient takes part in further calculation. */
class RemV(val q: Real, val r: Real) : Val

fun Val.num(): Num = when (this) { is NumV -> n; is PairV -> Num(a); is RemV -> Num(q); is Mat -> throw CalcError(Err.SYNTAX) }
fun Val.real(): Real { val n = num(); if (!n.isReal) throw CalcError(Err.MATH); return n.re }

/** Everything an expression needs from the calculator while it is evaluated. */
open class Env(
    val angle: Angle,
    /** Whether complex numbers may appear (Complex app and polynomial roots). */
    val complex: Boolean = false,
    val vars: (String) -> Num,
    /** Values of the running mode: statistics results, MatA and so on. */
    val value: (String) -> Val? = { null },
    /** Functions of the running app, called with evaluated arguments. */
    val call: (String, List<Val>) -> Val? = { _, _ -> null },
    val round: (Real) -> Real = { it },
    val random: () -> Double = Math::random,
    val store: (String, Real) -> Unit = { _, _ -> },
) {
    /** The bound x of ∫, Σ and d/dx, and of f(x) in tables. */
    var x: Num? = null
    inline fun <T> with(arg: Num, f: () -> T): T { val old = x; x = arg; try { return f() } finally { x = old } }

    /** Lets a long calculation be stopped with AC. */
    open fun tick() { if (Thread.currentThread().isInterrupted) throw Stopped() }
}

class Stopped : RuntimeException() { override fun fillInStackTrace(): Throwable = this }

fun interface Ev { fun ev(e: Env): Val }

/** Turns a row of tokens and templates into something that can be evaluated, in the calculator's order of priority. */
class Parser(private val row: Row, private val from: Int = 0, private val to: Int = row.size) {
    private var i = from

    fun parse(): Ev {
        if (from == to) throw CalcError(Err.SYNTAX, row, from)
        val e = sum()
        if (i < to) syntax()
        return e
    }

    private fun syntax(): Nothing = throw CalcError(Err.SYNTAX, row, i)
    private fun peek(): String? = if (i < to) (row.nodes[i] as? Tok)?.id else null
    private fun take(id: String): Boolean { if (peek() == id) { i++; return true }; return false }

    /** Remembers where an error happened: just after the operand that caused it. */
    private fun at(f: Ev): Ev {
        val end = i
        return Ev { e -> try { f.ev(e) } catch (x: CalcError) { if (x.row == null) { x.row = row; x.index = end }; throw x } }
    }

    private fun sum(): Ev {
        var l = product()
        while (true) {
            val op = peek()
            if (op != "+" && op != "−") return l
            i++
            val a = l; val b = product()
            l = at { e -> Ops.add(a.ev(e), b.ev(e), op == "−") }
        }
    }

    private fun product(): Ev {
        var l = dot()
        while (true) {
            val op = peek()
            if (op != "×" && op != "÷" && op != "÷R") return l
            i++
            val a = l; val b = dot()
            if (op == "÷R") { l = at { e -> remainder(a.ev(e).real(), b.ev(e).real()) }; continue }
            l = if (op == "×") at { e -> Ops.mul(a.ev(e), b.ev(e)) } else at { e -> Ops.div(a.ev(e), b.ev(e)) }
        }
    }

    private fun remainder(a: Real, b: Real): Val {
        if (b.isZero) throw CalcError(Err.MATH)
        val lim = BigDecimal.TEN.pow(10)
        if (a.sign > 0 && b.sign > 0 && a.v < lim && b.v < lim) {
            val q = Real.exact(BigDecimal((a / b).v.toBigInteger()))
            if (q.sign > 0) return RemV(q, a - q * b)
        }
        return NumV(Num(a / b))
    }

    private fun dot(): Ev {
        var l = counting()
        while (take("•")) { val a = l; val b = counting(); l = at { e -> Ops.dot(a.ev(e), b.ev(e)) } }
        return l
    }

    private fun counting(): Ev {
        var l = implied()
        while (true) {
            val op = peek()
            if (op != "ᴘ" && op != "ᴄ" && op != "∠") return l
            i++
            val a = l; val b = implied()
            l = at { e ->
                val x = a.ev(e).real(); val y = b.ev(e).real()
                when (op) {
                    "ᴘ" -> NumV(Num(Fn.permutations(x, y)))
                    "ᴄ" -> NumV(Num(Fn.combinations(x, y)))
                    else -> { if (!e.complex) throw CalcError(Err.SYNTAX); NumV(Fn.polar(x, y, e.angle)) }
                }
            }
        }
    }

    private fun implied(): Ev {
        var l = converted()
        while (i < to && startsValue(row.nodes[i])) { val a = l; val b = converted(); l = at { e -> Ops.mul(a.ev(e), b.ev(e)) } }
        return l
    }

    private fun converted(): Ev {
        var l = negated()
        while (true) {
            val op = peek() ?: return l
            val a = l
            val u = Units.byId[op]
            if (u != null) { i++; l = at { e -> NumV(Num(u.convert(a.ev(e).real()))) } }
            else if (op in ESTIMATES) { i++; l = at { e -> e.call(op, listOf(a.ev(e))) ?: throw CalcError(Err.SYNTAX) } }
            else return l
        }
    }

    private fun negated(): Ev {
        if (take("-") || take("−")) { val a = negated(); return at { e -> Ops.neg(a.ev(e)) } }
        if (take("+")) return negated()
        return fraction()
    }

    private fun fraction(): Ev {
        val a = postfix()
        if (!take("⌟")) return a
        val b = postfix()
        if (!take("⌟")) return at { e -> NumV(a.ev(e).num() / b.ev(e).num()) }
        val c = postfix()
        return at { e -> NumV(a.ev(e).num() + b.ev(e).num() / c.ev(e).num()) }
    }

    private fun postfix(): Ev {
        var l = primary()
        while (i < to) {
            val n = row.nodes[i]
            val a = l
            if (n is Tmpl) {
                if (n.kind != Kind.POW) return l
                i++
                val p = slot(n, 0)
                l = at { e -> Ops.pow(a.ev(e), p.ev(e).num()) }
                continue
            }
            val id = (n as Tok).id
            when {
                id == "²" -> { i++; l = at { e -> Ops.pow(a.ev(e), Num.of(2)) } }
                id == "³" -> { i++; l = at { e -> Ops.pow(a.ev(e), Num.of(3)) } }
                id == "⁻¹" -> { i++; l = at { e -> Ops.pow(a.ev(e), Num.of(-1)) } }
                id == "!" -> { i++; l = at { e -> NumV(Num(Fn.factorial(a.ev(e).real()))) } }
                id == "%" -> { i++; l = at { e -> NumV(a.ev(e).num() / Num.of(100)) } }
                id == "°" || id == "ʳ" || id == "ᵍ" -> {
                    i++
                    val unit = when (id) { "°" -> Angle.DEG; "ʳ" -> Angle.RAD; else -> Angle.GRA }
                    l = at { e -> NumV(Num(Fn.toUnit(a.ev(e).real(), unit, e.angle))) }
                }
                id == "▫" -> { i++; l = sexagesimal(a) }
                id == "s:▸t" -> { i++; l = at { e -> e.call(id, listOf(a.ev(e))) ?: throw CalcError(Err.SYNTAX) } }
                id.length == 1 && id[0] in Ch.ENG -> {
                    i++
                    val p = Real.exact(BigDecimal.ONE.scaleByPowerOfTen(Ch.ENG_POWER[Ch.ENG.indexOf(id[0])]))
                    l = at { e -> NumV(a.ev(e).num() * Num(p)) }
                }
                id == "^(" -> { i++; val p = sum(); close(); l = at { e -> a.ev(e).let { b -> if (b is Mat) throw CalcError(Err.SYNTAX); Ops.pow(b, p.ev(e).num()) } } }
                id == "ⁿ√(" -> { i++; val x = sum(); close(); l = at { e -> NumV(Num(Fn.root(a.ev(e).real(), x.ev(e).real()))) } }
                else -> return l
            }
        }
        return l
    }

    /** degrees ▫ minutes ▫ seconds ▫, where minutes and seconds may be left out. */
    private fun sexagesimal(deg: Ev): Ev {
        val parts = mutableListOf(deg)
        while (parts.size < 3 && peek()?.let { Lex.isDigit(it) || it == "." } == true) {
            parts += primary()
            if (!take("▫")) syntax()
        }
        return at { e ->
            val v = parts.map { it.ev(e).real() }
            if (v.drop(1).any { it.sign < 0 }) throw CalcError(Err.MATH)
            val rest = v.getOrElse(1) { Real.ZERO } / Real.of(60) + v.getOrElse(2) { Real.ZERO } / Real.of(3600)
            NumV(Num(if (v[0].sign < 0) v[0] - rest else v[0] + rest))
        }
    }

    private fun slot(t: Tmpl, k: Int): Ev = Parser(t.slots[k]).parse()

    private fun close() { if (!take(")") && i < to) syntax() }

    private fun startsValue(n: Node): Boolean {
        if (n is Tmpl) return n.kind != Kind.POW
        val id = (n as Tok).id
        return id == Ch.TEN || id == "(" || id == "." || Lex.isDigit(id) || Lex.isFunction(id) || isName(id)
    }

    private fun isName(id: String) = id in Lex.VARS || id in NAMES || id.startsWith("k:") ||
        (id.startsWith("s:") && id !in ESTIMATES && id != "s:▸t") || id.startsWith("Mat") || id.startsWith("Vct")

    private fun primary(): Ev {
        if (i >= to) syntax()
        val n = row.nodes[i]
        if (n is Tmpl) return template(n)
        val id = (n as Tok).id
        if (Lex.isDigit(id) || id == "." || id == Ch.TEN) return number()
        if (take("(")) { val e = sum(); close(); return e }
        if (Lex.isFunction(id)) return function(id)
        if (!isName(id)) syntax()
        i++
        return at { e ->
            when {
                id == Ch.X && e.x != null -> NumV(e.x!!)
                id == "π" -> NumV(Num(Real.PI))
                id == Ch.BASE10 -> NumV(Num.of(10))
                id == Ch.E -> NumV(Num(Real.E))
                id == Ch.I -> if (e.complex) NumV(Num.I) else throw CalcError(Err.SYNTAX)
                id == "Ran#" -> NumV(Num.of((e.random() * 1000).toLong().coerceAtMost(999), 1000))
                id.startsWith("k:") -> NumV(Num(Real.exact(BigDecimal(Constants.byId[id]!!.value))))
                id == "Ans" || id in Lex.VARS -> {
                    val v = e.vars(id)
                    if (!v.isReal && !e.complex) throw CalcError(Err.MATH)
                    NumV(v)
                }
                else -> e.value(id) ?: throw CalcError(Err.SYNTAX)
            }
        }
    }

    private fun number(): Ev {
        val s = StringBuilder()
        while (true) { val c = peek() ?: break; if (c == "." || Lex.isDigit(c)) { s.append(c); i++ } else break }
        if (s.count { it == '.' } > 1 || s.toString() == ".") syntax()
        var power = 0
        if (take(Ch.TEN)) {
            val minus = if (take("-") || take("−")) true else { take("+"); false }
            val d = StringBuilder()
            while (true) { val c = peek() ?: break; if (Lex.isDigit(c)) { d.append(c); i++ } else break }
            if (d.isEmpty() || d.length > 2) syntax()
            power = d.toString().toInt().let { if (minus) -it else it }
        }
        val v = at { NumV(Num(Real.exact(BigDecimal(if (s.isEmpty()) "1" else if (s.startsWith(".")) "0$s" else s.toString()).scaleByPowerOfTen(power)))) }
        var known: Val? = null
        return Ev { e -> known ?: v.ev(e).also { known = it } }
    }

    private fun template(t: Tmpl): Ev {
        if (t.kind == Kind.POW) syntax()
        i++
        val s = t.slots.indices.map { slot(t, it) }
        return at { e ->
            when (t.kind) {
                Kind.FRAC -> NumV(s[0].ev(e).num() / s[1].ev(e).num())
                Kind.MIXED -> {
                    val w = s[0].ev(e).num(); val f = s[1].ev(e).num() / s[2].ev(e).num()
                    NumV(if (w.re.sign < 0) w - f else w + f)
                }
                Kind.SQRT -> NumV(root(s[0].ev(e).num(), e))
                Kind.ROOT -> NumV(Num(Fn.root(s[0].ev(e).real(), s[1].ev(e).real())))
                Kind.LOGB -> NumV(Num(Fn.log(s[0].ev(e).real(), s[1].ev(e).real())))
                Kind.ABS -> Ops.abs(s[0].ev(e))
                Kind.INT -> integral(e, s[0], s[1].ev(e).real(), s[2].ev(e).real(), 1e-5)
                Kind.SUM -> series(e, s[0], s[1].ev(e).real(), s[2].ev(e).real())
                Kind.DERIV -> derivative(e, s[0], s[1].ev(e).real())
                Kind.POW -> throw CalcError(Err.SYNTAX)
            }
        }
    }

    private fun root(z: Num, e: Env): Num = if (z.isReal && (z.re.sign >= 0 || !e.complex)) Num(Fn.sqrt(z.re)) else Fn.sqrt(z, e.angle)

    private fun function(id: String): Ev {
        i++
        val args = mutableListOf(sum())
        while (take(",")) args += sum()
        close()
        fun arity(r: IntRange) { if (args.size !in r) syntax() }
        val real = REAL_FUNCTIONS[id]
        return when {
            real != null -> { arity(1..1); at { e -> NumV(Num(real(args[0].ev(e).real(), e.angle))) } }
            id == "√(" -> { arity(1..1); at { e -> NumV(root(args[0].ev(e).num(), e)) } }
            id == "log(" -> {
                arity(1..2)
                at { e -> NumV(Num(if (args.size == 1) Fn.log(args[0].ev(e).real()) else Fn.log(args[0].ev(e).real(), args[1].ev(e).real()))) }
            }
            id == "Abs(" -> { arity(1..1); at { e -> Ops.abs(args[0].ev(e)) } }
            id == "Rnd(" -> { arity(1..1); at { e -> val z = args[0].ev(e).num(); NumV(Num(e.round(z.re).plain(), if (z.isReal) Real.ZERO else e.round(z.im).plain())) } }
            id == "³√(" -> { arity(1..1); at { e -> NumV(Num(Fn.root(Real.of(3), args[0].ev(e).real()))) } }
            id == "RanInt#(" -> {
                arity(2..2)
                at { e ->
                    val a = args[0].ev(e).real().int; val b = args[1].ev(e).real().int
                    val lim = BigInteger.TEN.pow(10)
                    if (a == null || b == null || a >= b || a.abs() >= lim || b.abs() >= lim || b - a >= lim) throw CalcError(Err.ARGUMENT)
                    val span = (b - a).toLong() + 1
                    NumV(Num.of(a.toLong() + (e.random() * span).toLong().coerceAtMost(span - 1)))
                }
            }
            id == "Pol(" -> {
                arity(2..2)
                at { e ->
                    val x = args[0].ev(e).real(); val y = args[1].ev(e).real()
                    if (x.isZero && y.isZero) throw CalcError(Err.MATH)
                    PairV(true, Fn.sqrt(x * x + y * y), Fn.arg(x, y, e.angle)).also { e.store(Ch.X, it.a); e.store(Ch.Y, it.b) }
                }
            }
            id == "Rec(" -> {
                arity(2..2)
                at { e ->
                    val r = args[0].ev(e).real(); val t = args[1].ev(e).real()
                    if (r.sign < 0) throw CalcError(Err.MATH)
                    PairV(false, r * Fn.cos(t, e.angle), r * Fn.sin(t, e.angle)).also { e.store(Ch.X, it.a); e.store(Ch.Y, it.b) }
                }
            }
            id == "∫(" -> {
                arity(3..4)
                at { e -> integral(e, args[0], args[1].ev(e).real(), args[2].ev(e).real(), args.getOrNull(3)?.ev(e)?.real()?.toDouble() ?: 1e-5) }
            }
            id == "Σ(" -> { arity(3..3); at { e -> series(e, args[0], args[1].ev(e).real(), args[2].ev(e).real()) } }
            id == "d/d${Ch.X}(" -> {
                arity(2..3)
                at { e -> args.getOrNull(2)?.let { tolerance(it.ev(e).real().toDouble()) }; derivative(e, args[0], args[1].ev(e).real()) }
            }
            id in COMPLEX_FUNCTIONS -> {
                arity(1..1)
                at { e ->
                    val z = args[0].ev(e).num()
                    when (id) {
                        "Conjg(" -> NumV(Num(z.re, -z.im))
                        "Arg(" -> NumV(Num(Fn.arg(z.re, z.im, e.angle)))
                        "ReP(" -> NumV(Num(z.re))
                        else -> NumV(Num(z.im))
                    }
                }
            }
            else -> at { e -> val v = args.map { it.ev(e) }; Ops.matrixCall(id, v, e) ?: e.call(id, v) ?: throw CalcError(Err.SYNTAX) }
        }
    }

    // --- numerical methods ------------------------------------------------------------------------------------

    private fun integral(e: Env, f: Ev, a: Real, b: Real, tol: Double): Val {
        tolerance(tol)
        val v = Numeric.integrate(a.v, b.v, tol, e::tick) { x -> e.with(Num(Real.approx(x))) { f.ev(e).real().v } }
        return NumV(Num(Real.snap(Real.approx(v), if (tol < 1e-5) 1e-15 else 1e-12)))
    }

    private fun tolerance(t: Double) { if (t < 1e-14) throw CalcError(Err.ARGUMENT) }

    private fun series(e: Env, f: Ev, a: Real, b: Real): Val {
        val lo = a.int; val hi = b.int
        val lim = BigInteger.TEN.pow(10)
        if (lo == null || hi == null || lo > hi || lo.abs() >= lim || hi.abs() >= lim) throw CalcError(Err.ARGUMENT)
        var s = Num.ZERO
        for (k in lo.toLong()..hi.toLong()) { e.tick(); s += e.with(Num.of(k)) { f.ev(e).num() } }
        return NumV(s)
    }

    private fun derivative(e: Env, f: Ev, a: Real): Val {
        val v = Numeric.derivative(a.v) { x -> e.tick(); e.with(Num(Real.approx(x))) { f.ev(e).real().v } }
        return NumV(Num(Real.snap(v, 1e-14)))
    }

    companion object {
        private val NAMES = setOf("π", Ch.E, Ch.I, "Ran#", "Ans", Ch.BASE10)
        val ESTIMATES = setOf("s:${Ch.XHAT}", "s:${Ch.YHAT}", "s:${Ch.XHAT}" + Ch.sub("1"), "s:${Ch.XHAT}" + Ch.sub("2"))
        private val AFTER = setOf("²", "³", "⁻¹", "!", "%", "°", "ʳ", "ᵍ", "▫")
        val COMPLEX_FUNCTIONS = setOf("Conjg(", "Arg(", "ReP(", "ImP(")
        private val REAL_FUNCTIONS: Map<String, (Real, Angle) -> Real> = mapOf(
            "sin(" to Fn::sin, "cos(" to Fn::cos, "tan(" to Fn::tan,
            "sin⁻¹(" to Fn::asin, "cos⁻¹(" to Fn::acos, "tan⁻¹(" to Fn::atan,
            "sinh(" to { x, _ -> Fn.sinh(x) }, "cosh(" to { x, _ -> Fn.cosh(x) }, "tanh(" to { x, _ -> Fn.tanh(x) },
            "sinh⁻¹(" to { x, _ -> Fn.asinh(x) }, "cosh⁻¹(" to { x, _ -> Fn.acosh(x) }, "tanh⁻¹(" to { x, _ -> Fn.atanh(x) },
            "ln(" to { x, _ -> Fn.ln(x) },
        )

        /**
         * Adds the brackets the calculator inserts on EXE when a product without × follows a ÷:
         * 6÷2(1+2) becomes 6÷(2(1+2)). A fraction that multiplies what stands before it gets brackets too,
         * so that it does not read as a mixed one.
         */
        fun bracketDivisors(root: Row) {
            for (n in root.nodes) if (n is Tmpl) n.slots.forEach(::bracketDivisors)
            var k = 0
            while (k < root.size) {
                if ((root.nodes[k] as? Tok)?.id == "÷") {
                    val p = Parser(root, k + 1)
                    val end = p.impliedEnd()
                    if (end != null) { root.nodes.add(end, Tok(")")); root.nodes.add(k + 1, Tok("(")) }
                }
                if (k > 0 && (root.nodes[k] as? Tmpl)?.kind.let { it == Kind.FRAC || it == Kind.MIXED } && Parser(root).endsValue(root.nodes[k - 1])) {
                    root.nodes.add(k + 1, Tok(")")); root.nodes.add(k, Tok("(")); k += 2
                }
                k++
            }
        }
    }

    private fun endsValue(n: Node): Boolean { val id = (n as? Tok)?.id ?: return true; return id == ")" || id == "." || Lex.isDigit(id) || isName(id) || id in AFTER }

    /** Where the operand at the start ends, if it is a product written without ×; null otherwise. */
    private fun impliedEnd(): Int? = try {
        converted()
        if (i < to && startsValue(row.nodes[i])) { while (i < to && startsValue(row.nodes[i])) converted(); i } else null
    } catch (_: CalcError) { null }
}

/** Integration and differentiation in the calculator's 23-digit arithmetic. */
object Numeric {
    private const val N = 15
    /** Gauss-Legendre nodes and weights on (−1, 1), found by Newton's method. */
    private val RULE: Pair<Array<BigDecimal>, Array<BigDecimal>> by lazy {
        val mc = java.math.MathContext(34)
        val x = Array(N) { k -> BigDecimal(Math.cos(Math.PI * (k + 0.75) / (N + 0.5))) }
        val w = Array(N) { BigDecimal.ZERO }
        for (k in 0 until N) {
            if (k == N / 2) x[k] = BigDecimal.ZERO
            repeat(4) {
                var p0 = BigDecimal.ONE; var p1 = x[k]
                for (n in 2..N) {
                    val p2 = BigDecimal(2 * n - 1).multiply(x[k]).multiply(p1, mc).subtract(BigDecimal(n - 1).multiply(p0)).divide(BigDecimal(n), mc)
                    p0 = p1; p1 = p2
                }
                val s = x[k].multiply(x[k], mc).subtract(BigDecimal.ONE)
                val d = BigDecimal(N).multiply(x[k].multiply(p1).subtract(p0)).divide(s, mc)
                x[k] = x[k].subtract(p1.divide(d, mc), mc)
                w[k] = BigDecimal(2).divide(s.negate().multiply(d).multiply(d), mc)
            }
        }
        x to w
    }

    fun integrate(a: BigDecimal, b: BigDecimal, tol: Double, tick: () -> Unit, f: (BigDecimal) -> BigDecimal): BigDecimal {
        if (a.compareTo(b) == 0) return BigDecimal.ZERO
        val (x, w) = RULE
        var calls = 0
        fun rule(l: BigDecimal, r: BigDecimal): BigDecimal {
            tick()
            if (++calls > 1500) throw CalcError(Err.TIME_OUT)
            val c = l.add(r).multiply(BigDecimal("0.5")); val h = r.subtract(l).multiply(BigDecimal("0.5"))
            var s = BigDecimal.ZERO
            for (k in 0 until N) s = s.add(w[k].multiply(f(c.add(h.multiply(x[k]), Dec.MC)), Dec.MC), Dec.MC)
            return s.multiply(h, Dec.MC)
        }
        val whole = rule(a, b)
        fun go(l: BigDecimal, r: BigDecimal, q: BigDecimal, eps: Double, depth: Int): BigDecimal {
            val m = l.add(r).multiply(BigDecimal("0.5"), Dec.MC)
            val p = rule(l, m); val s = rule(m, r)
            val sum = p.add(s, Dec.MC)
            val err = sum.subtract(q).abs().toDouble()
            if (err <= eps * 1e-3 || err <= sum.abs().toDouble() * 1e-20 || depth >= 60) return sum
            return go(l, m, p, eps * 0.7, depth + 1).add(go(m, r, s, eps * 0.7, depth + 1), Dec.MC)
        }
        // The first split keeps a narrow peak in the middle from being missed.
        val scale = whole.abs().toDouble().coerceIn(1e-30, 1.0)
        return Dec.fit(go(a, b, whole, tol * scale, 0))
    }

    /** Central differences improved by Richardson extrapolation. */
    fun derivative(a: BigDecimal, f: (BigDecimal) -> BigDecimal): Real {
        val scale = a.abs().toDouble().coerceAtLeast(1.0)
        var h = BigDecimal(0.02 * scale).round(java.math.MathContext(3))
        var best: BigDecimal? = null
        var bestErr = Double.MAX_VALUE
        var failure: CalcError? = null
        for (attempt in 0 until 4) {
            try {
                var prev = arrayOf<BigDecimal>()
                var step = h
                for (n in 0 until 9) {
                    val d = f(a.add(step)).subtract(f(a.subtract(step))).divide(step.multiply(BigDecimal(2)), Dec.MC)
                    val row = Array(n + 1) { d }
                    var k4 = BigDecimal(4)
                    for (k in 1..n) {
                        row[k] = row[k - 1].add(row[k - 1].subtract(prev[k - 1]).divide(k4.subtract(BigDecimal.ONE), Dec.MC), Dec.MC)
                        k4 = k4.multiply(BigDecimal(4))
                        val err = maxOf(row[k].subtract(row[k - 1]).abs().toDouble(), row[k].subtract(prev[k - 1]).abs().toDouble())
                        if (err < bestErr) { bestErr = err; best = row[k] }
                    }
                    prev = row
                    step = step.divide(BigDecimal(2))
                }
                break
            } catch (e: CalcError) {
                // Too close to the edge of the domain: come nearer to the point.
                failure = e; h = h.scaleByPowerOfTen(-3); best = null; bestErr = Double.MAX_VALUE
            }
        }
        val v = best ?: throw failure ?: CalcError(Err.MATH)
        f(a)
        if (bestErr > 1e-6 * maxOf(1.0, v.abs().toDouble())) throw CalcError(Err.TIME_OUT)
        return Real.approx(v)
    }
}
