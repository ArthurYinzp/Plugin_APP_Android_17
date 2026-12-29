package com.zpyin.tools.plugin.fx_991cnx

/** What the keys do to an expression. */
object Typing {
    /** Applies [k] to [e]; false when the key does not belong to typing or the cursor could not move. */
    fun key(e: Editor, k: Key, mod: Mod, complex: Boolean = false): Boolean {
        val shift = mod == Mod.SHIFT
        when (k) {
            Key.LEFT -> return if (shift) e.jump(false) else e.left()
            Key.RIGHT -> return if (shift) e.jump(true) else e.right()
            Key.UP -> return e.vertical(true)
            Key.DOWN -> return e.vertical(false)
            Key.DEL -> if (shift) e.insertMode() else if (mod == Mod.NONE) e.delete() else return false
            else -> { val f = typed(k, mod, complex) ?: return false; f(e) }
        }
        return true
    }

    /** What [k] types, or null for keys that type nothing. */
    fun typed(k: Key, mod: Mod, complex: Boolean = false): ((Editor) -> Unit)? {
        fun ids(vararg s: String): (Editor) -> Unit = { it.type(*s) }
        /** A template in textbook input, tokens in linear input. */
        fun form(kind: Kind, into: Int, vararg s: String): (Editor) -> Unit = { e -> if (e.math) e.template(kind, into) else e.type(*s) }
        return when (mod) {
            Mod.NONE -> when (k) {
                Key.D0, Key.D1, Key.D2, Key.D3, Key.D4, Key.D5, Key.D6, Key.D7, Key.D8, Key.D9 -> ids(k.face)
                Key.DOT -> ids("."); Key.PLUS -> ids("+"); Key.MINUS -> ids("−"); Key.TIMES -> ids("×"); Key.DIVIDE -> ids("÷")
                Key.OPEN -> ids("("); Key.CLOSE -> ids(")"); Key.ANS -> ids("Ans"); Key.X -> ids(Ch.X); Key.EXP -> ids(Ch.TEN); Key.NEG -> ids("-"); Key.DMS -> ids("▫")
                Key.SIN -> ids("sin("); Key.COS -> ids("cos("); Key.TAN -> ids("tan("); Key.LN -> ids("ln(")
                Key.INT -> form(Kind.INT, 0, "∫(")
                Key.FRAC -> { e -> if (e.math) e.fraction() else e.type("⌟") }
                Key.ROOT -> form(Kind.SQRT, 0, "√(")
                Key.POWER -> form(Kind.POW, 0, "^(")
                Key.SQUARE -> { e -> if (e.math) e.power("2") else e.type("²") }
                Key.INV -> { e -> if (e.math) e.power("-1") else e.type("⁻¹") }
                Key.LOGB -> form(Kind.LOGB, 0, "log(")
                Key.ENG -> if (complex) ids(Ch.I) else null
                else -> null
            }
            Mod.SHIFT -> when (k) {
                Key.INT -> form(Kind.DERIV, 0, "d/d${Ch.X}(")
                Key.X -> form(Kind.SUM, 0, "Σ(")
                Key.FRAC -> form(Kind.MIXED, 0, "⌟")
                Key.ROOT -> { e -> if (e.math) e.template(Kind.ROOT, 1)?.let { it.slots[0].nodes += Tok("3") } else e.type("³√(") }
                Key.SQUARE -> { e -> if (e.math) e.power("3") else e.type("³") }
                Key.POWER -> { e -> if (e.math) e.template(Kind.ROOT, if (e.absorb) 1 else 0) else e.type("ⁿ√(") }
                Key.LOGB -> { e -> if (e.math) e.power10(Ch.BASE10) else e.type(Ch.BASE10, "^(") }
                Key.LN -> { e -> if (e.math) e.power10(Ch.E) else e.type(Ch.E, "^(") }
                Key.NEG -> ids("log("); Key.INV -> ids("!")
                Key.SIN -> ids("sin⁻¹("); Key.COS -> ids("cos⁻¹("); Key.TAN -> ids("tan⁻¹(")
                Key.OPEN -> form(Kind.ABS, 0, "Abs("); Key.CLOSE -> ids(",")
                Key.TIMES -> ids("ᴘ"); Key.DIVIDE -> ids("ᴄ"); Key.PLUS -> ids("Pol("); Key.MINUS -> ids("Rec(")
                Key.D0 -> ids("Rnd("); Key.DOT -> ids("Ran#"); Key.EXP -> ids("π"); Key.ANS -> ids("%")
                Key.ENG -> if (complex) ids("∠") else null
                else -> null
            }
            Mod.ALPHA -> when (k) {
                Key.CALC -> ids("="); Key.INT -> ids(":"); Key.FRAC -> ids("÷R"); Key.DOT -> ids("RanInt#("); Key.EXP -> ids(Ch.E)
                else -> k.variable?.takeIf { k != Key.X }?.let { ids(it) }
            }
        }
    }

    private val CONTINUE = setOf(Key.PLUS, Key.MINUS, Key.TIMES, Key.DIVIDE, Key.POWER, Key.SQUARE, Key.INV, Key.EXP, Key.FRAC)
    private val CONTINUE_SHIFT = setOf(Key.TIMES, Key.DIVIDE, Key.SQUARE, Key.INV, Key.POWER, Key.ANS)
    /** Keys that carry on with the last result instead of starting anew. */
    fun continues(k: Key, mod: Mod) = when (mod) { Mod.NONE -> k in CONTINUE; Mod.SHIFT -> k in CONTINUE_SHIFT || k == Key.ENG; Mod.ALPHA -> k == Key.FRAC || k == Key.CALC }
}
