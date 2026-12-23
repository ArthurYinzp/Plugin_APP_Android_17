package com.zpyin.tools.host

import org.junit.Assert.assertEquals
import org.junit.Test

class SensorRegistryTest {
    @Test
    fun reregisteringWhileResumedUnregistersBeforeRegisteringNewRate() {
        val events = mutableListOf<String>()
        val reg = SensorRegistry<String, String>(
            doRegister = { s, l, p, lat -> events += "reg:$s:$l:$p:$lat" },
            doUnregisterSensor = { l, s -> events += "unregSensor:$l:$s" },
            doUnregisterAll = { l -> events += "unregAll:$l" },
        )

        val accel = "accel"
        val listener = "L1"
        reg.onResume()
        reg.register(accel, listener, periodUs = 20_000, maxLatencyUs = 0)
        reg.register(accel, listener, periodUs = 10_000, maxLatencyUs = 50_000)

        assertEquals(
            listOf(
                "reg:accel:L1:20000:0",
                "unregSensor:L1:accel",
                "reg:accel:L1:10000:50000",
            ),
            events,
        )
    }

    @Test
    fun pauseAndResumeToggleActiveRegistrationsAndRespectUnregister() {
        val events = mutableListOf<String>()
        val reg = SensorRegistry<String, String>(
            doRegister = { s, l, p, lat -> events += "reg:$s:$l:$p:$lat" },
            doUnregisterSensor = { l, s -> events += "unregSensor:$l:$s" },
            doUnregisterAll = { l -> events += "unregAll:$l" },
        )

        // Registered before resume: deferred until onResume
        reg.register("gyro", "L1", 20_000, 0)
        assertEquals(emptyList<String>(), events)

        reg.onResume()
        assertEquals(listOf("reg:gyro:L1:20000:0"), events)

        reg.onPause()
        assertEquals(listOf("reg:gyro:L1:20000:0", "unregAll:L1"), events)

        // Unregistered while paused: must not re-register on next resume
        reg.unregister("L1")
        events.clear()
        reg.onResume()
        assertEquals(emptyList<String>(), events)
    }
}
