package com.zpyin.tools.host

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Looper
import com.zpyin.tools.sdk.TaskType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController

@RunWith(RobolectricTestRunner::class)
class PluginTaskServiceTest {
    private lateinit var app: Application
    private lateinit var service: ServiceController<PluginTaskService>

    @Before
    fun setUp() {
        app = RuntimeEnvironment.getApplication()
        service = Robolectric.buildService(PluginTaskService::class.java).create()
        PluginProcess.lifetime.acquire() // an open screen, so the test process is never asked to exit
    }

    @After
    fun tearDown() {
        service.destroy()
    }

    private fun settle(done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
        error("Timed out")
    }

    @Test
    fun taskRunsInTheForegroundUntilStoppedFromTheNotification() {
        val started = CompletableDeferred<Unit>()
        val saved = CompletableDeferred<Unit>()
        val task = PluginTask("demo", TaskType.MEDIA_PROCESSING, "Transcribing") {
            update("half", 0.5f)
            started.complete(Unit)
            try { awaitCancellation() } finally { saved.complete(Unit) }
        }
        val job = PluginTaskService.start(app, task)
        service.startCommand(0, 1)
        runBlocking { withTimeout(5_000) { started.await() } }

        assertEquals(1, shadowOf(service.get()).lastForegroundNotificationId)
        assertSame(job, PluginTaskService.running("demo"))
        assertNull(PluginTaskService.running("other"))
        val second = PluginTask("other", TaskType.MEDIA_PROCESSING, "Second") {}
        assertTrue(runCatching { PluginTaskService.start(app, second) }.exceptionOrNull() is IllegalStateException)

        service.withIntent(Intent("com.zpyin.tools.action.STOP_TASK")).startCommand(0, 2)
        settle { PluginTaskService.running("demo") == null }
        assertTrue(job.isCancelled)
        assertTrue(saved.isCompleted)
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
    }

    @Test
    fun finishedTaskStopsTheService() {
        PluginTaskService.start(app, PluginTask("demo", TaskType.MEDIA_PROCESSING, "Quick") {})
        service.startCommand(0, 1)
        settle { PluginTaskService.running("demo") == null }
        assertTrue(shadowOf(service.get()).isStoppedBySelf)
    }

    @Test
    fun longRunningTaskHasNoTimeLimitOnItsWakeLock() {
        PluginTaskService.start(app, PluginTask("vm", TaskType.LONG_RUNNING, "Ubuntu") { awaitCancellation() })
        service.startCommand(0, 1)
        settle { PluginTaskService.running("vm")?.isActive == true }
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE, service.get().foregroundServiceType)
        PluginTaskService.running("vm")!!.cancel()
        settle { PluginTaskService.running("vm") == null }
    }

    @Test
    fun microphoneTaskNeedsThePermissionFirst() {
        val task = PluginTask("demo", TaskType.MICROPHONE, "Recording") {}
        assertTrue(runCatching { PluginTaskService.start(app, task) }.exceptionOrNull() is SecurityException)
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        PluginTaskService.start(app, task)
        service.startCommand(0, 1)
        settle { PluginTaskService.running("demo") == null }
    }
}
