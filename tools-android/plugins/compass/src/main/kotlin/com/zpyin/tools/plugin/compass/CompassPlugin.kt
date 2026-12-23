package com.zpyin.tools.plugin.compass

import android.content.res.Resources
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.zpyin.tools.sdk.PluginHost
import com.zpyin.tools.sdk.ToolPlugin
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

class CompassPlugin : ToolPlugin {
    @Composable
    override fun Content(host: PluginHost) {
        // Strings come from the plugin's own resources (stringResource() would read the host's).
        val res = host.pluginResources
        val text = remember(res) { Texts(res) }
        val view = LocalView.current
        val compass = remember(host) { CompassSensor(host, view) }
        DisposableEffect(compass) {
            compass.start()
            onDispose { compass.stop() }
        }

        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    IconButton(onClick = host::close) { Icon(CloseIcon, contentDescription = text.close) }
                }
                if (!compass.available) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Text(text.noSensor, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    if (compass.needsCalibration) CalibrationHint(text.calibrate)
                    Compass(compass, text.magneticNorth, Modifier.weight(1f).fillMaxWidth())
                }
            }
        }
    }
}

private class Texts(res: Resources) {
    val title: String = res.getString(R.string.plugin_name)
    val close: String = res.getString(R.string.close)
    val magneticNorth: String = res.getString(R.string.magnetic_north)
    val calibrate: String = res.getString(R.string.calibrate)
    val noSensor: String = res.getString(R.string.no_sensor)
}

@Composable
private fun Compass(compass: CompassSensor, northLabel: String, modifier: Modifier) {
    val view = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val motion = remember { DialMotion() }
    LaunchedEffect(compass, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { motion.run(compass, view) }
    }
    if (!motion.ready) return

    val haptics = LocalHapticFeedback.current
    LaunchedEffect(lifecycle) {
        // A light tick each time the heading crosses N, E, S or W, with ±1.5° hysteresis against boundary jitter.
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var quadrant = floor(motion.angle / 90f).toInt()
            snapshotFlow { motion.angle }.collect { a ->
                val q = floor(a / 90f).toInt()
                if (q != quadrant) {
                    val boundary = if (q > quadrant) q * 90f else quadrant * 90f
                    if (abs(a - boundary) >= 1.5f) {
                        quadrant = q
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    }
                }
            }
        }
    }
    // Only the readout reads these, so animation frames recompose nothing; the text changes per whole degree.
    val degree = remember { derivedStateOf { motion.angle.mod(360f).roundToInt() % 360 } }
    val turn = remember { { motion.angle } }

    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val wide = maxWidth > maxHeight
        val dial = if (wide) min(maxHeight, maxWidth * 0.6f) * 0.85f else min(maxWidth, maxHeight * 0.62f) * 0.9f
        val readout: @Composable () -> Unit = {
            Readout({ degree.value }, northLabel)
            Spacer(Modifier.height(24.dp))
            Level(motion)
        }
        if (wide) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                Dial(turn, dial)
                Spacer(Modifier.width(48.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally) { readout() }
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Dial(turn, dial)
                Spacer(Modifier.height(32.dp))
                readout()
            }
        }
    }
}

@Composable
private fun Readout(degreeOf: () -> Int, northLabel: String) {
    val colors = MaterialTheme.colorScheme
    val degree = degreeOf()
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "$degree°",
            style = MaterialTheme.typography.displayLarge.copy(fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold),
        )
        Text("${POINTS[((degree + 11.25f) / 22.5f).toInt() % 16]}  ·  $northLabel", color = colors.onSurfaceVariant)
    }
}

/** The dial is recorded once (drawWithCache); turning it is only a layer transform, no redraw. */
@Composable
private fun Dial(angle: () -> Float, size: Dp) {
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelMedium.copy(color = colors.onSurfaceVariant)
    val cardinalStyle = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface)
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { rotationZ = -angle() }
                .drawWithCache {
                    val r = this.size.minDimension / 2f
                    val labels = (0 until 360 step 30).map { deg ->
                        val cardinal = deg % 90 == 0
                        val style = if (deg == 0) cardinalStyle.copy(color = NORTH_RED) else if (cardinal) cardinalStyle else labelStyle
                        deg to measurer.measure(if (cardinal) "NESW"[deg / 90].toString() else deg.toString(), style)
                    }
                    onDrawBehind {
                        val c = center
                        drawCircle(colors.outlineVariant, r - 0.5f, style = Stroke(1.dp.toPx()))
                        for (deg in 0 until 360 step 2) {
                            val major = deg % 10 == 0
                            rotate(deg.toFloat(), c) {
                                drawLine(
                                    if (deg == 0) NORTH_RED else if (major) colors.onSurface else colors.outline,
                                    Offset(c.x, c.y - r + 6.dp.toPx()),
                                    Offset(c.x, c.y - r + (if (major) 20.dp else 12.dp).toPx()),
                                    strokeWidth = (if (major) 2.dp else 1.dp).toPx(),
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                        for ((deg, layout) in labels) {
                            val inset = if (deg % 90 == 0) 50.dp.toPx() else 40.dp.toPx()
                            rotate(deg.toFloat(), c) {
                                drawText(layout, topLeft = Offset(c.x - layout.size.width / 2f, c.y - r + inset - layout.size.height / 2f))
                            }
                        }
                    }
                },
        )
        // Fixed lubber line at the top and a centre mark (cached once per size/theme).
        Box(
            Modifier.fillMaxSize().drawWithCache {
                val r = this.size.minDimension / 2f
                val cx = this.size.width / 2f
                val cy = this.size.height / 2f
                val tip = Path().apply {
                    moveTo(cx, cy - r - 2.dp.toPx())
                    lineTo(cx - 7.dp.toPx(), cy - r - 14.dp.toPx())
                    lineTo(cx + 7.dp.toPx(), cy - r - 14.dp.toPx())
                    close()
                }
                val dotRadius = 3.dp.toPx()
                val primary = colors.primary
                val outline = colors.outline
                onDrawBehind {
                    drawPath(tip, primary)
                    drawCircle(outline, dotRadius)
                }
            },
        )
    }
}

/** Bubble level: the bubble drifts towards the raised edge; only its layer moves. */
@Composable
private fun Level(motion: DialMotion) {
    val colors = MaterialTheme.colorScheme
    val ring = 72.dp
    Box(Modifier.size(ring).border(BorderStroke(1.dp, colors.outlineVariant), CircleShape), contentAlignment = Alignment.Center) {
        Box(Modifier.size(20.dp).border(BorderStroke(1.dp, colors.outline), CircleShape))
        Box(
            Modifier.size(14.dp)
                .graphicsLayer {
                    val max = (ring - 14.dp).toPx() / 2f
                    var x = motion.bubbleX / MAX_TILT * max
                    var y = -motion.bubbleY / MAX_TILT * max
                    val d = hypot(x, y)
                    if (d > max) { x *= max / d; y *= max / d }
                    translationX = x
                    translationY = y
                }
                .background(colors.primary, CircleShape),
        )
    }
}

@Composable
private fun CalibrationHint(message: String) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

private val POINTS = arrayOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")
private val NORTH_RED = Color(0xFFEF4444)
private const val MAX_TILT = 0.34f // sin(20°): full bubble deflection

private val CloseIcon = ImageVector.Builder("Close", 24.dp, 24.dp, 24f, 24f).apply {
    path(stroke = SolidColor(Color.Black), strokeLineWidth = 2f, strokeLineCap = StrokeCap.Round) {
        moveTo(6f, 6f); lineTo(18f, 18f); moveTo(18f, 6f); lineTo(6f, 18f)
    }
}.build()
