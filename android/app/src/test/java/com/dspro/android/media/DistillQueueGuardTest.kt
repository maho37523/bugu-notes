package com.dspro.android.media

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

class DistillQueueGuardTest {
    @Test fun cleanupTimesOutWhenActiveJobStaysHungAndQueueCanAdvance() = runBlocking {
        val order = ConcurrentLinkedQueue<String>()
        val gate = CompletableDeferred<Unit>()
        val stuck = async {
            order.add("active")
            try {
                gate.await()
            } catch (_: CancellationException) {
                withContext(NonCancellable) { delay(10_000) }
            }
            order.add("stuck-tail")
        }
        delay(50)
        stuck.cancel()
        val released = awaitDistillJobCleanup(stuck, timeoutMs = 100)
        assertFalse(released)
        order.add("next")
        withTimeout(500) {
            while (order.size < 2) delay(10)
        }
        assertTrue("next" in order)
        stuck.cancel()
    }

    @Test fun cleanupReturnsTrueWhenJobFinishesWithinGrace() = runBlocking {
        val done = AtomicBoolean()
        val job = async {
            delay(20)
            done.set(true)
        }
        assertTrue(awaitDistillJobCleanup(job, timeoutMs = 2_000))
        assertTrue(done.get())
    }
}