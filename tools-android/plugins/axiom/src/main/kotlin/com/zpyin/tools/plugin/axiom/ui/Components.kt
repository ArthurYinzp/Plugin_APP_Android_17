package com.zpyin.tools.plugin.axiom.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zpyin.tools.plugin.axiom.Field
import com.zpyin.tools.plugin.axiom.edit.Format
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.engine.Real

val CardShape = RoundedCornerShape(20.dp)
val ControlShape = RoundedCornerShape(12.dp)

/** A panel: tonal fill with a hairline outline (in dark mode the outline is what separates it). */
@Composable
fun Card(modifier: Modifier = Modifier, padding: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.clip(CardShape).background(Palette.panel).border(1.dp, Palette.outline, CardShape).padding(padding),
        content = content,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text.uppercase(), style = Type.section, color = Palette.dim, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** Press feedback for custom controls: defers animation reads to the draw phase (zero recompositions per frame). */
@Composable
fun Modifier.pressable(pressed: Boolean, amount: Float = 0.96f): Modifier {
    val sState = animateFloatAsState(if (pressed) amount else 1f, tween(if (pressed) 60 else 140), label = "press")
    return graphicsLayer {
        val s = sState.value
        scaleX = s
        scaleY = s
    }
}

@Composable
fun Modifier.pressable(source: MutableInteractionSource, amount: Float = 0.96f): Modifier {
    val pressed by source.collectIsPressedAsState()
    return pressable(pressed, amount)
}

/** A selectable pill. */
@Composable
fun Chip(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.pressable(source).defaultMinSize(minHeight = 40.dp).clip(RoundedCornerShape(50))
            .background(if (selected) Palette.accentSoft else Palette.func)
            .clickable(source, null, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Type.label, color = if (selected) Palette.accentLight else Palette.dim, maxLines = 1)
    }
}

/** A row of chips that scrolls when it does not fit. */
@Composable
fun ChipRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically, content = content)
}

/** A segmented control: one track, the selected segment raised. */
@Composable
fun <T> Segmented(options: List<T>, selected: T, label: (T) -> String, modifier: Modifier = Modifier, onSelect: (T) -> Unit) {
    Row(
        modifier.height(44.dp).clip(RoundedCornerShape(50)).background(Palette.func).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (o in options) {
            val on = o == selected
            Box(
                Modifier.weight(1f, fill = true).fillMaxHeight().defaultMinSize(minWidth = 56.dp).clip(RoundedCornerShape(50))
                    .background(if (on) Palette.raised else Color.Transparent)
                    .then(if (on) Modifier.border(1.dp, Palette.outline, RoundedCornerShape(50)) else Modifier)
                    .clickable(role = Role.Tab) { onSelect(o) }.padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label(o), style = Type.label, color = if (on) Palette.text else Palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** A round icon button (48 dp default; pass a smaller [size] for compact phone toolbars). */
@Composable
fun RoundIcon(icon: ImageVector, description: String, modifier: Modifier = Modifier, tint: Color = Palette.dim,
              background: Color = Color.Transparent, size: Dp = 48.dp, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        modifier.pressable(source, 0.9f).size(size).clip(RoundedCornerShape(50)).background(background)
            .clickable(source, null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, tint = tint, modifier = Modifier.size(if (size < 44.dp) 20.dp else 22.dp)) }
}

/** A text button; [primary] fills it with the accent. */
@Composable
fun PillButton(label: String, modifier: Modifier = Modifier, primary: Boolean = false, icon: ImageVector? = null,
               enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Row(
        modifier.pressable(source).height(44.dp).clip(RoundedCornerShape(50))
            .background(if (primary) Palette.accent else Palette.func)
            .clickable(source, null, enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        val fg = when {
            !enabled -> Palette.faint
            primary -> Palette.onAccent
            else -> Palette.text
        }
        icon?.let { Icon(it, null, tint = fg, modifier = Modifier.size(18.dp)) }
        Text(label, style = Type.label, color = fg, maxLines = 1)
    }
}

/** "−  3  +" */
@Composable
fun Stepper(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.height(44.dp).clip(RoundedCornerShape(50)).background(Palette.func), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = Type.label, color = Palette.dim, modifier = Modifier.padding(start = 16.dp, end = 4.dp))
        RoundIcon(AxIcons.minus, "Decrease $label", Modifier.size(44.dp), tint = if (value > range.first) Palette.text else Palette.faint) {
            if (value > range.first) onChange(value - 1)
        }
        Text("$value", style = Type.valueLarge.copy(fontSize = 17.sp), color = Palette.text, textAlign = TextAlign.Center,
            modifier = Modifier.width(24.dp))
        RoundIcon(AxIcons.plus, "Increase $label", Modifier.size(44.dp), tint = if (value < range.last) Palette.text else Palette.faint) {
            if (value < range.last) onChange(value + 1)
        }
    }
}

/**
 * A natural-display input box. The active field shows the cursor and an accent outline; tapping it
 * makes it the keypad's target (and places the cursor where tapped).
 */
@Composable
fun FieldBox(
    field: Field,
    active: Boolean,
    onActivate: () -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    fontSize: TextUnit = 20.sp,
    error: Boolean = false,
    placeholder: String? = null,
    minHeight: Dp = 48.dp,
    alignEnd: Boolean = false,
) {
    val border = when {
        error -> Palette.danger
        active -> Palette.accent
        else -> Palette.outline
    }
    Row(
        modifier.heightIn(min = minHeight).clip(ControlShape).background(if (active) Palette.raised else Palette.digit)
            .border(BorderStroke(if (active) 1.5.dp else 1.dp, border), ControlShape)
            .clickable(role = Role.Button, onClickLabel = label) {
                if (!active) onActivate()
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (label != null) Text(label, style = Type.label, color = if (active) Palette.accentLight else Palette.dim,
            modifier = Modifier.padding(end = 10.dp), maxLines = 1)
        Box(Modifier.weight(1f).horizontalScroll(rememberScrollState(), reverseScrolling = alignEnd),
            contentAlignment = if (alignEnd) Alignment.CenterEnd else Alignment.CenterStart) {
            if (field.isEmpty && !active && placeholder != null) {
                Text(placeholder, style = Type.body, color = Palette.faint, maxLines = 1)
            } else {
                MathView(
                    field.editor.root, field.version, fontSize, Palette.text,
                    cursor = if (active) field.editor.cursor else null, cursorColor = Palette.accent,
                    onTap = { c -> field.tap(c); if (!active) onActivate() },
                )
            }
        }
    }
}

/** A labelled value, e.g. "x̄  3.25". */
@Composable
fun StatTile(label: String, value: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    Column(modifier.clip(ControlShape).background(Palette.func).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, style = Type.small, color = Palette.dim, maxLines = 1)
        Text(value, style = Type.value.copy(fontWeight = FontWeight.Medium), color = if (accent) Palette.accentLight else Palette.text,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** A decimal in the current display format, as one line of text. */
fun numText(d: Double, o: FormatOptions): String = when {
    d.isNaN() -> "—"
    d == Double.POSITIVE_INFINITY -> "∞"
    d == Double.NEGATIVE_INFINITY -> "−∞"
    else -> try { Format.text(Format.row(Real(d), o, true)) } catch (_: RuntimeException) { d.toString() }
}

/** A short hint line. */
@Composable
fun Hint(text: String, modifier: Modifier = Modifier, style: TextStyle = Type.small) {
    Text(text, style = style, color = Palette.dim, modifier = modifier)
}

/** A small error line. */
@Composable
fun ErrorText(text: String, modifier: Modifier = Modifier) {
    Text(text, style = Type.label, color = Palette.danger, modifier = modifier)
}
