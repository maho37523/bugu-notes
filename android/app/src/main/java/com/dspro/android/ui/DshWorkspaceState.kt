package com.dspro.android.ui

import androidx.compose.runtime.*
import com.dspro.android.data.*
import com.dspro.android.data.notes.AttachmentOwner
import com.dspro.android.data.notes.ChatAttachment
import com.dspro.android.data.notes.ChatDraft
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.ui.notes.NoteCollaborationCapture

internal enum class DshSheet { Attach, Sources, More }
internal const val MAX_MARKDOWN_IMPORT_BYTES = 2L * 1024L * 1024L

internal typealias PendingAttachment = ChatAttachment

internal data class ChatModelChoice(val provider: String, val model: String, val effort: ThinkingEffort, val budget: Int?)

internal data class DraftInput(
    val owner: AttachmentOwner,
    val folderId: String?,
    val text: String,
    val quote: String?,
    val noteIds: List<String>,
    val attachment: PendingAttachment?,
)

internal data class ReviewedSources(
    val draftKey: String,
    val target: GenerationTarget,
    val snapshot: com.dspro.android.data.notes.ContextSnapshot,
    val turns: List<ChatTurn>,
    val lines: List<String>,
)

internal data class ReplyFiling(val token: String, val messageId: Long, val session: Session, val body: String, val partial: Boolean)
internal class EditorConversation {
    var sessionId by mutableLongStateOf(0L)
    var historyFor by mutableLongStateOf(-1L)
    var loadFailed by mutableStateOf(false)
    var loadAttempt by mutableIntStateOf(0)
    var input by mutableStateOf("")
    val messages = mutableStateListOf<ChatMessage>()
    var capture: NoteCollaborationCapture? = null
}

internal data class EditorSend(
    val conversation: EditorConversation,
    val capture: NoteCollaborationCapture,
    val note: NoteEntity,
    val selection: Boolean,
) {
    fun consentKey() = if (conversation.sessionId == 0L) "editor:${note.id}" else "chat:${conversation.sessionId}"
}

internal data class NewWorkspaceContent(
    val chat: Boolean, val projectId: String?, val folderId: String?, val path: String,
    val unavailable: Boolean, val temporary: ChatDraft?, val keepActiveDraft: Boolean,
)
