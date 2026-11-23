package com.dspro.android.ui

import android.os.Bundle

internal enum class Screen {
    Library, NoteEditor, StandaloneChat, Search, Projects, Settings, Api, Memory, Archive, Trash;

    val isContent: Boolean get() = this == NoteEditor || this == StandaloneChat
}

/** Small, reconstructible location state. Draft text and credentials stay in their existing stores. */
internal data class WorkspaceLocation(
    val screen: Screen,
    val projectId: String?,
    val sessionId: Long,
    val noteId: String?,
    val folderId: String?,
    val messageId: Long? = null,
    val messageOffset: Int = 0,
    val query: String = "",
    val tag: String? = null,
    val type: String? = null,
    val searchIndex: Int = 0,
    val searchOffset: Int = 0,
    val blankNote: Boolean = false,
    val contentFolderId: String? = null,
) {
    fun save() = Bundle().apply {
        putString("screen", screen.name)
        putString("project", projectId)
        putLong("chat", sessionId)
        putString("note", noteId)
        putString("folder", folderId)
        messageId?.let { putLong("message", it) }
        putInt("messageOffset", messageOffset)
        putString("query", query)
        putString("tag", tag)
        putString("type", type)
        putInt("searchIndex", searchIndex)
        putInt("searchOffset", searchOffset)
        putBoolean("blankNote", blankNote)
        putString("contentFolder", contentFolderId)
    }

    companion object {
        fun restore(bundle: Bundle?): WorkspaceLocation? {
            if (bundle == null) return null
            val noteId = bundle.getString("note")
            val screen = when (val name = bundle.getString("screen")) {
                "Chat" -> if (noteId == null) Screen.StandaloneChat else Screen.NoteEditor
                "Archived" -> Screen.Archive
                "Categories", "Tasks", "Plugins" -> Screen.Library
                else -> Screen.entries.firstOrNull { it.name == name } ?: return null
            }
            return WorkspaceLocation(screen, bundle.getString("project"), bundle.getLong("chat"),
                noteId, bundle.getString("folder"),
                bundle.getLong("message").takeIf { bundle.containsKey("message") }, bundle.getInt("messageOffset"),
                bundle.getString("query").orEmpty(), bundle.getString("tag"), bundle.getString("type"),
                bundle.getInt("searchIndex"), bundle.getInt("searchOffset"),
                bundle.getBoolean("blankNote"), bundle.getString("contentFolder"))
        }
    }
}

internal data class ChatReadingPosition(val messageId: Long, val offset: Int)
