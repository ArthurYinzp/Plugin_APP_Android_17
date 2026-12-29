package com.zpyin.tools.plugin.axiom.modes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.zpyin.tools.plugin.axiom.engine.Parser
import com.zpyin.tools.plugin.axiom.engine.toDouble
import com.zpyin.tools.plugin.axiom.engine.Fit
import com.zpyin.tools.plugin.axiom.engine.Model
import com.zpyin.tools.plugin.axiom.engine.OneVar
import com.zpyin.tools.plugin.axiom.engine.Stats
import com.zpyin.tools.plugin.axiom.ui.AxIcons
import com.zpyin.tools.plugin.axiom.ui.Card
import com.zpyin.tools.plugin.axiom.ui.Chip
import com.zpyin.tools.plugin.axiom.ui.ChipRow
import com.zpyin.tools.plugin.axiom.ui.ErrorText
import com.zpyin.tools.plugin.axiom.ui.FieldBox
import com.zpyin.tools.plugin.axiom.ui.Hint
import com.zpyin.tools.plugin.axiom.ui.Palette
import com.zpyin.tools.plugin.axiom.ui.PillButton
import com.zpyin.tools.plugin.axiom.ui.SectionLabel
import com.zpyin.tools.plugin.axiom.ui.StatTile
import com.zpyin.tools.plugin.axiom.ui.Type
import com.zpyin.tools.plugin.axiom.ui.numText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class StatRow(val x: Field = Field(), val y: Field = Field(), val f: Field = Field())

class StatResult(
    val x: OneVar, val y: OneVar?, val sums: Stats.Sums?, val fit: Fit?,
    val xs: DoubleArray, val ys: DoubleArray?, val badRows: Set<Int>,
)

/** Statistics mode: the data table, the model, results and estimates. */
class StatsState(private val store: FileStore, private val scope: CoroutineScope, private val env: () -> Env) {
    /** null = single-variable statistics. */
    var model by mutableStateOf<Model?>(null)
        private set
    var freq by mutableStateOf(false)
        private set
    val rows = mutableStateListOf<StatRow>()
    var active by mutableStateOf<Field?>(null)
    var result by mutableStateOf<StatResult?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    val estX = Field()
    val estY = Field()
    var estimate by mutableStateOf<Pair<String?, String?>>(null to null)
        private set
    private var job: Job? = null

    init {
        repeat(3) { addRow() }
        estX.onEdit = { recompute() }
        estY.onEdit = { recompute() }
        estX.onEnter = { recompute() }
        estY.onEnter = { recompute() }
    }

    fun target(): InputTarget = active ?: rows.first().x

    private fun addRow(): StatRow {
        val r = StatRow()
        for (f in listOf(r.x, r.y, r.f)) {
            f.onEdit = { recompute(); save() }
            f.onEnter = { advance(r, f) }
        }
        rows += r
        return r
    }

    private fun columns(r: StatRow) = listOfNotNull(r.x, if (model != null) r.y else null, if (freq) r.f else null)

    /** Enter moves along the row, then to the next row (adding one at the end). */
    private fun advance(r: StatRow, f: Field) {
        val cols = columns(r)
        val i = cols.indexOf(f)
        active = if (i in 0 until cols.size - 1) cols[i + 1] else {
            val k = rows.indexOf(r)
            val next = if (k == rows.size - 1) (if (rows.size < MAX_ROWS) addRow() else rows[k]) else rows[k + 1]
            next.x
        }
    }

    /** A field that was just hidden must not keep receiving keys. */
    private fun leaveHidden() {
        val a = active ?: return
        val r = rows.firstOrNull { a === it.x || a === it.y || a === it.f }
        active = if (r == null) a.takeIf { model != null } else if (a in columns(r)) a else r.x
    }

    fun chooseModel(m: Model?) {
        model = m
        leaveHidden()
        recompute()
        save()
    }

    fun toggleFreq(on: Boolean) {
        freq = on
        leaveHidden()
        recompute()
        save()
    }

    fun deleteRow() {
        val a = active ?: return
        val r = rows.firstOrNull { a === it.x || a === it.y || a === it.f } ?: return
        if (rows.size > 1) rows.remove(r) else listOf(r.x, r.y, r.f).forEach { it.load("") }
        active = rows.firstOrNull()?.x
        recompute()
        save()
    }

    fun clearAll() {
        rows.clear()
        repeat(3) { addRow() }
        active = rows.first().x
        recompute()
        save()
    }

    fun recompute() {
        val baseEnv = env().snapshot()
        val m = model
        val useFreq = freq
        fun t(f: Field) = if (f.isEmpty) null else f.text()
        val snapshot = rows.map { Triple(t(it.x), t(it.y), t(it.f)) }
        val ex = estX.text().takeIf { !estX.isEmpty }
        val ey = estY.text().takeIf { !estY.isEmpty }
        job?.cancel()
        job = scope.launch {
            val out = withContext(Dispatchers.Default) {
                val e = baseEnv.snapshot(cancelled = { !isActive })
                val ev = Evaluator(e)
                fun num(t: String) = ev.eval(Parser(t).parse()).toDouble()
                val xs = ArrayList<Double>()
                val ys = ArrayList<Double>()
                val fs = ArrayList<Double>()
                val bad = HashSet<Int>()
                snapshot.forEachIndexed { i, (x, y, f) ->
                    if (x == null) return@forEachIndexed
                    try {
                        val xv = num(x)
                        val yv = if (m != null) num(y ?: throw IllegalStateException()) else 0.0
                        val fv = if (useFreq && f != null) num(f) else 1.0
                        xs += xv; ys += yv; fs += fv
                    } catch (c: CancellationException) {
                        throw c
                    } catch (_: RuntimeException) {
                        bad += i
                    }
                }
                if (xs.isEmpty()) return@withContext Result.success(null)
                try {
                    val one = Stats.oneVar(xs, fs)
                    val two = if (m != null) Stats.oneVar(ys, fs) else null
                    val sums = if (m != null) Stats.sums(xs, ys, fs) else null
                    val fit = if (m != null) runCatching { Stats.fit(m, xs, ys, fs) }.getOrNull() else null
                    var est: Pair<String?, String?> = null to null
                    if (fit != null) {
                        val o = FormatOptions(angle = e.angle)
                        val yHat = ex?.let {
                            try { numText(fit.y(num(it)), o) }
                            catch (c: CancellationException) { throw c }
                            catch (_: RuntimeException) { null }
                        }
                        val xHat = ey?.let {
                            try { fit.x(num(it)).joinToString(",  ") { v -> numText(v, o) }.ifEmpty { "—" } }
                            catch (c: CancellationException) { throw c }
                            catch (_: RuntimeException) { null }
                        }
                        est = yHat to xHat
                    }
                    Result.success(StatResult(one, two, sums, fit, xs.toDoubleArray(), if (m != null) ys.toDoubleArray() else null, bad) to est)
                } catch (c: CancellationException) {
                    throw c
                } catch (x: RuntimeException) {
                    Result.failure(x)
                }
            }
            out.onSuccess { r ->
                result = r?.first
                estimate = r?.second ?: (null to null)
                error = if (r != null && model != null && r.first.fit == null) "Math ERROR" else null
            }.onFailure {
                result = null
                error = it.message ?: "Math ERROR"
            }
        }
    }

    // ---------------------------------------------------------------- persistence

    suspend fun load() {
        val text = store.read("stats") ?: return
        val lines = text.lines()
        val head = lines.firstOrNull()?.split('\t') ?: return
        model = Model.entries.firstOrNull { it.name == head.getOrNull(0) }
        freq = head.getOrNull(1) == "true"
        rows.clear()
        for (l in lines.drop(1)) {
            val p = l.split('\t')
            if (p.size < 3) continue
            val r = addRow()
            r.x.load(p[0]); r.y.load(p[1]); r.f.load(p[2])
        }
        while (rows.size < 3) addRow()
        recompute()
    }

    private fun save() {
        val text = (listOf("${model?.name ?: "ONE"}\t$freq") + rows.map { "${it.x.encoded()}\t${it.y.encoded()}\t${it.f.encoded()}" }).joinToString("\n")
        store.write("stats", text)
    }

    companion object {
        const val MAX_ROWS = 200
    }
}

@Composable
fun StatsScreen(state: StatsState, options: FormatOptions, wide: Boolean, modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    val two = state.model != null
    val data: @Composable (Modifier) -> Unit = { m ->
        Card(m) {
            SectionLabel(s.data) {
                PillButton(s.deleteRow, onClick = state::deleteRow, icon = AxIcons.minus)
            }
            Row(Modifier.padding(top = 12.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.width(28.dp))
                Text("x", style = Type.label, color = Palette.dim, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                if (two) Text("y", style = Type.label, color = Palette.dim, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
                if (state.freq) Text(s.freq, style = Type.label, color = Palette.dim, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val bad = state.result?.badRows.orEmpty()
                state.rows.forEachIndexed { i, r ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}", style = Type.mono, color = Palette.faint, modifier = Modifier.width(28.dp), textAlign = TextAlign.End)
                        val cols = listOfNotNull(r.x, if (two) r.y else null, if (state.freq) r.f else null)
                        for (f in cols) FieldBox(f, state.active === f, { state.active = f }, Modifier.weight(1f), fontSize = 17.sp,
                            error = i in bad, alignEnd = true, minHeight = 44.dp, placeholder = if (f === r.f) "1" else null)
                    }
                }
            }
            Hint(s.dataHint, Modifier.padding(top = 10.dp))
        }
    }
    val results: @Composable (Modifier) -> Unit = { m ->
        Column(m, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Card {
                SectionLabel(s.model)
                ChipRow(Modifier.padding(top = 8.dp)) {
                    Chip(s.oneVar, state.model == null) { state.chooseModel(null) }
                    Model.entries.forEach { mo -> Chip(mo.label, state.model == mo) { state.chooseModel(mo) } }
                }
                ChipRow(Modifier.padding(top = 8.dp)) {
                    Chip(s.freqColumn, state.freq) { state.toggleFreq(!state.freq) }
                    PillButton(s.clearData, icon = AxIcons.clear, onClick = state::clearAll)
                }
            }
            val r = state.result
            state.error?.let { ErrorText(it) }
            if (r == null) {
                Hint(s.statsEmpty)
            } else {
                Card {
                    SectionLabel(if (two) "x" else s.summary)
                    Tiles(listOf(
                        "n" to numText(r.x.n, options), "x̄" to numText(r.x.mean, options), "Σx" to numText(r.x.sum, options),
                        "Σx²" to numText(r.x.sumSq, options), "σx" to numText(r.x.popSd, options), "sx" to numText(r.x.sampleSd, options),
                        "min" to numText(r.x.min, options), "Q₁" to numText(r.x.q1, options), "Med" to numText(r.x.median, options),
                        "Q₃" to numText(r.x.q3, options), "max" to numText(r.x.max, options),
                    ))
                }
                val y = r.y
                val sums = r.sums
                if (y != null && sums != null) Card {
                    SectionLabel("y")
                    Tiles(listOf(
                        "ȳ" to numText(y.mean, options), "Σy" to numText(y.sum, options), "Σy²" to numText(y.sumSq, options),
                        "Σxy" to numText(sums.sxy, options), "Σx²y" to numText(sums.sx2y, options), "σy" to numText(y.popSd, options),
                        "sy" to numText(y.sampleSd, options), "minY" to numText(y.min, options), "maxY" to numText(y.max, options),
                    ))
                }
                val fit = r.fit
                if (fit != null) Card {
                    SectionLabel(s.regression) { Text(fit.model.formula, style = Type.mono, color = Palette.accentLight) }
                    Tiles(listOfNotNull(
                        "a" to numText(fit.a, options), "b" to numText(fit.b, options),
                        if (fit.model == Model.QUADRATIC) "c" to numText(fit.c, options) else null,
                        fit.r?.let { "r" to numText(it, options) }, "r²" to numText(fit.r2, options),
                    ), accent = true)
                    Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FieldBox(state.estX, state.active === state.estX, { state.active = state.estX }, Modifier.weight(1f), label = "x",
                            fontSize = 17.sp, minHeight = 44.dp)
                        Text("ŷ = " + (state.estimate.first ?: "—"), style = Type.value, color = Palette.text, modifier = Modifier.weight(1f))
                    }
                    Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        FieldBox(state.estY, state.active === state.estY, { state.active = state.estY }, Modifier.weight(1f), label = "y",
                            fontSize = 17.sp, minHeight = 44.dp)
                        Text("x̂ = " + (state.estimate.second ?: "—"), style = Type.value, color = Palette.text, modifier = Modifier.weight(1f))
                    }
                }
                Card {
                    SectionLabel(if (two) s.scatter else s.dotPlot)
                    StatsPlot(r, Modifier.fillMaxWidth().height(220.dp).padding(top = 8.dp))
                }
            }
        }
    }
    if (wide) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            data(Modifier.weight(1f).verticalScroll(rememberScrollState()))
            results(Modifier.weight(1f).verticalScroll(rememberScrollState()))
        }
    } else {
        Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            data(Modifier.fillMaxWidth())
            results(Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun Tiles(items: List<Pair<String, String>>, accent: Boolean = false) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        val perRow = (maxWidth / 128.dp).toInt().coerceIn(2, 4)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (row in items.chunked(perRow)) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((l, v) in row) StatTile(l, v, Modifier.weight(1f), accent = accent)
                repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun StatsPlot(r: StatResult, modifier: Modifier) {
    val accent = Palette.accent
    val fitColor = Palette.amber
    val ys = r.ys
    val (xAxis, yAxis, series) = remember(r, accent, fitColor) {
        if (ys == null) {
            // One variable: values against their index.
            val x = Axis.fit(r.xs.indices.map { it + 1.0 })
            val y = Axis.fit(r.xs.toList())
            Triple(x, y, listOf(Series(DoubleArray(r.xs.size) { it + 1.0 }, r.xs, accent, SeriesStyle.DOTS)))
        } else {
            val x = Axis.fit(r.xs.toList())
            val fit = r.fit
            val curveX = DoubleArray(160) { x.min + (x.max - x.min) * it / 159 }
            val curve = fit?.let { f -> Series(curveX, DoubleArray(160) { runCatching { f.y(curveX[it]) }.getOrDefault(Double.NaN) }, fitColor) }
            val y = Axis.fit(ys.toList())
            Triple(x, y, listOfNotNull(curve, Series(r.xs, ys, accent, SeriesStyle.DOTS)))
        }
    }
    Plot(xAxis, yAxis, series, modifier)
}
