package com.zpyin.tools.plugin.fx_991cnx

/** Arithmetic on values: numbers, matrices and vectors. */
object Ops {
    private fun dim(): Nothing = throw CalcError(Err.DIMENSION)

    fun add(a: Val, b: Val, minus: Boolean): Val {
        if (a is Mat || b is Mat) {
            if (a !is Mat || b !is Mat) throw CalcError(Err.ARGUMENT)
            if (a.rows != b.rows || a.cols != b.cols || a.vector != b.vector) dim()
            return Mat(a.rows, a.cols, a.a.indices.map { if (minus) a.a[it] - b.a[it] else a.a[it] + b.a[it] }, a.vector)
        }
        return NumV(if (minus) a.num() - b.num() else a.num() + b.num())
    }

    private fun scale(m: Mat, k: Real) = Mat(m.rows, m.cols, m.a.map { it * k }, m.vector)

    fun mul(a: Val, b: Val): Val = when {
        a is Mat && b is Mat && a.vector && b.vector -> cross(a, b)
        a is Mat && b is Mat -> product(a, b)
        a is Mat -> scale(a, b.real())
        b is Mat -> scale(b, a.real())
        else -> NumV(a.num() * b.num())
    }

    fun div(a: Val, b: Val): Val = when {
        b is Mat -> throw CalcError(Err.ARGUMENT)
        a is Mat -> { val k = b.real(); Mat(a.rows, a.cols, a.a.map { it / k }, a.vector) }
        else -> NumV(a.num() / b.num())
    }

    fun neg(a: Val): Val = if (a is Mat) scale(a, Real.of(-1)) else NumV(-a.num())

    private fun product(a: Mat, b: Mat): Mat {
        if (a.cols != b.rows) dim()
        return Mat(a.rows, b.cols, List(a.rows * b.cols) { k ->
            (0 until a.cols).fold(Real.ZERO) { s, j -> s + a[k / b.cols, j] * b[j, k % b.cols] }
        })
    }

    private fun cross(a: Mat, b: Mat): Mat {
        if (a.rows != b.rows) dim()
        fun v(m: Mat, i: Int) = if (i < m.rows) m.a[i] else Real.ZERO
        return Mat(3, 1, List(3) { i -> val j = (i + 1) % 3; val k = (i + 2) % 3; v(a, j) * v(b, k) - v(a, k) * v(b, j) }, true)
    }

    fun dot(a: Val, b: Val): Val = NumV(Num(dotR(a, b)))
    private fun dotR(a: Val, b: Val): Real {
        if (a !is Mat || b !is Mat || !a.vector || !b.vector) throw CalcError(Err.ARGUMENT)
        if (a.rows != b.rows) dim()
        return a.a.indices.fold(Real.ZERO) { s, i -> s + a.a[i] * b.a[i] }
    }

    fun abs(a: Val): Val = when {
        a is Mat && a.vector -> NumV(Num(Fn.sqrt(dotR(a, a))))
        a is Mat -> Mat(a.rows, a.cols, a.a.map { it.abs() })
        // Of a sum with roots only the decimal value is given.
        else -> Fn.abs(a.num()).let { NumV(Num(if ((it.ex?.terms?.size ?: 0) > 1) Real.approx(it.v) else it)) }
    }

    fun pow(a: Val, n: Num): Val {
        if (a !is Mat) return NumV(Fn.pow(a.num(), n).let { if (n.isReal && n.re.int == null && it.re.ex != null && it.re.rat == null) Num(Real.approx(it.re.v)) else it })
        if (a.vector) throw CalcError(Err.ARGUMENT)
        val k = (if (n.isReal) n.re.int else null)?.takeIf { it.bitLength() < 31 }?.toInt()
        if (a.rows != a.cols) dim()
        return when (k) {
            -1 -> inverse(a)
            2 -> product(a, a)
            3 -> product(product(a, a), a)
            else -> throw CalcError(Err.ARGUMENT)
        }
    }

    /** Gauss-Jordan elimination of [m] in place; returns the determinant of the left square part. */
    private fun eliminate(m: Array<Array<Real>>, n: Int): Real {
        var det = Real.ONE
        for (c in 0 until n) {
            val p = (c until n).maxByOrNull { m[it][c].abs().toDouble() }!!
            if (m[p][c].isZero) return Real.ZERO
            if (p != c) { val t = m[p]; m[p] = m[c]; m[c] = t; det = -det }
            val k = m[c][c]
            det *= k
            m[c] = Array(m[c].size) { m[c][it] / k }
            for (r in m.indices) if (r != c && !m[r][c].isZero) { val f = m[r][c]; m[r] = Array(m[r].size) { m[r][it] - m[c][it] * f } }
        }
        return det
    }

    fun det(a: Mat): Real { if (a.rows != a.cols) dim(); return eliminate(Array(a.rows) { r -> Array(a.cols) { a[r, it] } }, a.rows) }

    fun inverse(a: Mat): Mat {
        val n = a.rows
        val m = Array(n) { r -> Array(2 * n) { if (it < n) a[r, it] else if (it - n == r) Real.ONE else Real.ZERO } }
        if (eliminate(m, n).isZero) throw CalcError(Err.MATH)
        return Mat(n, n, List(n * n) { m[it / n][n + it % n] })
    }

    sealed interface Linear { class One(val x: List<Real>) : Linear; data object None : Linear; data object Many : Linear }

    /** Solves the linear system whose rows are coefficients followed by the right-hand side. */
    fun solve(rows: List<List<Real>>): Linear {
        val n = rows.size
        val m = rows.map { it.toMutableList() }.toMutableList()
        var r = 0
        for (c in 0 until n) {
            val p = (r until n).filter { !m[it][c].isZero }.maxByOrNull { m[it][c].abs().toDouble() } ?: continue
            val t = m[p]; m[p] = m[r]; m[r] = t
            val k = m[r][c]
            for (j in 0..n) m[r][j] = m[r][j] / k
            for (i in 0 until n) if (i != r && !m[i][c].isZero) { val f = m[i][c]; for (j in 0..n) m[i][j] = m[i][j] - m[r][j] * f }
            r++
        }
        if (r == n) return Linear.One(m.map { it[n] })
        return if ((r until n).any { !m[it][n].isZero }) Linear.None else Linear.Many
    }

    fun matrixCall(id: String, v: List<Val>, e: Env): Val? {
        fun mat(k: Int, vector: Boolean): Mat { val m = v[k] as? Mat; if (m == null || m.vector != vector) throw CalcError(Err.ARGUMENT); return m }
        fun arity(n: Int) { if (v.size != n) throw CalcError(Err.SYNTAX) }
        return when (id) {
            "Det(" -> { arity(1); NumV(Num(det(mat(0, false)))) }
            "Trn(" -> { arity(1); val m = mat(0, false); Mat(m.cols, m.rows, List(m.a.size) { m[it % m.rows, it / m.rows] }) }
            "Identity(" -> {
                arity(1)
                val n = v[0].real().int?.takeIf { it.signum() > 0 && it.bitLength() < 4 }?.toInt()
                if (n == null || n > 4) throw CalcError(Err.ARGUMENT)
                Mat(n, n, List(n * n) { if (it / n == it % n) Real.ONE else Real.ZERO })
            }
            "Angle(" -> {
                arity(2)
                val a = mat(0, true); val b = mat(1, true)
                NumV(Num(Fn.acos(dotR(a, b) / (Fn.sqrt(dotR(a, a)) * Fn.sqrt(dotR(b, b))), e.angle)))
            }
            "UnitV(" -> { arity(1); val a = mat(0, true); val l = Fn.sqrt(dotR(a, a)); Mat(a.rows, 1, a.a.map { (it / l).plain() }, true) }
            else -> null
        }
    }
}
