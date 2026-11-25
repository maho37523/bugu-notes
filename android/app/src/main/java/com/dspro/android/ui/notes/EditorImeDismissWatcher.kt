package com.dspro.android.ui.notes

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditorImeDismissWatcher(
    isEditing: Boolean,
    onImeDismissed: () -> Unit,
) {
    val density = LocalDensity.current
    val thresholdPx = with(density) { 24.dp.roundToPx() }
    val imeBottom = WindowInsets.ime.getBottom(density)
    val imeTargetBottom = WindowInsets.imeAnimationTarget.getBottom(density)
    val imeVisible = imeBottom > 0
    val imeTargetVisible = imeTargetBottom > 0
    var stableOpen by remember { mutableStateOf(false) }
    var peakBottom by remember { mutableIntStateOf(0) }
    var sawTarget by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible, imeTargetVisible, imeBottom, isEditing) {
        if (!isEditing) {
            stableOpen = false
            peakBottom = 0
            sawTarget = false
            return@LaunchedEffect
        }
        if (imeVisible || imeTargetVisible) {
            stableOpen = true
            peakBottom = maxOf(peakBottom, imeBottom, imeTargetBottom)
            if (imeTargetVisible) sawTarget = true
            return@LaunchedEffect
        }
        if (!stableOpen) return@LaunchedEffect
        val earlyDismiss = sawTarget || peakBottom - imeBottom > thresholdPx
        val closing = earlyDismiss || imeBottom < thresholdPx
        if (!closing) return@LaunchedEffect
        kotlinx.coroutines.delay(32)
        if (!isEditing) return@LaunchedEffect
        onImeDismissed()
        stableOpen = false
        peakBottom = 0
        sawTarget = false
    }
}