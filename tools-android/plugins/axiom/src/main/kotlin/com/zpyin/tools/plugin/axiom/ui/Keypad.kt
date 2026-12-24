package com.zpyin.tools.plugin.axiom.ui

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zpyin.tools.plugin.axiom.Action
import com.zpyin.tools.plugin.axiom.Action.Ins
import com.zpyin.tools.plugin.axiom.Action.Seq
import com.zpyin.tools.plugin.axiom.Action.Tpl
import com.zpyin.tools.plugin.axiom.edit.Kind
import com.zpyin.tools.plugin.axiom.engine.Radix

enum class KeyStyle { DIGIT, FUNC, OP, ACCENT, DANGER }

/** A key; a long press runs [alt] when there is one (its label shows in the corner). */
@Immutable
data class Key(
    val label: String,
    val action: Action?,
    val alt: Key? = null,
    val style: KeyStyle = KeyStyle.FUNC,
    val onPress: (() -> Unit)? = null,
)

enum class Tab(val label: String) {
    FUNC("Func"), CALC("Calc"), SOLVE("Solve"), COMPLEX("Complex"), BASE("Base"), VARS("Vars"),
    MATRIX("Matrix"), VECTOR("Vector"), SHEET("Cells"),
}

private fun k(label: String, code: String, alt: Key? = null) = Key(label, Ins(code), alt)
private fun t(label: String, kind: Kind, alt: Key? = null) = Key(label, Tpl(kind), alt)
private fun pow(n: String) = Seq(listOf(Tpl(Kind.POW), Ins(n), Action.Right))

/** The function area for [tab]; [system] opens the n-unknowns linear system editor. */
fun tabKeys(tab: Tab, radix: Radix?, complexOn: Boolean, polar: Boolean, system: (Int) -> Unit): List<List<Key>> = when (tab) {
    Tab.FUNC -> listOf(
        listOf(Key("x²", pow("2"), Key("x³", pow("3"))), t("xʸ", Kind.POW, t("ʸ√x", Kind.ROOT)),
            t("√", Kind.SQRT, Key("∛", Seq(listOf(Tpl(Kind.ROOT), Ins("3"), Action.Right)))), t("▭⁄▭", Kind.FRAC),
            k("x⁻¹", "⁻¹", k("x!", "!")), t("logₐ", Kind.LOGB, k("log₂", "log2("))),
        listOf(k("sin", "sin(", k("sin⁻¹", "asin(")), k("cos", "cos(", k("cos⁻¹", "acos(")),
            k("tan", "tan(", k("tan⁻¹", "atan(")), k("log", "log(", Key("10ˣ", Seq(listOf(Action.Times, Ins("1"), Ins("0"), Tpl(Kind.POW))))),
            k("ln", "ln(", Key("eˣ", Seq(listOf(Ins("e"), Tpl(Kind.POW))))), k("π", "π", k("e", "e"))),
        listOf(k("sinh", "sinh(", k("sinh⁻¹", "asinh(")), k("cosh", "cosh(", k("cosh⁻¹", "acosh(")),
            k("tanh", "tanh(", k("tanh⁻¹", "atanh(")), k("ⁿPᵣ", "nPr", k("ⁿCᵣ", "nCr")), t("|x|", Kind.ABS), k("%", "%")),
        listOf(k(",", ","), Key("S⇔D", Action.ToggleSD), Key("ENG", Action.Eng(-1), Key("←ENG", Action.Eng(1))),
            k("Ran#", "Rand", k("RanInt", "RanInt(")), k("Pol", "Pol(", k("Rec", "Rec(")), Key("x", Ins("x"), Key("y", Ins("y")))),
    )
    Tab.CALC -> listOf(
        listOf(t("d/dx", Kind.DERIV), t("∫", Kind.INTEG), t("Σ", Kind.SUM), t("Π", Kind.PROD), k("x", "x"), k(",", ",")),
        listOf(k("gcd", "gcd(", k("lcm", "lcm(")), k("mod", "mod("), k("⌊x⌋", "floor(", k("⌈x⌉", "ceil(")),
            k("round", "round(", k("DMS", "dms(")), k("sec", "sec(", k("csc", "csc(")), k("cot", "cot(", k("log₂", "log2("))),
    )
    Tab.SOLVE -> listOf(
        listOf(k("x", "x"), k("=", "="), Key("SOLVE", Action.Solve, style = KeyStyle.ACCENT), t("x²…", Kind.POW), k("(", "("), k(")", ")")),
        listOf(Key("2 eq", null, onPress = { system(2) }), Key("3 eq", null, onPress = { system(3) }),
            Key("4 eq", null, onPress = { system(4) }), k("y", "y"), k("A", "A"), k("B", "B")),
    )
    Tab.COMPLEX -> listOf(
        listOf(k("i", "i"), k("∠", "∠"), t("|z|", Kind.ABS), k("arg", "arg("), k("conj", "conj("), k("Re", "Re(")),
        listOf(k("Im", "Im("), Key(if (complexOn) "ℂ on" else "ℂ off", Action.ToggleComplex, style = if (complexOn) KeyStyle.OP else KeyStyle.FUNC),
            Key(if (polar) "r∠θ" else "a+bi", Action.TogglePolar), Key("S⇔D", Action.ToggleSD), k("π", "π"), k("e", "e")),
    )
    Tab.BASE -> listOf(
        Radix.entries.map { r -> Key(r.label, Action.SetRadix(r), style = if (radix == r) KeyStyle.OP else KeyStyle.FUNC) } +
            Key("Off", Action.SetRadix(null), style = if (radix == null) KeyStyle.OP else KeyStyle.FUNC),
        listOf("A", "B", "C", "D", "E", "F").map { k(it, it) },
        listOf(k("and", "and"), k("or", "or"), k("xor", "xor"), k("xnor", "xnor"), k("Not", "not("), k("Neg", "neg(")),
    )
    Tab.VARS -> listOf(
        listOf("A", "B", "C", "D", "E", "F").map { Key(it, Action.Var(it)) },
        listOf(Key("x", Action.Var("x")), Key("y", Action.Var("y")), Key("M", Action.Var("M")),
            Key("STO", Action.Store, style = KeyStyle.OP), Key("M+", Action.MPlus, Key("M−", Action.MMinus)), Key("PreAns", Action.Var("PreAns"))),
        listOf(Key("Clear vars", Action.ClearVars, style = KeyStyle.DANGER)),
    )
    Tab.MATRIX -> listOf(
        listOf(k("MatA", "MatA"), k("MatB", "MatB"), k("MatC", "MatC"), k("MatD", "MatD"), k("MatAns", "MatAns"), k("det", "det(", k("Tr", "tr("))),
        listOf(k("Trn", "trn(", k("Trnᴴ", "trnH(")), k("Iden", "iden("), k("Rref", "rref("), k("Rank", "rank("), k("x⁻¹", "⁻¹", k("Adj", "adj(")),
            Key("x²", pow("2"), Key("x³", pow("3")))),
        listOf(t("|x|", Kind.ABS), t("xʸ", Kind.POW), t("√", Kind.SQRT), t("▭⁄▭", Kind.FRAC), k(",", ","), k("i", "i", k("π", "π"))),
    )
    Tab.VECTOR -> listOf(
        listOf(k("VctA", "VctA"), k("VctB", "VctB"), k("VctC", "VctC"), k("VctD", "VctD"), k("VctAns", "VctAns"), k("Dot", "dot(")),
        listOf(k("Cross", "cross("), k("Angle", "angle("), k("UnitV", "unitV("), k("Norm", "norm("), k(",", ","), k("MatA", "MatA")),
        listOf(t("√", Kind.SQRT), t("▭⁄▭", Kind.FRAC), Key("x²", pow("2")), k("i", "i", k("π", "π")), k("sin", "sin("), k("cos", "cos(")),
    )
    Tab.SHEET -> listOf(
        listOf("A", "B", "C", "D", "E").map { k(it, it) } + k(":", ":"),
        listOf(k("Sum", "Sum("), k("Mean", "Mean("), k("Min", "Min("), k("Max", "Max("), k(",", ","), k("$", "$")),
    )
}

/** Digits, operators, editing and "=": always on screen. [enter] labels the "=" key. */
fun mainKeys(enter: String = "="): List<List<Key>> = listOf(
    listOf(Key("◀", Action.Left), Key("▶", Action.Right), k("(", "("), k(")", ")"), Key("AC", Action.Clear, style = KeyStyle.DANGER)),
    listOf(d("7"), d("8"), d("9"), Key("⌫", Action.Delete, style = KeyStyle.DANGER), Key("÷", Ins("÷"), style = KeyStyle.OP)),
    listOf(d("4"), d("5"), d("6"), Key("×", Ins("×"), style = KeyStyle.OP), Key("−", Ins("−"), style = KeyStyle.OP)),
    listOf(d("1"), d("2"), d("3"), Key("+", Ins("+"), style = KeyStyle.OP), Key("Ans", Action.Var("Ans"), Key("PreAns", Action.Var("PreAns")))),
    listOf(d("0"), d("."), Key("×10ˣ", Ins("ᴇ"), style = KeyStyle.DIGIT), Key("(−)", Ins("−"), style = KeyStyle.DIGIT),
        Key(enter, Action.Equals, style = KeyStyle.ACCENT)),
)

private fun d(n: String) = Key(n, Ins(n), style = KeyStyle.DIGIT)

private val KeyShape = RoundedCornerShape(16.dp)
private val CompactKeyShape = RoundedCornerShape(10.dp)

@Composable
fun KeyGrid(
    rows: List<List<Key>>,
    onAction: (Action) -> Unit,
    modifier: Modifier = Modifier,
    gap: Dp = 8.dp,
    compact: Boolean = false,
    disabled: (Key) -> Boolean = { false },
) {
    val cols = rows.maxOf { it.size }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(gap)) {
        for (r in rows) {
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(gap)) {
                for (key in r) KeyButton(key, onAction, enabled = !disabled(key), compact = compact)
                repeat(maxOf(0, cols - r.size)) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun RowScope.KeyButton(key: Key, onAction: (Action) -> Unit, enabled: Boolean, compact: Boolean) {
    val view = LocalView.current
    val c = Palette.c
    val bg = when (key.style) {
        KeyStyle.DIGIT -> c.digit
        KeyStyle.FUNC, KeyStyle.DANGER -> c.func
        KeyStyle.OP -> c.op
        KeyStyle.ACCENT -> c.accent
    }
    val fg = when (key.style) {
        KeyStyle.DANGER -> c.danger
        KeyStyle.OP -> c.accentLight
        KeyStyle.ACCENT -> c.onAccent
        else -> c.text
    }
    val shape = if (compact) CompactKeyShape else KeyShape
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    fun run(k: Key) {
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        k.onPress?.invoke()
        k.action?.let(onAction)
    }
    val big = key.style == KeyStyle.DIGIT || key.style == KeyStyle.OP || key.style == KeyStyle.ACCENT && key.label.length <= 2
    val hasAlt = key.alt != null
    val noFontPad = remember { PlatformTextStyle(includeFontPadding = false) }
    val mainSize = if (compact) {
        when {
            big && key.label.length <= 2 -> 20.sp
            key.label.length <= 2 -> 13.5.sp
            key.label.length <= 3 -> 12.sp
            else -> 10.5.sp
        }
    } else {
        if (big && key.label.length <= 2) 24.sp else if (key.label.length <= 3) 17.sp else 14.sp
    }
    Box(
        Modifier.weight(1f).fillMaxHeight().pressable(pressed, 0.95f).clip(shape)
            .background(bg)
            .then(if (!c.dark && key.style == KeyStyle.DIGIT) Modifier.border(1.dp, c.outline, shape) else Modifier)
            .background(if (pressed) fg.copy(alpha = 0.10f) else Color.Transparent)
            .alpha(if (enabled) 1f else 0.3f)
            .combinedClickable(
                interactionSource = source,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onLongClickLabel = key.alt?.label,
                onLongClick = key.alt?.let { alt -> { run(alt) } },
                onClick = { run(key) },
            ),
    ) {
        // When a key carries a top-right alt label on compact screens, place the primary white label
        // at BottomStart (shifted left and down) so the two labels sit diagonally opposite with zero overlap.
        Text(
            key.label,
            color = fg,
            maxLines = 1,
            softWrap = false,
            modifier = if (compact && hasAlt) {
                Modifier.align(Alignment.BottomStart).padding(start = 6.dp, bottom = 4.dp)
            } else {
                Modifier.align(Alignment.Center)
            },
            style = TextStyle(
                fontSize = mainSize,
                lineHeight = mainSize,
                fontWeight = if (key.style == KeyStyle.DIGIT) FontWeight.Normal else FontWeight.Medium,
                fontFeatureSettings = "tnum",
                platformStyle = noFontPad,
            ),
        )
        key.alt?.let {
            val altSize = if (compact) 8.5.sp else 10.sp
            Text(
                it.label,
                color = c.cyan.copy(alpha = 0.85f),
                maxLines = 1,
                softWrap = false,
                style = TextStyle(
                    fontSize = altSize,
                    lineHeight = altSize,
                    platformStyle = noFontPad,
                ),
                modifier = Modifier.align(Alignment.TopEnd).padding(
                    top = if (compact) 3.dp else 5.dp,
                    end = if (compact) 5.dp else 8.dp,
                ),
            )
        }
    }
}

/** Segmented tab bar for the function area. */
@Composable
fun TabBar(tabs: List<Tab>, selected: Tab, onSelect: (Tab) -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) {
    Row(
        modifier.fillMaxWidth().height(if (compact) 34.dp else 44.dp).clip(RoundedCornerShape(50))
            .background(Palette.func).padding(if (compact) 3.dp else 4.dp)
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (t in tabs) {
            val on = t == selected
            Box(
                Modifier.fillMaxHeight().defaultMinSize(minWidth = if (compact) 48.dp else 64.dp).clip(RoundedCornerShape(50))
                    .background(if (on) Palette.raised else Color.Transparent)
                    .then(if (on) Modifier.border(1.dp, Palette.outline, RoundedCornerShape(50)) else Modifier)
                    .combinedClickable(role = Role.Tab, onClick = { onSelect(t) })
                    .padding(horizontal = if (compact) 10.dp else 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    t.label,
                    style = if (compact) Type.small else Type.label,
                    color = if (on) Palette.text else Palette.dim,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Function area (tabs) above the always-on main pad. Automatically switches to compact spacing and
 * non-overlapping alt labels on phone viewports.
 */
@Composable
fun Keyboard(
    tabs: List<Tab>,
    tab: Tab,
    onTab: (Tab) -> Unit,
    radix: Radix?,
    complexOn: Boolean,
    polar: Boolean,
    onAction: (Action) -> Unit,
    system: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enter: String = "=",
) {
    val current = if (tab in tabs) tab else tabs.first()
    val fRows = remember(current, radix, complexOn, polar, system) { tabKeys(current, radix, complexOn, polar, system) }
    val mRows = remember(enter) { mainKeys(enter) }
    val validDigits = radix?.let { r -> "0123456789ABCDEF".take(r.radix) }
    BoxWithConstraints(modifier) {
        val compact = maxWidth < 460.dp || maxHeight < 440.dp
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 12.dp)) {
            if (tabs.size > 1) TabBar(tabs, current, onTab, compact = compact)
            KeyGrid(fRows, onAction, Modifier.fillMaxWidth().weight(fRows.size.toFloat()), gap = if (compact) 4.dp else 6.dp, compact = compact)
            KeyGrid(mRows, onAction, Modifier.fillMaxWidth().weight(5f * 1.3f), gap = if (compact) 5.dp else 8.dp, compact = compact) { key ->
                val code = (key.action as? Ins)?.code
                validDigits != null && code != null && code.length == 1 && code[0].isDigit() && code !in validDigits ||
                    (validDigits != null && (code == "." || code == "ᴇ"))
            }
        }
    }
}
