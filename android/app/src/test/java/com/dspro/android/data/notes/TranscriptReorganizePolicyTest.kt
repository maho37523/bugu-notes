package com.dspro.android.data.notes

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptReorganizePolicyTest {
    @Test fun prefersPersistedTranscriptWithoutCache() {
        assertTrue(TranscriptReorganizePolicy.shouldSkipAsr("已有逐字稿", null))
        assertFalse(TranscriptReorganizePolicy.shouldSkipAsr(null, null))
    }

    @Test fun fallsBackToCacheWhenPersistedMissing() {
        assertTrue(TranscriptReorganizePolicy.shouldSkipAsr(null, "缓存逐字稿"))
    }
}