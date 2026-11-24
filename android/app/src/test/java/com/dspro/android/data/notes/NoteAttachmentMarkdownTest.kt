package com.dspro.android.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteAttachmentMarkdownTest {
    @Test
    fun automaticTitleStripsTaskPrefix() {
        assertEquals("淡化", NoteAttachmentMarkdown.automaticTitle("- [ ] 淡化"))
        assertEquals("已完成任务", NoteAttachmentMarkdown.automaticTitle("- [x] 已完成任务"))
    }

    @Test
    fun automaticTitleSkipsEmptyTaskLine() {
        val md = "- [ ] \n- [ ] 真正标题"
        assertEquals("真正标题", NoteAttachmentMarkdown.automaticTitle(md))
    }

    @Test
    fun automaticTitleSkipsFenceAndDivider() {
        val md = "```kotlin\n```\n---\n正文"
        assertEquals("正文", NoteAttachmentMarkdown.automaticTitle(md))
    }

    @Test
    fun automaticTitleStripsCommonMarkdown() {
        assertEquals("标题", NoteAttachmentMarkdown.automaticTitle("## 标题"))
        assertEquals("引用", NoteAttachmentMarkdown.automaticTitle("> 引用"))
        assertEquals("列表", NoteAttachmentMarkdown.automaticTitle("1. 列表"))
        assertEquals("加粗", NoteAttachmentMarkdown.automaticTitle("**加粗**"))
        assertEquals("链接", NoteAttachmentMarkdown.automaticTitle("[链接](https://a.com)"))
        assertEquals("双向笔记", NoteAttachmentMarkdown.automaticTitle("[[note:1|双向笔记]]"))
    }

    @Test
    fun automaticTitleIgnoresImageOnlyLead() {
        val image = NoteAttachmentMarkdown.inlineReferences("![图](attachment:a)").single().markdown("attachment:a")
        assertTrue(NoteAttachmentMarkdown.automaticTitle("$image\n$image").isBlank())
        assertEquals("手写正文标题", NoteAttachmentMarkdown.automaticTitle("![x](attachment:a)\n# 手写正文标题"))
    }
}