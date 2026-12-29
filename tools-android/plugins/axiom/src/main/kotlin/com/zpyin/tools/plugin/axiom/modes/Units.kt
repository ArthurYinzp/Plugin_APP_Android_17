package com.zpyin.tools.plugin.axiom.modes

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zpyin.tools.plugin.axiom.Field
import com.zpyin.tools.plugin.axiom.InputTarget
import com.zpyin.tools.plugin.axiom.LocalStrings
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.engine.Constant
import com.zpyin.tools.plugin.axiom.engine.Constants
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.Evaluator
import com.zpyin.tools.plugin.axiom.engine.Parser
import com.zpyin.tools.plugin.axiom.engine.Units
import com.zpyin.tools.plugin.axiom.ui.AxIcons
import com.zpyin.tools.plugin.axiom.ui.Card
import com.zpyin.tools.plugin.axiom.ui.Chip
import com.zpyin.tools.plugin.axiom.ui.ChipRow
import com.zpyin.tools.plugin.axiom.ui.ErrorText
import com.zpyin.tools.plugin.axiom.ui.FieldBox
import com.zpyin.tools.plugin.axiom.ui.Hint
import com.zpyin.tools.plugin.axiom.ui.Palette
import com.zpyin.tools.plugin.axiom.ui.RoundIcon
import com.zpyin.tools.plugin.axiom.ui.Segmented
import com.zpyin.tools.plugin.axiom.ui.Type
import com.zpyin.tools.plugin.axiom.ui.numText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Units mode: a converter and the CODATA constants. */
class UnitsState(private val scope: CoroutineScope, private val env: () -> Env) {
    var constants by mutableStateOf(false)
    var category by mutableIntStateOf(0)
        private set
    var from by mutableIntStateOf(0)
    var group by mutableStateOf<String?>(null)
    val value = Field()
    var si by mutableStateOf<Double?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    init {
        value.setPlain("1")
        value.onEdit = { compute() }
        value.onEnter = { compute() }
        compute()
    }

    fun target(): InputTarget = value

    fun selectCategory(i: Int) {
        category = i
        from = 0
        compute()
    }

    fun selectFrom(i: Int) {
        from = i
        compute()
    }

    fun compute() {
        val baseEnv = env().snapshot()
        val text = if (value.isEmpty) null else value.text()
        val unit = Units.categories[category].units[from]
        job?.cancel()
        job = scope.launch {
            val r = withContext(Dispatchers.Default) {
                val e = baseEnv.snapshot(cancelled = { !isActive })
                try {
                    Result.success(text?.let { unit.toSi(Evaluator(e).evalDouble(Parser(it).parse(), 0.0)) })
                } catch (c: CancellationException) {
                    throw c
                } catch (ex: RuntimeException) {
                    Result.failure(ex)
                }
            }
            r.onSuccess { si = it; error = null }.onFailure { si = null; error = it.message ?: "Math ERROR" }
        }
    }
}

/** A number as text the editor can take ("1.5E-7"). */
fun plain(v: Double): String = if (v == Math.rint(v) && kotlin.math.abs(v) < 1e15) v.toLong().toString() else v.toString()

@Composable
fun UnitsScreen(state: UnitsState, options: FormatOptions, onInsert: (String) -> Unit, modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Segmented(listOf(false, true), state.constants, { if (it) s.constants else s.convert }, Modifier.fillMaxWidth()) { state.constants = it }
        if (!state.constants) Converter(state, options, onInsert) else ConstantList(state, options, onInsert)
    }
}

@Composable
private fun ColumnScope.Converter(state: UnitsState, options: FormatOptions, onInsert: (String) -> Unit) {
    val s = LocalStrings.current
    val cat = Units.categories[state.category]
    Card {
        ChipRow { Units.categories.forEachIndexed { i, c -> Chip(c.name, i == state.category) { state.selectCategory(i) } } }
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FieldBox(state.value, true, {}, Modifier.weight(1f), fontSize = 24.sp, minHeight = 56.dp, alignEnd = true)
            Text(cat.units[state.from].symbol, style = Type.title, color = Palette.accentLight, modifier = Modifier.width(72.dp))
        }
        state.error?.let { ErrorText(it, Modifier.padding(top = 8.dp)) }
        Hint(s.unitsHint, Modifier.padding(top = 8.dp))
    }
    Card(Modifier.weight(1f, fill = false), padding = 0.dp) {
        LazyColumn {
            items(cat.units.size, key = { cat.units[it].symbol }) { i ->
                val u = cat.units[i]
                val v = state.si?.let { Units.show(it, u) }
                val on = i == state.from
                Row(
                    Modifier.fillMaxWidth().background(if (on) Palette.accentSoft else Color.Transparent)
                        .clickable(role = Role.RadioButton) { state.selectFrom(i) }.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(u.symbol, style = Type.label.copy(fontSize = 15.sp), color = if (on) Palette.accentLight else Palette.text)
                        Text(u.name, style = Type.small, color = Palette.dim)
                    }
                    Text(v?.let { numText(it, options) } ?: "—", style = Type.value.copy(fontSize = 18.sp), color = Palette.text,
                        textAlign = TextAlign.End, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1.4f))
                    RoundIcon(AxIcons.insert, s.insertIntoCalc, tint = Palette.dim) { v?.takeIf { it.isFinite() }?.let { onInsert(plain(it)) } }
                }
            }
        }
    }
}

@Composable
private fun ColumnScope.ConstantList(state: UnitsState, options: FormatOptions, onInsert: (String) -> Unit) {
    val s = LocalStrings.current
    ChipRow {
        Chip(s.all, state.group == null) { state.group = null }
        Constants.groups.forEach { g -> Chip(g, state.group == g) { state.group = g } }
    }
    val list: List<Constant> = Constants.all.filter { state.group == null || it.group == state.group }
    Card(Modifier.weight(1f, fill = false), padding = 0.dp) {
        LazyColumn {
            items(list, key = { it.name }) { c ->
                Row(
                    Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = s.insertIntoCalc) { onInsert(plain(c.value)) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text(c.symbol, style = Type.title.copy(fontSize = 17.sp), color = Palette.accentLight, textAlign = TextAlign.Center,
                        maxLines = 1, modifier = Modifier.width(76.dp).clip(RoundedCornerShape(10.dp)).background(Palette.accentSoft)
                            .padding(vertical = 8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name.replaceFirstChar { it.uppercase() }, style = Type.label, color = Palette.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(numText(c.value, options.copy(mode = com.zpyin.tools.plugin.axiom.edit.DisplayMode.Norm(1))) + (if (c.unit.isEmpty()) "" else "  ${c.unit}"),
                                style = Type.mono, color = Palette.dim, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                            if (c.exact) Text(s.exact, style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = Palette.cyan)
                        }
                    }
                }
            }
        }
    }
}
