package com.dspro.android.domain.media

import com.dspro.android.media.VisualPrimaryPolicy
import kotlin.math.abs

internal object VisualGridPlanner {
    const val MAX_SAMPLES = 48
    const val VISUAL_PRIMARY_MAX_FRAMES = VisualPrimaryPolicy.MAX_FRAMES
    const val VISUAL_PRIMARY_MAX_GRIDS = 5
    const val SUBTITLE_THRESHOLD = 10.0

    data class Crop(val left: Int, val top: Int, val right: Int, val bottom: Int)
    data class Grid(val columns: Int, val rows: Int, val count: Int)

    fun subtitleRoi(width: Int, height: Int): Crop {
        require(width > 0 && height > 0)
        val top = if (width >= height) 75 else 58
        val bottom = if (width >= height) 98 else 86
        val left = (width * 4L / 100).toInt()
        val y = (height * top.toLong() / 100).toInt()
        return Crop(left, y, (width * 96L / 100).toInt().coerceAtLeast(left + 1),
            (height * bottom.toLong() / 100).toInt().coerceAtLeast(y + 1))
    }

    // Very long inputs use the first 192 seconds at the specified cadence.
    fun sampleTimesMs(durationMs: Long): List<Long> {
        require(durationMs > 0)
        val step = when {
            durationMs <= 60_000 -> 2_000L
            durationMs <= 144_000 -> 3_000L
            else -> 4_000L
        }
        return List(((durationMs - 1) / step + 1).coerceAtMost(MAX_SAMPLES.toLong()).toInt()) { it * step }
    }

    fun visualPrimaryTimesMs(durationMs: Long): List<Long> = VisualPrimaryPolicy.planFrameTimestampsMs(durationMs)

    fun difference(previous: IntArray, current: IntArray): Double {
        require(previous.isNotEmpty() && previous.size == current.size)
        return previous.indices.sumOf { abs(previous[it] - current[it]) }.toDouble() / previous.size
    }

    fun keepSubtitle(previous: IntArray?, current: IntArray, threshold: Double = SUBTITLE_THRESHOLD): Boolean =
        previous == null || difference(previous, current) >= threshold

    data class Change(val index: Int, val difference: Double)

    fun panoramaIndices(changes: List<Change>): List<Int> =
        changes.sortedWith(compareByDescending<Change> { it.difference }.thenBy { it.index })
            .take(8).map { it.index }.sorted()

    fun visualPrimaryPanoramaIndices(changes: List<Change>): List<Int> =
        changes.sortedWith(compareByDescending<Change> { it.difference }.thenBy { it.index })
            .take(VISUAL_PRIMARY_MAX_FRAMES).map { it.index }.sorted()

    fun panoramaGrids(count: Int): List<Grid> {
        require(count in 0..8)
        return (0 until count).chunked(4).map { page ->
            when (page.size) {
                1 -> Grid(1, 1, 1)
                2 -> Grid(2, 1, 2)
                else -> Grid(2, 2, page.size)
            }
        }
    }

    fun visualPrimaryPanoramaGrids(count: Int): List<Grid> {
        require(count in 0..VISUAL_PRIMARY_MAX_FRAMES)
        return (0 until count).chunked(4).take(VISUAL_PRIMARY_MAX_GRIDS).map { page ->
            when (page.size) {
                1 -> Grid(1, 1, 1)
                2 -> Grid(2, 1, 2)
                else -> Grid(2, 2, page.size)
            }
        }
    }
}
