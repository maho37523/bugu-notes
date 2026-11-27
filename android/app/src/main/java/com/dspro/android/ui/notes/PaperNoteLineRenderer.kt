package com.dspro.android.ui.notes

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.dspro.android.ui.Dsh
import com.dspro.android.ui.codeBlockSurface
import com.dspro.android.ui.inlineCodeBg
import com.dspro.android.ui.inlineCodeFg

@Composable
internal fun rememberNoteLineRenderer(fenceFadeAlpha: Float = 0.48f): NoteLineRenderer {
    val colors = MaterialTheme.colorScheme
    val c = Dsh.colors
  return remember(colors, c, fenceFadeAlpha) {
        NoteLineRenderer(
            c.accent,
            codeBlockSurface(colors),
            inlineCodeBg(colors),
            inlineCodeFg(colors),
            colors.primary,
            colors.onSurfaceVariant,
            colors.onSurfaceVariant.copy(alpha = fenceFadeAlpha),
        )
    }
}