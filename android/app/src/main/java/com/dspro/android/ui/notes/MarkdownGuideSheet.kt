package com.dspro.android.ui.notes

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.dspro.android.ui.PaperTokens
import com.dspro.android.ui.MarkdownText

internal data class MarkdownExample(val tool: String, val title: String, val source: String, val block: Boolean = false)

private val examples = listOf(
    MarkdownExample("H1", "一级标题", "# 旅途随记", true),
    MarkdownExample("H2", "二级标题", "## 清晨", true),
    MarkdownExample("H3", "三级标题", "### 河岸", true),
    MarkdownExample("B", "粗体", "**重要片段**"),
    MarkdownExample("I", "斜体", "*一句旁白*"),
    MarkdownExample("S", "删除线", "~~旧计划~~"),
    MarkdownExample("☐", "待办事项", "- [ ] 整理旅途照片", true),
    MarkdownExample("•", "无序列表", "- 笔记本\n- 钢笔", true),
    MarkdownExample("1.", "有序列表", "1. 收集素材\n2. 整理成稿", true),
    MarkdownExample("❝", "引用", "> 好的句子，值得再读一遍。", true),
    MarkdownExample("</>", "行内代码", "`val ink = 1`"),
    MarkdownExample("```", "代码块", "```kotlin\nval ink = 1\n```", true),
    MarkdownExample("—", "分隔线", "---", true),
    MarkdownExample("[[ ]]", "笔记双链", "[[旅途随记]]"),
    MarkdownExample("链接", "超链接", "[示例网页](https://example.com)"),
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MarkdownGuideSheet(onDismiss: () -> Unit, onInsert: (MarkdownExample) -> Unit) {
    val colors = MaterialTheme.colorScheme
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = PaperTokens.SheetShape,
        containerColor = colors.background,
    ) {
        Text("Markdown 语法指南", style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 20.dp))
        LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 560.dp).navigationBarsPadding(),
            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(examples, key = { it.title }) { example ->
                Surface(color = colors.surfaceContainer, shape = MaterialTheme.shapes.large) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${example.tool}  ${example.title}", style = MaterialTheme.typography.titleSmall)
                        Surface(color = colors.surfaceContainerLow, shape = MaterialTheme.shapes.small) {
                            SelectionContainer {
                                Text(example.source, Modifier.fillMaxWidth().padding(10.dp),
                                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                            }
                        }
                        MarkdownText(example.source, preserveLineBreaks = true, paragraphBottomPadding = false)
                        TextButton(onClick = { onInsert(example) }, modifier = Modifier.align(Alignment.End)) {
                            Text("试着插入")
                        }
                    }
                }
            }
        }
    }
}

internal fun insertMarkdownExample(document: NoteDocument, source: String, block: Boolean, caretOffset: Int = source.length) {
    val field = FenceHybridLogic.applySafeInsertField(document.value)
    if (field.composition != null) return
    val offset = field.selection.max
    val before = field.text.substring(0, offset)
    val after = field.text.substring(offset)
    val prefix = if (block && before.isNotEmpty()) "\n".repeat(2 - before.takeLast(2).takeLastWhile { it == '\n' }.length) else ""
    val suffix = if (block && after.isNotEmpty()) "\n".repeat(2 - after.take(2).takeWhile { it == '\n' }.length) else ""
    document.edit(TextFieldValue(before + prefix + source + suffix + after, TextRange(offset + prefix.length + caretOffset)))
}
