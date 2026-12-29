package com.zpyin.tools.host

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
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
    fun closedScreenHoldsTheProcessUntilItsLastWriteIsDone() = runBlocking {
        val written = CompletableDeferred<Unit>()
        val screen = CoroutineScope(coroutineContext + Job())
        screen.launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { withContext(NonCancellable) { written.await() } }
        }
        lifetime.acquire()
        screen.cancel()
        val release = launch { lifetime.releaseAfter(screen.coroutineContext.job, exitWhenIdle = true) }
        repeat(5) { yield() }
        assertEquals(0, queued.size)
        written.complete(Unit)
        release.join()
        runQueued()
        assertEquals(1, exits)
    }

    @Test
    fun workThatNeverEndsIsGivenUpAfterTheLimit() = runBlocking {
        lifetime.acquire()
        lifetime.releaseAfter(Job(), exitWhenIdle = true, maxWaitMs = 20)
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
