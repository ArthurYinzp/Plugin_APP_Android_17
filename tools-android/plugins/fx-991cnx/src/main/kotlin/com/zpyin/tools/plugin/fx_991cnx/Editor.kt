package com.zpyin.tools.plugin.fx_991cnx

/** The expression being typed, with its cursor. [math] selects natural textbook input. */
class Editor(val math: Boolean, var root: Row = Row(), private val limit: Int = 199) {
    var row = root; private set
    var at = root.size; private set
    var overwrite = false; private set
    /** INS was pressed in textbook input: the next function takes in what follows the cursor. */
    var absorb = false; private set

    val empty get() = root.size == 0

    fun set(r: Row, end: Boolean = true) { root = r; row = r; at = if (end) r.size else 0; absorb = false }
    fun moveTo(r: Row, i: Int) { row = r; at = i.coerceIn(0, r.size); absorb = false }

    /** One byte for each token and template, as the calculator counts them. */
    fun bytes(r: Row = root): Int = r.nodes.sumOf { n -> if (n is Tmpl) 1 + n.slots.sumOf(::bytes) else 1 }
    fun full(n: Int = 1) = bytes() + n > limit
    fun caret(on: Boolean) = Caret(row, at, on, when {
        limit - bytes() <= 10 -> Caret.Shape.FULL
        overwrite -> Caret.Shape.BLOCK
        absorb -> Caret.Shape.INSERT
        else -> Caret.Shape.BAR
    })

    fun type(vararg ids: String) {
        if (full(ids.size)) return
        for (id in ids) {
            if (overwrite && at < row.size) row.nodes[at] = Tok(id) else row.nodes.add(at, Tok(id))
            at++
        }
        absorb = false
    }

    fun insert(nodes: List<Node>) {
        val c = nodes.map { it.copy() }
        if (bytes() + c.sumOf { if (it is Tmpl) 1 + it.slots.sumOf(::bytes) else 1 } > limit) return
        row.nodes.addAll(at, c); at += c.size; absorb = false
    }

    /** Puts in a template and moves into slot [into]. */
    fun template(kind: Kind, into: Int = 0): Tmpl? {
        if (full()) return null
        val t = Tmpl(kind)
        if (absorb) {
            absorb = false
            val e = operandEnd()
            val slot = t.slots[into]
            repeat(e - at) { slot.nodes += row.nodes.removeAt(at) }
            row.nodes.add(at, t); row = slot; at = 0
            return t
        }
        row.nodes.add(at, t)
        row = t.slots[into]; at = 0
        return t
    }

    /** The fraction key: what stands before the cursor becomes the numerator. */
    fun fraction() {
        if (absorb) { template(Kind.FRAC); return }
        val s = operandStart()
        if (s == at) { template(Kind.FRAC); return }
        if (full()) return
        val t = Tmpl(Kind.FRAC)
        repeat(at - s) { t.slots[0].nodes += row.nodes.removeAt(s) }
        row.nodes.add(s, t)
        row = t.slots[1]; at = 0
    }

    /** 10^ and e^ in textbook input. */
    fun power10(base: String) { if (full(2)) return; val a = absorb; absorb = false; type(base); absorb = a; template(Kind.POW) }

    /** x² and x⁻¹ in textbook input. */
    fun power(p: String) {
        if (full(p.length + 1)) return
        row.nodes.add(at, Tmpl(Kind.POW, listOf(Row(p.mapTo(mutableListOf()) { Tok(it.toString()) })))); at++
        absorb = false
    }

    private fun id(i: Int) = (row.nodes.getOrNull(i) as? Tok)?.id
    private fun digit(i: Int) = id(i)?.let { Lex.isDigit(it) || it == "." } == true

    private fun operandStart(): Int {
        var i = at
        while (i > 0) {
            val n = row.nodes[i - 1]
            val t = (n as? Tok)?.id
            if (n is Tmpl && n.kind == Kind.POW || t != null && t in POSTFIX) { i--; continue }
            if (digit(i - 1)) {
                while (digit(i - 1)) i--
                // ×10 with its exponent belongs to the number before it.
                val e = if (id(i - 1) == "-" && id(i - 2) == Ch.TEN) i - 2 else i - 1
                if (id(e) == Ch.TEN) { i = e; while (digit(i - 1)) i-- }
                return i
            }
            if (t == ")") {
                var depth = 0
                while (i > 0) {
                    i--
                    val u = id(i) ?: continue
                    if (u == ")") depth++ else if (u.endsWith("(")) { if (--depth == 0) return i }
                }
                return at
            }
            if (n is Tmpl || t != null && (t in Lex.VARS || t in NAMES || t.startsWith("k:") || t.startsWith("s:") || t.startsWith("Mat") || t.startsWith("Vct")) && !t.endsWith("(")) return i - 1
            return at
        }
        return at
    }

    private fun operandEnd(): Int {
        var i = at
        if (i >= row.size) return i
        if (digit(i)) { while (digit(i)) i++; return i }
        if (id(i)?.endsWith("(") == true) {
            var depth = 0
            while (i < row.size) { val u = id(i); i++; if (u?.endsWith("(") == true) depth++ else if (u == ")" && --depth == 0) return i }
            return i
        }
        return i + 1
    }

    fun insertMode() { if (math) absorb = !absorb && at < row.size else overwrite = !overwrite }

    fun delete() {
        absorb = false
        if (overwrite && at < row.size) { row.nodes.removeAt(at); return }
        if (at > 0) {
            val n = row.nodes[at - 1]
            if (n is Tmpl) { row = n.slots.last(); at = row.size } else { row.nodes.removeAt(at - 1); at-- }
            return
        }
        val t = row.owner ?: run { if (row.size > 0 && !math) row.nodes.removeAt(0); return }
        // At the start of a slot the template goes and its contents stay.
        val (p, i) = row.parentIn(root) ?: return
        val before = t.slots.takeWhile { it !== row }.sumOf { it.size }
        p.nodes.removeAt(i)
        p.nodes.addAll(i, t.slots.flatMap { it.nodes })
        row = p; at = i + before
    }

    private fun leave(after: Boolean): Boolean {
        val (p, i) = row.parentIn(root) ?: return false
        row = p; at = if (after) i + 1 else i
        return true
    }

    /** Moves right; false at the end of the expression. */
    fun right(): Boolean {
        absorb = false
        val n = row.nodes.getOrNull(at)
        if (n is Tmpl) { row = n.slots[0]; at = 0; return true }
        if (n != null) { at++; return true }
        val t = row.owner ?: return false
        val k = t.slots.indexOf(row)
        if (k + 1 < t.slots.size) { row = t.slots[k + 1]; at = 0; return true }
        return leave(true)
    }

    fun left(): Boolean {
        absorb = false
        if (at > 0) {
            val n = row.nodes[at - 1]
            if (n is Tmpl) { row = n.slots.last(); at = row.size } else at--
            return true
        }
        val t = row.owner ?: return false
        val k = t.slots.indexOf(row)
        // The numerator lies above, not before, the denominator.
        val to = if (t.kind == Kind.FRAC) -1 else if (t.kind == Kind.MIXED) minOf(0, k - 1) else k - 1
        if (to >= 0) { row = t.slots[to]; at = row.size; return true }
        return leave(false)
    }

    /** SHIFT with ▶ or ◀ leaves the template. */
    fun jump(right: Boolean) = leave(right)

    fun home() { row = root; at = 0; absorb = false }
    fun end() { row = root; at = root.size; absorb = false }

    /** ▲ and ▼ between the parts of a template; false when there is nothing that way. */
    fun vertical(up: Boolean): Boolean {
        absorb = false
        var r = row
        while (true) {
            val t = r.owner ?: return false
            val k = t.slots.indexOf(r)
            val to = when (t.kind) {
                Kind.FRAC -> if (up) 0 else 1
                Kind.MIXED -> if (k == 0) k else if (up) 1 else 2
                Kind.INT, Kind.SUM -> if (up) 2 else 1
                Kind.LOGB, Kind.DERIV -> if (t.kind == Kind.LOGB == up) 1 else if (t.kind == Kind.LOGB) 0 else if (up) 0 else 1
                Kind.ROOT -> if (up) 0 else 1
                else -> k
            }
            if (to != k) { row = t.slots[to]; at = if (row.size == 0) 0 else if (r === row) at else row.size; return true }
            r = r.parentIn(root)?.first ?: return false
        }
    }

    /** Removes the token before the cursor's end and everything from [from] on, used to take back a store command. */
    fun cut(from: Int) { while (root.size > from) root.nodes.removeAt(from); end() }

    fun snapshot(): Snapshot {
        // The cursor is remembered as the path of slots that leads to it.
        val path = ArrayList<Int>()
        var r = row
        while (true) { val t = r.owner ?: break; val (p, i) = r.parentIn(root) ?: break; path += t.slots.indexOf(r); path += i; r = p }
        return Snapshot(root.copy(), path.reversed(), at)
    }

    fun restore(s: Snapshot) {
        root = s.root.copy(); row = root
        for (k in s.path.indices step 2) row = (row.nodes[s.path[k]] as Tmpl).slots[s.path[k + 1]]
        at = s.at; absorb = false
    }

    class Snapshot(val root: Row, val path: List<Int>, val at: Int)

    private companion object {
        val POSTFIX = setOf("²", "³", "⁻¹", "!", "%", "°", "ʳ", "ᵍ", "▫")
        val NAMES = setOf("π", Ch.E, Ch.I, "Ans", "Ran#", Ch.BASE10)
    }
}
