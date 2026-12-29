package com.zpyin.tools.plugin.fx_991cw

import java.io.File
import javax.imageio.ImageIO

/**
 * Screens printed in the manual, used to check the display dot by dot. They are not part of the project:
 * the comparison runs only when the folder with the pictures is given with -Pfx.figures=<folder>.
 */
object Figures {
    /** Differences that are left, in dots: a few letters are drawn slightly differently from one picture to the next, and some pictures are cut or shifted. */
    private val KNOWN = mapOf(
        "advanced_calc07_disp02" to 8,
        "advanced_calc07_disp03" to 6,
        "advanced_calc07_disp04" to 6,
        "basic_calc02_disp03" to 31,
        "basic_calc02_disp04" to 22,
        "basic_calc06_disp12" to 12,
        "basic_calc06_disp15" to 12,
        "calc_apps03_disp01" to 6,
        "calc_apps04_disp01" to 8,
        "calc_apps04_disp02" to 670,
        "changing_calc06_disp01" to 102,
        "changing_calc06_disp02" to 122,
        "changing_calc06_disp03" to 102,
        "changing_calc06_disp04" to 65,
        "changing_calc06_disp05" to 54,
        "changing_calc06_disp06" to 72,
        "inputting02_disp08" to 12,
        "regist01_disp02" to 20,
        "regist01_disp03" to 33,
        "regist01_disp06" to 20,
        "regist01_disp07" to 15,
        "using_calc02_disp03" to 14,
        "using_calc02_disp06" to 14,
        "using_calc02_disp08" to 14,
        "using_calc04_disp06" to 121,
        "using_calc06_disp05" to 236,
        "using_calc07_disp01" to 4,
        "using_calc07_disp02" to 4,
        "using_calc08_disp06" to 6,
        "using_calc09_disp11" to 4,
    )

    private val dir = System.getProperty("fx.figures").orEmpty().let { if (it.isEmpty()) null else File(it) }
    val available get() = dir?.isDirectory == true

    /** The shades of the display area; [y0] is the picture row of the first dot row. */
    fun load(name: String, y0: Int = 24, x0: Int = 8): Array<IntArray> {
        val im = ImageIO.read(File(dir, "$name.png"))
        val rows = minOf(Lcd.H, (im.height - (if (im.height < 150) 4 else 0) - y0) / 2)
        return Array(rows) { y -> IntArray(Lcd.W) { x -> shade(im, minOf(x0 + 2 * x + 1, im.width - 1), y0 + 2 * y + 1) } }
    }

    fun whole(name: String) = ImageIO.read(File(dir, "$name.png")).height == 158

    fun strip(name: String): Array<IntArray> {
        val im = ImageIO.read(File(dir, "$name.png"))
        return Array(Lcd.STRIP_H) { y -> IntArray(Lcd.STRIP_W) { x -> shade(im, minOf(4 + 2 * x + 1, im.width - 1), 4 + 2 * y + 1) } }
    }

    /** Keeps our own display beside the figures, in a folder named "ours" if there is one. */
    fun keep(l: Lcd, name: String) {
        val to = File(dir, "ours"); if (!to.isDirectory) return
        val im = java.awt.image.BufferedImage(400, 158, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val c = intArrayOf(0xFFFFFF, 0xB0B0B0, 0x555555, 0)
        for (y in 0 until 158) for (x in 0 until 400) im.setRGB(x, y, 0xFFFFFF)
        for (y in 0 until Lcd.STRIP_H * 2) for (x in 0 until Lcd.STRIP_W * 2) im.setRGB(4 + x, 4 + y, c[l.strip[y / 2 * Lcd.STRIP_W + x / 2].toInt()])
        for (y in 0 until Lcd.H * 2) for (x in 0 until Lcd.W * 2) im.setRGB(8 + x, 24 + y, c[l[x / 2, y / 2].toInt()])
        ImageIO.write(im, "png", File(to, "${name.substringBefore('@').removeSuffix("%")}.png"))
    }

    private fun shade(im: java.awt.image.BufferedImage, x: Int, y: Int): Int {
        // getRGB would brighten the greys of a picture stored in grey.
        if (im.raster.numBands == 1 && im.colorModel !is java.awt.image.IndexColorModel) return shade(0xFF000000.toInt() or im.raster.getSample(x, y, 0) * 0x10101)
        return shade(im.getRGB(x, y))
    }

    private fun shade(argb: Int): Int {
        val a = argb ushr 24 and 255
        val g = ((argb shr 8 and 255) * a + 255 * (255 - a)) / 255
        return if (g < 30) 3 else if (g < 100) 2 else if (g < 200) 1 else 0
    }

    /** Differences as text: '+' drawn too much, '-' missing, '~' another shade. Empty when equal. */
    fun diff(l: Lcd, name: String, y0: Int = 24, rows: IntRange = 0..62): String {
        // With % only the results in the right half are compared.
        val x0 = if (name.endsWith("%")) 96 else 0
        // Pictures lower than a whole screen are cut somewhere below the indicators.
        val file = name.substringBefore('@').removeSuffix("%")
        val f = if (whole(file)) load(file, y0) else (4..26).flatMap { y -> listOf(8, 6).map { load(file, y, it) } }.minBy { g -> g.indices.sumOf { y -> (0 until Lcd.W).count { x -> x >= x0 && l[x, y].toInt() != g[y][x] } } }
        val sb = StringBuilder(); var n = 0
        for (y in f.indices) if (y in rows) {
            val line = StringBuilder(); var bad = false
            for (x in x0 until Lcd.W) {
                val a = l[x, y].toInt(); val b = f[y][x]
                line.append(if (a == b) (if (a == 0) '.' else '#') else { n++; bad = true; if (b == 0) '+' else if (a == 0) '-' else '~' })
            }
            if (bad) sb.append("%2d ".format(y)).append(line).append('\n')
        }
        return if (n <= (KNOWN[file] ?: 0)) "" else "$name: $n dots differ\n$sb"
    }
}

/** The indicators of [l] against those of the figure [name]. */
fun Figures.stripDiff(l: Lcd, name: String): String {
    if (!whole(name.substringBefore('@').removeSuffix("%"))) return ""
    val f = strip(name); val sb = StringBuilder(); var n = 0
    for (y in 0 until Lcd.STRIP_H) {
        val line = StringBuilder(); var bad = false
        for (x in 0 until Lcd.STRIP_W) {
            val a = l.strip[y * Lcd.STRIP_W + x].toInt(); val b = f[y][x]
            // The pictures blur the edges of the indicators, differently from one to the next.
            line.append(if (a == b || a in 1..2 || b in 1..2) (if (a == 0) '.' else '#') else { n++; bad = true; if (b == 0) '+' else '-' })
        }
        if (bad) sb.append("%2d ".format(y)).append(line).append('\n')
    }
    return if (n == 0) "" else "strip_$name: $n dots differ\n$sb"
}

/** Short notation for expressions: {f:1|2} fraction, {m:1|1|2} mixed, {s:2} √, {r:5|32} root, {p:3} power, ... */
fun expr(s: String): Row {
    var i = 0
    val kinds = mapOf('f' to Kind.FRAC, 'm' to Kind.MIXED, 's' to Kind.SQRT, 'r' to Kind.ROOT, 'p' to Kind.POW, 'l' to Kind.LOGB, 'a' to Kind.ABS, 'i' to Kind.INT, 'S' to Kind.SUM, 'd' to Kind.DERIV)
    val words = listOf("sin⁻¹(", "cos⁻¹(", "tan⁻¹(", "sinh(", "sin(", "cos(", "tan(", "log(", "ln(", "Pol(", "Rec(", "Abs(", "Rnd(", "RanInt#(", "Ran#", "Ans", "ⁿ√(", "√(", "^(", "∫(", "Σ(", "d/dχ(", "Conjg(", "Arg(", "ReP(", "ImP(", "⁻¹", "f(", "g(")
    fun row(): Row {
        val r = Row()
        while (i < s.length && s[i] != '|' && s[i] != '}') {
            if (s[i] == '{') {
                val k = kinds[s[i + 1]]!!; i += 3
                r.nodes += Tmpl(k, List(k.slots) { row().also { i++ } })
            } else if (s[i] == '~') { val e = s.indexOf(';', i); r.nodes += Tok(s.substring(i + 1, e)); i = e + 1 }
            else { val w = words.firstOrNull { s.startsWith(it, i) } ?: s[i].toString(); r.nodes += Tok(w); i += w.length }
        }
        return r
    }
    return row()
}
