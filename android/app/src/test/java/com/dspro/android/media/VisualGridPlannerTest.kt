package com.dspro.android.media

import com.dspro.android.domain.media.VisualGridPlanner
import com.dspro.android.domain.media.VisualGridPlanner.Crop
import com.dspro.android.domain.media.VisualGridPlanner.Grid
import org.junit.Assert.*
import org.junit.Test

class VisualGridPlannerTest {
    @Test fun roiAvoidsEdgesAndVerticalFooter() {
        assertEquals(Crop(76, 810, 1843, 1058), VisualGridPlanner.subtitleRoi(1920, 1080))
        assertEquals(Crop(43, 1113, 1036, 1651), VisualGridPlanner.subtitleRoi(1080, 1920))
        assertEquals(Crop(0, 0, 1, 1), VisualGridPlanner.subtitleRoi(1, 1))
    }

    @Test fun identicalAndNearDuplicateSubtitlesAreDroppedAtTheSadThreshold() {
        val previous = IntArray(32 * 8) { 100 }
        assertTrue(VisualGridPlanner.keepSubtitle(null, previous))
        assertFalse(VisualGridPlanner.keepSubtitle(previous, previous))
        assertFalse(VisualGridPlanner.keepSubtitle(previous, IntArray(32 * 8) { 109 }))
        assertTrue(VisualGridPlanner.keepSubtitle(previous, IntArray(32 * 8) { 110 }))
        assertEquals(20.0, VisualGridPlanner.difference(IntArray(64 * 36) { 20 }, IntArray(64 * 36) { 40 }), 0.0)
    }

    @Test fun shotsUseOnlyOneOrTwoColumnsAndRows() {
        assertEquals(listOf(Grid(1, 1, 1)), VisualGridPlanner.panoramaGrids(1))
        assertEquals(listOf(Grid(2, 1, 2)), VisualGridPlanner.panoramaGrids(2))
        assertEquals(listOf(Grid(2, 2, 3)), VisualGridPlanner.panoramaGrids(3))
        assertEquals(listOf(Grid(2, 2, 4)), VisualGridPlanner.panoramaGrids(4))
        assertEquals(List(2) { Grid(2, 2, 4) }, VisualGridPlanner.panoramaGrids(8))
        for (count in 1..8) {
            val grids = VisualGridPlanner.panoramaGrids(count)
            assertTrue(grids.size <= 2 && grids.all { it.columns <= 2 && it.rows <= 2 })
            assertEquals(count, grids.sumOf { it.count })
        }
    }

    @Test fun cadenceAndSceneChangesAreBounded() {
        assertEquals(listOf(0L, 2_000L, 4_000L), VisualGridPlanner.sampleTimesMs(6_000))
        assertEquals(2_000L, VisualGridPlanner.sampleTimesMs(60_000)[1])
        assertEquals(3_000L, VisualGridPlanner.sampleTimesMs(60_001)[1])
        assertEquals(48, VisualGridPlanner.sampleTimesMs(143_999).size)
        assertEquals(48, VisualGridPlanner.sampleTimesMs(600_000).size)
        assertEquals(4_000L, VisualGridPlanner.sampleTimesMs(600_000)[1])
        val scenes = (0..10).map { VisualGridPlanner.Change(it, (10 - it).toDouble()) }
        assertEquals((0..7).toList(), VisualGridPlanner.panoramaIndices(scenes.reversed()))
    }
}
