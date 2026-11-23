package com.dspro.android.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import kotlin.random.Random

internal fun Modifier.paperGrain(ink: Color) = drawWithCache {
    val step = 4.dp.toPx()
    val fiberWidth = 0.9.dp.toPx()
    val rows = (size.height / step).toInt()
    val columns = (size.width / step).toInt()
    val random = Random(221)
    val fibers = buildList {
        for (row in 0 until rows) {
            for (column in 0 until columns) {
                add(Offset((column + random.nextFloat()) * step, (row + random.nextFloat()) * step))
            }
        }
    }
    onDrawBehind {
        drawPoints(fibers, PointMode.Points, ink.copy(alpha = 0.025f), fiberWidth, StrokeCap.Round)
    }
}
