package com.zpyin.tools.host

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import com.zpyin.tools.R
import com.zpyin.tools.sdk.TaskScope
import com.zpyin.tools.sdk.TaskType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** One user-started long task of a plugin; runs in :plugin, independent of the plugin screen. */
internal class PluginTask(
    val pluginId: String,
    val type: TaskType,
    val title: String,
    block: suspend TaskScope.() -> Unit,
) {
    @Volatile var text: String = ""
        private set
    @Volatile var progress: Float? = null
        private set
    /** Set by the service while it shows this task. */
    @Volatile var onUpdate: (() -> Unit)? = null

    /** Started by the service. A failure is an ordinary plugin crash: it is recorded and shown by the host. */
    val job: Job = CoroutineScope(SupervisorJob() + Dispatchers.Default).launch(start = CoroutineStart.LAZY) {
        val scope = object : TaskScope, CoroutineScope by this {
            override fun update(text: String, progress: Float?) {
                this@PluginTask.text = text
                this@PluginTask.progress = progress
                onUpdate?.invoke()
            }
        }
        scope.block()
    }
}

/**
 * Foreground service behind PluginHost.startTask. It exists only while a task runs: no task, no
 * service, no wake lock. At most one task runs at a time across all plugins.
 */
class PluginTaskService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    private var lastStartId = 0
    private var renderQueued = false

    private val closeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val task = current ?: return
            if (intent.getStringExtra(PluginLayout.EXTRA_ID) == task.pluginId) task.job.cancel()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val task = pending
        pending = null
        when {
            task != null -> begin(task)
            intent?.action == ACTION_STOP && current != null -> current?.job?.cancel()
            current == null -> stopSelf(startId)
        }
        return START_NOT_STICKY
    }

    private fun begin(task: PluginTask) {
        current = task
        PluginProcess.lifetime.acquire()
        PluginProcess.enter(this, task.pluginId)
        registerReceiver(closeReceiver, IntentFilter(PluginLayout.ACTION_CLOSE_PLUGIN), RECEIVER_NOT_EXPORTED)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.task_channel), NotificationManager.IMPORTANCE_LOW),
        )
        try {
            startForeground(NOTIFICATION_ID, notification(task), serviceType(task.type))
        } catch (e: Exception) { // the system refused (e.g. the app just left the foreground)
            android.util.Log.w("PluginTaskService", "Task not allowed to start", e)
            task.job.cancel()
            finish(task)
            return
        }
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tools:task")
            .apply { if (task.type == TaskType.LONG_RUNNING) acquire() else acquire(MAX_WAKE_MS) }
        task.onUpdate = { mainHandler.post { queueRender(task) } }
        task.job.invokeOnCompletion { mainHandler.post { finish(task) } }
        task.job.start()
    }

    /** Progress may change many times a second; the notification follows at most twice a second. */
    private fun queueRender(task: PluginTask) {
        if (renderQueued) return
        renderQueued = true
        mainHandler.postDelayed({
            renderQueued = false
            if (current === task) {
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(task))
            }
        }, 500L)
    }

    private fun finish(task: PluginTask) {
        if (current !== task) return
        current = null
        task.onUpdate = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        unregisterReceiver(closeReceiver)
        stopForeground(STOP_FOREGROUND_REMOVE)
        PluginProcess.leave(this, task.pluginId)
        PluginProcess.lifetime.release(exitWhenIdle = true)
        stopSelf(lastStartId) // keeps the service if a newer start is already on its way
    }

    /** The system's daily limit for this service type is used up: stop, leaving a moment to save. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        val task = current ?: return stopSelf()
        task.job.cancel()
        mainHandler.postDelayed({ finish(task) }, 3_000L)
    }

    override fun onDestroy() {
        current?.let {
            it.job.cancel()
            finish(it)
        }
        super.onDestroy()
    }

    private fun notification(task: PluginTask): Notification {
        val open = PendingIntent.getActivity(
            this, 0,
            PluginActivity.intent(this, task.pluginId)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 0,
            Intent(this, PluginTaskService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val progress = task.progress
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_task)
            .setContentTitle(task.title)
            .setContentText(task.text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .apply { if (progress != null) setProgress(100, (progress.coerceIn(0f, 1f) * 100).toInt(), false) }
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_task), getString(R.string.task_stop), stop,
                ).build(),
            )
            .build()
    }

    companion object {
        private const val CHANNEL = "tasks"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "com.zpyin.tools.action.STOP_TASK"
        /** Safety net only; the lock is released as soon as the task ends. */
        private const val MAX_WAKE_MS = 12L * 60 * 60 * 1000

        /** Main thread only. [pending] is handed over in-process, because a block can't travel in an Intent. */
        private var pending: PluginTask? = null
        private var current: PluginTask? = null

        internal fun running(pluginId: String): Job? =
            (current ?: pending)?.takeIf { it.pluginId == pluginId }?.job

        /** Call while the app is visible; the service moves itself to the foreground. */
        internal fun start(context: Context, task: PluginTask): Job {
            check(current == null && pending == null) { "Another plugin task is already running" }
            if (task.type == TaskType.MICROPHONE &&
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
            ) {
                throw SecurityException("Request RECORD_AUDIO before starting a microphone task")
            }
            pending = task
            try {
                context.startService(Intent(context, PluginTaskService::class.java))
            } catch (e: Exception) {
                pending = null
                throw e
            }
            return task.job
        }

        private fun serviceType(type: TaskType): Int = when (type) {
            TaskType.MICROPHONE -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            TaskType.MEDIA_PROCESSING -> ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            TaskType.LONG_RUNNING -> ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        }
    }
}
