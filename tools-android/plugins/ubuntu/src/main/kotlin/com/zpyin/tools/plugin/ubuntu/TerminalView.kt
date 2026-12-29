package com.zpyin.tools.plugin.ubuntu

import android.content.ClipData
import android.graphics.Paint
import android.graphics.Typeface
import android.view.KeyEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor

internal val TermBackground = Color(0xFF0B0D12)
private const val FOREGROUND = 0xFFE6E8EE.toInt()
private const val BACKGROUND = 0xFF0B0D12.toInt()
private const val SELECTION = 0x664F7DFF
private const val CURSOR = 0xCCE6E8EE.toInt()

private val Palette = IntArray(256).also { p ->
    intArrayOf(
        0x1E222A, 0xF2777A, 0x7FD18B, 0xF2C66D, 0x79A8FF, 0xD69BF0, 0x6FD3E0, 0xD5D9E2,
        0x6B7280, 0xFF9DA0, 0xA2E8AC, 0xFFDC93, 0xA6C5FF, 0xE8BDFB, 0x9CE8F2, 0xFFFFFF,
    ).forEachIndexed { i, c -> p[i] = 0xFF shl 24 or c }
    val steps = intArrayOf(0, 95, 135, 175, 215, 255)
    for (i in 0 until 216) p[16 + i] = 0xFF shl 24 or (steps[i / 36] shl 16) or (steps[i / 6 % 6] shl 8) or steps[i % 6]
    for (i in 0 until 24) (8 + i * 10).let { p[232 + i] = 0xFF shl 24 or (it shl 16) or (it shl 8) or it }
}

private fun color(value: Int, default: Int, bright: Boolean = false): Int = when {
    value and Term.RGB != 0 -> 0xFF shl 24 or (value and 0xFFFFFF)
    value == Term.DEFAULT_COLOR -> default
    bright && value < 8 -> Palette[value + 8]
    else -> Palette[value and 0xFF]
}

private class Fonts(private val size: Float) {
    private fun paint(style: Int) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, style)
        textSize = size
    }
    val normal = paint(Typeface.NORMAL)
    val bold = paint(Typeface.BOLD)
    val width = normal.measureText("M")
    val height: Float
    val ascent: Float
    val fill = Paint()

    init {
        val m = normal.fontMetrics
        height = kotlin.math.ceil((m.descent - m.ascent) * 1.05f)
        ascent = -m.ascent + (height - (m.descent - m.ascent)) / 2
    }
}

/** A selection in rows of history and screen; [a] is where it began. */
private class Selection(val aRow: Int, val aCol: Int, val bRow: Int, val bCol: Int) {
    private val forward = aRow < bRow || (aRow == bRow && aCol <= bCol)
    val fromRow = if (forward) aRow else bRow
    val fromCol = if (forward) aCol else bCol
    val toRow = if (forward) bRow else aRow
    val toCol = if (forward) bCol else aCol
}

/** Ctrl and Alt on the key bar stay down for the next key. */
internal class Modifiers {
    var ctrl by mutableStateOf(false)
    var alt by mutableStateOf(false)
    fun take(): Int = ((if (ctrl) CTRL else 0) or (if (alt) ALT else 0)).also { ctrl = false; alt = false }
}

private class TerminalTyping(private val session: Session, private val bar: Modifiers, private val typed: () -> Unit) : Typing {
    override fun text(text: String) {
        typed()
        val m = bar.take()
        if (m == 0) return session.send(text)
        val points = text.codePoints().toArray()
        points.forEachIndexed { i, c -> session.send((if (i == 0) terminalKey(0, c, m, false) else null) ?: String(Character.toChars(c))) }
    }

    override fun key(code: Int, char: Int, modifiers: Int): Boolean {
        val application = synchronized(session.term) { session.term.applicationCursor }
        val sequence = terminalKey(code, char, modifiers or bar.take(), application) ?: return false
        typed()
        session.send(sequence)
        return true
    }
}

@Composable
internal fun TerminalScreen(session: Session, fontSp: Int, text: (Int) -> String, onFont: (Int) -> Unit) {
    val modifiers = remember(session) { Modifiers() }
    var sink by remember { mutableStateOf<KeySink?>(null) }
    var scroll by remember(session) { mutableIntStateOf(0) } // lines above the bottom
    var selection by remember(session) { mutableStateOf<Selection?>(null) }
    val typing = remember(session) { TerminalTyping(session, modifiers) { scroll = 0; selection = null } }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    fun copy(value: String) {
        scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Ubuntu", value))) }
    }
    LaunchedEffect(session.copied) {
        session.copied?.let { copy(it); session.copied = null }
    }

    Column(Modifier.fillMaxSize().background(TermBackground)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView({ KeySink(it).also { v -> sink = v } }, Modifier.size(1.dp), update = { it.target = typing })
            LaunchedEffect(sink, session) { sink?.requestFocus() }
            Surface(session, fontSp, scroll, selection, { scroll = it }, { selection = it }, { sink?.showKeyboard() })
            Composing(sink, Modifier.align(Alignment.BottomStart))
            selection?.let { s ->
                Row(Modifier.align(Alignment.TopEnd).padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({
                        copy(synchronized(session.term) { session.term.copy(s.fromRow, s.fromCol, s.toRow, s.toCol) })
                        selection = null
                    }) { Text(text(R.string.copy)) }
                    FilledTonalButton({ selection = null }) { Text(text(R.string.cancel)) }
                }
            }
        }
        KeyBar(
            modifiers,
            onKey = { typing.key(it, 0, 0) },
            onText = { typing.text(it) },
            onPaste = {
                scope.launch {
                    val item = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                    item?.text?.let { session.paste(it.toString()) }
                }
            },
            paste = text(R.string.paste),
            onSmaller = { onFont((fontSp - 1).coerceAtLeast(7)) },
            onLarger = { onFont((fontSp + 1).coerceAtMost(32)) },
        )
    }
}

@Composable
private fun Surface(
    session: Session, fontSp: Int, scroll: Int, selection: Selection?,
    onScroll: (Int) -> Unit, onSelect: (Selection?) -> Unit, onTap: () -> Unit,
) {
    val density = LocalDensity.current
    val fonts = remember(fontSp, density) { Fonts(with(density) { fontSp.sp.toPx() }) }
    val pad = with(density) { 6.dp.toPx() }
    var size by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(session, fonts, size) {
        if (size.width > 0 && size.height > 0) {
            session.resize(((size.width - 2 * pad) / fonts.width).toInt().coerceAtLeast(2), ((size.height - 2 * pad) / fonts.height).toInt().coerceAtLeast(2))
        }
    }
    // Keeps a scrolled view in place while new lines arrive below it.
    var seenLines by remember(session) { mutableLongStateOf(synchronized(session.term) { session.term.scrolledLines }) }
    LaunchedEffect(session.version) {
        val (now, max) = synchronized(session.term) { session.term.scrolledLines to session.term.history.size }
        if (scroll > 0) onScroll((scroll + (now - seenLines).toInt()).coerceIn(0, max))
        seenLines = now
    }
    val current = remember { arrayOfNulls<Any>(1) }
    current[0] = Triple(scroll, onScroll, onSelect)

    fun cell(p: Offset, scrolled: Int): Pair<Int, Int> = synchronized(session.term) {
        val t = session.term
        val row = floor((p.y - pad) / fonts.height).toInt().coerceIn(0, t.rows - 1) + t.history.size - scrolled
        row to floor((p.x - pad) / fonts.width).toInt().coerceIn(0, t.cols - 1)
    }

    /** A turn of the wheel or a swipe: history, or whatever the running program does with it. */
    fun turn(lines: Int, p: Offset) {
        if (lines == 0) return
        @Suppress("UNCHECKED_CAST") val state = current[0] as Triple<Int, (Int) -> Unit, *>
        val t = session.term
        synchronized(t) { if (t.mouse == 0 && !t.alternate) t.history.size else -1 }.let { max ->
            if (max >= 0) return state.second((state.first + lines).coerceIn(0, max))
        }
        val (row, col) = cell(p, 0)
        repeat(abs(lines).coerceAtMost(20)) {
            val (mouse, application) = synchronized(t) { (t.mouse != 0) to t.applicationCursor }
            if (mouse) report(session, if (lines > 0) 64 else 65, col, row - synchronized(t) { t.history.size }, true)
            else terminalKey(if (lines > 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN, 0, 0, application)?.let(session::send)
        }
    }

    Canvas(
        Modifier.fillMaxSize().onSizeChanged { size = it }
            .pointerInput(session, fonts) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Scroll) {
                            val change = event.changes.first()
                            turn(Math.round(-change.scrollDelta.y * 3), change.position)
                            change.consume()
                        }
                    }
                }
            }
            .pointerInput(session, fonts) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    @Suppress("UNCHECKED_CAST") val state = current[0] as Triple<Int, (Int) -> Unit, (Selection?) -> Unit>
                    val isMouse = down.type == PointerType.Mouse
                    val reporting = isMouse && synchronized(session.term) { session.term.mouse != 0 }
                    val start = cell(down.position, state.first)
                    fun screenRow(row: Int) = row - synchronized(session.term) { session.term.history.size }
                    val button = if (reporting && !currentEvent.buttons.isPrimaryPressed) 2 else 0
                    if (reporting) report(session, button, start.second, screenRow(start.first), true)
                    var moved = false
                    var selecting = false
                    var rest = 0f
                    val slop = viewConfiguration.touchSlop
                    val deadline = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
                    var last = down.position
                    var cellNow = start
                    while (true) {
                        val event = if (!moved && !selecting && !isMouse) {
                            withTimeoutOrNull((deadline - lastTime(currentEvent.changes.first().uptimeMillis)).coerceAtLeast(1)) { awaitPointerEvent() }
                        } else awaitPointerEvent()
                        if (event == null) { // held still: select the word here
                            selecting = true
                            state.third(word(session, start.first, start.second))
                            continue
                        }
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        val p = change.position
                        if (!moved && !selecting && (p - down.position).getDistance() > slop) {
                            moved = true
                            if (isMouse && !reporting) selecting = true
                        }
                        if (!change.pressed) break
                        val now = cell(p, state.first)
                        when {
                            reporting -> if (now != cellNow && synchronized(session.term) { session.term.mouse >= 1002 }) {
                                report(session, button + 32, now.second, screenRow(now.first), true)
                            }
                            selecting -> if (now != cellNow || moved) state.third(Selection(start.first, start.second, now.first, now.second))
                            moved -> {
                                rest += p.y - last.y
                                val lines = (rest / fonts.height).toInt()
                                rest -= lines * fonts.height
                                turn(lines, p)
                            }
                        }
                        cellNow = now
                        last = p
                        change.consume()
                    }
                    if (reporting) report(session, button, cellNow.second, screenRow(cellNow.first), false)
                    else if (!moved && !selecting) {
                        state.third(null)
                        if (!isMouse && synchronized(session.term) { session.term.mouse != 0 }) {
                            report(session, 0, start.second, screenRow(start.first), true)
                            report(session, 0, start.second, screenRow(start.first), false)
                        }
                        onTap()
                    }
                }
            },
    ) {
        session.version // redraw on every change
        drawIntoCanvas { canvas ->
            synchronized(session.term) { draw(canvas.nativeCanvas, session.term, fonts, pad, scroll, selection) }
        }
    }
}

private fun lastTime(t: Long) = maxOf(t, android.os.SystemClock.uptimeMillis())

private fun word(session: Session, row: Int, col: Int): Selection = synchronized(session.term) {
    val r = session.term.rowAt(row) ?: return Selection(row, col, row, col)
    fun part(i: Int): Boolean = r.text[i].let { it == Term.WIDE_TAIL || Character.isLetterOrDigit(it) || (it < 128 && it.toChar() in "_-./~:@%+=?&#") }
    val at = col.coerceIn(0, minOf(session.term.cols, r.text.size) - 1)
    if (!part(at)) return Selection(row, at, row, at)
    var a = at
    var b = at
    while (a > 0 && part(a - 1)) a--
    while (b < session.term.cols - 1 && part(b + 1)) b++
    Selection(row, a, row, b)
}

private fun report(session: Session, button: Int, col: Int, row: Int, press: Boolean) {
    val sgr = synchronized(session.term) { session.term.mouseSgr }
    if (sgr) return session.send("\u001b[<$button;${col + 1};${row + 1}${if (press) 'M' else 'm'}")
    if (col > 222 || row > 222) return
    val code = if (press) button else 3
    session.send(byteArrayOf(0x1B, '['.code.toByte(), 'M'.code.toByte(), (32 + code).toByte(), (33 + col).toByte(), (33 + row).toByte()))
}

private fun draw(canvas: android.graphics.Canvas, t: Term, f: Fonts, pad: Float, scroll: Int, selection: Selection?) {
    val first = t.history.size - scroll.coerceIn(0, t.history.size)
    val run = StringBuilder()
    for (i in 0 until t.rows) {
        val index = first + i
        val row = t.rowAt(index) ?: continue
        val y = pad + i * f.height
        val cols = minOf(t.cols, row.text.size)
        // Backgrounds first, joined into runs so that no seams show between cells.
        var c = 0
        while (c < cols) {
            val background = colors(row.style[c]).second
            var end = c + 1
            while (end < cols && colors(row.style[end]).second == background) end++
            if (background != BACKGROUND) {
                f.fill.color = background
                canvas.drawRect(pad + c * f.width, y, pad + end * f.width, y + f.height, f.fill)
            }
            c = end
        }
        if (selection != null && index in selection.fromRow..selection.toRow) {
            val a = if (index == selection.fromRow) selection.fromCol else 0
            val b = if (index == selection.toRow) selection.toCol + 1 else cols
            f.fill.color = SELECTION
            canvas.drawRect(pad + a * f.width, y, pad + b * f.width, y + f.height, f.fill)
        }
        c = 0
        while (c < cols) {
            val code = row.text[c]
            val style = row.style[c]
            val plainSpace = code == ' '.code && style and (Term.UNDERLINE or Term.STRIKE) == 0L
            if (code == Term.WIDE_TAIL || plainSpace || style and Term.HIDDEN != 0L) { c++; continue }
            run.clear()
            var end = c
            // ASCII cells of one style are drawn together; anything else goes to its own cell, whatever its font says.
            if (code < 128 && row.marks?.containsKey(c) != true) {
                while (end < cols && row.text[end] in 32..127 && row.style[end] == style && row.marks?.containsKey(end) != true) run.append(row.text[end++].toChar())
            } else {
                run.appendCodePoint(code)
                row.marks?.get(c)?.let(run::append)
                end = if (c + 1 < cols && row.text[c + 1] == Term.WIDE_TAIL) c + 2 else c + 1
            }
            val paint = if (style and Term.BOLD != 0L) f.bold else f.normal
            paint.color = colors(style).first
            paint.textSkewX = if (style and Term.ITALIC != 0L) -0.2f else 0f
            paint.isUnderlineText = style and Term.UNDERLINE != 0L
            paint.isStrikeThruText = style and Term.STRIKE != 0L
            val x = pad + c * f.width
            val room = (end - c) * f.width
            val wide = if (code >= 128) paint.measureText(run, 0, run.length) else 0f
            if (wide > room * 1.02f) {
                canvas.save()
                canvas.scale(room / wide, 1f, x, 0f)
                canvas.drawText(run, 0, run.length, x, y + f.ascent, paint)
                canvas.restore()
            } else {
                canvas.drawText(run, 0, run.length, x, y + f.ascent, paint)
            }
            c = end
        }
    }
    if (t.cursorVisible && scroll == 0) {
        f.fill.color = CURSOR
        val x = pad + t.x * f.width
        val y = pad + t.y * f.height
        canvas.drawRect(x, y, x + f.width, y + f.height, f.fill)
        val under = t.line(t.y).text.getOrElse(t.x) { ' '.code }
        if (under > 32) {
            f.normal.color = BACKGROUND
            f.normal.textSkewX = 0f
            f.normal.isUnderlineText = false
            f.normal.isStrikeThruText = false
            canvas.drawText(String(Character.toChars(under)), x, y + f.ascent, f.normal)
        }
    }
}

private fun colors(style: Long): Pair<Int, Int> {
    var fg = color((style and Term.FG_MASK).toInt(), FOREGROUND, style and Term.BOLD != 0L)
    val bg = color((style and Term.BG_MASK ushr 25).toInt(), BACKGROUND)
    if (style and Term.DIM != 0L) fg = (fg and 0xFFFFFF) or (0x99 shl 24)
    return if (style and Term.INVERSE != 0L) bg to (fg or (0xFF shl 24)) else fg to bg
}

@Composable
internal fun KeyBar(
    modifiers: Modifiers, onKey: (Int) -> Unit, onText: (String) -> Unit, onPaste: () -> Unit, paste: String,
    onSmaller: (() -> Unit)? = null, onLarger: (() -> Unit)? = null, keyboard: Pair<String, () -> Unit>? = null,
) {
    Row(
        Modifier.fillMaxWidth().background(Color(0xFF14171F)).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        if (keyboard != null) BarKey(keyboard.first) { keyboard.second() }
        BarKey("Esc") { onKey(KeyEvent.KEYCODE_ESCAPE) }
        BarKey("Tab") { onKey(KeyEvent.KEYCODE_TAB) }
        BarKey("Ctrl", modifiers.ctrl) { modifiers.ctrl = !modifiers.ctrl }
        BarKey("Alt", modifiers.alt) { modifiers.alt = !modifiers.alt }
        BarKey("←") { onKey(KeyEvent.KEYCODE_DPAD_LEFT) }
        BarKey("↑") { onKey(KeyEvent.KEYCODE_DPAD_UP) }
        BarKey("↓") { onKey(KeyEvent.KEYCODE_DPAD_DOWN) }
        BarKey("→") { onKey(KeyEvent.KEYCODE_DPAD_RIGHT) }
        BarKey(paste) { onPaste() }
        for (s in listOf("|", "/", "-", "~")) BarKey(s) { onText(s) }
        BarKey("Home") { onKey(KeyEvent.KEYCODE_MOVE_HOME) }
        BarKey("End") { onKey(KeyEvent.KEYCODE_MOVE_END) }
        BarKey("PgUp") { onKey(KeyEvent.KEYCODE_PAGE_UP) }
        BarKey("PgDn") { onKey(KeyEvent.KEYCODE_PAGE_DOWN) }
        if (onSmaller != null) BarKey("A−") { onSmaller() }
        if (onLarger != null) BarKey("A+") { onLarger() }
    }
}

@Composable
private fun BarKey(label: String, active: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.height(38.dp).widthIn(min = 42.dp).clip(RoundedCornerShape(9.dp))
            .background(if (active) MaterialTheme.colorScheme.primary else Color(0xFF232733))
            .clickable(onClick = onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (active) MaterialTheme.colorScheme.onPrimary else Color(0xFFD5D9E2), style = MaterialTheme.typography.labelLarge)
    }
}
