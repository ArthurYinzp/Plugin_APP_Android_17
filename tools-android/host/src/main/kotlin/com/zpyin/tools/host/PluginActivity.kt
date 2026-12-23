package com.zpyin.tools.host

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.hardware.Sensor
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.zpyin.tools.R
import com.zpyin.tools.sdk.PluginContract
import com.zpyin.tools.sdk.PluginHost
import com.zpyin.tools.sdk.TaskScope
import com.zpyin.tools.sdk.TaskType
import com.zpyin.tools.sdk.ToolPlugin
import com.zpyin.tools.sdk.ToolsTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Hosts a plugin in the separate :plugin process:
 * - Plugin code is loaded only when opened (DexClassLoader, parent = host, one copy of shared libraries).
 * - A plugin crash only takes down this process, never the host.
 * - When the last plugin screen closes and no task started by the user is running, the process exits,
 *   returning all memory and leaving no work.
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

    private val permissionLock = Mutex()
    private var permissionAnswer: CompletableDeferred<Unit>? = null
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            permissionAnswer?.complete(Unit)
            permissionAnswer = null
        }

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

    override fun onCreate(savedInstanceState: Bundle?) {
        enableStrictModeIfDebuggable(this)
        enableTransparentEdgeToEdge()
        super.onCreate(savedInstanceState)
        PluginProcess.lifetime.acquire()
        val pluginId = intent.getStringExtra(PluginLayout.EXTRA_ID)?.takeIf { PluginContract.ID_PATTERN.matches(it) }
            ?: return finish()
        id = pluginId
        registerReceiver(closeReceiver, IntentFilter(PluginLayout.ACTION_CLOSE_PLUGIN), RECEIVER_NOT_EXPORTED)
        closeReceiverRegistered = true
        PluginProcess.enter(this, pluginId)

        setContent { ToolsTheme { plugin?.Content(this@PluginActivity) } }
        val config = Configuration(resources.configuration)
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { runCatching { PluginLoader.load(this@PluginActivity, pluginId, config) } }
            loaded.onSuccess {
                resolvedStorageDir = it.storageDir
                app = it.app
                res = it.resources
                plugin = it.plugin
                val now = resources.configuration
                if (now.diff(config) != 0) refreshResources(now) // changed while loading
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
        refreshResources(newConfig)
    }

    private fun refreshResources(config: Configuration) {
        val info = app ?: return // still loading: checked again once loaded
        val gen = ++configGen
        val copy = Configuration(config)
        lifecycleScope.launch {
            val updated = withContext(Dispatchers.IO) {
                runCatching { PluginLoader.resources(this@PluginActivity, info, copy) }.getOrNull()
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
        super.onDestroy()
        // Only locals below, so a slow write can't hold on to this Activity through the wait itself.
        val work = lifecycleScope.coroutineContext.job
        val exit = isFinishing && !isChangingConfigurations
        val app = applicationContext
        val pluginId = id
        CoroutineScope(Dispatchers.Main.immediate).launch {
            PluginProcess.lifetime.releaseAfter(work, exit) { pluginId?.let { PluginProcess.leave(app, it) } }
        }
    }

    /** The notification of a running task reuses the top plugin screen; open another one if it shows a different plugin. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val requested = intent.getStringExtra(PluginLayout.EXTRA_ID) ?: return
        if (requested != id) startActivity(intent(this, requested))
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

    override suspend fun requestPermissions(vararg permissions: String): Boolean =
        withContext(Dispatchers.Main.immediate) {
            permissionLock.withLock { // the system shows one request at a time
                permissionAnswer?.await() // still open for a caller that was cancelled
                val missing = permissions.filterNot(::isGranted)
                if (missing.isNotEmpty()) {
                    val answered = CompletableDeferred<Unit>().also { permissionAnswer = it }
                    permissionLauncher.launch(missing.toTypedArray())
                    answered.await()
                }
                permissions.all(::isGranted)
            }
        }

    private fun isGranted(permission: String) =
        checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    override fun startTask(type: TaskType, title: String, block: suspend TaskScope.() -> Unit): Job {
        check(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) { "Start tasks while the plugin is visible" }
        return PluginTaskService.start(this, PluginTask(checkNotNull(id), type, title, block))
    }

    override val runningTask: Job? get() = id?.let(PluginTaskService::running)

    override fun close() = finish()

    companion object {
        fun intent(context: Context, id: String): Intent =
            Intent(context, PluginActivity::class.java).putExtra(PluginLayout.EXTRA_ID, id)
    }
}
