package com.zpyin.tools.plugin.axiom

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.zpyin.tools.plugin.axiom.edit.Cursor
import com.zpyin.tools.plugin.axiom.edit.DisplayMode
import com.zpyin.tools.plugin.axiom.edit.Editor
import com.zpyin.tools.plugin.axiom.edit.Format
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.edit.Kind
import com.zpyin.tools.plugin.axiom.edit.Row
import com.zpyin.tools.plugin.axiom.edit.Sym
import com.zpyin.tools.plugin.axiom.engine.Angle
import com.zpyin.tools.plugin.axiom.engine.Ast
import com.zpyin.tools.plugin.axiom.engine.BaseN
import com.zpyin.tools.plugin.axiom.engine.Bin
import com.zpyin.tools.plugin.axiom.engine.Call
import com.zpyin.tools.plugin.axiom.engine.Cplx
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.Eq
import com.zpyin.tools.plugin.axiom.engine.Evaluator
import com.zpyin.tools.plugin.axiom.engine.Lit
import com.zpyin.tools.plugin.axiom.engine.MathError
import com.zpyin.tools.plugin.axiom.engine.Num
import com.zpyin.tools.plugin.axiom.engine.NumberTheory
import com.zpyin.tools.plugin.axiom.engine.Ops
import com.zpyin.tools.plugin.axiom.engine.Pair2
import com.zpyin.tools.plugin.axiom.engine.Parser
import com.zpyin.tools.plugin.axiom.engine.PiQ
import com.zpyin.tools.plugin.axiom.engine.Post
import com.zpyin.tools.plugin.axiom.engine.Q
import com.zpyin.tools.plugin.axiom.engine.Radix
import com.zpyin.tools.plugin.axiom.engine.Rational
import com.zpyin.tools.plugin.axiom.engine.Real
import com.zpyin.tools.plugin.axiom.engine.Ref
import com.zpyin.tools.plugin.axiom.engine.SolveError
import com.zpyin.tools.plugin.axiom.engine.Solver
import com.zpyin.tools.plugin.axiom.engine.Surd
import com.zpyin.tools.plugin.axiom.engine.SyntaxError
import com.zpyin.tools.plugin.axiom.engine.Un
import com.zpyin.tools.plugin.axiom.engine.toDouble
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/** What a key does. */
sealed interface Action {
    data class Ins(val code: String) : Action
    data class Tpl(val kind: Kind) : Action
    data class Var(val name: String) : Action
    data class SetRadix(val radix: Radix?) : Action
    data class Eng(val step: Int) : Action
    data class Seq(val steps: List<Action>) : Action
    data object Equals : Action
    data object Solve : Action
    data object Clear : Action
    data object Delete : Action
    data object Left : Action
    data object Right : Action
    data object Undo : Action
    data object Redo : Action
    data object ToggleSD : Action
    data object Store : Action
    data object MPlus : Action
    data object MMinus : Action
    data object ClearVars : Action
    data object TogglePolar : Action
    data object ToggleComplex : Action
}

/** How the current result is rendered (S⇔D, mixed fraction, prime factors, or DMS). */
enum class ResultView { EXACT, MIXED, DECIMAL, FACTORS, DMS }

data class Settings(
    val angle: Angle = Angle.DEG,
    val mode: DisplayMode = DisplayMode.Norm(1),
    val complex: Boolean = false,
    val polar: Boolean = false,
)

/** A result line: optional label ("x₁ =") and the exact and decimal forms. */
class Line(val label: String?, val exact: Row, val decimal: Row)

/** A history line; [kind] is "" for the calculator, "M" / "V" for matrix / vector expressions. */
class HistoryItem(val input: String, val result: String, val kind: String = "", val id: Long = nextHistoryId.incrementAndGet())

private val nextHistoryId = AtomicLong(0L)

/**
 * Calculator logic behind the UI: the 2D editor with undo/redo, live preview, evaluation off the
 * main thread, expression-preserving continuation (instead of replacing with Ans), result
 * inspection (S⇔D, mixed fractions, prime factorisation, DMS), variables, history and settings.
 */
class CalcState(private val store: FileStore, private val scope: CoroutineScope) : InputTarget {
    val editor = Editor()
    var version by mutableIntStateOf(0)
        private set
    var lines by mutableStateOf<List<Line>>(emptyList())
        private set
    var preview by mutableStateOf<Row?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var note by mutableStateOf<String?>(null)
        private set
    var resultView by mutableStateOf(ResultView.EXACT)
        private set
    val decimal: Boolean get() = resultView == ResultView.DECIMAL
    var eng by mutableStateOf<Int?>(null)
        private set
    var settings by mutableStateOf(Settings())
        private set
    var radix by mutableStateOf<Radix?>(null)
        private set
    var storing by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    var varsVersion by mutableIntStateOf(0)
        private set
    val history = mutableStateListOf<HistoryItem>()

    val env = Env()
    internal var fresh = false
    private var lastValues: List<Num> = emptyList()
    private val undoStack = ArrayDeque<Pair<String, String>>()
    private val redoStack = ArrayDeque<Pair<String, String>>()
    private var batchingSeq = false

    val options get() = FormatOptions(settings.mode, settings.polar, settings.angle, eng)

    private val singleValue: Num? get() = if (radix == null && lines.size == 1) lastValues.singleOrNull() else null

    val canMixed: Boolean
        get() = (singleValue as? Q)?.let { Format.mixed(it.v) != null } == true

    val canFactor: Boolean
        get() {
            val q = (singleValue as? Q)?.v ?: return false
            if (!q.isInteger) return false
            val absNum = q.num.abs()
            return absNum >= BigInteger.TWO && absNum <= BigInteger.valueOf(NumberTheory.MAX_FACTOR_ABS)
        }

    val canDms: Boolean
        get() {
            val v = singleValue ?: return false
            if (v is Cplx || v is Pair2) return false
            return Format.dms(v.toDouble()) != null
        }

    /** Row to render for [line] under the active [resultView]. */
    fun displayRow(lineIndex: Int, line: Line): Row {
        if (lineIndex == 0 && lines.size == 1 && radix == null) {
            val v = lastValues.singleOrNull()
            when (resultView) {
                ResultView.MIXED -> (v as? Q)?.let { Format.mixed(it.v) }?.let { return it }
                ResultView.FACTORS -> (v as? Q)?.takeIf { it.v.isInteger }?.let {
                    runCatching { Format.factors(it.v.num.longValueExact()) }.getOrNull()
                }?.let { return it }
                ResultView.DMS -> if (v != null && v !is Cplx && v !is Pair2) {
                    Format.dms(v.toDouble())?.let { return it }
                }
                ResultView.DECIMAL -> return line.decimal
                ResultView.EXACT -> return line.exact
            }
        }
        return if (resultView == ResultView.DECIMAL) line.decimal else line.exact
    }

    /** Plain-text representation of the currently visible result (for clipboard copy). */
    fun currentResultText(): String? {
        if (lines.isEmpty()) return null
        return lines.mapIndexed { i, l ->
            (l.label?.let { "$it " } ?: "") + Format.text(displayRow(i, l))
        }.joinToString("   ")
    }

    fun toggleMixed() {
        if (!canMixed) return
        resultView = if (resultView == ResultView.MIXED) ResultView.EXACT else ResultView.MIXED
    }

    fun toggleFactors() {
        if (!canFactor) return
        resultView = if (resultView == ResultView.FACTORS) ResultView.EXACT else ResultView.FACTORS
    }

    fun toggleDms() {
        if (!canDms) return
        resultView = if (resultView == ResultView.DMS) ResultView.EXACT else ResultView.DMS
    }

    fun cycleAngle() {
        val next = Angle.entries[(settings.angle.ordinal + 1) % Angle.entries.size]
        update(settings.copy(angle = next))
    }

    fun showNote(text: String) {
        note = text
    }

    fun clearVar(name: String) {
        env.vars.remove(name)
        varsVersion++
        saveVars()
    }

    suspend fun load() {
        val s = store.read("settings")
        val h = store.read("history")
        val v = store.read("vars")
        // The expression being typed when the plugin was closed, with its cursor.
        store.read("draft")?.let { d ->
            val enc = d.substringBefore('\n')
            if (enc.isNotEmpty() && editor.isEmpty) {
                editor.load(Editor.decode(enc))
                editor.restoreCursor(d.substringAfter('\n', ""))
                version++
            }
        }
        s?.let { settings = decodeSettings(it) }
        h?.lineSequence()?.filter { '\t' in it }?.forEach { l ->
            val p = l.split('\t')
            history += HistoryItem(p[0], p[1], p.getOrElse(2) { "" })
        }
        v?.lineSequence()?.forEach { l ->
            val name = l.substringBefore('=', "")
            decodeNum(l.substringAfter('=', ""))?.let { if (name.isNotEmpty()) env.vars[name] = it }
        }
        varsVersion++
        applySettings()
    }

    fun update(s: Settings) {
        settings = s
        applySettings()
        refreshLines()
        if (!fresh && !editor.isEmpty) schedulePreview()
        save("settings", "${s.angle.name}\n${encodeMode(s.mode)}\n${s.complex}\n${s.polar}")
    }

    private fun applySettings() {
        env.angle = settings.angle
        env.complex = settings.complex
    }

    private fun edited() {
        version++
        error = null
        note = null
        saveDraft()
        schedulePreview()
    }

    private fun recordUndo() {
        if (batchingSeq) return
        val snap = Editor.encode(editor.root) to editor.cursorPath()
        if (undoStack.lastOrNull() == snap) return
        undoStack.addLast(snap)
        while (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        redoStack.clear()
        syncUndoFlags()
    }

    private fun syncUndoFlags() {
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
    }

    fun undo() {
        if (busy || undoStack.isEmpty()) return
        redoStack.addLast(Editor.encode(editor.root) to editor.cursorPath())
        val (enc, path) = undoStack.removeLast()
        editor.load(Editor.decode(enc))
        editor.restoreCursor(path)
        fresh = false
        syncUndoFlags()
        edited()
    }

    fun redo() {
        if (busy || redoStack.isEmpty()) return
        undoStack.addLast(Editor.encode(editor.root) to editor.cursorPath())
        val (enc, path) = redoStack.removeLast()
        editor.load(Editor.decode(enc))
        editor.restoreCursor(path)
        fresh = false
        syncUndoFlags()
        edited()
    }

    private var draftJob: Job? = null
    private var draftDirty = false
    private var previewJob: Job? = null

    /** Debounced real-time result preview while editing (silent on incomplete/invalid expressions). */
    private fun schedulePreview() {
        previewJob?.cancel()
        if (fresh || editor.isEmpty) {
            preview = null
            return
        }
        val (text, _) = editor.serialize()
        if (text.isBlank() || '=' in text || "Rand" in text || "RanInt" in text || "Pol(" in text || "Rec(" in text) {
            preview = null
            return
        }
        val expectedVersion = version
        val r = radix
        val snapOptions = options
        val baseEnv = env.snapshot()
        previewJob = scope.launch {
            delay(120)
            val row = withContext(Dispatchers.Default) {
                val evalEnv = baseEnv.snapshot(cancelled = { !isActive })
                try {
                    if (r != null) {
                        val v = BaseN.eval(text, r, evalEnv)
                        Row().also { it.insert(0, Sym(BaseN.format(v, r))) }
                    } else {
                        val ast = Parser(text).parse()
                        if (ast is Eq) null
                        else Format.row(Evaluator(evalEnv).eval(ast), snapOptions, false)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    null
                }
            }
            if (!fresh && version == expectedVersion) preview = row
        }
    }

    /** Saves the expression and cursor shortly after the last edit, so closing the plugin loses nothing. */
    private fun saveDraft() {
        draftDirty = true
        draftJob?.cancel()
        draftJob = scope.launch {
            delay(400)
            draftDirty = false
            save("draft", Editor.encode(editor.root) + "\n" + editor.cursorPath())
        }
    }

    /** Immediately persists any unsaved draft edit (called on pause / close). */
    fun flushDraft() {
        if (!draftDirty) return
        draftDirty = false
        draftJob?.cancel()
        save("draft", Editor.encode(editor.root) + "\n" + editor.cursorPath())
    }

    fun tap(c: Cursor) {
        editor.cursor = c
        fresh = false
        edited()
    }

    fun recall(item: HistoryItem) {
        recordUndo()
        editor.load(Editor.decode(item.input))
        fresh = false
        edited()
    }

    /** Inserts a plain number (from Units / Constants / History) at the cursor. */
    fun insertNumber(s: String) {
        recordUndo()
        startNewIfFresh()
        editor.insertRow(Field.rowOf(s))
        edited()
    }

    /** Adds a line from another mode (matrix / vector) to the shared history. */
    fun addHistory(item: HistoryItem) {
        history.add(0, item)
        while (history.size > 200) history.removeAt(history.size - 1)
        saveHistory()
    }

    private fun saveHistory() = save("history", history.joinToString("\n") { it.input + "\t" + it.result + "\t" + it.kind })

    fun clearHistory() {
        history.clear()
        save("history", "")
    }

    override fun act(a: Action) {
        if (busy) return
        if (storing && a !is Action.Var) storing = false
        when (a) {
            is Action.Seq -> {
                if (a.steps.isEmpty()) return
                recordUndo()
                val prev = batchingSeq
                batchingSeq = true
                try {
                    a.steps.forEach(::act)
                } finally {
                    batchingSeq = prev
                }
                return
            }
            is Action.Ins -> {
                recordUndo()
                if (a.code in CONTINUES) continueWithOp(a.code) else startNewIfFresh()
                editor.insert(a.code)
            }
            is Action.Tpl -> {
                recordUndo()
                when {
                    fresh && a.kind == Kind.FRAC -> {
                        preparePreviousExprForContinuation(forFrac = true, nextBp = 100, isPostfixOrPow = false)
                        editor.wrapRootAsFractionNumerator()
                    }
                    fresh && a.kind == Kind.POW -> {
                        preparePreviousExprForContinuation(forFrac = false, nextBp = 40, isPostfixOrPow = true)
                        editor.insertStruct(Kind.POW)
                    }
                    else -> {
                        startNewIfFresh()
                        editor.insertStruct(a.kind)
                    }
                }
            }
            is Action.Var -> {
                if (storing) {
                    storing = false
                    val v = lastValues.firstOrNull() ?: env["Ans"]
                    env.vars[a.name] = v
                    varsVersion++
                    note = "→ ${a.name}"
                    saveVars()
                    return
                }
                recordUndo()
                startNewIfFresh()
                editor.insert(a.name)
            }
            is Action.SetRadix -> {
                if (!editor.isEmpty) recordUndo()
                radix = a.radix
                editor.clear()
                lines = emptyList()
                preview = null
                fresh = false
            }
            is Action.Eng -> {
                if (lines.isEmpty()) return
                eng = (eng ?: 0) + a.step
                resultView = ResultView.DECIMAL
                refreshLines()
                return
            }
            Action.Equals -> {
                val hasRandom = editor.serialize().first.let { "Rand" in it || "RanInt" in it }
                if (fresh && radix == null && lines.isNotEmpty() && error == null && !hasRandom) {
                    resultView = if (resultView == ResultView.DECIMAL) ResultView.EXACT else ResultView.DECIMAL
                    return
                }
                return evaluate(solve = false)
            }
            Action.Solve -> return evaluate(solve = true)
            Action.Undo -> {
                undo()
                return
            }
            Action.Redo -> {
                redo()
                return
            }
            Action.Clear -> {
                if (!editor.isEmpty) recordUndo()
                editor.clear()
                lines = emptyList()
                preview = null
                note = null
                resultView = ResultView.EXACT
                fresh = false
            }
            Action.Delete -> {
                if (!editor.isEmpty) recordUndo()
                fresh = false
                editor.delete()
            }
            Action.Left -> {
                fresh = false
                editor.left()
            }
            Action.Right -> {
                fresh = false
                editor.right()
            }
            Action.ToggleSD -> {
                resultView = if (resultView == ResultView.DECIMAL) ResultView.EXACT else ResultView.DECIMAL
                return
            }
            Action.Store -> {
                storing = true
                return
            }
            Action.MPlus, Action.MMinus -> {
                val add = a == Action.MPlus
                if (!editor.isEmpty && !fresh) {
                    evaluate(solve = false) { v -> addToM(v, add) }
                } else addToM(lastValues.firstOrNull() ?: env["Ans"], add)
                return
            }
            Action.TogglePolar -> {
                update(settings.copy(polar = !settings.polar))
                return
            }
            Action.ToggleComplex -> {
                update(settings.copy(complex = !settings.complex))
                return
            }
            Action.ClearVars -> {
                env.vars.clear()
                varsVersion++
                note = "Variables cleared"
                saveVars()
                return
            }
        }
        edited()
    }

    private fun addToM(v: Num, add: Boolean) {
        try {
            val ops = Ops(env.complex)
            env.vars["M"] = if (add) ops.add(env["M"], v) else ops.sub(env["M"], v)
            varsVersion++
            note = if (add) "M+" else "M−"
            saveVars()
        } catch (_: MathError) {
            error = "Math ERROR"
        }
    }

    /** Starts a clean expression when typing a new operand/function right after "=". */
    private fun startNewIfFresh() {
        if (!fresh) return
        fresh = false
        editor.clear()
    }

    /**
     * Continues from the evaluated expression when pressing an operator right after "=":
     * keeps the previous expression intact (never replaces it with Ans), adding parentheses only
     * when required to preserve mathematical precedence.
     */
    private fun continueWithOp(code: String) {
        if (!fresh) return
        val isPostfix = code in Parser.POSTFIX
        val nextBp = if (isPostfix) 50 else Parser.infixPrecedence(code) ?: 100
        preparePreviousExprForContinuation(forFrac = false, nextBp = nextBp, isPostfixOrPow = isPostfix)
    }

    private fun preparePreviousExprForContinuation(forFrac: Boolean, nextBp: Int, isPostfixOrPow: Boolean) {
        if (!fresh) return
        fresh = false
        val r = radix?.radix ?: 10
        val ast = if (editor.isEmpty) null else runCatching { Parser(editor.serialize().first, r).parse() }.getOrNull()
        if (ast == null || ast is Eq) {
            // No reusable expression (e.g. after a linear-system dialog or SOLVE equation): insert the result value directly.
            editor.clear()
            val fallback = lines.firstOrNull()?.exact
            if (fallback != null && fallback.items.isNotEmpty()) {
                editor.load(fallback)
                if (!forFrac) {
                    val fAst = runCatching { Parser(editor.serialize().first, r).parse() }.getOrNull()
                    if (fAst != null && needsParens(fAst, nextBp, isPostfixOrPow)) editor.wrapRootInParens()
                }
            }
            return
        }
        if (forFrac) {
            editor.moveToEnd()
        } else if (needsParens(ast, nextBp, isPostfixOrPow)) {
            editor.wrapRootInParens()
        } else {
            editor.moveToEnd()
        }
    }

    private fun needsParens(ast: Ast, nextBp: Int, isPostfixOrPow: Boolean): Boolean {
        if (isPostfixOrPow) {
            // Postfix and ^ bind tighter than unary minus (-5² = -25) and ^ is right-associative (2^3^2 = 2^9).
            return ast is Bin || ast is Un || ast is Post || (ast is Call && ast.name == "frac")
        }
        val rootBp = when (ast) {
            is Eq -> 1
            is Bin -> Parser.infixPrecedence(ast.op) ?: 10
            is Un -> 35
            is Post -> 50
            is Lit, is Ref, is Call -> 100
        }
        return rootBp < nextBp
    }

    private fun evaluate(solve: Boolean, then: ((Num) -> Unit)? = null) {
        if (editor.isEmpty) return
        previewJob?.cancel()
        preview = null
        val (text, pos) = editor.serialize()
        val input = Editor.encode(editor.root)
        val r = radix
        val snapOptions = options
        val baseEnv = env.snapshot()
        busy = true
        scope.launch {
            val outcome = try {
                withContext(Dispatchers.Default) {
                    val evalEnv = baseEnv.snapshot(cancelled = { !isActive })
                    try {
                        when {
                            r != null -> {
                                val v = BaseN.eval(text, r, evalEnv)
                                Result.success(
                                    (listOf(baseLine(v, r)) + Radix.entries.filter { it != r }.map { baseLine(v, it, it.label) }) to
                                        (listOf<Num>(Q(v.toLong())) to evalEnv),
                                )
                            }
                            solve -> {
                                val ast = Parser(text).parse()
                                val ev = Evaluator(evalEnv)
                                val guess = runCatching { evalEnv["x"].toDouble() }.getOrDefault(0.0)
                                val sol = Solver(ev).solve(ast, guess)
                                val many = sol.roots.size > 1
                                val ls = sol.roots.mapIndexed { i, root ->
                                    Line(
                                        if (many) "x${SUB[i + 1]} =" else "x =",
                                        Format.root(root, snapOptions, false),
                                        Format.root(root, snapOptions, decimal = true, ensureDecimalPoint = true),
                                    )
                                }.toMutableList()
                                sol.residual?.let { res ->
                                    val o = Format.row(Real(res), snapOptions, true)
                                    ls += Line("L−R =", o, o)
                                }
                                Result.success(ls to (sol.roots.map { it.value } to evalEnv))
                            }
                            else -> {
                                val ast = Parser(text).parse()
                                val v = Evaluator(evalEnv).eval(ast)
                                Result.success(listOf(line(v, optionsOverride = snapOptions)) to (listOf(v) to evalEnv))
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: SyntaxError) {
                        Result.failure(e)
                    } catch (e: SolveError) {
                        Result.failure(e)
                    } catch (_: ArithmeticException) {
                        Result.failure(MathError())
                    } catch (e: RuntimeException) {
                        Result.failure(if (e is MathError) e else MathError())
                    } catch (_: StackOverflowError) {
                        Result.failure(MathError("Stack ERROR"))
                    }
                }
            } finally {
                busy = false
            }
            outcome.onSuccess { (ls, payload) ->
                val (values, evalEnv) = payload
                env.vars["PreAns"] = env["Ans"]
                val first = values.firstOrNull()
                if (first is Pair2) {
                    // Propagate Pol/Rec side effects on x and y back to the main environment.
                    evalEnv.vars["x"]?.let { env.vars["x"] = it }
                    evalEnv.vars["y"]?.let { env.vars["y"] = it }
                } else if (first != null) {
                    env.vars["Ans"] = first
                }
                if (solve && first != null) env.vars["x"] = first
                varsVersion++
                lastValues = values
                eng = null
                resultView = ResultView.EXACT
                lines = ls
                preview = null
                note = null
                fresh = true
                val resultText = ls.joinToString("   ") { (it.label?.let { l -> "$l " } ?: "") + Format.text(it.exact) }
                addHistory(HistoryItem(input, resultText))
                saveVars()
                first?.let { then?.invoke(it) }
            }.onFailure { e ->
                error = e.message
                if (e is SyntaxError && pos.isNotEmpty()) editor.cursor = pos[e.pos.coerceIn(0, pos.size - 1)]
                lines = emptyList()
                preview = null
            }
            version++
        }
    }

    /** Solves the n×n system given as rows of coefficient texts (the last column is the constant). */
    fun solveSystem(cells: List<List<String>>) {
        if (busy) return
        previewJob?.cancel()
        preview = null
        val baseEnv = env.snapshot()
        busy = true
        scope.launch {
            val result = try {
                withContext(Dispatchers.Default) {
                    val evalEnv = baseEnv.snapshot(cancelled = { !isActive })
                    try {
                        val ev = Evaluator(evalEnv)
                        val nums = cells.map { row -> row.map { ev.eval(Parser(it.ifBlank { "0" }).parse()) } }
                        Result.success(Solver(ev).linear(nums.map { it.dropLast(1) }, nums.map { it.last() }))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: RuntimeException) {
                        Result.failure(e)
                    }
                }
            } finally {
                busy = false
            }
            result.onSuccess { vs ->
                lines = vs.mapIndexed { i, v -> line(v, "${"xyzt"[i]} =") }
                lastValues = vs
                env.vars["Ans"] = vs.first()
                varsVersion++
                resultView = ResultView.EXACT
                fresh = true
                error = null
                addHistory(HistoryItem(Editor.encode(Row()), lines.joinToString("   ") { "${it.label} ${Format.text(it.exact)}" }))
                saveVars()
            }.onFailure { e ->
                error = when (e) {
                    is SolveError, is MathError -> e.message
                    is SyntaxError -> "Syntax ERROR"
                    else -> "Math ERROR"
                }
            }
            version++
        }
    }

    private fun refreshLines() {
        if (lines.isEmpty() || radix != null || lastValues.size != lines.size) return
        lines = lines.mapIndexed { i, l -> line(lastValues[i], l.label) }
    }

    private fun line(v: Num, label: String? = null, optionsOverride: FormatOptions = options) =
        Line(label, Format.row(v, optionsOverride, false), Format.row(v, optionsOverride, decimal = true, ensureDecimalPoint = true))

    private fun baseLine(v: Int, r: Radix, label: String? = null): Line {
        val row = Row().also { it.insert(0, Sym(BaseN.format(v, r))) }
        return Line(label, row, row)
    }

    // ---------------------------------------------------------------- persistence

    private fun save(name: String, text: String) = store.write(name, text)

    private fun saveVars() = save("vars", env.vars.entries.joinToString("\n") { "${it.key}=${encodeNum(it.value)}" })

    private fun encodeMode(m: DisplayMode) = when (m) {
        is DisplayMode.Norm -> "N${m.n}"
        is DisplayMode.Fix -> "F${m.n}"
        is DisplayMode.Sci -> "S${m.n}"
    }

    private fun decodeSettings(s: String): Settings {
        val l = s.lines()
        val m = l.getOrNull(1).orEmpty()
        val n = m.drop(1).toIntOrNull() ?: 1
        return Settings(
            angle = Angle.entries.firstOrNull { it.name == l.getOrNull(0) } ?: Angle.DEG,
            mode = when (m.firstOrNull()) {
                'F' -> DisplayMode.Fix(n)
                'S' -> DisplayMode.Sci(n)
                else -> DisplayMode.Norm(n)
            },
            complex = l.getOrNull(2) == "true",
            polar = l.getOrNull(3) == "true",
        )
    }

    private fun encodeNum(n: Num): String = when (n) {
        is Q -> "Q${n.v}"
        is Surd -> "S${n.a},${n.b},${n.r}"
        is PiQ -> "P${n.c}"
        is Real -> "R${n.v}"
        is Cplx -> "C${n.re},${n.im}"
        is Pair2 -> "Q0"
    }

    private fun decodeNum(s: String): Num? = try {
        fun rat(t: String) = t.split('/').let { Rational.of(BigInteger(it[0]), if (it.size > 1) BigInteger(it[1]) else BigInteger.ONE) }
        val body = s.drop(1)
        when (s.firstOrNull()) {
            'Q' -> Q(rat(body))
            'S' -> body.split(',').let { Surd(rat(it[0]), rat(it[1]), BigInteger(it[2])) }
            'P' -> PiQ(rat(body))
            'R' -> body.toDouble().takeIf { it.isFinite() }?.let(::Real)
            'C' -> body.split(',').let {
                val re = it[0].toDouble()
                val im = it[1].toDouble()
                if (re.isFinite() && im.isFinite()) Cplx(re, im) else null
            }
            else -> null
        }
    } catch (_: RuntimeException) {
        null
    }

    private companion object {
        /** Keys that, right after "=", continue directly on the previous expression (without turning into Ans). */
        val CONTINUES = setOf("+", "−", "×", "÷", "²", "³", "⁻¹", "!", "%", "nPr", "nCr", "∠", "and", "or", "xor", "xnor")
        const val SUB = "₀₁₂₃₄₅₆₇₈₉"
        const val MAX_UNDO = 60
    }
}
