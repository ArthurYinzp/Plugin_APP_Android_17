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

/** What a foreground task does; the system applies different rules to each. */
enum class TaskType {
    /** Records audio. */
    MICROPHONE,

    /** Works through existing audio or video without recording; the system allows about 6 hours a day. */
    MEDIA_PROCESSING,

    /**
     * Keeps something alive that the user started and will stop, such as a virtual machine,
     * a server or a download of several hundred megabytes.
     * No time limit, and the CPU stays awake throughout, so use it only while something really runs. Since API 3.
     */
    LONG_RUNNING,
}

/** Receiver of a foreground task's block. */
interface TaskScope : CoroutineScope {
    /** Updates the notification; [progress] is 0..1, or null for no progress bar. Callable from any thread. */
    fun update(text: String, progress: Float? = null)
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
     * Scope tied to the plugin screen, cancelled on destroy. The :plugin process stays until every
     * coroutine in it has ended, NonCancellable ones included, but at most about 5 seconds. Move heavy
     * work to Dispatchers.Default and use NonCancellable only for brief atomic writes during pause/close.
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

    /**
     * Asks for the given runtime permissions if needed and returns whether all are granted. The host
     * must declare them; it declares RECORD_AUDIO and POST_NOTIFICATIONS. Since API 2.
     */
    suspend fun requestPermissions(vararg permissions: String): Boolean = false

    /**
     * Runs [block] as a foreground task that goes on when the screen is locked or the plugin screen is
     * closed. Only for long work the user explicitly started. Since API 2.
     *
     * - Call while the plugin is visible. MICROPHONE needs RECORD_AUDIO granted first; without
     *   POST_NOTIFICATIONS the task still runs, but its notification is hidden.
     * - One task at a time across all plugins: throws IllegalStateException if one is running.
     * - The user can stop it from the notification, which cancels the returned [Job]. Save results in
     *   storageDir as you go, or in `finally` with NonCancellable.
     * - Don't use this [PluginHost] inside [block], it belongs to the screen; read storageDir beforehand.
     * - [block] runs on Dispatchers.Default. An exception that escapes it counts as a plugin crash.
     */
    fun startTask(type: TaskType, title: String, block: suspend TaskScope.() -> Unit): Job =
        throw UnsupportedOperationException()

    /**
     * This plugin's running task, also after its screen was closed and opened again; null if none.
     * The plugin's `object`s survive as long as the task does, so they can carry live state. Since API 2.
     */
    val runningTask: Job? get() = null

    /** Closes the plugin. */
    fun close()
}
