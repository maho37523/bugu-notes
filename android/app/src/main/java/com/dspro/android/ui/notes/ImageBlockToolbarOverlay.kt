package com.dspro.android.ui.notes

import com.dspro.android.data.notes.AttachmentAlignment
import com.dspro.android.data.notes.ImageBlockFlowAnchor

internal data class ImageBlockToolbarOverlay(
    val imageId: String,
    val placement: ImageBlockFlowAnchor.CapsuleWindowPlacement,
    val activeAlignment: AttachmentAlignment,
    val onAlign: (AttachmentAlignment) -> Unit,
    val onDelete: () -> Unit,
)