package com.zpyin.tools.plugin.axiom.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Axiom's colours. Dark is OLED black with tonal keys; light is the Tools cool grey with white keys.
 * The indigo accent matches the host theme.
 */
@Immutable
class AxiomColors(
    val dark: Boolean,
    val bg: Color,
    /** Cards and panels. */
    val panel: Color,
    /** Dialogs, menus, the selected segment track. */
    val raised: Color,
    val outline: Color,
    val digit: Color,
    val func: Color,
    val op: Color,
    /** Operator key text, selected tab text. */
    val accentLight: Color,
    val accent: Color,
    val onAccent: Color,
    /** Tinted fill for selected chips and segments. */
    val accentSoft: Color,
    val text: Color,
    val dim: Color,
    val faint: Color,
    val danger: Color,
    val cyan: Color,
    val amber: Color,
    val grid: Color,
)

val DarkColors = AxiomColors(
    dark = true,
    bg = Color.Black,
    panel = Color(0xFF0B0B0F),
    raised = Color(0xFF16161C),
    outline = Color(0xFF1F1F27),
    digit = Color(0xFF1A1A21),
    func = Color(0xFF111117),
    op = Color(0xFF1D1B42),
    accentLight = Color(0xFFB4B7FF),
    accent = Color(0xFF5B54F0),
    onAccent = Color.White,
    accentSoft = Color(0xFF221F4D),
    text = Color(0xFFF2F2F7),
    dim = Color(0xFF8E8E9A),
    faint = Color(0xFF4A4A55),
    danger = Color(0xFFFF8F8F),
    cyan = Color(0xFF67D4EA),
    amber = Color(0xFFFCD34D),
    grid = Color(0xFF1C1C24),
)

val LightColors = AxiomColors(
    dark = false,
    bg = Color(0xFFF3F4F7),
    panel = Color.White,
    raised = Color.White,
    outline = Color(0xFFE2E5EB),
    digit = Color.White,
    func = Color(0xFFE8EAF0),
    op = Color(0xFFE4E4FC),
    accentLight = Color(0xFF4338CA),
    accent = Color(0xFF4F46E5),
    onAccent = Color.White,
    accentSoft = Color(0xFFE3E3FB),
    text = Color(0xFF0B0D12),
    dim = Color(0xFF5B616E),
    faint = Color(0xFFB4B9C4),
    danger = Color(0xFFD92D2D),
    cyan = Color(0xFF0E7490),
    amber = Color(0xFFB45309),
    grid = Color(0xFFE9EBF0),
)

val LocalAxiomColors = staticCompositionLocalOf { DarkColors }

/** Follows the system light / dark mode, like the host. */
@Composable
fun AxiomTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAxiomColors provides if (dark) DarkColors else LightColors, content = content)
}

/** Shorthand for the current colours. */
object Palette {
    val c: AxiomColors @Composable @ReadOnlyComposable get() = LocalAxiomColors.current
    val bg @Composable @ReadOnlyComposable get() = c.bg
    val panel @Composable @ReadOnlyComposable get() = c.panel
    val raised @Composable @ReadOnlyComposable get() = c.raised
    val outline @Composable @ReadOnlyComposable get() = c.outline
    val digit @Composable @ReadOnlyComposable get() = c.digit
    val func @Composable @ReadOnlyComposable get() = c.func
    val op @Composable @ReadOnlyComposable get() = c.op
    val accent @Composable @ReadOnlyComposable get() = c.accent
    val onAccent @Composable @ReadOnlyComposable get() = c.onAccent
    val accentLight @Composable @ReadOnlyComposable get() = c.accentLight
    val accentSoft @Composable @ReadOnlyComposable get() = c.accentSoft
    val cyan @Composable @ReadOnlyComposable get() = c.cyan
    val amber @Composable @ReadOnlyComposable get() = c.amber
    val text @Composable @ReadOnlyComposable get() = c.text
    val dim @Composable @ReadOnlyComposable get() = c.dim
    val faint @Composable @ReadOnlyComposable get() = c.faint
    val danger @Composable @ReadOnlyComposable get() = c.danger
    val grid @Composable @ReadOnlyComposable get() = c.grid
}

/** Type scale: tabular figures everywhere numbers line up. */
object Type {
    private const val TNUM = "tnum"
    val title = TextStyle(fontSize = 20.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp)
    val section = TextStyle(fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
    val label = TextStyle(fontSize = 13.sp, fontWeight = FontWeight.Medium)
    val body = TextStyle(fontSize = 14.sp)
    val small = TextStyle(fontSize = 12.sp)
    val value = TextStyle(fontSize = 16.sp, fontFeatureSettings = TNUM)
    val valueLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = TNUM)
    val mono = TextStyle(fontSize = 14.sp, fontFeatureSettings = TNUM)
}
