package com.dspro.android.media

import org.junit.Assert.assertEquals
import org.junit.Test

class BilibiliWbiSignerTest {
    private val signer = BilibiliWbiSigner(WBI_IMG_FIXTURE, WBI_SUB_FIXTURE)

    @Test fun matchesPublishedKeyAndSignatureVector() {
        assertEquals("ea1db124af3c7062474693fa704f4ff8", signer.mixinKey)
        assertEquals("bar=514&foo=114&wts=1702204169&zab=1919810&w_rid=8f6f2b5b3d485fe1886cec6a0be8c5d4",
            signer.query(mapOf("foo" to "114", "bar" to "514", "zab" to "1919810"), 1702204169))
    }

    @Test fun filtersSpecialCharactersAndEncodesUtf8AndSpacesBeforeSigning() {
        assertEquals("bar=%E4%BA%94%E4%B8%80%E5%9B%9B&foo=one%20one%2B~%20four&wts=1702204169",
            signer.query(mapOf("foo" to "one! one'+(*~) four", "bar" to "五一四", "wts" to "1", "w_rid" to "old"),
                1702204169).substringBefore("&w_rid="))
    }
}

internal const val WBI_IMG_FIXTURE = "https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png"
internal const val WBI_SUB_FIXTURE = "https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"
