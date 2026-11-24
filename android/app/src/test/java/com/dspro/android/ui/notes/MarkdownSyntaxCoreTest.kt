package com.dspro.android.ui.notes

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dspro.android.ui.MarkdownParser
import com.dspro.android.ui.MdBlock
import com.dspro.android.ui.inlineCodeBg
import org.junit.Assert.*
import org.junit.Test

class MarkdownSyntaxCoreTest {
    @Test
    fun containsMarkdownTableMatchesParserSemantics() {
        val tables = listOf(
            "| A | B |\n| --- | --- |\n| 1 | 2 |",
            "| 左 | :--: | 右 |\n| :--- | ---: | :---: |",
            "|列一|列二|列三|\n|---|---|---|\n|甲|乙|丙|",
        )
        tables.forEach { source ->
            assertTrue(MarkdownSyntaxCore.containsMarkdownTable(source))
            assertTrue(MarkdownParser.blocks(source).any { it is MdBlock.Table })
        }
        assertFalse(MarkdownSyntaxCore.containsMarkdownTable("管道 A | B 不是表格"))
        assertFalse(MarkdownSyntaxCore.containsMarkdownTable("| 假 |\n| 表 |"))
        val fenced = "```md\n| h1 | h2 |\n| --- | --- |\n| x | y |\n```"
        assertFalse(MarkdownSyntaxCore.containsMarkdownTable(fenced))
        assertFalse(MarkdownParser.blocks(fenced).any { it is MdBlock.Table })
    }

    @Test
    fun fencedCodeWithLanguageDoesNotLeakPlainText() {
        val source = "```kotlin\n当当当\n```\n\n但当"
        val segments = MarkdownSyntaxCore.splitReadSegments(source)
        val blocks = segments.filterIsInstance<ReadSegment.CodeBlock>()
        assertEquals(1, blocks.size)
        assertEquals("kotlin", blocks[0].language)
        assertEquals("当当当", blocks[0].code)
        assertTrue(segments.filterIsInstance<ReadSegment.TextChunk>().any { "但当" in it.text })
        assertFalse(MarkdownSyntaxCore.isInsideFence(source, source.length))
    }

    @Test
    fun splitReadSegmentsHandlesBareLanguageTagAndEofClose() {
        val bare = MarkdownSyntaxCore.splitReadSegments("```\nplain body\n```")
        val bareBlock = bare.filterIsInstance<ReadSegment.CodeBlock>().single()
        assertEquals("", bareBlock.language)
        assertEquals("plain body", bareBlock.code)
        assertEquals(1, MarkdownSyntaxCore.splitReadSegments("```kotlin\nline\n```\nnext").filterIsInstance<ReadSegment.CodeBlock>().size)
        val eof = MarkdownSyntaxCore.splitReadSegments("```\nlast\n```")
        assertEquals("last", eof.filterIsInstance<ReadSegment.CodeBlock>().single().code)
    }

    @Test
    fun insertFenceCodeBlockPlacesCaretOnBodyLine() {
        val inserted = insertFenceCodeBlock(TextFieldValue("抬头\n", TextRange(3)))
        assertTrue(inserted.text.substring(0, inserted.selection.start).endsWith("```\n"))
        assertTrue(inserted.text.substring(inserted.selection.start).startsWith("\n```"))
        val wrapped = insertFenceCodeBlock(TextFieldValue("x1y", TextRange(1, 2)))
        assertEquals("x```\n1\n```y", wrapped.text)
        assertEquals(6, wrapped.selection.start)
    }

    @Test
    fun noteLineRendererNeverForcesMonospaceOnCode() {
        val scheme = darkColorScheme()
        val renderer = NoteLineRenderer(
            accent = scheme.primary,
            fenceCodeBg = scheme.surfaceContainerLow,
            inlineCodeBg = inlineCodeBg(scheme),
            inlineCodeFg = scheme.onSurface,
            primary = scheme.primary,
            onSurfaceVariant = scheme.onSurfaceVariant,
            fenceFade = scheme.onSurfaceVariant.copy(alpha = 0.4f),
        )
        val source = "`inline`\n```\nbody\n```"
        val rendered = renderer.render(source, -1)
        val monospace = rendered.spanStyles.any { it.item.fontFamily != null }
        assertFalse(monospace)
    }

    @Test
    fun chineseLanguageTagAndTildeFenceRules() {
        val cn = MarkdownSyntaxCore.splitReadSegments("```三三\nx\n```\n但当")
        assertEquals("三三", cn.filterIsInstance<ReadSegment.CodeBlock>().single().language)
        val longer = MarkdownSyntaxCore.splitReadSegments("````\nbody\n````\ntrail")
        assertEquals(1, longer.filterIsInstance<ReadSegment.CodeBlock>().size)
        val unclosed = MarkdownSyntaxCore.splitReadSegments("```\nopen\nplain")
        assertTrue(unclosed.filterIsInstance<ReadSegment.TextChunk>().any { it.text.contains("plain") })
    }

    @Test
    fun taskLinesBeatUnorderedList() {
        assertNotNull(MarkdownSyntaxCore.matchTaskLine("- [ ] 读到"))
        assertNotNull(MarkdownSyntaxCore.matchTaskLine("* [x] 完成"))
        assertNotNull(MarkdownSyntaxCore.matchTaskLine("  - [X] 缩进项"))
        assertNull(MarkdownSyntaxCore.matchTaskLine("- 列表"))
    }

    @Test
    fun splitReadSegmentsAlignsTaskDividerAndOffsets() {
        val source = "# 标题\n\n正文段\n- [ ] 待办甲\n  - [x] 缩进项\n\n---\n\n```kotlin\nval x = 1\n```\n后续"
        val segments = MarkdownSyntaxCore.splitReadSegments(source)
        val tasks = segments.filterIsInstance<ReadSegment.TaskItem>()
        assertEquals(2, tasks.size)
        assertEquals(source.indexOf("- [ ]"), tasks[0].lineStartOffset)
        assertEquals(source.indexOf("待办"), tasks[0].contentStartOffset)
        assertFalse(tasks[0].checked)
        assertTrue(tasks[1].checked)
        assertEquals(1, segments.filterIsInstance<ReadSegment.Divider>().size)
        val dividerAt = source.indexOf("---")
        assertEquals(dividerAt, segments.filterIsInstance<ReadSegment.Divider>().single().startOffset)
        val toggled = requireNotNull(MarkdownSyntaxCore.toggleTaskAtOffset(source, tasks[0].lineStartOffset))
        assertTrue(toggled.contains("- [x] 待办甲"))
        assertTrue(toggled.contains("- [x] 缩进项"))
        assertTrue(toggled.contains("```kotlin"))
    }

    @Test
    fun taskCheckboxOffsetCentersInLineBox() {
        listOf(24f, 26f, 30f).forEach { line ->
            val top = computeTaskCheckboxTopOffsetDp(line, 18f)
            val center = top + 18f / 2f
            assertEquals(line / 2f, center, 0.01f)
        }
        assertEquals(0f, computeTaskCheckboxTopOffsetDp(12f, 18f), 0.001f)
    }

    @Test
    fun multiTaskRoundTripWithInlineMarkdown() {
        val source = "- [ ] 空待办 \n- [x] **粗体**\n- [ ] `代码`"
        val tasks = MarkdownSyntaxCore.splitReadSegments(source).filterIsInstance<ReadSegment.TaskItem>()
        assertEquals(3, tasks.size)
        val toggled = requireNotNull(MarkdownSyntaxCore.toggleTaskAtOffset(source, tasks[0].lineStartOffset))
        assertTrue(toggled.contains("- [x] 空待办"))
        val back = requireNotNull(MarkdownSyntaxCore.toggleTaskAtOffset(toggled, tasks[0].lineStartOffset))
        assertEquals(source, back)
    }

    @Test
    fun toggleTaskIsIdempotentAtOffset() {
        val source = "  - [ ] 保留正文"
        val toggled = requireNotNull(MarkdownSyntaxCore.toggleTaskAtOffset(source, 5))
        assertEquals("  - [x] 保留正文", toggled)
        assertEquals(source, MarkdownSyntaxCore.toggleTaskAtOffset(toggled, 5))
    }

    @Test
    fun noteLineRendererEditingFenceUsesSpanStyleOnlyWithoutParagraphIndent() {
        val scheme = darkColorScheme()
        val renderer = NoteLineRenderer(
            accent = scheme.primary,
            fenceCodeBg = scheme.surfaceContainerLow,
            inlineCodeBg = inlineCodeBg(scheme),
            inlineCodeFg = scheme.onSurface,
            primary = scheme.primary,
            onSurfaceVariant = scheme.onSurfaceVariant,
            fenceFade = scheme.onSurfaceVariant.copy(alpha = 0.48f),
        )
        val source = "`inline`\n```\n当当\n王当红当当\n```"
        val wrapped = wrapLongAsciiRuns(renderer.render(source, -1), source)
        assertTrue(wrapped.text.paragraphStyles.isEmpty())
        assertTrue(wrapped.text.spanStyles.all { it.item.fontFamily == null })
        val fenceCount = "```".toRegex().findAll(wrapped.text.text).count()
        assertEquals(2, fenceCount)
        val bodyLineEnd = source.indexOf("王当红当当") + "王当红当当".length
        val mapped = wrapped.offsetMapping.originalToTransformed(bodyLineEnd)
        assertEquals(bodyLineEnd, wrapped.offsetMapping.transformedToOriginal(mapped))
        val closeFenceStart = source.lastIndexOf("```")
        assertEquals(closeFenceStart, wrapped.offsetMapping.originalToTransformed(closeFenceStart))
        assertEquals(closeFenceStart + 3, wrapped.offsetMapping.originalToTransformed(closeFenceStart + 3))
    }

    @Test
    fun noteLineRendererTasksFencesAndOffsetMappingStayLegal() {
        val scheme = darkColorScheme()
        val renderer = NoteLineRenderer(
            accent = scheme.primary,
            fenceCodeBg = scheme.surfaceContainerLow,
            inlineCodeBg = inlineCodeBg(scheme),
            inlineCodeFg = scheme.onSurface,
            primary = scheme.primary,
            onSurfaceVariant = scheme.onSurfaceVariant,
            fenceFade = scheme.onSurfaceVariant.copy(alpha = 0.45f),
        )
        val source = "- [ ] 读到\n- [x] 已完成\n`inline`\n```kotlin\ncode\n```\n但当"
        val rendered = renderer.render(source, -1)
        val wrapped = wrapLongAsciiRuns(rendered, source)
        assertFalse("• [ ]" in wrapped.text)
        assertTrue('☐' in wrapped.text)
        assertTrue('☑' in wrapped.text)
        val dangOffset = source.indexOf("但当")
        val displayAt = wrapped.offsetMapping.originalToTransformed(dangOffset)
        val fenceBgOnDang = wrapped.text.spanStyles.any { range ->
            val item = range.item
            item.background != Color.Unspecified && range.start <= displayAt && range.end > displayAt
        }
        assertFalse(fenceBgOnDang)
        val mapping = wrapped.offsetMapping
        for (i in 0..source.length) mapping.originalToTransformed(i)
        for (i in 0..wrapped.text.length) mapping.transformedToOriginal(i)
    }
}