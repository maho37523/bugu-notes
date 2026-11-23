package com.dspro.android.media.asr

import org.junit.Assert.assertEquals
import org.junit.Test

class SenseVoiceTextCleanerTest {
    @Test fun removesAllTagsAndKeepsBilingualPunctuation() {
        val text = "<|zh|><|NEUTRAL|><|Speech|><|withitn|>你好，  OpenAI!\t第 2 次。<|en|><|HAPPY|><|custom|>"
        assertEquals("你好， OpenAI! 第 2 次。", SenseVoiceTextCleaner.clean(text))
    }

    @Test fun rejectsEmptyNoiseAndProcessingText() {
        for (input in listOf("", " \t\n", "<|BGM|><|nospeech|>！？", "…♫", "音频转写中 42%…", "https://example.test")) {
            assertEquals(input, "", SenseVoiceTextCleaner.clean(input))
        }
    }

    @Test fun timestampsUseTheTotalDurationForEveryLine() {
        assertEquals("[04:09]", SenseVoiceTextCleaner.timestamp(249_000, 3_599_999))
        assertEquals("[01:04:09]", SenseVoiceTextCleaner.timestamp(3_849_000, 3_849_000))
        val segments = listOf(TranscriptSegment(249_000, 250_000, "第一段。"),
            TranscriptSegment(3_849_000, 3_850_000, "第二段。"))
        assertEquals("[00:04:09] 第一段。\n[01:04:09] 第二段。", SenseVoiceTextCleaner.format(segments, 3_850_000))
    }
}
