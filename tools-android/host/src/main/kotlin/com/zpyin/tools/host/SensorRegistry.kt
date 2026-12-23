package com.zpyin.tools.host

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
