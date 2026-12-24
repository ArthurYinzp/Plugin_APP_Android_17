package com.zpyin.tools.plugin.fx_991cw

/** What the keys do to an expression. */
object Typing {
    /** Applies [k] to [e]; false when the key does not belong to typing or the cursor could not move. */
    fun key(e: Editor, k: Key, shift: Boolean): Boolean {
        when (k) {
            Key.LEFT -> return if (shift) e.jump(false) else e.left()
            Key.RIGHT -> return if (shift) e.jump(true) else e.right()
            Key.UP -> return e.vertical(true)
            Key.DOWN -> return e.vertical(false)
            Key.PAGE_UP -> e.home()
            Key.PAGE_DOWN -> e.end()
            Key.DEL -> if (shift) e.insertMode() else e.delete()
            else -> { val f = typed(k, shift) ?: return false; f(e) }
        }
        return true
    }

    /** What [k] types, or null for keys that type nothing. */
    fun typed(k: Key, shift: Boolean): ((Editor) -> Unit)? {
        fun ids(vararg s: String): (Editor) -> Unit = { it.type(*s) }
        return if (shift) when (k) {
            Key.D7 -> ids("π"); Key.D8 -> ids(Ch.E); Key.D9 -> ids(Ch.I)
            Key.D4 -> ids("A"); Key.D5 -> ids("B"); Key.D6 -> ids("C"); Key.D1 -> ids("D"); Key.D2 -> ids("E"); Key.D3 -> ids("F")
            Key.D0 -> ids(Ch.X); Key.DOT -> ids(Ch.Y); Key.EXP -> ids("z")
            Key.PLUS -> ids("▫"); Key.MINUS -> ids("-")
            Key.OPEN -> ids("="); Key.CLOSE -> ids(",")
            Key.SIN -> ids("sin⁻¹("); Key.COS -> ids("cos⁻¹("); Key.TAN -> ids("tan⁻¹(")
            Key.SQUARE -> ids("log("); Key.LOGB -> ids("ln(")
            Key.FRAC -> { e -> if (e.math) e.template(Kind.MIXED) else e.type("⌟") }
            Key.ROOT -> { e -> if (e.math) e.template(Kind.ROOT, if (e.absorb) 1 else 0) else e.type("ⁿ√(") }
            Key.POWER -> { e -> if (e.math) e.power("-1") else e.type("⁻¹") }
            else -> null
        } else when (k) {
            Key.D0, Key.D1, Key.D2, Key.D3, Key.D4, Key.D5, Key.D6, Key.D7, Key.D8, Key.D9 -> ids(k.face)
            Key.DOT -> ids("."); Key.PLUS -> ids("+"); Key.MINUS -> ids("−"); Key.TIMES -> ids("×"); Key.DIVIDE -> ids("÷")
            Key.OPEN -> ids("("); Key.CLOSE -> ids(")"); Key.ANS -> ids("Ans"); Key.X -> ids(Ch.X)
            Key.SIN -> ids("sin("); Key.COS -> ids("cos("); Key.TAN -> ids("tan(")
            Key.FRAC -> { e -> if (e.math) e.fraction() else e.type("⌟") }
            Key.ROOT -> { e -> if (e.math) e.template(Kind.SQRT) else e.type("√(") }
            Key.POWER -> { e -> if (e.math) e.template(Kind.POW) else e.type("^(") }
            Key.SQUARE -> { e -> if (e.math) e.power("2") else e.type("²") }
            Key.LOGB -> { e -> if (e.math) e.template(Kind.LOGB) else e.type("log(") }
            Key.EXP -> { e -> if (e.math) { e.type("×", "1", "0"); e.template(Kind.POW) } else e.type("×", "1", "0", "^(") }
            else -> null
        }
    }

    /** Keys that carry on with the last result instead of starting anew. */
    fun continues(k: Key, shift: Boolean) = if (shift) k in setOf(Key.PLUS, Key.POWER, Key.ROOT) else k in setOf(Key.PLUS, Key.MINUS, Key.TIMES, Key.DIVIDE, Key.POWER, Key.SQUARE, Key.EXP, Key.FRAC)
}
