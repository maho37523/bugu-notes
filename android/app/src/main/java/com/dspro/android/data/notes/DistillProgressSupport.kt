package com.dspro.android.data.notes

import com.dspro.android.media.asr.AsrProgressFormatter
import com.dspro.android.media.asr.CloudAsrPhase

internal object DistillProgressSupport {
    fun merge(previous: DistillProgress?, next: DistillProgress, nowMs: Long = System.currentTimeMillis()): DistillProgress {
        val started = when {
            previous == null -> nowMs
            previous.stage != next.stage -> nowMs
            else -> previous.stageStartedAtMs.takeIf { it > 0 } ?: nowMs
        }
        return next.copy(stageStartedAtMs = started)
    }

    fun percent(progress: DistillProgress): Int? = when (progress.stage) {
        DistillStage.DOWNLOADING_AUDIO -> progress.downloadPercent
        DistillStage.TRANSCRIBING_LOCAL -> progress.localPercent
        DistillStage.TRANSCRIBING_CLOUD -> cloudPercent(progress)
        DistillStage.EXTRACTING_MEDIA,
        DistillStage.EXTRACTING_VISUAL_ANCHORS,
        DistillStage.DISTILLING -> unitPercent(progress.unitCompleted, progress.unitTotal)
        else -> null
    }

    fun formatActiveLabel(progress: DistillProgress, fallbackStageLabel: String, nowMs: Long = System.currentTimeMillis()): String {
        val core = progress.label.ifBlank { fallbackStageLabel }
        if (percent(progress) != null || core.contains("已耗时") || core.contains("已等待")) return core
        val elapsed = elapsedSec(progress, nowMs)
        if (elapsed < 1) return core
        return appendElapsed(core, elapsed)
    }

    fun elapsedSec(progress: DistillProgress, nowMs: Long = System.currentTimeMillis()): Int {
        val started = progress.stageStartedAtMs.takeIf { it > 0 } ?: return 0
        return ((nowMs - started) / 1_000L).toInt().coerceAtLeast(0)
    }

    private fun cloudPercent(progress: DistillProgress): Int? {
        if (progress.cloudPhase == CloudAsrPhase.SLICING) {
            return AsrProgressFormatter.progressPercent(
                progress.processedMs,
                progress.totalMs,
                progress.estimatedTotal,
            )
        }
        return AsrProgressFormatter.progressPercent(
            progress.processedMs,
            progress.totalMs,
            progress.estimatedTotal,
        )
    }

    private fun unitPercent(completed: Int?, total: Int?): Int? {
        val done = completed ?: return null
        val count = total?.takeIf { it > 0 } ?: return null
        return (done * 100 / count).coerceIn(0, 100)
    }

    fun notificationTitle(progress: DistillProgress): String = formatActiveLabel(progress, progress.stage.label)

    private fun appendElapsed(label: String, elapsedSec: Int): String {
        val trimmed = label.trimEnd('…').trim()
        return "$trimmed（已耗时 ${elapsedSec}s）…"
    }
}