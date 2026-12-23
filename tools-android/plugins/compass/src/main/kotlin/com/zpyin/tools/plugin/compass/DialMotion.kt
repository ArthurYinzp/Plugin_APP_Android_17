package com.zpyin.tools.plugin.compass

import android.view.View
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.exp

/**
 * Smooth dial and bubble motion driven by one frame loop. Each frame steps a critically damped
 * spring towards the latest reading using the real frame time, so new readings (50 Hz) never restart
 * anything and every display frame (120 Hz) moves. Once everything has settled the loop suspends
 * until the next reading: a still device draws no frames.
 */
@Stable
internal class DialMotion {
    /** Unwrapped heading in degrees (may leave 0..360) so the dial always turns the short way. */
    var angle by mutableFloatStateOf(0f)
        private set
    var bubbleX by mutableFloatStateOf(0f)
        private set
    var bubbleY by mutableFloatStateOf(0f)
        private set
    var ready by mutableStateOf(false)
        private set

    /** [view] gets a high frame-rate vote while moving (adaptive refresh may otherwise run small layers at 60 Hz). */
    suspend fun run(sensor: CompassSensor, view: View) {
        try {
            if (!ready) {
                angle = snapshotFlow { sensor.heading }.first { it >= 0f }
                bubbleX = sensor.tiltX
                bubbleY = sensor.tiltY
                ready = true
            }
            var velocity = 0f
            while (true) {
                val heading = sensor.heading
                val tiltX = sensor.tiltX
                val tiltY = sensor.tiltY
                val target = angle + (((heading - angle.mod(360f)) + 540f) % 360f) - 180f
                val settled = abs(target - angle) < 0.02f && abs(velocity) < 0.05f &&
                    abs(tiltX - bubbleX) < 0.0005f && abs(tiltY - bubbleY) < 0.0005f
                if (settled) {
                    angle = target; bubbleX = tiltX; bubbleY = tiltY; velocity = 0f
                    lastFrame = 0L
                    view.preferHighFrameRate(false)
                    snapshotFlow { sensor.heading != heading || sensor.tiltX != tiltX || sensor.tiltY != tiltY }.first { it }
                    continue
                }
                view.preferHighFrameRate(true)
                withFrameNanos { now ->
                    val dt = if (lastFrame == 0L) 1f / 120f else ((now - lastFrame) / 1e9f).coerceIn(0f, 0.05f)
                    lastFrame = now
                    // Exact step of a critically damped spring (stable for any dt): no overshoot, no wobble.
                    val x = angle - target
                    val decay = exp(-OMEGA * dt)
                    val k = (velocity + OMEGA * x) * dt
                    angle = target + (x + k) * decay
                    velocity = (velocity - OMEGA * k) * decay
                    val follow = 1f - exp(-BUBBLE_RATE * dt)
                    bubbleX += (tiltX - bubbleX) * follow
                    bubbleY += (tiltY - bubbleY) * follow
                }
            }
        } finally {
            lastFrame = 0L
            view.preferHighFrameRate(false)
        }
    }

    private var lastFrame = 0L
    private var highRate = false

    private fun View.preferHighFrameRate(on: Boolean) {
        if (on == highRate) return
        highRate = on
        requestedFrameRate = if (on) View.REQUESTED_FRAME_RATE_CATEGORY_HIGH else View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT
    }

    private companion object {
        const val OMEGA = 20f // rad/s: settles in about 0.25 s, responsive without jitter
        const val BUBBLE_RATE = 12f
    }
}
