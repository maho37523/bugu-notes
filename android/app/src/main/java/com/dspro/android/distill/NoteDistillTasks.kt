package com.dspro.android.distill

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Deletion excludes new work for the same note until its database and file changes finish. */
internal class NoteDistillTasks {
    private val active = mutableMapOf<String, MutableSet<Job>>()
    private val stopping = mutableSetOf<String>()
    private val noteLocks = mutableMapOf<String, Mutex>()

    private fun lockFor(id: String) = synchronized(this) { noteLocks.getOrPut(id) { Mutex() } }

    fun cancelRunning(id: String) {
        synchronized(this) { active[id]?.toList().orEmpty() }.forEach { it.cancel() }
    }

    suspend fun run(id: String, action: suspend () -> Unit): Boolean = supervisorScope {
        val task = async(start = CoroutineStart.LAZY) { action() }
        val accepted = synchronized(this@NoteDistillTasks) {
            if (id in stopping) false else active.getOrPut(id) { mutableSetOf() }.add(task)
        }
        if (!accepted) {
            task.cancel()
            return@supervisorScope false
        }
        try {
            task.await()
            true
        } catch (error: CancellationException) {
            // A cancelled child is expected when the note is deleted. Parent cancellation still propagates.
            if (task.isCancelled && coroutineContext[Job]?.isActive == true) false else throw error
        } finally {
            synchronized(this@NoteDistillTasks) {
                active[id]?.let { running ->
                    running.remove(task)
                    if (running.isEmpty()) active.remove(id)
                }
            }
        }
    }

    suspend fun stop(id: String, action: suspend () -> Unit) = stopAll(listOf(id), action)

    suspend fun <T> stopAll(ids: Collection<String>, action: suspend () -> T): T {
        val distinct = ids.distinct()
        if (distinct.isEmpty()) return action()
        return if (distinct.size == 1) {
            lockFor(distinct.single()).withLock { awaitStopped(distinct, action) }
        } else {
            awaitStopped(distinct, action)
        }
    }

    private suspend fun <T> awaitStopped(ids: Collection<String>, action: suspend () -> T): T {
        val running = synchronized(this) {
            stopping.addAll(ids)
            ids.flatMap { active[it].orEmpty() }
        }
        try {
            return withContext(NonCancellable) {
                running.forEach { it.cancel() }
                withTimeoutOrNull(JOIN_TIMEOUT_MS) { running.forEach { it.join() } }
                action()
            }
        } finally {
            synchronized(this) { stopping.removeAll(ids.toSet()) }
        }
    }

    private companion object {
        const val JOIN_TIMEOUT_MS = 1_500L
    }
}