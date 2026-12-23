package com.zpyin.tools.host

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.content.res.Resources
import android.hardware.Sensor
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.zpyin.tools.R
import com.zpyin.tools.sdk.PluginContract
import com.zpyin.tools.sdk.PluginHost
import com.zpyin.tools.sdk.ToolPlugin
import com.zpyin.tools.sdk.ToolsTheme
import dalvik.system.DexClassLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Hosts a plugin in the separate :plugin process:
 * - Plugin code is loaded only when opened (DexClassLoader, parent = host, one copy of shared libraries).
 * - A plugin crash only takes down this process, never the host.
 * - When the last plugin screen closes the process exits, returning all memory and leaving no work.
 */
class PluginActivity : ComponentActivity(), PluginHost {
    private var plugin by mutableStateOf<ToolPlugin?>(null)
    /** Plugin resources; state, so plugin UI re-reads strings when the configuration (e.g. locale) changes. */
    private var res by mutableStateOf<Resources?>(null)
    private var app: ApplicationInfo? = null
    private var resolvedStorageDir: File? = null
    private var id: String? = null
    private var configGen = 0
    private var darkSystemBars: Boolean? = null
    private var closeReceiverRegistered = false

    private val closeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getStringExtra(PluginLayout.EXTRA_ID) == id) finish()
        }
    }

    private val sensorManager by lazy { getSystemService(SENSOR_SERVICE) as SensorManager }
    private val sensorRegistry by lazy {
        SensorRegistry<Sensor, SensorEventListener>(
            doRegister = { sensor, listener, periodUs, latencyUs ->
                sensorManager.registerListener(listener, sensor, periodUs, latencyUs)
            },
            doUnregisterSensor = { listener, sensor ->
                sensorManager.unregisterListener(listener, sensor)
            },
            doUnregisterAll = { listener ->
                sensorManager.unregisterListener(listener)
            },
        )
    }

    private class LoadedPlugin(
        val plugin: ToolPlugin,
        val app: ApplicationInfo,
        val resources: Resources,
        val storageDir: File,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        enableStrictModeIfDebuggable(this)
        enableTransparentEdgeToEdge()
        super.onCreate(savedInstanceState)
        cancelPendingExit()
        open++
        val pluginId = intent.getStringExtra(PluginLayout.EXTRA_ID)?.takeIf { PluginContract.ID_PATTERN.matches(it) }
            ?: return finish()
        id = pluginId
        registerReceiver(closeReceiver, IntentFilter(PluginLayout.ACTION_CLOSE_PLUGIN), RECEIVER_NOT_EXPORTED)
        closeReceiverRegistered = true
        registerCrashHandler(pluginId)

        setContent { ToolsTheme { plugin?.Content(this@PluginActivity) } }
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { runCatching { load(pluginId) } }
            loaded.onSuccess {
                resolvedStorageDir = it.storageDir
                app = it.app
                res = it.resources
                plugin = it.plugin
            }.onFailure {
                Toast.makeText(this@PluginActivity, getString(R.string.open_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_LONG).show()
                finish()
            }
        }
    }

    /** Rotation, resizing, dark mode etc. are handled in place (see manifest): plugin UI state survives. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        enableTransparentEdgeToEdge(darkSystemBars) // preserves plugin bar-icon override across theme switches
        val info = app ?: return
        val gen = ++configGen
        val copy = Configuration(newConfig)
        lifecycleScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runCatching { packageManager.getResourcesForApplication(info, copy) }.getOrNull()
            }
            if (updated != null && gen == configGen) res = updated
        }
    }

    override fun onResume() {
        super.onResume()
        sensorRegistry.onResume()
    }

    override fun onPause() {
        sensorRegistry.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        sensorRegistry.clear()
        if (closeReceiverRegistered) {
            closeReceiverRegistered = false
            unregisterReceiver(closeReceiver)
        }
        id?.let(::unregisterActiveId)
        super.onDestroy()
        if (--open == 0 && isFinishing && !isChangingConfigurations) scheduleProcessExit()
    }

    // ── PluginHost ──────────────────────────────────────────────────────────

    override val context: Context get() = this
    override val pluginResources: Resources get() = checkNotNull(res)
    /** Created off the main thread in [load] before [ToolPlugin.Content] runs (no main-thread I/O). */
    override val storageDir: File get() = checkNotNull(resolvedStorageDir)
    override val scope: CoroutineScope get() = lifecycleScope

    override fun whileResumed(block: suspend CoroutineScope.() -> Unit): Job =
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.RESUMED, block) }

    override fun registerSensor(sensor: Sensor, listener: SensorEventListener, periodUs: Int, maxLatencyUs: Int) =
        sensorRegistry.register(sensor, listener, periodUs, maxLatencyUs)

    override fun unregisterSensor(listener: SensorEventListener) =
        sensorRegistry.unregister(listener)

    override fun setDarkSystemBars(dark: Boolean?) {
        darkSystemBars = dark
        enableTransparentEdgeToEdge(dark)
    }

    override fun close() = finish()

    /** Records an uncaught crash (active plugin id + stack trace) for the host to show, then lets it proceed. */
    private fun registerCrashHandler(pluginId: String) {
        val install = synchronized(activeIds) {
            activeIds += pluginId
            val shouldInstall = !crashHandlerInstalled
            crashHandlerInstalled = true
            shouldInstall
        }
        if (!install) return
        val file = PluginLayout.crashFile(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val blamed = synchronized(activeIds) { activeIds.lastOrNull() }.orEmpty()
                file.parentFile?.mkdirs()
                file.writeText(blamed + "\n" + e.stackTraceToString())
            } catch (_: Exception) {}
            previous?.uncaughtException(t, e)
        }
    }

    // ── Loading ───────────────────────────────────────────────────────────────

    /** Off the main thread: reads metadata, creates the class loader and the entry object. */
    private fun load(id: String): LoadedPlugin {
        val dir = PluginLayout.pluginDir(this, id)
        val apk = File(dir, PluginLayout.APK)
        check(apk.isFile) { "Plugin package missing" }
        val dataDir = PluginLayout.dataDir(this, id).apply { mkdirs() }
        val meta = PluginLayout.readMeta(File(dir, PluginLayout.META))
        check(PluginContract.isCompatible(meta.api)) { getString(R.string.import_incompatible, meta.api) }
        check(meta.entry.isNotEmpty()) { "Plugin metadata missing entry class" }

        val key = "$id@${apk.lastModified()}:${apk.length()}"
        val loader = synchronized(loaders) {
            loaders.getOrPut(key) {
                loaders.keys.removeAll { it.startsWith("$id@") } // drop the loader of an older version
                DexClassLoader(apk.path, null, File(dir, PluginLayout.LIB).path, javaClass.classLoader)
            }
        }
        val cls = loader.loadClass(meta.entry)
        check(ToolPlugin::class.java.isAssignableFrom(cls)) {
            "${cls.name} does not implement ${ToolPlugin::class.java.name} (plugin built without the SDK R8 rules?)"
        }
        val entry = cls.getDeclaredConstructor().newInstance() as ToolPlugin

        val app = checkNotNull(packageManager.archiveInfo(apk.path, 0)?.applicationInfo)
        app.sourceDir = apk.path
        app.publicSourceDir = apk.path
        val pluginRes = packageManager.getResourcesForApplication(app, resources.configuration)
        return LoadedPlugin(entry, app, pluginRes, dataDir)
    }

    companion object {
        private var open = 0
        private var crashHandlerInstalled = false
        private val activeIds = ArrayList<String>()
        private val mainHandler = Handler(Looper.getMainLooper())
        private var pendingExit: Runnable? = null
        /** Reuses the class loader when a plugin is reopened in the same process (the key changes on update). */
        private val loaders = HashMap<String, ClassLoader>()

        private fun unregisterActiveId(pluginId: String) {
            synchronized(activeIds) {
                val idx = activeIds.lastIndexOf(pluginId)
                if (idx >= 0) activeIds.removeAt(idx)
            }
        }

        private fun cancelPendingExit() {
            pendingExit?.let(mainHandler::removeCallbacks)
            pendingExit = null
        }

        /**
         * Lets ActivityThread finish reporting activityDestroyed to AMS and gives brief in-flight
         * plugin file writes time to flush before terminating the :plugin process.
         */
        private fun scheduleProcessExit() {
            cancelPendingExit()
            val task = Runnable {
                pendingExit = null
                if (open == 0) Process.killProcess(Process.myPid())
            }
            pendingExit = task
            mainHandler.postDelayed(task, 250L)
        }

        fun intent(context: Context, id: String): Intent =
            Intent(context, PluginActivity::class.java).putExtra(PluginLayout.EXTRA_ID, id)
    }
}

/**
 * Tracks plugin sensor subscriptions so sensors run only while resumed, and re-registering the same
 * (sensor, listener) unregisters first so updated period/latency takes effect on SensorManager.
 */
internal class SensorRegistry<S : Any, L : Any>(
    private val doRegister: (S, L, Int, Int) -> Unit,
    private val doUnregisterSensor: (L, S) -> Unit,
    private val doUnregisterAll: (L) -> Unit,
) {
    private class Entry<S, L>(val sensor: S, val listener: L, val periodUs: Int, val latencyUs: Int)

    private val entries = mutableListOf<Entry<S, L>>()
    private var resumed = false

    fun onResume() {
        resumed = true
        for (e in entries.toList()) doRegister(e.sensor, e.listener, e.periodUs, e.latencyUs)
    }

    fun onPause() {
        resumed = false
        for (e in entries.toList()) doUnregisterAll(e.listener)
    }

    fun register(sensor: S, listener: L, periodUs: Int, maxLatencyUs: Int) {
        val existed = entries.removeAll { it.sensor === sensor && it.listener === listener }
        entries += Entry(sensor, listener, periodUs, maxLatencyUs)
        if (resumed) {
            if (existed) doUnregisterSensor(listener, sensor)
            doRegister(sensor, listener, periodUs, maxLatencyUs)
        }
    }

    fun unregister(listener: L) {
        entries.removeAll { it.listener === listener }
        doUnregisterAll(listener)
    }

    fun clear() {
        resumed = false
        entries.clear()
    }
}
