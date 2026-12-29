package com.zpyin.tools.plugin.fx_991cw

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface

/** Where a key lies on the case; the case is [Case.W] x [Case.H] units. */
class Place(val key: Key, val x: Float, val y: Float, val r: Float, /** Half the height; larger than [r] only for the halves of the page key. */ val top: Float = r, val bottom: Float = r)

/** Paints the calculator: case, legends and keys, measured on photographs of the real one. */
object Case {
    const val W = 890f
    const val H = 1876f
    /** The display with its margins, 200 x 79 dots. */
    val SCREEN = RectF(90f, 277f, 802f, 560f)

    /** The names on the case. They belong to their owner; empty strings leave the case unmarked. */
    private const val MAKER = "CASIO"
    private const val MODEL = "fx-991CW"
    private const val SERIES = "CLASSWIZ"

    private const val GOLD = 0xFFD8B45C.toInt()
    private const val INK = 0xFFEDEFEE.toInt()
    private const val LEGEND = 0xFFD6D8D7.toInt()
    private const val ENGRAVED = 0xFF0C0D0D.toInt()

    private val cols = floatArrayOf(116f, 248f, 379f, 512f, 644f, 776f)
    private val wide = floatArrayOf(123f, 284f, 446f, 607f, 769f)
    private const val S = 43f
    private const val B = 55f

    val PLACES: List<Place> = buildList {
        add(Place(Key.ON, cols[0], 726f, 34f)); add(Place(Key.HOME, cols[1], 734f, S))
        add(Place(Key.SETTINGS, cols[0], 850f, S)); add(Place(Key.BACK, cols[1], 850f, S))
        add(Place(Key.UP, cols[3], 734f, S)); add(Place(Key.LEFT, cols[2], 850f, S)); add(Place(Key.OK, cols[3], 850f, S))
        add(Place(Key.RIGHT, cols[4], 850f, S)); add(Place(Key.DOWN, cols[3], 966f, S))
        add(Place(Key.PAGE_UP, cols[5], 734f, S, 44f, 56f)); add(Place(Key.PAGE_DOWN, cols[5], 846f, S, 56f, 44f))
        fun row(y: Float, at: FloatArray, r: Float, vararg k: Key?) = k.forEachIndexed { i, key -> key?.let { add(Place(it, at[i], y, r)) } }
        row(988f, cols, S, Key.SHIFT, Key.VARIABLE, Key.FUNCTION, null, Key.CATALOG, Key.TOOLS)
        row(1104f, cols, S, Key.X, Key.FRAC, Key.ROOT, Key.POWER, Key.SQUARE, Key.LOGB)
        row(1219f, cols, S, Key.ANS, Key.SIN, Key.COS, Key.TAN, Key.OPEN, Key.CLOSE)
        row(1349f, wide, B, Key.D7, Key.D8, Key.D9, Key.DEL, Key.AC)
        row(1485f, wide, B, Key.D4, Key.D5, Key.D6, Key.TIMES, Key.DIVIDE)
        row(1620f, wide, B, Key.D1, Key.D2, Key.D3, Key.PLUS, Key.MINUS)
        row(1755f, wide, B, Key.D0, Key.DOT, Key.EXP, Key.FORMAT, Key.EXE)
    }

    /** The key under a finger: the one whose edge is nearest, if it is near enough. */
    fun hit(x: Float, y: Float): Place? = PLACES.map { p ->
        val dy = if (p.top != p.bottom) (if (y < p.y) maxOf(0f, p.y - y - (p.top - p.r)) else maxOf(0f, y - p.y - (p.bottom - p.r))) else kotlin.math.abs(y - p.y)
        p to kotlin.math.hypot(x - p.x, dy) - p.r
    }.minBy { it.second }.takeIf { it.second < 26f }?.first

    // --- text --------------------------------------------------------------------------------------------------

    private val narrow = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val black = Typeface.create("sans-serif-black", Typeface.NORMAL)
    private val italic = Typeface.create(Typeface.SERIF, Typeface.BOLD_ITALIC)
    private val slanted = Typeface.create(Typeface.SERIF, Typeface.ITALIC)

    private fun Canvas.word(s: String, x: Float, y: Float, size: Float, color: Int, face: Typeface = narrow, stretch: Float = 1f, spacing: Float = 0f, align: Paint.Align = Paint.Align.CENTER) =
        drawText(s, x, y, Paint(Paint.ANTI_ALIAS_FLAG).also { it.typeface = face; it.textSize = size; it.color = color; it.textScaleX = stretch; it.letterSpacing = spacing; it.textAlign = align })
    private fun width(s: String, size: Float, face: Typeface = narrow) = Paint().also { it.typeface = face; it.textSize = size }.measureText(s)
    private fun fill(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = c }
    private fun pen(c: Int, w: Float) = fill(c).also { it.style = Paint.Style.STROKE; it.strokeWidth = w; it.strokeCap = Paint.Cap.ROUND; it.strokeJoin = Paint.Join.ROUND }
    private fun Canvas.lines(p: Paint, vararg v: Float) = drawPath(Path().also { it.moveTo(v[0], v[1]); for (i in 2 until v.size step 2) it.lineTo(v[i], v[i + 1]) }, p)
    private fun Canvas.open(x: Float, y: Float, w: Float, h: Float, c: Int, s: Float = 3.4f) = drawRect(x + s / 2, y + s / 2, x + w - s / 2, y + h - s / 2, pen(c, s).also { it.strokeJoin = Paint.Join.MITER })
    private fun Canvas.solid(x: Float, y: Float, w: Float, h: Float, c: Int) = drawRect(x, y, x + w, y + h, fill(c))

    // --- case --------------------------------------------------------------------------------------------------

    /** Everything that never moves. */
    fun body(c: Canvas) {
        val outer = RectF(0f, 0f, W, H)
        c.drawRoundRect(outer, 92f, 92f, fill(0xFF111212.toInt()))
        c.drawRoundRect(RectF(3f, 3f, W - 3, H - 3), 90f, 90f, pen(0xFF2E3030.toInt(), 3f))
        val face = RectF(27f, 24f, W - 27, H - 27)
        c.drawRoundRect(face, 72f, 72f, fill(0).also { it.color = -1; it.shader = LinearGradient(0f, 24f, 0f, H, intArrayOf(0xFF333535.toInt(), 0xFF292A2B.toInt(), 0xFF252627.toInt()), floatArrayOf(0f, .12f, 1f), Shader.TileMode.CLAMP) })
        c.drawRoundRect(face, 72f, 72f, pen(0xFF050505.toInt(), 4f))
        c.word(MAKER, 96f, 146f, 43f, INK, black, 1.42f, align = Paint.Align.LEFT)
        c.word(MODEL, 98f, 198f, 27f, INK, medium, 1.12f, .03f, Paint.Align.LEFT)
        // solar panel
        val sun = RectF(400f, 51f, 794f, 224f)
        c.drawRoundRect(sun, 20f, 20f, fill(-1).also { it.shader = LinearGradient(400f, 51f, 794f, 224f, 0xFF35211F.toInt(), 0xFF241513.toInt(), Shader.TileMode.CLAMP) })
        c.drawRoundRect(sun, 20f, 20f, pen(0xFF0D0D0D.toInt(), 4f))
        // display window
        val frame = RectF(67f, 260f, 826f, 624f)
        c.drawRoundRect(frame, 26f, 26f, fill(0xFF1E1F20.toInt()))
        c.drawRoundRect(frame, 26f, 26f, pen(0xFF151616.toInt(), 3f))
        c.drawRoundRect(RectF(SCREEN).also { it.inset(-5f, -5f) }, 14f, 14f, fill(0xFF0A0B0B.toInt()))
        c.word(SERIES, 785f, 608f, 33f, LEGEND, Typeface.create("sans-serif", Typeface.NORMAL), .92f, .2f, Paint.Align.RIGHT)
        // the plate below the cursor keys
        val x = cols[3]; val y = 850f
        val plate = Path().also {
            it.addRoundRect(RectF(x - 40, y - 116, x + 40, y + 116), 14f, 14f, Path.Direction.CW)
            it.op(Path().also { h -> h.addRoundRect(RectF(x - 132, y - 37, x + 132, y + 37), 14f, 14f, Path.Direction.CW) }, Path.Op.UNION)
        }
        c.drawPath(plate, fill(0xFF141515.toInt()))
        // legends above keys
        c.word("ON", cols[0], 677f, 28f, LEGEND); c.word("HOME", cols[1], 677f, 28f, LEGEND)
        c.word("SETTINGS", cols[0], 793f, 28f, LEGEND)
        c.word("SHIFT", cols[0], 932f, 28f, GOLD); c.word("VARIABLE", cols[1], 932f, 28f, LEGEND); c.word("FUNCTION", cols[2], 932f, 28f, LEGEND)
        c.word("CATALOG", cols[4], 932f, 28f, LEGEND); c.word("TOOLS", cols[5], 932f, 28f, LEGEND)
        for (p in PLACES) second(c, p)
        for (p in PLACES) key(c, p, false)
    }

    /** The golden SHIFT legend at the upper left of a key and the hook that leads to it. */
    private fun second(c: Canvas, p: Place) {
        if (p.key.second.isEmpty()) return
        val big = p.r > 50
        val hx = p.x - (if (big) 59f else 51f)
        val hy = p.y - (if (big) 47f else 36f)
        c.lines(pen(GOLD, 2.6f).also { it.strokeCap = Paint.Cap.BUTT; it.strokeJoin = Paint.Join.MITER }, hx, hy, hx, hy + 20, hx + 11, hy + 20)
        val y = hy - 8
        val s = 27f
        when (p.key) {
            Key.FRAC -> { c.solid(hx - 27, y - 14, 14f, 9f, GOLD); fraction(c, hx + 2, y - 10, .62f, GOLD) }
            Key.ROOT -> { c.solid(hx - 21, y - 25, 9f, 9f, GOLD); radical(c, hx, y - 9, .66f, GOLD, false) }
            Key.POWER -> { c.solid(hx - 19, y - 13, 14f, 14f, GOLD); c.word("−1", hx + 8, y - 9, 19f, GOLD) }
            Key.SIN, Key.COS, Key.TAN -> {
                val t = p.key.face; val w = width(t, s)
                c.word(t, hx - 14, y, s, GOLD); c.word("−1", hx - 14 + w / 2 + 11, y - 10, 19f, GOLD)
            }
            Key.D7 -> c.word("π", hx - 2, y, 32f, GOLD, italic)
            Key.D8, Key.D9, Key.D0, Key.DOT, Key.EXP -> c.word(p.key.second, hx - 2, y, 32f, GOLD, italic)
            Key.PLUS -> {
                c.drawCircle(hx - 22, y - 9, 4.5f, pen(GOLD, 3.2f))
                for (i in intArrayOf(-3, 12, 20)) c.lines(pen(GOLD, 4.4f), hx + i + 1, y - 13, hx + i - 1.5f, y - 6)
            }
            Key.CLOSE -> c.lines(pen(GOLD, 5f), hx + .5f, y - 13, hx - 2.5f, y - 5)
            Key.MINUS -> c.word("(−)", hx, y, s, GOLD)
            Key.EXE -> c.word("≈", hx, y, 34f, GOLD)
            Key.OPEN -> c.word("=", hx, y, 34f, GOLD)
            else -> c.word(p.key.second, if (p.key.second.length > 1) hx else hx - 2, y, s, GOLD)
        }
    }

    // --- keys --------------------------------------------------------------------------------------------------

    /** One key; the two halves of the page key are drawn together. */
    fun key(c: Canvas, p: Place, down: Boolean) {
        if (p.key == Key.PAGE_DOWN) { if (down) key(c, PLACES.first { it.key == Key.PAGE_UP }, true); return }
        val shape = if (p.key == Key.PAGE_UP) RectF(p.x - p.r, 690f, p.x + p.r, 890f) else RectF(p.x - p.r, p.y - p.r, p.x + p.r, p.y + p.r)
        // the hole in the case
        c.drawRoundRect(RectF(shape).also { it.inset(-4.5f, -4.5f) }, p.r + 5, p.r + 5, fill(0xFF0B0B0C.toInt()))
        c.save()
        if (down) c.scale(.96f, .96f, shape.centerX(), shape.centerY())
        val (light, dark) = when {
            p.key == Key.SHIFT -> 0xFFE3D3A4.toInt() to 0xFFA48F55.toInt()
            p.y < 980f -> 0xFF313334.toInt() to 0xFF1D1E1F.toInt()
            else -> 0xFF5B5F60.toInt() to 0xFF434748.toInt()
        }
        c.drawRoundRect(shape, p.r, p.r, fill(-1).also { it.shader = LinearGradient(shape.left, shape.top, shape.right, shape.bottom, light, dark, Shader.TileMode.CLAMP) })
        if (p.key != Key.SHIFT) c.drawRoundRect(RectF(shape).also { it.inset(2f, 2f) }, p.r, p.r, pen(if (p.y < 980f) 0xFF3C3E3F.toInt() else 0xFF6B6F70.toInt(), 1.6f))
        face(c, p)
        if (down) c.drawRoundRect(shape, p.r, p.r, fill(0x55000000))
        c.restore()
    }

    private fun face(c: Canvas, p: Place) {
        val x = p.x; val y = p.y
        val e = pen(ENGRAVED, 4.5f)
        fun letters(s: String, size: Float, face: Typeface = narrow, stretch: Float = 1f, dy: Float = .36f) = c.word(s, x, y + size * dy, size, INK, face, stretch)
        when (p.key) {
            Key.ON -> c.lines(pen(ENGRAVED, 9f), x, y - 27, x, y - 17)
            Key.HOME -> c.drawPath(Path().also { it.moveTo(x - 19, y - 3); it.lineTo(x, y - 20); it.lineTo(x + 19, y - 3); it.lineTo(x + 13, y - 3); it.lineTo(x + 13, y + 15); it.lineTo(x - 13, y + 15); it.lineTo(x - 13, y - 3); it.close() }, e)
            Key.SETTINGS -> for ((i, k) in floatArrayOf(8f, -7f, 8f).withIndex()) { val yy = y - 14 + 14 * i; c.lines(e, x - 21, yy, x + 21, yy); c.drawCircle(x + k, yy, 5f, fill(ENGRAVED)) }
            Key.BACK -> {
                c.drawPath(Path().also { it.moveTo(x - 17, y - 7); it.lineTo(x + 8, y - 7); it.cubicTo(x + 25, y - 7, x + 25, y + 14, x + 8, y + 14); it.lineTo(x - 10, y + 14) }, e)
                c.drawPath(Path().also { it.moveTo(x - 24, y - 7); it.lineTo(x - 9, y - 17); it.lineTo(x - 9, y + 3); it.close() }, fill(ENGRAVED))
            }
            Key.UP -> c.lines(e, x - 11, y + 9, x, y - 12, x + 11, y + 9)
            Key.DOWN -> c.lines(e, x - 11, y - 9, x, y + 12, x + 11, y - 9)
            Key.LEFT -> c.lines(e, x + 10, y - 12, x - 12, y, x + 10, y + 12)
            Key.RIGHT -> c.lines(e, x - 10, y - 12, x + 12, y, x - 10, y + 12)
            Key.OK -> c.word("OK", x, y + 14, 39f, ENGRAVED, medium, .95f)
            Key.PAGE_UP -> {
                for (i in 0..1) c.lines(e, x - 19, y + 4 + 15 * i, x, y - 14 + 15 * i, x + 19, y + 4 + 15 * i)
                for (i in 0..1) c.lines(e, x - 19, y + 97 + 15 * i, x, y + 115 + 15 * i, x + 19, y + 97 + 15 * i)
            }
            Key.SHIFT -> c.drawPath(Path().also { it.moveTo(x, y - 25); it.lineTo(x + 17, y - 5); it.lineTo(x + 8, y - 5); it.lineTo(x + 8, y + 23); it.lineTo(x - 8, y + 23); it.lineTo(x - 8, y - 5); it.lineTo(x - 17, y - 5); it.close() }, pen(0xFF8D7638.toInt(), 3.4f))
            Key.VARIABLE -> {
                val w = pen(INK, 3f)
                c.lines(w, x - 10, y - 16, x - 5, y - 16); c.lines(w, x + 2, y - 16, x + 29, y - 16, x + 29, y + 17, x + 2, y + 17); c.lines(w, x - 10, y + 17, x - 5, y + 17)
                c.word("x", x + 10, y + 9, 36f, INK, slanted)
                c.lines(w, x - 30, y - 6, x - 12, y - 6); c.lines(w, x - 17, y - 11, x - 12, y - 6, x - 17, y - 1)
                c.lines(w, x - 12, y + 6, x - 30, y + 6); c.lines(w, x - 25, y + 1, x - 30, y + 6, x - 25, y + 11)
            }
            Key.FUNCTION -> { c.word("f", x - 20, y + 13, 42f, INK, medium); c.word("(", x - 7, y + 12, 31f, INK, medium); c.word("x", x + 7, y + 11, 33f, INK, slanted); c.word(")", x + 22, y + 12, 31f, INK, medium) }
            Key.CATALOG -> {
                val w = pen(INK, 3.6f)
                c.drawPath(Path().also { it.moveTo(x, y - 9); it.lineTo(x - 24, y - 17); it.lineTo(x - 24, y + 10); it.lineTo(x, y + 18); it.lineTo(x + 24, y + 10); it.lineTo(x + 24, y - 17); it.close(); it.moveTo(x, y - 9); it.lineTo(x, y + 18) }, w)
            }
            Key.TOOLS -> for (i in -1..1) c.drawCircle(x + 20 * i, y, 6.5f, pen(INK, 3.6f))
            Key.X -> letters("x", 52f, slanted, dy = .25f)
            Key.FRAC -> fraction(c, x, y, 1f, INK)
            Key.ROOT -> radical(c, x, y, 1f, INK, true)
            Key.POWER -> { c.solid(x - 19, y - 5, 25f, 25f, INK); c.open(x + 9, y - 21, 13f, 13f, INK) }
            Key.SQUARE -> { c.solid(x - 19, y - 5, 25f, 25f, INK); c.word("2", x + 15, y - 6, 28f, INK) }
            Key.LOGB -> { c.word("log", x - 13, y + 11, 35f, INK); c.solid(x + 9, y + 3, 9f, 9f, INK); c.open(x + 20, y - 14, 12f, 26f, INK, 3f) }
            Key.ANS, Key.SIN, Key.COS, Key.TAN -> letters(p.key.face, 37f)
            Key.OPEN, Key.CLOSE -> letters(p.key.face, 41f, dy = .3f)
            Key.DEL -> {
                c.drawPath(Path().also { it.moveTo(x - 33, y); it.lineTo(x - 14, y - 21); it.lineTo(x + 30, y - 21); it.lineTo(x + 30, y + 21); it.lineTo(x - 14, y + 21); it.close() }, fill(INK))
                val w = pen(0xFF4E5253.toInt(), 6f).also { it.strokeCap = Paint.Cap.BUTT }
                c.lines(w, x - 6, y - 12, x + 18, y + 12); c.lines(w, x - 6, y + 12, x + 18, y - 12)
            }
            Key.AC -> letters("AC", 55f)
            Key.EXE -> letters("EXE", 49f)
            Key.TIMES -> { val w = pen(INK, 6.5f).also { it.strokeCap = Paint.Cap.BUTT }; c.lines(w, x - 16, y - 16, x + 16, y + 16); c.lines(w, x - 16, y + 16, x + 16, y - 16) }
            Key.DIVIDE -> { c.solid(x - 22, y - 3.2f, 44f, 6.4f, INK); c.drawCircle(x, y - 17, 5.4f, fill(INK)); c.drawCircle(x, y + 17, 5.4f, fill(INK)) }
            Key.PLUS -> { c.solid(x - 23, y - 3.2f, 46f, 6.4f, INK); c.solid(x - 3.2f, y - 23, 6.4f, 46f, INK) }
            Key.MINUS -> c.solid(x - 23, y - 3.2f, 46f, 6.4f, INK)
            Key.DOT -> c.drawCircle(x, y + 18, 6.4f, fill(INK))
            Key.EXP -> { c.word("×10", x - 6, y + 22, 45f, INK); c.solid(x + 26, y - 26, 12f, 12f, INK) }
            Key.FORMAT -> {
                c.word("FORMAT", x, y + 13, 36f, INK, stretch = .78f)
                val w = pen(INK, 3.4f)
                c.drawArc(RectF(x - 40, y - 40, x + 40, y + 40), 228f, 80f, false, w); c.lines(w, x + 16, y - 27, x + 26, y - 29, x + 25, y - 40)
                c.drawArc(RectF(x - 40, y - 40, x + 40, y + 40), 48f, 80f, false, w); c.lines(w, x - 16, y + 27, x - 26, y + 29, x - 25, y + 40)
            }
            else -> if (p.key.face.length == 1) letters(p.key.face, 71f, Typeface.create("sans-serif", Typeface.NORMAL))
        }
    }

    /** ■ over □, about 40 units high at scale 1. */
    private fun fraction(c: Canvas, x: Float, y: Float, k: Float, color: Int) {
        c.solid(x - 13 * k, y - 21 * k, 26 * k, 14 * k, color)
        c.solid(x - 18 * k, y - 2 * k, 36 * k, 4 * k, color)
        c.open(x - 13 * k, y + 7 * k, 26 * k, 14 * k, color, 3.6f * k)
    }

    private fun radical(c: Canvas, x: Float, y: Float, k: Float, color: Int, full: Boolean) {
        c.lines(pen(color, 4.2f * k).also { it.strokeJoin = Paint.Join.MITER; it.strokeCap = Paint.Cap.BUTT }, x - 24 * k, y + 1 * k, x - 18 * k, y - 1 * k, x - 11 * k, y + 16 * k, x - 3 * k, y - 15 * k, x + 23 * k, y - 15 * k)
        if (full) c.solid(x, y - 7 * k, 21 * k, 23 * k, color) else c.open(x, y - 7 * k, 21 * k, 23 * k, color, 4 * k)
    }

    // --- display -----------------------------------------------------------------------------------------------

    /** The dots of [f] as pixels, [Frame.W] x [Frame.H]. */
    fun pixels(f: Frame): IntArray {
        // At the middle setting unlit dots cannot be seen; above it they begin to show, below it lit ones fade.
        val on = if (f.contrast < 8) .25f + .75f * f.contrast / 8 else 1f
        val off = if (f.contrast > 8) .45f * (f.contrast - 8) / 8 else 0f
        val shades = IntArray(4) { s -> val a = maxOf(off, SHADES[s] * on); mix(0xCFE0D3, 0x10150F, if (f.off) 0f else a) }
        val paper = mix(0xCFE0D3, 0x10150F, 0f)
        return IntArray(Frame.W * Frame.H) { i -> f.dots[i].toInt().let { if (it < 0) paper else shades[it] } }
    }
    private val SHADES = floatArrayOf(0f, .33f, .68f, 1f)
    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = ((a shr s and 255) * (1 - t) + (b shr s and 255) * t).toInt() shl s
        return 0xFF000000.toInt() or ch(16) or ch(8) or ch(0)
    }
}

/** One picture of the display: indicators and dots together as on the glass, with -1 where there are none. */
class Frame(val dots: ByteArray, val contrast: Int, val off: Boolean) {
    fun same(o: Frame?) = o != null && contrast == o.contrast && off == o.off && dots.contentEquals(o.dots)

    companion object {
        const val W = 200; const val H = 79
        fun of(m: Machine): Frame {
            val l = m.render(); val d = ByteArray(W * H) { -1 }
            for (y in 0 until Lcd.STRIP_H) for (x in 0 until Lcd.STRIP_W) l.strip[y * Lcd.STRIP_W + x].let { if (it > 0) d[(y + 2) * W + x + 2] = it }
            for (y in 0 until Lcd.H) for (x in 0 until Lcd.W) d[(y + 12) * W + x + 4] = l[x, y]
            return Frame(d, m.set.contrast, m.off)
        }
    }
}
