package com.dspro.android.media

import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull

/** Waits for an active distill job to finish cleanup; returns false if the grace window elapses. */
internal suspend fun awaitDistillJobCleanup(job: Job?, timeoutMs: Long = 2_000): Boolean =
    when {
        job == null -> true
        else -> withTimeoutOrNull(timeoutMs) { job.join(); true } == true
    }