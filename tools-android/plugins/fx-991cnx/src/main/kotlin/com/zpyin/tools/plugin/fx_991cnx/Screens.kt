package com.zpyin.tools.plugin.fx_991cnx

/** Screens that lie on top of a mode and close when something has been chosen. */
interface Overlay { /** It is the first screen of a mode and stays. */ val fixed: Boolean get() = false }

/** Drawing shared by several screens. */
object Draw {
    /** Draws an expression at ([x], [top]), moved sideways by [scroll] dots inside [left] until [right]. */
    fun line(l: Lcd, box: Layout.RowBox, x: Int, top: Int, scroll: Int = 0, left: Int = 0, right: Int = Lcd.W, caret: Caret? = null) {
        l.clip(left, 0, right, Lcd.H) { box.draw(Pen(l, caret, false), x - scroll, top + box.up) }
    }

    /** Finds where the caret of [box] would be drawn. */
    fun locate(box: Layout.RowBox, c: Caret) { scratch.clip(0, 0, 0, 0) { box.draw(Pen(scratch, c, false), 0, box.up) } }
    private val scratch = Lcd()

    /** The bar at the right edge that tells which of the [pages] is shown. */
    fun bar(l: Lcd, page: Int, pages: Int) {
        if (pages < 2) return
        val y = page * Lcd.H / pages; val end = (page + 1) * Lcd.H / pages
        l.rect(189, y, 2, end - y); l.rect(188, y + 1, 4, end - y - 2)
    }

    fun right(l: Lcd, t: String, y: Int) = l.text(t, 193 - l.width(t), y)

    /** One line for an expression, which moves sideways to keep the cursor in view. */
    class Field(val editor: Editor) {
        private var scroll = 0
        fun draw(l: Lcd, x: Int, top: Int, on: Boolean, left: Int = 0, layout: Layout = Layout(!editor.math), end: Int = 0) {
            val box = layout.row(editor.root)
            val c = editor.caret(on)
            locate(box, c)
            val wide = Lcd.W - x - 2
            if (box.w <= wide) scroll = 0 else {
                val edge = if (c.x < box.w) 14 else end
                if (c.x - scroll > wide - edge) scroll = c.x - wide + edge
                if (c.x - scroll < 14) scroll = maxOf(0, c.x - 14)
            }
            val cutLeft = scroll > 0; val cutRight = box.w - scroll > wide
            // An expression higher than the display moves up until the cursor is in view.
            val lift = if (box.up + box.down <= Lcd.H - top) 0 else (c.bottom + 1 - (Lcd.H - top)).coerceAtLeast(0)
            line(l, box, x, top - lift, scroll, if (cutLeft) maxOf(left, x) + 10 else left, if (cutRight) 178 else Lcd.W, c)
            val mid = top - lift + box.up + 2
            if (cutLeft) l.picture(Art.MORE_SOLID_LEFT, maxOf(left, x) + 1, mid)
            if (cutRight) l.picture(Art.MORE_SOLID, 180, mid)
        }
    }

    /** The label of a value and the value being typed or shown after it. */
    fun value(l: Lcd, r: Row, x: Int, y: Int) = line(l, Layout(true).row(r), x, y)
}

/** Linear expressions, broken after 17 characters wherever that falls. */
class Wrapped(row: Row, private val small: Boolean = false) {
    private class Cell(val c: Char, val token: Int)
    private val per = if (small) 31 else 17
    private val lines = ArrayList<ArrayList<Cell>>().apply { add(ArrayList()) }
    init {
        row.nodes.forEachIndexed { i, n ->
            val id = (n as? Tok)?.id ?: "?"
            for (c in if (id == Ch.TEN) TIMES + BASE else Lex.show(id)) {
                lines.last() += Cell(c, i)
                if (lines.last().size == per) lines += ArrayList<Cell>()
            }
            if (id == ":" && lines.last().isNotEmpty()) lines += ArrayList<Cell>()
        }
    }
    val size get() = lines.size

    /** The line and the column where the token [at] begins. */
    fun place(at: Int): Pair<Int, Int> {
        for (k in lines.indices) for (j in lines[k].indices) if (lines[k][j].token >= at) return k to j
        return lines.size - 1 to lines.last().size
    }

    fun draw(l: Lcd, k: Int, y: Int) {
        val w = if (small) 6 else 11
        lines[k].forEachIndexed { j, cell ->
            val x = 1 + w * j
            when {
                cell.c != TIMES[0] && cell.c != BASE[0] -> l.text(cell.c.toString(), x, y, if (small) Glyphs.MID else Glyphs.BIG)
                small -> l.text(if (cell.c == TIMES[0]) "×" else "ᴇ", x, y, Glyphs.MID)
                else -> { val left = cell.c == TIMES[0]; l.clip(x, 0, x + 11, Lcd.H) { l.bits(Glyphs.TEN_TYPED, 22, if (left) x else x - 11, y) } }
            }
        }
    }

    fun caret(l: Lcd, c: Caret, y: Int, col: Int) {
        if (!c.visible) return
        val w = if (small) 6 else 11; val x = 1 + w * col; val h = if (small) 9 else 13
        when (c.shape) {
            Caret.Shape.BLOCK -> l.rect(x, y + h - 2, w - 1, 2)
            Caret.Shape.FULL -> l.rect(x, y, w - 1, h - 1)
            else -> l.rect(x - 1, y, if (small) 2 else 3, h)
        }
    }

    private companion object { const val TIMES = "\uF001"; const val BASE = "\uF002" }
}

/** The main menu: ten modes, of which eight are seen at a time. */
class MainMenu(m: Machine) : Screen(m), Overlay {
    var at = m.app.ordinal; private set
    private var first = if (at >= 8) 1 else 0
    override val status get() = Status(up = first > 0, down = first == 0)
    override fun key(k: Key, mod: Mod) {
        val n = App.entries.size
        when (k) {
            Key.LEFT -> at = (at + n - 1) % n
            Key.RIGHT -> at = (at + 1) % n
            Key.UP -> if (at >= 4) at -= 4
            Key.DOWN -> if (at / 4 < (n - 1) / 4) at = minOf(at + 4, n - 1)
            Key.EXE -> m.open(App.entries[at])
            Key.AC -> m.pop()
            Key.NEG -> m.open(App.RATIO)
            else -> k.digit?.takeIf { it in 1..9 }?.let { m.open(App.entries[it - 1]) }
        }
        if (at / 4 < first) first = at / 4
        if (at / 4 > first + 1) first = at / 4 - 1
    }

    override fun draw(l: Lcd) {
        for (i in first * 4 until minOf(first * 4 + 8, App.entries.size)) {
            val x = 48 * (i % 4); val y = 24 * (i / 4 - first)
            if (i == at) {
                l.rect(x + 1, y + 1, 46, 22); l.set(x + 1, y + 1, Lcd.WHITE); l.set(x + 46, y + 1, Lcd.WHITE); l.set(x + 1, y + 22, Lcd.WHITE)
                l.picture(light(Art.MODES[i]), x + 8, y + 4)
                l.rect(x + 40, y + 13, 7, 1, Lcd.WHITE); l.rect(x + 39, y + 14, 8, 9, Lcd.WHITE)
                l.picture(Art.NUMBERS[i], x + 41, y + 15)
            } else {
                l.picture(Art.MODES[i], x + 8, y + 4)
                l.rect(x + 47, y + 2, 1, 11); l.rect(x + 2, y + 23, 45, 1)
                l.rect(x + 40, y + 13, 8, 1); l.rect(x + 39, y + 14, 9, 9)
                l.picture(light(Art.NUMBERS[i]), x + 41, y + 15)
            }
        }
        l.text(name(at), 1, 50)
    }
    private fun light(p: Array<String>) = Array(p.size) { p[it].replace('#', '_') }
    private fun name(i: Int) = "${App.entries[i].key}:${m.say(App.entries[i].label)}"
    override val spoken get() = name(at)
}

/** An entry of a menu, chosen with the key [key] and drawn at column [x] of text row [row]. */
class Item(val key: Char, val label: String, val row: Int, val x: Int = 1, val small: Boolean = false, val action: () -> Unit)

/** One page of a menu. */
class Page(val items: List<Item>, val title: List<String> = emptyList())

/** A menu whose entries are chosen by their numbers; ▲ and ▼ turn its pages. */
class MenuScreen(m: Machine, val pages: List<Page>, private val root: Boolean = false) : Screen(m), Overlay {
    var page = 0; private set
    override val fixed get() = root
    override val status get() = nested()
    override fun key(k: Key, mod: Mod) {
        when (k) {
            Key.UP -> page = (page + pages.size - 1) % pages.size
            Key.DOWN -> page = (page + 1) % pages.size
            Key.LEFT -> if (m.stack.size > 2 && m.stack[m.stack.size - 2] is Overlay) m.pop()
            Key.AC -> if (!root) m.closeMenus()
            else -> choose(k.digit?.let { '0' + it } ?: k.variable?.get(0) ?: return)
        }
    }
    fun choose(c: Char) { pages[page].items.find { it.key == c }?.action?.invoke() }
    override fun draw(l: Lcd) {
        val p = pages[page]
        p.title.forEachIndexed { i, t -> l.text(m.say(t), 1, 16 * i) }
        for (i in p.items) if (i.small) l.text("${i.key}:${i.label}", i.x, 10 * i.row, Glyphs.MID) else l.text("${i.key}:${m.say(i.label)}", i.x, 16 * i.row)
        Draw.bar(l, page, pages.size)
    }
    override val spoken get() = (pages[page].title + pages[page].items.map { "${it.key} ${it.label}" }).joinToString("，")

    companion object {
        /** Lines of text below one another, four to a page (fewer below a [title]). */
        fun rows(m: Machine, items: List<Pair<String, () -> Unit>>, title: List<String> = emptyList(), root: Boolean = false) =
            MenuScreen(m, items.chunked(4 - title.size).map { c -> Page(c.mapIndexed { i, (t, f) -> Item('1' + i, t, i + title.size, action = f) }, title) }, root)

        /** Short names in [cols] columns. */
        fun grid(items: List<Pair<String, () -> Unit>>, cols: Int, from: Int = 0, title: List<String> = emptyList(), start: Char = '1'): List<Item> {
            val x = when (cols) { 3 -> intArrayOf(1, 67, 133); else -> intArrayOf(1, 100) }
            return items.mapIndexed { i, (t, f) -> Item(KEYS[KEYS.indexOf(start) + i], t, from + title.size + i / cols, x[i % cols], action = f) }
        }

        /** Names in the small font, six rows of [cols] columns. */
        fun small(items: List<Pair<String, () -> Unit>>, cols: Int) = items.mapIndexed { i, (t, f) -> Item(KEYS[i], t, i / cols, (if (cols == 3) 60 else 96) * (i % cols), true, f) }
        const val KEYS = "123456789ABCDEFM" + Ch.X
    }
}

/** "选择 2~4": asks for one digit. */
class PickScreen(m: Machine, private val title: List<String>, private val range: IntRange, private val root: Boolean = false, private val done: (Int) -> Unit) : Screen(m), Overlay {
    override val fixed get() = root
    override val status get() = nested()
    override fun key(k: Key, mod: Mod) {
        when (k) {
            Key.LEFT -> if (m.stack.size > 1 && m.stack[m.stack.size - 2] is Overlay) m.pop()
            Key.AC -> if (!root) m.closeMenus()
            else -> k.digit?.takeIf { it in range }?.let(done)
        }
    }
    override fun draw(l: Lcd) {
        title.forEachIndexed { i, t -> l.text(m.say(t), 1, 16 * i) }
        l.text(m.say("选择") + " ${range.first}~${range.last}", 1, 48)
    }
    override val spoken get() = title.joinToString("，") + "，选择 ${range.first} 到 ${range.last}"
}

/** A question that = answers with yes and AC with no. */
class AskScreen(m: Machine, private val question: String, private val yes: () -> Unit) : Screen(m), Overlay {
    override fun key(k: Key, mod: Mod) { if (k == Key.EXE) yes() else if (k == Key.AC || k == Key.LEFT) m.pop() }
    override fun draw(l: Lcd) {
        l.text(m.say(question), 1, 0)
        l.text("[=]   :" + m.say("是"), 1, 32); l.text("[AC]  :" + m.say("取消"), 1, 48)
    }
    override val spoken get() = question
}

/** The values of the variables; the key of one recalls it. */
class VariableScreen(m: Machine) : Screen(m), Overlay {
    override fun key(k: Key, mod: Mod) {
        val v = k.variable
        if (v != null) { m.closeMenus(); m.top.let { if (it is Recalls) it.recall(v) else it.edit { e -> e.type(v) } } }
        else if (k == Key.AC || k == Key.LEFT) m.pop()
    }

    override fun draw(l: Lcd) {
        val lay = Layout(true)
        for ((i, n) in Lex.VARS.withIndex()) {
            val x = 96 * (i % 2); val y = 12 * (i / 2)
            l.clip(x, 0, x + 95, Lcd.H) {
                l.text("$n=", x, y, Glyphs.MID)
                lay.small(m.format.inline(m.variable(n))).draw(Pen(l, null, false), x + 12, y)
            }
        }
    }
    override val spoken get() = "调用变量"
}

/** Screens that evaluate a recalled variable at once. */
interface Recalls { fun recall(name: String) }

class ErrorScreen(m: Machine, val kind: Err, private val then: () -> Unit, private val cancel: () -> Unit) : Screen(m) {
    override val status = m.top.status?.let { Status(it.math, it.angle, it.complex, digits = it.digits, engineering = it.engineering, memory = it.memory) }
    override fun key(k: Key, mod: Mod) {
        if (k == Key.LEFT || k == Key.RIGHT) { m.pop(); then() } else if (k == Key.AC) { m.pop(); cancel() }
    }
    override fun draw(l: Lcd) {
        l.text(m.say(kind.text), 1, 0)
        l.text("[AC]  :" + m.say("取消"), 1, 32)
        l.text("[ ][ ]:" + m.say("返回"), 1, 48)
        l.picture(Art.ARROW_LEFT, 13, 50); l.picture(Art.ARROW_RIGHT, 46, 50)
    }
    override val spoken get() = kind.text
}

/** The contrast setting: ◀ and ▶ make the display lighter and darker. */
class ContrastScreen(m: Machine) : Screen(m), Overlay {
    override fun key(k: Key, mod: Mod) {
        when (k) {
            Key.LEFT -> m.set.contrast = maxOf(0, m.set.contrast - 1)
            Key.RIGHT -> m.set.contrast = minOf(16, m.set.contrast + 1)
            Key.AC -> m.closeMenus()
            else -> {}
        }
    }
    override fun draw(l: Lcd) {
        l.text(m.say("对比度"), 1, 0)
        l.text(m.say("浅"), 1, 32); m.say("深").let { l.text(it, 193 - l.width(it), 32) }
        l.text("[ ]", 12, 48); l.picture(Art.ARROW_LEFT, 24, 50)
        l.text("[ ]", 149, 48); l.picture(Art.ARROW_RIGHT, 161, 50)
    }
    override val spoken get() = "对比度"
}
