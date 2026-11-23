package com.dspro.android.distill

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteDistillTasksCancelTest {
    @Test fun cancellingOneNoteDoesNotBlockAnother() = runBlocking {
        val tasks = NoteDistillTasks()
        val blockStarted = CompletableDeferred<Unit>()
        val blockHold = CompletableDeferred<Unit>()
        val otherStarted = CompletableDeferred<Unit>()
        val otherFinished = CompletableDeferred<Unit>()

        val blockJob = launch {
            tasks.run("block-a") {
                blockStarted.complete(Unit)
                blockHold.await()
            }
        }
        withTimeout(2_000) { blockStarted.await() }

        val otherJob = launch {
            tasks.run("block-b") {
                otherStarted.complete(Unit)
                otherFinished.complete(Unit)
            }
        }
        withTimeout(2_000) { otherStarted.await() }

        val stopOther = async { tasks.stop("block-b") { } }
        withTimeout(2_000) {
            stopOther.await()
            otherFinished.await()
            otherJob.join()
        }

        tasks.cancelRunning("block-a")
        val stopBlock = async { tasks.stop("block-a") { } }
        withTimeout(2_000) {
            stopBlock.await()
            blockJob.join()
        }
        assertTrue(blockHold.isActive)
    }

    @Test fun cancelRunningInterruptsWithoutWaitingForStop() = runBlocking {
        val tasks = NoteDistillTasks()
        val gate = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        val job = launch {
            tasks.run("note") {
                gate.complete(Unit)
                try {
                    delay(Long.MAX_VALUE)
                } catch (_: kotlinx.coroutines.CancellationException) {
                    cancelled.complete(Unit)
                }
            }
        }
        gate.await()
        tasks.cancelRunning("note")
        withTimeout(1_500) { cancelled.await() }
        job.join()
        assertTrue(cancelled.isCompleted)
    }
}