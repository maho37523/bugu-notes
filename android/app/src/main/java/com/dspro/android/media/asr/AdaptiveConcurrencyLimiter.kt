package com.dspro.android.media.asr

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

internal class AdaptiveConcurrencyLimiter {
    private data class State(val limit: Int = MAX_PARALLELISM, val active: Int = 0)

    private val state = MutableStateFlow(State())
    private var consecutiveSuccesses = 0
    private var consecutiveLimits = 0
    val limit: Int get() = state.value.limit

    suspend fun <T> withPermit(action: suspend () -> T): T {
        while (true) {
            val available = state.first { it.active < it.limit }
            if (state.compareAndSet(available, available.copy(active = available.active + 1))) break
        }
        try {
            return action()
        } finally {
            while (true) {
                val current = state.value
                if (state.compareAndSet(current, current.copy(active = current.active - 1))) break
            }
        }
    }

    @Synchronized
    fun throttled() {
        consecutiveSuccesses = 0
        consecutiveLimits++
        updateLimit { limit -> minOf(limit, maxOf(if (consecutiveLimits >= 2) 1 else 2, limit / 2)) }
    }

    @Synchronized
    fun succeeded() {
        consecutiveLimits = 0
        if (++consecutiveSuccesses == 4) {
            consecutiveSuccesses = 0
            updateLimit { minOf(it + 1, MAX_PARALLELISM) }
        }
    }

    private fun updateLimit(change: (Int) -> Int) {
        while (true) {
            val current = state.value
            if (state.compareAndSet(current, current.copy(limit = change(current.limit)))) return
        }
    }

    companion object {
        const val MAX_PARALLELISM = 4
    }
}
