package com.dspro.android.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

internal enum class NoteCollaborationEdit { Replace, Insert }

internal class NoteCollaborationCapture(field: TextFieldValue) {
    val fullText = field.text
    val selection = field.selection.takeUnless { it.collapsed }?.let { TextRange(it.min, it.max) }
    val excerpt = selection?.let { fullText.substring(it.min, it.max) }

    fun apply(current: TextFieldValue, useSelection: Boolean, action: NoteCollaborationEdit, reply: String): TextFieldValue? {
        if (reply.isBlank()) return null
        val target = if (useSelection) requireNotNull(selection) else null
        if ((target != null || action == NoteCollaborationEdit.Replace) && current.text != fullText) return null
        val end = target?.max ?: current.text.length
        val start = if (action == NoteCollaborationEdit.Replace) target?.min ?: 0 else end
        val inserted = if (action == NoteCollaborationEdit.Insert) "\n\n$reply" else reply
        return TextFieldValue(current.text.replaceRange(start, end, inserted), TextRange(start + inserted.length))
    }
}
