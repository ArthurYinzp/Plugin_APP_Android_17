package com.zpyin.tools.sdk

import android.content.Context
import android.content.res.Resources
import android.hardware.Sensor
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import java.io.File

/**
 * Plugin entry point. The host loads plugin code and creates this class (public no-arg constructor)
 * only when the user opens the plugin; on close the whole plugin process exits, leaving no work behind.
 */
interface ToolPlugin {
    @Composable
    fun Content(host: PluginHost)
}

/** What the host offers a plugin. Call everything on the main thread. */
interface PluginHost {
    /** The current Activity. */
    val context: Context

    /** The plugin package's own resources (read strings, drawables etc. with the plugin's R). */
    val pluginResources: Resources

    /** Private data directory, deleted together with the plugin. Persist changes atomically on pause. */
    val storageDir: File

    /**
     * Scope tied to the plugin screen (cancelled on destroy, after which the :plugin process exits
     * ~250 ms later). Move heavy work to Dispatchers.Default and use NonCancellable only for brief
     * atomic writes during pause/close.
     */
    val scope: CoroutineScope

    /** Foreground-only work: [block] starts on every resume and is cancelled on pause. */
    fun whileResumed(block: suspend CoroutineScope.() -> Unit): Job

    /**
     * Registers a sensor while resumed and unregisters it automatically in the background.
     * Re-registering the same (sensor, listener) updates its rate/latency.
     * Pick the lowest rate that works; [maxLatencyUs] > 0 batches events so the CPU wakes less.
     */
    fun registerSensor(
        sensor: Sensor,
        listener: SensorEventListener,
        periodUs: Int = SensorManager.SENSOR_DELAY_UI,
        maxLatencyUs: Int = 0,
    )

    fun unregisterSensor(listener: SensorEventListener)

    /**
     * Overrides system bar icon tone for fixed-background screens (e.g. always-black OLED canvases).
     * Pass `true` for a dark background (light icons), `false` for a light background (dark icons),
     * or `null` to follow the system light/dark theme again.
     */
    fun setDarkSystemBars(dark: Boolean?) {}

    /** Closes the plugin. */
    fun close()
}
