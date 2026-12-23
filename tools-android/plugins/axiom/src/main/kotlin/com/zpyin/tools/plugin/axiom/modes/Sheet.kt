package com.zpyin.tools.plugin.axiom.modes

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.unit.sp
import com.zpyin.tools.plugin.axiom.Field
import com.zpyin.tools.plugin.axiom.FileStore
import com.zpyin.tools.plugin.axiom.InputTarget
import com.zpyin.tools.plugin.axiom.LocalStrings
import com.zpyin.tools.plugin.axiom.edit.Editor
import com.zpyin.tools.plugin.axiom.edit.Format
import com.zpyin.tools.plugin.axiom.edit.FormatOptions
import com.zpyin.tools.plugin.axiom.edit.Grid
import com.zpyin.tools.plugin.axiom.engine.Area
import com.zpyin.tools.plugin.axiom.engine.Cell
import com.zpyin.tools.plugin.axiom.engine.CellValue
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.SheetEngine
import com.zpyin.tools.plugin.axiom.ui.AxIcons
import com.zpyin.tools.plugin.axiom.ui.Card
import com.zpyin.tools.plugin.axiom.ui.Chip
import com.zpyin.tools.plugin.axiom.ui.ChipRow
import com.zpyin.tools.plugin.axiom.ui.FieldBox
import com.zpyin.tools.plugin.axiom.ui.Hint
import com.zpyin.tools.plugin.axiom.ui.Palette
import com.zpyin.tools.plugin.axiom.ui.PillButton
import com.zpyin.tools.plugin.axiom.ui.Type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Spreadsheet mode: 5 × 45 cells; the edit bar holds the selected cell's expression. */
class SheetState(private val store: FileStore, private val scope: CoroutineScope, private val env: () -> Env) {
    private val cells = HashMap<Cell, String>() // encoded editor rows
    val values = mutableStateMapOf<Cell, CellValue>()
    var selected by mutableStateOf(Cell(0, 0))
        private set
    val edit = Field()
    private var job: Job? = null

    init {
        edit.onEnter = {
            commit()
            if (selected.row + 1 < Cell.ROWS) select(Cell(selected.col, selected.row + 1), commitFirst = false)
        }
    }

    fun target(): InputTarget = edit

    /** The selected range; [selected] is its anchor, the cell the edit bar shows. */
    var area by mutableStateOf(Area(Cell(0, 0)))
        private set

    /** When on, tapping a cell extends the range instead of moving the selection. */
    var rangeMode by mutableStateOf(false)

    fun select(c: Cell, commitFirst: Boolean = true) {
        if (commitFirst) commit()
        selected = c
        area = Area(c)
        edit.load(cells[c].orEmpty())
    }

    /** Extends the range from the anchor to [c]. */
    fun extend(c: Cell) {
        commit()
        area = Area(selected, c)
    }

    fun tap(c: Cell) = if (rangeMode) extend(c) else select(c)

    fun has(c: Cell) = cells[c]?.isNotEmpty() == true

    fun commit() {
        val enc = if (edit.isEmpty) "" else edit.encoded()
        if (enc == cells[selected].orEmpty()) return
        if (enc.isEmpty()) cells.remove(selected) else cells[selected] = enc
        recalc()
        save()
    }

    // ------------------------------------------------------------ copy / cut / paste / fill

    private var clip by mutableStateOf<Grid.Block?>(null)
    val canPaste get() = clip != null

    fun copy() {
        commit()
        clip = Grid.copy(cells, area)
    }

    /** Cut: the range is emptied, and pasting moves its formulas unchanged. */
    fun cut() {
        commit()
        clip = Grid.copy(cells, area, cut = true)
        Grid.clear(cells, area)
        changed()
    }

    /** Pastes at the top-left of the range; copied relative references move with the cells. */
    fun paste() {
        val b = clip ?: return
        commit()
        Grid.paste(cells, b, area.corner)
        if (b.moved) clip = null
        area = Area(area.corner, Cell((area.left + b.width - 1).coerceAtMost(Cell.COLS - 1), (area.top + b.height - 1).coerceAtMost(Cell.ROWS - 1)))
        changed()
    }

    fun fillDown() {
        commit()
        area = Grid.fillDown(cells, area)
        changed()
    }

    fun fillRight() {
        commit()
        area = Grid.fillRight(cells, area)
        changed()
    }

    fun clearArea() {
        Grid.clear(cells, area)
        changed()
    }

    private fun changed() {
        edit.load(cells[selected].orEmpty())
        recalc()
        save()
    }

    fun clearAll() {
        cells.clear()
        edit.load("")
        recalc()
        save()
    }

    fun recalc() {
        val baseEnv = env().snapshot()
        val texts = cells.mapValues { (_, enc) -> Editor.serialize(Editor.decode(enc)).first }
        job?.cancel()
        job = scope.launch {
            val r = withContext(Dispatchers.Default) {
                SheetEngine(baseEnv.snapshot(cancelled = { !isActive })).evaluate(texts)
            }
            // Diff-update snapshot map so unchanged cells skip recomposition.
            val removed = values.keys.filter { it !in r }
            for (k in removed) values.remove(k)
            for ((k, v) in r) if (values[k] != v) values[k] = v
        }
    }

    suspend fun load() {
        val text = store.read("sheet") ?: return
        for (l in text.lines()) {
            val name = l.substringBefore('\t', "")
            val c = name.firstOrNull()?.let { Cell.parse(it, name.drop(1)) } ?: continue
            cells[c] = l.substringAfter('\t')
        }
        edit.load(cells[selected].orEmpty())
        recalc()
    }

    private fun save() {
        val text = cells.entries.joinToString("\n") { "${it.key.name}\t${it.value}" }
        store.write("sheet", text)
    }
}

@Composable
fun SheetScreen(state: SheetState, options: FormatOptions, modifier: Modifier = Modifier) {
    val s = LocalStrings.current
    var confirm by remember { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(state.area.name, style = Type.title.copy(fontSize = 17.sp), color = Palette.onAccent, textAlign = TextAlign.Center, maxLines = 1,
                modifier = Modifier.widthIn(min = 56.dp).clip(RoundedCornerShape(12.dp)).background(Palette.accent).padding(horizontal = 12.dp, vertical = 12.dp))
            FieldBox(state.edit, true, {}, Modifier.weight(1f), fontSize = 20.sp, minHeight = 48.dp, placeholder = s.sheetPlaceholder)
            PillButton(s.clear, icon = AxIcons.clear, onClick = state::clearArea)
        }
        ChipRow {
            Chip(s.selectRange, state.rangeMode) { state.rangeMode = !state.rangeMode }
            PillButton(s.copy, icon = AxIcons.copy, onClick = state::copy)
            PillButton(s.cut, icon = AxIcons.cut, onClick = state::cut)
            PillButton(s.paste, icon = AxIcons.paste, enabled = state.canPaste, onClick = state::paste)
            PillButton(s.fillDown, icon = AxIcons.fillDown, onClick = state::fillDown)
            PillButton(s.fillRight, icon = AxIcons.fillRight, onClick = state::fillRight)
        }
        Card(Modifier.weight(1f), padding = 0.dp) {
            val listState = rememberLazyListState()
            LaunchedEffect(state.selected.row) {
                val first = listState.firstVisibleItemIndex
                val visible = listState.layoutInfo.visibleItemsInfo.size
                if (state.selected.row < first || state.selected.row >= first + visible - 1) listState.animateScrollToItem((state.selected.row - 2).coerceAtLeast(0))
            }
            BoxWithConstraints {
            // Columns share the width; below 96dp each the grid scrolls sideways instead.
            val cellW = ((maxWidth - 44.dp) / Cell.COLS).coerceAtLeast(96.dp)
            Column(Modifier.horizontalScroll(rememberScrollState())) {
                Row(Modifier.background(Palette.func)) {
                    Box(Modifier.width(44.dp).height(36.dp))
                    for (c in 0 until Cell.COLS) {
                        val on = c in state.area.left..state.area.right
                        Box(Modifier.width(cellW).height(36.dp), contentAlignment = Alignment.Center) {
                            Text("${'A' + c}", style = Type.label, color = if (on) Palette.accentLight else Palette.dim)
                        }
                    }
                }
                LazyColumn(state = listState) {
                    items(Cell.ROWS) { r ->
                        Row {
                            Box(Modifier.width(44.dp).height(CELL_H).background(Palette.func), contentAlignment = Alignment.Center) {
                                Text("${r + 1}", style = Type.mono.copy(fontSize = 12.sp),
                                    color = if (r in state.area.top..state.area.bottom) Palette.accentLight else Palette.faint)
                            }
                            for (c in 0 until Cell.COLS) SheetCell(state, Cell(c, r), options, cellW)
                        }
                    }
                }
            }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Hint(s.sheetHint, Modifier.weight(1f))
            PillButton(s.clearAll, onClick = { confirm = true })
        }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            containerColor = Palette.raised,
            title = { Text(s.clearSheetTitle, color = Palette.text) },
            text = { Text(s.clearSheetBody, color = Palette.dim) },
            confirmButton = { TextButton(onClick = { state.clearAll(); confirm = false }) { Text(s.clear, color = Palette.danger) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(s.cancel, color = Palette.accentLight) } },
        )
    }
}

private val CELL_H = 44.dp

@Composable
private fun SheetCell(state: SheetState, c: Cell, options: FormatOptions, width: Dp) {
    val anchor = c == state.selected
    val inRange = c in state.area
    val v = state.values[c]
    val text = when {
        v?.error != null -> v.error.substringBefore(' ').let { if (it == "Circular") "Circular" else "ERROR" }
        v?.num != null -> remember(v, options) { runCatching { Format.text(Format.row(v.num, options, false)) }.getOrDefault("?") }
        state.has(c) -> "…"
        else -> ""
    }
    Box(
        Modifier.width(width).height(CELL_H)
            .background(if (inRange) Palette.accentSoft else Color.Transparent)
            .border(if (anchor) 1.5.dp else 0.5.dp, if (anchor) Palette.accent else Palette.outline)
            .combinedClickable(role = Role.Button, onClickLabel = c.name, onLongClick = { state.extend(c) }) { state.tap(c) }
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterEnd,
    ) {
        Text(text, style = Type.mono.copy(fontSize = 15.sp), color = if (v?.error != null) Palette.danger else Palette.text,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
