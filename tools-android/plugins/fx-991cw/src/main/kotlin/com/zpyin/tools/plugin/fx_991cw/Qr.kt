package com.zpyin.tools.plugin.fx_991cw

/** QR codes of the two sizes the calculator offers: version 3 and version 11, both with error correction L. */
object Qr {
    /** The modules of [text], or null when it is too long for [version]. */
    fun make(text: String, version: Int): Array<BooleanArray>? {
        val big = version == 11
        val data = text.toByteArray(Charsets.UTF_8)
        val capacity = if (big) 324 else 55; val blocks = if (big) 4 else 1; val ec = if (big) 20 else 15
        val bits = ArrayList<Int>()
        fun put(v: Int, n: Int) { for (i in n - 1 downTo 0) bits += v shr i and 1 }
        put(4, 4); put(data.size, if (big) 16 else 8)
        data.forEach { put(it.toInt() and 255, 8) }
        if (bits.size > capacity * 8) return null
        put(0, minOf(4, capacity * 8 - bits.size))
        while (bits.size % 8 != 0) bits += 0
        var pad = 0xEC
        while (bits.size < capacity * 8) { put(pad, 8); pad = pad xor 0xEC xor 0x11 }
        val bytes = bits.chunked(8) { b -> b.fold(0) { a, x -> a * 2 + x } }
        val d = bytes.chunked(capacity / blocks); val e = d.map { correction(it, ec) }
        val all = ArrayList<Int>()
        for (i in 0 until capacity / blocks) d.forEach { all += it[i] }
        for (i in 0 until ec) e.forEach { all += it[i] }
        val n = 17 + 4 * version
        return (0..7).map { build(n, version, all, it) }.minBy(::penalty)
    }

    private val EXP = IntArray(512).also { var x = 1; for (i in 0 until 255) { it[i] = x; it[i + 255] = x; x = x shl 1; if (x > 255) x = x xor 0x11D } }
    private val LOG = IntArray(256).also { for (i in 0 until 255) it[EXP[i]] = i }
    private fun mul(a: Int, b: Int) = if (a == 0 || b == 0) 0 else EXP[LOG[a] + LOG[b]]

    private fun correction(d: List<Int>, n: Int): List<Int> {
        var g = listOf(1)
        for (i in 0 until n) g = List(g.size + 1) { k -> (g.getOrElse(k) { 0 }) xor mul(g.getOrElse(k - 1) { 0 }, EXP[i]) }
        val r = (d + List(n) { 0 }).toMutableList()
        for (i in d.indices) { val c = r[i]; if (c != 0) for (k in g.indices) r[i + k] = r[i + k] xor mul(g[k], c) }
        return r.takeLast(n)
    }

    private fun build(n: Int, version: Int, data: List<Int>, mask: Int): Array<BooleanArray> {
        val m = Array(n) { BooleanArray(n) }; val fixed = Array(n) { BooleanArray(n) }
        fun set(r: Int, c: Int, v: Boolean) { if (r in 0 until n && c in 0 until n) { m[r][c] = v; fixed[r][c] = true } }
        for ((r, c) in listOf(0 to 0, 0 to n - 7, n - 7 to 0)) for (i in -1..7) for (j in -1..7) {
            val q = maxOf(Math.abs(i - 3), Math.abs(j - 3)); set(r + i, c + j, q != 2 && q != 4)
        }
        val a = if (version == 11) listOf(6, 30, 54) else listOf(6, 22)
        for (r in a) for (c in a) if (!fixed[r][c]) for (i in -2..2) for (j in -2..2) set(r + i, c + j, maxOf(Math.abs(i), Math.abs(j)) != 1)
        for (i in 8 until n - 8) { set(6, i, i % 2 == 0); set(i, 6, i % 2 == 0) }
        var f = 1 shl 3 or mask; var rest = f
        repeat(10) { rest = rest shl 1 xor (if (rest shr 9 and 1 == 1) 0x537 else 0) }
        f = (f shl 10 or (rest and 0x3FF)) xor 0x5412
        for (i in 0 until 15) {
            val b = f shr i and 1 == 1
            when { i < 6 -> set(i, 8, b); i < 8 -> set(i + 1, 8, b); i == 8 -> set(8, 7, b); else -> set(8, 14 - i, b) }
            if (i < 8) set(8, n - 1 - i, b) else set(n - 15 + i, 8, b)
        }
        set(n - 8, 8, true)
        if (version >= 7) {
            var q = version; repeat(12) { q = q shl 1 xor (if (q shr 11 and 1 == 1) 0x1F25 else 0) }
            val v = version shl 12 or (q and 0xFFF)
            for (i in 0 until 18) { val b = v shr i and 1 == 1; set(i / 3, n - 11 + i % 3, b); set(n - 11 + i % 3, i / 3, b) }
        }
        var k = 0; var up = true; var c = n - 1
        while (c > 0) {
            if (c == 6) c--
            for (s in 0 until n) {
                val r = if (up) n - 1 - s else s
                for (x in c downTo c - 1) if (!fixed[r][x]) {
                    val b = k < data.size * 8 && data[k / 8] shr (7 - k % 8) and 1 == 1; k++
                    val flip = when (mask) {
                        0 -> (r + x) % 2; 1 -> r % 2; 2 -> x % 3; 3 -> (r + x) % 3; 4 -> (r / 2 + x / 3) % 2
                        5 -> r * x % 2 + r * x % 3; 6 -> (r * x % 2 + r * x % 3) % 2; else -> ((r + x) % 2 + r * x % 3) % 2
                    } == 0
                    m[r][x] = b != flip
                }
            }
            up = !up; c -= 2
        }
        return m
    }

    private fun penalty(m: Array<BooleanArray>): Int {
        val n = m.size; var p = 0
        for (t in 0..1) for (r in 0 until n) {
            var run = 0; var last = false
            for (c in 0 until n) { val v = if (t == 0) m[r][c] else m[c][r]; if (c > 0 && v == last) run++ else run = 1; last = v; if (run == 5) p += 3 else if (run > 5) p++ }
        }
        for (r in 0 until n - 1) for (c in 0 until n - 1) if (m[r][c] == m[r + 1][c] && m[r][c] == m[r][c + 1] && m[r][c] == m[r + 1][c + 1]) p += 3
        return p + 10 * (Math.abs(m.sumOf { r -> r.count { it } } * 20 - n * n * 10) / (n * n))
    }
}
