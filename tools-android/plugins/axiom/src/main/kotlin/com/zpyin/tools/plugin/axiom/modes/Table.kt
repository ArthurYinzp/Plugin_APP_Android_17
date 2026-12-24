package com.zpyin.tools.plugin.axiom.modes

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zpyin.tools.plugin.axiom.Field
import com.zpyin.tools.plugin.axiom.FileStore
import com.zpyin.tools.plugin.axiom.InputTarget
import com.zpyin.tools.plugin.axiom.LocalStrings
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.Evaluator
import com.zpyin.tools.plugin.axiom.engine.FunctionTable
import com.zpyin.tools.plugin.axiom.engine.Parser
import com.zpyin.tools.plugin.axiom.engine.TableRow
import com.zpyin.tools.plugin.axiom.ui.Card
import com.zpyin.tools.plugin.axiom.ui.Chip
import com.zpyin.tools.plugin.axiom.ui.ErrorText
import com.zpyin.tools.plugin.axiom.ui.FieldBox
import com.zpyin.tools.plugin.axiom.ui.Hint
import com.zpyin.tools.plugin.axiom.ui.Palette
import com.zpyin.tools.plugin.axiom.ui.PillButton
import com.zpyin.tools.plugin.axiom.ui.SectionLabel
import com.zpyin.tools.plugin.axiom.ui.Type
import com.zpyin.tools.plugin.axiom.ui.numText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class TableOutcome(val rows: List<TableRow>, val xs: DoubleArray, val fs: DoubleArray, val gs: DoubleArray?)

/** Table mode: f(x), optional g(x), start / end / step. "=" builds the table and the graph. */
class TableState(private val store: FileStore, private val scope: CoroutineScope, private val env: () -> Env) {
    val f = Field()
    val g = Field()
    val start = Field()
    val end = Field()
    val step = Field()
    var gOn by mutableStateOf(false)
        private set
    var active by mutableStateOf<Field?>(null)
    var outcome by mutableStateOf<TableOutcome?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var job: Job? = null

    private fun order() = listOfNotNull(f, if (gOn) g else null, start, end, step)

    init {
        start.setPlain("1"); end.setPlain("5"); step.setPlain("1")
        for (x in listOf(f, g, start, end, step)) {
            x.onEnter = {
                val o = order()
                val i = o.indexOf(x)
                if (i in 0 until o.size - 1 && (x === f || x === g) && outcome == null) active = o[i + 1] else compute()
            }
            x.onEdit = { save() }
        }
    }

    fun target(): InputTarget = active ?: f

    fun toggleG() {
        gOn = !gOn
        if (!gOn && active === g) active = f
        save()
        if (outcome != null) compute()
    }

    fun compute() {
        job?.cancel()
        if (f.isEmpty) {
            error = null
            outcome = null
            return
        }
        val baseEnv = env().snapshot()
        val ft = f.text()
        val gt = if (gOn && !g.isEmpty) g.text() else null
        val texts = listOf(start, end, step).map { if (it.isEmpty) "0" else it.text() }
        job = scope.launch {
            val r = withContext(Dispatchers.Default) {
                val e = baseEnv.snapshot(cancelled = { !isActive })
                try {
                    val ev = Evaluator(e)
                    val (a, b, h) = texts.map { ev.evalDouble(Parser(it).parse(), 0.0) }
                    val fa = Parser(ft).parse()
                    val ga = gt?.let { Parser(it).parse() }
                    val rows = FunctionTable.table(ev, fa, ga, a, b, h)
                    val lo = minOf(a, b)
                    val hi = maxOf(a, b)
                    val span = if (hi > lo) hi - lo else 1.0
                    val xs = DoubleArray(301) { lo - span * 0.05 + span * 1.1 * it / 300 }
                    Result.success(
                        TableOutcome(rows, xs, DoubleArray(xs.size) { FunctionTable.at(ev, fa, xs[it]) ?: Double.NaN },
                            ga?.let { gg -> DoubleArray(xs.size) { FunctionTable.at(ev, gg, xs[it]) ?: Double.NaN } }),
                    )
                } catch (c: CancellationException) {
                    throw c
                } catch (ex: RuntimeException) {
                    Result.failure(ex)
                }
            }
            r.onSuccess { outcome = it; error = null }.onFailure { outcome = null; error = it.message ?: "Math ERROR" }
        }
    }

    /** The angle unit or a variable changed: a table already on screen follows. */
    fun refresh() {
        if (outcome != null || error != null) compute()
    }

    suspend fun load() {
        val text = store.read("table") ?: return
        val p = text.split('\n')
        if (p.size < 6) return
        f.load(p[0]); g.load(p[1]); start.load(p[2]); end.load(p[3]); step.load(p[4])
        gOn = p[5] == "true"
    }

    private fun save() {
        val text = listOf(f.encoded(), g.encoded(), start.encoded(), end.encoded(), step.encoded(), "$gOn").joinToString("\n")
        store.write("table", text)
    }
}

@Composable
fun TableScreen(state: TableState, options: FormatOptions, wide: Boolean, modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    val fColor = Palette.accent
    val gColor = Palette.cyan
    val inputs: @Composable (Modifier) -> Unit = { m ->
        Card(m) {
            SectionLabel(s.functions) { Chip("g(x)", state.gOn) { state.toggleG() } }
            Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FieldBox(state.f, state.active == null || state.active === state.f, { state.active = state.f }, Modifier.fillMaxWidth(),
                    label = "f(x) =", fontSize = 22.sp, minHeight = 56.dp, placeholder = s.functionExample)
                if (state.gOn) FieldBox(state.g, state.active === state.g, { state.active = state.g }, Modifier.fillMaxWidth(),
                    label = "g(x) =", fontSize = 22.sp, minHeight = 56.dp)
                BoxWithConstraints {
                    val range = listOf(s.start to state.start, s.end to state.end, s.step to state.step)
                    if (maxWidth >= 420.dp) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((label, fld) in range) {
                                FieldBox(fld, state.active === fld, { state.active = fld }, Modifier.weight(1f), label = label, fontSize = 18.sp, alignEnd = true)
                            }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((label, fld) in range) {
                                FieldBox(fld, state.active === fld, { state.active = fld }, Modifier.fillMaxWidth(), label = label, fontSize = 18.sp, alignEnd = true)
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Hint(s.tableHint, Modifier.weight(1f))
                    PillButton(s.build, primary = true, onClick = state::compute)
                }
            }
        }
    }
    val output: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            state.error?.let { ErrorText(it) }
            val o = state.outcome
            if (o != null) {
                Card {
                    SectionLabel(s.graph)
                    val (xa, ya, series) = remember(o, fColor, gColor) {
                        val ys = o.fs.toList() + (o.gs?.toList() ?: emptyList())
                        Triple(Axis(o.xs.first(), o.xs.last()), Axis.fit(ys),
                            listOfNotNull(Series(o.xs, o.fs, fColor), o.gs?.let { Series(o.xs, it, gColor) },
                                Series(o.rows.map { it.x }.toDoubleArray(), o.rows.map { it.f ?: Double.NaN }.toDoubleArray(), fColor, SeriesStyle.DOTS)))
                    }
                    Plot(xa, ya, series, Modifier.fillMaxWidth().height(if (wide) 240.dp else 190.dp).padding(top = 8.dp))
                }
                Card(padding = 0.dp) {
                    val hasG = o.rows.any { it.g != null } || state.gOn
                    Row(Modifier.fillMaxWidth().background(Palette.func).padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Text("x", style = Type.label, color = Palette.dim, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                        Text("f(x)", style = Type.label, color = fColor, modifier = Modifier.weight(1.4f), textAlign = TextAlign.End)
                        if (hasG) Text("g(x)", style = Type.label, color = gColor, modifier = Modifier.weight(1.4f), textAlign = TextAlign.End)
                    }
                    o.rows.forEachIndexed { i, r ->
                        Row(Modifier.fillMaxWidth().background(if (i % 2 == 1) Palette.func.copy(alpha = 0.45f) else Color.Transparent)
                            .padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(numText(r.x, options), style = Type.mono, color = Palette.dim, modifier = Modifier.weight(1f), textAlign = TextAlign.End)
                            Text(r.f?.let { numText(it, options) } ?: "ERROR", style = Type.mono,
                                color = if (r.f == null) Palette.danger else Palette.text, modifier = Modifier.weight(1.4f), textAlign = TextAlign.End)
                            if (hasG) Text(r.g?.let { numText(it, options) } ?: if (state.gOn) "ERROR" else "", style = Type.mono,
                                color = if (r.g == null) Palette.danger else Palette.text, modifier = Modifier.weight(1.4f), textAlign = TextAlign.End)
                        }
                    }
                }
            } else if (state.error == null) {
                Card {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("f(x)", style = Type.title, color = Palette.accentLight,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Palette.accentSoft).padding(horizontal = 12.dp, vertical = 8.dp))
                        Hint(s.tableEmpty, Modifier.weight(1f))
                    }
                }
            }
        }
    }
    if (wide) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            inputs(Modifier.weight(1f))
            output(Modifier.weight(1.2f).verticalScroll(rememberScrollState()))
        }
    } else {
        Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            inputs(Modifier.fillMaxWidth())
            output(Modifier.fillMaxWidth())
        }
    }
}
