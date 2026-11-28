package com.dspro.android.data.notes

internal object TranscriptCacheBackfill {
    fun capture(noteId: String, cachedText: String?): TranscriptCapture? {
        val text = cachedText?.trim().orEmpty()
        if (text.isBlank()) return null
        return TranscriptCapture(noteId, text, sourceType = "MEDIA_IMPORT")
    }
}