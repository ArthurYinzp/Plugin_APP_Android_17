package com.zpyin.tools.plugin.fx_991cw

/**
 * Presses keys written in a short notation: digits and signs as they are, `!` before a key for SHIFT,
 * `<ok>` and the like for named keys, `[Name]` to choose from a menu, `{figure}` to compare the display.
 */
class Keys(val m: Machine = Machine { 0.312 }) {
    val report = StringBuilder()
    var compared = 0

    fun run(s: String): Keys {
        var i = 0; var shift = false
        fun key(k: Key) { if (shift) m.press(Key.SHIFT); shift = false; m.press(k); m.render() }
        while (i < s.length) {
            val c = s[i++]
            when (c) {
                ' ', '\n' -> {}
                '!' -> shift = true
                '<' -> { val e = s.indexOf('>', i); key(NAMED[s.substring(i, e)] ?: error("no key ${s.substring(i, e)}")); i = e + 1 }
                '[' -> { val e = s.indexOf(']', i); choose(s.substring(i, e)); i = e + 1 }
                '{' -> {
                    val e = s.indexOf('}', i); val name = s.substring(i, e); i = e + 1
                    compared++
                    m.blink = true
                    val l = m.render()
                    Figures.keep(l, name)
                    report.append(Figures.diff(l, name)).append(Figures.stripDiff(l, name))
                }
                else -> key(CHARS[c] ?: error("no key $c"))
            }
        }
        return this
    }

    fun choose(label: String) {
        repeat(80) {
            val t = m.top
            val now = when (t) { is HomeScreen -> App.entries[t.at].label; is MenuScreen -> t.items[t.at].label; is ListScreen -> t.names[t.at]; else -> error("no menu for $label but ${t::class.simpleName}") }
            if (now.replace('−', '-') == label) { m.press(Key.OK); return }
            m.press(if (t is MenuScreen) Key.DOWN else Key.RIGHT)
        }
        error("$label is not in the menu")
    }

    /** What the result line of a calculation screen reads. */
    fun text(): String = m.top.qr?.substringAfter('=') ?: "?"

    companion object {
        val NAMED = mapOf(
            "on" to Key.ON, "home" to Key.HOME, "set" to Key.SETTINGS, "back" to Key.BACK, "up" to Key.UP, "down" to Key.DOWN, "left" to Key.LEFT, "right" to Key.RIGHT,
            "ok" to Key.OK, "pgup" to Key.PAGE_UP, "pgdn" to Key.PAGE_DOWN, "var" to Key.VARIABLE, "fn" to Key.FUNCTION, "cat" to Key.CATALOG, "tools" to Key.TOOLS,
            "ac" to Key.AC, "del" to Key.DEL, "fmt" to Key.FORMAT,
        )
        val CHARS = mapOf(
            '=' to Key.EXE, '+' to Key.PLUS, '-' to Key.MINUS, '*' to Key.TIMES, '/' to Key.DIVIDE, '(' to Key.OPEN, ')' to Key.CLOSE, '.' to Key.DOT,
            'x' to Key.X, 'q' to Key.FRAC, 'r' to Key.ROOT, '^' to Key.POWER, '²' to Key.SQUARE, 'l' to Key.LOGB, 'a' to Key.ANS, 's' to Key.SIN, 'c' to Key.COS, 't' to Key.TAN,
            'e' to Key.EXP, '>' to Key.RIGHT, 'v' to Key.DOWN, 'u' to Key.UP, 'd' to Key.DEL,
        ) + (0..9).associate { '0' + it to Key.entries.first { k -> k.face == "$it" } }
    }
}
