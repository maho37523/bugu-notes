package com.dspro.android.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf

internal data class VisibleBatchItems(
    val notes: Set<String> = emptySet(),
    val chats: Set<Long> = emptySet(),
) {
    val hasAny: Boolean get() = notes.isNotEmpty() || chats.isNotEmpty()
}

@Stable
internal class BatchVisibleRegistry {
    private val panes = mutableStateMapOf<String, VisibleBatchItems>()

    fun update(pane: String, notes: Set<String>, chats: Set<Long> = emptySet()) {
        val next = VisibleBatchItems(notes, chats)
        if (panes[pane] == next) return
        panes[pane] = next
    }

    fun itemsFor(pane: String): VisibleBatchItems = when (pane) {
        "library", "chaos", "archive" -> panes[pane] ?: VisibleBatchItems()
        else -> VisibleBatchItems()
    }

    fun retainSelectionIfActive(pane: String, activePane: String, selection: BatchSelection): BatchSelection {
        if (pane != activePane) return selection
        val items = itemsFor(pane)
        return selection.retainVisible(items.notes, items.chats)
    }

    fun reportAndRetain(
        pane: String,
        activePane: String,
        notes: Set<String>,
        chats: Set<Long> = emptySet(),
        selection: BatchSelection,
    ): BatchSelection {
        update(pane, notes, chats)
        return retainSelectionIfActive(pane, activePane, selection)
    }
}