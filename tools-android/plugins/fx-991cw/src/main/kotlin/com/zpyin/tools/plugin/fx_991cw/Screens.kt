package com.zpyin.tools.plugin.fx_991cw

/** Screens that lie on top of an app and close when something has been chosen. */
interface Overlay

/** Drawing shared by several screens. */
object Draw {
    /** Draws an expression at ([x], [top]), moved sideways by [scroll] dots inside [left] until [right]. */
    fun line(l: Lcd, box: Layout.RowBox, x: Int, top: Int, scroll: Int = 0, left: Int = 0, right: Int = Lcd.W, caret: Caret? = null) {
        l.clip(left, 0, right, Lcd.H) { box.draw(Pen(l, caret, caret?.row?.owner != null), x - scroll, top + box.up) }
    }

    /** Finds where the caret of [box] would be drawn. */
    fun locate(box: Layout.RowBox, c: Caret) { scratch.clip(0, 0, 0, 0) { box.draw(Pen(scratch, c, false), 0, box.up) } }
    private val scratch = Lcd()

    fun bar(l: Lcd, first: Int, seen: Int, total: Int, h: Int = Lcd.H) {
        if (total > seen) l.rect(190, (2 * first * h + total) / (2 * total), 2, (2 * seen * h + total) / (2 * total), Lcd.DARK)
    }

    /** A line of the menus: 16 dots high, white on black when chosen. */
    fun menuRow(l: Lcd, r: Int, text: String, chosen: Boolean, sub: Boolean = false, mark: Char? = null, width: Int = 188) {
        val y = 16 * r
        l.text((if (mark != null) " " else "") + text, 1, y + 1)
        when (mark) { '◉' -> l.picture(Art.RADIO_ON, 1, y + 3); '○' -> l.picture(Art.RADIO_OFF, 1, y + 3); '▶' -> l.picture(Art.RUN, 0, y + 3); '⚂' -> l.picture(Art.DIE, 0, y + 3); '¢' -> l.picture(Art.COIN, 0, y + 2) }
        if (chosen) { l.invert(0, y, width, 15) }
        if (sub) l.picture(if (chosen) Art.SUB_LIGHT else Art.SUB_DARK, 178, y + 4)
    }

    /** One-line editor that keeps its cursor in view. */
    class Field(val editor: Editor) {
        private var scroll = 0
        fun draw(l: Lcd, x: Int, top: Int, on: Boolean, left: Int = 0, layout: Layout = Layout(!editor.math)) {
            val box = layout.row(editor.root)
            val c = editor.caret(on)
            locate(box, c)
            val wide = Lcd.W - x - 2
            if (box.w <= wide) scroll = 0 else {
                val edge = if (c.x < box.w) 14 else 0
                if (c.x - scroll > wide - edge) scroll = c.x - wide + edge
                if (c.x - scroll < 14) scroll = maxOf(0, c.x - 14)
            }
            val cutLeft = scroll > 0; val cutRight = box.w - scroll > wide
            line(l, box, x, top, scroll, if (cutLeft) maxOf(left, x) + 10 else left, if (cutRight) 178 else Lcd.W, c)
            val mid = top + box.up + 1
            if (cutLeft) l.picture(Art.MORE_LEFT, maxOf(left, x) - 1, mid)
            if (cutRight) l.picture(Art.MORE, 178, mid)
        }
    }
}

class HomeScreen(m: Machine) : Screen(m) {
    var at = m.app.ordinal; private set
    override fun key(k: Key, shift: Boolean) {
        val n = App.entries.size
        when (k) {
            Key.LEFT -> at = (at + n - 1) % n
            Key.RIGHT -> at = (at + 1) % n
            Key.UP -> if (at >= 3) at -= 3
            Key.DOWN -> if (at / 3 < (n - 1) / 3) at = minOf(at + 3, n - 1)
            Key.PAGE_UP -> at = maxOf(at % 3, at - 6)
            Key.PAGE_DOWN -> at = if (at + 6 < n) at + 6 else n - 1
            Key.OK, Key.EXE -> m.open(App.entries[at])
            Key.SETTINGS -> m.push(QrScreen(m, "https://wes.casio.com", "Get Started"))
            else -> {}
        }
    }

    private var first = 0
    override fun draw(l: Lcd) {
        val r = at / 3
        if (r < first) first = r
        if (r > first + 1) first = r - 1
        for (i in first * 3 until minOf(first * 3 + 6, App.entries.size)) {
            val x = 64 * (i % 3); val y = 32 * (i / 3 - first)
            val name = App.entries[i].label
            if (i < Art.HOME.size) l.picture(Art.HOME[i], x, y) else { l.picture(Art.ICONS[i], x, y + 1); l.label(name, x + X[i], y + 17) }
            if (i == at) {
                l.invert(x, y, 60, 31)
                for ((cx, cy) in listOf(0 to 0, 59 to 0, 0 to 30, 59 to 30)) l.set(x + cx, y + cy, Lcd.WHITE)
            }
        }
        Draw.bar(l, first, 2, (App.entries.size + 2) / 3)
    }
    override val qr get() = "https://wes.casio.com"
    private companion object { val X = intArrayOf(6, 7, 5, 2, 16, 7, 4, 8, 11, 13, 13, 18, 5) }
}

/** An entry of a menu; [mark] is ◉ or ○ for a choice and ▶ for the line that runs something. */
class Item(val label: String, val sub: Boolean = false, val mark: Char? = null, val action: () -> Unit)

/** A list to choose from, below an optional [title]. */
open class MenuScreen(m: Machine, val items: List<Item>, var at: Int = 0, private val title: String? = null, private val onBack: (() -> Unit)? = null, val inApp: Boolean = false) : Screen(m), Overlay {
    private var first = 0
    private val seen get() = if (title == null) 4 else 3
    override fun key(k: Key, shift: Boolean) {
        val n = items.size
        when (k) {
            Key.UP -> at = (at + n - 1) % n
            Key.DOWN -> at = (at + 1) % n
            Key.PAGE_UP -> at = maxOf(0, at - seen)
            Key.PAGE_DOWN -> at = minOf(n - 1, at + seen)
            Key.OK, Key.EXE -> items[at].action()
            Key.RIGHT -> if (items[at].sub) items[at].action()
            Key.BACK -> onBack?.invoke() ?: m.pop()
            Key.LEFT -> if (m.stack.size > 2 && m.stack[m.stack.size - 2] is MenuScreen) m.pop()
            Key.AC -> if (!inApp) m.closeMenus()
            Key.SETTINGS -> if (inApp) m.push(Menus.settings(m))
            else -> {}
        }
    }
    override fun draw(l: Lcd) {
        if (at < first) first = at
        if (at >= first + seen) first = at - seen + 1
        val skip = if (title == null) 0 else 1
        title?.let { l.text(it, 1, 1) }
        for (r in 0 until minOf(seen, items.size - first)) { val i = items[first + r]; Draw.menuRow(l, r + skip, i.label, first + r == at, i.sub, i.mark) }
        Draw.bar(l, first, 4, items.size + skip)
    }
    override val qr get() = "https://wes.casio.com"
}

/** Short names in two columns: scientific constants and unit conversions. */
class ListScreen(m: Machine, val names: List<String>, private val action: (Int) -> Unit) : Screen(m), Overlay {
    var at = 0; private set
    private var first = 0
    override fun key(k: Key, shift: Boolean) {
        val n = names.size
        when (k) {
            Key.LEFT -> at = (at + n - 1) % n
            Key.RIGHT -> at = (at + 1) % n
            Key.UP -> if (at >= 2) at -= 2
            Key.DOWN -> if (at + 2 < n) at += 2 else if (at / 2 < (n - 1) / 2) at = n - 1
            Key.PAGE_UP -> at = maxOf(at % 2, at - 10)
            Key.PAGE_DOWN -> at = minOf(n - 1, at + 10)
            Key.OK, Key.EXE -> action(at)
            Key.BACK -> m.pop()
            Key.AC -> m.closeMenus()
            else -> {}
        }
    }
    override fun draw(l: Lcd) {
        if (at / 2 < first) first = at / 2
        if (at / 2 > first + 4) first = at / 2 - 4
        for (i in first * 2 until minOf(first * 2 + 10, names.size)) cell(l, names[i], i % 2, i / 2 - first, i == at)
        if (names.size > 10) {
            val h = (63 * 5 + names.size / 2) / (names.size + 1)
            l.rect(190, first * (63 - h) / ((names.size + 1) / 2 - 5), 2, h, Lcd.DARK)
        }
    }
    companion object {
        fun cell(l: Lcd, t: String, col: Int, row: Int, chosen: Boolean) {
            val x = 95 * col; val y = 13 * row
            l.text(t, x + 1 + col, y + 1, Glyphs.MID)
            if (chosen) l.invert(x + col, y, 91, 11)
        }
    }
}

/** The values of A to z, opened with VARIABLE. */
class VariableScreen(m: Machine) : Screen(m), Overlay {
    private var at = 0
    /** The value the screen below offers for Store. */
    private val offered = m.base.value
    override val status: Status? get() = null
    private val name get() = Lex.VARS[at]

    override fun key(k: Key, shift: Boolean) {
        when (k) {
            Key.LEFT -> at = (at + 8) % 9
            Key.RIGHT -> at = (at + 1) % 9
            Key.UP -> if (at >= 2) at -= 2
            Key.DOWN -> if (at + 2 < 9) at += 2 else if (at == 7) at = 8
            Key.PAGE_UP -> at = 0
            Key.PAGE_DOWN -> at = 8
            Key.OK, Key.EXE -> m.push(MenuScreen(m, buildList {
                val n = name
                add(Item("Recall") { m.type(n) })
                if (offered != null) add(Item("Store") { m.vars[n] = offered; m.closeMenus() })
                add(Item("Edit") { m.pop(); m.push(editor(n)) })
            }))
            Key.BACK, Key.AC -> m.pop()
            else -> Typing.typed(k, shift)?.let { f -> val e = editor(name); m.push(e); e.edit(f) }
        }
    }

    private fun editor(n: String) = EntryScreen(m, "$n=") { r -> m.vars[n] = m.evaluate(r, m.env()).num() }

    override fun draw(l: Lcd) {
        val lay = Layout(true)
        for ((i, n) in Lex.VARS.withIndex()) {
            val x = 95 * (i % 2); val y = 13 * (i / 2)
            l.clip(x, 0, x + 92, Lcd.H) {
                l.text("$n=", x + 1 + i % 2, y + 1, Glyphs.MID)
                val b = lay.small(m.format.inline(m.variable(n)))
                b.draw(Pen(l, null, false), x + 13 + i % 2, y + 1)
            }
            if (i == at) l.invert(x + i % 2, y, 91, 11)
        }
    }
}

/** "A=" or "f(x)=" and an expression after it. */
class EntryScreen(m: Machine, private val label: String, start: Row = Row(), private val functions: List<String>? = null, private val done: (Row) -> Unit) : Screen(m) {
    private val field = Draw.Field(Editor(m.set.view.math, start))
    override val status get() = plain()
    override fun edit(f: (Editor) -> Unit): Boolean { f(field.editor); return true }
    override fun key(k: Key, shift: Boolean) {
        val e = field.editor
        when (k) {
            Key.EXE, Key.OK -> {
                if (e.empty && functions == null) return
                try { done(e.root) } catch (x: CalcError) { m.error(x.kind) { x.row?.let { e.moveTo(it, x.index) } }; return } catch (_: Stopped) { return }
                m.pop()
            }
            Key.BACK -> m.pop()
            Key.AC -> if (e.empty) m.pop() else e.set(Row())
            Key.FUNCTION -> functions?.let { f -> m.push(MenuScreen(m, f.map { n -> Item("$n${Ch.X})") { m.type(n) } })) }
            Key.CATALOG -> m.push(MenuScreen(m, Menus.catalog(m, emptyList())))
            else -> if (!Typing.key(e, k, shift)) { if (k == Key.UP) e.home() else if (k == Key.DOWN) e.end() }
        }
    }
    override fun draw(l: Lcd) {
        val box = Layout(!field.editor.math).row(field.editor.root)
        val w = label.length * 11
        field.draw(l, 1 + w, 0, m.blink, 1 + w)
        l.text(label, 1, box.up)
    }
}

class ErrorScreen(m: Machine, private val kind: Err, private val then: () -> Unit) : Screen(m) {
    override val status get() = m.stack.getOrNull(m.stack.size - 2)?.status?.let { Status(it.math, it.angle, it.complex, false, false, it.digits, it.engineering) }
    override fun key(k: Key, shift: Boolean) { if (k == Key.OK || k == Key.EXE || k == Key.BACK || k == Key.AC) { m.pop(); then() } }
    override fun draw(l: Lcd) {
        l.text(kind.text, 1, 1)
        l.picture(Art.WARNING, 85, 21)
        Draw.menuRow(l, 3, "Back", true)
    }
    override val qr get() = kind.text
}

/** A message that any of OK, BACK and AC closes. */
class MessageScreen(m: Machine, private val lines: List<String>, private val overlay: Status? = null, private val then: () -> Unit = {}) : Screen(m) {
    override val status get() = overlay
    override fun key(k: Key, shift: Boolean) { if (k == Key.OK || k == Key.EXE || k == Key.BACK || k == Key.AC) { m.pop(); then() } }
    override fun draw(l: Lcd) = lines.forEachIndexed { i, t -> l.text(t, 1, 14 * i) }
}

/** The contents of a calculation as a QR code. */
class QrScreen(m: Machine, text: String, private val title: String? = null) : Screen(m) {
    private val code = Qr.make(text, m.set.qrVersion)
    override fun key(k: Key, shift: Boolean) { if (k == Key.BACK || k == Key.AC || k == Key.OK || k == Key.EXE) m.pop() }
    override fun draw(l: Lcd) {
        title?.split(' ')?.forEachIndexed { i, t -> l.text(t, 1, 1 + 14 * i) }
        if (code == null) { l.text("Not Supported", 1, 0); l.text("(Version 3)", 1, 14); return }
        val k = if (code.size <= 31) 2 else 1
        val x = (Lcd.W - code.size * k) / 2 + (if (title != null) 40 else 0); val y = (Lcd.H - code.size * k) / 2
        for (r in code.indices) for (c in code.indices) if (code[r][c]) l.rect(x + c * k, y + r * k, k, k)
        if (title == null) l.text("1/1", 172, 54, Glyphs.MID)
    }
}

/** A line of a parameter screen. */
class Param(val label: String, var text: () -> Row, val sub: Boolean = false, val open: (() -> Unit)? = null, val set: ((Row) -> Unit)? = null)

/** Parameters to fill in under a title, ending with a line that runs the calculation. */
open class ParamScreen(m: Machine, private val title: List<String>, private val params: List<Param>, private val run: String, private val wide: Boolean = false, private val bare: Boolean = false, private val back: () -> Unit = {}, private val go: () -> Unit) : Screen(m) {
    var at = 0
    private var first = 0
    private var field: Draw.Field? = null
    override val status get() = if (bare) null else plain()
    override val value: Num? get() = null
    private val seen get() = 4 - title.size
    private val width get() = if (wide) 192 else 188
    override fun edit(f: (Editor) -> Unit): Boolean {
        if (at >= params.size || params[at].set == null) return false
        val d = field ?: Draw.Field(Editor(false)).also { field = it }
        f(d.editor); return true
    }
    override fun key(k: Key, shift: Boolean) {
        val e = field?.editor
        if (e != null) {
            when (k) {
                Key.EXE, Key.OK -> commit(e)
                Key.BACK -> field = null
                Key.AC -> if (e.empty) field = null else e.set(Row())
                Key.VARIABLE, Key.CATALOG, Key.SETTINGS, Key.FUNCTION -> m.common(k, { Menus.catalog(m, emptyList()) })
                else -> if (!Typing.key(e, k, shift)) { if (k == Key.UP) e.home() else if (k == Key.DOWN) e.end() }
            }
            return
        }
        val n = params.size + 1
        when (k) {
            Key.UP -> at = (at + n - 1) % n
            Key.DOWN -> at = (at + 1) % n
            Key.PAGE_UP -> at = 0
            Key.PAGE_DOWN -> at = n - 1
            Key.OK, Key.EXE -> if (at == params.size) go() else params[at].let { p ->
                if (p.open != null) p.open.invoke() else if (k == Key.OK) field = Draw.Field(Editor(false, p.text().copy()).also { it.home() }) else at++
            }
            Key.RIGHT -> if (at < params.size) params[at].open?.invoke()
            Key.BACK, Key.AC -> { m.pop(); back() }
            Key.VARIABLE, Key.CATALOG, Key.SETTINGS, Key.FUNCTION -> m.common(k, { Menus.catalog(m, emptyList()) })
            else -> Typing.typed(k, shift)?.let { edit(it) }
        }
    }
    private fun commit(e: Editor) {
        if (e.empty) { field = null; return }
        try { params[at].set!!(e.root) } catch (x: CalcError) { m.error(x.kind) { x.row?.let { e.moveTo(it, x.index) } }; return } catch (_: Stopped) { return }
        field = null; at++
    }
    override fun draw(l: Lcd) {
        if (at < first) first = at
        if (at >= first + seen) first = at - seen + 1
        title.forEachIndexed { i, t -> l.text(t, 1, 16 * i + 1) }
        for (r in 0 until minOf(seen, params.size + 1 - first)) {
            val i = first + r; val y = 16 * (r + title.size)
            if (i == params.size) { Draw.menuRow(l, r + title.size, run, at == i, false, '▶', width); continue }
            val p = params[i]
            val x = 1 + 11 * p.label.length
            val f = if (i == at) field else null
            l.text(p.label, 1, y + 1)
            if (f != null) f.draw(l, x, y + 1, m.blink, x) else Draw.line(l, Layout(true).row(p.text()), x, y + 1, right = if (p.sub) 177 else 188)
            if (i == at && f == null) l.invert(0, y, width, 15)
            if (p.sub) l.picture(if (i == at) Art.SUB_LIGHT else Art.SUB_DARK, 178, y + 4)
        }
        Draw.bar(l, first, 4, params.size + 1 + title.size)
    }
}
