package com.zpyin.tools.host

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock

/** Process-wide state of the :plugin process: how long it lives and which plugin a crash belongs to. */
internal object PluginProcess {
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Plugin screens and the running task each hold the process. The exit delay lets ActivityThread
     * finish reporting activityDestroyed to AMS and brief in-flight plugin writes finish.
     */
    val lifetime = ProcessLifetime(
        schedule = { mainHandler.postDelayed(it, 250L) },
        cancel = mainHandler::removeCallbacks,
        exit = { Process.killProcess(Process.myPid()) },
    )

    private val activeIds = ArrayList<String>()
    private var crashHandlerInstalled = false

    fun enter(context: Context, pluginId: String) {
        val install = synchronized(activeIds) {
            activeIds += pluginId
            !crashHandlerInstalled.also { crashHandlerInstalled = true }
        }
        if (install) installCrashHandler(context)
        tagProcess(context)
    }

    fun leave(context: Context, pluginId: String) {
        synchronized(activeIds) {
            val idx = activeIds.lastIndexOf(pluginId)
            if (idx >= 0) activeIds.removeAt(idx)
        }
        tagProcess(context)
    }

    private fun currentId(): String = synchronized(activeIds) { activeIds.lastOrNull() }.orEmpty()

    /** The system keeps this tag with the exit record, so the host can name the plugin after a native crash. */
    private fun tagProcess(context: Context) {
        context.getSystemService(ActivityManager::class.java).setProcessStateSummary(currentId().toByteArray())
    }

    /** Records an uncaught crash (active plugin id + stack trace) for the host to show, then lets it proceed. */
    private fun installCrashHandler(context: Context) {
        val file = PluginLayout.crashFile(context)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                file.parentFile?.mkdirs()
                file.writeText(currentId() + "\n" + e.stackTraceToString())
            } catch (_: Exception) {}
            previous?.uncaughtException(t, e)
        }
    }

    /** Called from the host process: whether :plugin exists right now. */
    fun isAlive(context: Context): Boolean =
        context.getSystemService(ActivityManager::class.java).runningAppProcesses.orEmpty()
            .any { it.processName == context.packageName + PluginLayout.PROCESS_SUFFIX }

    /** Blocks until [alive] turns false; returns false if it is still true after [timeoutMs]. */
    fun awaitExit(timeoutMs: Long, alive: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (alive()) {
            if (SystemClock.elapsedRealtime() >= deadline) return false
            Thread.sleep(50)
        }
        return true
    }
}

/** Counts what keeps the process needed; once nothing does, [exit] runs after a short delay. Main thread only. */
internal class ProcessLifetime(
    private val schedule: (Runnable) -> Unit,
    private val cancel: (Runnable) -> Unit,
    private val exit: () -> Unit,
) {
    private var users = 0
    private val exitTask = Runnable { if (users == 0) exit() }

    fun acquire() {
        users++
        cancel(exitTask)
    }

    /** [exitWhenIdle] is false when the system destroyed a screen that the user has not closed. */
    fun release(exitWhenIdle: Boolean) {
        users--
        if (users == 0 && exitWhenIdle) {
            cancel(exitTask)
            schedule(exitTask)
        }
    }
}
