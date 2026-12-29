package com.zpyin.tools.plugin.ubuntu

import android.content.Context
import android.text.InputType
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal const val CTRL = 1
internal const val ALT = 2
internal const val SHIFT = 4

/** Where typing goes: the terminal or the desktop. */
internal interface Typing {
    fun text(text: String)
    /** A key without text, or one pressed together with Ctrl or Alt. Returns false if it means nothing here. */
    fun key(code: Int, char: Int, modifiers: Int): Boolean
}

/**
 * An invisible view that owns the keyboard focus. A real view, because only this way every input method works,
 * Chinese ones included: they send finished text with commitText, and hardware keys arrive as key events.
 */
internal class KeySink(context: Context) : View(context) {
    var target: Typing? = null
    /** Text the input method is still working on, to be shown because it is not in Ubuntu yet. */
    var composing by mutableStateOf("")
        private set

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
    }

    fun showKeyboard() {
        requestFocus()
        context.getSystemService(InputMethodManager::class.java).showSoftInput(this, 0)
    }

    fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
    }

    override fun onCheckIsTextEditor() = true

    override fun onCreateInputConnection(info: EditorInfo): InputConnection {
        info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        info.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_NONE
        return Connection()
    }

    private inner class Connection : BaseInputConnection(this, true) {
        override fun setComposingText(text: CharSequence, newCursorPosition: Int): Boolean {
            composing = text.toString()
            return super.setComposingText(text, newCursorPosition)
        }

        override fun commitText(text: CharSequence, newCursorPosition: Int): Boolean {
            composing = ""
            super.setComposingText("", 1)
            super.finishComposingText()
            editable?.clear()
            emit(text.toString())
            return true
        }

        /** The input method ends composing without committing, for example when it is closed: keep what was typed. */
        override fun finishComposingText(): Boolean {
            composing = ""
            val e = editable
            if (e != null) {
                val start = getComposingSpanStart(e)
                val end = getComposingSpanEnd(e)
                if (start in 0 until end) emit(e.subSequence(start, end).toString())
            }
            super.finishComposingText()
            e?.clear()
            return true
        }

        override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
            repeat(beforeLength.coerceAtMost(200)) { target?.key(KeyEvent.KEYCODE_DEL, 0, 0) }
            repeat(afterLength.coerceAtMost(200)) { target?.key(KeyEvent.KEYCODE_FORWARD_DEL, 0, 0) }
            return true
        }

        override fun performEditorAction(actionCode: Int): Boolean {
            target?.key(KeyEvent.KEYCODE_ENTER, 0, 0)
            return true
        }
    }

    private fun emit(text: String) {
        if (text == "\n") target?.key(KeyEvent.KEYCODE_ENTER, 0, 0) else if (text.isNotEmpty()) target?.text(text)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BACK || event.isSystem || KeyEvent.isModifierKey(keyCode)) return super.onKeyDown(keyCode, event)
        val target = target ?: return super.onKeyDown(keyCode, event)
        var modifiers = 0
        if (event.isCtrlPressed) modifiers = modifiers or CTRL
        if (event.metaState and KeyEvent.META_ALT_LEFT_ON != 0) modifiers = modifiers or ALT
        if (event.isShiftPressed) modifiers = modifiers or SHIFT
        // The character without Ctrl and left Alt; right Alt stays, it types special characters on many layouts.
        val plain = event.metaState and (KeyEvent.META_CTRL_MASK or KeyEvent.META_ALT_LEFT_ON or KeyEvent.META_ALT_ON or KeyEvent.META_META_MASK).inv() or
            (event.metaState and KeyEvent.META_ALT_RIGHT_ON).let { if (it != 0) it or KeyEvent.META_ALT_ON else 0 }
        val char = event.getUnicodeChar(plain) and android.view.KeyCharacterMap.COMBINING_ACCENT_MASK
        if (target.key(keyCode, char, modifiers)) return true
        if (char != 0) {
            target.text(String(Character.toChars(char)))
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    @Deprecated("Deprecated in Java")
    override fun onKeyMultiple(keyCode: Int, repeatCount: Int, event: KeyEvent): Boolean {
        @Suppress("DEPRECATION") val text = event.characters
        if (keyCode == KeyEvent.KEYCODE_UNKNOWN && !text.isNullOrEmpty()) {
            emit(text)
            return true
        }
        return super.onKeyMultiple(keyCode, repeatCount, event)
    }
}

@Composable
internal fun Composing(sink: KeySink?, modifier: Modifier) {
    val text = sink?.composing.orEmpty()
    if (text.isNotEmpty()) Text(
        text, modifier.padding(12.dp).background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
        color = MaterialTheme.colorScheme.onPrimaryContainer,
    )
}

/** What a terminal sends for a key, or null if the key is ordinary text. */
internal fun terminalKey(code: Int, char: Int, modifiers: Int, applicationCursor: Boolean): String? {
    val m = 1 + (if (modifiers and SHIFT != 0) 1 else 0) + (if (modifiers and ALT != 0) 2 else 0) + (if (modifiers and CTRL != 0) 4 else 0)
    val esc = "\u001b"
    fun cursor(c: Char) = if (m > 1) "$esc[1;$m$c" else if (applicationCursor) "${esc}O$c" else "$esc[$c"
    fun tilde(n: Int) = if (m > 1) "$esc[$n;$m~" else "$esc[$n~"
    fun function(c: Char) = if (m > 1) "$esc[1;$m$c" else "${esc}O$c"
    val alt = if (modifiers and ALT != 0) esc else ""
    return when (code) {
        KeyEvent.KEYCODE_DPAD_UP -> cursor('A')
        KeyEvent.KEYCODE_DPAD_DOWN -> cursor('B')
        KeyEvent.KEYCODE_DPAD_RIGHT -> cursor('C')
        KeyEvent.KEYCODE_DPAD_LEFT -> cursor('D')
        KeyEvent.KEYCODE_MOVE_HOME -> cursor('H')
        KeyEvent.KEYCODE_MOVE_END -> cursor('F')
        KeyEvent.KEYCODE_INSERT -> tilde(2)
        KeyEvent.KEYCODE_FORWARD_DEL -> tilde(3)
        KeyEvent.KEYCODE_PAGE_UP -> tilde(5)
        KeyEvent.KEYCODE_PAGE_DOWN -> tilde(6)
        KeyEvent.KEYCODE_F1 -> function('P')
        KeyEvent.KEYCODE_F2 -> function('Q')
        KeyEvent.KEYCODE_F3 -> function('R')
        KeyEvent.KEYCODE_F4 -> function('S')
        KeyEvent.KEYCODE_F5 -> tilde(15)
        in KeyEvent.KEYCODE_F6..KeyEvent.KEYCODE_F10 -> tilde(17 + code - KeyEvent.KEYCODE_F6)
        in KeyEvent.KEYCODE_F11..KeyEvent.KEYCODE_F12 -> tilde(23 + code - KeyEvent.KEYCODE_F11)
        KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> alt + "\r"
        KeyEvent.KEYCODE_ESCAPE -> alt + esc
        KeyEvent.KEYCODE_TAB -> if (modifiers and SHIFT != 0) "$esc[Z" else alt + "\t"
        KeyEvent.KEYCODE_DEL -> alt + if (modifiers and CTRL != 0) "\b" else "\u007f"
        else -> when {
            char == 0 -> null
            modifiers and CTRL != 0 -> control(char)?.let { alt + it }
            modifiers and ALT != 0 -> esc + String(Character.toChars(char))
            else -> null
        }
    }
}

private fun control(char: Int): Char? = when (char) {
    in 'a'.code..'z'.code -> (char - 'a'.code + 1).toChar()
    in 'A'.code..'Z'.code -> (char - 'A'.code + 1).toChar()
    ' '.code, '@'.code, '2'.code -> '\u0000'
    '['.code, '3'.code -> '\u001b'
    '\\'.code, '4'.code -> '\u001c'
    ']'.code, '5'.code -> '\u001d'
    '^'.code, '6'.code -> '\u001e'
    '_'.code, '-'.code, '/'.code, '7'.code -> '\u001f'
    '8'.code, '?'.code -> '\u007f'
    else -> null
}

/** X11 key symbol for a key without text; 0 if there is none. */
internal fun desktopKey(code: Int): Int = when (code) {
    KeyEvent.KEYCODE_DPAD_LEFT -> 0xFF51
    KeyEvent.KEYCODE_DPAD_UP -> 0xFF52
    KeyEvent.KEYCODE_DPAD_RIGHT -> 0xFF53
    KeyEvent.KEYCODE_DPAD_DOWN -> 0xFF54
    KeyEvent.KEYCODE_PAGE_UP -> 0xFF55
    KeyEvent.KEYCODE_PAGE_DOWN -> 0xFF56
    KeyEvent.KEYCODE_MOVE_HOME -> 0xFF50
    KeyEvent.KEYCODE_MOVE_END -> 0xFF57
    KeyEvent.KEYCODE_INSERT -> 0xFF63
    KeyEvent.KEYCODE_FORWARD_DEL -> 0xFFFF
    KeyEvent.KEYCODE_DEL -> 0xFF08
    KeyEvent.KEYCODE_TAB -> 0xFF09
    KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> 0xFF0D
    KeyEvent.KEYCODE_ESCAPE -> 0xFF1B
    in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F12 -> 0xFFBE + code - KeyEvent.KEYCODE_F1
    else -> 0
}

internal const val X_SHIFT = 0xFFE1
internal const val X_CTRL = 0xFFE3
internal const val X_ALT = 0xFFE9
