package com.dspro.android.media.asr

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal class BatchAsrUploadHeartbeat(
    private val lock: Any,
    private val publish: (change: () -> Unit) -> Unit,
    private val onWaitDetail: (elapsedSec: Int) -> Unit,
) {
    private var inFlightUploads = 0
    private var lastProgressAtMs = 0L
    private var retrying = false

    fun uploadStarting() = synchronized(lock) {
        inFlightUploads++
        if (inFlightUploads == 1) lastProgressAtMs = System.currentTimeMillis()
    }

    fun uploadFinished() = synchronized(lock) {
        inFlightUploads = (inFlightUploads - 1).coerceAtLeast(0)
    }

    fun noteUploadSuccess() = synchronized(lock) {
        lastProgressAtMs = System.currentTimeMillis()
        retrying = false
    }

    fun markRetrying() = synchronized(lock) { retrying = true }

    fun start(scope: CoroutineScope): Job = scope.launch {
        while (isActive) {
            delay(1_000)
            val elapsedSec = synchronized(lock) {
                if (inFlightUploads <= 0 || retrying) return@synchronized null
                val elapsed = ((System.currentTimeMillis() - lastProgressAtMs) / 1_000L).toInt()
                if (elapsed < 2) null else elapsed
            } ?: continue
            publish { onWaitDetail(elapsedSec) }
        }
    }
}