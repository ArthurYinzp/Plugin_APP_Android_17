package com.zpyin.tools.plugin.fx_991cnx

import java.io.File

/**
 * Displays read from tutorials, one text file of 74 rows each, used to check ours dot by dot. They are not part of the
 * project: the comparison runs only when their folder is given with -Pfx.figures=<folder>.
 */
object Figures {
    /** Differences that are left, in dots. */
    private val KNOWN = mapOf(
        "p06_15" to 400, "p06_18" to 40, // The tutorial prints one digit less of this solution.
        "p06_40" to 130, // A photograph of another size.
        "d043_01" to 700, // Two displays pasted together.
    )
    /** Indicators that the pictures show from calculations made before. */
    private val EARLIER = setOf("d031_01")
    private val dir = System.getProperty("fx.figures").orEmpty().let { if (it.isEmpty()) null else File(it) }
    val available get() = dir?.isDirectory == true

    /** The display and the indicators of [l] on one field, 74 rows of 200. */
    private fun whole(l: Lcd) = Array(74) { y -> BooleanArray(200) { x ->
        y < Lcd.STRIP_H && x in 2 until 2 + Lcd.STRIP_W && l.strip[y * Lcd.STRIP_W + x - 2] >= 2 || y in 10 until 10 + Lcd.H && x in 4 until 4 + Lcd.W && l[x - 4, y - 10] >= 1
    } }

    /** Differences as text: '+' drawn too much, '-' missing. The pictures may be moved by a dot or two, the indicators apart from the rest. */
    fun diff(l: Lcd, name: String): String {
        val f = File(dir, "$name.txt").readLines(); val o = whole(l)
        File(dir, "ours").takeIf { it.isDirectory }?.let { d -> File(d, "$name.txt").writeText(o.joinToString("\n") { r -> r.joinToString("") { if (it) "#" else "." } }) }
        fun at(x: Int, y: Int) = f.getOrNull(y)?.getOrNull(x) == '#'
        // The indicators are blurred in the pictures: a dot counts as equal when the other side has one beside it.
        fun near(fx: Int, fy: Int, x: Int, y: Int, a: Boolean) = (-1..1).any { i -> (-1..1).any { j -> if (a) at(fx + i, fy + j) else o.getOrNull(y + j)?.getOrNull(x + i) == true } }
        // The pictures of the detailed tutorial are scaled, so that columns may lie one dot off.
        val traced = name.startsWith("d")
        val out = StringBuilder(); var n = 0
        for (rows in listOf(1..9, 10..71)) {
            var best = Int.MAX_VALUE; var text = ""
            for (dy in -2..2) for (dx in -3..3) {
                var bad = 0; val sb = StringBuilder()
                for (y in rows) {
                    val line = StringBuilder(); var differs = false
                    for (x in 4 until 196) {
                        val a = o[y][x]; val b = if (rows.first == 1 && a != at(x + dx, y + dy) && near(x + dx, y + dy, x, y, a)) a else at(x + dx, y + dy)
                        line.append(if (a == b || traced && (-1..1).any { at(x + dx + it, y + dy) == a } && (-1..1).any { (x + it in 4..195 && o[y][x + it]) == b }) (if (a) '#' else '.') else { bad++; differs = true; if (a) '+' else '-' })
                    }
                    if (differs) sb.append("%2d ".format(y - 10)).append(line).append('\n')
                }
                if (bad < best) { best = bad; text = "shift $dx,$dy\n$sb" }
            }
            if (best > (if (rows.first == 1) (if (name in EARLIER) 20 else 7) else KNOWN[name] ?: if (traced) 4 else 0)) { n += best; out.append(text) }
        }
        return if (n == 0) "" else "== $name: $n dots differ\n$out"
    }
}
