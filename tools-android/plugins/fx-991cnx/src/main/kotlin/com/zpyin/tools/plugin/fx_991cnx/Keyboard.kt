package com.zpyin.tools.plugin.fx_991cnx

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface

/** Where a key lies on the case; the case is [Case.W] x [Case.H] units. */
class Place(val key: Key, val x: Float, val y: Float, /** Half the width. */ val rx: Float, /** Half the height. */ val ry: Float, val shape: Shape) {
    enum class Shape { ROUND, FUNCTION, NUMBER, CURSOR }
}

/** Paints the calculator: case, legends and keys, measured on photographs of the real one. */
object Case {
    const val W = 579f
    const val H = 1236f
    /** The display with its margins, 200 x 79 dots. */
    val SCREEN = RectF(68f, 200f, 509f, 374f)

    /** The names on the case. They belong to their owner; empty strings leave the case unmarked. */
    private const val MAKER = "CASIO"
    private const val MODEL = "fx-991CN X"
    private const val EDITION = "中文版"
    private const val SERIES = "CLASSWIZ"

    private const val GOLD = 0xFFF0D860.toInt()
    private const val RED = 0xFFA5184A.toInt()
    private const val PURPLE = 0xFF56368F.toInt()
    private const val BLUE = 0xFF24507C.toInt()
    private const val WHITE = 0xFFFAFCFD.toInt()
    private const val DARK = 0xFF4A4648.toInt()

    private val cols = floatArrayOf(76f, 161f, 247f, 332f, 418f, 503f)
    private val wide = floatArrayOf(84f, 187f, 290f, 392.5f, 495f)

    val PLACES: List<Place> = buildList {
        add(Place(Key.SHIFT, 74f, 493f, 26f, 26f, Place.Shape.ROUND)); add(Place(Key.ALPHA, 150f, 493f, 26f, 26f, Place.Shape.ROUND))
        add(Place(Key.MENU, 428f, 493f, 26f, 26f, Place.Shape.ROUND)); add(Place(Key.ON, 504f, 493f, 26f, 26f, Place.Shape.ROUND))
        add(Place(Key.UP, 289f, 488f, 40f, 21f, Place.Shape.CURSOR)); add(Place(Key.DOWN, 289f, 566f, 40f, 21f, Place.Shape.CURSOR))
        add(Place(Key.LEFT, 226f, 527f, 25f, 30f, Place.Shape.CURSOR)); add(Place(Key.RIGHT, 352f, 527f, 25f, 30f, Place.Shape.CURSOR))
        fun function(y: Float, vararg k: Key?) = k.forEachIndexed { i, key -> key?.let { add(Place(it, cols[i], y + .5f, 34.5f, 20.5f, Place.Shape.FUNCTION)) } }
        function(591f, Key.OPTN, Key.CALC, null, null, Key.INT, Key.X)
        function(661f, Key.FRAC, Key.ROOT, Key.SQUARE, Key.POWER, Key.LOGB, Key.LN)
        function(731f, Key.NEG, Key.DMS, Key.INV, Key.SIN, Key.COS, Key.TAN)
        function(800f, Key.STO, Key.ENG, Key.OPEN, Key.CLOSE, Key.SD, Key.MPLUS)
        fun number(y: Float, vararg k: Key) = k.forEachIndexed { i, key -> add(Place(key, wide[i], y, 43f, 30f, Place.Shape.NUMBER)) }
        number(883f, Key.D7, Key.D8, Key.D9, Key.DEL, Key.AC)
        number(967.5f, Key.D4, Key.D5, Key.D6, Key.TIMES, Key.DIVIDE)
        number(1052f, Key.D1, Key.D2, Key.D3, Key.PLUS, Key.MINUS)
        number(1137f, Key.D0, Key.DOT, Key.EXP, Key.ANS, Key.EXE)
    }

    /** The key under a finger: the one whose edge is nearest, if it is near enough. */
    fun hit(x: Float, y: Float): Place? = PLACES.map { p ->
        p to kotlin.math.hypot(maxOf(0f, kotlin.math.abs(x - p.x) - p.rx), maxOf(0f, kotlin.math.abs(y - p.y) - p.ry))
    }.minWith(compareBy({ it.second }, { (p, _) -> kotlin.math.hypot(x - p.x, y - p.y) })).takeIf { it.second < 14f }?.first

    // --- text --------------------------------------------------------------------------------------------------

    private val narrow = Typeface.create("sans-serif-condensed", Typeface.BOLD)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    private val plain = Typeface.create("sans-serif", Typeface.NORMAL)
    private val light = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val black = Typeface.create("sans-serif-black", Typeface.NORMAL)
    private val italic = Typeface.create(Typeface.SERIF, Typeface.ITALIC)

    private fun Canvas.word(s: String, x: Float, y: Float, size: Float, color: Int, face: Typeface = narrow, stretch: Float = 1f, spacing: Float = 0f, align: Paint.Align = Paint.Align.CENTER) =
        drawText(s, x, y, Paint(Paint.ANTI_ALIAS_FLAG).also { it.typeface = face; it.textSize = size; it.color = color; it.textScaleX = stretch; it.letterSpacing = spacing; it.textAlign = align })
    private fun fill(c: Int) = Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = c }
    private fun pen(c: Int, w: Float) = fill(c).also { it.style = Paint.Style.STROKE; it.strokeWidth = w; it.strokeCap = Paint.Cap.BUTT; it.strokeJoin = Paint.Join.MITER }
    private fun shade(x0: Float, y0: Float, x1: Float, y1: Float, vararg c: Int) = fill(-1).also { it.shader = LinearGradient(x0, y0, x1, y1, c, null, Shader.TileMode.CLAMP) }
    private fun Canvas.lines(p: Paint, vararg v: Float) = drawPath(Path().also { it.moveTo(v[0], v[1]); for (i in 2 until v.size step 2) it.lineTo(v[i], v[i + 1]) }, p)
    private fun Canvas.open(x: Float, y: Float, w: Float, h: Float, c: Int, s: Float = 1.6f) = drawRect(x + s / 2, y + s / 2, x + w - s / 2, y + h - s / 2, pen(c, s))
    private fun Canvas.solid(x: Float, y: Float, w: Float, h: Float, c: Int) = drawRect(x, y, x + w, y + h, fill(c))

    // --- case --------------------------------------------------------------------------------------------------

    /** The outline: straight sides, a flat arch above and a deeper one below. */
    private fun outline(d: Float, bottom: Float) = Path().also {
        val l = 4f + d; val r = W - 4 - d; val t = 4f + d; val b = bottom - d
        it.moveTo(l, 96f)
        it.cubicTo(l, 46f, 34f, t + 14, 92f, t + 8); it.cubicTo(200f, t - 1, 379f, t - 1, 487f, t + 8); it.cubicTo(545f, t + 14, r, 46f, r, 96f)
        it.lineTo(r, b - 100); it.cubicTo(r, b - 42, 540f, b - 22, 480f, b - 12); it.cubicTo(380f, b + 1, 199f, b + 1, 99f, b - 12); it.cubicTo(39f, b - 22, l, b - 42, l, b - 100); it.close()
    }

    /** Everything that never moves. */
    fun body(c: Canvas) {
        c.drawPath(outline(0f, H - 2), shade(0f, 0f, 0f, H, 0xFF6C7D8E.toInt(), 0xFF5D6E80.toInt()))
        c.drawPath(outline(2.5f, H - 22), shade(0f, 0f, W, 0f, 0xFF7E91A2.toInt(), 0xFFB4C5D2.toInt(), 0xFFB0C1CF.toInt(), 0xFFB4C5D2.toInt(), 0xFF7E91A2.toInt()).also {
            it.shader = LinearGradient(0f, 0f, W, 0f, intArrayOf(0xFF7E91A2.toInt(), 0xFFB2C3D1.toInt(), 0xFFABBDCB.toInt(), 0xFFB2C3D1.toInt(), 0xFF7E91A2.toInt()), floatArrayOf(0f, .035f, .5f, .965f, 1f), Shader.TileMode.CLAMP) })
        c.save(); c.clipPath(outline(16f, H - 34))
        texture(c)
        c.restore()
        c.word(MAKER, 72f, 85f, 32f, WHITE, black, 1.32f, align = Paint.Align.LEFT)
        c.word(MODEL, 48f, 126f, 20f, WHITE, plain, 1.03f, align = Paint.Align.LEFT); c.word(EDITION, 223f, 125f, 15.5f, WHITE, plain, align = Paint.Align.RIGHT)
        c.word(SERIES, 59f, 156f, 24f, WHITE, light, 1f, .22f, Paint.Align.LEFT)
        // solar panel
        val sun = RectF(256f, 49f, 511f, 160f)
        c.drawRoundRect(sun, 9f, 9f, shade(256f, 49f, 511f, 160f, 0xFF36211F.toInt(), 0xFF241514.toInt()))
        c.drawRoundRect(sun, 9f, 9f, pen(0xFF6F8191.toInt(), 2f))
        // the slanted frame around the display
        val frame = RectF(36f, 177f, 543f, 405f)
        c.drawRoundRect(frame, 15f, 15f, shade(0f, 177f, 0f, 405f, 0xFF93A6B6.toInt(), 0xFFA9BBC9.toInt(), 0xFFBCCBD7.toInt()))
        val glass = RectF(57f, 190f, 521f, 376f)
        c.drawRoundRect(RectF(glass).also { it.inset(-2f, -2f) }, 14f, 14f, fill(0xFF667888.toInt()))
        c.drawRoundRect(glass, 13f, 13f, fill(PAPER or 0xFF000000.toInt()))
        // legends of the round keys
        c.word("SHIFT", 75f, 458f, 15.5f, GOLD, medium); c.word("ALPHA", 151f, 458f, 15.5f, RED, medium)
        c.word("菜单", 409f, 459f, 16f, WHITE, medium); c.word("设置", 446f, 459f, 16f, GOLD, medium); c.word("开机", 504f, 459f, 17f, WHITE, medium)
        // the hollow of the cursor keys
        val oval = Path().also { it.moveTo(289f, 456f); it.cubicTo(336f, 456f, 387f, 494f, 387f, 527f); it.cubicTo(387f, 560f, 336f, 598f, 289f, 598f); it.cubicTo(242f, 598f, 191f, 560f, 191f, 527f); it.cubicTo(191f, 494f, 242f, 456f, 289f, 456f); it.close() }
        c.drawPath(oval, shade(0f, 456f, 0f, 598f, 0xFF93A5B4.toInt(), 0xFFC3D1DC.toInt()))
        c.drawPath(oval, pen(0xFF8597A7.toInt(), 1.5f))
        for (p in PLACES) legend(c, p)
        for (p in PLACES) key(c, p, false)
    }

    /** The fine woven pattern of the plastic. */
    private fun texture(c: Canvas) {
        val a = pen(0x12FFFFFF, 1.6f); val b = pen(0x0E22384C, 1.6f)
        var y = 8f; var odd = false
        while (y < H) {
            var x = if (odd) 0f else 9f
            while (x < W) { c.drawLine(x, y, x + 9, y + 5, a); c.drawLine(x + 9, y + 5, x + 9, y + 11, b); c.drawLine(x + 9, y + 5, x + 18, y, b); x += 18 }
            y += 8; odd = !odd
        }
    }

    /** The legends above a key. */
    private fun legend(c: Canvas, p: Place) {
        val x = p.x; val y = if (p.shape == Place.Shape.NUMBER) p.y - 37.5f else p.y - 27.5f
        fun gold(s: String, at: Float, size: Float = 14f, face: Typeface = medium) = c.word(s, at, y, size, GOLD, face)
        /** A letter in the bracket that joins it to the key. */
        fun boxed(s: String, at: Float, color: Int, bracket: Int, w: Float = 17f) {
            c.word(s, at, y, 14f, color, medium)
            c.lines(pen(bracket, 1.8f), at - w + 3, y + 3, at - w + 3, y - 6, at - w + 9, y - 6); c.lines(pen(bracket, 1.8f), at + w - 9, y - 6, at + w - 3, y - 6, at + w - 3, y + 3)
        }
        fun inverse(s: String, at: Float) { c.word(s, at - 6, y, 14f, GOLD, medium); c.word("−1", at + 13, y - 5, 9f, GOLD, medium) }
        when (p.key) {
            Key.CALC -> { gold("SOLVE", x - 9, 14.5f); c.word("=", x + 26, y + 1, 21f, RED, medium) }
            Key.INT -> { c.save(); c.translate(0f, -3f); c.word("d", x - 18, y - 6, 11f, GOLD, italic); c.solid(x - 25, y - 4.5f, 14f, 1.4f, GOLD); c.word("dx", x - 18, y + 5, 11f, GOLD, italic); c.solid(x - 7, y - 9, 11f, 8f, GOLD); c.word(":", x + 22, y, 19f, RED, black); c.restore() }
            Key.X -> { c.save(); c.translate(0f, -3f); c.word("Σ", x - 5, y + 2, 17f, GOLD, medium); c.solid(x - 8, y - 14, 6f, 3f, GOLD); c.solid(x - 8, y + 4, 6f, 3f, GOLD); c.solid(x + 3, y - 8, 10f, 7f, GOLD); c.restore() }
            Key.FRAC -> { c.solid(x - 35, y - 9, 9f, 7f, GOLD); fraction(c, x - 15, y - 5, .55f, GOLD); c.word("÷R", x + 23, y + 1, 15f, RED, medium) }
            Key.ROOT -> { c.word("3", x - 10, y - 4, 9f, GOLD, medium); radical(c, x + 1, y - 5, .62f, GOLD, true) }
            Key.SQUARE -> { c.word("x", x - 21, y, 18f, GOLD, italic); c.word("3", x - 12, y - 6, 10f, GOLD, medium); c.word("DEC", x + 19, y, 14f, BLUE) }
            Key.POWER -> { c.solid(x - 29, y - 14, 6f, 6f, GOLD); radical(c, x - 13, y - 5, .62f, GOLD, false); c.word("HEX", x + 18, y, 14f, BLUE) }
            Key.LOGB -> { gold("10", x - 24); c.solid(x - 14, y - 13, 7f, 7f, GOLD); c.word("BIN", x + 19, y, 14f, BLUE) }
            Key.LN -> { c.word("e", x - 25, y, 18f, GOLD, italic); c.solid(x - 18, y - 13, 7f, 7f, GOLD); c.word("OCT", x + 21, y, 14f, BLUE) }
            Key.NEG -> { gold("log", x - 21); boxed("A", x + 18, RED, BLUE) }
            Key.DMS -> { gold("FACT", x - 17); boxed("B", x + 18, RED, BLUE) }
            Key.INV -> { c.word("x!", x - 19, y, 17f, GOLD, italic); boxed("C", x + 17, RED, BLUE) }
            Key.SIN, Key.COS, Key.TAN -> { inverse(p.key.face, x - 15); boxed(p.key.third, x + 19, RED, BLUE) }
            Key.STO -> gold("调用", x, 17f)
            Key.ENG -> {
                c.word("∠", x - 20, y, 15f, PURPLE, medium); c.lines(pen(PURPLE, 1.8f), x - 32, y + 3, x - 32, y - 6, x - 27, y - 6); c.lines(pen(PURPLE, 1.8f), x - 12, y - 6, x - 7, y - 6, x - 7, y + 3)
                val a = pen(GOLD, 2f); c.lines(a, x + 18, y - 5, x, y - 5); c.lines(a, x + 6, y - 9, x + 1, y - 5, x + 6, y - 1); c.word("i", x + 28, y, 19f, PURPLE, italic)
            }
            Key.OPEN -> gold("Abs", x)
            Key.CLOSE -> { c.word(",", x - 22, y - 2, 22f, GOLD, black); c.word("x", x + 24, y, 21f, RED, italic) }
            Key.SD -> {
                c.word("a", x - 31, y - 1, 14f, GOLD, medium); small(c, "b", "c", x - 22, y); c.word("⇔", x - 9, y - 1, 13f, GOLD, medium); small(c, "d", "c", x + 6, y); c.word("y", x + 27, y, 21f, RED, italic)
            }
            Key.MPLUS -> { gold("M−", x - 19); c.word("M", x + 22, y, 14f, RED, medium) }
            Key.D7, Key.D8, Key.D9, Key.AC -> gold(p.key.second, x, 18f)
            Key.DEL -> { gold("插入", x - 21, 18f); c.word("撤消", x + 22, y, 18f, RED, medium) }
            Key.DOT -> { gold("Ran#", x - 26, 15f); c.word("RanInt", x + 21, y, 15f, RED, medium) }
            Key.EXP -> { c.word("π", x - 29, y, 18f, GOLD, italic); c.word("e", x + 28, y, 19f, RED, italic) }
            Key.EXE -> gold("≈", x, 21f)
            Key.TIMES, Key.DIVIDE, Key.PLUS, Key.MINUS, Key.D0, Key.ANS -> gold(p.key.second, x, 15f)
            else -> {}
        }
    }
    private fun small(c: Canvas, a: String, b: String, x: Float, y: Float) { c.word(a, x, y - 6, 9f, GOLD, medium); c.solid(x - 4, y - 5, 8f, 1.2f, GOLD); c.word(b, x, y + 3, 9f, GOLD, medium) }

    // --- keys --------------------------------------------------------------------------------------------------

    private fun shape(p: Place, grow: Float = 0f): Path {
        val r = RectF(p.x - p.rx - grow, p.y - p.ry - grow, p.x + p.rx + grow, p.y + p.ry + grow)
        val path = Path()
        when (p.shape) {
            Place.Shape.ROUND -> path.addOval(r, Path.Direction.CW)
            Place.Shape.CURSOR -> {
                // A wedge between two arches, turned to its side of the centre.
                val g = grow; val x = p.x; val y = p.y
                when (p.key) {
                    Key.UP, Key.DOWN -> { val s = if (p.key == Key.UP) 1f else -1f
                        path.moveTo(x - 43 - g, y - s * (7 + g)); path.cubicTo(x - 24, y - s * (23 + g), x + 24, y - s * (23 + g), x + 43 + g, y - s * (7 + g))
                        path.lineTo(x + 22 + g, y + s * (17 + g)); path.cubicTo(x + 10, y + s * (11 + g), x - 10, y + s * (11 + g), x - 22 - g, y + s * (17 + g)) }
                    else -> { val s = if (p.key == Key.LEFT) 1f else -1f
                        path.moveTo(x + s * (8 + g), y - 32 - g); path.cubicTo(x - s * (6 + g), y - 25, x - s * (28 + g), y - 9, x - s * (28 + g), y); path.cubicTo(x - s * (28 + g), y + 9, x - s * (6 + g), y + 25, x + s * (8 + g), y + 32 + g)
                        path.lineTo(x + s * (27 + g), y + 13 + g); path.cubicTo(x + s * (22 + g), y + 6, x + s * (22 + g), y - 6, x + s * (27 + g), y - 13 - g) }
                }
                path.close()
            }
            else -> {
                val a = 8f + grow; val b = 21f + grow
                val round = when (p.key) { Key.OPTN, Key.D7 -> 0; Key.X, Key.AC -> 1; Key.MPLUS, Key.EXE -> 2; Key.STO, Key.D0 -> 3; else -> -1 }
                path.addRoundRect(r, FloatArray(8) { if (it / 2 == round) b else a }, Path.Direction.CW)
            }
        }
        return path
    }

    fun key(c: Canvas, p: Place, down: Boolean) {
        c.drawPath(shape(p, 2f), fill(0xFF56677A.toInt()))
        c.save()
        if (down) c.scale(.96f, .96f, p.x, p.y)
        val (top, low) = when {
            p.key == Key.DEL || p.key == Key.AC -> 0xFFEACFC0.toInt() to 0xFFD5B5A3.toInt()
            p.shape == Place.Shape.FUNCTION -> 0xFFABBCCA.toInt() to 0xFF93A7B8.toInt()
            p.shape == Place.Shape.NUMBER -> 0xFF98A6B7.toInt() to 0xFF7C8C9F.toInt()
            else -> 0xFF8494A6.toInt() to 0xFF66778B.toInt()
        }
        val s = shape(p)
        c.drawPath(s, shade(p.x, p.y - p.ry, p.x, p.y + p.ry, top, low))
        if (p.shape == Place.Shape.ROUND) c.drawCircle(p.x, p.y, 20f, fill(-1).also { it.shader = RadialGradient(p.x - 5, p.y - 6, 27f, 0xFF97A6B6.toInt(), 0xFF64758A.toInt(), Shader.TileMode.CLAMP) })
        else { c.save(); c.clipPath(s); c.drawPath(shape(p, -.8f), pen(0x66FFFFFF, 1.6f)); c.restore() }
        face(c, p)
        if (down) c.drawPath(s, fill(0x44000000))
        c.restore()
    }

    private fun face(c: Canvas, p: Place) {
        val x = p.x; val y = p.y; val i = WHITE
        fun letters(s: String, size: Float, face: Typeface = plain, stretch: Float = 1f, dy: Float = .36f, color: Int = i) = c.word(s, x, y + size * dy, size, color, face, stretch)
        when (p.key) {
            Key.OPTN, Key.CALC -> letters(p.key.face, 23f, stretch = .98f)
            Key.STO, Key.ENG -> letters(p.key.face, 23f)
            Key.SD -> letters("S⇔D", 23f, stretch = .92f)
            Key.MPLUS -> letters("M+", 24f)
            Key.INT -> { c.word("∫", x - 15, y + 10, 31f, i, plain); c.open(x - 7, y - 15, 8f, 8f, i); c.open(x - 10, y + 7, 8f, 8f, i); c.solid(x + 5, y - 5, 17f, 11f, i) }
            Key.X -> letters("x", 34f, italic, dy = .25f)
            Key.FRAC -> fraction(c, x, y, 1f, i)
            Key.ROOT -> radical(c, x, y, 1f, i, true)
            Key.SQUARE -> { c.word("x", x - 5, y + 9, 32f, i, italic); c.word("2", x + 11, y - 3, 16f, i, medium) }
            Key.POWER -> { c.word("x", x - 5, y + 9, 32f, i, italic); c.solid(x + 7, y - 14, 9f, 9f, i) }
            Key.INV -> { c.word("x", x - 9, y + 9, 32f, i, italic); c.word("−1", x + 11, y - 3, 16f, i, medium) }
            Key.LOGB -> { c.word("log", x - 9, y + 8, 24f, i, plain); c.solid(x + 10, y + 4, 7f, 7f, i); c.open(x + 20, y - 10, 9f, 19f, i) }
            Key.LN, Key.SIN, Key.COS, Key.TAN -> letters(p.key.face, 25f)
            Key.NEG -> letters("(−)", 24f, dy = .32f)
            Key.DMS -> { val w = pen(i, 2f); c.drawCircle(x - 15, y - 1, 4f, w); c.lines(w, x + 1, y - 6, x - 1, y + 3); c.lines(w, x + 13, y - 6, x + 11, y + 3); c.lines(w, x + 19, y - 6, x + 17, y + 3) }
            Key.OPEN, Key.CLOSE -> letters(p.key.face, 27f, dy = .3f)
            Key.DEL, Key.AC -> letters(p.key.face, 36f, medium, color = DARK)
            Key.TIMES -> { val w = pen(i, 3.6f); c.lines(w, x - 12, y - 12, x + 12, y + 12); c.lines(w, x - 12, y + 12, x + 12, y - 12) }
            Key.DIVIDE -> { c.solid(x - 15, y - 1.8f, 30f, 3.6f, i); c.drawCircle(x, y - 11, 3f, fill(i)); c.drawCircle(x, y + 11, 3f, fill(i)) }
            Key.PLUS -> { c.solid(x - 15, y - 1.8f, 30f, 3.6f, i); c.solid(x - 1.8f, y - 15, 3.6f, 30f, i) }
            Key.MINUS -> c.solid(x - 15, y - 1.8f, 30f, 3.6f, i)
            Key.EXE -> { c.solid(x - 15, y - 7.5f, 30f, 3.6f, i); c.solid(x - 15, y + 3.5f, 30f, 3.6f, i) }
            Key.DOT -> c.drawCircle(x, y, 4.6f, fill(i))
            Key.EXP -> { c.word("×10", x - 8, y + 11, 31f, i, plain); c.word("x", x + 27, y - 4, 21f, i, italic) }
            Key.ANS -> letters("Ans", 32f)
            else -> if (p.key.digit != null) letters(p.key.face, 43f)
        }
    }

    /** ■ over □, about 26 units high at scale 1. */
    private fun fraction(c: Canvas, x: Float, y: Float, k: Float, color: Int) {
        c.solid(x - 9 * k, y - 13 * k, 18 * k, 9 * k, color)
        c.solid(x - 13 * k, y - 1.2f * k, 26 * k, 2.4f * k, color)
        c.open(x - 9 * k, y + 4 * k, 18 * k, 9 * k, color, 2f * k)
    }

    private fun radical(c: Canvas, x: Float, y: Float, k: Float, color: Int, full: Boolean) {
        c.lines(pen(color, 2.4f * k), x - 16 * k, y + 1 * k, x - 12 * k, y - 1 * k, x - 7 * k, y + 11 * k, x - 1 * k, y - 11 * k, x + 17 * k, y - 11 * k)
        if (full) c.solid(x + 2 * k, y - 5 * k, 13 * k, 15 * k, color) else c.open(x + 2 * k, y - 5 * k, 13 * k, 15 * k, color, 2.4f * k)
    }

    private const val PAPER = 0xD0E6DA

    // --- display -----------------------------------------------------------------------------------------------

    /** The dots of [f] as pixels, [Frame.W] x [Frame.H]. */
    fun pixels(f: Frame): IntArray {
        // At the middle setting unlit dots cannot be seen; above it they begin to show, below it lit ones fade.
        val on = if (f.contrast < 8) .25f + .75f * f.contrast / 8 else 1f
        val off = if (f.contrast > 8) .45f * (f.contrast - 8) / 8 else 0f
        val shades = IntArray(4) { s -> val a = maxOf(off, SHADES[s] * on); mix(PAPER, 0x10150F, if (f.off) 0f else a) }
        val paper = mix(PAPER, 0x10150F, 0f)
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
