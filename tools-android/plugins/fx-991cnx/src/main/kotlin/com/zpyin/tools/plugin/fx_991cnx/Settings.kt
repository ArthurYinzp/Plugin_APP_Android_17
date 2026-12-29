package com.zpyin.tools.plugin.fx_991cnx

enum class Io(val label: String) {
    MATH_MATH("数学输入/数学输出"), MATH_DEC("数学输入/小数输出"), LINE_LINE("线性输入/线性输出"), LINE_DEC("线性输入/小数输出");
    val math get() = this == MATH_MATH || this == MATH_DEC
    val exact get() = this == MATH_MATH || this == LINE_LINE
}

enum class Digits { FIX, SCI, NORM }

/** What the 设置 menu holds. */
class Settings {
    var io = Io.MATH_MATH
    /** The running mode works with linear input whatever the setting is. */
    var linear = false
    val view get() = if (!linear) io else if (io.exact) Io.LINE_LINE else Io.LINE_DEC
    var angle = Angle.DEG
    var digits = Digits.NORM
    /** Decimals of Fix, digits of Sci, 1 or 2 for Norm. */
    var count = 1
    var engineering = false
    var mixed = false
    var polar = false
    /** Statistics has a frequency column. */
    var frequency = false
    /** Equations show complex solutions. */
    var complexRoots = true
    /** Tables have g(x) beside f(x). */
    var twoFunctions = true
    var comma = false
    var separator = false
    var smallFont = false
    var english = false
    var contrast = 8

    /** 复位 1 keeps the language and the contrast. */
    fun reset() = read(Settings().write().filterKeys { it != "contrast" && it != "english" })

    fun write(): Map<String, String> = mapOf(
        "io" to io.name, "angle" to angle.name, "digits" to digits.name, "count" to "$count", "eng" to "$engineering", "mixed" to "$mixed",
        "polar" to "$polar", "freq" to "$frequency", "roots" to "$complexRoots", "two" to "$twoFunctions", "comma" to "$comma", "sep" to "$separator",
        "small" to "$smallFont", "english" to "$english", "contrast" to "$contrast",
    )

    fun read(m: Map<String, String>) {
        fun flag(k: String, f: (Boolean) -> Unit) = m[k]?.toBooleanStrictOrNull()?.let(f)
        fun num(k: String, r: IntRange, f: (Int) -> Unit) = m[k]?.toIntOrNull()?.takeIf { it in r }?.let(f)
        Io.entries.find { it.name == m["io"] }?.let { io = it }
        Angle.entries.find { it.name == m["angle"] }?.let { angle = it }
        Digits.entries.find { it.name == m["digits"] }?.let { digits = it }
        num("count", 0..10) { count = it }
        if (digits == Digits.NORM && count !in 1..2 || digits == Digits.SCI && count == 0 || digits == Digits.FIX && count == 10) count = 1
        flag("eng") { engineering = it }; flag("mixed") { mixed = it }; flag("polar") { polar = it }; flag("freq") { frequency = it }
        flag("roots") { complexRoots = it }; flag("two") { twoFunctions = it }; flag("comma") { comma = it }; flag("sep") { separator = it }
        flag("small") { smallFont = it }; flag("english") { english = it }
        num("contrast", 0..16) { contrast = it }
    }
}
