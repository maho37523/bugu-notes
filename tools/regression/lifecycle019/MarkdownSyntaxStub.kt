package com.dspro.android.ui.notes

object MarkdownSyntaxCore {
    fun automaticTitleFromBody(content: String): String =
        content.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
}