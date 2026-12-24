package com.zpyin.tools.plugin.axiom.modes

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zpyin.tools.plugin.axiom.Field
import com.zpyin.tools.plugin.axiom.FileStore
import com.zpyin.tools.plugin.axiom.HistoryItem
import com.zpyin.tools.plugin.axiom.InputTarget
import com.zpyin.tools.plugin.axiom.LocalStrings
import com.zpyin.tools.plugin.axiom.edit.Editor
import com.zpyin.tools.plugin.axiom.edit.Format
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.engine.DimensionError
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.LinearEvaluator
import com.zpyin.tools.plugin.axiom.engine.MV
import com.zpyin.tools.plugin.axiom.engine.MathError
import com.zpyin.tools.plugin.axiom.engine.Cplx
import com.zpyin.tools.plugin.axiom.engine.Num
import com.zpyin.tools.plugin.axiom.engine.toDouble
import com.zpyin.tools.plugin.axiom.engine.Parser
import com.zpyin.tools.plugin.axiom.engine.SyntaxError
import com.zpyin.tools.plugin.axiom.engine.ZERO
import com.zpyin.tools.plugin.axiom.engine.isExact
import com.zpyin.tools.plugin.axiom.ui.Card
import com.zpyin.tools.plugin.axiom.ui.Chip
import com.zpyin.tools.plugin.axiom.ui.ChipRow
import com.zpyin.tools.plugin.axiom.ui.ErrorText
import com.zpyin.tools.plugin.axiom.ui.FieldBox
import com.zpyin.tools.plugin.axiom.ui.Hint
import com.zpyin.tools.plugin.axiom.ui.MathView
import com.zpyin.tools.plugin.axiom.ui.Palette
import com.zpyin.tools.plugin.axiom.ui.SectionLabel
import com.zpyin.tools.plugin.axiom.ui.Segmented
import com.zpyin.tools.plugin.axiom.ui.Stepper
import com.zpyin.tools.plugin.axiom.ui.Type
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One stored matrix or vector: up to 4×4 cells, of which [rows]×[cols] are used. */
class ArrayData(val name: String, rows: Int, cols: Int) {
    var rows by mutableIntStateOf(rows)
    var cols by mutableIntStateOf(cols)
    val cells = List(4) { List(4) { Field() } }
    val vector get() = name.startsWith("Vct")

    fun used() = (0 until rows).flatMap { r -> (0 until cols).map { c -> cells[r][c] } }
}

/** Matrix and Vector modes share this state: stored arrays, an expression, the last answer. */
class LinearState(private val store: FileStore, private val scope: CoroutineScope, private val env: () -> Env) {
    val matrices = LinearEvaluator.MATRICES.map { ArrayData(it, 2, 2) }
    val vectors = LinearEvaluator.VECTORS.map { ArrayData(it, 1, 3) }
    var selectedMatrix by mutableIntStateOf(0)
    var selectedVector by mutableIntStateOf(0)
    val matrixExpr = Field()
    val vectorExpr = Field()
    var active by mutableStateOf<Field?>(null)
    /** Last result, error, and decimal toggle, separately for the matrix (false) and vector (true) screens. */
    private val results = mutableStateMapOf<Boolean, MV?>()
    private val errors = mutableStateMapOf<Boolean, String?>()
    private val decimals = mutableStateMapOf<Boolean, Boolean>()
    /** The [edits] count each screen's result belongs to: only then does "=" toggle it instead of computing. */
    private val freshAt = HashMap<Boolean, Int>()
    private var edits = 0
    /** Receives every successful expression for the shared history. */
    var onHistory: (HistoryItem) -> Unit = {}
    private var matAns: MV? = null
    private var vctAns: MV? = null
    private var job: Job? = null

    init {
        matrixExpr.onEnter = { compute(vector = false) }
        vectorExpr.onEnter = { compute(vector = true) }
        matrixExpr.onEdit = { edits++; forget(false); save() }
        vectorExpr.onEdit = { edits++; forget(true); save() }
        for (a in matrices + vectors) for (r in 0 until 4) for (c in 0 until 4) {
            val f = a.cells[r][c]
            f.onEnter = { advance(a, r, c) }
            f.onEdit = { edits++; forget(false); forget(true); save() } // expressions on either screen may use this array
        }
    }

    fun target(vector: Boolean): InputTarget = active ?: if (vector) vectorExpr else matrixExpr

    /** A result on screen no longer belongs to the changed expression or entries; MatAns / VctAns keep it. */
    private fun forget(vector: Boolean) {
        job?.cancel()
        results[vector] = null
        errors[vector] = null
    }

    fun activate(f: Field) {
        active = f
    }

    /** Enter in a cell moves to the next one, then to the expression. */
    private fun advance(a: ArrayData, r: Int, c: Int) {
        active = when {
            c + 1 < a.cols -> a.cells[r][c + 1]
            r + 1 < a.rows -> a.cells[r + 1][0]
            else -> if (a.vector) vectorExpr else matrixExpr
        }
    }

    fun resize(a: ArrayData, rows: Int, cols: Int) {
        a.rows = rows
        a.cols = cols
        edits++
        forget(false)
        forget(true)
        if (active != null && a.cells.flatten().contains(active) && active !in a.used()) active = a.cells[0][0]
        save()
    }

    /** Immutable snapshot of all cell texts and dimensions, taken on the main thread before background eval. */
    private class ArraySnap(val name: String, val vector: Boolean, val rows: List<List<String?>>)

    private fun snapshotArrays(): List<ArraySnap> =
        matrices.map { m -> ArraySnap(m.name, false, List(m.rows) { r -> List(m.cols) { c -> m.cells[r][c].let { if (it.isEmpty) null else it.text() } } }) } +
            vectors.map { v -> ArraySnap(v.name, true, listOf(List(v.cols) { c -> v.cells[0][c].let { if (it.isEmpty) null else it.text() } })) }

    private fun evalValues(e: Env, snaps: List<ArraySnap>, mAns: MV?, vAns: MV?): Map<String, MV> {
        val out = HashMap<String, MV>()
        val ev = com.zpyin.tools.plugin.axiom.engine.Evaluator(e)
        fun cell(text: String?): Num = if (text == null) ZERO else ev.eval(Parser(text).parse())
        for (a in snaps) {
            out[a.name] = if (a.vector) MV.V(a.rows[0].map(::cell)) else MV.M(a.rows.map { r -> r.map(::cell) })
        }
        mAns?.let { out["MatAns"] = it }
        vAns?.let { out["VctAns"] = it }
        return out
    }

    fun compute(vector: Boolean) {
        val expr = if (vector) vectorExpr else matrixExpr
        if (expr.isEmpty) return
        // Pressing "=" a second time without editing toggles exact fractions ↔ decimal with decimal point.
        if (freshAt[vector] == edits && results[vector] != null && errors[vector] == null) {
            decimals[vector] = !(decimals[vector] ?: false)
            return
        }
        val text = expr.text()
        val encoded = expr.encoded()
        val startedAt = edits
        // Snapshot UI state and env on the main thread; matrices and vectors always allow complex entries.
        val snaps = snapshotArrays()
        val mAns = matAns
        val vAns = vctAns
        val baseEnv = env().snapshot(complexOverride = true)
        job?.cancel()
        job = scope.launch {
            val r = withContext(Dispatchers.Default) {
                val e = baseEnv.snapshot(complexOverride = true, cancelled = { !isActive })
                try {
                    val v = LinearEvaluator(e, evalValues(e, snaps, mAns, vAns)).eval(Parser(text).parse())
                    val all = when (v) { is MV.S -> listOf(v.v); is MV.V -> v.xs; is MV.M -> v.rows.flatten() }
                    // Overflow anywhere in the result is a Math ERROR rather than an unshowable value.
                    if (all.any { !finite(it) }) throw MathError()
                    Result.success(v)
                } catch (x: CancellationException) {
                    throw x
                } catch (x: RuntimeException) {
                    Result.failure(if (x is SyntaxError || x is DimensionError || x is MathError) x else MathError())
                }
            }
            r.onSuccess { v ->
                when (v) {
                    is MV.M -> matAns = v
                    is MV.V -> vctAns = v
                    is MV.S -> Unit
                }
                results[vector] = v
                errors[vector] = null
                decimals[vector] = false
                freshAt[vector] = startedAt
                onHistory(HistoryItem(encoded, describe(v, FormatOptions(angle = baseEnv.angle)), if (vector) "V" else "M"))
            }.onFailure { x ->
                errors[vector] = x.message ?: "Math ERROR"
                results[vector] = null
                freshAt.remove(vector)
            }
        }
    }

    /** Puts a history expression back into the matrix or vector expression field. */
    fun recall(encoded: String, vector: Boolean) {
        (if (vector) vectorExpr else matrixExpr).load(encoded)
        forget(vector)
        save()
        edits++
        active = null
    }

    /** Variables or the angle unit changed: the next "=" computes again. */
    fun invalidate() {
        edits++
    }

    /** The last result, error, or decimal state of the matrix ([vector] false) or vector screen. */
    fun resultFor(vector: Boolean): MV? = results[vector]
    fun errorFor(vector: Boolean): String? = errors[vector]
    fun decimalFor(vector: Boolean): Boolean = decimals[vector] ?: false

    /** Copies the last matrix / vector answer into [a]. */
    fun storeAnswer(a: ArrayData, options: FormatOptions) {
        val v = results[a.vector] ?: return
        val rows: List<List<Num>> = when (v) {
            is MV.M -> v.rows
            is MV.V -> listOf(v.xs)
            is MV.S -> return
        }
        if (rows.size > 4 || rows[0].size > 4 || (a.vector != (v is MV.V))) return
        a.rows = rows.size
        a.cols = rows[0].size
        rows.forEachIndexed { r, row -> row.forEachIndexed { c, n -> a.cells[r][c].load(Editor.encode(Format.row(n, options, false))) } }
        edits++
        save()
    }

    // ---------------------------------------------------------------- persistence

    suspend fun load() {
        val text = store.read("linear") ?: return
        for (line in text.lines()) {
            val parts = line.split('\t')
            if (parts[0] == "MatExpr") matrixExpr.load(parts.getOrElse(1) { "" })
            if (parts[0] == "VctExpr") vectorExpr.load(parts.getOrElse(1) { "" })
            val a = (matrices + vectors).firstOrNull { it.name == parts[0] } ?: continue
            a.rows = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 4) ?: continue
            a.cols = parts.getOrNull(2)?.toIntOrNull()?.coerceIn(1, 4) ?: continue
            parts.drop(3).forEachIndexed { i, enc -> if (i < 16) a.cells[i / 4][i % 4].load(enc) }
        }
    }

    private fun save() {
        val text = (matrices + vectors).joinToString("\n") { a ->
            listOf(a.name, "${a.rows}", "${a.cols}").plus(a.cells.flatten().map { it.encoded() }).joinToString("\t")
        } + "\nMatExpr\t${matrixExpr.encoded()}\nVctExpr\t${vectorExpr.encoded()}"
        store.write("linear", text)
    }
}

@Composable
fun LinearScreen(state: LinearState, vector: Boolean, options: FormatOptions, wide: Boolean, modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    val arrays = if (vector) state.vectors else state.matrices
    val selected = if (vector) state.selectedVector else state.selectedMatrix
    val a = arrays[selected]
    val expr = if (vector) state.vectorExpr else state.matrixExpr
    val editor: @Composable (Modifier) -> Unit = { m ->
        Card(m) {
            SectionLabel(if (vector) s.vectors else s.matrices)
            ChipRow(Modifier.padding8()) {
                arrays.forEachIndexed { i, x ->
                    Chip("${LinearEvaluator.display(x.name)}  ${if (x.vector) "${x.cols}D" else "${x.rows}×${x.cols}"}", i == selected) {
                        if (vector) state.selectedVector = i else state.selectedMatrix = i
                    }
                }
            }
            if (vector) {
                Segmented(listOf(2, 3), a.cols, { "${it}D" }, Modifier.padding(top = 8.dp).width(160.dp)) { state.resize(a, 1, it) }
            } else {
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Stepper(s.rows, a.rows, 1..4, { state.resize(a, it, a.cols) })
                    Stepper(s.columns, a.cols, 1..4, { state.resize(a, a.rows, it) })
                }
            }
            Column(Modifier.padding8(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (r in 0 until a.rows) Row(Modifier.widthIn(max = 128.dp * a.cols).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (c in 0 until a.cols) {
                        val f = a.cells[r][c]
                        FieldBox(f, state.active === f, { state.activate(f) }, Modifier.weight(1f),
                            fontSize = 18.sp, placeholder = "0", alignEnd = true)
                    }
                }
            }
            Hint(s.cellHint)
        }
    }
    val calc: @Composable (Modifier) -> Unit = { m ->
        Card(m) {
            SectionLabel(s.expression)
            FieldBox(expr, state.active == null || state.active === expr, { state.active = null }, Modifier.fillMaxWidth().padding8(),
                fontSize = 24.sp, placeholder = if (vector) s.vectorExample else s.matrixExample, minHeight = 56.dp)
            AnimatedContent(
                targetState = Triple(state.resultFor(vector), state.errorFor(vector), state.decimalFor(vector)),
                transitionSpec = { (fadeIn() + slideInVertically { it / 6 }) togetherWith fadeOut() },
                label = "result",
            ) { (v, err, dec) ->
                Column(Modifier.fillMaxWidth().heightIn(min = 72.dp), horizontalAlignment = Alignment.End) {
                    when {
                        err != null -> ErrorText(err)
                        v == null -> Hint(s.linearHint)
                        v is MV.S -> {
                            MathView(Format.row(v.v, options, dec, ensureDecimalPoint = dec), if (dec) 1 else 0, 34.sp, Palette.text)
                            if (!dec && v.v.isExact) Text("≈ " + Format.text(Format.row(v.v, options, true, ensureDecimalPoint = true)), style = Type.mono, color = Palette.dim)
                        }
                        else -> {
                            val cells = if (v is MV.M) v.rows else listOf((v as MV.V).xs)
                            Text(if (v is MV.M) "MatAns" else "VctAns", style = Type.small, color = Palette.dim)
                            Row(Modifier.horizontalScroll(rememberScrollState())) {
                                BracketGrid(cells, options, 22.sp, Palette.text, decimal = dec)
                            }
                            val fits = cells.size <= 4 && cells[0].size <= 4
                            if (fits && (v is MV.V) == vector) {
                                ChipRow(Modifier.padding8()) {
                                    Hint(s.storeIn)
                                    (if (v is MV.V) state.vectors else state.matrices).forEach { x ->
                                        Chip(LinearEvaluator.display(x.name), false) { state.storeAnswer(x, options) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (wide) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            editor(Modifier.weight(1f).verticalScroll(rememberScrollState()))
            calc(Modifier.weight(1f))
        }
    } else {
        Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            calc(Modifier.fillMaxWidth())
            editor(Modifier.fillMaxWidth())
        }
    }
}

/** Space between stacked blocks inside a card. */
fun Modifier.padding8() = padding(vertical = 8.dp)

/** One-line text of a result for the history: [[1,2],[3,4]], [1,2,3] or a number. */
internal fun describe(v: MV, o: FormatOptions): String {
    fun n(x: Num) = Format.text(Format.row(x, o, false))
    return when (v) {
        is MV.S -> n(v.v)
        is MV.V -> v.xs.joinToString(",", "[", "]") { n(it) }
        is MV.M -> v.rows.joinToString(",", "[", "]") { r -> r.joinToString(",", "[", "]") { n(it) } }
    }
}

private fun finite(n: Num): Boolean = if (n is Cplx) n.re.isFinite() && n.im.isFinite() else n.toDouble().isFinite()
