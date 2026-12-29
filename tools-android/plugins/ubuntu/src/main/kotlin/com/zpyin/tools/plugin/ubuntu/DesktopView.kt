package com.zpyin.tools.plugin.ubuntu

import android.content.ClipData
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class DesktopTyping(private val desktop: Desktop, private val bar: Modifiers) : Typing {
    override fun text(text: String) = with(bar.take()) { hold(this) { desktop.type(text) } }

    override fun key(code: Int, char: Int, modifiers: Int): Boolean {
        val special = desktopKey(code)
        val all = modifiers or bar.take()
        if (special == 0 && (char == 0 || all and (CTRL or ALT) == 0)) return false
        hold(if (special == 0) all and SHIFT.inv() else all) { desktop.press(if (special != 0) special else Rfb.symbol(char)) }
        return true
    }

    private fun hold(modifiers: Int, action: () -> Unit) {
        val keys = listOf(CTRL to X_CTRL, ALT to X_ALT, SHIFT to X_SHIFT).filter { modifiers and it.first != 0 }.map { it.second }
        keys.forEach { desktop.key(it, true) }
        action()
        keys.reversed().forEach { desktop.key(it, false) }
    }
}

@Composable
internal fun DesktopScreen(settings: Settings, text: (Int) -> String, onInstall: () -> Unit) {
    val desktop = Machine.desktop
    val density = LocalDensity.current
    val modifiers = remember { Modifiers() }
    val typing = remember { DesktopTyping(desktop, modifiers) }
    var sink by remember { mutableStateOf<KeySink?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val installed = Machine.info?.desktop == true
    val old = Machine.info?.oldDesktop == true
    val dpi = (density.density * 160 * settings.desktopScale / 100 * 0.75f).toInt().coerceIn(96, 240)
    // Even numbers of pixels, at least what Xfce needs to be usable.
    val width = (size.width * settings.desktopScale / 100).coerceAtLeast(640) / 2 * 2
    val height = (size.height * settings.desktopScale / 100).coerceAtLeast(400) / 2 * 2

    val typingNow = WindowInsets.ime.getBottom(density) > 0
    LaunchedEffect(installed, old, size, settings.desktopScale, typingNow) {
        // While the on-screen keyboard is open the desktop keeps its size and is only drawn smaller.
        if (!installed || old || size == IntSize.Zero || typingNow) return@LaunchedEffect
        delay(300)
        if (desktop.state == Desktop.State.OFF && desktop.problem == null) {
            desktop.connect(width, height, dpi)
        } else {
            desktop.resize(width, height)
        }
    }

    Column(Modifier.fillMaxSize().background(Color.Black)) {
        Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { size = it }, contentAlignment = Alignment.Center) {
            AndroidView({ KeySink(it).also { v -> sink = v } }, Modifier.align(Alignment.TopStart).size(1.dp), update = { it.target = typing })
            LaunchedEffect(sink) { sink?.requestFocus() }
            val bitmap = desktop.bitmap
            when {
                !installed -> Message(text(R.string.desktop_missing), text(R.string.desktop_install), onInstall)
                old -> Message(text(R.string.desktop_old), text(R.string.desktop_update), onInstall)
                desktop.problem != null -> Message(desktop.problem.orEmpty(), text(R.string.retry)) { desktop.connect(width, height, dpi) }
                bitmap == null || desktop.state != Desktop.State.ON -> CircularProgressIndicator()
                else -> Picture(desktop, bitmap, settings.trackpad) { sink?.showKeyboard() }
            }
            Composing(sink, Modifier.align(Alignment.BottomStart))
        }
        if (installed && !old) KeyBar(
            modifiers,
            onKey = { typing.key(it, 0, 0) },
            onText = { typing.text(it) },
            onPaste = {
                scope.launch {
                    val item = clipboard.getClipEntry()?.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString() ?: return@launch
                    val ok = withContext(Dispatchers.IO) { runCatching { Machine.open().use { it.request("clip_set", "text" to item) } }.isSuccess }
                    if (ok) typing.key(0, 'v'.code, CTRL)
                }
            },
            paste = text(R.string.paste),
            keyboard = text(R.string.keyboard) to { sink?.showKeyboard() },
        )
    }
}

/** Puts the desktop's clipboard on the Android one. */
internal suspend fun copyFromDesktop(clipboard: androidx.compose.ui.platform.Clipboard): Boolean {
    val value = withContext(Dispatchers.IO) { runCatching { Machine.open().use { it.request("clip_get").getString("text") } }.getOrDefault("") }
    if (value.isEmpty()) return false
    clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Ubuntu", value)))
    return true
}

@Composable
private fun Message(message: String, action: String, onAction: () -> Unit) {
    Column(Modifier.padding(24.dp).widthIn(max = 480.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        Text(message, color = Color(0xFFD5D9E2), textAlign = TextAlign.Center)
        Button(onAction) { Text(action) }
    }
}

/**
 * Draws the desktop and turns touches into a mouse. Direct mode: tap clicks, holding right-clicks, dragging drags,
 * two fingers scroll. Trackpad mode: one finger moves the pointer, tap clicks, two-finger tap right-clicks, tap
 * and drag drags. A real mouse works as it is.
 */
@Composable
private fun Picture(desktop: Desktop, bitmap: android.graphics.Bitmap, trackpad: Boolean, onThreeFingers: () -> Unit) {
    var pointer by remember { mutableStateOf(Offset(bitmap.width / 2f, bitmap.height / 2f)) }
    val keyboard by rememberUpdatedState(onThreeFingers)
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val area = remember { RectF() }

    Canvas(
        Modifier.fillMaxSize().pointerInput(bitmap, trackpad) {
            fun scale() = minOf(size.width / bitmap.width.toFloat(), size.height / bitmap.height.toFloat())
            fun desktopPoint(p: Offset): Offset {
                val s = scale()
                return Offset(
                    ((p.x - (size.width - bitmap.width * s) / 2) / s).coerceIn(0f, bitmap.width - 1f),
                    ((p.y - (size.height - bitmap.height * s) / 2) / s).coerceIn(0f, bitmap.height - 1f),
                )
            }
            fun send(buttons: Int) = desktop.pointer(buttons, pointer.x.toInt(), pointer.y.toInt())
            fun click(button: Int) { send(0); send(button); send(0) }
            fun wheel(up: Boolean, times: Int) = repeat(times.coerceAtMost(20)) { click(if (up) 8 else 16) }
            val step = 24 * density
            var lastTap = 0L

            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.first()
                    if (change.type == PointerType.Mouse) {
                        pointer = desktopPoint(change.position)
                        val b = event.buttons
                        val mask = (if (b.isPrimaryPressed) 1 else 0) or (if (b.isTertiaryPressed) 2 else 0) or (if (b.isSecondaryPressed) 4 else 0)
                        if (event.type == PointerEventType.Scroll) {
                            val d = change.scrollDelta.y
                            wheel(d < 0, kotlin.math.abs(d).toInt().coerceAtLeast(1))
                        } else if (event.type != PointerEventType.Exit) send(mask)
                        event.changes.forEach { it.consume() }
                        continue
                    }
                    if (event.type != PointerEventType.Press) continue

                    // One touch gesture, from the first finger down to the last one up.
                    val start = change.position
                    val began = change.uptimeMillis
                    val dragAfterTap = trackpad && began - lastTap < 250
                    if (!trackpad) { pointer = desktopPoint(start); send(0) }
                    var fingers = event.changes.count { it.pressed }
                    var moved = false
                    var dragging = false
                    var held = false
                    var scrolled = 0f
                    var last = start
                    while (true) {
                        val waiting = !moved && !held && fingers == 1 && !trackpad
                        val next = if (waiting) {
                            val left = began + viewConfiguration.longPressTimeoutMillis - android.os.SystemClock.uptimeMillis()
                            withTimeoutOrNull(left.coerceAtLeast(1)) { awaitPointerEvent() }
                        } else awaitPointerEvent()
                        if (next == null) {
                            held = true
                            click(4)
                            continue
                        }
                        val down = next.changes.filter { it.pressed }
                        next.changes.forEach { it.consume() }
                        if (down.isEmpty()) break
                        val p = down.first().position
                        if (down.size != fingers) { // a finger was added or lifted: the first one may be another now
                            fingers = maxOf(fingers, down.size)
                            last = p
                            continue
                        }
                        val delta = p - last
                        if (!moved && (p - start).getDistance() > viewConfiguration.touchSlop) {
                            moved = true
                            if (fingers == 1 && !held && (!trackpad || dragAfterTap)) { dragging = true; send(1) }
                        }
                        if (moved) when {
                            fingers >= 2 -> {
                                scrolled += delta.y
                                val n = (scrolled / step).toInt()
                                scrolled -= n * step
                                if (n != 0) wheel(n > 0, kotlin.math.abs(n))
                            }
                            trackpad -> {
                                pointer = Offset(
                                    (pointer.x + delta.x / scale() * 1.3f).coerceIn(0f, bitmap.width - 1f),
                                    (pointer.y + delta.y / scale() * 1.3f).coerceIn(0f, bitmap.height - 1f),
                                )
                                send(if (dragging) 1 else 0)
                            }
                            dragging -> { pointer = desktopPoint(p); send(1) }
                        }
                        last = p
                    }
                    if (dragging) send(0)
                    else if (!moved && !held) when (fingers) {
                        1 -> { click(1); lastTap = android.os.SystemClock.uptimeMillis() }
                        2 -> click(4)
                        else -> keyboard()
                    }
                }
            }
        },
    ) {
        desktop.version // redraw on every update
        val s = minOf(size.width / bitmap.width, size.height / bitmap.height)
        val x = (size.width - bitmap.width * s) / 2
        val y = (size.height - bitmap.height * s) / 2
        area.set(x, y, x + bitmap.width * s, y + bitmap.height * s)
        drawIntoCanvas { it.nativeCanvas.drawBitmap(bitmap, null, area, paint) }
    }
}
