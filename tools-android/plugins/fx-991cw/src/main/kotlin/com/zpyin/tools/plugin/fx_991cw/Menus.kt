package com.zpyin.tools.plugin.fx_991cw

/** The menus every app shares. */
object Menus {
    private fun Machine.menu(items: List<Item>, at: Int = 0) = push(MenuScreen(this, items, at))

    // --- SETTINGS ----------------------------------------------------------------------------------------------

    fun settings(m: Machine) = MenuScreen(m, listOf(
        Item("Calc Settings", true) { m.menu(calc(m)) },
        Item("System Settings", true) { m.menu(system(m)) },
        Item("Reset", true) { m.menu(reset(m)) },
        Item("Get Started", true) { m.push(QrScreen(m, "https://wes.casio.com", "Get Started")) },
    ))

    /** A list of choices of which one is marked; choosing keeps the list open, as AC closes it. */
    private fun <T> choice(m: Machine, all: List<Pair<String, T>>, get: () -> T, set: (T) -> Unit) {
        fun items(): List<Item> = all.mapIndexed { i, (label, v) ->
            Item(label, mark = if (get() == v) '◉' else '○') { set(v); m.replace(MenuScreen(m, items(), i)) }
        }
        m.menu(items(), all.indexOfFirst { it.second == get() }.coerceAtLeast(0))
    }

    private fun calc(m: Machine): List<Item> {
        val s = m.set
        return listOf(
            Item("Input/Output", true) {
                choice(m, Io.entries.map { it.label to it }, { s.io }) {
                    if (it != s.io) {
                        if (it.math != s.io.math) m.defined.clear()
                        s.io = it
                        m.memory.tableClear()
                        m.stack.forEach { x -> x.ioChanged() }
                    }
                }
            },
            Item("Angle Unit", true) { choice(m, listOf("Degree" to Angle.DEG, "Radian" to Angle.RAD, "Gradian" to Angle.GRA), { s.angle }) { s.angle = it } },
            Item("Number Format", true) { m.menu(digits(m), Digits.entries.indexOf(s.digits)) },
            Item("Engineer Symbol", true) { onOff(m, { s.engineering }) { s.engineering = it } },
            Item("Fraction Result", true) { choice(m, listOf("Mixed Fraction" to true, "Improp Fraction" to false), { s.mixed }) { s.mixed = it } },
            Item("Complex Result", true) { choice(m, listOf("a+b${Ch.I}" to false, "r∠θ" to true), { s.polar }) { s.polar = it } },
            Item("Decimal Mark", true) { choice(m, listOf("Dot" to false, "Comma" to true), { s.comma }) { s.comma = it } },
            Item("Digit Separator", true) { onOff(m, { s.separator }) { s.separator = it } },
        )
    }

    fun onOff(m: Machine, get: () -> Boolean, set: (Boolean) -> Unit) = choice(m, listOf("On" to true, "Off" to false), get, set)

    private fun digits(m: Machine): List<Item> {
        val s = m.set
        fun item(name: String, d: Digits, r: IntRange) = Item(name, true, if (s.digits == d) '◉' else '○') {
            choice(m, r.map { "$name $it" to (d to it) }, { s.digits to s.count }) { (a, b) -> s.digits = a; s.count = b; refresh(m, digits(m), Digits.entries.indexOf(a)) }
        }
        return listOf(item("Fix", Digits.FIX, 0..9), item("Sci", Digits.SCI, 1..10), item("Norm", Digits.NORM, 1..2))
    }

    /** Redraws the marks of the menu below the open one. */
    private fun refresh(m: Machine, items: List<Item>, at: Int) { val k = m.stack.size - 2; if (m.stack[k] is MenuScreen) m.stack[k] = MenuScreen(m, items, at) }

    private fun system(m: Machine): List<Item> {
        val s = m.set
        return listOf(
            Item("Contrast", true) { m.push(ContrastScreen(m)) },
            Item("Auto Power Off", true) { choice(m, listOf("10 Min." to 10, "60 Min." to 60), { s.offAfter }) { s.offAfter = it } },
            Item("MultiLine Font", true) { choice(m, listOf("Normal Font" to false, "Small Font" to true), { s.smallFont }) { s.smallFont = it } },
            Item("QR Code", true) { choice(m, listOf("Version 3" to 3, "Version 11" to 11), { s.qrVersion }) { s.qrVersion = it } },
        )
    }

    private fun reset(m: Machine): List<Item> {
        fun ask(label: String, f: () -> Unit) = Item(label, true) { m.push(MenuScreen(m, listOf(Item("Yes") { f() }, Item("Cancel") { m.pop() }), 0, "Reset OK?")) }
        return listOf(
            ask("Settings & Data") { m.resetSettings() }, ask("Variable Memory") { m.resetVariables() }, ask("Initialize All") { m.resetAll() },
        )
    }

    // --- FUNCTION ----------------------------------------------------------------------------------------------

    fun functions(m: Machine) = MenuScreen(m, listOf(
        Item("f(${Ch.X})") { m.type("f(") }, Item("g(${Ch.X})") { m.type("g(") },
        Item("Define f(${Ch.X})") { m.closeMenus(); define(m, "f(") }, Item("Define g(${Ch.X})") { m.closeMenus(); define(m, "g(") },
    ))

    fun define(m: Machine, id: String, then: () -> Unit = {}) = m.push(EntryScreen(m, "$id${Ch.X})=", m.defined[id]?.copy() ?: Row(), listOf(if (id == "f(") "g(" else "f(")) { r ->
        if (r.size == 0) m.defined.remove(id) else { Parser(r).parse(); m.defined[id] = r }
        then()
    })

    // --- CATALOG -----------------------------------------------------------------------------------------------

    /** The CATALOG menu: the app's own groups first. */
    fun catalog(m: Machine, own: List<Item>, percent: Boolean = true): List<Item> {
        fun t(label: String, vararg id: String) = Item(label) { m.type(*id) }
        fun group(label: String, items: () -> List<Item>) = Item(label, true) { m.menu(items()) }
        fun form(label: String, k: Kind, vararg line: String) = Item(label) { m.edit { if (it.math) it.template(k) else it.type(*line) } }
        val math = m.set.view.math
        return own + listOf(
            group("Func Analysis") { listOfNotNull(
                form("Derivative(d/d${Ch.X})", Kind.DERIV, "d/d${Ch.X}("), form("Integration(∫)", Kind.INT, "∫("), form("Summation(Σ)", Kind.SUM, "Σ("),
                if (math) form("Logarithm(log" + Ch.sub("a") + "b)", Kind.LOGB, "log(") else null,
                t("Logarithm(log)", "log("), t("Natural Logarithm", "ln("),
            ) },
            group("Probability") { listOfNotNull(
                if (percent) t("%", "%") else null, t("Factorial(!)", "!"), t("Permutation(P)", "ᴘ"), t("Combination(C)", "ᴄ"), t("Random Number", "Ran#"), t("Random Integer", "RanInt#("),
            ) },
            group("Numeric Calc") { listOf(form("Absolute Value", Kind.ABS, "Abs("), t("Round Off", "Rnd(")) },
            group("Angle/Coord/Sexa") { listOf(
                t("Degrees", "°"), t("Radians", "ʳ"), t("Gradians", "ᵍ"), t("Rect to Polar", "Pol("), t("Polar to Rect", "Rec("), t("Degs Mins Secs", "▫"),
            ) },
            group("Hyperbolic/Trig") { listOf("sinh", "cosh", "tanh", "sinh⁻¹", "cosh⁻¹", "tanh⁻¹", "sin", "cos", "tan", "sin⁻¹", "cos⁻¹", "tan⁻¹").map { t(it.replace("⁻¹", Ch.INV), "$it(") } },
            group("Engineer Symbol") { listOf("Milli", "Micro", "Nano", "Pico", "Femto", "Kilo", "Mega", "Giga", "Tera", "Peta", "Exa").mapIndexed { i, n -> t("${Ch.ENG[i]}:$n", Ch.ENG[i].toString()) } },
            group("Sci Constants") { Constants.groups.map { (name, c) -> Item(name, true) { m.push(ListScreen(m, c.map { it.label }) { i -> m.type(c[i].id) }) } } },
            group("Unit Conversions") { Units.groups.map { (name, u) -> Item(name, true) { m.push(ListScreen(m, u.map { it.label }) { i -> m.type(u[i].id) }) } } },
            group("Other") { listOf(
                t("Ans", "Ans"), t("π", "π"), t(Ch.E, Ch.E), key(m, "√(", Key.ROOT, false), key(m, "ⁿ√(", Key.ROOT, true), key(m, Ch.INV, Key.POWER, true), key(m, "²", Key.SQUARE, false),
                key(m, "^(", Key.POWER, false), t("-", "-"), t(",", ","), t("(", "("), t(")", ")"),
            ) },
        )
    }

    private fun key(m: Machine, label: String, k: Key, shift: Boolean) = Item(label) { m.edit(Typing.typed(k, shift)!!) }
}

/** The contrast setting: ◀ and ▶ make the display lighter and darker. */
class ContrastScreen(m: Machine) : Screen(m), Overlay {
    override fun key(k: Key, shift: Boolean) {
        when (k) {
            Key.LEFT -> m.set.contrast = maxOf(0, m.set.contrast - 1)
            Key.RIGHT -> m.set.contrast = minOf(16, m.set.contrast + 1)
            Key.BACK, Key.OK, Key.EXE -> m.pop()
            Key.AC -> m.closeMenus()
            else -> {}
        }
    }
    override fun draw(l: Lcd) {
        l.text("Contrast", 52, 1)
        l.picture(Art.MORE_LEFT, 20, 30); l.picture(Art.MORE, 162, 30)
        l.rect(40, 30, 112, 9); l.rect(41, 31, 110, 7, Lcd.WHITE); l.rect(42, 32, 108 * m.set.contrast / 16, 5)
        l.text("Light", 4, 48, Glyphs.MID); l.text("Dark", 162, 48, Glyphs.MID)
    }
}
