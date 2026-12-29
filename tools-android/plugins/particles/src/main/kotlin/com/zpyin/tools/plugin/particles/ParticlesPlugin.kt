package com.zpyin.tools.plugin.particles

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.zpyin.tools.sdk.PluginHost
import com.zpyin.tools.sdk.ToolPlugin
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalTime
import kotlin.math.max

/**
 * GPU fluid with half a million particles riding it, always on black. Random: nothing but chaotic
 * splashes. Clock: the same, with the time faintly breathed into it (squint to read it). The GL thread
 * runs only while the screen is resumed and dies with the plugin process.
 */
class ParticlesPlugin : ToolPlugin {
    @Composable
    override fun Content(host: PluginHost) {
        val res = host.pluginResources
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val view = remember { FluidView(host.context) }
        val renderer = view.renderer
        var failed by remember { mutableStateOf(false) }
        DisposableEffect(view) {
            view.onFailure = { failed = true }
            onDispose { view.onFailure = {} }
        }
        val modeFile = remember { File(host.storageDir, "mode") }
        val modeLock = remember { Mutex() }
        var clock by remember { mutableStateOf(false) }
        var size by remember { mutableStateOf(IntSize.Zero) }
        DisposableEffect(host) {
            host.setDarkSystemBars(true)
            onDispose { host.setDarkSystemBars(null) }
        }

        DisposableEffect(view, lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> view.onResume()
                    Lifecycle.Event.ON_PAUSE -> view.onPause()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                view.onPause()
            }
        }
        var chosen by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) {
            val saved = withContext(Dispatchers.IO) { try { modeFile.readText() } catch (_: IOException) { null } }
            if (!chosen && saved == CLOCK) clock = true // a tap made meanwhile wins
        }
        LaunchedEffect(clock) { renderer.clock = clock }

        // Clock digits: drawn off the main thread once a minute (24-hour HH:MM), only while resumed.
        LaunchedEffect(clock, size) {
            if (!clock || size.width <= 0 || size.height <= 0) return@LaunchedEffect
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    val now = LocalTime.now()
                    val text = "${now.hour / 10}${now.hour % 10}:${now.minute / 10}${now.minute % 10}"
                    renderer.setPendingMask(withContext(Dispatchers.Default) { clockMask(text, size.width.toFloat() / size.height) })
                    delay(max(200L, (60 - now.second) * 1000L - now.nano / 1_000_000))
                }
            }
        }

        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(factory = { view }, modifier = Modifier.fillMaxSize().onSizeChanged { size = it })

            if (failed) {
                Text(
                    res.getString(R.string.no_graphics), Modifier.align(Alignment.Center).padding(32.dp),
                    color = Color.White.copy(alpha = 0.7f), textAlign = TextAlign.Center,
                )
            }

            IconButton(onClick = host::close, modifier = Modifier.safeDrawingPadding().padding(8.dp)) {
                Icon(CloseIcon, contentDescription = res.getString(R.string.close), tint = Color.White.copy(alpha = 0.6f))
            }
            Row(Modifier.align(Alignment.TopEnd).safeDrawingPadding().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                val choose: (Boolean) -> Unit = { c ->
                    clock = c
                    chosen = true
                    // A child of host.scope that starts at once: the host waits for it on close, and taps save in order.
                    host.scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        withContext(NonCancellable) {
                            modeLock.withLock { withContext(Dispatchers.IO) { saveMode(modeFile, if (c) CLOCK else RANDOM) } }
                        }
                    }
                }
                ModeLabel(res.getString(R.string.random), !clock) { choose(false) }
                Text("·", color = Color.White.copy(alpha = 0.25f), fontSize = 13.sp)
                ModeLabel(res.getString(R.string.clock), clock) { choose(true) }
            }
        }
    }
}

private fun saveMode(file: File, value: String) {
    try {
        val tmp = File(file.parentFile, ".mode.tmp")
        tmp.writeText(value)
        if (!tmp.renameTo(file)) {
            file.writeText(value)
            tmp.delete()
        }
    } catch (_: IOException) { }
}

@Composable
private fun ModeLabel(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = Color.White.copy(alpha = if (selected) 0.5f else 0.25f),
        fontSize = 13.sp,
        modifier = Modifier
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 14.dp),
    )
}

private const val CLOCK = "clock"
private const val RANDOM = "random"

private val CloseIcon = ImageVector.Builder("Close", 24.dp, 24.dp, 24f, 24f).apply {
    path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
        moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f)
    }
}.build()
