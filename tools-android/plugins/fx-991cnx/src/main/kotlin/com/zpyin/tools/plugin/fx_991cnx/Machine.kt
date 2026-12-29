package com.zpyin.tools.plugin.fx_991cnx

import java.math.BigDecimal

/** The keys, with the legend printed on each, its SHIFT function and its ALPHA function. */
enum class Key(val face: String, val second: String = "", val third: String = "") {
    SHIFT("SHIFT"), ALPHA("ALPHA"), UP("▲"), DOWN("▼"), LEFT("◀"), RIGHT("▶"), MENU("菜单", "设置"), ON("开机"),
    OPTN("OPTN"), CALC("CALC", "SOLVE", "="), INT("∫", "d/dx", ":"), X("x", "Σ"),
    FRAC("分数", "带分数", "÷R"), ROOT("√", "³√"), SQUARE("x²", "x³", "DEC"), POWER("xⁿ", "ˣ√", "HEX"), LOGB("log□", "10ˣ", "BIN"), LN("ln", "eˣ", "OCT"),
    NEG("(−)", "log", "A"), DMS("°’”", "FACT", "B"), INV("x⁻¹", "x!", "C"), SIN("sin", "sin⁻¹", "D"), COS("cos", "cos⁻¹", "E"), TAN("tan", "tan⁻¹", "F"),
    STO("STO", "调用"), ENG("ENG", "←", "i"), OPEN("(", "Abs"), CLOSE(")", ",", "x"), SD("S⇔D", "a b/c⇔d/c", "y"), MPLUS("M+", "M−", "M"),
    D7("7", "科学常数"), D8("8", "单位换算"), D9("9", "复位"), DEL("DEL", "插入", "撤消"), AC("AC", "关机"),
    D4("4"), D5("5"), D6("6"), TIMES("×", "nPr"), DIVIDE("÷", "nCr"),
    D1("1"), D2("2"), D3("3"), PLUS("+", "Pol"), MINUS("−", "Rec"),
    D0("0", "Rnd"), DOT(".", "Ran#", "RanInt"), EXP("×10ˣ", "π", "e"), ANS("Ans", "%"), EXE("=", "≈");

    val digit: Int? get() = if (face.length == 1 && face[0] in '0'..'9') face[0] - '0' else null
    /** The variable whose name stands above the key in red. */
    val variable: String? get() = when (this) {
        NEG -> "A"; DMS -> "B"; INV -> "C"; SIN -> "D"; COS -> "E"; TAN -> "F"; MPLUS -> "M"; CLOSE, X -> Ch.X; SD -> Ch.Y; else -> null
    }
}

/** What was pressed before a key. */
enum class Mod { NONE, SHIFT, ALPHA }

/** The indicators above the display. */
class Status(
    val math: Boolean = false, val angle: Angle? = null, val complex: Char? = null, val up: Boolean = false, val down: Boolean = false,
    val digits: Digits = Digits.NORM, val engineering: Boolean = false, /** ◀ leads back to the menu below. */ val left: Boolean = false,
    /** More statements follow the result. */ val pause: Boolean = false, val memory: Boolean = false,
)

/** One screen of the calculator. Screens lie in a stack; the top one is shown and gets the keys. */
abstract class Screen(val m: Machine) {
    /** Handles a key; [mod] tells whether SHIFT or ALPHA was pressed before it. */
    abstract fun key(k: Key, mod: Mod)
    abstract fun draw(l: Lcd)
    open val status: Status? get() = null
    /** Changes the expression being typed on this screen; false when it takes no input. */
    open fun edit(f: (Editor) -> Unit): Boolean = false
    /** Whether STO, constants and unit conversions make sense here. */
    open val types: Boolean get() = false
    /** Puts what is shown into the variable [name]. */
    open fun store(name: String) {}
    open val storable: Boolean get() = false
    open fun shown() {}
    /** The mode has been started with this screen. */
    open fun opened() {}
    /** The input/output setting has changed. */
    open fun ioChanged() {}
    /** What a reader of the screen would hear. */
    open val spoken: String get() = ""

    protected fun plain(up: Boolean = false, down: Boolean = false, complex: Char? = null, pause: Boolean = false) = Status(
        m.set.view.math, m.set.angle, complex, up, down, m.set.digits, m.set.engineering, false, pause, !m.variable("M").isZero,
    )
    protected fun nested() = Status(left = m.stack.indexOf(this) > 0 && m.stack[m.stack.indexOf(this) - 1] is Overlay)
}

/** The whole calculator without its case: keys go in, dots come out. */
class Machine(val random: () -> Double = Math::random) {
    val set = Settings()
    val vars = HashMap<String, Num>()
    var app = App.CALCULATE
    /** Data of the modes that outlives their screens. */
    val memory = Memory()
    val lcd = Lcd()
    val stack = ArrayDeque<Screen>()
    var mod = Mod.NONE; private set
    /** STO waits for the name of a variable. */
    var storing = false; private set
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

    fun restart() { open(app) }

    /** Fills the stack anew with the first screen of [a]. */
    fun open(a: App) {
        if (a != app) memory.left(app)
        app = a
        set.linear = a.linear
        mod = Mod.NONE; storing = false
        stack.clear(); stack.addLast(a.start(this)); top.opened()
    }

    private val floating get() = (top as? Overlay)?.fixed == false
    fun push(s: Screen) { stack.addLast(s) }
    fun pop() { if (stack.size > 1) { stack.removeLast(); top.shown() } }
    /** Closes everything above [s]. */
    fun backTo(s: Screen) { while (stack.size > 1 && top !== s) stack.removeLast(); top.shown() }
    fun replace(s: Screen) { stack.removeLast(); stack.addLast(s) }
    fun closeMenus() { while (floating && stack.size > 1) stack.removeLast(); top.shown() }

    fun error(e: Err, then: () -> Unit = {}, cancel: () -> Unit = then) = push(ErrorScreen(this, e, then, cancel))

    /** Closes the menus and types [ids] on the screen below. */
    fun type(vararg ids: String) = edit { it.type(*ids) }
    fun edit(f: (Editor) -> Unit) { closeMenus(); top.edit(f) }

    fun press(k: Key) {
        blink = true
        stop = false
        if (off) { if (k == Key.ON) { off = false; restart() }; return }
        if (k == Key.SHIFT) { mod = if (mod == Mod.SHIFT) Mod.NONE else Mod.SHIFT; storing = false; return }
        if (k == Key.ALPHA) { mod = if (mod == Mod.ALPHA) Mod.NONE else Mod.ALPHA; return }
        val s = mod
        mod = Mod.NONE
        if (storing) {
            storing = false
            k.variable?.let { top.store(it); return }
            if (k == Key.STO || k == Key.AC) return
        }
        when {
            k == Key.ON -> { clearHistory(); restart() }
            k == Key.AC && s == Mod.SHIFT -> off = true
            k == Key.MENU && s == Mod.SHIFT -> { if (top !is MainMenu) { while (stack.size > 1 && floating) stack.removeLast(); push(Menus.settings(this)) } }
            k == Key.MENU -> if (top is MainMenu) pop() else { while (stack.size > 1 && floating) stack.removeLast(); push(MainMenu(this)) }
            k == Key.D9 && s == Mod.SHIFT -> { if (top !is MainMenu) push(Menus.reset(this)) }
            k == Key.STO && s == Mod.NONE -> storing = top.storable
            k == Key.STO && s == Mod.SHIFT -> if (top.types) push(VariableScreen(this))
            k == Key.D7 && s == Mod.SHIFT -> if (top.types && app != App.BASE_N) push(Menus.constants(this))
            k == Key.D8 && s == Mod.SHIFT -> if (top.types && app != App.BASE_N) push(Menus.units(this))
            else -> top.key(k, s)
        }
    }

    fun clearHistory() { stack.forEach { (it as? CalcScreen)?.clearHistory(); (it as? BaseScreen)?.clearHistory() } }

    // --- values ------------------------------------------------------------------------------------------------

    fun variable(id: String): Num = vars[id] ?: Num.ZERO

    fun env(complex: Boolean = false, value: (String) -> Val? = { null }, call: (String, List<Val>) -> Val? = { _, _ -> null }) = object : Env(
        set.angle, complex, ::variable, value, call, { format.round(it) }, random, { n, v -> vars[n] = Num(v) },
    ) { override fun tick() { if (stop || Thread.currentThread().isInterrupted) throw Stopped() } }

    fun evaluate(r: Row, e: Env, from: Int = 0, to: Int = r.size): Val {
        val v = try { Parser(r, from, to).parse().ev(e) } catch (x: StackOverflowError) { throw CalcError(Err.STACK, r, to) } catch (x: ArithmeticException) { throw CalcError(Err.MATH, r, to) }
        check(v, r, to)
        return v
    }

    /** Results are held in the range the display has. */
    private fun check(v: Val, r: Row, at: Int) { if (v is NumV) listOf(v.n.re, v.n.im).forEach { if (it.v.abs() >= LIMIT) throw CalcError(Err.MATH, r, at) } }

    /** A typed value: a fraction stays one only when it was typed as one. */
    fun input(r: Row): Real = evaluateReal(r).let { v -> if (v.int != null || r.any { it is Tok && it.id == "⌟" }) v else Real.approx(v.v) }
    fun evaluateReal(r: Row, value: (String) -> Val? = { null }): Real = evaluate(r, env(false, value)).real()

    fun resetSettings() { set.reset(); memory.clear(); app = App.CALCULATE; restart() }
    fun resetVariables() { vars.clear(); restart() }
    fun resetAll() { set.read(Settings().write()); vars.clear(); memory.clear(); app = App.CALCULATE; restart() }

    // --- display -----------------------------------------------------------------------------------------------

    /** A menu text in the language that is set. */
    fun say(s: String) = if (set.english) English.of(s) else s

    fun render(): Lcd {
        lcd.clear()
        if (off) return lcd
        top.draw(lcd)
        top.status?.let { strip(it) }
        if (mod == Mod.SHIFT) lcd.stripPicture(Art.SHIFT, 3, 1)
        if (mod == Mod.ALPHA) lcd.stripPicture(Art.ALPHA, 11, 2)
        if (storing) lcd.stripPicture(Art.STORE, 27, 2)
        return lcd
    }

    private fun strip(s: Status) {
        if (s.memory) lcd.stripPicture(Art.MEMORY, 19, 2)
        if (s.math) lcd.stripPicture(Art.MATH, 42, 2)
        when (s.angle) { Angle.DEG -> Art.DEG to 59; Angle.RAD -> Art.RAD to 67; Angle.GRA -> Art.GRA to 75; null -> null }?.let { (p, x) -> lcd.stripPicture(p, x, 2) }
        if (s.digits == Digits.FIX) lcd.stripPicture(Art.FIX, 83, 2)
        if (s.digits == Digits.SCI) lcd.stripPicture(Art.SCI, 97, 2)
        if (s.engineering) lcd.stripPicture(Art.ENG, 111, 2)
        if (s.complex == 'i') lcd.stripPicture(Art.I, 123, 2)
        if (s.complex == '∠') lcd.stripPicture(Art.POLAR, 125, 2)
        if (s.left) lcd.stripPicture(Art.HISTORY, 146, 3)
        if (s.down) lcd.stripPicture(Art.DOWN, 152, 3)
        if (s.up) lcd.stripPicture(Art.UP, 158, 3)
        if (s.pause) lcd.stripPicture(Art.PAUSE, 168, 3)
    }

    companion object { val LIMIT: BigDecimal = BigDecimal.TEN.pow(100) }
}

/** The ten modes in the order of the main menu. */
enum class App(val label: String, /** The mode always uses linear input. */ val linear: Boolean, val start: (Machine) -> Screen) {
    CALCULATE("计算", false, { CalcScreen(it, Calculate(it)) }),
    COMPLEX("复数", false, { CalcScreen(it, ComplexApp(it)) }),
    BASE_N("基数", true, { BaseScreen(it) }),
    MATRIX("矩阵", true, { MatrixApp.start(it, false) }),
    VECTOR("向量", true, { MatrixApp.start(it, true) }),
    STATISTICS("统计", true, { Statistics.start(it) }),
    TABLE("表格", false, { TableEntry(it, 0) }),
    EQUATION("方程/函数", false, { Equations.start(it) }),
    INEQUALITY("不等式", false, { Inequalities.start(it) }),
    RATIO("比例", false, { RatioApp.start(it) });
    val key: Char get() = if (ordinal < 9) '1' + ordinal else 'A'
}
