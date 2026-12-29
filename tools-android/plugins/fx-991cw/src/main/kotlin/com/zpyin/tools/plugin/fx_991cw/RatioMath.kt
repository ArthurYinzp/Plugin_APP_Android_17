package com.zpyin.tools.plugin.fx_991cw

object RatioApp {
    fun start(m: Machine): Screen = MenuScreen(m, listOf(
        Item("A:B=X:D") { m.memory.ratioReset(); m.push(RatioScreen(m, 2)) }, Item("A:B=C:X") { m.memory.ratioReset(); m.push(RatioScreen(m, 3)) },
    ), onBack = {}, inApp = true)
}

/** Three known values of a proportion; [unknown] is the place of X. */
class RatioScreen(m: Machine, private val unknown: Int) : GridScreen(m) {
    private val v get() = m.memory.ratio
    override val functions get() = false
    override val rows get() = 1
    override val cols get() = 3
    override fun cell(r: Int, c: Int) = v[c]
    override fun put(v: Real) { this.v[c] = v }
    override fun next() { if (c < 2) c++ }
    override fun back() { m.memory.ratioReset(); m.pop() }
    override fun clear() { m.memory.ratioReset(); c = 0 }
    override fun enter(k: Key) {
        try {
            if (v.any { it.isZero }) throw CalcError(Err.MATH)
            m.push(ValueScreen(m, listOf("X="), Num(if (unknown == 2) v[0] * v[2] / v[1] else v[1] * v[2] / v[0])))
        } catch (e: CalcError) { m.error(e.kind) }
    }
    override fun draw(l: Lcd) {
        fun colon(x: Int) { l.rect(x, 21, 2, 2); l.rect(x, 25, 2, 2) }
        val slots = listOf(9 to 45, 51 to 87) + (if (unknown == 2) 147 to 183 else 107 to 143)
        slots.forEachIndexed { i, (a, b) ->
            val t = Layout(true).small(m.flat.cell(v[i].v, 6)); t.draw(Pen(l, null, false), b + 1 - t.w, 20)
            l.rect(a, 30, 36, 1, Lcd.DARK)
            if (i == c) l.invert(a, 20, 36, 10)
        }
        colon(47); l.text("=", 94, 20, Glyphs.MID)
        if (unknown == 2) { l.text("X", 136, 20, Glyphs.MID); colon(143) } else l.text(":X", 143, 20, Glyphs.MID)
        bottom(l)
    }
}

object MathBox {
    fun start(m: Machine): Screen = MenuScreen(m, listOf(
        Item("Dice Roll", mark = '⚂') { m.push(setup(m, true)) }, Item("Coin Toss", mark = '¢') { m.push(setup(m, false)) },
    ), onBack = {}, inApp = true)

    private fun setup(m: Machine, dice: Boolean): Screen {
        var count = 1; var tries = 5; var same = 0
        val thing = if (dice) "Dice" else "Coins"
        fun text(t: String) = Row.of(*t.map { it.toString() }.toTypedArray())
        fun menu(names: List<String>, now: Int, set: (Int) -> Unit) = m.push(MenuScreen(m, names.mapIndexed { i, t -> Item(t) { set(i); m.pop() } }, now, inApp = true))
        return ParamScreen(m, emptyList(), listOf(
            Param("$thing        ".take(12) + ":", { text("$count") }, true, {
                menu((1..3).map { if (dice) "$it Dice" else if (it == 1) "1 Coin" else "$it Coins" }, count - 1) { count = it + 1 }
            }),
            Param("Attempts    :", { text("$tries") }, true, {
                m.push(ParamScreen(m, listOf("Attempts"), listOf(Param(" n:", { text("$tries") }, set = { r ->
                    val n = m.evaluateReal(r).int?.toLong()
                    if (n == null || n !in 1..250) throw CalcError(Err.RANGE)
                    tries = n.toInt()
                })), "Confirm") { m.pop() })
            }),
            Param("Same Result :", { text(if (same == 0) "Off" else "#$same") }, true, { menu(listOf("Off", "#1", "#2", "#3"), same) { same = it } }),
        ), "Execute") {
            // With Same Result every calculator with the same settings shows the same numbers.
            val fixed = if (same == 0) null else java.util.Random(same * 1_000_003L + count * 1009L + tries * 7L + (if (dice) 1 else 0))
            val sides = if (dice) 6 else 2
            val rolls = List(tries) { IntArray(count) { ((fixed?.nextDouble() ?: m.random()) * sides).toInt().coerceAtMost(sides - 1) + (if (dice) 1 else 0) } }
            results(m, dice, count, rolls)
        }
    }

    private fun results(m: Machine, dice: Boolean, count: Int, rolls: List<IntArray>) {
        val two = dice && count == 2
        m.push(MenuScreen(m, listOf(
            Item("List") { m.push(RollList(m, dice, count, rolls)) },
            Item("Relative Freq", two) {
                if (two) m.push(MenuScreen(m, listOf(Item("Sum") { m.pop(); m.push(RollFreq(m, true, "Sum", 2..12, rolls.map { it.sum() })) },
                    Item("Difference") { m.pop(); m.push(RollFreq(m, true, "Diff", 0..5, rolls.map { Math.abs(it[0] - it[1]) })) }), inApp = true))
                else m.push(RollFreq(m, dice, if (dice) "Sum" else "Side", if (dice) count..6 * count else 0..count, rolls.map { it.sum() }, !dice && count == 1))
            },
        ), 0, "Result Type", inApp = true))
    }
}

class RollList(m: Machine, private val dice: Boolean, private val count: Int, private val rolls: List<IntArray>) : Screen(m) {
    private var first = 0
    override val status get() = plain()
    override fun key(k: Key, shift: Boolean) {
        val end = maxOf(0, rolls.size - 4)
        when (k) {
            Key.UP -> if (first > 0) first--
            Key.DOWN -> if (first < end) first++
            Key.PAGE_UP -> first = maxOf(0, first - 4)
            Key.PAGE_DOWN -> first = minOf(end, first + 4)
            Key.BACK, Key.AC, Key.OK, Key.EXE -> m.pop()
            else -> {}
        }
    }
    override fun draw(l: Lcd) {
        val heads = "ABC".take(count).map { it.toString() } + when {
            dice && count == 2 -> listOf("Sum", "Diff"); dice && count == 3 -> listOf("Sum"); !dice && count > 1 -> listOf("●"); else -> emptyList()
        }
        for (k in 0..heads.size) l.rect(19 + 42 * k, 0, 1, 48, Lcd.DARK)
        fun centre(t: String, k: Int, y: Int) = l.text(t, 20 + 42 * k + (40 - 6 * t.length) / 2 - (if (t.length % 2 == 0) 0 else 0), y, Glyphs.SMALL)
        heads.forEachIndexed { k, h -> centre(h, k, 0) }
        for (i in 0 until minOf(4, rolls.size - first)) {
            val y = 10 + 10 * i; val a = rolls[first + i]; val n = "${first + i + 1}"
            l.text(n, 18 - 6 * n.length, y, Glyphs.SMALL)
            a.forEachIndexed { k, v -> centre(if (dice) "$v" else if (v == 1) "●" else "○", k, y) }
            if (heads.size > count) centre("${a.sum()}", count, y)
            if (heads.size > count + 1) centre("${Math.abs(a[0] - a[1])}", count + 1, y)
        }
        Draw.bar(l, first, 4, rolls.size, 48)
    }
}

class RollFreq(m: Machine, private val dice: Boolean, private val head: String, range: IntRange, private val data: List<Int>, private val side: Boolean = false) : Screen(m) {
    private val keys = if (side) listOf(1, 0) else range.toList()
    private var at = 0
    private var first = 0
    override val status get() = plain()
    private fun share(k: Int) = Real.of(data.count { it == keys[k] }.toLong(), data.size.toLong())
    override val value get() = Num(share(at))
    override fun key(k: Key, shift: Boolean) {
        when (k) {
            Key.UP -> if (at > 0) at--
            Key.DOWN -> if (at < keys.size - 1) at++
            Key.PAGE_UP -> at = maxOf(0, at - 4)
            Key.PAGE_DOWN -> at = minOf(keys.size - 1, at + 4)
            Key.BACK, Key.AC, Key.OK, Key.EXE -> m.pop()
            Key.VARIABLE -> m.push(VariableScreen(m))
            else -> {}
        }
    }
    override fun draw(l: Lcd) {
        if (at < first) first = at
        if (at > first + 3) first = at - 3
        for (x in intArrayOf(26, 56, 99)) l.rect(x, 0, 1, 47, Lcd.DARK)
        l.text(head, 24 - 6 * head.length + (if (head.length == 3) 0 else 0), -1, Glyphs.SMALL); l.text("Freq", 30, -1, Glyphs.SMALL); l.text("Rel Fr", 59, -1, Glyphs.SMALL)
        for (i in 0 until minOf(4, keys.size - first)) {
            val k = first + i; val y = 9 + 10 * i
            if (dice || side) { val t = if (side) (if (keys[k] == 1) "●" else "○") else "${keys[k]}"; l.text(t, 23 - 6 * t.length, y, Glyphs.SMALL) }
            else { l.text("●", 5, y, Glyphs.SMALL); l.picture(TIMES, 13, y + 4); l.text("${keys[k]}", 17, y, Glyphs.SMALL) }
            val n = "${data.count { it == keys[k] }}"
            l.text(n, 54 - 6 * n.length, y, Glyphs.SMALL)
            val b = Layout(true).tiny(m.flat.cell(share(k).v, 6)); b.draw(Pen(l, null, false), 95 - b.w, y)
            if (k == at) l.invert(59, y, 37, 8)
        }
        l.text("Attempts", 104, 1); l.text("${data.size}", 104, 15)
        val b = Layout(true).row(m.flat.one(share(at), Shown.DECIMAL)); b.draw(Pen(l, null, false), Lcd.W + 1 - b.w, 49)
    }
    private companion object { val TIMES = arrayOf("#.#", ".#", "#.#") }
}
