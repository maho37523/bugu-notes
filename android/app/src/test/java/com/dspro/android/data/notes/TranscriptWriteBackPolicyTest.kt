package com.dspro.android.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptWriteBackPolicyTest {
    @Test fun appendToNonEmptyBodyUsesDivider() {
        val merged = TranscriptWriteBackPolicy.merge("现有正文", "逐字稿内容", TranscriptWriteMode.Append)
        assertEquals("现有正文\n\n---\n\n逐字稿内容", merged)
    }

    @Test fun appendToEmptyBodyWritesDirectly() {
        assertEquals("仅逐字稿", TranscriptWriteBackPolicy.merge("", "仅逐字稿", TranscriptWriteMode.Append))
    }

    @Test fun replaceUsesCleanTranscript() {
        assertEquals("新正文", TranscriptWriteBackPolicy.merge("旧正文", "<|zh|>新正文", TranscriptWriteMode.Replace))
    }

    @Test fun blankTranscriptDoesNotOverwrite() {
        assertNull(TranscriptWriteBackPolicy.merge("旧正文", "<|zh|>", TranscriptWriteMode.Replace))
        assertTrue(TranscriptWriteBackPolicy.shouldBlockReplace("", "<|zh|>"))
    }
}