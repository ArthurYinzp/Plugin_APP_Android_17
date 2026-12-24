package com.zpyin.tools.plugin.fx_991cw

enum class Io(val label: String) {
    MATH_MATH("MathI/MathO"), MATH_DEC("MathI/DecimalO"), LINE_LINE("LineI/LineO"), LINE_DEC("LineI/DecimalO");
    val math get() = this == MATH_MATH || this == MATH_DEC
    val exact get() = this == MATH_MATH || this == LINE_LINE
}

enum class Digits { FIX, SCI, NORM }

/** What the SETTINGS menu holds. */
class Settings {
    var io = Io.MATH_MATH
    /** The running app works with linear input whatever the setting is. */
    var linear = false
    val view get() = if (!linear) io else if (io.exact) Io.LINE_LINE else Io.LINE_DEC
    var angle = Angle.DEG
    var digits = Digits.NORM
    /** Decimals of Fix, digits of Sci, 1 or 2 for Norm. */
    var count = 1
    var engineering = false
    var mixed = false
    var polar = false
    var comma = false
    var separator = false
    var contrast = 8
    var offAfter = 10
    var smallFont = false
    var qrVersion = 11

    /** [Reset] > [Settings & Data] keeps the contrast and the automatic power-off. */
    fun reset() {
        val d = Settings()
        read(d.write().filterKeys { it != "contrast" && it != "off" })
    }

    fun write(): Map<String, String> = mapOf(
        "io" to io.name, "angle" to angle.name, "digits" to digits.name, "count" to "$count", "eng" to "$engineering", "mixed" to "$mixed",
        "polar" to "$polar", "comma" to "$comma", "sep" to "$separator", "contrast" to "$contrast", "off" to "$offAfter",
        "small" to "$smallFont", "qr" to "$qrVersion",
    )

    fun read(m: Map<String, String>) {
        fun flag(k: String, f: (Boolean) -> Unit) = m[k]?.toBooleanStrictOrNull()?.let(f)
        fun num(k: String, r: IntRange, f: (Int) -> Unit) = m[k]?.toIntOrNull()?.takeIf { it in r }?.let(f)
        Io.entries.find { it.name == m["io"] }?.let { io = it }
        Angle.entries.find { it.name == m["angle"] }?.let { angle = it }
        Digits.entries.find { it.name == m["digits"] }?.let { digits = it }
        num("count", 0..10) { count = it }
        if (digits == Digits.NORM && count !in 1..2) count = 1
        flag("eng") { engineering = it }; flag("mixed") { mixed = it }; flag("polar") { polar = it }
        flag("comma") { comma = it }; flag("sep") { separator = it }; flag("small") { smallFont = it }
        num("contrast", 0..16) { contrast = it }; num("off", 10..60) { offAfter = it }; num("qr", 3..11) { qrVersion = it }
    }
}
