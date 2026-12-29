package com.zpyin.tools.plugin.fx_991cw

import android.graphics.Bitmap
import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.zpyin.tools.sdk.PluginHost
import com.zpyin.tools.sdk.ToolPlugin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

class CalculatorPlugin : ToolPlugin {
    @Composable
    override fun Content(host: PluginHost) {
        val app = remember(host) { AppState(host.storageDir, host.scope) }
        LaunchedEffect(app) { host.setDarkSystemBars(true); app.load() }
        DisposableEffect(app) { onDispose { app.close() } }
        Calculator(app)
    }
}

/** Runs the machine on a thread of its own, since an integral can take a while, and shows its display. */
class AppState(dir: File, scope: CoroutineScope) {
    private val store = FileStore(dir, scope)
    private val machine = Machine()
    private val worker: ExecutorService = Executors.newSingleThreadExecutor { Thread(null, it, "calculator", 16L shl 20).apply { isDaemon = true } }
    private val waiting = AtomicInteger()
    /** When the key being worked on was taken up. */
    @Volatile private var started = 0L
    private var saved = ""
    private var ready = false
    /** Keys pressed before the file was read. */
    private val early = ArrayList<Key>()
    private var idleSince = System.nanoTime()

    private val frames = MutableStateFlow<Frame?>(null)
    /** The display, set by the calculator thread and collected on the main thread. */
    val frame: StateFlow<Frame?> get() = frames

    suspend fun load() {
        val text = store.read()
        worker.execute {
            if (text != null) try { Memo.read(machine, text) } catch (_: RuntimeException) { machine.restart() }
            saved = Memo.write(machine)
            show()
        }
        ready = true
        early.forEach(::press); early.clear()
    }

    fun press(k: Key) {
        if (!ready) { early += k; return }
        if (worker.isShutdown) return
        idleSince = System.nanoTime()
        // AC breaks off a calculation that is under way.
        if (k == Key.AC && waiting.get() > 0 && System.nanoTime() - started > 200_000_000) { machine.stop = true; return }
        waiting.incrementAndGet()
        worker.execute {
            started = System.nanoTime()
            try { machine.press(k) } catch (_: Stopped) { } catch (_: RuntimeException) { machine.error(Err.MATH) } catch (_: StackOverflowError) { machine.error(Err.STACK) }
            waiting.decrementAndGet()
            show()
            val now = Memo.write(machine)
            if (now != saved) { saved = now; store.write(now) }
        }
    }

    /** Turns the blinking cursor on or off and the calculator off after a while without a key. */
    fun tick() {
        if (!ready || waiting.get() > 0 || worker.isShutdown) return
        worker.execute {
            if (machine.off) return@execute
            if ((System.nanoTime() - idleSince) / 60_000_000_000L >= machine.set.offAfter) { machine.press(Key.SHIFT); if (!machine.shift) machine.press(Key.SHIFT); machine.press(Key.AC) }
            else machine.blink = !machine.blink
            show()
        }
    }

    private fun show() { val f = Frame.of(machine); if (!f.same(frames.value)) frames.value = f }

    fun close() { machine.stop = true; worker.shutdown() }
}

private val REPEATING = setOf(Key.UP, Key.DOWN, Key.LEFT, Key.RIGHT, Key.PAGE_UP, Key.PAGE_DOWN, Key.DEL)

@Composable
fun Calculator(app: AppState) {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(app, owner) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { while (true) { delay(500); app.tick() } } }
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding(), Alignment.Center) {
        val density = LocalDensity.current
        val k = minOf(constraints.maxWidth / Case.W, constraints.maxHeight / Case.H)
        val w = (Case.W * k).toInt(); val h = (Case.H * k).toInt()
        if (w < 1 || h < 1) return@BoxWithConstraints
        val body = remember(w, h) {
            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b -> android.graphics.Canvas(b).let { it.scale(k, k); Case.body(it) } }.asImageBitmap()
        }
        val held = remember { mutableStateMapOf<PointerId, Place>() }
        Box(Modifier.size(with(density) { w.toDp() }, with(density) { h.toDp() })) {
            Canvas(Modifier.fillMaxSize().pointerInput(app, k) {
                awaitEachGesture {
                    val jobs = HashMap<PointerId, Job>()
                    try {
                        do {
                            val e = awaitPointerEvent()
                            for (c in e.changes) {
                                if (c.changedToDown()) Case.hit(c.position.x / k, c.position.y / k)?.let { p ->
                                    c.consume()
                                    held[c.id] = p
                                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                                    app.press(p.key)
                                    if (p.key in REPEATING) jobs[c.id] = scope.launch { delay(500); while (true) { app.press(p.key); delay(110) } }
                                } else if (!c.pressed) { held.remove(c.id); jobs.remove(c.id)?.cancel() }
                            }
                        } while (e.changes.any { it.pressed })
                    } finally { jobs.values.forEach { it.cancel() }; held.clear() }
                }
            }) {
                drawImage(body)
                held.values.forEach { p -> drawIntoCanvas { c -> val n = c.nativeCanvas; n.save(); n.scale(k, k); Case.key(n, p, true); n.restore() } }
            }
            Display(app, k)
            // What a screen reader finds.
            for (p in Case.PLACES) Box(
                Modifier.offset { IntOffset(((p.x - p.r) * k).toInt(), ((p.y - p.top) * k).toInt()) }
                    .size(with(density) { (2 * p.r * k).toDp() }, with(density) { ((p.top + p.bottom) * k).toDp() })
                    .semantics { contentDescription = NAMES[p.key] ?: p.key.face; onClick { app.press(p.key); true } }
            )
        }
    }
}

private val NAMES = mapOf(
    Key.UP to "Up", Key.DOWN to "Down", Key.LEFT to "Left", Key.RIGHT to "Right", Key.PAGE_UP to "Page up", Key.PAGE_DOWN to "Page down", Key.BACK to "Back",
    Key.FRAC to "Fraction", Key.ROOT to "Square root", Key.POWER to "Power", Key.SQUARE to "Square", Key.LOGB to "Logarithm with base", Key.DEL to "Delete", Key.EXP to "Times ten to the power of",
)

@Composable
private fun Display(app: AppState, k: Float) {
    val f by app.frame.collectAsState()
    // The dots are enlarged by a whole number first and then smoothed to size, so that all look alike.
    val image: ImageBitmap = remember(f) {
        val p = Case.pixels(f ?: BLANK)
        // A new bitmap each time: one that is being drawn must not be changed.
        val big = Bitmap.createBitmap(Frame.W * ZOOM, Frame.H * ZOOM, Bitmap.Config.ARGB_8888)
        val row = IntArray(Frame.W * ZOOM * ZOOM)
        for (y in 0 until Frame.H) {
            for (i in row.indices) row[i] = p[y * Frame.W + i % (Frame.W * ZOOM) / ZOOM]
            big.setPixels(row, 0, Frame.W * ZOOM, 0, y * ZOOM, Frame.W * ZOOM, ZOOM)
        }
        big.asImageBitmap()
    }
    Canvas(Modifier.fillMaxSize()) {
        val s = Case.SCREEN
        drawImage(
            image, dstOffset = IntOffset((s.left * k).roundToInt(), (s.top * k).roundToInt()), dstSize = IntSize((s.width() * k).roundToInt(), (s.height() * k).roundToInt()),
            filterQuality = FilterQuality.Medium,
        )
        // the shadow of the frame on the glass
        drawRect(Color(0x30000000), Offset(s.left * k, s.top * k), androidx.compose.ui.geometry.Size(s.width() * k, 5 * k))
    }
}

private const val ZOOM = 5
private val BLANK = Frame(ByteArray(Frame.W * Frame.H), 8, true)
