package com.zpyin.tools.plugin.ubuntu

/** One line of the screen or of the history. Arrays only grow, so narrowing the window loses nothing. */
internal class Row(cols: Int, style: Long) {
    var text = IntArray(cols) { ' '.code }
        private set
    var style = LongArray(cols) { style }
        private set
    /** Combining marks and joined emoji by column. */
    var marks: HashMap<Int, String>? = null
    /** The line goes on in the next row (automatic wrap), so copying must not insert a line break. */
    var wrapped = false

    fun ensure(cols: Int) {
        val old = text.size
        if (cols <= old) return
        text = text.copyOf(cols).also { it.fill(' '.code, old) }
        style = style.copyOf(cols).also { it.fill(Term.DEFAULT, old) }
    }

    fun clear(from: Int, to: Int, fill: Long) {
        text.fill(' '.code, from, to)
        style.fill(fill, from, to)
        marks?.let { m -> m.keys.removeAll { it in from until to } }
    }
}

/**
 * An xterm-compatible terminal without any Android dependency. Not thread-safe: hold the instance's lock around
 * every use. [reply] receives answers for the program (cursor position and so on).
 */
internal class Term(cols: Int, rows: Int, private val reply: (ByteArray) -> Unit) {
    var cols = cols
        private set
    var rows = rows
        private set
    private var main = newScreen()
    private var alt = newScreen()
    private var screen = main
    val history = ArrayDeque<Row>()
    /** Lines dropped or added at the end of [history] since the start, to keep a scrolled view in place. */
    var scrolledLines = 0L
        private set

    var x = 0
        private set
    var y = 0
        private set
    private var pendingWrap = false
    private var style = DEFAULT
    private var top = 0
    private var bottom = rows - 1
    private var tabs = tabStops(cols)
    private var saved = Saved()
    private var savedAlt = Saved()
    private var charsets = booleanArrayOf(false, false) // true: line drawing
    private var shift = 0
    private var last = 0

    var title = ""
        private set
    var cursorVisible = true
        private set
    var applicationCursor = false
        private set
    var applicationKeypad = false
        private set
    var bracketedPaste = false
        private set
    /** 0 off, 1000 clicks, 1002 drags too, 1003 every movement. */
    var mouse = 0
        private set
    var mouseSgr = false
        private set
    var focusEvents = false
        private set
    val alternate get() = screen === alt
    private var autoWrap = true
    private var originMode = false
    private var insertMode = false
    /** Text a program asked to put on the clipboard (OSC 52); taken by the view. */
    var clipboard: String? = null

    private class Saved(val x: Int = 0, val y: Int = 0, val style: Long = DEFAULT, val origin: Boolean = false, val drawing: Boolean = false)

    private fun newScreen(): Array<Row> = Array(rows) { Row(cols, DEFAULT) }
    private fun tabStops(n: Int) = BooleanArray(n) { it % 8 == 0 }

    fun line(index: Int): Row = screen[index]

    fun resize(newCols: Int, newRows: Int) {
        val c = newCols.coerceIn(2, 1000)
        val r = newRows.coerceIn(2, 500)
        if (c == cols && r == rows) return
        val oldRows = rows
        rows = r
        main = fit(main, r, oldRows, c, keepHistory = true)
        alt = fit(alt, r, oldRows, c, keepHistory = false)
        screen = if (wasAlternate) alt else main
        if (c > tabs.size) tabs = tabStops(c)
        cols = c
        top = 0
        bottom = r - 1
        x = x.coerceAtMost(c - 1)
        y = y.coerceIn(0, r - 1)
        pendingWrap = false
    }

    private var wasAlternate = false

    private fun fit(old: Array<Row>, r: Int, oldRows: Int, c: Int, keepHistory: Boolean): Array<Row> {
        val active = (old === main) != wasAlternate
        val cursor = if (active) y else (if (keepHistory) saved.y else savedAlt.y)
        var list = old.toMutableList()
        if (r < oldRows) {
            val drop = (cursor - (r - 1)).coerceIn(0, oldRows - r)
            if (keepHistory) repeat(drop) { remember(list[it]) }
            list = list.subList(drop, drop + r).toMutableList()
            if (active) y -= drop
        } else {
            val back = if (keepHistory) minOf(r - oldRows, history.size) else 0
            repeat(back) {
                list.add(0, history.removeLast())
                scrolledLines--
            }
            if (active) y += back
            while (list.size < r) list.add(Row(c, DEFAULT))
        }
        list.forEach { it.ensure(c) }
        return list.toTypedArray()
    }

    private fun remember(row: Row) {
        history.addLast(row)
        scrolledLines++
        if (history.size > HISTORY) history.removeFirst()
    }

    // ── Input ───────────────────────────────────────────────────────────────

    private var codepoint = 0
    private var continuation = 0
    private var state = GROUND
    private val params = IntArray(32)
    private var paramCount = 0
    /** Bit i: parameter i follows a colon, so it belongs to the one before. */
    private var colons = 0
    private var prefix = 0
    private var intermediate = 0
    private val osc = StringBuilder()

    fun feed(data: ByteArray, length: Int = data.size) {
        for (i in 0 until length) {
            val b = data[i].toInt() and 0xFF
            if (continuation > 0) {
                if (b and 0xC0 == 0x80) {
                    codepoint = codepoint shl 6 or (b and 0x3F)
                    if (--continuation == 0) accept(codepoint)
                    continue
                }
                continuation = 0
                accept(0xFFFD)
            }
            when {
                b < 0x80 -> accept(b)
                b in 0xC2..0xDF -> { codepoint = b and 0x1F; continuation = 1 }
                b in 0xE0..0xEF -> { codepoint = b and 0x0F; continuation = 2 }
                b in 0xF0..0xF4 -> { codepoint = b and 0x07; continuation = 3 }
                else -> accept(0xFFFD)
            }
        }
    }

    private fun accept(c: Int) {
        if (state == OSC || state == IGNORE_STRING) return string(c)
        if (state == STRING_END) {
            if (state == STRING_END) finishString()
            state = if (c == '\\'.code) GROUND else ESCAPE
            if (c == '\\'.code) return
        }
        when (c) {
            0x1B -> { state = ESCAPE; intermediate = 0; return }
            0x18, 0x1A -> { state = GROUND; return }
        }
        if (c < 0x20) return control(c)
        when (state) {
            GROUND -> if (c != 0x7F) print(c)
            ESCAPE -> escape(c)
            CSI -> csi(c)
        }
    }

    private fun string(c: Int) {
        when {
            c == 0x07 -> { finishString(); state = GROUND }
            c == 0x1B -> { stringIsOsc = state == OSC; state = STRING_END }
            c == 0x18 || c == 0x1A -> { osc.clear(); state = GROUND }
            state == OSC && osc.length < 1 shl 20 -> osc.appendCodePoint(c)
        }
    }

    private var stringIsOsc = false

    private fun finishString() {
        val text = osc.toString()
        osc.clear()
        if (state == STRING_END && !stringIsOsc) return
        val value = text.substringAfter(';', "")
        when (text.substringBefore(';')) {
            "0", "2" -> title = value.take(200)
            "10", "11" -> if (value == "?") {
                val color = if (text.startsWith("10")) "eeee/eeee/eeee" else "0000/0000/0000"
                answer("\u001b]${text.substringBefore(';')};rgb:$color\u001b\\")
            }
            "52" -> {
                val data = value.substringAfter(';', "")
                if (data != "?") runCatching { clipboard = java.util.Base64.getMimeDecoder().decode(data).decodeToString() }
            }
        }
    }

    private fun answer(text: String) = reply(text.toByteArray())

    private fun control(c: Int) {
        when (c) {
            0x08 -> { if (x > 0) x--; pendingWrap = false }
            0x09 -> tab(1)
            0x0A, 0x0B, 0x0C -> lineFeed()
            0x0D -> { x = 0; pendingWrap = false }
            0x0E -> shift = 1
            0x0F -> shift = 0
        }
    }

    private fun tab(n: Int) {
        repeat(n.coerceAtMost(cols)) {
            if (x < cols - 1) x++
            while (x < cols - 1 && !tabs[x]) x++
        }
        pendingWrap = false
    }

    private fun lineFeed() {
        pendingWrap = false
        if (y == bottom) scrollUp(1) else if (y < rows - 1) y++
    }

    private fun print(raw: Int) {
        val c = if (charsets[shift] && raw in 0x5F..0x7E) DRAWING[raw - 0x5F].code else raw
        val w = charWidth(c)
        if (w == 0) return combine(c)
        if (pendingWrap || (w == 2 && x == cols - 1)) {
            if (autoWrap) {
                screen[y].wrapped = true
                x = 0
                lineFeed()
            } else if (w == 2 && x == cols - 1) {
                return
            }
            pendingWrap = false
        }
        val row = screen[y]
        if (insertMode) shiftRight(row, w)
        // Half of a wide character can't stay.
        if (row.text[x] == WIDE_TAIL && x > 0) row.text[x - 1] = ' '.code
        val end = x + w
        if (end < cols && row.text[end] == WIDE_TAIL) row.text[end] = ' '.code
        row.marks?.let { m -> for (i in x until end) m.remove(i) }
        row.text[x] = c
        row.style[x] = style
        if (w == 2) {
            row.text[x + 1] = WIDE_TAIL
            row.style[x + 1] = style
        }
        last = c
        if (end >= cols) {
            x = cols - 1
            pendingWrap = true
        } else {
            x = end
        }
    }

    private fun combine(c: Int) {
        if (c < 0x300) return
        var at = if (pendingWrap) x else x - 1
        if (at < 0) return
        val row = screen[y]
        if (row.text[at] == WIDE_TAIL && at > 0) at--
        val marks = row.marks ?: HashMap<Int, String>().also { row.marks = it }
        val old = marks[at].orEmpty()
        if (old.length < 16) marks[at] = old + String(Character.toChars(c))
    }

    private fun shiftRight(row: Row, n: Int) {
        val count = n.coerceAtMost(cols - x)
        row.text.copyInto(row.text, x + count, x, cols - count)
        row.style.copyInto(row.style, x + count, x, cols - count)
        row.marks = null
        row.clear(x, x + count, blank())
    }

    private fun escape(c: Int) {
        if (c in 0x20..0x2F) { intermediate = c; return }
        state = GROUND
        when (intermediate) {
            '('.code -> { charsets[0] = c == '0'.code; return }
            ')'.code -> { charsets[1] = c == '0'.code; return }
            '#'.code -> {
                if (c == '8'.code) for (r in screen) { r.text.fill('E'.code, 0, cols); r.style.fill(DEFAULT, 0, cols) }
                return
            }
            0 -> Unit
            else -> return
        }
        when (c.toChar()) {
            '[' -> {
                state = CSI
                params.fill(-1)
                paramCount = 0
                colons = 0
                prefix = 0
            }
            ']' -> { osc.clear(); state = OSC }
            'P', 'X', '^', '_' -> { osc.clear(); state = IGNORE_STRING }
            '7' -> save()
            '8' -> restore()
            'D' -> lineFeed()
            'E' -> { x = 0; lineFeed() }
            'M' -> { pendingWrap = false; if (y == top) scrollDown(1) else if (y > 0) y-- }
            'H' -> tabs[x] = true
            'c' -> reset()
            '=' -> applicationKeypad = true
            '>' -> applicationKeypad = false
        }
    }

    private fun csi(c: Int) {
        when (c) {
            in '0'.code..'9'.code -> {
                if (paramCount == 0) paramCount = 1
                val i = paramCount - 1
                if (i < params.size) params[i] = (params[i].coerceAtLeast(0) * 10 + (c - '0'.code)).coerceAtMost(99_999)
            }
            ';'.code, ':'.code -> {
                if (paramCount == 0) paramCount = 1
                paramCount++
                if (c == ':'.code && paramCount <= params.size) colons = colons or (1 shl (paramCount - 1))
            }
            in 0x3C..0x3F -> prefix = c
            in 0x20..0x2F -> intermediate = c
            in 0x40..0x7E -> {
                state = GROUND
                paramCount = paramCount.coerceAtMost(params.size)
                run(c.toChar())
                intermediate = 0
            }
        }
    }

    private fun arg(i: Int, default: Int) = if (i < paramCount && params[i] >= 0) params[i] else default
    private fun count() = arg(0, 1).coerceAtLeast(1)

    private fun run(c: Char) {
        if (intermediate == '!'.code && c == 'p') return softReset()
        if (intermediate == '$'.code && c == 'p') {
            if (prefix == '?'.code) answer("\u001b[?${arg(0, 0)};${modeState(arg(0, 0))}\$y")
            return
        }
        if (intermediate != 0) return
        when (prefix) {
            '?'.code -> when (c) {
                'h' -> for (i in 0 until paramCount) privateMode(params[i], true)
                'l' -> for (i in 0 until paramCount) privateMode(params[i], false)
                'J' -> eraseDisplay(arg(0, 0))
                'K' -> eraseLine(arg(0, 0))
                'n' -> if (arg(0, 0) == 6) answer("\u001b[?${y + 1};${x + 1}R")
            }
            '>'.code -> if (c == 'c') answer("\u001b[>41;354;0c")
            0 -> plain(c)
        }
    }

    private fun plain(c: Char) {
        when (c) {
            'A' -> move(x, (y - count()).coerceAtLeast(if (y >= top) top else 0))
            'B', 'e' -> move(x, (y + count()).coerceAtMost(if (y <= bottom) bottom else rows - 1))
            'C', 'a' -> move(x + count(), y)
            'D' -> move(x - count(), y)
            'E' -> move(0, (y + count()).coerceAtMost(if (y <= bottom) bottom else rows - 1))
            'F' -> move(0, (y - count()).coerceAtLeast(if (y >= top) top else 0))
            'G', '`' -> move(arg(0, 1).coerceAtLeast(1) - 1, y)
            'H', 'f' -> {
                val base = if (originMode) top else 0
                val limit = if (originMode) bottom else rows - 1
                move(arg(1, 1).coerceAtLeast(1) - 1, (base + arg(0, 1).coerceAtLeast(1) - 1).coerceAtMost(limit))
            }
            'd' -> move(x, (if (originMode) top else 0) + arg(0, 1).coerceAtLeast(1) - 1)
            'I' -> tab(count())
            'Z' -> {
                repeat(count().coerceAtMost(cols)) {
                    if (x > 0) x--
                    while (x > 0 && !tabs[x]) x--
                }
                pendingWrap = false
            }
            'J' -> eraseDisplay(arg(0, 0))
            'K' -> eraseLine(arg(0, 0))
            'L' -> if (y in top..bottom) { scrollRegion(y, bottom, -count()); x = 0; pendingWrap = false }
            'M' -> if (y in top..bottom) { scrollRegion(y, bottom, count()); x = 0; pendingWrap = false }
            'S' -> scrollUp(count())
            'T' -> if (paramCount <= 1) scrollDown(count())
            '@' -> { shiftRight(screen[y], count()); pendingWrap = false }
            'P' -> {
                val row = screen[y]
                val n = count().coerceAtMost(cols - x)
                row.text.copyInto(row.text, x, x + n, cols)
                row.style.copyInto(row.style, x, x + n, cols)
                row.marks = null
                row.clear(cols - n, cols, blank())
                pendingWrap = false
            }
            'X' -> { screen[y].clear(x, (x + count()).coerceAtMost(cols), blank()); pendingWrap = false }
            'b' -> if (last != 0) repeat(count().coerceAtMost(cols * rows)) { print(last) }
            'g' -> when (arg(0, 0)) { 0 -> tabs[x] = false; 3 -> tabs.fill(false) }
            'h' -> if (arg(0, 0) == 4) insertMode = true
            'l' -> if (arg(0, 0) == 4) insertMode = false
            'm' -> attributes()
            'n' -> when (arg(0, 0)) { 5 -> answer("\u001b[0n"); 6 -> answer("\u001b[${y + 1 - (if (originMode) top else 0)};${x + 1}R") }
            'c' -> answer("\u001b[?62;22c")
            'r' -> {
                val t = arg(0, 1).coerceAtLeast(1) - 1
                val b = arg(1, rows).let { if (it == 0) rows else it }.coerceAtMost(rows) - 1
                if (t < b) {
                    top = t
                    bottom = b
                    move(0, if (originMode) top else 0)
                }
            }
            's' -> save()
            'u' -> restore()
            't' -> if (arg(0, 0) == 18) answer("\u001b[8;$rows;${cols}t")
        }
    }

    private fun move(toX: Int, toY: Int) {
        x = toX.coerceIn(0, cols - 1)
        y = toY.coerceIn(0, rows - 1)
        pendingWrap = false
    }

    private fun privateMode(mode: Int, on: Boolean) {
        when (mode) {
            1 -> applicationCursor = on
            6 -> { originMode = on; move(0, if (on) top else 0) }
            7 -> autoWrap = on
            25 -> cursorVisible = on
            47, 1047 -> alternate(on)
            1048 -> if (on) save() else restore()
            1049 -> if (on) {
                if (!alternate) save()
                alternate(true)
                screen.forEach { it.clear(0, cols, DEFAULT) }
            } else {
                alternate(false)
                restore()
            }
            1000, 1002, 1003 -> mouse = if (on) mode else 0
            1004 -> focusEvents = on
            1006 -> mouseSgr = on
            2004 -> bracketedPaste = on
        }
    }

    private fun modeState(mode: Int): Int {
        val on = when (mode) {
            1 -> applicationCursor
            6 -> originMode
            7 -> autoWrap
            25 -> cursorVisible
            47, 1047, 1049 -> alternate
            1000, 1002, 1003 -> mouse == mode
            1004 -> focusEvents
            1006 -> mouseSgr
            2004 -> bracketedPaste
            else -> return 0
        }
        return if (on) 1 else 2
    }

    private fun alternate(on: Boolean) {
        wasAlternate = on
        screen = if (on) alt else main
        pendingWrap = false
    }

    private fun save() {
        val s = Saved(x, y, style, originMode, charsets[0])
        if (alternate) savedAlt = s else saved = s
    }

    private fun restore() {
        val s = if (alternate) savedAlt else saved
        style = s.style
        originMode = s.origin
        charsets[0] = s.drawing
        move(s.x, s.y)
    }

    private fun softReset() {
        cursorVisible = true
        originMode = false
        insertMode = false
        autoWrap = true
        applicationCursor = false
        applicationKeypad = false
        style = DEFAULT
        top = 0
        bottom = rows - 1
        charsets.fill(false)
        shift = 0
    }

    private fun reset() {
        softReset()
        alternate(false)
        mouse = 0
        mouseSgr = false
        focusEvents = false
        bracketedPaste = false
        tabs = tabStops(cols)
        (main + alt).forEach { it.clear(0, it.text.size, DEFAULT) }
        saved = Saved()
        savedAlt = Saved()
        move(0, 0)
    }

    /** Erased cells keep the current background colour, but no other attribute. */
    private fun blank(): Long = DEFAULT and BG_MASK.inv() or (style and BG_MASK)

    private fun eraseLine(mode: Int) {
        val row = screen[y]
        when (mode) {
            0 -> { row.clear(x, cols, blank()); row.wrapped = false }
            1 -> row.clear(0, x + 1, blank())
            2 -> { row.clear(0, cols, blank()); row.wrapped = false }
        }
        pendingWrap = false
    }

    private fun eraseDisplay(mode: Int) {
        when (mode) {
            0 -> { eraseLine(0); for (i in y + 1 until rows) wipe(i) }
            1 -> { eraseLine(1); for (i in 0 until y) wipe(i) }
            2 -> for (i in 0 until rows) wipe(i)
            3 -> history.clear()
        }
        pendingWrap = false
    }

    private fun wipe(i: Int) {
        screen[i].clear(0, cols, blank())
        screen[i].wrapped = false
    }

    private fun scrollUp(n: Int) = scrollRegion(top, bottom, n)
    private fun scrollDown(n: Int) = scrollRegion(top, bottom, -n)

    /** Positive [by] moves lines up. */
    private fun scrollRegion(from: Int, to: Int, by: Int) {
        val n = kotlin.math.abs(by).coerceAtMost(to - from + 1)
        repeat(n) {
            if (by > 0) {
                val gone = screen[from]
                for (i in from until to) screen[i] = screen[i + 1]
                screen[to] = Row(cols, blank())
                if (from == 0 && !alternate) remember(gone)
            } else {
                for (i in to downTo from + 1) screen[i] = screen[i - 1]
                screen[from] = Row(cols, blank())
            }
        }
    }

    private fun attributes() {
        if (paramCount == 0) { style = DEFAULT; return }
        var i = 0
        while (i < paramCount) {
            val p = params[i].coerceAtLeast(0)
            val sub = i + 1 < paramCount && colons ushr (i + 1) and 1 == 1
            when (p) {
                0 -> style = DEFAULT
                1 -> style = style or BOLD
                2 -> style = style or DIM
                3 -> style = style or ITALIC
                4 -> style = if (sub && params[i + 1] == 0) style and UNDERLINE.inv() else style or UNDERLINE
                7 -> style = style or INVERSE
                8 -> style = style or HIDDEN
                9 -> style = style or STRIKE
                21 -> style = style or UNDERLINE
                22 -> style = style and (BOLD or DIM).inv()
                23 -> style = style and ITALIC.inv()
                24 -> style = style and UNDERLINE.inv()
                27 -> style = style and INVERSE.inv()
                28 -> style = style and HIDDEN.inv()
                29 -> style = style and STRIKE.inv()
                in 30..37 -> foreground(p - 30)
                39 -> foreground(DEFAULT_COLOR)
                in 40..47 -> background(p - 40)
                49 -> background(DEFAULT_COLOR)
                in 90..97 -> foreground(p - 90 + 8)
                in 100..107 -> background(p - 100 + 8)
                38, 48 -> {
                    var end = i + 1
                    while (end < paramCount && colons ushr end and 1 == 1) end++
                    val color: Int?
                    if (sub) { // 38:5:n, 38:2:r:g:b or 38:2::r:g:b
                        val n = end - i - 1
                        color = when (params[i + 1]) {
                            5 -> if (n >= 2) palette(params[i + 2]) else null
                            2 -> if (n >= 4) rgb(end - 3) else null
                            else -> null
                        }
                        i = end - 1
                    } else {
                        color = when (arg(i + 1, -1)) {
                            5 -> palette(arg(i + 2, 0)).also { i += 2 }
                            2 -> rgb(i + 2).also { i += 4 }
                            else -> null
                        }
                    }
                    if (color != null) if (p == 38) foreground(color) else background(color)
                }
            }
            i++
            while (i < paramCount && colons ushr i and 1 == 1) i++
        }
    }

    private fun palette(n: Int) = n.coerceIn(0, 255)
    private fun rgb(at: Int) = RGB or (channel(at) shl 16) or (channel(at + 1) shl 8) or channel(at + 2)
    private fun channel(i: Int) = arg(i, 0).coerceIn(0, 255)
    private fun foreground(c: Int) { style = style and FG_MASK.inv() or c.toLong() }
    private fun background(c: Int) { style = style and BG_MASK.inv() or (c.toLong() shl 25) }

    // ── Reading ─────────────────────────────────────────────────────────────

    /** Row by position over history and screen: 0 is the oldest line, history.size the top of the screen. */
    fun rowAt(index: Int): Row? = when {
        index < 0 -> null
        index < history.size -> history[index]
        index < history.size + rows -> screen[index - history.size]
        else -> null
    }

    /** The text between two positions in reading order, both included. */
    fun copy(fromRow: Int, fromCol: Int, toRow: Int, toCol: Int): String {
        val out = StringBuilder()
        for (r in fromRow..toRow) {
            val row = rowAt(r) ?: continue
            val start = if (r == fromRow) fromCol else 0
            val end = (if (r == toRow) toCol + 1 else cols).coerceAtMost(minOf(cols, row.text.size))
            val line = StringBuilder()
            for (i in start until end) {
                if (row.text[i] == WIDE_TAIL) continue
                line.appendCodePoint(row.text[i])
                row.marks?.get(i)?.let(line::append)
            }
            if (row.wrapped && r != toRow) out.append(line)
            else {
                out.append(line.trimEnd())
                if (r != toRow) out.append('\n')
            }
        }
        return out.toString()
    }

    fun screenText(): String = (0 until rows).joinToString("\n") { copy(history.size + it, 0, history.size + it, cols - 1) }

    companion object {
        const val HISTORY = 10_000
        const val WIDE_TAIL = -1
        const val DEFAULT_COLOR = 256
        /** Marks a 24-bit colour; without it the value is a palette index or [DEFAULT_COLOR]. */
        const val RGB = 1 shl 24
        const val FG_MASK = 0x1FFFFFFL
        const val BG_MASK = 0x1FFFFFFL shl 25
        const val DEFAULT = DEFAULT_COLOR.toLong() or (DEFAULT_COLOR.toLong() shl 25)
        const val BOLD = 1L shl 50
        const val DIM = 1L shl 51
        const val ITALIC = 1L shl 52
        const val UNDERLINE = 1L shl 53
        const val INVERSE = 1L shl 54
        const val HIDDEN = 1L shl 55
        const val STRIKE = 1L shl 56

        private const val GROUND = 0
        private const val ESCAPE = 1
        private const val CSI = 2
        private const val OSC = 3
        private const val IGNORE_STRING = 4
        private const val STRING_END = 5
        private const val DRAWING = " ◆▒␉␌␍␊°±␤␋┘┐┌└┼⎺⎻─⎼⎽├┤┴┬│≤≥π≠£·"
    }
}

/** Columns a character takes: 0 for marks, 2 for East Asian wide characters and emoji. */
internal fun charWidth(c: Int): Int {
    if (c < 0x300) return 1
    when (Character.getType(c).toByte()) {
        Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.FORMAT -> return 0
    }
    val wide = c in 0x1100..0x115F || c in 0x231A..0x231B || c in 0x23E9..0x23EC || c == 0x23F0 || c == 0x23F3 ||
        c in 0x25FD..0x25FE || c in 0x2614..0x2615 || c in 0x2648..0x2653 || c == 0x267F || c == 0x2693 || c == 0x26A1 ||
        c in 0x26AA..0x26AB || c in 0x26BD..0x26BE || c in 0x26C4..0x26C5 || c == 0x26CE || c == 0x26D4 || c == 0x26EA ||
        c in 0x26F2..0x26F3 || c == 0x26F5 || c == 0x26FA || c == 0x26FD || c == 0x2705 || c in 0x270A..0x270B ||
        c == 0x2728 || c == 0x274C || c == 0x274E || c in 0x2753..0x2755 || c == 0x2757 || c in 0x2795..0x2797 ||
        c == 0x27B0 || c == 0x27BF || c in 0x2B1B..0x2B1C || c == 0x2B50 || c == 0x2B55 ||
        c in 0x2E80..0x303E || c in 0x3041..0x33FF || c in 0x3400..0x4DBF || c in 0x4E00..0x9FFF || c in 0xA000..0xA4CF ||
        c in 0xA960..0xA97F || c in 0xAC00..0xD7A3 || c in 0xF900..0xFAFF || c in 0xFE30..0xFE6F || c in 0xFF00..0xFF60 ||
        c in 0xFFE0..0xFFE6 || c == 0x1F004 || c == 0x1F0CF || c == 0x1F18E || c in 0x1F191..0x1F19A || c in 0x1F200..0x1F320 ||
        c in 0x1F32D..0x1F335 || c in 0x1F337..0x1F37C || c in 0x1F37E..0x1F393 || c in 0x1F3A0..0x1F3CA ||
        c in 0x1F3CF..0x1F3D3 || c in 0x1F3E0..0x1F3F0 || c == 0x1F3F4 || c in 0x1F3F8..0x1F43E || c == 0x1F440 ||
        c in 0x1F442..0x1F4FC || c in 0x1F4FF..0x1F53D || c in 0x1F54B..0x1F567 || c in 0x1F595..0x1F596 || c == 0x1F5A4 ||
        c in 0x1F5FB..0x1F64F || c in 0x1F680..0x1F6C5 || c == 0x1F6CC || c in 0x1F6D0..0x1F6D2 || c in 0x1F6D5..0x1F6DF ||
        c in 0x1F6EB..0x1F6EC || c in 0x1F6F4..0x1F6FC || c in 0x1F7E0..0x1F7EB || c in 0x1F90C..0x1F9FF ||
        c in 0x1FA70..0x1FAFF || c in 0x20000..0x3FFFD
    return if (wide) 2 else 1
}
