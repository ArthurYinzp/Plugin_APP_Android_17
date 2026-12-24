package com.zpyin.tools.plugin.axiom.modes

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zpyin.tools.plugin.axiom.Field
import com.zpyin.tools.plugin.axiom.FileStore
import com.zpyin.tools.plugin.axiom.InputTarget
import com.zpyin.tools.plugin.axiom.LocalStrings
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.engine.Distributions
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.Tail
import com.zpyin.tools.plugin.axiom.ui.Card
import com.zpyin.tools.plugin.axiom.ui.Chip
import com.zpyin.tools.plugin.axiom.ui.ChipRow
import com.zpyin.tools.plugin.axiom.ui.ErrorText
import com.zpyin.tools.plugin.axiom.ui.FieldBox
import com.zpyin.tools.plugin.axiom.ui.Hint
import com.zpyin.tools.plugin.axiom.ui.Palette
import com.zpyin.tools.plugin.axiom.ui.SectionLabel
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
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class Dist(val label: String, val discrete: Boolean) {
    NORMAL("Normal", false), BINOMIAL("Binomial", true), POISSON("Poisson", true),
    T("Student t", false), CHI2("χ²", false), F("F", false);

    /** Tails the inverse offers; a central area only makes sense for a symmetric distribution. */
    val tails: List<Tail> get() = if (this == NORMAL || this == T) Tail.entries else listOf(Tail.LEFT, Tail.RIGHT)
}

enum class DistFn(val label: String) { PD("PD"), CD("CD"), INV("Inverse") }

class DistOutcome(val value: Double, val text: String, val describe: String, val plot: Triple<Axis, Axis, List<Series>>?)

/** Distribution mode: one set of parameter fields per distribution, results update as you type. */
class DistState(private val store: FileStore, private val scope: CoroutineScope, private val env: () -> Env) {
    var dist by mutableStateOf(Dist.NORMAL)
        private set
    var fn by mutableStateOf(DistFn.CD)
        private set
    var tail by mutableStateOf(Tail.LEFT)
        private set
    var active by mutableStateOf<Field?>(null)
    var outcome by mutableStateOf<DistOutcome?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private val fields = HashMap<String, Field>()
    private var job: Job? = null

    fun params(): List<String> = when (dist) {
        Dist.NORMAL -> when (fn) { DistFn.PD -> listOf("x", "σ", "μ"); DistFn.CD -> listOf("Lower", "Upper", "σ", "μ"); DistFn.INV -> listOf("Area", "σ", "μ") }
        Dist.BINOMIAL -> when (fn) { DistFn.PD -> listOf("x", "N", "p"); DistFn.CD -> listOf("Lower", "Upper", "N", "p"); DistFn.INV -> listOf("Area", "N", "p") }
        Dist.POISSON -> when (fn) { DistFn.PD -> listOf("x", "λ"); DistFn.CD -> listOf("Lower", "Upper", "λ"); DistFn.INV -> listOf("Area", "λ") }
        Dist.T, Dist.CHI2 -> ends() + "df"
        Dist.F -> ends() + listOf("n₁", "n₂")
    }

    private fun ends() = when (fn) { DistFn.PD -> listOf("x"); DistFn.CD -> listOf("Lower", "Upper"); DistFn.INV -> listOf("Area") }

    suspend fun load() {
        store.read("dist")?.lines()?.let { l ->
            val head = l.first().split('\t')
            dist = Dist.entries.firstOrNull { it.name == head[0] } ?: dist
            fn = DistFn.entries.firstOrNull { it.name == head.getOrNull(1) } ?: fn
            tail = Tail.entries.firstOrNull { it.name == head.getOrNull(2) && it in dist.tails } ?: tail
            for (line in l.drop(1)) {
                val key = line.substringBefore('\t')
                val d = Dist.entries.firstOrNull { it.name == key.substringBefore('.') } ?: continue
                field(key.substringAfter('.'), d).load(line.substringAfter('\t'))
            }
        }
        compute()
    }

    private fun save() = store.write("dist", (listOf("${dist.name}\t${fn.name}\t${tail.name}") +
        fields.entries.map { "${it.key}\t${it.value.encoded()}" }).joinToString("\n"))

    fun field(p: String, dist: Dist = this.dist): Field = fields.getOrPut("${dist.name}.$p") {
        val default = when (p) {
            "σ" -> "1"; "μ" -> "0"; "N" -> "10"; "p" -> "0.5"; "λ" -> "3"; "df" -> "10"; "n₁" -> "5"; "n₂" -> "10"; "Area" -> "0.95"
            "Lower" -> when (dist) { Dist.NORMAL, Dist.T -> "-1"; Dist.BINOMIAL, Dist.POISSON -> "0"; else -> "0" }
            "Upper" -> when (dist) { Dist.NORMAL, Dist.T -> "1"; Dist.BINOMIAL, Dist.POISSON -> "5"; Dist.CHI2 -> "15"; Dist.F -> "2" }
            else -> if (dist.discrete) "4" else "0.5"
        }
        Field().also { f ->
            f.setPlain(default)
            f.onEdit = { compute(); save() }
            f.onEnter = {
                val ps = params()
                val i = ps.indexOfFirst { field(it) === f }
                if (i in 0 until ps.size - 1) active = field(ps[i + 1]) else compute()
            }
        }
    }

    fun target(): InputTarget = active ?: field(params().first())

    fun select(d: Dist) {
        dist = d
        if (tail !in d.tails) tail = Tail.LEFT
        active = null
        compute()
        save()
    }

    fun select(f: DistFn) {
        fn = f
        active = null
        compute()
        save()
    }

    fun select(t: Tail) {
        tail = t
        compute()
        save()
    }

    fun compute() {
        val baseEnv = env().snapshot()
        val texts = params().associateWith { field(it).let { f -> if (f.isEmpty) null else f.text() } }
        val d = dist
        val f = fn
        val t = tail
        job?.cancel()
        job = scope.launch {
            val r = withContext(Dispatchers.Default) {
                val e = baseEnv.snapshot(cancelled = { !isActive })
                try {
                    val ev = com.zpyin.tools.plugin.axiom.engine.Evaluator(e)
                    val v = texts.mapValues { (_, s) ->
                        val x = ev.evalDouble(com.zpyin.tools.plugin.axiom.engine.Parser(s ?: throw IncompleteInput()).parse(), 0.0)
                        when {
                            x >= 1e99 -> Double.POSITIVE_INFINITY
                            x <= -1e99 -> Double.NEGATIVE_INFINITY
                            else -> x
                        }
                    }
                    Result.success(evaluate(d, f, t, v, FormatOptions(angle = e.angle)))
                } catch (c: CancellationException) {
                    throw c
                } catch (ex: RuntimeException) {
                    Result.failure(ex)
                }
            }
            r.onSuccess { outcome = it; error = null }.onFailure {
                outcome = null
                error = if (it is IncompleteInput) null else it.message ?: "Math ERROR"
            }
        }
    }

    private class IncompleteInput : RuntimeException()

    private fun evaluate(d: Dist, f: DistFn, tail: Tail, p: Map<String, Double>, o: FormatOptions): DistOutcome {
        fun g(k: String) = p.getValue(k)
        val x = p["x"]
        val lo = p["Lower"]
        val hi = p["Upper"]
        val area = p["Area"]
        val value: Double = when (d) {
            Dist.NORMAL -> when (f) {
                DistFn.PD -> Distributions.normalPd(x!!, g("σ"), g("μ"))
                DistFn.CD -> Distributions.normalCd(lo!!, hi!!, g("σ"), g("μ"))
                DistFn.INV -> Distributions.normalInv(area!!, g("σ"), g("μ"), tail)
            }
            Dist.BINOMIAL -> when (f) {
                DistFn.PD -> Distributions.binomialPd(x!!, g("N"), g("p"))
                DistFn.CD -> Distributions.binomialCd(min(lo!!, hi!!), max(lo, hi), g("N"), g("p"))
                DistFn.INV -> Distributions.binomialInv(area!!, g("N"), g("p"))
            }
            Dist.POISSON -> when (f) {
                DistFn.PD -> Distributions.poissonPd(x!!, g("λ"))
                DistFn.CD -> Distributions.poissonCd(min(lo!!, hi!!), max(lo, hi), g("λ"))
                DistFn.INV -> Distributions.poissonInv(area!!, g("λ"))
            }
            Dist.T -> when (f) {
                DistFn.PD -> Distributions.studentTPd(x!!, g("df"))
                DistFn.CD -> Distributions.studentTCd(min(lo!!, hi!!), max(lo, hi), g("df"))
                DistFn.INV -> Distributions.studentTInv(area!!, g("df"), tail)
            }
            Dist.CHI2 -> when (f) {
                DistFn.PD -> Distributions.chiSquarePd(x!!, g("df"))
                DistFn.CD -> Distributions.chiSquareCd(min(lo!!, hi!!), max(lo, hi), g("df"))
                DistFn.INV -> Distributions.chiSquareInv(area!!, g("df"), tail)
            }
            Dist.F -> when (f) {
                DistFn.PD -> Distributions.fPd(x!!, g("n₁"), g("n₂"))
                DistFn.CD -> Distributions.fCd(min(lo!!, hi!!), max(lo, hi), g("n₁"), g("n₂"))
                DistFn.INV -> Distributions.fInv(area!!, g("n₁"), g("n₂"), tail)
            }
        }
        if (value.isNaN()) throw com.zpyin.tools.plugin.axiom.engine.MathError()
        fun n(v: Double) = numText(v, o)
        val describe = when (f) {
            DistFn.PD -> if (d.discrete) "P(X = ${n(x!!)})" else "f(${n(x!!)})"
            DistFn.CD -> "P(${n(min(lo!!, hi!!))} ≤ X ≤ ${n(max(lo, hi))})"
            DistFn.INV -> when {
                d.discrete -> "min x : P(X ≤ x) ≥ ${n(area!!)}"
                tail == Tail.LEFT -> "P(X ≤ x) = ${n(area!!)}"
                tail == Tail.RIGHT -> "P(X ≥ x) = ${n(area!!)}"
                d == Dist.T -> "P(|X| ≤ x) = ${n(area!!)}"
                else -> "P(|X − μ| ≤ x − μ) = ${n(area!!)}"
            }
        }
        val text = if (f == DistFn.INV) "x = " + n(value) else n(value)
        return DistOutcome(value, text, describe, runCatching { plot(d, f, tail, p, value) }.getOrNull())
    }

    /** The density or mass function with the part the result is about highlighted. */
    private fun plot(d: Dist, f: DistFn, tail: Tail, p: Map<String, Double>, value: Double): Triple<Axis, Axis, List<Series>> {
        val color = androidx.compose.ui.graphics.Color(0xFF6D66F5)
        fun g(k: String) = p.getValue(k)
        val lo = p["Lower"]
        val hi = p["Upper"]
        val x = p["x"]
        if (d.discrete) {
            val (from, to) = when (d) {
                Dist.BINOMIAL -> {
                    val n = g("N")
                    val mu = n * g("p")
                    val sd = sqrt(n * g("p") * (1 - g("p")))
                    if (n <= 60) 0.0 to n else max(0.0, floor(mu - 5 * sd)) to min(n, ceil(mu + 5 * sd))
                }
                else -> {
                    val l = g("λ")
                    max(0.0, floor(l - 5 * sqrt(l))) to ceil(l + 5 * sqrt(l) + 4)
                }
            }
            val ks = generateSequence(from) { it + 1 }.takeWhile { it <= to }.take(400).toList()
            val ys = ks.map { k -> if (d == Dist.BINOMIAL) Distributions.binomialPd(k, g("N"), g("p")) else Distributions.poissonPd(k, g("λ")) }
            val hl: (Double) -> Boolean = when (f) {
                DistFn.PD -> { k -> k == x }
                DistFn.CD -> { k -> k >= min(lo!!, hi!!) && k <= max(lo, hi) }
                DistFn.INV -> { k -> k <= value }
            }
            val xa = Axis(from - 0.8, to + 0.8)
            val maxY = max(ys.maxOrNull() ?: 1.0, 1e-6)
            val ya = Axis(0.0, maxY * 1.12)
            return Triple(xa, ya, listOf(Series(ks.toDoubleArray(), ys.toDoubleArray(), color, SeriesStyle.BARS, hl)))
        }
        val (a, b) = when (d) {
            Dist.NORMAL -> (g("μ") - 4 * g("σ")) to (g("μ") + 4 * g("σ"))
            Dist.T -> (if (g("df") < 3) -6.0 else -4.5) to (if (g("df") < 3) 6.0 else 4.5)
            Dist.CHI2 -> 0.0 to max(8.0, g("df") + 5 * sqrt(2 * g("df")))
            else -> 0.0 to 5.0
        }
        val xs = DoubleArray(241) { a + (b - a) * it / 240 }
        val pdf: (Double) -> Double = when (d) {
            Dist.NORMAL -> { t -> Distributions.normalPd(t, g("σ"), g("μ")) }
            Dist.T -> { t -> Distributions.studentTPd(t, g("df")) }
            Dist.CHI2 -> { t -> Distributions.chiSquarePd(t, g("df")) }
            else -> { t -> Distributions.fPd(t, g("n₁"), g("n₂")) }
        }
        val ys = DoubleArray(xs.size) { runCatching { pdf(xs[it]) }.getOrDefault(Double.NaN) }
        val band = (b - a) / 120
        val hl: (Double) -> Boolean = when (f) {
            DistFn.PD -> { t -> abs(t - x!!) <= band }
            DistFn.CD -> { t -> t >= min(lo!!, hi!!) && t <= max(lo, hi) }
            DistFn.INV -> when (tail) {
                Tail.LEFT -> { t -> t <= value }
                Tail.RIGHT -> { t -> t >= value }
                Tail.CENTER -> (p["μ"] ?: 0.0).let { mu -> { t -> abs(t - mu) <= abs(value - mu) } }
            }
        }
        val finite = ys.filter { it.isFinite() }
        val rawTop = min(finite.maxOrNull() ?: 1.0, (finite.sorted().getOrNull((finite.size * 0.97).toInt()) ?: 1.0) * 1.6)
        val top = max(rawTop, 1e-6)
        return Triple(Axis(a, b), Axis(0.0, top * 1.12), listOf(Series(xs, ys, color, SeriesStyle.LINE, hl)))
    }
}

@Composable
fun DistScreen(state: DistState, wide: Boolean, modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    LaunchedEffect(Unit) { if (state.outcome == null && state.error == null) state.compute() }
    val accent = Palette.accent
    val inputs: @Composable (Modifier) -> Unit = { m ->
        Card(m) {
            SectionLabel(s.distribution)
            ChipRow(Modifier.padding(top = 8.dp)) { Dist.entries.forEach { d -> Chip(d.label, state.dist == d) { state.select(d) } } }
            Segmented(DistFn.entries.toList(), state.fn, { it.label },
                Modifier.fillMaxWidth().padding(top = 12.dp)) { state.select(it) }
            if (state.fn == DistFn.INV && !state.dist.discrete) {
                Segmented(state.dist.tails, state.tail, { when (it) { Tail.LEFT -> s.tailLeft; Tail.RIGHT -> s.tailRight; Tail.CENTER -> s.tailCenter } },
                    Modifier.fillMaxWidth().padding(top = 8.dp)) { state.select(it) }
            }
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (p in state.params()) {
                    val f = state.field(p)
                    FieldBox(f, state.active === f || (state.active == null && p == state.params().first()), { state.active = f },
                        Modifier.fillMaxWidth(), label = p, fontSize = 19.sp, alignEnd = true)
                }
            }
            Hint(s.distHint, Modifier.padding(top = 10.dp))
        }
    }
    val result: @Composable (Modifier) -> Unit = { m ->
        Card(m) {
            SectionLabel(s.result)
            AnimatedContent(state.outcome?.text to state.error, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "dist") { (text, err) ->
                Column(Modifier.fillMaxWidth().heightIn(min = 84.dp).padding(top = 8.dp), horizontalAlignment = Alignment.End) {
                    when {
                        err != null -> ErrorText(err)
                        text == null -> Hint(s.distEmpty)
                        else -> {
                            Text(state.outcome?.describe.orEmpty(), style = Type.mono, color = Palette.dim)
                            Text(text, style = Type.valueLarge.copy(fontSize = 34.sp, fontWeight = FontWeight.Medium), color = Palette.text)
                        }
                    }
                }
            }
            val plot = state.outcome?.plot
            if (plot != null) {
                val series = remember(plot, accent) { plot.third.map { Series(it.xs, it.ys, accent, it.style, it.highlight) } }
                Plot(plot.first, plot.second, series, Modifier.fillMaxWidth().height(220.dp).padding(top = 12.dp))
            }
        }
    }
    if (wide) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            inputs(Modifier.weight(1f).verticalScroll(rememberScrollState()))
            result(Modifier.weight(1f))
        }
    } else {
        Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            result(Modifier.fillMaxWidth())
            inputs(Modifier.fillMaxWidth())
        }
    }
}
