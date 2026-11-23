package com.dspro.android.media.asr

import android.content.Context

internal class AsrDurationEmaStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(key: String): AsrEmaState? {
        val sec = prefs.getFloat("${key}_sec", -1f).takeIf { it >= 0 }?.toDouble() ?: return null
        val count = prefs.getInt("${key}_count", 0)
        if (count <= 0) return null
        return AsrEmaState(sec, count)
    }

    fun save(key: String, state: AsrEmaState): Boolean {
        return prefs.edit()
            .putFloat("${key}_sec", state.secPerHour.toFloat())
            .putInt("${key}_count", state.sampleCount)
            .commit()
    }

    fun record(config: CloudAsrConfig, audioDurationMs: Long, elapsedMs: Long, localOffline: Boolean = false) {
        val storageKey = AsrDurationEstimator.storageKey(config.preset, config.model, localOffline)
        val next = AsrDurationEstimator.updateEma(load(storageKey), audioDurationMs, elapsedMs) ?: return
        save(storageKey, next)
    }

    companion object {
        private const val PREFS = "bugu_asr_duration_ema"
    }
}