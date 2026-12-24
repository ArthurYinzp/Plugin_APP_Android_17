package com.zpyin.tools.plugin.axiom.engine

import kotlin.math.abs
import kotlin.math.acos

/** A value in Matrix / Vector mode. */
sealed interface MV {
    data class S(val v: Num) : MV
    data class M(val rows: List<List<Num>>) : MV {
        val r get() = rows.size
        val c get() = rows[0].size
    }
    data class V(val xs: List<Num>) : MV
}

class DimensionError : RuntimeException("Dimension ERROR")

/**
 * Matrix and vector arithmetic on exact numbers (fractions stay fractions; Gaussian elimination picks
 * the first exact non-zero pivot, or the largest one when the entries are decimals).
 */
class Linear(private val ops: Ops = Ops()) {
    fun isZero(n: Num, tol: Double = 1e-12) = when (n) {
        is Q -> n.v.isZero
        is Real -> abs(n.v) < tol
        is Cplx -> abs(n.re) < tol && abs(n.im) < tol
        else -> false
    }

    private fun mag(n: Num) = when (n) {
        is Cplx -> kotlin.math.hypot(n.re, n.im)
        else -> abs(n.toDouble())
    }

    fun add(a: MV, b: MV, sign: Int = 1): MV = when {
        a is MV.S && b is MV.S -> MV.S(if (sign > 0) ops.add(a.v, b.v) else ops.sub(a.v, b.v))
        a is MV.M && b is MV.M -> {
            if (a.r != b.r || a.c != b.c) throw DimensionError()
            MV.M(a.rows.indices.map { i -> a.rows[i].indices.map { j -> if (sign > 0) ops.add(a.rows[i][j], b.rows[i][j]) else ops.sub(a.rows[i][j], b.rows[i][j]) } })
        }
        a is MV.V && b is MV.V -> {
            if (a.xs.size != b.xs.size) throw DimensionError()
            MV.V(a.xs.indices.map { if (sign > 0) ops.add(a.xs[it], b.xs[it]) else ops.sub(a.xs[it], b.xs[it]) })
        }
        else -> throw DimensionError()
    }

    fun scale(k: Num, x: MV): MV = when (x) {
        is MV.S -> MV.S(ops.mul(k, x.v))
        is MV.M -> MV.M(x.rows.map { r -> r.map { ops.mul(k, it) } })
        is MV.V -> MV.V(x.xs.map { ops.mul(k, it) })
    }

    fun mul(a: MV, b: MV): MV = when {
        a is MV.S -> scale(a.v, b)
        b is MV.S -> scale(b.v, a)
        a is MV.M && b is MV.M -> {
            if (a.c != b.r) throw DimensionError()
            MV.M(List(a.r) { i -> List(b.c) { j -> (0 until a.c).fold(ZERO as Num) { s, k -> ops.add(s, ops.mul(a.rows[i][k], b.rows[k][j])) } } })
        }
        a is MV.M && b is MV.V -> {
            if (a.c != b.xs.size) throw DimensionError()
            MV.V(List(a.r) { i -> (0 until a.c).fold(ZERO as Num) { s, k -> ops.add(s, ops.mul(a.rows[i][k], b.xs[k])) } })
        }
        a is MV.V && b is MV.M -> {
            if (b.r != a.xs.size) throw DimensionError()
            MV.V(List(b.c) { j -> (0 until b.r).fold(ZERO as Num) { s, k -> ops.add(s, ops.mul(a.xs[k], b.rows[k][j])) } })
        }
        else -> throw DimensionError() // vector × vector: use dot( or cross(
    }

    fun div(a: MV, b: MV): MV {
        if (b !is MV.S) throw DimensionError()
        return scale(ops.div(ONE, b.v), a)
    }

    fun identity(n: Int): MV.M {
        if (n !in 1..4) throw DimensionError()
        return MV.M(List(n) { i -> List(n) { j -> if (i == j) ONE else ZERO } })
    }

    fun transpose(m: MV): MV = when (m) {
        is MV.M -> MV.M(List(m.c) { j -> List(m.r) { i -> m.rows[i][j] } })
        else -> throw DimensionError()
    }

    private fun conj(n: Num): Num = if (n is Cplx) Cplx(n.re, -n.im) else n

    /** Conjugate (Hermitian) transpose; the plain transpose for real matrices. */
    fun conjTranspose(m: MV): MV = when (m) {
        is MV.M -> MV.M(List(m.c) { j -> List(m.r) { i -> conj(m.rows[i][j]) } })
        else -> throw DimensionError()
    }

    /** Matrix trace: sum of main diagonal entries. */
    fun trace(a: MV): Num {
        if (a !is MV.M || a.r != a.c) throw DimensionError()
        var sum: Num = ZERO
        for (i in 0 until a.r) sum = ops.add(sum, a.rows[i][i])
        return sum
    }

    /** Classical adjugate (transpose of the cofactor matrix), works even for singular matrices. */
    fun adjugate(a: MV): MV.M {
        if (a !is MV.M || a.r != a.c) throw DimensionError()
        val n = a.r
        if (n == 1) return MV.M(listOf(listOf(ONE)))
        val out = List(n) { r ->
            List(n) { c ->
                val minor = MV.M((0 until n).filter { it != c }.map { rr ->
                    (0 until n).filter { it != r }.map { cc -> a.rows[rr][cc] }
                })
                val co = det(minor)
                if ((r + c) % 2 == 1) ops.neg(co) else co
            }
        }
        return MV.M(out)
    }

    /** Row echelon by Gauss–Jordan; returns the reduced matrix, its rank and the determinant factor. */
    private class Reduced(val rows: List<MutableList<Num>>, val rank: Int, val det: Num)

    private fun reduce(m: MV.M, cols: Int = m.c): Reduced {
        val a = m.rows.mapTo(mutableListOf()) { it.toMutableList() }
        // Scale decimal zero tolerance to the matrix's own magnitude so tiny scientific matrices (e.g. 1e-13·I) are not treated as singular.
        val maxEntry = m.rows.maxOfOrNull { r -> r.take(cols).maxOfOrNull(::mag) ?: 0.0 } ?: 0.0
        val tol = if (maxEntry > 0.0) maxEntry * 1e-12 else 1e-12
        var det: Num = ONE
        var row = 0
        for (col in 0 until cols) {
            if (row >= m.r) break
            val exact = (row until m.r).all { a[it][col].isExact }
            val pivot = if (exact) (row until m.r).firstOrNull { !isZero(a[it][col], tol) }
            else (row until m.r).filter { !isZero(a[it][col], tol) }.maxByOrNull { mag(a[it][col]) }
            if (pivot == null) {
                det = ZERO
                continue
            }
            if (pivot != row) {
                val t = a[pivot]; a[pivot] = a[row]; a[row] = t
                det = ops.neg(det)
            }
            val p = a[row][col]
            det = ops.mul(det, p)
            for (j in 0 until m.c) a[row][j] = ops.div(a[row][j], p)
            for (i in 0 until m.r) if (i != row && !isZero(a[i][col], tol)) {
                val f = a[i][col]
                for (j in 0 until m.c) a[i][j] = ops.sub(a[i][j], ops.mul(f, a[row][j]))
            }
            row++
        }
        // Tidy rounding noise in decimal matrices (relative to row scale after pivot normalisation).
        for (r in a) {
            val rowMax = r.maxOfOrNull(::mag) ?: 0.0
            val rowTol = if (rowMax > 0.0) rowMax * 1e-12 else 1e-12
            for (j in r.indices) if ((r[j] is Real || r[j] is Cplx) && isZero(r[j], rowTol)) r[j] = ZERO
        }
        return Reduced(a, row, if (row < cols) ZERO else det)
    }

    fun det(m: MV): Num {
        if (m !is MV.M || m.r != m.c) throw DimensionError()
        return reduce(m).det
    }

    fun rref(m: MV): MV {
        if (m !is MV.M) throw DimensionError()
        return MV.M(reduce(m).rows)
    }

    fun rank(m: MV): Num {
        if (m !is MV.M) throw DimensionError()
        return Q(reduce(m).rank.toLong())
    }

    fun inverse(m: MV): MV {
        if (m !is MV.M || m.r != m.c) throw DimensionError()
        val n = m.r
        val aug = MV.M(m.rows.mapIndexed { i, r -> r + List(n) { j -> if (i == j) ONE else ZERO } })
        val red = reduce(aug, n)
        if (red.rank < n) throw MathError()
        return MV.M(red.rows.map { it.subList(n, 2 * n).toList() })
    }

    fun power(m: MV, k: Num): MV {
        if (m is MV.S) return MV.S(ops.pow(m.v, k))
        if (m !is MV.M || m.r != m.c) throw DimensionError()
        val q = (k as? Q)?.v ?: throw MathError()
        if (!q.isInteger || q.abs() > Rational.of(255)) throw MathError()
        var n = q.num.toInt()
        var base: MV = if (n < 0) inverse(m) else m
        if (n < 0) n = -n
        var acc: MV = identity(m.r)
        while (n > 0) {
            if (n and 1 == 1) acc = mul(acc, base)
            base = mul(base, base)
            n = n shr 1
        }
        return acc
    }

    fun abs(x: MV, f: (Num) -> Num): MV = when (x) {
        is MV.S -> MV.S(f(x.v))
        is MV.M -> MV.M(x.rows.map { r -> r.map(f) })
        is MV.V -> MV.V(x.xs.map(f))
    }

    fun dot(a: MV, b: MV): Num {
        if (a !is MV.V || b !is MV.V || a.xs.size != b.xs.size) throw DimensionError()
        return a.xs.indices.fold(ZERO as Num) { s, i -> ops.add(s, ops.mul(a.xs[i], b.xs[i])) }
    }

    fun cross(a: MV, b: MV): MV {
        if (a !is MV.V || b !is MV.V || a.xs.size != b.xs.size || a.xs.size !in 2..3) throw DimensionError()
        val (x1, y1, z1) = if (a.xs.size == 3) a.xs else a.xs + ZERO
        val (x2, y2, z2) = if (b.xs.size == 3) b.xs else b.xs + ZERO
        fun d(p: Num, q: Num, r: Num, s: Num) = ops.sub(ops.mul(p, q), ops.mul(r, s))
        return MV.V(listOf(d(y1, z2, z1, y2), d(z1, x2, x1, z2), d(x1, y2, y1, x2)))
    }

    /** Euclidean length; for scalars returns |x|; with complex entries √Σ|xᵢ|². */
    fun norm(a: MV): Num = when {
        a is MV.V && a.xs.any { it is Cplx } -> real(kotlin.math.sqrt(a.xs.sumOf { mag(it).let { m -> m * m } }))
        a is MV.V -> ops.sqrt(dot(a, a))
        a is MV.S -> when (val v = a.v) {
            is Q -> Q(v.v.abs())
            is PiQ -> PiQ(v.c.abs())
            is Surd -> if (v.toDouble() < 0) ops.neg(v) else v
            is Real -> Real(abs(v.v))
            is Cplx -> real(kotlin.math.hypot(v.re, v.im))
            is Pair2 -> throw MathError()
        }
        else -> throw DimensionError()
    }

    fun unit(a: MV): MV {
        val n = norm(a)
        if (isZero(n)) throw MathError()
        return scale(ops.div(ONE, n), a)
    }

    /** The angle between two vectors in radians. */
    fun angleRad(a: MV, b: MV): Double {
        val na = norm(a).toDouble()
        val nb = norm(b).toDouble()
        if (na == 0.0 || nb == 0.0) throw MathError()
        // Complex vectors: the real part of ⟨a, b̄⟩.
        val d = if (a is MV.V && b is MV.V && a.xs.size == b.xs.size) {
            a.xs.indices.sumOf { i -> ops.mul(a.xs[i], conj(b.xs[i])).let { p -> if (p is Cplx) p.re else p.toDouble() } }
        } else throw DimensionError()
        return acos((d / (na * nb)).coerceIn(-1.0, 1.0))
    }
}

/**
 * Evaluates Matrix / Vector mode expressions: MatA–MatD, MatAns, VctA–VctD, VctAns, det, trn, iden,
 * rref, rank, dot, cross, angle, unitV, norm, abs, ⁻¹, ², ³ and integer powers. Purely scalar
 * sub-expressions go to the normal [Evaluator].
 */
class LinearEvaluator(private val env: Env, private val values: Map<String, MV>) {
    private val ops = Ops(env.complex)
    private val lin = Linear(ops)
    private val scalar = Evaluator(env)

    fun eval(ast: Ast): MV {
        if (ast is Eq) throw SyntaxError(ast.pos)
        return when (val v = ev(ast)) {
            is MV.S -> MV.S(tidy(v.v))
            is MV.V -> MV.V(v.xs.map(::tidy))
            is MV.M -> MV.M(v.rows.map { r -> r.map(::tidy) })
        }
    }

    /** Rounding noise in complex arithmetic (A·A⁻¹ giving 1 + 1ᴇ−17i) is dropped, so real results look real. */
    private fun tidy(n: Num): Num {
        if (n !is Cplx) return n
        val scale = maxOf(1.0, kotlin.math.hypot(n.re, n.im)) * 1e-12
        val re = if (kotlin.math.abs(n.re) < scale) 0.0 else n.re
        val im = if (kotlin.math.abs(n.im) < scale) 0.0 else n.im
        return if (im == 0.0) Real(re) else Cplx(re, im)
    }

    private fun linear(a: Ast): Boolean = when (a) {
        is Lit -> false
        is Ref -> a.name.startsWith("Mat") || a.name.startsWith("Vct")
        is Un -> linear(a.x)
        is Post -> linear(a.x)
        is Bin -> linear(a.a) || linear(a.b)
        is Call -> a.name in LINEAR_FUNCTIONS || a.args.any(::linear)
        is Eq -> true
    }

    private fun s(v: MV): Num = (v as? MV.S)?.v ?: throw DimensionError()

    private fun ev(a: Ast): MV {
        if (!linear(a)) return MV.S(scalar.eval(a))
        return when (a) {
            is Ref -> values[a.name] ?: throw MathError("Not defined: ${display(a.name)}")
            is Un -> if (a.op == "-") lin.scale(Q(-1), ev(a.x)) else throw MathError()
            is Post -> {
                val v = ev(a.x)
                when (a.op) {
                    "⁻¹" -> if (v is MV.S) MV.S(ops.div(ONE, v.v)) else lin.inverse(v)
                    "²" -> lin.power(v, Q(2))
                    "³" -> lin.power(v, Q(3))
                    else -> if (v is MV.S) MV.S(scalar.eval(Post(a.op, Lit(v.v, a.pos), a.pos))) else throw DimensionError()
                }
            }
            is Bin -> {
                val l = ev(a.a)
                val r = ev(a.b)
                when (a.op) {
                    "+" -> lin.add(l, r)
                    "-" -> lin.add(l, r, -1)
                    "×" -> lin.mul(l, r)
                    "÷" -> lin.div(l, r)
                    "^" -> lin.power(l, s(r))
                    else -> MV.S(scalar.eval(Bin(a.op, Lit(s(l), a.pos), Lit(s(r), a.pos), a.pos)))
                }
            }
            is Call -> call(a)
            else -> throw SyntaxError(a.pos)
        }
    }

    private fun call(c: Call): MV {
        val args = c.args.map(::ev)
        return when (c.name) {
            "frac" -> lin.div(args[0], args[1])
            "det" -> MV.S(lin.det(args[0]))
            "tr" -> MV.S(lin.trace(args[0]))
            "adj" -> lin.adjugate(args[0])
            "trn" -> lin.transpose(args[0])
            "trnH" -> lin.conjTranspose(args[0])
            "iden" -> {
                val d = s(args[0]).toDouble()
                if (!d.isFinite() || d != Math.rint(d) || d !in 1.0..4.0) throw DimensionError()
                lin.identity(d.toInt())
            }
            "rref" -> lin.rref(args[0])
            "rank" -> MV.S(lin.rank(args[0]))
            "dot" -> MV.S(lin.dot(args[0], args[1]))
            "cross" -> lin.cross(args[0], args[1])
            "angle" -> MV.S(real(env.angle.fromRad(lin.angleRad(args[0], args[1]))))
            "unitV" -> lin.unit(args[0])
            "norm" -> MV.S(lin.norm(args[0]))
            "abs" -> lin.abs(args[0]) { scalar.eval(Call("abs", listOf(Lit(it, 0)), 0)) }
            else -> {
                // A scalar function of linear-valued scalars, e.g. √(det(MatA)).
                val lits = args.map { Lit(s(it), c.pos) }
                MV.S(scalar.eval(Call(c.name, lits, c.pos)))
            }
        }
    }

    companion object {
        val LINEAR_FUNCTIONS = setOf("det", "tr", "adj", "trn", "trnH", "iden", "rref", "rank", "dot", "cross", "angle", "unitV", "norm")
        val MATRICES = listOf("MatA", "MatB", "MatC", "MatD")
        val VECTORS = listOf("VctA", "VctB", "VctC", "VctD")

        fun display(name: String) = when {
            name.startsWith("Mat") -> "Mat " + name.drop(3)
            name.startsWith("Vct") -> "Vct " + name.drop(3)
            else -> name
        }
    }
}
