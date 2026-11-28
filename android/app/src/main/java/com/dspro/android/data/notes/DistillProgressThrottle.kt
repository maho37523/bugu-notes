package com.dspro.android.data.notes

internal class DistillProgressThrottle(private val minIntervalMs: Long = 450L) {
    private var lastEmitMs = 0L

    fun emit(force: Boolean = false, publish: () -> Unit) {
        val now = System.currentTimeMillis()
        if (force || now - lastEmitMs >= minIntervalMs) {
            lastEmitMs = now
            publish()
        }
    }
}