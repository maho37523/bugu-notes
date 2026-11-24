package com.dspro.android.ui.notes

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LiveMarkdownImeBringIntoView(
    isEditing: Boolean,
    selection: Int,
    native: MarkdownInput?,
    requester: BringIntoViewRequester,
) {
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val imeVisible by remember(density) { derivedStateOf { imeInsets.getBottom(density) > 0 } }
    LaunchedEffect(isEditing, selection, imeVisible) {
        if (!isEditing || !imeVisible || native?.hasFocus() != true) return@LaunchedEffect
        kotlinx.coroutines.delay(60)
        if (imeInsets.getBottom(density) <= 0) return@LaunchedEffect
        val input = requireNotNull(native)
        val layout = input.layout ?: return@LaunchedEffect
        val line = layout.getLineForOffset(selection.coerceIn(0, input.length()))
        requester.bringIntoView(Rect(0f, (input.totalPaddingTop + layout.getLineTop(line)).toFloat(),
            input.width.toFloat(), (input.totalPaddingTop + layout.getLineBottom(line)).toFloat()))
    }
}