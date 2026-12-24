package com.zpyin.tools.plugin.fx_991cnx

/** One element of an expression: a [Tok] such as a digit or "sin(", or a [Tmpl] of natural textbook input. */
sealed class Node { abstract fun copy(): Node }

class Tok(val id: String) : Node() {
    override fun copy() = this
    override fun toString() = id
}

enum class Kind(val slots: Int) {
    FRAC(2), MIXED(3), SQRT(1), ROOT(2), POW(1), LOGB(2), ABS(1),
    /** f, lower limit, upper limit. */
    INT(3), SUM(3),
    /** f, the point. */
    DERIV(2),
}

class Tmpl(val kind: Kind, val slots: List<Row> = List(kind.slots) { Row() }) : Node() {
    init { slots.forEach { it.owner = this } }
    override fun copy() = Tmpl(kind, slots.map { it.copy() })
    override fun toString() = kind.name + slots.joinToString("", "{", "}") { "[$it]" }
}

class Row(val nodes: MutableList<Node> = mutableListOf()) {
    var owner: Tmpl? = null
    val size get() = nodes.size
    fun copy() = Row(nodes.mapTo(mutableListOf()) { it.copy() })
    override fun toString() = nodes.joinToString(" ")

    /** The row that contains [owner], searched from [root]. */
    fun parentIn(root: Row): Pair<Row, Int>? {
        val t = owner ?: return null
        fun find(r: Row): Pair<Row, Int>? {
            r.nodes.forEachIndexed { i, n ->
                if (n === t) return r to i
                if (n is Tmpl) for (s in n.slots) find(s)?.let { return it }
            }
            return null
        }
        return find(root)
    }

    fun any(p: (Node) -> Boolean): Boolean = nodes.any { p(it) || it is Tmpl && it.slots.any { s -> s.any(p) } }

    companion object {
        /** Builds a row of tokens from their ids. */
        fun of(vararg ids: String) = Row(ids.mapTo(mutableListOf()) { Tok(it) })
    }
}

/** Writes and reads expressions as text for the saved state. */
object RowText {
    fun write(r: Row): String = buildString { put(r) }
    private fun StringBuilder.put(r: Row) {
        for (n in r.nodes) when (n) {
            is Tok -> { append(n.id); append(SEP) }
            is Tmpl -> { append(OPEN); append(n.kind.name); append(SEP); n.slots.forEach { put(it); append(END) } }
        }
    }
    fun read(s: String): Row { val p = Reader(s); return p.row() }
    private class Reader(val s: String) {
        var i = 0
        fun word(): String { val e = s.indexOf(SEP, i).let { if (it < 0) s.length else it }; return s.substring(i, e).also { i = minOf(e + 1, s.length) } }
        fun row(): Row {
            val r = Row()
            while (i < s.length) when (s[i]) {
                END -> { i++; return r }
                OPEN -> { i++; val k = Kind.valueOf(word()); r.nodes += Tmpl(k, List(k.slots) { row() }) }
                else -> r.nodes += Tok(word())
            }
            return r
        }
    }
    private const val SEP = '\u0001'
    private const val OPEN = '\u0002'
    private const val END = '\u0003'
}

/** Names and special characters of the display fonts. */
object Ch {
    const val X = "χ"; const val Y = "ψ"; const val E = "ℯ"; const val I = "ⅈ"
    const val XBAR = "\uE030"; const val YBAR = "\uE031"; const val XHAT = "\uE032"; const val YHAT = "ŷ"; const val INV = "\uE033"
    /** The small ×10 that the ×10ˣ key types, the gap between groups of digits, and the 10 of 10^. */
    const val TEN = "ᴇ"; const val GAP = "\u2009"; const val BASE10 = "\uE040"
    const val STORE = "→"
    /** Engineering symbols m µ n p f k M G T P E in this order from U+E010. */
    const val ENG = "\uE010\uE011\uE012\uE013\uE014\uE015\uE016\uE017\uE018\uE019\uE01A"
    val ENG_POWER = intArrayOf(-3, -6, -9, -12, -15, 3, 6, 9, 12, 15, 18)
    fun hex(c: Char) = '\uE020' + (c - 'A')
    /** [s] as subscript characters. */
    fun sub(s: String) = s.map { when (it) { 'µ' -> '\uE181'; 'τ' -> '\uE182'; '∞' -> '\uE183'; 'λ' -> '\uE184'; else -> '\uE100' + it.code } }.joinToString("")
}

/** What a token looks like on the display, where that differs from its id. */
object Lex {
    fun show(id: String): String = when {
        id == "⁻¹" -> Ch.INV
        id.startsWith("k:") -> Constants.byId[id]?.label ?: "?"
        id.startsWith("u:") -> Units.byId[id]?.label ?: "?"
        id.startsWith("s:") -> id.substring(2)
        id.startsWith("x:") -> Ch.hex(id[2]).toString()
        id == "ⁿ√(" -> "ˣ√("
        id.endsWith("⁻¹(") -> id.dropLast(3) + Ch.INV + "("
        else -> id
    }
    fun isDigit(id: String) = id.length == 1 && id[0] in '0'..'9'
    fun isFunction(id: String) = id.length > 1 && id.endsWith("(") && id != "^(" && id != "ⁿ√("
    val VARS = listOf("A", "B", "C", "D", "E", "F", "M", Ch.X, Ch.Y)
}
