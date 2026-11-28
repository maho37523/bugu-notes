package com.dspro.android.data.notes

object TranscriptReorganizePolicy {
    fun shouldSkipAsr(persistedText: String?, cachedText: String? = null): Boolean =
        !persistedText.isNullOrBlank() || !cachedText.isNullOrBlank()
}