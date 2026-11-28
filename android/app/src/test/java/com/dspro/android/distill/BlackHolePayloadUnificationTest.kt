package com.dspro.android.distill

import com.dspro.android.ai.ChaosDerived
import com.dspro.android.ai.ChaosDistillResult
import com.dspro.android.ai.contentDigest
import com.dspro.android.data.notes.chaosCapture
import com.dspro.android.data.notes.chaosCard
import com.dspro.android.data.notes.recoveredChaosBody
import com.dspro.android.data.notes.sourceUrl
import org.junit.Assert.*
import org.junit.Test

class BlackHolePayloadUnificationTest {
    private val url = "https://example.invalid/share?a=1"
    private val note = chaosCapture("capture", url, "LINK", null, now = 1L)

    @Test fun completeDistillBodyWinsOverSummaryAndOriginalLinkIsMetadata() {
        val full = "# 核心结论\n\n保留原文的事实与限定条件。\n\n- 第二节细节"
        val derived = ChaosDerived("独立导语。", "", emptyList(), emptyList(),
            title = "【抖音】正式标题 $url", sourceUrl = "https://example.invalid/redirect",
            content = "$full\n\n来源：$url\n<harness_call>{\"tool\":\"search\"}</harness_call>")
        val payload = ChaosDistillResult.Done(derived).payload(note, null)
        val stored = note.copy(title = payload.title, content = payload.content, summary80 = payload.summary,
            derivedJson = ChaosDerived.withSourceUrl(derived.encode(), payload.sourceUrl), distillStatus = "DONE")
        assertEquals("正式标题", stored.title)
        assertEquals(full, stored.content)
        assertEquals(url, stored.sourceUrl)
        assertEquals(UnifiedNotePayload.preview(full), stored.chaosCard().previewText)
        assertFalse(stored.chaosCard().previewText.contains("独立导语"))
    }

    @Test fun legacySingleLinkRecoversDetailedTextOrSummaryAndPreservesMetadata() {
        val dirty = note.copy(title = url, content = "  $url\n", summary80 = "旧摘要。", distillStatus = "DONE",
            derivedJson = """{"content":"恢复整篇正文。","title":"旧标题","unrelated":"keep"}""")
        val repaired = requireNotNull(recoveredChaosBody(dirty))
        assertEquals(dirty.id, repaired.id)
        assertEquals("旧标题", repaired.title)
        assertEquals("恢复整篇正文。", repaired.content)
        assertEquals(contentDigest(repaired.content), repaired.contentHash)
        assertEquals(url, repaired.sourceUrl)
        assertTrue(requireNotNull(repaired.derivedJson).contains("unrelated"))
        assertNull(recoveredChaosBody(repaired))
        assertEquals("旧摘要。", recoveredChaosBody(dirty.copy(derivedJson = null))?.content)
        assertNull(recoveredChaosBody(dirty.copy(content = "$url\n用户写的文字")))
        assertNull(recoveredChaosBody(dirty.copy(summary80 = "来源：$url", derivedJson = null)))
    }
}
