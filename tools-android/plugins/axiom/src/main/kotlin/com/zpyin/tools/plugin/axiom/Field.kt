package com.zpyin.tools.plugin.axiom

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.zpyin.tools.plugin.axiom.edit.Cursor
import com.zpyin.tools.plugin.axiom.edit.Editor
import com.zpyin.tools.plugin.axiom.edit.Row
import com.zpyin.tools.plugin.axiom.edit.Sym
import com.zpyin.tools.plugin.axiom.engine.Env
import com.zpyin.tools.plugin.axiom.engine.Evaluator
import com.zpyin.tools.plugin.axiom.engine.Num
import com.zpyin.tools.plugin.axiom.engine.Parser
import com.zpyin.tools.plugin.axiom.engine.toDouble

/** Where the keypad writes. */
fun interface InputTarget {
    fun act(a: Action)
}

/**
 * A small natural-display input (a matrix cell, a parameter, f(x)…). Editing keys edit it; "=" calls
 * [onEnter]; calculator-only keys are ignored.
 */
class Field(initial: String? = null, var onEnter: () -> Unit = {}) : InputTarget {
    val editor = Editor()
    var version by mutableIntStateOf(0)
        private set

    /** Called after every edit (live results). */
    var onEdit: () -> Unit = {}

    init {
        if (!initial.isNullOrEmpty()) editor.load(Editor.decode(initial))
    }

    val isEmpty get() = editor.isEmpty
    fun text(): String = editor.serialize().first
    fun encoded(): String = Editor.encode(editor.root)

    fun load(encoded: String) {
        if (encoded.isEmpty()) editor.clear() else editor.load(Editor.decode(encoded))
        version++
    }

    fun setPlain(s: String) {
        editor.load(rowOf(s))
        version++
    }

    fun tap(c: Cursor) {
        editor.cursor = c
        version++
    }

    /** The value, or null when empty; throws the calculator's errors. */
    fun value(env: Env): Num? = if (isEmpty) null else Evaluator(env).eval(Parser(text()).parse())

    fun double(env: Env): Double? = value(env)?.toDouble()

    private fun edited() {
        version++
        onEdit()
    }

    override fun act(a: Action) {
        when (a) {
            is Action.Seq -> a.steps.forEach(::act)
            is Action.Ins -> { editor.insert(a.code); edited() }
            Action.Times -> if (editor.afterDigit()) { editor.insert("×"); edited() }
            is Action.Tpl -> { editor.insertStruct(a.kind); edited() }
            is Action.Var -> { editor.insert(a.name); edited() }
            Action.Delete -> { editor.delete(); edited() }
            Action.Left -> { editor.left(); version++ }
            Action.Right -> { editor.right(); version++ }
            Action.Clear -> { editor.clear(); edited() }
            Action.Equals, Action.Solve -> onEnter()
            else -> Unit
        }
    }

    companion object {
        /** A row of plain symbols for a number such as "-1.5E-7". */
        fun rowOf(s: String): Row {
            val r = Row()
            for (ch in s) {
                val code = when (ch) {
                    '-' -> "−"
                    'E', 'e' -> "ᴇ"
                    else -> ch.toString()
                }
                r.insert(r.items.size, Sym(code))
            }
            return r
        }
    }
}
