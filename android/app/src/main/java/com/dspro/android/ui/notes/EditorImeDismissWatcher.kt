package com.dspro.android.ui.notes

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity

@Composable
internal fun EditorImeDismissWatcher(
    isEditing: Boolean,
    onImeDismissed: () -> Unit,
) {
    val density = LocalDensity.current
    val imeInsets = WindowInsets.ime
    val imeVisible by remember(density) {
        derivedStateOf { imeInsets.getBottom(density) > 0 }
    }
    var shownIme by remember { mutableStateOf(false) }
    LaunchedEffect(imeVisible) {
        if (imeVisible) shownIme = true
        else if (shownIme) {
            shownIme = false
            if (isEditing) onImeDismissed()
        }
    }
}