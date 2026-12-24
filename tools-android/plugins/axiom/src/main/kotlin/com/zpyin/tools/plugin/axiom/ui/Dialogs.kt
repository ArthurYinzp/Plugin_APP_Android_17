package com.zpyin.tools.plugin.axiom.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zpyin.tools.plugin.axiom.CalcState
import com.zpyin.tools.plugin.axiom.LocalStrings
import com.zpyin.tools.plugin.axiom.Settings
import com.zpyin.tools.plugin.axiom.edit.DisplayMode
import com.zpyin.tools.plugin.axiom.edit.Format
import com.zpyin.tools.plugin.axiom.engine.Angle

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title.uppercase(), style = Type.section, color = Palette.dim)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable
fun SettingsDialog(s: Settings, onChange: (Settings) -> Unit, onDismiss: () -> Unit) {
    val t = LocalStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.raised,
        title = { Text(t.settings, style = Type.title, color = Palette.text) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t.done, style = Type.label, color = Palette.accentLight) } },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                Section(t.angle) { Angle.entries.forEach { a -> Chip(a.label, s.angle == a) { onChange(s.copy(angle = a)) } } }
                Section(t.display) {
                    Chip("Norm 1", s.mode == DisplayMode.Norm(1)) { onChange(s.copy(mode = DisplayMode.Norm(1))) }
                    Chip("Norm 2", s.mode == DisplayMode.Norm(2)) { onChange(s.copy(mode = DisplayMode.Norm(2))) }
                    Chip("Fix", s.mode is DisplayMode.Fix) { onChange(s.copy(mode = DisplayMode.Fix(3))) }
                    Chip("Sci", s.mode is DisplayMode.Sci) { onChange(s.copy(mode = DisplayMode.Sci(5))) }
                }
                val m = s.mode
                if (m is DisplayMode.Fix || m is DisplayMode.Sci) {
                    val n = if (m is DisplayMode.Fix) m.n else (m as DisplayMode.Sci).n
                    val range = if (m is DisplayMode.Fix) 0..9 else 1..10
                    Stepper(if (m is DisplayMode.Fix) t.decimals else t.digits, n, range, { onChange(s.copy(mode = rebuild(m, it))) })
                }
                Section(t.complexResults) {
                    Chip(t.off, !s.complex) { onChange(s.copy(complex = false)) }
                    Chip(t.on, s.complex) { onChange(s.copy(complex = true)) }
                }
                Section(t.complexForm) {
                    Chip("a+bi", !s.polar) { onChange(s.copy(polar = false)) }
                    Chip("r∠θ", s.polar) { onChange(s.copy(polar = true)) }
                }
            }
        },
    )
}

private fun rebuild(m: DisplayMode, n: Int): DisplayMode = if (m is DisplayMode.Fix) DisplayMode.Fix(n) else DisplayMode.Sci(n)

/** Coefficients of an n×n linear system; entries accept expressions such as 1/3 or √2. */
@Composable
fun SystemDialog(n: Int, cells: SnapshotStateList<String>, onSolve: (List<List<String>>) -> Unit, onDismiss: () -> Unit) {
    val t = LocalStrings.current
    val names = "xyzt"
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.raised,
        title = { Text(t.systemTitle.format(n), style = Type.title, color = Palette.text) },
        confirmButton = {
            TextButton(onClick = { onSolve(List(n) { r -> List(n + 1) { c -> cells[r * (n + 1) + c] } }); onDismiss() }) {
                Text(t.solve, style = Type.label, color = Palette.accentLight)
            }
        },
        dismissButton = {
            if (cells.any { it.isNotEmpty() }) TextButton(onClick = { for (i in cells.indices) cells[i] = "" }) {
                Text(t.clear, style = Type.label, color = Palette.danger)
            }
            TextButton(onClick = onDismiss) { Text(t.cancel, style = Type.label, color = Palette.dim) }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.horizontalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (r in 0 until n) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (c in 0..n) {
                            if (c == n) Text("=", color = Palette.dim)
                            OutlinedTextField(
                                cells[r * (n + 1) + c],
                                { cells[r * (n + 1) + c] = it },
                                modifier = Modifier.width(if (n == 4) 60.dp else 72.dp),
                                singleLine = true,
                                shape = ControlShape,
                                textStyle = TextStyle(color = Palette.text, fontSize = 15.sp, fontFeatureSettings = "tnum"),
                                placeholder = { Text(if (c < n) names[c].toString() else "c", color = Palette.faint) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = Palette.accent,
                                    unfocusedBorderColor = Palette.outline,
                                    cursorColor = Palette.accent,
                                ),
                            )
                        }
                    }
                }
                Text(t.systemHint, style = Type.small, color = Palette.dim)
            }
        },
    )
}

private val INSPECT_VARS = listOf("A", "B", "C", "D", "E", "F", "x", "y", "M", "Ans", "PreAns")

/** Shows the stored value of every calculator variable; tap a row to insert it, or clear individual entries. */
@Composable
fun VariablesDialog(state: CalcState, onInsert: (String) -> Unit, onDismiss: () -> Unit) {
    val t = LocalStrings.current
    val ver = state.varsVersion
    val opts = state.options
    val entries = remember(ver, opts) {
        INSPECT_VARS.map { name ->
            val v = state.env.vars[name]
            val text = v?.let { runCatching { Format.text(Format.row(it, opts, false)) }.getOrNull() } ?: "0"
            Triple(name, v != null, text)
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Palette.raised,
        title = { Text(t.variables, style = Type.title, color = Palette.text) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(t.done, style = Type.label, color = Palette.accentLight) } },
        dismissButton = {
            if (entries.any { it.second }) {
                TextButton(onClick = { state.act(com.zpyin.tools.plugin.axiom.Action.ClearVars) }) {
                    Text(t.clearAll, style = Type.label, color = Palette.danger)
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(t.variablesHint, style = Type.small, color = Palette.dim)
                for ((name, stored, valueText) in entries) {
                    Row(
                        Modifier.fillMaxWidth().clip(ControlShape)
                            .background(if (stored) Palette.func else Palette.panel)
                            .clickable(role = Role.Button) { onInsert(name); onDismiss() }
                            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(name, style = Type.label, color = if (stored) Palette.accentLight else Palette.dim, modifier = Modifier.width(56.dp))
                        Text(valueText, style = Type.mono, color = if (stored) Palette.text else Palette.faint,
                            modifier = Modifier.weight(1f), textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (stored) {
                            RoundIcon(AxIcons.clear, "${t.clear} $name", Modifier.size(36.dp), tint = Palette.dim) {
                                state.clearVar(name)
                            }
                        }
                    }
                }
            }
        },
    )
}
