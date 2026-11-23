package com.dspro.android.media.asr

internal data class AsrEmaState(val secPerHour: Double, val sampleCount: Int)

internal object AsrDurationEstimator {
    const val MIN_AUDIO_MS = 15_000L
    const val MIN_SEC_PER_HOUR = 2.0
    const val MAX_SEC_PER_HOUR = 3600.0
    const val EMA_ALPHA = 0.35

    fun baselineSecPerHour(preset: CloudAsrPreset, modelId: String, localOffline: Boolean = false): IntRange {
        if (localOffline) return 240..600
        return when (preset) {
            CloudAsrPreset.GROQ -> 15..40
            CloudAsrPreset.SILICONFLOW -> when {
                modelId.contains("Diarize", ignoreCase = true) -> 45..90
                else -> 30..75
            }
            CloudAsrPreset.CUSTOM -> 30..90
        }
    }

    fun observeSample(audioDurationMs: Long, elapsedMs: Long): Double? {
        if (audioDurationMs < MIN_AUDIO_MS || elapsedMs <= 0) return null
        val hours = audioDurationMs / 3_600_000.0
        if (hours <= 0) return null
        val secPerHour = (elapsedMs / 1000.0) / hours
        if (secPerHour !in MIN_SEC_PER_HOUR..MAX_SEC_PER_HOUR) return null
        return secPerHour
    }

    fun updateEma(previous: AsrEmaState?, audioDurationMs: Long, elapsedMs: Long): AsrEmaState? {
        val observed = observeSample(audioDurationMs, elapsedMs) ?: return previous
        val next = if (previous == null) {
            observed
        } else {
            EMA_ALPHA * observed + (1 - EMA_ALPHA) * previous.secPerHour
        }
        val count = (previous?.sampleCount ?: 0) + 1
        return AsrEmaState(next, count)
    }

    fun formatSecPerHour(secPerHour: Double): String {
        return if (secPerHour >= 60) {
            val minutes = secPerHour / 60.0
            if (minutes >= 10) "${minutes.toInt()} 分钟/小时" else String.format("%.1f 分钟/小时", minutes)
        } else {
            val rounded = secPerHour.coerceAtLeast(1.0)
            if (rounded >= 10) "${rounded.toInt()} 秒/小时" else String.format("%.1f 秒/小时", rounded)
        }
    }

    fun formatRange(range: IntRange): String {
        val low = formatSecPerHour(range.first.toDouble())
        val high = formatSecPerHour(range.last.toDouble())
        return "$low–$high"
    }

    fun settingsHint(preset: CloudAsrPreset, modelId: String, ema: AsrEmaState?, localOffline: Boolean = false): String {
        val range = baselineSecPerHour(preset, modelId, localOffline)
        val baseline = "预计每小时耗时 ${range.first}–${range.last} 秒".let {
            if (localOffline) it.replace("秒", "秒（视机型算力，约 4–10 分钟/小时）") else it
        }
        if (ema == null || ema.sampleCount < 1) {
            return if (localOffline) {
                "预计 4–10 分钟/小时（视机型算力）"
            } else {
                "预计每小时耗时 ${range.first}–${range.last} 秒"
            }
        }
        val measured = formatSecPerHour(ema.secPerHour)
        return if (localOffline) {
            "预计 4–10 分钟/小时 · 本机实测约 $measured"
        } else {
            "预计 ${range.first}–${range.last} 秒/小时 · 本机实测约 $measured"
        }
    }

    fun storageKey(preset: CloudAsrPreset, modelId: String, localOffline: Boolean = false): String {
        val kind = if (localOffline) "local" else preset.name
        return "asr_ema_${kind}_${modelId.hashCode()}"
    }
}