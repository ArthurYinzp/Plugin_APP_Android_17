package com.zpyin.tools.plugin.fx_991cw

import java.math.BigDecimal

/** The keys, with the legend printed on each and its SHIFT function. */
enum class Key(val face: String, val second: String = "") {
    ON("ON"), HOME("HOME"), SETTINGS("SETTINGS"), BACK("BACK"), UP("▲"), DOWN("▼"), LEFT("◀"), RIGHT("▶"), OK("OK"), PAGE_UP("PAGE UP"), PAGE_DOWN("PAGE DOWN"),
    SHIFT("SHIFT"), VARIABLE("VARIABLE"), FUNCTION("FUNCTION"), CATALOG("CATALOG"), TOOLS("TOOLS"),
    X("x", "QR"), FRAC("▤", "▤"), ROOT("√", "ⁿ√"), POWER("■^□", "■⁻¹"), SQUARE("■²", "log"), LOGB("log", "ln"),
    ANS("Ans"), SIN("sin", "sin⁻¹"), COS("cos", "cos⁻¹"), TAN("tan", "tan⁻¹"), OPEN("(", "="), CLOSE(")", ","),
    D7("7", "π"), D8("8", "e"), D9("9", "i"), DEL("⌫", "INS"), AC("AC", "OFF"),
    D4("4", "A"), D5("5", "B"), D6("6", "C"), TIMES("×"), DIVIDE("÷"),
    D1("1", "D"), D2("2", "E"), D3("3", "F"), PLUS("+", "°′″"), MINUS("−", "(−)"),
    D0("0", "x"), DOT(".", "y"), EXP("×10", "z"), FORMAT("FORMAT"), EXE("EXE", "≈"),
}

/** The indicators above the display; null hides them, as menus do. */
class Status(val math: Boolean, val angle: Angle?, val complex: Char? = null, val up: Boolean = false, val down: Boolean = false, val digits: Digits = Digits.NORM, val engineering: Boolean = false)

/** One screen of the calculator. Screens lie in a stack; the top one is shown and gets the keys. */
abstract class Screen(val m: Machine) {
    /** Handles a key; [shift] tells that SHIFT was pressed before it. */
    abstract fun key(k: Key, shift: Boolean)
    abstract fun draw(l: Lcd)
    open val status: Status? get() = null
    /** The value VARIABLE stores from this screen. */
    open val value: Num? get() = null
    /** Changes the expression being typed on this screen; false when it takes no input. */
    open fun edit(f: (Editor) -> Unit): Boolean = false
    open fun shown() {}
    /** The Input/Output setting has changed. */
    open fun ioChanged() {}
    /** The text a QR code of this screen holds, or null when it offers none. */
    open val qr: String? get() = null

    protected fun plain(up: Boolean = false, down: Boolean = false, angle: Boolean = true, complex: Boolean = false) = Status(
        m.set.view.math, if (angle) m.set.angle else null, if (complex) (if (m.set.polar) '∠' else 'i') else null, up, down, m.set.digits, m.set.engineering,
    )
}

/** The whole calculator without its case: keys go in, dots come out. */
class Machine(val random: () -> Double = Math::random) {
    val set = Settings()
    val vars = HashMap<String, Num>()
    val defined = HashMap<String, Row>()
    var app = App.CALCULATE
    /** Data of the apps that outlives their screens. */
    val memory = Memory()
    val lcd = Lcd()
    val stack = ArrayDeque<Screen>()
    var shift = false; private set
    var off = false; private set
    /** The blinking cursor is visible. */
    var blink = true
    /** Set from another thread to break off a long calculation. */
    @Volatile var stop = false

    val format = Format(set)
    /** The same for places that are always one line high. */
    val flat = Format(set, true)
    val top get() = stack.last()

    init { restart() }

    fun restart() { set.linear = false; stack.clear(); stack.addLast(HomeScreen(this)); shift = false }

    /** Fills the stack anew: HOME below the first screen of [a]. */
    fun open(a: App) {
        if (a != app) memory.left(app)
        app = a
        set.linear = a.linear
        stack.clear(); stack.addLast(HomeScreen(this)); stack.addLast(a.start(this))
    }

    fun push(s: Screen) { stack.addLast(s) }
    fun pop() { if (stack.size > 1) { stack.removeLast(); top.shown() } }
    /** Closes everything above [s]. */
    fun backTo(s: Screen) { while (stack.size > 1 && top !== s) stack.removeLast(); top.shown() }
    fun replace(s: Screen) { stack.removeLast(); stack.addLast(s) }
    /** The nearest screen below the menus. */
    val base get() = stack.last { it !is Overlay }
    fun closeMenus() { while (top.let { it is Overlay && !(it is MenuScreen && it.inApp) } && stack.size > 1) stack.removeLast(); top.shown() }

    fun error(e: Err, then: () -> Unit = {}) = push(ErrorScreen(this, e, then))

    /** Closes the menus and types [ids] on the screen below. */
    fun type(vararg ids: String) = edit { it.type(*ids) }
    fun edit(f: (Editor) -> Unit) { closeMenus(); top.edit(f) }

    fun press(k: Key) {
        blink = true
        stop = false
        if (off) { if (k == Key.ON) { off = false; powerOn() }; return }
        if (k == Key.SHIFT) { shift = !shift; return }
        val s = shift
        shift = false
        when {
            k == Key.ON -> powerOn()
            k == Key.AC && s -> off = true
            top is QrScreen -> top.key(k, s)
            k == Key.HOME -> { memory.ratioReset(); restart() }
            k == Key.X && s -> top.qr?.let { push(QrScreen(this, it)) }
            else -> top.key(k, s)
        }
    }

    private fun powerOn() {
        defined.clear()
        memory.sheet.clear()
        memory.tableClear()
        memory.ratioReset()
        restart()
    }

    fun clearHistory() { stack.forEach { (it as? CalcScreen)?.clearHistory() } }

    /** Opens the menu behind VARIABLE, CATALOG, SETTINGS or FUNCTION. */
    fun common(k: Key, catalog: () -> List<Item>, functions: Boolean = true): Boolean {
        when (k) {
            Key.SETTINGS -> push(Menus.settings(this))
            Key.VARIABLE -> push(VariableScreen(this))
            Key.CATALOG -> { val c = catalog(); if (c.isEmpty()) return false; push(MenuScreen(this, c)) }
            Key.FUNCTION -> if (functions) push(Menus.functions(this)) else return false
            else -> return false
        }
        return true
    }

    // --- values ------------------------------------------------------------------------------------------------

    fun variable(id: String): Num = vars[id] ?: Num.ZERO

    fun env(complex: Boolean = false, value: (String) -> Val? = { null }, call: (String, List<Val>) -> Val? = { _, _ -> null }) = object : Env(
        set.angle, complex, ::variable, value, call, { defined[it] }, { format.round(it) }, random, { n, v -> vars[n] = Num(v) },
    ) { override fun tick() { if (stop || Thread.currentThread().isInterrupted) throw Stopped() } }

    fun evaluate(r: Row, e: Env): Val {
        val v = try { Parser(r).parse().ev(e) } catch (x: StackOverflowError) { throw CalcError(Err.STACK, r, r.size) } catch (x: ArithmeticException) { throw CalcError(Err.MATH, r, r.size) }
        // Results are held in the range the display has.
        if (v is NumV) listOf(v.n.re, v.n.im).forEach { if (it.v.abs() >= LIMIT) throw CalcError(Err.MATH, r, r.size) }
        return v
    }

    /** A typed value: a fraction stays one only when it was typed as one. */
    fun input(r: Row): Real = evaluateReal(r).let { v -> if (v.int != null || r.any { it is Tok && it.id == "⌟" }) v else Real.approx(v.v) }
    fun evaluateReal(r: Row, value: (String) -> Val? = { null }): Real = evaluate(r, env(false, value)).real()

    fun resetSettings() {
        set.reset(); defined.clear(); memory.clear(); app = App.CALCULATE
        restart()
    }
    fun resetVariables() { vars.clear(); restart() }
    fun resetAll() { val s = Settings(); set.read(s.write()); vars.clear(); defined.clear(); memory.clear(); app = App.CALCULATE; restart() }

    // --- display -----------------------------------------------------------------------------------------------

    fun render(): Lcd {
        lcd.clear()
        if (off) return lcd
        top.draw(lcd)
        top.status?.let { strip(it) }
        if (shift) lcd.stripPicture(Art.SHIFT, 8, 1)
        return lcd
    }

    private fun strip(s: Status) {
        if (s.math) lcd.stripPicture(Art.MATH, 25, 2)
        when (s.angle) { Angle.DEG -> Art.DEG; Angle.RAD -> Art.RAD; Angle.GRA -> Art.GRA; null -> null }?.let { lcd.stripPicture(it, if (s.angle == Angle.DEG) 43 else if (s.angle == Angle.RAD) 51 else 59, 2) }
        if (s.digits == Digits.FIX) lcd.stripPicture(Art.FIX, 69, 2)
        if (s.digits == Digits.SCI) lcd.stripPicture(Art.SCI, 83, 2)
        if (s.engineering) lcd.stripPicture(Art.ENG, 98, 2)
        if (s.complex == 'i') lcd.stripPicture(Art.I, 107, 2)
        if (s.complex == '∠') lcd.stripPicture(Art.POLAR, 113, 2)
        if (s.down) lcd.stripPicture(Art.DOWN, 150, 3)
        if (s.up) lcd.stripPicture(Art.UP, 158, 3)
    }

    companion object { val LIMIT: BigDecimal = BigDecimal.TEN.pow(100) }
}

/** The 13 apps in the order of the HOME screen. */
enum class App(val label: String, /** The app always uses linear input. */ val linear: Boolean, val start: (Machine) -> Screen) {
    CALCULATE("Calculate", false, { CalcScreen(it, Calculate(it)) }),
    STATISTICS("Statistics", true, { Statistics.start(it) }),
    DISTRIBUTION("Distribution", true, { Distribution.start(it) }),
    SPREADSHEET("Spreadsheet", true, { SheetScreen(it) }),
    TABLE("Table", false, { TableScreen(it) }),
    EQUATION("Equation", false, { Equations.start(it) }),
    INEQUALITY("Inequality", false, { Inequalities.start(it) }),
    COMPLEX("Complex", false, { CalcScreen(it, ComplexApp(it)) }),
    BASE_N("Base-N", false, { BaseScreen(it) }),
    MATRIX("Matrix", true, { CalcScreen(it, MatrixApp(it, false)) }),
    VECTOR("Vector", true, { CalcScreen(it, MatrixApp(it, true)) }),
    RATIO("Ratio", false, { RatioApp.start(it) }),
    MATH_BOX("Math Box", false, { MathBox.start(it) }),
}
