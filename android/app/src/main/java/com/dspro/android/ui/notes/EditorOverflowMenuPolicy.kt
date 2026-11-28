package com.dspro.android.ui.notes

enum class EditorOverflowAction(val label: String) {
    Transcript("逐字稿"),
    Reorganize("重新整理"),
    MoveChaos("移入笔记"),
    MoveFolder("移入分组"),
    Export("导出"),
    Archive("归档"),
    Delete("删除"),
}

data class EditorOverflowMenuInput(
    val isChaosEntry: Boolean,
    val hasTranscriptMeta: Boolean,
    val canReorganize: Boolean,
    val showArchive: Boolean,
)

object EditorOverflowMenuPolicy {
    const val MAX_VISIBLE_ITEMS = 6

    fun buildItems(input: EditorOverflowMenuInput): List<EditorOverflowAction> {
        val items = mutableListOf<EditorOverflowAction>()
        if (input.hasTranscriptMeta) items += EditorOverflowAction.Transcript
        if (input.canReorganize) items += EditorOverflowAction.Reorganize
        items += if (input.isChaosEntry) EditorOverflowAction.MoveChaos else EditorOverflowAction.MoveFolder
        items += EditorOverflowAction.Export
        if (input.showArchive) items += EditorOverflowAction.Archive
        items += EditorOverflowAction.Delete
        check(items.size <= MAX_VISIBLE_ITEMS) { "编辑器菜单项超出上限：${items.size}" }
        check(items.last() == EditorOverflowAction.Delete) { "删除必须位于菜单底部" }
        return items
    }
}