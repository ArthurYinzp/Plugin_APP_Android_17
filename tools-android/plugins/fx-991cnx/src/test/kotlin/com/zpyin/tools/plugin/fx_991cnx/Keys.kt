package com.zpyin.tools.plugin.fx_991cnx

/**
 * Presses keys written in a short notation: digits and signs as they are, letters for the other keys (see [CHARS]),
 * `!` before a key for SHIFT, `@` for ALPHA, `{figure}` to compare the display with a picture, `{=text}` to check a result.
 */
class Keys(val m: Machine = Machine { 0.312 }) {
    val report = StringBuilder()

    fun run(s: String): Keys {
        var i = 0; var before: Key? = null
        while (i < s.length) when (val c = s[i++]) {
            ' ', '\n' -> {}
            '!' -> before = Key.SHIFT
            '@' -> before = Key.ALPHA
            '{' -> {
                val e = s.indexOf('}', i); val name = s.substring(i, e); i = e + 1
                m.blink = true
                val l = m.render()
                if (name[0] == '=') { val t = text(); if (t != name.substring(1)) report.append("$s: $t instead of ${name.substring(1)}\n") }
                else report.append(Figures.diff(l, name))
            }
            else -> { before?.let(m::press); before = null; m.press(CHARS[c] ?: error("no key $c")); m.render() }
        }
        return this
    }

    /** The result of a calculation as a reader would hear it. */
    fun text() = m.top.spoken.substringAfter(" = ")

    companion object {
        val CHARS = mapOf(
            'O' to Key.OPTN, 'C' to Key.CALC, 'I' to Key.INT, 'x' to Key.X, 'q' to Key.FRAC, 'r' to Key.ROOT, 'w' to Key.SQUARE, '^' to Key.POWER, 'l' to Key.LOGB, 'n' to Key.LN,
            '_' to Key.NEG, 'o' to Key.DMS, 'i' to Key.INV, 's' to Key.SIN, 'c' to Key.COS, 't' to Key.TAN, 'S' to Key.STO, 'E' to Key.ENG, '(' to Key.OPEN, ')' to Key.CLOSE,
            'D' to Key.SD, 'M' to Key.MPLUS, 'd' to Key.DEL, 'A' to Key.AC, '+' to Key.PLUS, '-' to Key.MINUS, '*' to Key.TIMES, '/' to Key.DIVIDE, '.' to Key.DOT, 'e' to Key.EXP,
            'a' to Key.ANS, '=' to Key.EXE, 'm' to Key.MENU, '>' to Key.RIGHT, '<' to Key.LEFT, 'u' to Key.UP, 'v' to Key.DOWN, 'N' to Key.ON,
        ) + (0..9).associate { '0' + it to Key.entries.first { k -> k.digit == it } }
    }
}
