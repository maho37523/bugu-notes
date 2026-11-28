package com.dspro.android.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaDownloadBudgetTest {
    @Test
    fun preflightDistinguishesVolumeAndDeclaredSize() {
        val over = MediaDownloadBudget.preflight(contentLength = 600_000_000L, limit = 500_000_000L, available = 80_000_000_000L)
        assertEquals("媒体体积 600 MB 超过本次下载上限 500 MB", over)

        val space = MediaDownloadBudget.preflight(contentLength = 12_000_000L, limit = 0, available = 40_000_000L)
        assertTrue(space!!.contains("设备存储空间不足"))
        assertTrue(space.contains("40 MB"))

        assertNull(MediaDownloadBudget.preflight(contentLength = null, limit = 500_000_000L, available = 80_000_000_000L))
    }

    @Test
    fun downloadProgressLabelShowsPercentOrVolume() {
        val percent = MediaDownloadProgressFormatter.formatLabel(
            "正在下载视频",
            downloadPercent = 42,
            bytesRead = 84_000_000L,
            totalBytes = 200_000_000L,
            bytesPerSecond = 1_800_000L,
            etaSeconds = 64L,
        )
        assertTrue(percent.contains("42%"))
        assertTrue(percent.contains("MB/s"))

        val unknown = MediaDownloadProgressFormatter.formatLabel(
            "正在下载视频",
            downloadPercent = null,
            bytesRead = 12_000_000L,
            totalBytes = null,
            bytesPerSecond = 900_000L,
            etaSeconds = null,
        )
        assertTrue(unknown.contains("已下"))
        assertTrue(unknown.contains("KB/s") || unknown.contains("MB/s"))
    }
}