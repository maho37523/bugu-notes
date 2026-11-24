package com.dspro.android.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AddComment
import androidx.compose.material.icons.automirrored.outlined.NoteAdd
import androidx.compose.material.icons.outlined.BookmarkAdd
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.ThumbDown
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role as SemanticRole
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.style.TextAlign
import com.dspro.android.data.notes.ContextSnapshotService
import com.dspro.android.background.GenerationToolStatus
import com.dspro.android.data.notes.WorkspaceAction
import com.dspro.android.data.notes.WorkspaceActionTrace
import com.dspro.android.ui.notes.NoteCollaborationEdit
import com.dspro.android.ui.notes.NoteCollaborationCapture
import kotlinx.coroutines.launch
import com.dspro.android.data.ChatMessage
import com.dspro.android.data.MsgStatus
import com.dspro.android.data.Role

private const val MAX_QUOTE_LENGTH = 4000

enum class ChatAction { Copy, Regenerate, Share, Speak, Like, Dislike, SaveNote, AppendNote, AppendContextNote, Remember }

internal class EditorReplyActions(
    val hasSelection: Boolean,
    val onApply: (NoteCollaborationEdit, String) -> Unit,
)

@Composable
internal fun NoteCollaborationChat(
    captured: NoteCollaborationCapture,
    sessionId: Long,
    messages: List<ChatMessage>,
    input: String,
    onInputChange: (String) -> Unit,
    streaming: Boolean,
    busy: Boolean,
    provider: String,
    modelLabel: String,
    apiConfigured: Boolean,
    onConfigure: () -> Unit,
    onOpenModelPicker: () -> Unit,
    onNewTopic: () -> Unit,
    onSend: (Boolean) -> Unit,
    onStop: () -> Unit,
    onSources: (ChatMessage) -> Unit,
    onCopy: (String) -> Unit,
    onReasoningToggle: (Long) -> Unit,
    onApply: (NoteCollaborationEdit, String, Boolean) -> Unit,
) {
    var useSelection by remember(captured) { mutableStateOf(captured.selection != null) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(messages.lastOrNull()?.id) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.lastIndex)
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = PaperTokens.ScreenPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("AI 协作", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(
                onClick = { keyboard?.hide(); onOpenModelPicker() },
                enabled = !busy && !streaming,
                modifier = Modifier.widthIn(max = 200.dp),
            ) {
                Text(modelLabel.ifBlank { "选择模型" }, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false))
                Icon(Icons.Outlined.ExpandMore, "选择模型", Modifier.size(16.dp))
            }
            IconButton(onClick = { keyboard?.hide(); onNewTopic() }, enabled = !busy && sessionId != 0L) {
                Icon(Icons.Outlined.AddComment, "新开话题", Modifier.size(20.dp))
            }
        }
        ChatConversation(
            sessionId = sessionId, messages = messages, listState = listState,
            input = input, onInputChange = onInputChange, isStreaming = streaming, busy = busy,
            onSend = { onSend(useSelection) }, onStop = onStop,
            onLatest = { if (messages.isNotEmpty()) scope.launch { listState.animateScrollToItem(messages.lastIndex) } },
            onOpenSources = onSources, onOpenNote = null,
            onMessageAction = { msg, action -> if (action == ChatAction.Copy) onCopy(msg.text) },
            onReasoningToggle = onReasoningToggle,
            provider = provider, onQuote = {}, apiConfigured = apiConfigured,
            onConfigureApi = onConfigure,
            editorActions = EditorReplyActions(useSelection) { action, reply -> onApply(action, reply, useSelection) },
            editorContext = {
                val text = if (useSelection) requireNotNull(captured.excerpt) else captured.fullText
                val count = remember(text) { text.codePointCount(0, text.length) }
                Row(
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    DshPill(
                        text = if (useSelection) "✂️ 已锁定选中片段（${count} 字）" else "📄 已关联当前笔记全文（${count} 字）",
                        modifier = Modifier.weight(1f, fill = false).padding(vertical = 4.dp),
                        onClick = if (useSelection && !busy && !streaming) ({ useSelection = false }) else null,
                    )
                    if (useSelection) TextButton(
                        onClick = { useSelection = false },
                        enabled = !busy && !streaming,
                        contentPadding = PaddingValues(horizontal = 4.dp),
                    ) { Text("📄 改为关联全文", style = MaterialTheme.typography.labelSmall) }
                }
            },
        )
    }
}

@Composable
internal fun ChatScaffold(
    title: String,
    onBack: () -> Unit,
    backLabel: String,
    onNewChat: () -> Unit,
    busy: Boolean,
    status: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    Column(Modifier.fillMaxSize().background(colors.paperBackground).statusBarsPadding().imePadding()) {
        Row(
            Modifier.fillMaxWidth().height(56.dp).padding(horizontal = PaperTokens.ScreenPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = {
                    focus.clearFocus(force = true)
                    keyboard?.hide()
                    onBack()
                },
                enabled = !busy,
                modifier = Modifier.size(48.dp),
                colors = IconButtonDefaults.iconButtonColors(contentColor = colors.onBackground),
            ) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, backLabel, Modifier.size(19.dp))
            }
            var previousTitle by remember { mutableStateOf(title) }
            LaunchedEffect(title) { previousTitle = title }
            AnimatedContent(title, Modifier.weight(1f).padding(horizontal = 4.dp), rememberPaperSlideContentSpec(title >= previousTitle), label = "灵感对话标题") { displayed ->
                Text(displayed, Modifier.fillMaxWidth(), color = colors.onBackground, style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = {
                focus.clearFocus(force = true)
                keyboard?.hide()
                onNewChat()
            }, enabled = !busy, modifier = Modifier.size(48.dp),
                colors = IconButtonDefaults.iconButtonColors(contentColor = colors.onBackground),
            ) {
                Icon(Icons.Outlined.Add, "新建对话", Modifier.size(21.dp))
            }
        }
        PaperDivider()
        status()
        Box(Modifier.weight(1f).fillMaxWidth()) { content() }
    }
}
@Composable
internal fun ChatConversation(
    sessionId: Long,
    messages: List<ChatMessage>,
    listState: LazyListState,
    input: String,
    onInputChange: (String) -> Unit,
    toolStatus: GenerationToolStatus? = null,
    isStreaming: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onLatest: () -> Unit = {},
    onOpenSources: (ChatMessage) -> Unit,
    onOpenNote: ((String) -> Unit)?,
    onOpenNoteId: ((String) -> Unit)? = null,
    noteCitationAccessible: (String) -> Boolean = { true },
    contextNoteIdFor: (ChatMessage) -> String? = { null },
    onMessageAction: (ChatMessage, ChatAction) -> Unit,
    onReasoningToggle: (Long) -> Unit,
    onAddContext: (() -> Unit)? = null,
    provider: String,
    attachment: String? = null,
    onClearAttachment: () -> Unit = {},
    noteTitles: List<String> = emptyList(),
    onRemoveNote: (Int) -> Unit = {},
    quotedText: String? = null,
    onClearQuote: () -> Unit = {},
    onQuote: (String) -> Unit,
    apiConfigured: Boolean,
    onConfigureApi: () -> Unit,
    busy: Boolean = false,
    editorActions: EditorReplyActions? = null,
    editorContext: @Composable (() -> Unit)? = null,
    noteScope: @Composable (() -> Unit)? = null,
    modelLabel: String = "",
    onOpenModelPicker: (() -> Unit)? = null,
) {
    val c = Dsh.colors
    val keyboard = LocalSoftwareKeyboardController.current
    val connectionHint = when (provider) {
        "chatgpt" -> "尚未连接可用的 ChatGPT 订阅账号"
        "moonshot-cn" -> "尚未选择账号可用的 Kimi 模型"
        else -> "还没有配置 API Key"
    }
    var quoteSource by remember(sessionId) { mutableStateOf<String?>(null) }
    quoteSource?.let { source ->
        QuoteSelectionSheet(
            source = source,
            onDismiss = { quoteSource = null },
            onConfirm = {
                quoteSource = null
                onQuote(it)
            },
        )
    }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.paperBackground).paperGrain(c.onSurface),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (!apiConfigured && messages.isNotEmpty()) {
            ApiBanner(onConfigureApi, connectionHint)
        }
        Box(Modifier.weight(1f).fillMaxWidth().dismissKeyboardOnTap { keyboard?.hide() }, contentAlignment = Alignment.TopCenter) {
            MessageList(
                messages = messages,
                toolStatus = toolStatus,
                listState = listState,
                onOpenSources = onOpenSources,
                onOpenNote = onOpenNote,
                onOpenNoteId = onOpenNoteId,
                noteCitationAccessible = noteCitationAccessible,
                contextNoteIdFor = contextNoteIdFor,
                onMessageAction = onMessageAction,
                onSelectQuote = { quoteSource = it },
                onReasoningToggle = onReasoningToggle,
                editorActions = editorActions,
                busy = busy,
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
            )
            if (messages.isEmpty() && sessionId == 0L && editorActions == null) {
                EmptyInspirationChat(
                    enabled = input.isBlank() && !busy && !isStreaming,
                    onPrompt = onInputChange,
                    onConfigure = onConfigureApi.takeUnless { apiConfigured },
                    modifier = Modifier.align(BiasAlignment(0f, -0.28f)),
                )
            } else if (messages.isEmpty() && !apiConfigured) {
                Column(Modifier.align(Alignment.Center).padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Outlined.Lock, null, Modifier.size(21.dp), tint = c.muted)
                    Spacer(Modifier.height(12.dp))
                    Text(connectionHint, color = c.muted, style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = onConfigureApi) { Text("打开设置") }
                }
            }
            if (listState.canScrollForward) {
                val colors = MaterialTheme.colorScheme
                Surface(
                    onClick = onLatest,
                    shape = CircleShape,
                    color = colors.surfaceContainerHigh,
                    contentColor = colors.onSurface,
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    shadowElevation = 4.dp,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(end = PaperTokens.ScreenPadding, bottom = 8.dp),
                ) {
                    Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Outlined.ArrowDownward, null, Modifier.size(16.dp))
                        Text("回到最新", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }

        editorContext?.invoke()
        Composer(
            input = input,
            onInputChange = onInputChange,
            isStreaming = isStreaming,
            onSend = onSend,
            onStop = onStop,
            onAddContext = onAddContext,
            attachment = attachment,
            onClearAttachment = onClearAttachment,
            noteTitles = noteTitles,
            onRemoveNote = onRemoveNote,
            quotedText = quotedText,
            onClearQuote = onClearQuote,
            busy = busy,
            embedded = editorActions != null,
            modelLabel = modelLabel,
            onOpenModelPicker = onOpenModelPicker,
            noteScope = noteScope,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyInspirationChat(
    enabled: Boolean,
    onPrompt: (String) -> Unit,
    onConfigure: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier.widthIn(max = 440.dp).padding(horizontal = 24.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.height(12.dp))
        Text("铺开素笺，接住一点灵感", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        Spacer(Modifier.height(14.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val prompts = listOf(
                "梳理当前项目笔记" to "帮我梳理当前项目的笔记，提炼共同主题和接下来可以推进的事项。",
                "头脑风暴结构大纲" to "和我一起头脑风暴，先厘清主题和读者，再搭一份结构大纲。",
                "自由灵感问答" to "我想聊一个还没成形的想法。请先问我一个问题，帮我把想法说清楚。",
            )
            val scheme = MaterialTheme.colorScheme
            prompts.forEach { (label, prompt) ->
                Surface(
                    onClick = { onPrompt(prompt) }, enabled = enabled, shape = PaperTokens.PillShape,
                    color = scheme.surfaceContainerLow, border = cardBorder(scheme, false),
                    modifier = Modifier.paperPressable(enabled = enabled),
                ) {
                    Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp))
                }
            }
        }
        if (onConfigure != null) TextButton(onClick = onConfigure) { Text("配置模型连接") }
    }
}

@Composable
private fun MessageList(
    messages: List<ChatMessage>,
    toolStatus: GenerationToolStatus?,
    listState: LazyListState,
    onOpenSources: (ChatMessage) -> Unit,
    onOpenNote: ((String) -> Unit)?,
    onOpenNoteId: ((String) -> Unit)?,
    noteCitationAccessible: (String) -> Boolean,
    contextNoteIdFor: (ChatMessage) -> String?,
    onMessageAction: (ChatMessage, ChatAction) -> Unit,
    onSelectQuote: (String) -> Unit,
    onReasoningToggle: (Long) -> Unit,
    editorActions: EditorReplyActions?,
    busy: Boolean,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = PaperTokens.ScreenPadding, end = PaperTokens.ScreenPadding, top = 18.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        itemsIndexed(messages, key = { _, msg -> msg.id }) { index, msg ->
            val assistantTrace = remember(msg.id, msg.contextSnapshot) { WorkspaceActionTrace.decode(msg.contextSnapshot) }
            val turnSnapshot = if (msg.role == Role.ASSISTANT) msg.contextSnapshot?.takeIf { assistantTrace.isEmpty() }
                ?: messages.getOrNull(index - 1)?.takeIf { it.role == Role.USER }?.contextSnapshot else null
            MessageItem(
                msg = msg,
                toolStatus = toolStatus?.label?.takeIf { toolStatus.messageId == msg.id },
                turnSnapshot = turnSnapshot,
                hasReply = messages.getOrNull(index + 1)?.role == Role.ASSISTANT,
                onOpenSources = onOpenSources,
                onOpenNote = onOpenNote,
                onOpenNoteId = onOpenNoteId,
                noteCitationAccessible = noteCitationAccessible,
                contextNoteId = contextNoteIdFor(msg),
                onMessageAction = onMessageAction,
                onSelectQuote = onSelectQuote,
                onReasoningToggle = onReasoningToggle,
                editorActions = editorActions,
                busy = busy,
            )
        }
    }
}

@Composable
private fun MessageItem(
    msg: ChatMessage,
    toolStatus: String? = null,
    turnSnapshot: String?,
    hasReply: Boolean,
    onOpenSources: (ChatMessage) -> Unit,
    onOpenNote: ((String) -> Unit)?,
    onOpenNoteId: ((String) -> Unit)?,
    noteCitationAccessible: (String) -> Boolean,
    contextNoteId: String?,
    onMessageAction: (ChatMessage, ChatAction) -> Unit,
    onSelectQuote: (String) -> Unit,
    onReasoningToggle: (Long) -> Unit,
    editorActions: EditorReplyActions?,
    busy: Boolean,
) {
    val c = Dsh.colors
    if (msg.role == Role.USER) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Column(Modifier.fillMaxWidth(0.82f), horizontalAlignment = Alignment.End) {
                msg.quoteText?.let { quote ->
                    QuoteCard(quote, Modifier.widthIn(max = 320.dp).padding(bottom = 6.dp))
                }
                if (msg.text.isNotBlank()) Surface(color = c.userBubble, shape = PaperTokens.ShapeLg) {
                    SelectionContainer {
                        MarkdownText(
                            text = msg.text,
                            color = MaterialTheme.colorScheme.onSurface,
                            onWikiLink = onOpenNote,
                            compact = true,
                            paragraphBottomPadding = false,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }
                msg.attachment?.let { name ->
                    Spacer(Modifier.height(6.dp))
                    DshPill(
                        text = name,
                        leading = { Icon(Icons.Outlined.Description, null, Modifier.size(12.dp), tint = c.muted) },
                    )
                }
                msg.noteRef?.takeIf { editorActions == null }?.let { name ->
                    Spacer(Modifier.height(6.dp))
                    DshPill(
                        text = "引用笔记 · $name",
                        leading = { Icon(Icons.Outlined.Description, null, Modifier.size(12.dp), tint = c.muted) },
                    )
                }
                if (!hasReply && msg.contextSnapshot != null) {
                    ReplyContext(msg.contextSnapshot, onOpenNoteId)
                }
                Spacer(Modifier.height(5.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(msg.time, color = c.subtle, style = MaterialTheme.typography.labelSmall)
                    if (editorActions == null && msg.text.isNotBlank()) {
                        ActionIcon(Icons.Outlined.FormatQuote, "选取引用") { onSelectQuote(msg.text) }
                    }
                }
            }
        }
        return
    }

    Column(Modifier.fillMaxWidth()) {
        if (editorActions == null) Text("✦", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(bottom = 6.dp))
        if (!msg.reasoning.isNullOrBlank()) {
            ReplyDisclosure("思考过程", Icons.Outlined.AutoAwesome, msg.reasoningExpanded,
                onToggle = { onReasoningToggle(msg.id) })
            if (msg.reasoningExpanded) {
                SelectionContainer {
                    Text(msg.reasoning, color = c.muted, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 8.dp, top = 6.dp, bottom = 6.dp))
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        if (editorActions == null) {
            WorkspaceProcessBar(msg.contextSnapshot, toolStatus, onOpenNoteId)
            ReplyContext(turnSnapshot, onOpenNoteId)
        }
        if (msg.sources.isNotEmpty()) {
            DshPill(
                text = "已联网搜索 · ${msg.sources.size} 个真实来源",
                leading = { Icon(Icons.Outlined.Search, null, Modifier.size(12.dp), tint = c.accent) },
                trailing = { Icon(Icons.Outlined.ExpandMore, null, Modifier.size(13.dp), tint = c.subtle) },
                onClick = { onOpenSources(msg) },
            )
            Spacer(Modifier.height(10.dp))
        }

        if (msg.searchStatus.isNotBlank() && !msg.searching) {
            Text(msg.searchStatus, color = c.muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(bottom = 5.dp))
        }
        if (msg.error != null) {
            if (msg.text.isNotEmpty()) {
                SelectionContainer {
                    AssistantMarkdown(msg.text, onOpenNote, onOpenNoteId, noteCitationAccessible)
                }
                Spacer(Modifier.height(6.dp))
            }
            ErrorCard(msg.error)
        } else if (msg.searching) {
            Text(msg.searchStatus.ifBlank { "正在联网搜索…" }, color = c.muted, style = MaterialTheme.typography.labelMedium)
        } else if (msg.status == MsgStatus.THINKING && msg.text.isEmpty() && toolStatus == null) {
            TypingRow()
        } else {
            Row(Modifier.fillMaxWidth()) {
                SelectionContainer(Modifier.weight(1f)) {
                    if (editorActions != null) {
                        MarkdownText(text = msg.text, onWikiLink = onOpenNote, compact = true)
                    } else {
                        AssistantMarkdown(msg.text, onOpenNote, onOpenNoteId, noteCitationAccessible)
                    }
                }
                if (msg.status == MsgStatus.STREAMING) {
                    Text("▍", color = c.accent, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 2.dp, top = 2.dp))
                }
            }
            if (msg.status == MsgStatus.STOPPED) {
                Spacer(Modifier.height(6.dp))
                Text("已停止", color = c.subtle, style = MaterialTheme.typography.labelSmall)
            }
        }

        if (msg.sources.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            DshHairline()
            Spacer(Modifier.height(9.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("来源 ${msg.sources.size}", color = c.subtle, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                Text(
                    "查看全部",
                    color = c.accent,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.clickable { onOpenSources(msg) },
                )
            }
            Spacer(Modifier.height(3.dp))
            msg.sources.take(2).forEach { source ->
                SourceRow(source) { onOpenSources(msg) }
            }
        }

        if (msg.memory.isNotEmpty()) {
            Spacer(Modifier.height(9.dp))
            DshPill(
                text = "使用了 ${msg.memory.size} 条记忆",
                leading = { Icon(Icons.Outlined.AutoAwesome, null, Modifier.size(12.dp), tint = c.subtle) },
            )
        }

        val finished = msg.status == MsgStatus.DONE || msg.status == MsgStatus.STOPPED
        if (editorActions != null) {
            if (finished && msg.error == null && msg.text.isNotBlank()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { editorActions.onApply(NoteCollaborationEdit.Replace, msg.text) },
                        contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text(if (editorActions.hasSelection) "替换选中片段" else "替换全文",
                            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    }
                    TextButton(onClick = { editorActions.onApply(NoteCollaborationEdit.Insert, msg.text) },
                        contentPadding = PaddingValues(horizontal = 6.dp)) {
                        Text(if (editorActions.hasSelection) "插入到选区后" else "追加到末尾", color = c.muted)
                    }
                    ActionIcon(Icons.Outlined.ContentCopy, "复制") { onMessageAction(msg, ChatAction.Copy) }
                }
            }
        } else if (finished) {
            if (msg.text.isNotBlank()) {
                Spacer(Modifier.height(8.dp))
                InspirationReplyBar(
                    partial = msg.status == MsgStatus.STOPPED,
                    contextNoteId = contextNoteId,
                    busy = busy,
                    onCopy = { onMessageAction(msg, ChatAction.Copy) },
                    onSave = { onMessageAction(msg, ChatAction.SaveNote) },
                    onAppendContext = contextNoteId?.let { { onMessageAction(msg, ChatAction.AppendContextNote) } },
                    onAppendExisting = { onMessageAction(msg, ChatAction.AppendNote) },
                    onRegenerate = if (msg.status == MsgStatus.DONE) ({ onMessageAction(msg, ChatAction.Regenerate) }) else null,
                    more = {
                        var menuOpen by remember { mutableStateOf(false) }
                        ActionIcon(Icons.Outlined.MoreHoriz, "更多回复操作") { menuOpen = true }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(text = { Text("选取引用") },
                                leadingIcon = { Icon(Icons.Outlined.FormatQuote, null) },
                                onClick = { menuOpen = false; onSelectQuote(msg.text) })
                            listOf(
                                Triple(ChatAction.Remember, Icons.Outlined.AutoAwesome, "记住这条"),
                                Triple(ChatAction.Like, Icons.Outlined.ThumbUp, if (msg.liked == true) "取消有帮助" else "有帮助"),
                                Triple(ChatAction.Dislike, Icons.Outlined.ThumbDown, if (msg.liked == false) "取消没帮助" else "没帮助"),
                            ).forEach { (action, icon, label) ->
                                DropdownMenuItem(
                                    text = { Text(label) },
                                    leadingIcon = { Icon(icon, null, Modifier.size(18.dp)) },
                                    onClick = { menuOpen = false; onMessageAction(msg, action) },
                                )
                            }
                        }
                    },
                )
                if (msg.versionCount > 1) {
                    Text("${msg.version}/${msg.versionCount}", color = c.subtle, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
private fun ReplyDisclosure(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onToggle, shape = CircleShape, color = colors.surfaceContainer) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            Icon(icon, null, Modifier.size(13.dp), tint = colors.primary)
            Text(label, style = MaterialTheme.typography.labelSmall)
            Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                if (expanded) "收起" else "展开", Modifier.size(14.dp), tint = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun AssistantMarkdown(
    text: String,
    onWikiLink: ((String) -> Unit)?,
    onOpenNoteId: ((String) -> Unit)?,
    noteCitationAccessible: (String) -> Boolean,
) {
    MarkdownText(
        text = text,
        onWikiLink = onWikiLink,
        onNoteCitation = onOpenNoteId,
        noteCitationAccessible = noteCitationAccessible,
        compact = true,
    )
}

@Composable
private fun WorkspaceProcessBar(raw: String?, liveStatus: String?, openNote: ((String) -> Unit)?) {
    val actions = remember(raw) { WorkspaceActionTrace.decode(raw) }
  if (liveStatus != null) {
        Text(
            liveStatus,
            color = MaterialTheme.colorScheme.paperSecondaryText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(bottom = 6.dp),
        )
        return
    }
    if (actions.isEmpty()) return
    val noteCount = remember(actions) { actions.flatMap { it.notes }.distinctBy { it.id }.size }
    var expanded by remember(raw) { mutableStateOf(false) }
    val summary = remember(actions, noteCount) {
        when {
            actions.size == 1 -> actions.single().label
            noteCount > 0 -> "已查阅 $noteCount 篇笔记"
            else -> "已完成 ${actions.size} 步工具操作"
        }
    }
    Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReplyDisclosure(
            if (expanded) summary else "$summary · 点击展开",
            Icons.Outlined.Description,
            expanded,
            onToggle = { expanded = !expanded },
        )
        if (expanded) {
            for (action in actions) {
                WorkspaceProcessStep(action, openNote)
            }
        }
    }
}

@Composable
private fun WorkspaceProcessStep(action: WorkspaceAction, openNote: ((String) -> Unit)?) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(start = 4.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(action.label, style = MaterialTheme.typography.labelSmall, color = colors.paperSecondaryText)
        for (note in action.notes) {
            if (openNote == null) {
                Text(note.title, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2)
            } else {
                TextButton(onClick = { openNote(note.id) }, contentPadding = PaddingValues(horizontal = 0.dp, vertical = 2.dp)) {
                    Text(note.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun InspirationReplyBar(
    partial: Boolean,
    contextNoteId: String?,
    busy: Boolean,
    onCopy: () -> Unit,
    onSave: () -> Unit,
    onAppendContext: (() -> Unit)?,
    onAppendExisting: () -> Unit,
    onRegenerate: (() -> Unit)?,
    more: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = PaperTokens.ShapeSm,
        color = colors.surfaceContainer.copy(alpha = 0.55f),
        border = BorderStroke(0.5.dp, Dsh.colors.hairline),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onSave, enabled = !busy, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("存为新笔记", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            onAppendContext?.let {
                TextButton(onClick = it, enabled = !busy, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("追加到当前笔记", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
                }
            }
            TextButton(onClick = onCopy, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("复制", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            TextButton(onClick = onAppendExisting, enabled = !busy, contentPadding = PaddingValues(horizontal = 8.dp)) {
                Text("加入已有", color = colors.onSurfaceVariant.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
            }
            onRegenerate?.let {
                TextButton(onClick = it, enabled = !busy, contentPadding = PaddingValues(horizontal = 8.dp)) {
                    Text("重新生成", color = colors.onSurfaceVariant.copy(alpha = 0.85f), style = MaterialTheme.typography.labelSmall)
                }
            }
            if (partial) {
                Text("部分回答", color = colors.onSurfaceVariant.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 6.dp))
            }
            more()
        }
    }
}

@Composable
private fun ReplyContext(raw: String?, onOpenNoteId: ((String) -> Unit)?) {
    val snapshot = remember(raw) {
        raw?.let { runCatching { ContextSnapshotService.decodeJson(it) }.getOrNull() }
    } ?: return
    val excerpt = snapshot.excerptSource
    if (snapshot.notes.isEmpty() && excerpt == null) return
    var expanded by remember(raw) { mutableStateOf(false) }
    val count = snapshot.notes.size
    Column(Modifier.padding(bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        ReplyDisclosure(if (count == 0) "已引用笔记片段" else "已引用 $count 篇笔记",
            Icons.Outlined.Description, expanded, onToggle = { expanded = !expanded })
        if (expanded) {
            for (note in snapshot.notes) {
                val suffix = if (note.truncated) " · 已截断" else ""
                val label = "${note.title} · ${note.folderPath ?: "原笔记"}$suffix"
                if (onOpenNoteId != null) TextButton(onClick = { onOpenNoteId(note.id) }) { Text(label, maxLines = 2) }
                else Text(label, style = MaterialTheme.typography.bodySmall)
            }
            if (excerpt != null) {
                val label = "片段来源 · ${excerpt.title}"
                if (onOpenNoteId != null) TextButton(onClick = { onOpenNoteId(excerpt.noteId) }) { Text(label) }
                else Text(label, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun ErrorCard(message: String) {
    val colors = MaterialTheme.colorScheme
    Surface(
        color = colors.errorContainer,
        contentColor = colors.onErrorContainer,
        shape = PaperTokens.ShapeSm,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(11.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.ErrorOutline, null, Modifier.size(16.dp), tint = colors.error)
            Spacer(Modifier.width(8.dp))
            Column {
                Text("请求失败", style = MaterialTheme.typography.labelLarge)
                Text(message, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

@Composable
private fun TypingRow() {
    val c = Dsh.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(3) {
                Box(Modifier.size(4.dp).clip(CircleShape).background(c.subtle))
            }
        }
        Text("正在思考…", color = c.subtle, style = MaterialTheme.typography.labelMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QuoteSelectionSheet(
    source: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val c = Dsh.colors
    var value by remember(source) { mutableStateOf(TextFieldValue(source)) }
    val selected = remember(value.selection, source) {
        source.substring(value.selection.min, value.selection.max)
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = DshSheetShape,
        containerColor = c.surfaceContainer,
    ) {
        Column(
            Modifier.align(Alignment.CenterHorizontally)
                .widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = PaperTokens.ScreenPadding)
                .padding(bottom = PaperTokens.ScreenPadding),
        ) {
            Text("选取引用", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "长按消息原文并拖动选区手柄，选好后加入输入框。",
                color = c.muted, style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 6.dp, bottom = 14.dp),
            )
            Surface(
                color = c.background,
                shape = PaperTokens.ShapeMd,
                modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = { value = it },
                    readOnly = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                        lineHeight = MaterialTheme.typography.bodyLarge.lineHeight * 1.35f,
                    ),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 320.dp)
                        .padding(14.dp),
                )
            }
            if (selected.length > MAX_QUOTE_LENGTH) {
                Text("最多引用 $MAX_QUOTE_LENGTH 个字符，请缩小选区。", color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = { value = value.copy(selection = TextRange(0, source.length)) },
                    enabled = source.length <= MAX_QUOTE_LENGTH,
                ) { Text("全选") }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = { onConfirm(selected) },
                    enabled = selected.isNotBlank() && selected.length <= MAX_QUOTE_LENGTH,
                ) { Text("加入引用") }
            }
        }
    }
}

@Composable
private fun QuoteCard(text: String, modifier: Modifier = Modifier, onRemove: (() -> Unit)? = null) {
    val c = Dsh.colors
    var expanded by remember(text) { mutableStateOf(false) }
    Surface(
        color = c.accentSoft,
        shape = PaperTokens.ShapeSm,
        modifier = modifier,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f, fill = onRemove != null)
                    .clickable(onClickLabel = if (expanded) "收起引用" else "展开引用") { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.FormatQuote, null, Modifier.size(14.dp), tint = c.accent)
                    Spacer(Modifier.width(5.dp))
                    Text("引用片段", color = c.accent, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.width(4.dp))
                    Icon(if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
                        null, Modifier.size(13.dp), tint = c.accent)
                }
                Text(
                    text = text,
                    color = MaterialTheme.colorScheme.onSurface,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = if (expanded) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (expanded) Modifier.heightIn(max = 144.dp).verticalScroll(rememberScrollState()) else Modifier,
                )
            }
            if (onRemove != null) {
                IconButton(onClick = onRemove, modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Outlined.Close, "移除引用", Modifier.size(17.dp), tint = c.muted)
                }
            }
        }
    }
}

@Composable
private fun Composer(
    input: String,
    onInputChange: (String) -> Unit,
    isStreaming: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    onAddContext: (() -> Unit)?,
    attachment: String?,
    onClearAttachment: () -> Unit,
    noteTitles: List<String>,
    onRemoveNote: (Int) -> Unit,
    quotedText: String?,
    onClearQuote: () -> Unit,
    busy: Boolean,
    embedded: Boolean,
    modelLabel: String,
    onOpenModelPicker: (() -> Unit)?,
    noteScope: @Composable (() -> Unit)? = null,
) {
    val c = Dsh.colors
    val scheme = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    var inputFocused by remember { mutableStateOf(false) }
    val dockBorder = if (inputFocused) BorderStroke(PaperTokens.FocusBorder, scheme.primary) else cardBorder(scheme, false)
    val canSend = !busy && (input.isNotBlank() || attachment != null || noteTitles.isNotEmpty() || !quotedText.isNullOrBlank())
    val inputField: @Composable (Modifier) -> Unit = { modifier ->
        BasicTextField(
            value = input,
            onValueChange = onInputChange,
            readOnly = busy,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = {
                if (canSend && !isStreaming) {
                    keyboard?.hide()
                    onSend()
                }
            }),
            maxLines = if (embedded) 3 else 5,
            modifier = modifier
                .heightIn(min = 48.dp, max = if (embedded) 88.dp else 142.dp)
                .onFocusChanged { inputFocused = it.isFocused },
            decorationBox = { inner ->
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp)) {
                    if (input.isEmpty()) Text(
                        if (quotedText.isNullOrBlank()) "发消息" else "围绕引用继续提问…",
                        color = MaterialTheme.colorScheme.paperSecondaryText,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    inner()
                }
            },
        )
    }
    val sendButton: @Composable () -> Unit = {
        FilledIconButton(
            onClick = {
                if (isStreaming) onStop() else if (canSend) {
                    keyboard?.hide()
                    onSend()
                }
            },
            enabled = isStreaming || canSend,
            shape = CircleShape,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                disabledContainerColor = c.chipBg,
                disabledContentColor = c.subtle,
            ),
        ) {
            Icon(
                if (isStreaming) Icons.Outlined.Stop else Icons.Outlined.ArrowUpward,
                if (isStreaming) "停止" else "发送",
                Modifier.size(18.dp),
            )
        }
    }
    Column(
        Modifier.widthIn(max = 720.dp).fillMaxWidth().navigationBarsPadding()
            .padding(horizontal = PaperTokens.ScreenPadding, vertical = PaperTokens.CompactPadding),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (noteScope != null) Box(Modifier.fillMaxWidth().padding(bottom = 8.dp), contentAlignment = Alignment.CenterStart) { noteScope() }
        Surface(Modifier.fillMaxWidth(), color = scheme.surfaceContainerLow, shape = PaperTokens.ShapeLg, border = dockBorder) {
        Column {
            if (attachment != null || noteTitles.isNotEmpty() || !quotedText.isNullOrBlank()) {
                LazyRow(
                    Modifier.fillMaxWidth().padding(top = 5.dp).height(32.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (attachment != null) item(key = "attachment") {
                        ComposerContextPill(attachment, Icons.Outlined.Description, "移除附件", !busy, onClearAttachment)
                    }
                    itemsIndexed(noteTitles, key = { index, _ -> "note:$index" }) { index, title ->
                        ComposerContextPill(title, Icons.Outlined.Description, "移除引用笔记", !busy) { onRemoveNote(index) }
                    }
                    if (!quotedText.isNullOrBlank()) item(key = "quote") {
                        ComposerContextPill(quotedText, Icons.Outlined.FormatQuote, "移除引用片段", !busy, onClearQuote)
                    }
                }
            }
            if (embedded) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.Bottom) {
                    inputField(Modifier.weight(1f))
                    sendButton()
                }
            } else {
                inputField(Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 6.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (onAddContext != null) {
                        IconButton(onClick = { keyboard?.hide(); onAddContext() }, enabled = !busy) {
                            Icon(Icons.Outlined.Add, "资料 / 附件", Modifier.size(21.dp), tint = c.muted)
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (onOpenModelPicker != null) {
                        Surface(
                            onClick = { keyboard?.hide(); onOpenModelPicker() },
                            enabled = !busy && !isStreaming,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surface,
                            modifier = Modifier.widthIn(max = 224.dp),
                        ) {
                            Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(modelLabel.ifBlank { "选择模型" }, style = MaterialTheme.typography.labelMedium,
                                    modifier = Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Icon(Icons.Outlined.ExpandMore, "选择模型", Modifier.size(15.dp))
                            }
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    sendButton()
                }
            }
        } }
    }
}
@Composable
private fun ComposerContextPill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    removeLabel: String,
    enabled: Boolean,
    onRemove: () -> Unit,
) {
    val c = Dsh.colors
    Row(
        Modifier.height(30.dp).widthIn(max = 190.dp).clip(CircleShape)
            .background(MaterialTheme.colorScheme.surface)
            .clickable(enabled = enabled, onClickLabel = removeLabel, role = SemanticRole.Button, onClick = onRemove)
            .padding(horizontal = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(icon, null, Modifier.size(13.dp), tint = c.muted)
        Text(label.replace('\n', ' '), Modifier.weight(1f, fill = false), maxLines = 1,
            overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
        Icon(Icons.Outlined.Close, null, Modifier.size(13.dp), tint = c.muted)
    }
}

@Composable
private fun ApiBanner(onClick: () -> Unit, message: String) {
    val c = Dsh.colors
    Row(Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(horizontal = PaperTokens.ScreenPadding),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(Icons.Outlined.Lock, null, Modifier.size(14.dp), tint = c.subtle)
        Text(message, color = c.muted, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
        TextButton(onClick = onClick) { Text("打开设置") }
    }
}

