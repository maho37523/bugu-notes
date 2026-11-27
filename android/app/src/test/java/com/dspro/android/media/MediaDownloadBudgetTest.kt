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
}