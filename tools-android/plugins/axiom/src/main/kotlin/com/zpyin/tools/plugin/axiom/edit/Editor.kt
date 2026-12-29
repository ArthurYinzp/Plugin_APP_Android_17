package com.zpyin.tools.plugin.axiom.edit

import com.zpyin.tools.plugin.axiom.engine.Parser

/**
 * The natural-display expression: a row of symbols and 2D templates (fractions, roots, powers, ∫, Σ…),
 * each template holding rows of its own. The editor keeps a cursor in some row, edits around it and
 * serialises the tree into the parser's linear syntax with a map from characters back to cursor positions,
 * so a Syntax ERROR can put the cursor where the problem is.
 */
class Row(val items: MutableList<Node> = mutableListOf()) {
    var owner: Struct? = null

    fun insert(i: Int, n: Node) {
        n.parent = this
        items.add(i, n)
    }

    fun copy(): Row = Row(items.mapTo(mutableListOf()) { it.copy() }).also { r -> r.items.forEach { it.parent = r } }
}

sealed class Node {
    var parent: Row? = null
    abstract fun copy(): Node
}

/** An atomic symbol: [code] goes to the parser, [label] is drawn. */
class Sym(val code: String, val label: String = Editor.LABELS[code] ?: code) : Node() {
    override fun copy() = Sym(code, label)
}

/**
 * Template kinds. Slots are listed in reading order (cursor order); [order] maps the parser's
 * argument order of the function [fn] to slot indices.
 */
enum class Kind(val fn: String, val slots: Int, val order: IntArray) {
    FRAC("frac", 2, intArrayOf(0, 1)),
    SQRT("sqrt", 1, intArrayOf(0)),
    ROOT("root", 2, intArrayOf(0, 1)),
    POW("^", 1, intArrayOf(0)),
    ABS("abs", 1, intArrayOf(0)),
    LOGB("logb", 2, intArrayOf(0, 1)),
    INTEG("integ", 3, intArrayOf(2, 0, 1)),
    SUM("sum", 3, intArrayOf(2, 0, 1)),
    PROD("prod", 3, intArrayOf(2, 0, 1)),
    DERIV("deriv", 2, intArrayOf(0, 1)),
}

class Struct(val kind: Kind, val slots: List<Row> = List(kind.slots) { Row() }) : Node() {
    init {
        slots.forEach { it.owner = this }
    }

    override fun copy() = Struct(kind, slots.map { it.copy() })
}

data class Cursor(val row: Row, val index: Int)

class Editor {
    var root = Row()
        private set
    var cursor = Cursor(root, 0)

    val isEmpty get() = root.items.isEmpty()

    fun clear() {
        root = Row()
        cursor = Cursor(root, 0)
    }

    /** Replaces the content with a copy of [row], cursor at the end. */
    fun load(row: Row) {
        root = row.copy()
        cursor = Cursor(root, root.items.size)
    }

    /** Moves the cursor to the end of the root row. */
    fun moveToEnd() {
        cursor = Cursor(root, root.items.size)
    }

    /** True when the entire root row is already enclosed in one balanced (...) pair. */
    fun isRootParenthesized(): Boolean {
        val items = root.items
        if (items.size < 2) return false
        val first = (items.first() as? Sym)?.code ?: return false
        val last = (items.last() as? Sym)?.code ?: return false
        if (first != "(" || last != ")") return false
        var depth = 0
        for (idx in items.indices) {
            val c = (items[idx] as? Sym)?.code
            if (c != null && c.endsWith("(")) depth++
            else if (c == ")") depth--
            if (depth == 0 && idx < items.lastIndex) return false
        }
        return depth == 0
    }

    /** Encloses the root row in (...) unless already parenthesised, and moves cursor to the end. */
    fun wrapRootInParens() {
        if (isEmpty) return
        if (!isRootParenthesized()) {
            root.insert(0, Sym("("))
            root.insert(root.items.size, Sym(")"))
        }
        moveToEnd()
    }

    /** Turns the entire root row into the numerator of a new fraction, cursor in the denominator. */
    fun wrapRootAsFractionNumerator() {
        if (isEmpty) {
            insertStruct(Kind.FRAC)
            return
        }
        val s = Struct(Kind.FRAC)
        val taken = root.items.toList()
        root.items.clear()
        taken.forEach { s.slots[0].insert(s.slots[0].items.size, it) }
        root.insert(0, s)
        cursor = Cursor(s.slots[1], 0)
    }

    /** The cursor as text ("2.1/0.0:3": template 2 slot 1, then template 0 slot 0, index 3) for saving. */
    fun cursorPath(): String {
        val steps = ArrayList<String>()
        var row = cursor.row
        while (row !== root) {
            val s = row.owner ?: break
            val parent = s.parent ?: break
            steps.add(0, "${parent.items.indexOf(s)}.${s.slots.indexOf(row)}")
            row = parent
        }
        return steps.joinToString("/") + ":" + cursor.index
    }

    /** Puts the cursor back where [cursorPath] said; anything that no longer fits leaves it at the end. */
    fun restoreCursor(path: String) {
        var row = root
        val steps = path.substringBefore(':')
        if (steps.isNotEmpty()) for (step in steps.split('/')) {
            val s = row.items.getOrNull(step.substringBefore('.').toIntOrNull() ?: -1) as? Struct
            row = s?.slots?.getOrNull(step.substringAfter('.').toIntOrNull() ?: -1) ?: return
        }
        val i = path.substringAfter(':').toIntOrNull() ?: return
        if (i in 0..row.items.size) cursor = Cursor(row, i)
    }

    fun insert(code: String) = insertNode(Sym(code))

    fun insertNode(n: Node) {
        val (row, i) = cursor
        row.insert(i, n)
        cursor = if (n is Struct) Cursor(n.slots[firstSlot(n.kind)], 0) else Cursor(row, i + 1)
    }

    /** Inserts a copy of [r]'s items at the cursor. */
    fun insertRow(r: Row) {
        for (n in r.copy().items) {
            val (row, i) = cursor
            row.insert(i, n)
            cursor = Cursor(row, i + 1)
        }
    }

    /** A new template; a fraction takes the operand before the cursor as its numerator. */
    fun insertStruct(kind: Kind) {
        val s = Struct(kind)
        if (kind == Kind.FRAC) {
            val (row, i) = cursor
            val start = operandStart(row, i)
            if (start < i) {
                val taken = row.items.subList(start, i).toList()
                repeat(i - start) { row.items.removeAt(start) }
                taken.forEach { s.slots[0].insert(s.slots[0].items.size, it) }
                row.insert(start, s)
                cursor = Cursor(s.slots[1], 0)
                return
            }
        }
        insertNode(s)
    }

    /** Every symbol code in the expression, templates included. */
    fun codes(): Set<String> {
        val out = HashSet<String>()
        fun visit(r: Row) {
            for (n in r.items) if (n is Sym) out += n.code else if (n is Struct) n.slots.forEach(::visit)
        }
        visit(root)
        return out
    }

    /** True when a digit typed now would join the number before the cursor. */
    fun afterDigit(): Boolean {
        val code = (cursor.row.items.getOrNull(cursor.index - 1) as? Sym)?.code ?: return false
        return code.isNotEmpty() && code.all { it.isDigit() || it == '.' }
    }

    private fun firstSlot(k: Kind) = when (k) {
        Kind.INTEG, Kind.SUM, Kind.PROD -> 2 // the body first; bounds are one step left
        else -> 0
    }

    /** Index where the operand ending at [end] starts: a number, a variable, a template or a (…) group, with its postfixes. */
    private fun operandStart(row: Row, end: Int): Int {
        var i = end
        if (i == 0) return 0
        val last = row.items[i - 1]
        if (last is Struct) {
            i--
            if (last.kind == Kind.POW && i > 0) return operandStart(row, i)
            return i
        }
        last as Sym
        fun digit(k: Int) = (row.items.getOrNull(k) as? Sym)?.code?.all { it.isDigit() || it == '.' } == true
        when {
            last.code in Parser.POSTFIX -> operandStart(row, i - 1).let { if (it < i - 1) i = it }
            last.code.all { it.isDigit() || it == '.' } -> {
                while (digit(i - 1)) i--
                // The digits may be an exponent: take the mantissa of 1.5ᴇ−3 too.
                var e = i - 1
                if ((row.items.getOrNull(e) as? Sym)?.code in setOf("−", "-", "+")) e--
                if ((row.items.getOrNull(e) as? Sym)?.code == "ᴇ" && digit(e - 1)) {
                    i = e
                    while (digit(i - 1)) i--
                }
                // A cell reference (A1, $A$1) stays whole; in the calculator A1 is A × 1, so nothing changes there.
                fun code(k: Int) = (row.items.getOrNull(k) as? Sym)?.code
                val col = if (code(i - 1) == "$") i - 2 else i - 1
                if (code(col) in setOf("A", "B", "C", "D", "E")) i = if (code(col - 1) == "$") col - 1 else col
            }
            last.code == ")" -> {
                var depth = 0
                while (i > 0) {
                    val c = (row.items[i - 1] as? Sym)?.code
                    if (c == ")") depth++
                    if (c != null && c.endsWith("(")) depth--
                    i--
                    if (depth == 0) break
                }
            }
            last.code in VARIABLE_CODES -> i--
        }
        return i
    }

    fun left() {
        val (row, i) = cursor
        if (i > 0) {
            val n = row.items[i - 1]
            cursor = if (n is Struct) n.slots.last().let { Cursor(it, it.items.size) } else Cursor(row, i - 1)
            return
        }
        val owner = row.owner ?: return
        val k = owner.slots.indexOf(row)
        cursor = if (k > 0) owner.slots[k - 1].let { Cursor(it, it.items.size) } else before(owner)
    }

    fun right() {
        val (row, i) = cursor
        if (i < row.items.size) {
            val n = row.items[i]
            cursor = if (n is Struct) Cursor(n.slots.first(), 0) else Cursor(row, i + 1)
            return
        }
        val owner = row.owner ?: return
        val k = owner.slots.indexOf(row)
        cursor = if (k < owner.slots.size - 1) Cursor(owner.slots[k + 1], 0) else before(owner).let { it.copy(index = it.index + 1) }
    }

    private fun before(s: Struct): Cursor {
        val p = s.parent!!
        return Cursor(p, p.items.indexOf(s))
    }

    /** Backspace. */
    fun delete() {
        val (row, i) = cursor
        if (i > 0) {
            val n = row.items[i - 1]
            if (n is Struct && n.slots.any { it.items.isNotEmpty() }) {
                cursor = n.slots.last().let { Cursor(it, it.items.size) }
            } else {
                row.items.removeAt(i - 1)
                cursor = Cursor(row, i - 1)
            }
            return
        }
        val owner = row.owner ?: return
        val at = before(owner)
        val k = owner.slots.indexOf(row)
        when {
            owner.slots.all { it.items.isEmpty() } -> {
                at.row.items.removeAt(at.index)
                cursor = at
            }
            k == 0 && owner.slots.drop(1).all { it.items.isEmpty() } -> {
                // Unwrap: the template goes, its first slot's content stays.
                at.row.items.removeAt(at.index)
                row.items.reversed().forEach { at.row.insert(at.index, it) }
                cursor = at
            }
            k > 0 -> cursor = owner.slots[k - 1].let { Cursor(it, it.items.size) }
            else -> cursor = at
        }
    }

    /** Parser text and, for every character (plus one past the end), the cursor that points at it. */
    fun serialize(): Pair<String, List<Cursor>> = serialize(root)

    companion object {
        val VARIABLE_CODES = setOf("A", "B", "C", "D", "E", "F", "x", "y", "M", "Ans", "PreAns", "π", "e", "i")

        /** How codes are drawn when it differs from the code. */
        val LABELS = mapOf(
            "asin(" to "sin⁻¹(", "acos(" to "cos⁻¹(", "atan(" to "tan⁻¹(",
            "asinh(" to "sinh⁻¹(", "acosh(" to "cosh⁻¹(", "atanh(" to "tanh⁻¹(",
            "nPr" to "P", "nCr" to "C", "Rand" to "Ran#", "PreAns" to "PreAns",
            "and" to " and ", "or" to " or ", "xor" to " xor ", "xnor" to " xnor ", "not(" to "Not(", "neg(" to "Neg(",
            "-" to "−", "*" to "×", "/" to "÷",
            "det(" to "det(", "trn(" to "Trn(", "trnH(" to "Trnᴴ(", "tr(" to "Tr(", "adj(" to "Adj(",
            "iden(" to "Iden(", "rref(" to "Rref(", "rank(" to "Rank(",
            "dot(" to "Dot(", "cross(" to "Cross(", "angle(" to "Angle(", "unitV(" to "UnitV(", "norm(" to "Norm(",
            "log2(" to "log₂(", "dms(" to "DMS(",
            BAD_REF to "#REF!",
        )

        fun serialize(root: Row): Pair<String, List<Cursor>> {
            val sb = StringBuilder()
            val pos = ArrayList<Cursor>()
            fun emit(s: String, c: Cursor) {
                sb.append(s)
                repeat(s.length) { pos += c }
            }
            fun row(r: Row) {
                r.items.forEachIndexed { i, n ->
                    when (n) {
                        is Sym -> emit(n.code, Cursor(r, i))
                        is Struct -> {
                            val args = n.kind.order.map { n.slots[it] }
                            emit(n.kind.fn + "(", Cursor(args[0], 0))
                            args.forEachIndexed { k, a ->
                                if (k > 0) emit(",", Cursor(args[k - 1], args[k - 1].items.size))
                                row(a)
                            }
                            emit(")", Cursor(args.last(), args.last().items.size))
                        }
                    }
                }
            }
            row(root)
            pos += Cursor(root, root.items.size)
            return sb.toString() to pos
        }

        // ------------------------------------------------------------ persistence

        /** Compact text form: symbols as `code;` (escaped), templates as `{KIND|slot|slot}`. */
        fun encode(r: Row): String = buildString {
            for (n in r.items) when (n) {
                is Sym -> {
                    for (c in n.code) {
                        if (c in "\\;{}|") append('\\')
                        append(c)
                    }
                    append(';')
                }
                is Struct -> {
                    append('{').append(n.kind.name)
                    n.slots.forEach { append('|').append(encode(it)) }
                    append('}')
                }
            }
        }

        /** Reads [encode]'s form back; a damaged string (an old or cut-off file) gives an empty row. */
        fun decode(s: String): Row = try {
            decodeOrThrow(s)
        } catch (_: RuntimeException) {
            Row()
        } catch (_: StackOverflowError) {
            Row()
        }

        private fun decodeOrThrow(s: String): Row {
            var i = 0
            fun row(depth: Int): Row {
                if (depth > 64) throw IllegalArgumentException("nesting too deep")
                val r = Row()
                while (i < s.length && s[i] != '|' && s[i] != '}') {
                    if (s[i] == '{') {
                        i++
                        var end = i
                        while (end < s.length && s[end] != '|' && s[end] != '}') end++
                        val kind = Kind.valueOf(s.substring(i, end))
                        i = end
                        val slots = ArrayList<Row>()
                        while (i < s.length && s[i] == '|') {
                            i++
                            slots += row(depth + 1)
                        }
                        i++ // }
                        r.insert(r.items.size, Struct(kind, slots.take(kind.slots).let { l -> l + List(kind.slots - l.size) { Row() } }))
                    } else {
                        val code = StringBuilder()
                        while (i < s.length && s[i] != ';') {
                            if (s[i] == '\\') i++
                            code.append(s[i])
                            i++
                        }
                        i++
                        r.insert(r.items.size, Sym(code.toString()))
                    }
                }
                return r
            }
            return row(0)
        }
    }
}
