package com.zpyin.tools.plugin.axiom

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.zpyin.tools.plugin.axiom.modes.CalcDisplay
import com.zpyin.tools.plugin.axiom.modes.DistScreen
import com.zpyin.tools.plugin.axiom.modes.DistState
import com.zpyin.tools.plugin.axiom.modes.GraphScreen
import com.zpyin.tools.plugin.axiom.modes.GraphState
import com.zpyin.tools.plugin.axiom.modes.HistoryPanel
import com.zpyin.tools.plugin.axiom.modes.LinearScreen
import com.zpyin.tools.plugin.axiom.modes.LinearState
import com.zpyin.tools.plugin.axiom.modes.Mode
import com.zpyin.tools.plugin.axiom.modes.SheetScreen
import com.zpyin.tools.plugin.axiom.modes.SheetState
import com.zpyin.tools.plugin.axiom.modes.StatsScreen
import com.zpyin.tools.plugin.axiom.modes.StatsState
import com.zpyin.tools.plugin.axiom.modes.TableScreen
import com.zpyin.tools.plugin.axiom.modes.TableState
import com.zpyin.tools.plugin.axiom.modes.UnitsScreen
import com.zpyin.tools.plugin.axiom.modes.UnitsState
import com.zpyin.tools.plugin.axiom.ui.AxIcons
import com.zpyin.tools.plugin.axiom.ui.AxiomTheme
import com.zpyin.tools.plugin.axiom.ui.Keyboard
import com.zpyin.tools.plugin.axiom.ui.Palette
import com.zpyin.tools.plugin.axiom.ui.RoundIcon
import com.zpyin.tools.plugin.axiom.ui.SettingsDialog
import com.zpyin.tools.plugin.axiom.ui.SystemDialog
import com.zpyin.tools.plugin.axiom.ui.Tab
import com.zpyin.tools.plugin.axiom.ui.Type
import com.zpyin.tools.plugin.axiom.ui.VariablesDialog
import com.zpyin.tools.plugin.axiom.ui.pressable
import com.zpyin.tools.sdk.PluginHost
import com.zpyin.tools.sdk.ToolPlugin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Axiom: a scientific calculator with a natural (textbook) display, exact results, calculus, SOLVE,
 * complex numbers, Base-N, matrices, vectors, statistics, distributions, function tables, units and
 * constants, and a small spreadsheet.
 */
class AxiomPlugin : ToolPlugin {
    @Composable
    override fun Content(host: PluginHost) {
        val res = host.pluginResources
        val strings = remember(res) { Strings(res) }
        val app = remember(host) { AppState(host.storageDir, host.scope) }
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(app) { app.load() }
        DisposableEffect(app, lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_PAUSE) app.flush()
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                app.flush()
            }
        }
        AxiomRoot(app, strings, onClose = host::close)
    }
}

/** The whole UI; [dark] follows the system unless given (screenshots). */
@Composable
internal fun AxiomRoot(app: AppState, strings: Strings, dark: Boolean = isSystemInDarkTheme(), onClose: () -> Unit) {
    AxiomTheme(dark) {
        CompositionLocalProvider(LocalStrings provides strings) {
            AxiomApp(app, onClose)
        }
    }
}

/** Every mode's state; all of it lives as long as the plugin screen. */
class AppState(val dir: File, scope: CoroutineScope) {
    private val store = FileStore(dir, scope)
    val calc = CalcState(store, scope)
    private val env = { calc.env }
    val graph = GraphState(store, scope, env)
    val linear = LinearState(store, scope, env)
    val stats = StatsState(store, scope, env)
    val dist = DistState(store, scope, env)
    val table = TableState(store, scope, env)
    val units = UnitsState(scope, env)
    val sheet = SheetState(store, scope, env)
    var mode by mutableStateOf(Mode.CALC)
        private set
    val tabs = mutableStateMapOf<Mode, Tab>()

    init {
        linear.onHistory = calc::addHistory
    }

    suspend fun load() {
        // Handwriting was removed; drop the samples file an older version may have left behind.
        withContext(Dispatchers.IO) { File(dir, "ink-samples.txt").delete() }
        calc.load()
        graph.load()
        linear.load()
        stats.load()
        table.load()
        sheet.load()
        dist.load()
    }

    /** Commits pending edits so pausing or closing never loses typed input. */
    fun flush() {
        calc.flushDraft()
        sheet.commit()
    }

    fun target(): InputTarget = when (mode) {
        Mode.CALC -> calc
        Mode.GRAPH -> graph.target()
        Mode.MATRIX -> linear.target(vector = false)
        Mode.VECTOR -> linear.target(vector = true)
        Mode.STATS -> stats.target()
        Mode.DIST -> dist.target()
        Mode.TABLE -> table.target()
        Mode.UNITS -> units.target()
        Mode.SHEET -> sheet.target()
    }

    fun select(m: Mode) {
        if (m == mode) return
        if (mode == Mode.SHEET) sheet.commit()
        linear.active = null
        mode = m
        refresh()
    }

    /** Brings the visible mode up to date with the angle unit and the variables, which other modes can change. */
    fun refresh() {
        linear.invalidate()
        when (mode) {
            Mode.GRAPH -> graph.scheduleCompute(0)
            Mode.STATS -> stats.recompute()
            Mode.DIST -> dist.compute()
            Mode.UNITS -> units.compute()
            Mode.SHEET -> sheet.recalc()
            Mode.TABLE -> table.refresh()
            Mode.CALC, Mode.MATRIX, Mode.VECTOR -> Unit // computed on "="
        }
    }

    /** Tapping a history line reopens it where it was computed. */
    fun recall(item: HistoryItem) {
        when (item.kind) {
            "M", "V" -> {
                select(if (item.kind == "V") Mode.VECTOR else Mode.MATRIX)
                linear.recall(item.input, vector = item.kind == "V")
            }
            else -> calc.recall(item)
        }
    }

    fun insertIntoCalc(number: String) {
        select(Mode.CALC)
        calc.insertNumber(number)
    }
}

@Composable
private fun AxiomApp(app: AppState, onClose: () -> Unit) {
    var settingsOpen by remember { mutableStateOf(false) }
    var varsOpen by remember { mutableStateOf(false) }
    var showHistoryOnPhone by remember { mutableStateOf(false) }
    var keyboardVisible by remember { mutableStateOf(true) }
    var system by remember { mutableIntStateOf(0) }
    BoxWithConstraints(Modifier.fillMaxSize().background(Palette.bg)) {
        val width = maxWidth
        val landscape = width > maxHeight && width >= 720.dp
        val phone = width < 600.dp
        val keys: @Composable (Modifier) -> Unit = { m ->
            Keys(app, m, onBeforeAction = { if (showHistoryOnPhone) showHistoryOnPhone = false }) { system = it }
        }
        if (landscape) {
            Row(Modifier.fillMaxSize().safeDrawingPadding()) {
                Rail(app, onClose)
                val contentWidth = (width - 88.dp) * 0.6f
                Column(Modifier.weight(1.5f).fillMaxHeight().padding(top = 16.dp, bottom = 16.dp, end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Header(app, compact = false, onVars = { varsOpen = true }, onSettings = { settingsOpen = true })
                    ModeContent(app, wide = contentWidth >= 700.dp, phoneHistory = false, onRecallDone = {}, Modifier.weight(1f).fillMaxWidth())
                }
                keys(Modifier.weight(1f).fillMaxHeight().padding(16.dp))
            }
        } else {
            val hPad = if (phone) 10.dp else 16.dp
            val vPad = if (phone) 4.dp else 8.dp
            val gap = if (phone) 6.dp else 12.dp
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = hPad, vertical = vPad),
                verticalArrangement = Arrangement.spacedBy(gap)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RoundIcon(AxIcons.close, LocalStrings.current.close, size = if (phone) 40.dp else 48.dp, onClick = onClose)
                    Header(
                        app = app,
                        compact = phone,
                        onHistory = if (phone && app.mode == Mode.CALC) ({ showHistoryOnPhone = !showHistoryOnPhone }) else null,
                        historyActive = showHistoryOnPhone,
                        onToggleKeyboard = if (phone) ({ keyboardVisible = !keyboardVisible }) else null,
                        keyboardActive = keyboardVisible,
                        onVars = { varsOpen = true },
                        onSettings = { settingsOpen = true },
                        modifier = Modifier.weight(1f),
                    )
                }
                ModeStrip(app, compact = phone)
                val contentWeight = when {
                    !keyboardVisible && phone -> 1f
                    phone && app.mode == Mode.CALC -> 0.80f
                    phone -> 1.0f
                    app.mode == Mode.CALC -> 0.8f
                    else -> 1f
                }
                val keysWeight = if (phone) (if (app.mode == Mode.CALC) 1.44f else 1.20f) else 1.15f
                ModeContent(
                    app = app,
                    wide = width >= 640.dp,
                    phoneHistory = phone && showHistoryOnPhone,
                    onRecallDone = { showHistoryOnPhone = false },
                    modifier = Modifier.weight(contentWeight).fillMaxWidth(),
                )
                if (!phone || keyboardVisible) {
                    keys(Modifier.weight(keysWeight).fillMaxWidth())
                }
            }
        }
    }
    if (settingsOpen) SettingsDialog(app.calc.settings, { app.calc.update(it); app.refresh() }) { settingsOpen = false }
    if (varsOpen) VariablesDialog(app.calc, onInsert = { name -> app.target().act(Action.Var(name)) }) { varsOpen = false; app.refresh() }
    if (system > 0) SystemDialog(system, app.calc.systemCells(system), app.calc::solveSystem) { system = 0 }
}

@Composable
private fun Keys(app: AppState, modifier: Modifier, onBeforeAction: () -> Unit = {}, system: (Int) -> Unit) {
    val mode = app.mode
    val calc = app.calc
    Keyboard(
        tabs = mode.tabs, tab = app.tabs[mode] ?: mode.tabs.first(), onTab = { app.tabs[mode] = it },
        radix = if (mode == Mode.CALC) calc.radix else null,
        complexOn = calc.settings.complex, polar = calc.settings.polar,
        onAction = { onBeforeAction(); app.target().act(it) }, system = system, modifier = modifier, enter = mode.enter,
    )
}

@Composable
private fun Header(
    app: AppState,
    compact: Boolean,
    onHistory: (() -> Unit)? = null,
    historyActive: Boolean = false,
    onToggleKeyboard: (() -> Unit)? = null,
    keyboardActive: Boolean = true,
    onVars: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val s = LocalStrings.current
    val btnSize = if (compact) 40.dp else 48.dp
    Row(modifier.fillMaxWidth().height(if (compact) 40.dp else 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(s.modeName(app.mode), style = Type.title.copy(fontSize = if (compact) 20.sp else 24.sp), color = Palette.text,
            modifier = Modifier.padding(start = 6.dp).weight(1f), maxLines = 1)
        if (onHistory != null) {
            RoundIcon(
                AxIcons.history, s.history, size = btnSize,
                tint = if (historyActive) Palette.accentLight else Palette.dim,
                background = if (historyActive) Palette.accentSoft else Color.Transparent,
                onClick = onHistory,
            )
        }
        if (onToggleKeyboard != null) {
            RoundIcon(
                AxIcons.keyboard, s.toggleKeyboard, size = btnSize,
                tint = if (!keyboardActive) Palette.accentLight else Palette.dim,
                background = if (!keyboardActive) Palette.accentSoft else Color.Transparent,
                onClick = onToggleKeyboard,
            )
        }
        RoundIcon(AxIcons.vars, s.variables, size = btnSize, onClick = onVars)
        RoundIcon(AxIcons.settings, s.settings, size = btnSize, onClick = onSettings)
    }
}

/** Landscape navigation: icon + label per mode, the selected one on a tinted pill. */
@Composable
private fun Rail(app: AppState, onClose: () -> Unit) {
    val s = LocalStrings.current
    Column(
        Modifier.width(88.dp).fillMaxHeight().padding(vertical = 12.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RoundIcon(AxIcons.close, s.close, onClick = onClose)
        Spacer(Modifier.height(12.dp))
        for (m in Mode.entries) RailItem(m, app.mode == m, s.modeShort(m)) { app.select(m) }
    }
}

@Composable
private fun RailItem(m: Mode, selected: Boolean, label: String, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Column(
        Modifier.width(80.dp).clip(RoundedCornerShape(16.dp)).clickable(source, null, role = Role.Tab, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier.pressable(source, 0.92f).width(56.dp).height(32.dp).clip(RoundedCornerShape(50))
                .background(if (selected) Palette.accentSoft else Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Icon(m.icon, null, tint = if (selected) Palette.accentLight else Palette.dim, modifier = Modifier.size(22.dp))
        }
        Text(label, style = Type.small.copy(fontSize = 11.sp), color = if (selected) Palette.text else Palette.dim, maxLines = 1)
    }
}

/** Portrait navigation: a scrolling strip of mode pills. */
@Composable
private fun ModeStrip(app: AppState, compact: Boolean = false) {
    val s = LocalStrings.current
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp)) {
        for (m in Mode.entries) {
            val on = app.mode == m
            val source = remember { MutableInteractionSource() }
            // The last mode reopens on start and history can switch modes: keep the current one in view.
            val view = remember { BringIntoViewRequester() }
            LaunchedEffect(on) { if (on) view.bringIntoView() }
            Row(
                Modifier.bringIntoViewRequester(view).pressable(source).height(if (compact) 34.dp else 40.dp).clip(RoundedCornerShape(50))
                    .background(if (on) Palette.accentSoft else Palette.func)
                    .clickable(source, null, role = Role.Tab) { app.select(m) }
                    .padding(horizontal = if (compact) 11.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 8.dp),
            ) {
                Icon(m.icon, null, tint = if (on) Palette.accentLight else Palette.dim, modifier = Modifier.size(if (compact) 16.dp else 18.dp))
                Text(s.modeShort(m), style = if (compact) Type.small else Type.label, color = if (on) Palette.accentLight else Palette.dim)
            }
        }
    }
}

@Composable
private fun ModeContent(app: AppState, wide: Boolean, phoneHistory: Boolean, onRecallDone: () -> Unit, modifier: Modifier) {
    val options = app.calc.options
    Crossfade(app.mode, modifier, animationSpec = tween(180), label = "mode") { mode ->
        val m = Modifier.fillMaxSize()
        when (mode) {
            Mode.CALC -> CalcContent(app, wide, phoneHistory, onRecallDone, m)
            Mode.GRAPH -> GraphScreen(app.graph, options, wide, m, onAngle = { app.calc.cycleAngle(); app.refresh() })
            Mode.MATRIX -> LinearScreen(app.linear, vector = false, options, wide, m)
            Mode.VECTOR -> LinearScreen(app.linear, vector = true, options, wide, m)
            Mode.STATS -> StatsScreen(app.stats, options, wide, m)
            Mode.DIST -> DistScreen(app.dist, wide, m)
            Mode.TABLE -> TableScreen(app.table, options, wide, m)
            Mode.UNITS -> UnitsScreen(app.units, options, app::insertIntoCalc, m)
            Mode.SHEET -> SheetScreen(app.sheet, options, m)
        }
    }
}

@Composable
private fun CalcContent(app: AppState, wide: Boolean, phoneHistory: Boolean, onRecallDone: () -> Unit, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val height = maxHeight
        val tall = height >= 420.dp
        val recall: (HistoryItem) -> Unit = { item -> app.recall(item); onRecallDone() }
        when {
            phoneHistory -> HistoryPanel(app.calc, recall, Modifier.fillMaxSize())
            wide && !tall -> Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CalcDisplay(app.calc, Modifier.weight(1.4f).fillMaxHeight(), compact = true)
                HistoryPanel(app.calc, recall, Modifier.weight(1f).fillMaxHeight())
            }
            !tall -> CalcDisplay(app.calc, Modifier.fillMaxSize(), compact = height < 340.dp)
            else -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                CalcDisplay(app.calc, Modifier.fillMaxWidth().weight(1.3f), compact = height < 500.dp)
                HistoryPanel(app.calc, recall, Modifier.fillMaxWidth().weight(0.85f))
            }
        }
    }
}
