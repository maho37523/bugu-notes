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
    fun noteLineRendererFoldsFencesUntilCaretEntersBlock() {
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
        val source = "前文\n```kotlin\n当当\n```\n后文"
        val caretOutside = source.indexOf("后文")
        val folded = renderer.render(source, -1, caretOutside)
        assertFalse("```" in folded.text)
        assertTrue("当当" in folded.text)
        val caretInside = source.indexOf("当当") + 1
        val raw = renderer.render(source, -1, caretInside)
        assertTrue("```kotlin" in raw.text)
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
        val caretInside = source.indexOf("王当红当当") + "王当红当当".length
        val wrapped = wrapLongAsciiRuns(renderer.render(source, -1, caretInside), source)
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

    @Test
    fun hybridFenceEditingOffsetsStayInBoundsForRecordingDoc() {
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
        val source = "`当当`\n\n```\n当当\n王当红当当王当红都公和\n```\n\n还当"
        val segments = MarkdownSyntaxCore.splitReadSegments(source)
        for (caret in 0..source.length) {
            val fenceActive = MarkdownSyntaxCore.fenceOpenLineStartContainingCaret(source, caret)
            val textChunk = if (fenceActive == null) MarkdownSyntaxCore.activeTextChunkContainingCaret(segments, caret) else null
            when {
                fenceActive != null -> {
                    val block = segments.filterIsInstance<ReadSegment.CodeBlock>().first { it.startOffset == fenceActive }
                    val slice = MarkdownSyntaxCore.fenceMarkdownSlice(source, block)
                    val local = MarkdownSyntaxCore.localSelectionRange(caret, caret, fenceActive, slice.length)
                    assertTrue(local.start in 0..slice.length)
                    assertTrue(local.end in 0..slice.length)
                    val lineStart = slice.lastIndexOf('\n', (local.start - 1).coerceAtLeast(0)) + 1
                    val wrapped = wrapLongAsciiRuns(renderer.render(slice, lineStart, local.start), slice)
                    for (i in 0..slice.length) wrapped.offsetMapping.originalToTransformed(i)
                    for (i in 0..wrapped.text.length) wrapped.offsetMapping.transformedToOriginal(i)
                }
                textChunk != null -> {
                    val local = MarkdownSyntaxCore.localSelectionRange(caret, caret, textChunk.startOffset, textChunk.text.length)
                    assertTrue(local.start in 0..textChunk.text.length)
                    val lineStart = textChunk.text.lastIndexOf('\n', (local.start - 1).coerceAtLeast(0)) + 1
                    val wrapped = wrapLongAsciiRuns(renderer.render(textChunk.text, lineStart, local.start), textChunk.text)
                    for (i in 0..textChunk.text.length) wrapped.offsetMapping.originalToTransformed(i)
                    for (i in 0..wrapped.text.length) wrapped.offsetMapping.transformedToOriginal(i)
                    assertNull(fenceActive)
                }
                else -> assertNull(fenceActive)
            }
        }
    }

    @Test
    fun hybridLocalEditMergePreservesGlobalCaret() {
        val source = "`当当`\n\n```\n当当\n王当红\n```\n\n还当"
        val segments = MarkdownSyntaxCore.splitReadSegments(source)
        val block = segments.filterIsInstance<ReadSegment.CodeBlock>().single()
        val slice = MarkdownSyntaxCore.fenceMarkdownSlice(source, block)
        val appended = MarkdownSyntaxCore.mergeSliceEdit(source, block.startOffset, block.startOffset + slice.length, slice + "新")
        val editAt = MarkdownSyntaxCore.codeBlockBodyEditOffset(appended, block.copy(code = block.code + "新"))
        assertTrue(editAt in 0..appended.length)
        val emptied = MarkdownSyntaxCore.mergeSliceEdit(
            source,
            block.startOffset,
            block.startOffset + slice.length,
            "```\n\n```",
        )
        assertTrue(MarkdownSyntaxCore.splitReadSegments(emptied).any { it is ReadSegment.TextChunk })
    }

    @Test
    fun codeBlockBodyEditOffsetMatchesCaretContract() {
        val withBody = MarkdownSyntaxCore.splitReadSegments("```kotlin\nline\n```").filterIsInstance<ReadSegment.CodeBlock>().single()
        val doc = "```kotlin\nline\n```"
        assertEquals(doc.indexOf("line") + "line".length, MarkdownSyntaxCore.codeBlockBodyEditOffset(doc, withBody))
        val emptyBody = MarkdownSyntaxCore.splitReadSegments("```\n```").filterIsInstance<ReadSegment.CodeBlock>().single()
        val emptyDoc = "```\n```"
        val bodyStart = emptyDoc.indexOf('\n', emptyBody.startOffset) + 1
        assertEquals(bodyStart, MarkdownSyntaxCore.codeBlockBodyEditOffset(emptyDoc, emptyBody))
    }

    @Test
    fun codeBlockBodyEditOffsetChineseLanguageAndBodies() {
        val doc = "```当当\n王当红都公和\n```\n"
        val block = MarkdownSyntaxCore.splitReadSegments(doc).filterIsInstance<ReadSegment.CodeBlock>().single()
        val at = MarkdownSyntaxCore.codeBlockBodyEditOffset(doc, block)
        assertTrue(doc.substring(0, at).endsWith("王当红都公和"))
        assertTrue(doc.substring(at).startsWith("\n```"))
        val plain = "```\nline1\nline2\n```"
        val plainBlock = MarkdownSyntaxCore.splitReadSegments(plain).filterIsInstance<ReadSegment.CodeBlock>().single()
        assertEquals(plain.indexOf("line2") + "line2".length, MarkdownSyntaxCore.codeBlockBodyEditOffset(plain, plainBlock))
        val gapBody = "```\n\n```"
        val gapBlock = MarkdownSyntaxCore.splitReadSegments(gapBody).filterIsInstance<ReadSegment.CodeBlock>().single()
        val gapStart = gapBody.indexOf('\n', gapBlock.startOffset) + 1
        assertEquals(gapStart, MarkdownSyntaxCore.codeBlockBodyEditOffset(gapBody, gapBlock))
        assertFalse(MarkdownSyntaxCore.codeBlockBodyEditOffset(gapBody, gapBlock) < gapBlock.startOffset)
    }

    @Test
    fun safeBlockInsertOffsetEscapesClosedFences() {
        val doc = "```当当\nbody\n```\nplain"
        val block = MarkdownSyntaxCore.splitReadSegments(doc).filterIsInstance<ReadSegment.CodeBlock>().single()
        val openName = doc.indexOf("当当")
        val body = doc.indexOf("body") + 2
        val close = doc.indexOf("```", block.startOffset + 3)
        listOf(openName, body, close).forEach { caret ->
            val escaped = FenceHybridLogic.safeBlockInsertOffset(doc, caret)
            assertTrue(escaped >= block.endOffset)
            assertTrue(escaped <= doc.length)
        }
        val outside = doc.length - "plain".length
        assertEquals(outside, FenceHybridLogic.safeBlockInsertOffset(doc, outside))
    }

    @Test
    fun safeBlockInsertPreservesFenceWhenInsertingAttachment() {
        val doc = "```当当\nbody\n```"
        val caret = doc.indexOf("当当")
        val safe = FenceHybridLogic.safeBlockInsertOffset(doc, caret)
        val ref = "[file](attachment:test.mp4)"
        val inserted = doc.substring(0, safe) + "\n" + ref + "\n" + doc.substring(safe)
        assertTrue(inserted.contains("```当当\nbody\n```"))
        assertTrue(inserted.indexOf(ref) > inserted.indexOf("```\nbody\n```"))
    }

    @Test
    fun hybridSliceRoundTripPreservesMarkdownBytes() {
        val source = "`当当`\n\n```当当\n王当红\n```\n\n还当"
        val segments = MarkdownSyntaxCore.splitReadSegments(source)
        val block = segments.filterIsInstance<ReadSegment.CodeBlock>().single()
        val slice = MarkdownSyntaxCore.fenceMarkdownSlice(source, block)
        val merged = MarkdownSyntaxCore.mergeSliceEdit(source, block.startOffset, block.startOffset + slice.length, slice)
        assertEquals(source, merged)
        val chunk = segments.filterIsInstance<ReadSegment.TextChunk>().last()
        val chunkEnd = chunk.startOffset + chunk.text.length
        val local = TextFieldValue(chunk.text, TextRange(chunk.text.length))
        val onlySel = FenceHybridLogic.applyHybridSliceEdit(source, chunk.startOffset, chunkEnd, local, chunk.text)
        assertEquals(source, onlySel.text)
    }

    @Test
    fun activeTextChunkIncludesCaretAtChunkEnd() {
        val source = "还当"
        val segments = MarkdownSyntaxCore.splitReadSegments(source)
        val chunk = segments.filterIsInstance<ReadSegment.TextChunk>().single()
        assertNotNull(MarkdownSyntaxCore.activeTextChunkContainingCaret(segments, chunk.startOffset + chunk.text.length))
    }

    @Test
    fun mergeSliceEditClampsSliceBounds() {
        assertEquals("x", MarkdownSyntaxCore.mergeSliceEdit("ab", 0, 99, "x"))
        val caret = MarkdownSyntaxCore.localSelectionRange(7, 7, 5, 3)
        assertEquals(2, caret.start)
        assertEquals(2, caret.end)
    }

    @Test
    fun enterInTextBelowFenceNeverReactivatesCodeBlock() {
        val doc = "`当当`\n\n```\n当当\n王当红\n```\n\n还当"
        val block = MarkdownSyntaxCore.splitReadSegments(doc).filterIsInstance<ReadSegment.CodeBlock>().single()
        val gapAfterClose = block.endOffset + 1
        assertNull(MarkdownSyntaxCore.fenceOpenLineStartContainingCaret(doc, gapAfterClose))
        val trailingChunk = MarkdownSyntaxCore.activeTextChunkContainingCaret(MarkdownSyntaxCore.splitReadSegments(doc), gapAfterClose)
        assertNotNull(trailingChunk)
        assertTrue("还当" in trailingChunk!!.text)
        var text = doc
        var caret = text.length
        repeat(3) {
            text = text.substring(0, caret) + "\n" + text.substring(caret)
            caret++
            val segments = MarkdownSyntaxCore.splitReadSegments(text)
            assertNull("enter #$it fell back into fence", MarkdownSyntaxCore.fenceOpenLineStartContainingCaret(text, caret))
            val chunk = MarkdownSyntaxCore.activeTextChunkContainingCaret(segments, caret)
            assertNotNull("enter #$it lost text chunk", chunk)
            assertNull(MarkdownSyntaxCore.fenceOpenLineStartContainingCaret(text, caret - 1))
        }
        val topCaret = doc.indexOf("`") + 1
        val withBreak = doc.substring(0, topCaret) + "\n" + doc.substring(topCaret)
        val topAfter = topCaret + 1
        assertNull(MarkdownSyntaxCore.fenceOpenLineStartContainingCaret(withBreak, topAfter))
        assertNotNull(MarkdownSyntaxCore.activeTextChunkContainingCaret(MarkdownSyntaxCore.splitReadSegments(withBreak), topAfter))
    }

    @Test
    fun enterAtCodeBodyEndStaysInsideFence() {
        val doc = "```kotlin\nline\n```\n尾段"
        val block = MarkdownSyntaxCore.splitReadSegments(doc).filterIsInstance<ReadSegment.CodeBlock>().single()
        val atBodyEnd = MarkdownSyntaxCore.codeBlockBodyEditOffset(doc, block)
        val next = doc.substring(0, atBodyEnd) + "\n" + doc.substring(atBodyEnd)
        val caret = atBodyEnd + 1
        assertEquals(block.startOffset, MarkdownSyntaxCore.fenceOpenLineStartContainingCaret(next, caret))
        assertNull(MarkdownSyntaxCore.activeTextChunkContainingCaret(MarkdownSyntaxCore.splitReadSegments(next), caret))
    }

    @Test
    fun activeEditingFenceSliceSpanStyleContract() {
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
        val doc = "```\nbody\n```"
        val block = MarkdownSyntaxCore.splitReadSegments(doc).filterIsInstance<ReadSegment.CodeBlock>().single()
        val slice = MarkdownSyntaxCore.fenceMarkdownSlice(doc, block)
        val caret = slice.indexOf("body") + "body".length
        val lineStart = slice.lastIndexOf('\n', caret - 1) + 1
        val rendered = wrapLongAsciiRuns(renderer.render(slice, lineStart, caret), slice)
        assertTrue(rendered.text.paragraphStyles.isEmpty())
        assertTrue(rendered.text.spanStyles.all { it.item.fontFamily == null })
        val fenceLine = rendered.text.spanStyles.firstOrNull { range ->
            rendered.text.text.substring(range.start, range.end.coerceAtMost(rendered.text.length)).contains("```")
        }
        assertNotNull(fenceLine)
        assertEquals(12f, fenceLine!!.item.fontSize.value, 0.01f)
    }

    @Test
    fun splitReadSegmentsTextChunkMatchesSliceBytes() {
        val samples = listOf(
            "leading\n\nprose\n\n```\nblock\n```\n\ntail\n",
            "- [ ] 买菜\n\n```a\n1\n```\n\nfoo",
            "---\n\n\nafter divider",
            "only prose\n\nwith gaps",
            "trailing nl\n",
        )
        for (raw in samples) {
            val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')
            for (chunk in MarkdownSyntaxCore.splitReadSegments(normalized).filterIsInstance<ReadSegment.TextChunk>()) {
                val slice = normalized.substring(chunk.startOffset, chunk.startOffset + chunk.text.length)
                assertEquals("chunk @" + chunk.startOffset, chunk.text, slice)
            }
        }
    }

    @Test
    fun splitHybridSegmentsExactPartitionInvariants() {
        val samples = listOf(
            "`当当`\n\n```当当\n王当红\n```\n\n还当",
            "```a\nb\n```\n还当",
            "```a\n1\n```\n\n```b\n2\n```",
            "front\n```k\nx\n```back",
            "top\n\n```\nc\n```",
        )
        for (markdown in samples) {
            val segments = FenceHybridLogic.splitHybridSegments(markdown)
            assertTrue(segments.isNotEmpty())
            var covered = 0
            for (i in segments.indices) {
                val seg = segments[i]
                when (seg) {
                    is HybridSegment.Prose -> {
                        val text = seg.sliceText(markdown)
                        assertEquals(markdown.substring(seg.startOffset, seg.endOffset), text)
                        if (text.isNotEmpty()) covered += text.length
                    }
                    is HybridSegment.CodeBlock -> {
                        val block = seg.block
                        val text = MarkdownSyntaxCore.fenceMarkdownSlice(markdown, block)
                        assertEquals(markdown.substring(block.startOffset, block.endOffset), text)
                        covered += text.length
                    }
                }
                if (i > 0) {
                    val prev = segments[i - 1]
                    val prevEnd = when (prev) {
                        is HybridSegment.Prose -> prev.endOffset
                        is HybridSegment.CodeBlock -> prev.block.endOffset
                    }
                    val nextStart = when (seg) {
                        is HybridSegment.Prose -> seg.startOffset
                        is HybridSegment.CodeBlock -> seg.block.startOffset
                    }
                    assertEquals(prevEnd + 1, nextStart)
                    assertEquals('\n', markdown[prevEnd])
                }
            }
        }
        val doc = "`当当`\n\n```当当\n王当红\n```\n\n还当"
        val spec = FenceHybridLogic.splitHybridSegments(doc)
        assertEquals(3, spec.size)
        val p0 = spec[0] as HybridSegment.Prose
        val c1 = spec[1] as HybridSegment.CodeBlock
        val p2 = spec[2] as HybridSegment.Prose
        assertEquals("`当当`\n", p0.sliceText(doc))
        assertEquals(6, c1.block.startOffset)
        assertEquals(19, c1.block.endOffset)
        assertEquals("\n还当", p2.sliceText(doc))
    }

    @Test
    fun applyHybridSliceEditMapsCaretToGlobalProseTail() {
        val text = "`当当`\n\n```当当\n王当红\n```\n\n还当"
        val prose = FenceHybridLogic.splitHybridSegments(text)[2] as HybridSegment.Prose
        val slice = prose.sliceText(text)
        val localNext = TextFieldValue(slice + "\n", TextRange(slice.length + 1))
        val merged = FenceHybridLogic.applyHybridSliceEdit(
            text,
            prose.startOffset,
            prose.startOffset + slice.length,
            localNext,
            slice,
        )
        assertEquals(prose.startOffset + localNext.selection.start, merged.selection.min)
        assertEquals(text.length + 1, merged.text.length)
    }

    @Test
    fun proseBelowFenceFiveEntersNeverJumpBackToCodeBlock() {
        var text = "`当当`\n\n```当当\n王当红\n```\n\n还当"
        var caret = text.length
        repeat(5) {
            val hybrid = FenceHybridLogic.splitHybridSegments(text)
            val active = FenceHybridLogic.findActiveHybridSegment(hybrid, caret)
            require(active >= 0)
            val prose = hybrid[active] as HybridSegment.Prose
            val slice = prose.sliceText(text)
            val mergeEnd = prose.startOffset + slice.length
            assertEquals(slice, text.substring(prose.startOffset, mergeEnd))
            val localCaret = MarkdownSyntaxCore.localSelectionRange(caret, caret, prose.startOffset, slice.length)
            val local = TextFieldValue(slice, localCaret)
            val localNext = TextFieldValue(
                slice.substring(0, local.selection.start) + '\n' + slice.substring(local.selection.end),
                TextRange(local.selection.start + 1),
            )
            val merged = FenceHybridLogic.applyHybridSliceEdit(
                text,
                prose.startOffset,
                mergeEnd,
                localNext,
                slice,
            )
            val nextLen = text.length + 1
            assertEquals(nextLen, merged.text.length)
            text = merged.text
            caret = merged.selection.min
            val hybridNext = FenceHybridLogic.splitHybridSegments(text)
            val activeNext = FenceHybridLogic.findActiveHybridSegment(hybridNext, caret)
            assertTrue(hybridNext[activeNext] is HybridSegment.Prose)
            val proseNext = hybridNext[activeNext] as HybridSegment.Prose
            val sliceNext = proseNext.sliceText(text)
            assertEquals(sliceNext, localNext.text)
            val range = MarkdownSyntaxCore.localSelectionRange(caret, caret, proseNext.startOffset, sliceNext.length)
            assertEquals(TextRange(sliceNext.length), range)
        }
    }

    @Test
    fun enterInsideCodeBlockAndAfterCloseFence() {
        val bodyDoc = "```kotlin\nline\n```\n尾"
        val block = MarkdownSyntaxCore.splitReadSegments(bodyDoc).filterIsInstance<ReadSegment.CodeBlock>().single()
        val slice = MarkdownSyntaxCore.fenceMarkdownSlice(bodyDoc, block)
        val bodyEnd = slice.indexOf("line") + "line".length
        val localBody = TextFieldValue(slice, TextRange(bodyEnd))
        val localNext = TextFieldValue(
            slice.substring(0, bodyEnd) + '\n' + slice.substring(bodyEnd),
            TextRange(bodyEnd + 1),
        )
        val mergedBody = FenceHybridLogic.applyHybridSliceEdit(
            bodyDoc,
            block.startOffset,
            block.endOffset,
            localNext,
            slice,
        )
        val blockNext = MarkdownSyntaxCore.splitReadSegments(mergedBody.text).filterIsInstance<ReadSegment.CodeBlock>().single()
        assertEquals(block.startOffset, blockNext.startOffset)
        assertTrue(MarkdownSyntaxCore.fenceMarkdownSlice(mergedBody.text, blockNext).contains("line\n"))
        assertFalse(MarkdownSyntaxCore.fenceMarkdownSlice(mergedBody.text, blockNext).endsWith("\n\n"))

        val closeDoc = "```\na\n```\n后"
        val closeBlock = MarkdownSyntaxCore.splitReadSegments(closeDoc).filterIsInstance<ReadSegment.CodeBlock>().single()
        val closeSlice = MarkdownSyntaxCore.fenceMarkdownSlice(closeDoc, closeBlock)
        val atClose = closeSlice.length
        val localClose = TextFieldValue(closeSlice, TextRange(atClose))
        val localCloseNext = TextFieldValue(closeSlice + "\n", TextRange(atClose + 1))
        val afterClose = FenceHybridLogic.applyHybridSliceEdit(
            closeDoc,
            closeBlock.startOffset,
            closeBlock.endOffset,
            localCloseNext,
            closeSlice,
        )
        val hybrid = FenceHybridLogic.splitHybridSegments(afterClose.text)
        val proseIdx = FenceHybridLogic.findActiveHybridSegment(hybrid, afterClose.selection.min)
        assertTrue(hybrid[proseIdx] is HybridSegment.Prose)
    }

    @Test
    fun todoProseBesideCodeBlockIsEditable() {
        val doc = "```a\nb\n```\n\n- [ ] 买菜"
        val caret = doc.indexOf("买菜") + "买菜".length
        val hybrid = FenceHybridLogic.splitHybridSegments(doc)
        val idx = FenceHybridLogic.findActiveHybridSegment(hybrid, caret)
        assertTrue(idx >= 0)
        assertTrue(hybrid[idx] is HybridSegment.Prose)
        assertTrue((hybrid[idx] as HybridSegment.Prose).sliceText(doc).contains("买菜"))
    }
}