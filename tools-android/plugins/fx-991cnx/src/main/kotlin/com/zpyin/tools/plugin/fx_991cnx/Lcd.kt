package com.zpyin.tools.plugin.fx_991cnx

/** The display: 192 x 63 dots in four shades, plus the strip of indicators above them. */
class Lcd {
    val dots = ByteArray(W * H)
    val strip = ByteArray(STRIP_W * STRIP_H)

    fun clear() { dots.fill(WHITE); strip.fill(WHITE) }
    operator fun get(x: Int, y: Int): Byte = dots[y * W + x]
    fun set(x: Int, y: Int, c: Byte) { if (x in clipL until clipR && y in clipT until clipB) dots[y * W + x] = c }

    var clipL = 0; var clipR = W; var clipT = 0; var clipB = H
    inline fun clip(l: Int, t: Int, r: Int, b: Int, f: () -> Unit) {
        val o = intArrayOf(clipL, clipT, clipR, clipB)
        clipL = maxOf(l, o[0]); clipT = maxOf(t, o[1]); clipR = minOf(r, o[2]); clipB = minOf(b, o[3])
        f()
        clipL = o[0]; clipT = o[1]; clipR = o[2]; clipB = o[3]
    }

    fun rect(x: Int, y: Int, w: Int, h: Int, c: Byte = BLACK) { for (j in y until y + h) for (i in x until x + w) set(i, j, c) }

    /** Draws [rows] as dots of colour [c]; the highest of [width] bits is the leftmost dot. */
    fun bits(rows: IntArray, width: Int, x: Int, y: Int, c: Byte = BLACK) {
        for (j in rows.indices) for (i in 0 until width) if (rows[j] shr (width - 1 - i) and 1 == 1) set(x + i, y + j, c)
    }

    /** Draws a picture made of # (black), O (dark), o (light) and blanks. */
    fun picture(p: Array<String>, x: Int, y: Int) {
        for (j in p.indices) for (i in p[j].indices) shade(p[j][i])?.let { set(x + i, y + j, it) }
    }

    fun stripPicture(p: Array<String>, x: Int, y: Int) {
        for (j in p.indices) for (i in p[j].indices) shade(p[j][i])?.let { strip[(y + j) * STRIP_W + x + i] = it }
    }

    private fun shade(c: Char): Byte? = when (c) { '#' -> BLACK; 'O' -> DARK; 'o' -> LIGHT; '_' -> WHITE; else -> null }

    /** Text in [font] whose cells start at ([x], [y]); Chinese characters have a font of their own beside the big one. */
    fun text(s: String, x: Int, y: Int, font: Glyphs.Font = Glyphs.BIG, c: Byte = BLACK) {
        val big = font === Glyphs.BIG
        var cx = x
        for (ch in s) {
            val han = if (big) Glyphs.HAN[ch] else null
            if (han != null) { bits(han, 12, cx, y, c); cx += 12; continue }
            font[ch]?.let { bits(it, font.width, cx, if (big) y - 1 else y, c) }
            cx += font.width
        }
    }
    fun width(s: String) = s.sumOf { if (Glyphs.HAN[it] != null) 12 else 11 }

    fun invert(x: Int, y: Int, w: Int, h: Int) {
        for (j in maxOf(y, 0) until minOf(y + h, H)) for (i in maxOf(x, 0) until minOf(x + w, W)) {
            val k = j * W + i
            dots[k] = when (dots[k]) { WHITE -> BLACK; BLACK -> WHITE; else -> dots[k] }
        }
    }

    companion object {
        const val W = 192; const val H = 63
        const val STRIP_W = 196; const val STRIP_H = 10
        const val WHITE: Byte = 0; const val LIGHT: Byte = 1; const val DARK: Byte = 2; const val BLACK: Byte = 3
    }
}
