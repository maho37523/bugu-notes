package com.dspro.android.media

import com.dspro.android.domain.media.MediaSource
import com.dspro.android.network.SocialPlatform
import org.junit.Assert.assertEquals
import org.junit.Test

class TranscriptMediaCandidatesTest {
    @Test
    fun douyinCandidatesPreferLowBitrateUrls() {
        val low = MediaSource("https://v.douyinvod.com/lowbr/clip.mp4")
        val high = MediaSource("https://v.douyinvod.com/1080p/clip.mp4")
        val mid = MediaSource("https://v.douyinvod.com/720p/clip.mp4")
        val ranked = TranscriptMediaCandidates.rankVideoSources(
            SocialPlatform.DOUYIN,
            listOf(high, mid, low),
        )
        assertEquals(listOf(low, mid, high), ranked)
    }
}