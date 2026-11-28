package com.dspro.android.ui.notes

import com.dspro.android.data.notes.NoteAttachmentMarkdown
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import com.dspro.android.ui.inlineMarkdown

private fun testNoteLineRenderer() = NoteLineRenderer(
    accent = Color.Black,
    fenceCodeBg = Color.White,
    inlineCodeBg = Color.White,
    inlineCodeFg = Color.Black,
    primary = Color.Black,
    onSurfaceVariant = Color.Gray,
    fenceFade = Color.Gray,
)

fun main() {
    listOf("", "# 标题\n\n***\n\n正文🙂", "```\n\n***\n```\n\n", "| a | b |\n|---|---|\n| 1 | 2 |", "末尾\n\n").forEach { source ->
        val blocks = liveBlocks(source)
        check(blocks.joinToString("") { source.substring(it.start, it.end) } == source)
        blocks.zipWithNext().forEach { (a, b) -> check(a.end == b.start) }
    }
    check(liveBlocks("```\n\n***\n```").size == 1)

    val reverseSource = "中文😀 first\n\nsecond\n\n```\ncode\n```"
    val continuous = NoteDocument(reverseSource)
    continuous.edit(continuous.value.copy(selection = TextRange(reverseSource.length - 2, 2)))
    val selectedState = continuous.value
    val capture = NoteCollaborationCapture(selectedState)
    check(capture.fullText == reverseSource && capture.selection == TextRange(2, reverseSource.length - 2))
    check(capture.excerpt == reverseSource.substring(2, reverseSource.length - 2))
    val reply = "**改写😀**\r\n新段落"
    val movedCaret = selectedState.copy(selection = TextRange.Zero)
    val replace = requireNotNull(capture.apply(movedCaret, true, NoteCollaborationEdit.Replace, reply))
    check(replace.text == reverseSource.replaceRange(2, reverseSource.length - 2, reply))
    check(replace.selection == TextRange(2 + reply.length))
    val insert = requireNotNull(capture.apply(movedCaret, true, NoteCollaborationEdit.Insert, reply))
    check(insert.text == reverseSource.replaceRange(reverseSource.length - 2, reverseSource.length - 2, "\n\n$reply"))
    check(insert.selection == TextRange(reverseSource.length + reply.length))
    val fullCapture = NoteCollaborationCapture(movedCaret)
    check(fullCapture.selection == null)
    check(fullCapture.apply(movedCaret, false, NoteCollaborationEdit.Replace, reply) == TextFieldValue(reply, TextRange(reply.length)))
    check(capture.apply(movedCaret, false, NoteCollaborationEdit.Insert, reply)?.text == "$reverseSource\n\n$reply")
    val stale = TextFieldValue("前插$reverseSource")
    check(capture.apply(stale, true, NoteCollaborationEdit.Replace, reply) == null)
    check(capture.apply(stale, true, NoteCollaborationEdit.Insert, reply) == null)
    check(capture.apply(stale, false, NoteCollaborationEdit.Replace, reply) == null)
    val append = requireNotNull(fullCapture.apply(stale, false, NoteCollaborationEdit.Insert, reply))
    check(append.text == "${stale.text}\n\n$reply" && append.selection == TextRange(append.text.length))
    continuous.edit(replace)
    continuous.undo()
    check(continuous.value == selectedState)
    println("PASS: AI edits use captured raw UTF-16 selection, reject stale replacement, and restore text and selection through editor undo")
    continuous.edit(TextFieldValue(reverseSource.replaceRange(2, reverseSource.length - 2, "replacement"), TextRange(13)))
    continuous.undo()
    check(continuous.value == selectedState)
    continuous.redo()
    check(continuous.readMarkdown().contains("replacement"))
    val composingState = TextFieldValue("中文输入\n\n😀", TextRange(4), TextRange(0, 4))
    continuous.edit(composingState)
    val revisionBefore = continuous.revision
    continuous.edit(composingState.copy(composition = null))
    check(continuous.revision == revisionBefore)

    val image = "![同名😀](attachment:shared)"
    val sized = "![同名😀 {bugu-width=64%}](attachment:shared)"
    val originalPhotos = "$image\n中文😀\n$image\n`$sized`\n```md\n$sized\n```"
    val secondImage = originalPhotos.indexOf(image, image.length)
    val photoDocument = NoteDocument(originalPhotos)
    val revision = photoDocument.revision
    check(photoDocument.resizeImage(secondImage, image, 64, revision))
    val changed = originalPhotos.replaceRange(secondImage, secondImage + image.length, sized)
    check(photoDocument.readMarkdown() == changed)
    check(!photoDocument.resizeImage(0, image, 50, revision))
    check(NoteAttachmentMarkdown.references(changed).map { it.widthPercent } == listOf(100, 64))
    check(NoteAttachmentMarkdown.withoutImageSizes(changed) == originalPhotos)
    photoDocument.undo()
    check(photoDocument.readMarkdown() == originalPhotos)
    photoDocument.redo()
    check(photoDocument.readMarkdown() == changed)
    photoDocument.edit(photoDocument.value.copy(composition = TextRange(0, 1)))
    check(!photoDocument.resizeImage(0, image, 50, photoDocument.revision))
    check(NoteAttachmentMarkdown.automaticTitle("$image\n$sized").isBlank())
    check(NoteAttachmentMarkdown.automaticTitle("$sized\n# 手写正文标题") == "手写正文标题")
    check(NoteAttachmentMarkdown.automaticTitle("前言 $image") == "前言")
    check(NoteAttachmentMarkdown.withoutImageSizes("\\$sized") == "\\$sized")
    println("PASS: per-occurrence image size, stale/IME rejection, undo/redo, title and export")
    val attachment = "[合成文件](attachment:fixture)"
    fun checkInsert(source: String, selection: TextRange, expected: String, caret: Int) {
        val document = NoteDocument(source)
        document.edit(document.value.copy(selection = selection))
        val request = document.captureAttachment()
        check(request.insert(attachment))
        check(document.readMarkdown() == expected && document.value.selection == TextRange(caret))
        check(!request.insert(attachment))
        document.undo()
        check(document.readMarkdown() == source)
        check(
            document.value.selection == selection ||
                document.value.selection == TextRange(selection.min, selection.min),
        )
        document.redo()
        check(document.readMarkdown() == expected)
    }
    checkInsert("", TextRange.Zero, "$attachment\n", attachment.length + 1)
    checkInsert("开头", TextRange.Zero, "$attachment\n开头", attachment.length + 1)
    checkInsert("中文😀\n下段", TextRange(5), "中文😀\n$attachment\n下段", 6 + attachment.length)
    checkInsert("中文😀\n下段", TextRange(4), "中文😀\n$attachment\n下段", 6 + attachment.length)
    checkInsert("中文😀\r\n下段", TextRange(4), "中文😀\n$attachment\r\n下段", 7 + attachment.length)
    checkInsert("中文😀删去尾巴", TextRange(6, 4), "中文😀\n$attachment\n尾巴", 6 + attachment.length)
    checkInsert("末尾", TextRange(2), "末尾\n$attachment\n", 4 + attachment.length)
    val pending = NoteDocument("原文")
    val oldRequest = pending.captureAttachment()
    check(!oldRequest.matches(NoteDocument(pending.readMarkdown())))
    pending.edit(TextFieldValue("新正文"))
    pending.undo()
    check(pending.readMarkdown() == "原文" && !oldRequest.insert(attachment))

    val original = "# 标题\r\n\r\n**粗体**、_斜体_\r\n\r\n```kotlin\n**代码**\n```\n最后一段  "
    val doc = NoteDocument(original)
    check(doc.readMarkdown() == original)
    doc.edit(doc.value.copy(selection = TextRange(0, original.length)))
    check(!doc.canUndo && doc.revision == 0)
    doc.edit(TextFieldValue("跨段替换\n第二段"), typing = true)
    check(doc.readMarkdown() == "跨段替换\n第二段")
    doc.undo()
    check(doc.readMarkdown() == original && doc.canRedo)
    doc.redo()
    check(doc.readMarkdown() == "跨段替换\n第二段")
    val renderer = testNoteLineRenderer()
    val rendered = renderer.render(original, 0)
    check(rendered.text.length == original.length)
    check(rendered.text.contains('\u200B'))
    check(rendered.spanStyles.any { it.item.fontWeight == FontWeight.Bold })
    check(rendered.spanStyles.none { it.item.color == Color.Transparent })
    check(rendered.spanStyles.any { it.item.background == Color.White })
    check(renderer.render("**粗体**", 0).let { it.text == "**粗体**" && it.spanStyles.none { style -> style.item.color == Color.Transparent } })
    val inlineSource = "**粗** `code` [link](https://example.org) [[笔记]]"
    val inlineHidden = inlineMarkdown(inlineSource, Color.Black, Color.White, showSyntax = true, hideMarkers = true)
    check(inlineHidden.length == inlineSource.length && inlineHidden.text.contains("粗") && inlineHidden.text.contains("code") && inlineHidden.text.contains("link"))
    check(!inlineHidden.text.contains("**") && !inlineHidden.text.contains("https://example.org"))
    val listSource = "- 第一项\n  * 缩进项\n1. 第一序号\n2) 第二序号\n算式 a - b\n---\n```\n- 代码里的标记\n```"
    val listDoc = NoteDocument(listSource)
    val listRenderer = testNoteLineRenderer()
    val inactiveLists = listRenderer.render(listSource, listSource.length)
    val activeLists = listRenderer.render(listSource, 0)
    check(inactiveLists.text.startsWith("• 第一项\n  • 缩进项\n1. 第一序号\n2) 第二序号"))
    check(activeLists.text.startsWith("• 第一项\n  • 缩进项\n1. 第一序号\n2) 第二序号"))
    check(inactiveLists.text.contains("算式 a - b"))
    check(inactiveLists.text.contains("代码里的标记"))
    val quote = listRenderer.render("> 引用内容", -1)
    check(quote.length == "> 引用内容".length && quote.text.replace("\u200B", "").contains("引用内容"))
    check(inactiveLists.spanStyles.none { it.item.color == Color.Transparent && it.start <= 0 && it.end > 0 })
    listDoc.edit(listDoc.value.copy(selection = TextRange(2, 5)))
    check(listDoc.readMarkdown() == listSource && listDoc.value.selection == TextRange(2, 5))
    val unicode = "# 标题 😀\n**中文🙂**\n- 结束"
    val unicodeRendered = listRenderer.render(unicode, -1)
    check(unicodeRendered.text.length == unicode.length)
    check(unicodeRendered.text.replace("\u200B", "").contains("中文🙂"))
    check(NoteDocument(unicode).readMarkdown() == unicode)
    val unicodeDoc = NoteDocument(unicode)
    unicodeDoc.edit(unicodeDoc.value.copy(selection = TextRange(unicode.length, 2)))
    check(unicodeDoc.value.selection == TextRange(unicode.length, 2))
    val long = (1..4000).joinToString("\n\n") { "段落 $it，含 **粗体**  " }
    val renderedLong = renderer.render(long, 0)
    check(renderedLong.text.length == long.length && renderedLong.text.contains('\u200B'))
    for (offset in 0..long.length step 97) {
        check(androidx.compose.ui.text.input.OffsetMapping.Identity.originalToTransformed(offset) == offset)
        check(androidx.compose.ui.text.input.OffsetMapping.Identity.transformedToOriginal(offset) == offset)
    }
    check(NoteDocument(long).readMarkdown() == long)
    fun type(source: String, input: String, cursor: Int = source.length): TextFieldValue = automaticEdit(
        TextFieldValue(source, TextRange(cursor)), TextFieldValue(source.substring(0, cursor) + input + source.substring(cursor), TextRange(cursor + input.length)))
    check(type("1. item", "\n").let { it.text == "1. item\n2. " && it.selection.start == it.text.length })
    check(type("  - [x] 完成", "\n").text == "  - [x] 完成\n  - [ ] ")
    check(type("- ", "\n").text == "\n")
    check(type("plain", "\n").text == "plain\n")
    check(type("```\n1. code", "\n").text == "```\n1. code\n")
    check(type("", "(").let { it.text == "()" && it.selection.start == 1 })
    check(type("()", ")", 1).let { it.text == "()" && it.selection.start == 2 })
    check(type("can", "'").text == "can'")
    val selected = automaticEdit(TextFieldValue("中文😀", TextRange(0, 4)), TextFieldValue("[", TextRange(1)))
    check(selected.text == "[中文😀]" && selected.selection == TextRange(1, 5))
    val composing = TextFieldValue("(", TextRange(1), TextRange(0, 1))
    check(automaticEdit(TextFieldValue(""), composing) == composing)
    check(type("", "(粘贴)").text == "(粘贴)")
    check(automaticEdit(TextFieldValue("()", TextRange(1)), TextFieldValue(")", TextRange(0))).text == "")
    val indented = indentLines(TextFieldValue("- a\n- b", TextRange(0, 7)), false)
    check(indented.text == "  - a\n  - b")
    check(indentLines(indented, true).text == "- a\n- b")
    val autoDoc = NoteDocument("")
    autoDoc.edit(type("", "("))
    autoDoc.undo(); check(autoDoc.readMarkdown().isEmpty())
    autoDoc.redo(); check(autoDoc.readMarkdown() == "()" && autoDoc.value.selection.start == 1)
    check(com.dspro.android.ui.MarkdownParser.blocks("- [ ] task").filterIsInstance<com.dspro.android.ui.MdBlock.Bullet>().single().marker == "☐")
    check(com.dspro.android.ui.MarkdownParser.blocks("A | B\n--- | :---:\na | b").filterIsInstance<com.dspro.android.ui.MdBlock.Table>().single().rows.single() == listOf("a", "b"))
    check(inlineMarkdown("~~删除~~", Color.Black, Color.White).spanStyles.any { it.item.textDecoration == androidx.compose.ui.text.style.TextDecoration.LineThrough })
    check(type("**", "*", 1).let { it.text == "****" && it.selection.start == 2 })
    check(type("``", "`").text == "```")
    val longRun="中文 " + "ABCDEFGHIJKLMNOPQRSTUVWXYZ".repeat(4) + " 😀结尾"
    val wrapped=wrapLongAsciiRuns(androidx.compose.ui.text.AnnotatedString(longRun),longRun)
    check(wrapped.text.text.replace("\u200B", "")==longRun)
    for (offset in 0..longRun.length) {
        check(wrapped.offsetMapping.transformedToOriginal(wrapped.offsetMapping.originalToTransformed(offset))==offset)
    }
    for (offset in 1..wrapped.text.length) check(wrapped.offsetMapping.transformedToOriginal(offset)>=wrapped.offsetMapping.transformedToOriginal(offset-1))
    check(NoteDocument(longRun).readMarkdown()==longRun)
    val styledRun=androidx.compose.ui.text.buildAnnotatedString {
        append(longRun)
        addStyle(androidx.compose.ui.text.SpanStyle(fontWeight=FontWeight.Bold),0,longRun.length)
        addStringAnnotation("fixture","source",0,longRun.length)
        addLink(androidx.compose.ui.text.LinkAnnotation.Url("https://example.invalid/"),0,longRun.length)
    }
    val styledWrapped=wrapLongAsciiRuns(styledRun,longRun)
    check(styledWrapped.text.spanStyles.single().end==styledWrapped.text.length)
    check(styledWrapped.text.getStringAnnotations("fixture",0,styledWrapped.text.length).single().item=="source")
    check(styledWrapped.text.getLinkAnnotations(0,styledWrapped.text.length).size==1)
    println("PASS: long ASCII run visual breaks with reversible UTF-16 mapping; raw Chinese/emoji content unchanged")
    check(com.dspro.android.ui.MarkdownParser.blocks("first  \nsecond").filterIsInstance<com.dspro.android.ui.MdBlock.Paragraph>().single().text=="first\nsecond")
    check(com.dspro.android.ui.MarkdownParser.blocks("first\\\nsecond").filterIsInstance<com.dspro.android.ui.MdBlock.Paragraph>().single().text=="first\nsecond")
    check(com.dspro.android.ui.MarkdownParser.blocks("- item\n---").first() is com.dspro.android.ui.MdBlock.Bullet)
    println("PASS: committed list continuation/exit/tasks, code fence bypass, pairs/closers/deletion/selection, IME/paste bypass, indent, atomic undo, GFM table/task/strike")
    println("PASS: document-wide selection, edit/undo/redo, formatting, live bullets and ordered lists, code fences, exact source/selection and 4,000 paragraphs")
}
