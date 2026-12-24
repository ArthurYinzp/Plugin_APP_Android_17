package com.zpyin.tools.plugin.knowledge_map

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.em

private val SYMBOLS = mapOf(
    "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "varepsilon" to "ε", "zeta" to "ζ",
    "eta" to "η", "theta" to "θ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π", "rho" to "ρ",
    "sigma" to "σ", "tau" to "τ", "phi" to "φ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
    "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Sigma" to "Σ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
    "times" to "×", "cdot" to "·", "pm" to "±", "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥", "ne" to "≠", "neq" to "≠",
    "approx" to "≈", "to" to "→", "rightarrow" to "→", "Rightarrow" to "⇒", "infty" to "∞", "partial" to "∂", "sum" to "Σ",
    "int" to "∫", "sqrt" to "√", "in" to "∈", "circ" to "°", "angle" to "∠", "left" to "", "right" to "", "mathrm" to "", "mathbf" to "",
    "text" to "", "quad" to " ", "qquad" to " ",
)

private class Tex(private val s: String, private val out: AnnotatedString.Builder) {
    private var i = 0

    fun all() { while (i < s.length) one() }

    /** One character, command or {group}. */
    private fun one() {
        when (val c = s[i++]) {
            '{' -> { while (i < s.length && s[i] != '}') one(); i++ }
            '}' -> Unit
            '^' -> shifted(BaselineShift.Superscript)
            '_' -> shifted(BaselineShift.Subscript)
            '-' -> out.append('−')
            '\\' -> {
                val start = i
                while (i < s.length && s[i].isLetter()) i++
                if (i == start) { if (i < s.length && s[i++] in "{}%&#$") out.append(s[i - 1]) else out.append(' ') }
                else { val name = s.substring(start, i); out.append(SYMBOLS[name] ?: name); while (i < s.length && s[i] == ' ') i++ }
            }
            else -> out.append(c)
        }
    }

    private fun shifted(shift: BaselineShift) {
        if (i < s.length) out.withStyle(SpanStyle(baselineShift = shift, fontSize = 0.72.em)) { one() }
    }
}

/** Titles carry short formulas as `$…$`; this sets them as ordinary styled text. */
internal fun title(s: String): AnnotatedString = buildAnnotatedString {
    s.split('$').forEachIndexed { index, part -> if (index % 2 == 0) append(part) else Tex(part, this).all() }
}
