package com.dspro.android.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dspro.android.ui.components.SujianBrandMark
import com.dspro.android.data.Source

@Composable
fun DshHairline(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(Dsh.colors.hairline)
    )
}

@Composable
internal fun DshTab(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val c = Dsh.colors
    Box(
        modifier.widthIn(min = 48.dp).heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) c.accent else c.muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (selected) Box(
            Modifier.align(Alignment.BottomCenter).width(18.dp).height(2.dp)
                .clip(RoundedCornerShape(1.dp)).background(c.accent),
        )
    }
}

@Composable
fun DshWordmark(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        SujianBrandMark(Modifier.size(24.dp))
        Text(
            androidx.compose.ui.res.stringResource(com.dspro.android.R.string.app_name),
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = 20.sp, lineHeight = 26.sp, letterSpacing = 1.5.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            maxLines = 1,
        )
    }
}

@Composable
fun DshIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 32.dp,
    iconSize: Dp = 19.dp,
    tint: Color = Dsh.colors.muted,
    paperPress: Boolean = false,
) {
    if (paperPress) {
        val pressSource = androidx.compose.runtime.remember {
            androidx.compose.foundation.interaction.MutableInteractionSource()
        }
        IconButton(
            onClick = onClick,
            interactionSource = pressSource,
            modifier = modifier.size(size).paperPressable(interactionSource = pressSource),
        ) {
            Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(iconSize), tint = tint)
        }
    } else {
        IconButton(onClick = onClick, modifier = modifier.size(size)) {
            Icon(icon, contentDescription = contentDescription, modifier = Modifier.size(iconSize), tint = tint)
        }
    }
}

@Composable
fun DshPill(
    text: String,
    modifier: Modifier = Modifier,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    background: Color = Dsh.colors.chipBg,
    contentColor: Color = Dsh.colors.muted,
) {
    val shape = RoundedCornerShape(8.dp)
    Surface(
        modifier = modifier
            .clip(shape)
            .then(if (onClick != null) Modifier.clickable { onClick() } else Modifier),
        color = background,
        shape = shape,
    ) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            leading?.invoke()
            Text(text, color = contentColor, fontSize = 10.5.sp, lineHeight = 14.sp)
            trailing?.invoke()
        }
    }
}

@Composable
fun Avatar(name: String, size: Dp = 30.dp) {
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(Dsh.colors.primaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Text(name.take(1), color = Dsh.colors.onSurface, fontSize = (size.value * 0.38f).sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun SourceRow(source: Source, onClick: () -> Unit) {
    val c = Dsh.colors
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable { onClick() }
            .padding(vertical = 6.dp, horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            Modifier
                .size(22.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(c.chipBg)
                .border(1.dp, c.hairline, RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(source.site.take(2), color = c.subtle, fontSize = 7.5.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.weight(1f)) {
            Text(
                source.title,
                color = c.muted,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
            )
            Text("${source.site} · ${source.date}", color = c.subtle, fontSize = 9.5.sp, lineHeight = 13.sp)
        }
        Icon(Icons.Outlined.OpenInNew, null, Modifier.size(13.dp), tint = c.subtle)
    }
}

@Composable
fun ActionIcon(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val c = Dsh.colors
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            icon,
            contentDescription,
            Modifier.size(17.dp),
            tint = when {
                !enabled -> c.subtle.copy(alpha = 0.4f)
                active -> c.accent
                else -> c.subtle
            },
        )
    }
}

@Composable
fun EmptyState(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
) {
    val c = Dsh.colors
    Column(
        modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(c.chipBg)
                .border(1.dp, c.hairline, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, Modifier.size(22.dp), tint = c.subtle)
        }
        Spacer(Modifier.height(12.dp))
        Text(title, color = c.muted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, color = c.subtle, fontSize = 11.sp, lineHeight = 17.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

/* ----------------------------- markdown ----------------------------- */

@Composable
fun MarkdownText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
    baseSize: TextUnit = MaterialTheme.typography.bodyLarge.fontSize,
    onWikiLink: ((String) -> Unit)? = null,
    onNoteCitation: ((String) -> Unit)? = null,
    noteCitationAccessible: (String) -> Boolean = { true },
    preserveLineBreaks: Boolean = false,
    compact: Boolean = false,
    lazy: Boolean = false,
    paragraphBottomPadding: Boolean = true,
) {
    val c = Dsh.colors
    val typography = MaterialTheme.typography
    val bodyLineHeight = if (baseSize == typography.bodyLarge.fontSize) typography.bodyLarge.lineHeight
        else (baseSize.value * if (compact) 1.45f else 1.7f).sp
    val blocks = remember(text, preserveLineBreaks) { MarkdownParser.blocks(text, preserveLineBreaks) }
    val renderBlock: @Composable (Int, MdBlock) -> Unit = { index, block ->
        when (block) {
            is MdBlock.Heading -> {
                val size = when (block.level) {
                    1 -> if (compact) 23.sp else 26.sp
                    2 -> if (compact) 20.sp else 22.sp
                    else -> 18.sp
                }
                Text(
                    rememberInlineMarkdown(block.text, c.accent, c.codeBg, onWikiLink, onNoteCitation, noteCitationAccessible),
                    color = color,
                    fontSize = size,
                    lineHeight = if (block.level == 1 && !compact) 34.sp else (size.value * 1.3f).sp,
                    style = typography.titleLarge,
                    modifier = Modifier.padding(top = if (index == 0) 0.dp else if (compact) 9.dp else 18.dp, bottom = if (compact) 4.dp else 8.dp),
                )
            }
            is MdBlock.Paragraph -> {
                InlineMarkdown(
                    text = block.text,
                    accent = c.accent,
                    codeBg = c.codeBg,
                    color = color,
                    fontSize = baseSize,
                    lineHeight = bodyLineHeight,
                    onWikiLink = onWikiLink,
                    onNoteCitation = onNoteCitation,
                    noteCitationAccessible = noteCitationAccessible,
                    modifier = Modifier.padding(bottom = if (!paragraphBottomPadding && index == blocks.lastIndex) 0.dp else if (compact) 5.dp else 11.dp),
                )
            }
            is MdBlock.Bullet -> {
                val listLineHeight = bodyLineHeight
                Row(Modifier.padding(bottom = 5.dp)) {
                    Text(
                        block.marker,
                        color = color,
                        fontSize = baseSize,
                        lineHeight = listLineHeight,
                        style = typography.bodyLarge,
                        modifier = Modifier.alignByBaseline().padding(end = 8.dp),
                    )
                    InlineMarkdown(
                        text = block.text,
                        accent = c.accent,
                        codeBg = c.codeBg,
                        color = color,
                        fontSize = baseSize,
                        lineHeight = listLineHeight,
                        onWikiLink = onWikiLink,
                        onNoteCitation = onNoteCitation,
                        noteCitationAccessible = noteCitationAccessible,
                        modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
                    )
                }
            }
            is MdBlock.Quote -> {
                Row(Modifier.padding(vertical = if (compact) 2.dp else 4.dp).fillMaxWidth().height(IntrinsicSize.Min)) {
                    Box(
                        Modifier
                            .width(2.dp)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.primary)
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        rememberInlineMarkdown(block.text, c.accent, c.codeBg, onWikiLink, onNoteCitation, noteCitationAccessible),
                        color = c.muted,
                        fontSize = baseSize,
                        lineHeight = bodyLineHeight,
                        style = typography.bodyLarge,
                    )
                }
            }
            is MdBlock.Code -> MarkdownCodeBlock(block)
            is MdBlock.Rule -> HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp), color = c.hairlineStrong)
            is MdBlock.Table -> {
                Column(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                    (listOf(block.header) + block.rows).forEachIndexed { rowIndex, cells ->
                        Row {
                            cells.forEachIndexed { column, cell ->
                                Text(rememberInlineMarkdown(cell, c.accent, c.codeBg, onWikiLink, onNoteCitation, noteCitationAccessible), color = color,
                                    fontWeight = if (rowIndex == 0) FontWeight.SemiBold else FontWeight.Normal,
                                    textAlign = when (block.alignments[column]) { "center" -> androidx.compose.ui.text.style.TextAlign.Center; "right" -> androidx.compose.ui.text.style.TextAlign.Right; else -> androidx.compose.ui.text.style.TextAlign.Left },
                                    modifier = Modifier.width(160.dp).border(1.dp, c.hairline).padding(8.dp))
                            }
                        }
                    }
                }
            }
            is MdBlock.Gap -> Spacer(Modifier.height((block.count * 7).coerceAtMost(42).dp))
        }
    }
    if (lazy) {
        LazyColumn(modifier) { itemsIndexed(blocks) { index, block -> renderBlock(index, block) } }
    } else {
        Column(modifier) { blocks.forEachIndexed { index, block -> renderBlock(index, block) } }
    }
}

@Composable
private fun MarkdownCodeBlock(block: MdBlock.Code) {
    EditorMarkdownCodeCard(block.language.orEmpty(), block.text)
}

@Composable
internal fun EditorMarkdownCodeCard(language: String, code: String, modifier: Modifier = Modifier, onBodyClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val labeled = language.isNotBlank()
    val body = Modifier.horizontalScroll(rememberScrollState()).padding(12.dp)
    val surface = modifier.fillMaxWidth().padding(vertical = 4.dp).then(
        if (onBodyClick != null) Modifier.pointerInput(onBodyClick) { detectTapGestures { onBodyClick() } } else Modifier,
    )
    Surface(shape = PaperTokens.ShapeSm, color = codeBlockSurface(colors), border = hairlineStroke(subtleBorderColor(colors)), modifier = surface) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = if (labeled) 12.dp else 0.dp, end = 4.dp, top = if (labeled) 4.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (labeled) Text(language, Modifier.weight(1f), style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis) else Spacer(Modifier.weight(1f))
                ActionIcon(Icons.Outlined.ContentCopy, "复制代码") { clipboard.setText(AnnotatedString(code)) }
            }
            Text(code, color = colors.onSurface, style = MaterialTheme.typography.bodyMedium, modifier = body)
        }
    }
}

@Composable
private fun InlineMarkdown(
    text: String,
    accent: Color,
    codeBg: Color,
    color: Color,
    fontSize: TextUnit,
    lineHeight: TextUnit,
    onWikiLink: ((String) -> Unit)?,
    onNoteCitation: ((String) -> Unit)? = null,
    noteCitationAccessible: (String) -> Boolean = { true },
    modifier: Modifier = Modifier,
) {
    Text(
        rememberInlineMarkdown(text, accent, codeBg, onWikiLink, onNoteCitation, noteCitationAccessible),
        color = color,
        fontSize = fontSize,
        lineHeight = lineHeight,
        style = MaterialTheme.typography.bodyLarge.copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Simple, hyphens = androidx.compose.ui.text.style.Hyphens.None),
        modifier = modifier,
    )
}

@Composable
private fun rememberInlineMarkdown(
    text: String,
    accent: Color,
    codeBg: Color,
    onWikiLink: ((String) -> Unit)?,
    onNoteCitation: ((String) -> Unit)? = null,
    noteCitationAccessible: (String) -> Boolean = { true },
): AnnotatedString {
    val wikiHandler = rememberUpdatedState(onWikiLink)
    val citationHandler = rememberUpdatedState(onNoteCitation)
    val accessible = rememberUpdatedState(noteCitationAccessible)
    val codeFg = inlineCodeFg(MaterialTheme.colorScheme)
    return remember(text, accent, codeBg, codeFg, onWikiLink != null, onNoteCitation != null) {
        inlineMarkdown(text, accent, codeBg, codeFg,
            onWikiLink = if (onWikiLink == null) null else { target -> wikiHandler.value?.invoke(target) },
            onNoteCitation = if (onNoteCitation == null) null else { noteId -> citationHandler.value?.invoke(noteId) },
            noteCitationAccessible = { noteId -> accessible.value(noteId) })
    }
}

private val inlineTokens = Regex(
    """\\([\\`*_\[\]])|(`+)([^`\n]+)\2(?!`)|\[\[note:([^|\]\n]+)\|([^\]\n]*)\]\]|\[\[([^\]\n]+)\]\]|\[([^\]\n]+)\]\(([^\s()]+)\)|""" +
        """(?<!\*)(\*{1,3})(?!\*)(?=\S)([^\n]+?)(?<=\S)\9(?!\*)|""" +
        """(?<![\p{L}\p{N}_])(_{1,3})(?!_)(?=\S)([^\n]+?)(?<=\S)\11(?![\p{L}\p{N}_])|\[(\d+)\]|(~~)(?=\S)([^\n]+?)(?<=\S)~~"""
)

internal fun inlineMarkdown(
    source: String,
    accent: Color,
    codeBg: Color,
    codeFg: Color = Color.Unspecified,
    onWikiLink: ((String) -> Unit)? = null,
    onNoteCitation: ((String) -> Unit)? = null,
    noteCitationAccessible: (String) -> Boolean = { true },
    showSyntax: Boolean = false,
    hideMarkers: Boolean = false,
): AnnotatedString = buildAnnotatedString {
    val linkStyle = SpanStyle(color = accent, textDecoration = TextDecoration.Underline)
    val codeStyle = SpanStyle(background = codeBg, color = codeFg, textDecoration = TextDecoration.None)
    val chipStyle = SpanStyle(background = codeBg, color = accent)
    val staleStyle = SpanStyle(background = codeBg.copy(alpha = 0.35f), color = accent.copy(alpha = 0.5f))

    fun appendMarker(text: String) {
        // Keep one UTF-16 code unit per source unit so TextField offsets remain reversible.
        if (hideMarkers) append("\u200B".repeat(text.length))
        else append(text)
    }

    fun render(text: String, depth: Int) {
        var offset = 0
        if (depth >= 4) {
            append(text)
            return
        }
        inlineTokens.findAll(text).forEach { token ->
            append(text.substring(offset, token.range.first))
            val escaped = token.groups[1]
            val code = token.groups[3]
            val noteId = token.groups[4]
            val noteTitle = token.groups[5]
            val wiki = token.groups[6]
            val link = token.groups[7]
            val marker = token.groups[9] ?: token.groups[11]
            val citation = token.groups[13]
            val strikeOpen = token.groups[14]
            when {
                noteId != null -> {
                    val id = noteId.value.trim()
                    val title = noteTitle?.value?.trim().orEmpty()
                    val accessible = noteCitationAccessible(id)
                    val label = if (accessible) title.ifBlank { "笔记" } else "已失效笔记"
                    val start = length
                    withStyle(if (accessible) chipStyle else staleStyle) { append(label) }
                    if (!showSyntax && accessible && onNoteCitation != null) {
                        addLink(LinkAnnotation.Clickable(id) { onNoteCitation(id) }, start, length)
                    }
                }
                escaped != null -> {
                    if (showSyntax && hideMarkers) { appendMarker("\\"); append(escaped.value) }
                    else append(if (showSyntax) token.value else escaped.value)
                }
                code != null -> {
                    if (showSyntax && hideMarkers) {
                        appendMarker(token.value.takeWhile { it == '`' })
                        withStyle(codeStyle) { append(code.value) }
                        appendMarker(token.value.takeLastWhile { it == '`' })
                    } else withStyle(codeStyle) {
                        if (!showSyntax) append('\u2009')
                        append(if (showSyntax) token.value else code.value)
                        if (!showSyntax) append('\u2009')
                    }
                }
                wiki != null -> {
                    val target = wiki.value.trim()
                    val start = length
                    withStyle(linkStyle) {
                        if (showSyntax && hideMarkers) {
                            appendMarker("[[")
                            append(wiki.value)
                            appendMarker("]]" )
                        } else append(if (showSyntax) token.value else target)
                    }
                    if (!showSyntax && onWikiLink != null && target.isNotEmpty()) {
                        addLink(LinkAnnotation.Clickable(target) { onWikiLink(target) }, start, length)
                    }
                }
                link != null -> {
                    val url = token.groupValues[8]
                    val start = length
                    withStyle(linkStyle) {
                        if (showSyntax && hideMarkers) {
                            appendMarker("[")
                            render(link.value, depth + 1)
                            appendMarker("]($url)")
                        } else if (showSyntax) append(token.value) else render(link.value, depth + 1)
                    }
                    if (!showSyntax && (url.startsWith("https://", true) || url.startsWith("http://", true))) {
                        addLink(LinkAnnotation.Url(url), start, length)
                    }
                }
                marker != null -> {
                    val size = marker.value.length
                    val content = (token.groups[10] ?: token.groups[12])?.value ?: return@forEach
                    withStyle(SpanStyle(
                        fontWeight = if (size >= 2) FontWeight.Bold else null,
                        fontStyle = if (size % 2 != 0) FontStyle.Italic else null,
                        fontSynthesis = FontSynthesis.All,
                    )) {
                        if (showSyntax) appendMarker(marker.value)
                        render(content, depth + 1)
                        if (showSyntax) appendMarker(marker.value)
                    }
                }
                strikeOpen != null -> {
                    withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                        if (showSyntax) appendMarker("~~")
                        render(token.groupValues[15], depth + 1)
                        if (showSyntax) appendMarker("~~")
                    }
                }
                citation != null -> withStyle(SpanStyle(color = accent)) {
                    append(if (showSyntax) token.value else citation.value)
                }
            }
            offset = token.range.last + 1
        }
        append(text.substring(offset))
    }
    render(source, 0)
}

internal val ColorScheme.paperSecondaryText: Color
    get() = androidx.compose.ui.graphics.lerp(onSurfaceVariant, onSurface, 0.28f)

internal val ColorScheme.paperAccentText: Color
    get() = androidx.compose.ui.graphics.lerp(primary, onSurface, 0.22f)
