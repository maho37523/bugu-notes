package com.dspro.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale

@Composable
internal fun SujianBrandMark(modifier: Modifier = Modifier) {
    val ink = MaterialTheme.colorScheme.onSurface
    val seal = MaterialTheme.colorScheme.primary
    Canvas(modifier) {
        val factor = size.minDimension / 24f
        scale(factor, factor) {
            val origin = Offset(center.x - 12, center.y - 12)
            drawPath(
                Path().apply {
                    moveTo(origin.x + 7, origin.y + 7)
                    lineTo(origin.x + 7, origin.y + 5.5f)
                    quadraticTo(origin.x + 7, origin.y + 4, origin.x + 8.5f, origin.y + 4)
                    lineTo(origin.x + 15.5f, origin.y + 4)
                    moveTo(origin.x + 20, origin.y + 9)
                    lineTo(origin.x + 20, origin.y + 15.5f)
                    quadraticTo(origin.x + 20, origin.y + 17, origin.x + 18.5f, origin.y + 17)
                    lineTo(origin.x + 17, origin.y + 17)
                },
                ink,
                style = Stroke(1.35f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawRoundRect(ink, origin + Offset(4f, 8f), Size(12f, 12f), CornerRadius(2f), style = Stroke(1.45f))
            drawCircle(seal, 1.75f, origin + Offset(19.5f, 4.5f))
        }
    }
}
