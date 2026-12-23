package com.zpyin.tools.plugin.axiom

import android.content.res.Resources
import androidx.compose.runtime.staticCompositionLocalOf
import com.zpyin.tools.plugin.axiom.modes.Mode

/** UI text, read once from the plugin's own resources (host.pluginResources). */
class Strings(res: Resources) {
    val close: String = res.getString(R.string.close)
    val settings: String = res.getString(R.string.settings)
    val done: String = res.getString(R.string.done)
    val clear: String = res.getString(R.string.clear)
    val clearAll: String = res.getString(R.string.clear_all)
    val copy: String = res.getString(R.string.copy)
    val paste: String = res.getString(R.string.paste)
    val fillDown: String = res.getString(R.string.fill_down)
    val fillRight: String = res.getString(R.string.fill_right)
    val cut: String = res.getString(R.string.cut)
    val selectRange: String = res.getString(R.string.select_range)
    val cancel: String = res.getString(R.string.cancel)
    val solve: String = res.getString(R.string.solve)
    val result: String = res.getString(R.string.result)
    val all: String = res.getString(R.string.all)
    val exact: String = res.getString(R.string.exact)
    val insertIntoCalc: String = res.getString(R.string.insert_into_calc)
    val history: String = res.getString(R.string.history)
    val historyEmpty: String = res.getString(R.string.history_empty)
    val angle: String = res.getString(R.string.angle)
    val display: String = res.getString(R.string.display)
    val decimals: String = res.getString(R.string.decimals)
    val digits: String = res.getString(R.string.digits)
    val complexResults: String = res.getString(R.string.complex_results)
    val complexForm: String = res.getString(R.string.complex_form)
    val off: String = res.getString(R.string.off)
    val on: String = res.getString(R.string.on)
    val systemTitle: String = res.getString(R.string.system_title)
    val systemHint: String = res.getString(R.string.system_hint)
    val vectors: String = res.getString(R.string.vectors)
    val matrices: String = res.getString(R.string.matrices)
    val rows: String = res.getString(R.string.rows)
    val columns: String = res.getString(R.string.columns)
    val cellHint: String = res.getString(R.string.cell_hint)
    val expression: String = res.getString(R.string.expression)
    val vectorExample: String = res.getString(R.string.vector_example)
    val matrixExample: String = res.getString(R.string.matrix_example)
    val linearHint: String = res.getString(R.string.linear_hint)
    val storeIn: String = res.getString(R.string.store_in)
    val data: String = res.getString(R.string.data)
    val deleteRow: String = res.getString(R.string.delete_row)
    val freq: String = res.getString(R.string.freq)
    val dataHint: String = res.getString(R.string.data_hint)
    val model: String = res.getString(R.string.model)
    val oneVar: String = res.getString(R.string.one_var)
    val freqColumn: String = res.getString(R.string.freq_column)
    val clearData: String = res.getString(R.string.clear_data)
    val statsEmpty: String = res.getString(R.string.stats_empty)
    val summary: String = res.getString(R.string.summary)
    val regression: String = res.getString(R.string.regression)
    val scatter: String = res.getString(R.string.scatter)
    val dotPlot: String = res.getString(R.string.dot_plot)
    val distribution: String = res.getString(R.string.distribution)
    val tailLeft: String = res.getString(R.string.tail_left)
    val tailRight: String = res.getString(R.string.tail_right)
    val tailCenter: String = res.getString(R.string.tail_center)
    val distHint: String = res.getString(R.string.dist_hint)
    val distEmpty: String = res.getString(R.string.dist_empty)
    val functions: String = res.getString(R.string.functions)
    val functionExample: String = res.getString(R.string.function_example)
    val start: String = res.getString(R.string.start)
    val end: String = res.getString(R.string.end)
    val step: String = res.getString(R.string.step)
    val tableHint: String = res.getString(R.string.table_hint)
    val build: String = res.getString(R.string.build)
    val graph: String = res.getString(R.string.graph)
    val tableEmpty: String = res.getString(R.string.table_empty)
    val constants: String = res.getString(R.string.constants)
    val convert: String = res.getString(R.string.convert)
    val unitsHint: String = res.getString(R.string.units_hint)
    val sheetPlaceholder: String = res.getString(R.string.sheet_placeholder)
    val sheetHint: String = res.getString(R.string.sheet_hint)
    val clearSheetTitle: String = res.getString(R.string.clear_sheet_title)
    val clearSheetBody: String = res.getString(R.string.clear_sheet_body)
    val trace: String = res.getString(R.string.trace)
    val fitY: String = res.getString(R.string.fit_y)
    val reset: String = res.getString(R.string.reset)
    val graphHint: String = res.getString(R.string.graph_hint)
    val undo: String = res.getString(R.string.undo)
    val redo: String = res.getString(R.string.redo)
    val copied: String = res.getString(R.string.copied)
    val variables: String = res.getString(R.string.variables)
    val variablesHint: String = res.getString(R.string.variables_hint)
    val toggleKeyboard: String = res.getString(R.string.toggle_keyboard)
    private val modeNames = mapOf(
        Mode.CALC to (res.getString(R.string.mode_calc) to res.getString(R.string.mode_calc_short)),
        Mode.GRAPH to (res.getString(R.string.mode_graph) to res.getString(R.string.mode_graph_short)),
        Mode.MATRIX to (res.getString(R.string.mode_matrix) to res.getString(R.string.mode_matrix_short)),
        Mode.VECTOR to (res.getString(R.string.mode_vector) to res.getString(R.string.mode_vector_short)),
        Mode.STATS to (res.getString(R.string.mode_stats) to res.getString(R.string.mode_stats_short)),
        Mode.DIST to (res.getString(R.string.mode_dist) to res.getString(R.string.mode_dist_short)),
        Mode.TABLE to (res.getString(R.string.mode_table) to res.getString(R.string.mode_table_short)),
        Mode.UNITS to (res.getString(R.string.mode_units) to res.getString(R.string.mode_units_short)),
        Mode.SHEET to (res.getString(R.string.mode_sheet) to res.getString(R.string.mode_sheet_short)),
    )
    fun modeName(m: Mode): String = modeNames.getValue(m).first
    fun modeShort(m: Mode): String = modeNames.getValue(m).second
}

val LocalStrings = staticCompositionLocalOf<Strings> { error("Strings not provided") }
