package com.zpyin.tools.host

import org.junit.Assert.assertEquals
import org.junit.Test

class ProcessLifetimeTest {
    private val queued = mutableListOf<Runnable>()
    private var exits = 0
    private val lifetime = ProcessLifetime(schedule = { queued += it }, cancel = { queued -= it }, exit = { exits++ })

    private fun runQueued() = queued.toList().also { queued.clear() }.forEach(Runnable::run)

    @Test
    fun exitsOnceAfterTheLastScreenIsClosed() {
        lifetime.acquire(); lifetime.acquire()
        lifetime.release(exitWhenIdle = true)
        runQueued()
        assertEquals(0, exits)
        lifetime.release(exitWhenIdle = true)
        runQueued()
        assertEquals(1, exits)
    }

    @Test
    fun openingAnotherPluginDuringTheDelayCancelsTheExit() {
        lifetime.acquire()
        lifetime.release(exitWhenIdle = true)
        lifetime.acquire()
        runQueued()
        assertEquals(0, exits)
    }

    @Test
    fun runningTaskKeepsTheProcessAfterItsScreenCloses() {
        lifetime.acquire() // screen
        lifetime.acquire() // task
        lifetime.release(exitWhenIdle = true) // screen closed
        runQueued()
        assertEquals(0, exits)
        lifetime.release(exitWhenIdle = true) // task finished
        runQueued()
        assertEquals(1, exits)
    }

    @Test
    fun screenDestroyedByTheSystemDoesNotExit() {
        lifetime.acquire()
        lifetime.release(exitWhenIdle = false)
        runQueued()
        assertEquals(0, exits)
    }
}
