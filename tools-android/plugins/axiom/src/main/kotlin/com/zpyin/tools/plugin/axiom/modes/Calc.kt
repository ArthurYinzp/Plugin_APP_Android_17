package com.zpyin.tools.plugin.axiom.modes

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zpyin.tools.plugin.axiom.Action
import com.zpyin.tools.plugin.axiom.CalcState
import com.zpyin.tools.plugin.axiom.HistoryItem
import com.zpyin.tools.plugin.axiom.LocalStrings
import com.zpyin.tools.plugin.axiom.ResultView
import com.zpyin.tools.plugin.axiom.edit.DisplayMode
import com.zpyin.tools.plugin.axiom.edit.Editor
import com.zpyin.tools.plugin.axiom.ui.AxIcons
import com.zpyin.tools.plugin.axiom.ui.Card
import com.zpyin.tools.plugin.axiom.ui.CardShape
import com.zpyin.tools.plugin.axiom.ui.MathView
import com.zpyin.tools.plugin.axiom.ui.Palette
import com.zpyin.tools.plugin.axiom.ui.PillButton
import com.zpyin.tools.plugin.axiom.ui.SectionLabel
import com.zpyin.tools.plugin.axiom.ui.Type

/** Status tags shown above the input (angle or radix, display mode, ℂ, view badge, STO). */
fun statusTags(state: CalcState): List<String> {
    val s = state.settings
    val mode = when (val m = s.mode) {
        is DisplayMode.Norm -> "NORM ${m.n}"
        is DisplayMode.Fix -> "FIX ${m.n}"
        is DisplayMode.Sci -> "SCI ${m.n}"
    }
    val viewTag = when (state.resultView) {
        ResultView.DECIMAL -> "≈"
        ResultView.MIXED -> "a b/c"
        ResultView.FACTORS -> "FACT"
        ResultView.DMS -> "°′″"
        ResultView.EXACT -> null
    }
    return listOfNotNull(state.radix?.label ?: s.angle.label, mode, if (s.complex) "ℂ" else null, viewTag,
        if (state.storing) "STO" else null)
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Axiom", text))
}

@Composable
fun CalcDisplay(state: CalcState, modifier: Modifier = Modifier, compact: Boolean = false) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val settings = state.settings
    val modeLabel = when (val m = settings.mode) {
        is DisplayMode.Norm -> "NORM ${m.n}"
        is DisplayMode.Fix -> "FIX ${m.n}"
        is DisplayMode.Sci -> "SCI ${m.n}"
    }

    Column(
        modifier.clip(CardShape).background(Palette.panel).border(1.dp, Palette.outline, CardShape)
            .padding(horizontal = if (compact) 14.dp else 20.dp, vertical = if (compact) 10.dp else 14.dp),
        verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
    ) {
        // Top status bar: tap DEG/RAD/GRA or ℝ/ℂ to toggle immediately; Undo/Redo on the right.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val angleOrRadix = state.radix?.label ?: settings.angle.label
                StatusBadge(
                    text = angleOrRadix,
                    active = state.radix != null,
                    onClick = if (state.radix == null) state::cycleAngle else null,
                )
                StatusBadge(text = modeLabel)
                StatusBadge(
                    text = if (settings.complex) "ℂ" else "ℝ",
                    active = settings.complex,
                    onClick = { state.act(Action.ToggleComplex) },
                )
                if (state.storing) {
                    StatusBadge(text = "STO", highlight = true)
                }
            }
            SmallIconAction(AxIcons.undo, s.undo, enabled = state.canUndo, onClick = state::undo)
            SmallIconAction(AxIcons.redo, s.redo, enabled = state.canRedo, onClick = state::redo)
        }

        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                MathView(state.editor.root, state.version, if (compact) 22.sp else 28.sp, Palette.text,
                    cursor = state.editor.cursor, cursorColor = Palette.accent, onTap = state::tap)
            }

            AnimatedContent(
                targetState = Triple(state.lines, state.error, Triple(state.resultView, state.busy, state.preview)),
                transitionSpec = { (fadeIn() + slideInVertically { it / 5 }) togetherWith fadeOut() },
                contentAlignment = Alignment.BottomEnd,
                label = "result",
            ) { (lines, err, flags) ->
                val (viewMode, busy, previewRow) = flags
                Column(Modifier.fillMaxWidth().heightIn(min = if (compact) 36.dp else 48.dp), horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom)) {
                    when {
                        busy -> Text("…", style = Type.valueLarge.copy(fontSize = 30.sp), color = Palette.dim)
                        err != null -> Text(err, style = Type.valueLarge.copy(fontSize = 24.sp), color = Palette.danger)
                        lines.isNotEmpty() -> {
                            val many = lines.size > 1
                            lines.forEachIndexed { idx, line ->
                                val row = state.displayRow(idx, line)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.horizontalScroll(rememberScrollState())
                                        .clickable(role = Role.Button) { state.act(Action.ToggleSD) },
                                ) {
                                    line.label?.let { Text(it, style = Type.label.copy(fontSize = if (many) 15.sp else 18.sp), color = Palette.dim,
                                        modifier = Modifier.padding(end = 10.dp)) }
                                    MathView(row, viewMode.ordinal, if (many) 24.sp else if (compact) 28.sp else 36.sp, Palette.text)
                                }
                            }
                        }
                        previewRow != null -> {
                            // Subtle Desmos/HiPER-style live preview while typing; tap to commit (=).
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                                    .clickable(role = Role.Button) { state.act(Action.Equals) },
                            ) {
                                Text("= ", style = Type.valueLarge.copy(fontSize = if (compact) 20.sp else 24.sp), color = Palette.faint)
                                MathView(previewRow, state.version, if (compact) 20.sp else 24.sp, Palette.dim)
                            }
                        }
                    }
                }
            }
        }

        // Result quick-action bar (S⇔D, Mixed Fraction, Prime Factorisation, DMS, Copy) + transient note.
        if ((state.lines.isNotEmpty() && state.error == null && !state.busy) || state.note != null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (state.lines.isNotEmpty() && state.error == null && !state.busy) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (state.radix == null) {
                            ResultChip("S⇔D", state.resultView == ResultView.DECIMAL) { state.act(Action.ToggleSD) }
                            if (state.canMixed) ResultChip("a b/c", state.resultView == ResultView.MIXED, state::toggleMixed)
                            if (state.canFactor) ResultChip("FACT", state.resultView == ResultView.FACTORS, state::toggleFactors)
                            if (state.canDms) ResultChip("°′″", state.resultView == ResultView.DMS, state::toggleDms)
                        }
                        ResultChip(s.copy, false) {
                            state.currentResultText()?.let { txt ->
                                copyToClipboard(context, txt)
                                state.showNote(s.copied)
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                state.note?.let { Text(it, style = Type.small, color = Palette.cyan) }
            }
        }
    }
}

@Composable
private fun StatusBadge(text: String, active: Boolean = false, highlight: Boolean = false, onClick: (() -> Unit)? = null) {
    val bg = when {
        highlight -> Palette.accentSoft
        active -> Palette.accentSoft
        else -> Palette.func
    }
    val fg = when {
        highlight -> Palette.cyan
        active -> Palette.accentLight
        else -> Palette.dim
    }
    Text(
        text,
        style = Type.small,
        color = fg,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
private fun ResultChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = Type.small,
        color = if (selected) Palette.accentLight else Palette.dim,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Palette.accentSoft else Palette.func)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
private fun SmallIconAction(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(32.dp).clip(RoundedCornerShape(8.dp))
            .alpha(if (enabled) 1f else 0.3f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = Palette.dim, modifier = Modifier.size(18.dp))
    }
}

@Composable
fun HistoryPanel(state: CalcState, onRecall: (HistoryItem) -> Unit, modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    val context = LocalContext.current
    Card(modifier, padding = 0.dp) {
        SectionLabel(s.history, Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 4.dp)) {
            if (state.history.isNotEmpty()) PillButton(s.clear, onClick = state::clearHistory)
        }
        if (state.history.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) {
                Text(s.historyEmpty, style = Type.body, color = Palette.faint, textAlign = TextAlign.Center)
            }
            return@Card
        }
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(state.history, key = { _, item -> item.id }) { i, item ->
                val row = remember(item) { Editor.decode(item.input) }
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 20.dp), thickness = 1.dp, color = Palette.outline)
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button) { onRecall(item) }
                        .padding(start = 20.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (item.kind.isNotEmpty()) {
                                Text(item.radix?.label ?: if (item.kind == "V") s.modeShort(Mode.VECTOR) else s.modeShort(Mode.MATRIX), style = Type.small, color = Palette.accentLight,
                                    modifier = Modifier.clip(RoundedCornerShape(50)).background(Palette.accentSoft).padding(horizontal = 8.dp, vertical = 2.dp))
                            }
                            Box(Modifier.horizontalScroll(rememberScrollState())) { MathView(row, 0, 15.sp, Palette.dim) }
                        }
                        Text(item.result, style = Type.value.copy(fontSize = 18.sp), color = Palette.text, modifier = Modifier.fillMaxWidth(),
                            textAlign = TextAlign.End, maxLines = 2)
                    }
                    SmallIconAction(AxIcons.copy, s.copy, enabled = item.result.isNotEmpty()) {
                        copyToClipboard(context, item.result)
                        state.showNote(s.copied)
                    }
                }
            }
        }
    }
}
