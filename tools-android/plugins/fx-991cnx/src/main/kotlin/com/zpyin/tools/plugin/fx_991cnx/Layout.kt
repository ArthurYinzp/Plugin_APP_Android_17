package com.zpyin.tools.plugin.fx_991cnx

/** Where the cursor is while an expression is drawn, and what surrounds it. */
class Caret(val row: Row, val index: Int, val visible: Boolean = true, val shape: Shape = Shape.BAR) {
    enum class Shape { BAR, BLOCK, INSERT, FULL }
    /** Filled in while drawing: the caret's box on the display. */
    var x = 0; var top = 0; var bottom = 0
}

/**
 * A piece of an expression. [up] rows lie above the top of the text line it belongs to and [down] below
 * that top, so a plain character has up = 0 and down = 13.
 */
abstract class Box(val w: Int, val up: Int, val down: Int) { abstract fun draw(p: Pen, x: Int, t: Int) }

/** The display being drawn on, with the caret and the shade in use. */
class Pen(val lcd: Lcd, val caret: Caret?, var dimOthers: Boolean) {
    var shade: Byte = Lcd.BLACK
    fun line(x: Int, y: Int, w: Int) = lcd.rect(x, y, w, 1, shade)
}

/** Natural textbook layout, measured in dots of the display. */
class Layout(private val lineMode: Boolean = false) {
    private enum class Size(val cell: Int, val down: Int) { BIG(11, 13), MID(6, 9), TINY(6, 7) }

    fun row(r: Row): RowBox = row(r, Size.BIG)
    /** The same in the small font of lists and tables. */
    fun small(r: Row): RowBox = row(r, Size.MID)
    fun tiny(r: Row): RowBox = row(r, Size.TINY)

    inner class RowBox internal constructor(val row: Row, val items: List<Box>, val starts: IntArray, w: Int, up: Int, down: Int, private val big: Boolean) : Box(w, up, down) {
        override fun draw(p: Pen, x: Int, t: Int) {
            val outer = p.shade
            val c = p.caret
            val mine = c != null && c.row === row
            val dim = p.dimOthers
            if (dim) p.shade = if (mine) Lcd.BLACK else Lcd.DARK
            // What lies inside the row of the cursor is as black as the row itself.
            if (mine) p.dimOthers = false
            if (row.size == 0 && (row.owner != null)) {
                val ww = if (big) 10 else 5; val hh = if (big) 13 else 9
                p.lcd.rect(x, t, ww, hh, p.shade)
                p.lcd.rect(x + 1, t + 1, ww - 2, hh - 2, Lcd.WHITE)
            }
            for (i in items.indices) {
                if (p.dimOthers && !mine) p.shade = Lcd.DARK else if (p.dimOthers) p.shade = Lcd.BLACK
                val n = row.nodes[i]
                items[i].draw(p, x + starts[i], t)
                if (n is Tmpl && p.dimOthers) p.shade = if (mine) Lcd.BLACK else Lcd.DARK
            }
            if (mine) {
                c!!.x = x + starts[c.index]; 
                // The cursor is as high as what stands before it, or after it at the start.
                val near = items.getOrNull(maxOf(0, c.index - 1))
                c.top = t - (near?.up ?: 0); c.bottom = t + maxOf(if (big) 13 else 9, near?.down ?: 0) - 1
                if (c.visible) caret(p, c, t)
            }
            p.shade = outer; p.dimOthers = dim
        }

        private fun caret(p: Pen, c: Caret, t: Int) {
            val lcd = p.lcd
            when (c.shape) {
                Caret.Shape.BAR -> if (big) lcd.rect(c.x - 1, c.top, 3, c.bottom - c.top + 1) else lcd.rect(c.x - 1, c.top, 2, c.bottom - c.top + 1)
                Caret.Shape.BLOCK -> lcd.rect(c.x, t + (if (big) 11 else 8), if (big) 10 else 5, 2)
                Caret.Shape.FULL -> lcd.rect(c.x, t, if (big) 10 else 5, if (big) 12 else 9)
                Caret.Shape.INSERT -> lcd.picture(INSERT, c.x + 1, t + (if (big) 3 else 1))
            }
        }
    }

    private fun row(r: Row, s: Size): RowBox {
        val items = ArrayList<Box>(r.size)
        val boxes = arrayOfNulls<Box>(r.size)
        val open = ArrayDeque<Int>()
        // Brackets grow with what they enclose, and a power rises with the height of its base.
        fun close(a: Int, b: Int) {
            var up = 0; var down = 13
            for (k in a + 1 until b) boxes[k]?.let { up = maxOf(up, it.up); down = maxOf(down, it.down) }
            if (up == 0 && down == 13) return
            boxes[a] = Tall(Lex.show((r.nodes[a] as Tok).id).dropLast(1), true, up, down)
            if (b < r.size) boxes[b] = Tall("", false, up, down)
        }
        r.nodes.forEachIndexed { i, n ->
            if (n is Tmpl) boxes[i] = template(n, s, if (i > 0) boxes[i - 1]?.up ?: 0 else 0)
            else if (!lineMode && s == Size.BIG) {
                val id = (n as Tok).id
                if (id.endsWith("(")) open.addLast(i) else if (id == ")") open.removeLastOrNull()?.let { close(it, i) }
            }
        }
        while (open.isNotEmpty()) close(open.removeLast(), r.size)
        val starts = IntArray(r.size + 1)
        var x = 0
        for (i in 0 until r.size) {
            starts[i] = x
            val b = boxes[i] ?: text((r.nodes[i] as Tok).id, s)
            items += b
            x += b.w
        }
        starts[r.size] = x
        val empty = r.size == 0 && r.owner != null
        return RowBox(r, items, starts, if (empty) s.cell else x, items.maxOfOrNull { it.up } ?: 0, maxOf(s.down, items.maxOfOrNull { it.down } ?: 0), s == Size.BIG)
    }

    private fun text(id: String, s: Size): Box {
        if (id.startsWith("e:")) return PowerOfTen(id.substring(2), s)
        if (id == Ch.TEN) return object : Box(if (s == Size.BIG) 22 else 12, 0, s.down) {
            override fun draw(p: Pen, x: Int, t: Int) = if (s == Size.BIG) p.lcd.bits(Glyphs.TEN_TYPED, 22, x, t, p.shade) else p.lcd.picture(MID_TEN, x, t + (if (s == Size.MID) 4 else 2))
        }
        if (id == Ch.GAP) return object : Box(if (s == Size.BIG) 4 else 2, 0, s.down) { override fun draw(p: Pen, x: Int, t: Int) {} }
        val shown = Lex.show(id)
        val font = when (s) { Size.BIG -> Glyphs.BIG; Size.MID -> Glyphs.MID; Size.TINY -> Glyphs.SMALL }
        return object : Box(shown.length * s.cell, 0, s.down) {
            override fun draw(p: Pen, x: Int, t: Int) = p.lcd.text(shown, x, t, font, p.shade)
        }
    }

    /** ×10 with a raised exponent, as results show it. */
    private class PowerOfTen(val e: String, val s: Size) : Box(
        if (s == Size.BIG) 24 + 9 * e.trimStart('-').length else 12 + 6 * e.length, 0, s.down,
    ) {
        override fun draw(p: Pen, x: Int, t: Int) {
            val lcd = p.lcd
            if (s == Size.BIG) {
                lcd.bits(if (e[0] == '-') Glyphs.TEN_NEG else Glyphs.TEN_POS, 22, x, t, p.shade)
                e.trimStart('-').forEachIndexed { i, c -> lcd.bits(Glyphs.EXPONENT[c - '0'], 7, x + 23 + 9 * i, t, p.shade) }
            } else {
                lcd.picture(MID_TEN, x, t + (if (s == Size.MID) 4 else 2))
                // One row lower than the digits of the small font.
                e.forEachIndexed { i, c -> Glyphs.SMALL[c]?.let { g -> lcd.bits(if (s == Size.MID) IntArray(g.size - 1) { k -> g[if (k < 3) k else k + 1] } else g, 6, x + 12 + 6 * i, t, p.shade) } }
            }
        }
    }

    /** A bracket stretched to the height of its contents, with the function name before an opening one. */
    private class Tall(val name: String, val open: Boolean, up: Int, down: Int) : Box((name.length + 1) * 11, up, down) {
        override fun draw(p: Pen, x: Int, t: Int) {
            p.lcd.text(name, x, t, Glyphs.BIG, p.shade)
            val cx = x + name.length * 11; val top = t - up; val end = t + down - 2
            for (y in top..end) {
                val d = minOf(y - top, end - y)
                val inset = if (d == 0) 3 else if (d == 1) 2 else if (d < 4) 1 else 0
                p.lcd.rect(if (open) cx + 2 + inset else cx + 5 - inset, y, 2, 1, p.shade)
            }
        }
    }

    private fun template(n: Tmpl, s: Size, base: Int): Box {
        val big = s == Size.BIG
        return when (n.kind) {
            Kind.FRAC -> fraction(row(n.slots[0], s), row(n.slots[1], s), big)
            Kind.MIXED -> {
                val whole = row(n.slots[0], s); val f = fraction(row(n.slots[1], s), row(n.slots[2], s), big)
                val pad = if (big) 2 else 1
                object : Box(pad + whole.w + f.w, maxOf(whole.up, f.up), maxOf(whole.down, f.down)) {
                    override fun draw(p: Pen, x: Int, t: Int) { whole.draw(p, x + pad, t); f.draw(p, x + pad + whole.w, t) }
                }
            }
            Kind.POW -> {
                val e = row(n.slots[0], Size.MID)
                object : Box(e.w + 2, base + 4 + e.up + maxOf(0, e.down - 9), s.down) {
                    override fun draw(p: Pen, x: Int, t: Int) = e.draw(p, x, t - base + 5 - e.down)
                }
            }
            Kind.SQRT -> radical(null, row(n.slots[0], s), big)
            Kind.ROOT -> radical(row(n.slots[0], Size.MID), row(n.slots[1], s), big)
            Kind.LOGB -> {
                val b = row(n.slots[0], Size.MID); val a = row(n.slots[1], s)
                val up = a.up; val down = a.down
                object : Box(33 + b.w + 11 + a.w + 11, up, maxOf(down, 7 + b.up + b.down)) {
                    override fun draw(p: Pen, x: Int, t: Int) {
                        p.lcd.text("log", x, t, Glyphs.BIG, p.shade)
                        b.draw(p, x + 33, t + 7 + b.up)
                        val px = x + 33 + b.w
                        bracket(p, px, t, true, up, down); a.draw(p, px + 11, t); bracket(p, px + 11 + a.w, t, false, up, down)
                    }
                }
            }
            Kind.ABS -> {
                val a = row(n.slots[0], s)
                object : Box(a.w + 13, a.up + 2, a.down) {
                    override fun draw(p: Pen, x: Int, t: Int) {
                        val h = a.up + a.down + 2
                        p.lcd.rect(x + 1, t - a.up - 2, 2, h, p.shade)
                        a.draw(p, x + 6, t)
                        p.lcd.rect(x + a.w + 8, t - a.up - 2, 2, h, p.shade)
                    }
                }
            }
            Kind.DERIV -> {
                val f = row(n.slots[0], s); val a = row(n.slots[1], Size.MID)
                val head = fraction(row(Row.of("d"), s), row(Row.of("d", Ch.X), s), big)
                val up = maxOf(head.up, f.up); val down = maxOf(head.down, f.down)
                val sub = down - 11
                object : Box(26 + 11 + f.w + 11 + 6 + 12 + a.w + 2, up, maxOf(down, sub + a.down)) {
                    override fun draw(p: Pen, x: Int, t: Int) {
                        head.draw(p, x, t)
                        bracket(p, x + 26, t, true, f.up, f.down); f.draw(p, x + 37, t); bracket(p, x + 37 + f.w, t, false, f.up, f.down)
                        val bx = x + 48 + f.w
                        p.lcd.rect(bx, t, 2, down, p.shade)
                        p.lcd.text(Ch.X + "=", bx + 6, t + sub, Glyphs.MID, p.shade)
                        a.draw(p, bx + 18, t + sub)
                    }
                }
            }
            Kind.INT -> {
                val f = row(n.slots[0], s); val lo = row(n.slots[1], Size.MID); val hi = row(n.slots[2], Size.MID)
                val limits = maxOf(lo.w, hi.w)
                object : Box(13 + limits + f.w + 22, maxOf(f.up + 1, 11) + hi.up + maxOf(0, hi.down - 9), maxOf(f.down, 20) + lo.up + maxOf(0, lo.down - 9)) {
                    override fun draw(p: Pen, x: Int, t: Int) {
                        val top = t - maxOf(f.up, 10); val end = t + maxOf(f.down - 5, 17)
                        integral(p, x + 4, top, end)
                        hi.draw(p, x + 11, top + 1 - maxOf(0, hi.down - 9)); lo.draw(p, x + 11, end - 6 + lo.up)
                        f.draw(p, x + 13 + limits, t)
                        p.lcd.text("d" + Ch.X, x + 13 + limits + f.w, t, Glyphs.BIG, p.shade)
                    }
                }
            }
            Kind.SUM -> {
                val f = row(n.slots[0], s); val lo = row(n.slots[1], Size.MID); val hi = row(n.slots[2], Size.MID)
                val low = 12 + lo.w
                val w = maxOf(low, hi.w, 13)
                object : Box(w + 1 + 11 + f.w + 11, maxOf(f.up, 10 + hi.up + maxOf(0, hi.down - 9)), maxOf(f.down, 14 + lo.up + lo.down)) {
                    override fun draw(p: Pen, x: Int, t: Int) {
                        hi.draw(p, x + (w - hi.w) / 2, t - 1 - hi.down)
                        p.lcd.picture(if (p.shade == Lcd.DARK) SIGMA_DARK else SIGMA, x + (w - 13) / 2, t)
                        p.lcd.text(Ch.X + "=", x + (w - low) / 2, t + 14 + lo.up, Glyphs.MID, p.shade)
                        lo.draw(p, x + (w - low) / 2 + 12, t + 14 + lo.up)
                        bracket(p, x + w + 1, t, true, f.up, f.down); f.draw(p, x + w + 12, t); bracket(p, x + w + 12 + f.w, t, false, f.up, f.down)
                    }
                }
            }
        }
    }

    private fun bracket(p: Pen, x: Int, t: Int, open: Boolean, up: Int, down: Int) {
        if (up == 0 && down == 13) p.lcd.text(if (open) "(" else ")", x, t, Glyphs.BIG, p.shade) else Tall("", open, up, down).draw(p, x, t)
    }

    private fun integral(p: Pen, x: Int, top: Int, end: Int) {
        val l = p.lcd; val c = p.shade
        // An S curve of two dots width: hooks at both ends and a stem that steps left in the middle.
        val m = (top + end) / 2 + 4
        for ((dy, a) in HOOK.withIndex()) for (i in a.indices) if (a[i] == '#') l.set(x + i, top + dy, c)
        l.rect(x, top + 2, 2, m - top - 2, c)
        l.rect(x - 1, m, 3, 1, c)
        l.rect(x - 1, m + 1, 2, end - m - 1, c)
        for ((dy, a) in HOOK.withIndex()) for (i in a.indices) if (a[i] == '#') l.set(x - i, end - dy, c)
    }

    private fun fraction(n: RowBox, d: RowBox, big: Boolean): Box {
        val w = maxOf(n.w, d.w)
        val bar = if (big) 6 else 4
        val below = 3
        val pad = 2
        return object : Box(w + pad + 2, n.up + n.down + 1 - bar, bar + below + d.up + d.down) {
            override fun draw(p: Pen, x: Int, t: Int) {
                p.line(x, t + bar, w + pad + 1)
                n.draw(p, x + pad + (w - n.w) / 2, t + bar - 1 - n.down)
                d.draw(p, x + pad + (w - d.w) / 2, t + bar + below + d.up)
            }
        }
    }

    private fun radical(n: RowBox?, a: RowBox, big: Boolean): Box {
        val low = !big || a.up == 0 && a.down <= 13
        val lead = if (n == null) 0 else n.w
        val over = if (big) 3 else 2
        val inset = if (big) 10 else 7
        val up = maxOf(a.up + over, if (n == null) 0 else n.up + n.down - 2)
        return object : Box(lead + inset + a.w + (if (big) 4 else 2), up, a.down) {
            override fun draw(p: Pen, x: Int, t: Int) {
                n?.draw(p, x + 2, t - up + n.up)
                val rx = x + lead; val top = t - a.up - over; val end = t + a.down - 1
                if (!big) {
                    val l = p.lcd
                    l.rect(rx + 4, top, 1, end - top - 3, p.shade); l.rect(rx + 3, end - 3, 1, 4, p.shade)
                    l.set(rx + 1, end - 4, p.shade); l.set(rx + 2, end - 3, p.shade); l.set(rx, end - 3, p.shade); l.set(rx + 2, end - 2, p.shade)
                    p.line(rx + 4, top, a.w + 4)
                } else if (low) {
                    for ((dy, s) in CHECK.withIndex()) for (i in s.indices) if (s[i] == '#') p.lcd.set(rx + 1 + i, top + dy, p.shade)
                    p.line(rx + 7, top, a.w + 4)
                } else {
                    // A long stroke leans over by one dot.
                    val lean = maxOf(0, end - 24 - top)
                    p.lcd.rect(rx + 7, top, 1, lean, p.shade)
                    p.lcd.rect(rx + 6, top + lean, 1, end - top - 8 - lean, p.shade)
                    for ((dy, s) in CHECK_TALL.withIndex()) for (i in s.indices) if (s[i] == '#') p.lcd.set(rx + (if (lean > 0) 1 else 2) + i, end - 8 + dy, p.shade)
                    p.line(rx + (if (lean > 0) 7 else 6), top, a.w + 4)
                }
                a.draw(p, rx + inset, t)
            }
        }
    }

    private companion object {
        val INSERT = arrayOf("##", "####", "######", "########", "######", "####", "##")
        val CHECK = arrayOf(
            "", "......#", "......#", "......#", ".....#", ".....#", ".....#", "..#..#", ".##..#", ".#.#.#", "...#.#", "...##", "...##", "....#", "....#", "....#",
        )
        val CHECK_TALL = arrayOf("..#.#", ".##.#", ".#.##", "...##", "...##", "...##", "....#", "....#", "....#")
        val MID_TEN = arrayOf("#...#.#.###", ".#.#..#.#.#", "..#...#.#.#", ".#.#..#.#.#", "#...#.#.###")
        val HOOK = arrayOf(".###", "##.##")
        val SIGMA = arrayOf(
            "#############", ".###.......##", "..###.......#", "...###", "....###", ".....###", ".....##", "....##", "...##", "..##........#",
            ".##........##", "#############", "#############",
        )
        val SIGMA_DARK = Array(SIGMA.size) { SIGMA[it].replace('#', 'O') }
    }
}
