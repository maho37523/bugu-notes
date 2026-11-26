package com.dspro.android.ui.notes

import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.dspro.android.data.notes.AttachmentEntity
import com.dspro.android.data.notes.AttachmentAlignment
import com.dspro.android.data.notes.AttachmentImage
import com.dspro.android.data.notes.AttachmentImageFailureCode
import com.dspro.android.data.notes.AttachmentImageLayout
import com.dspro.android.data.notes.NoteAttachmentBlockParser
import com.dspro.android.data.notes.NoteAttachmentFiles
import com.dspro.android.data.notes.NoteAttachmentMarkdown
import com.dspro.android.data.notes.NoteAttachmentReference
import com.dspro.android.data.notes.NoteBodyBlock
import com.dspro.android.ui.LocalImageDecode
import com.dspro.android.ui.LongImageTilePlanner
import com.dspro.android.ui.MarkdownText
import com.dspro.android.ui.paperSecondaryText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
private fun LongImageBadge(modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Text(
        "长图",
        modifier = modifier
            .background(colors.surfaceContainerHigh.copy(alpha = 0.92f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        color = colors.paperSecondaryText,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
    )
}
@Composable
private fun rememberAttachmentImage(
    files: NoteAttachmentFiles,
    row: AttachmentEntity,
    maxSide: Int,
    onFailure: (AttachmentImageFailureCode?) -> Unit = {},
): Pair<android.graphics.Bitmap?, Boolean> {
    var bitmap by remember(files, row, maxSide) { mutableStateOf<android.graphics.Bitmap?>(null) }
    var longImage by remember(files, row, maxSide) { mutableStateOf(false) }
    LaunchedEffect(files, row, maxSide) {
        val (decoded, code) = withContext(Dispatchers.IO) { AttachmentImage.decodeBitmap(files, row, maxSide) }
        bitmap = decoded
        longImage = withContext(Dispatchers.IO) {
            runCatching { LongImageTilePlanner.probeFile(files.file(row).path).isLongImage }.getOrDefault(false)
        }
        onFailure(code)
    }
    return bitmap to longImage
}

@Composable
private fun AttachmentImageUnavailable(
    loading: Boolean,
    code: AttachmentImageFailureCode?,
    detail: String? = null,
) {
    val colors = MaterialTheme.colorScheme
    Column {
        Text(AttachmentImage.unavailableLabel(loading, code))
        AttachmentImage.debugDetail(code, detail)?.let { debug ->
            Text(
                debug,
                color = colors.paperSecondaryText.copy(alpha = 0.65f),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

@Composable
private fun InlineAttachmentImage(
    files: NoteAttachmentFiles,
    row: AttachmentEntity,
    reference: NoteAttachmentReference,
    containerWidth: Int,
    onOpen: () -> Unit,
) {
    val density = LocalDensity.current
    var failure by remember(row.id) { mutableStateOf<AttachmentImageFailureCode?>(null) }
    val (bitmap, longImage) = rememberAttachmentImage(files, row, 1400) { failure = it }
    val probe = remember(row.id) {
        runCatching { LongImageTilePlanner.probeFile(files.file(row).path) }.getOrNull()
    }
    val logical = probe?.takeIf { it.valid }?.logical
    val maxPreview = with(density) { 600.dp.toPx() }
    val widthPercent = reference.widthPercent
    val layoutBitmap = bitmap?.let { bmp ->
        AttachmentImageLayout.computeImageDrawGeometry(
            bitmapWidth = bmp.width,
            bitmapHeight = bmp.height,
            containerWidthPx = containerWidth.toFloat(),
            horizontalPaddingPx = 0f,
            widthFraction = widthPercent / 100f,
            maxPreviewHeightPx = maxPreview,
            isLongImage = longImage,
            cropLongOnBitmap = false,
        )
    }
    val layout = layoutBitmap ?: logical?.let {
        AttachmentImageLayout.computeImageDrawGeometry(
            bitmapWidth = it.width,
            bitmapHeight = it.height,
            containerWidthPx = containerWidth.toFloat(),
            horizontalPaddingPx = 0f,
            widthFraction = widthPercent / 100f,
            maxPreviewHeightPx = maxPreview,
            isLongImage = longImage,
            cropLongOnBitmap = true,
        )
    }
    when {
        bitmap == null -> AttachmentImageUnavailable(loading = failure == null, code = failure)
        layout == null -> AttachmentImageUnavailable(loading = false, code = AttachmentImageFailureCode.PROBE_INVALID)
        else -> {
            val boxWidth = with(density) { layout.dstWidth.toDp() }
            val boxHeight = with(density) { layout.dstHeight.toDp() }
            val bias = reference.resolvedHorizontalBias()
            val align = when {
                widthPercent >= 100 -> Alignment.Center
                bias >= 0.67f -> Alignment.CenterEnd
                bias <= 0.33f -> Alignment.CenterStart
                else -> Alignment.Center
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = align) {
                Box(
                    Modifier.width(boxWidth).height(boxHeight)
                        .clip(MaterialTheme.shapes.medium)
                        .clickable(onClick = onOpen),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Image(
                        bitmap!!.asImageBitmap(),
                        reference.alt,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (longImage) LongImageBadge(Modifier.align(Alignment.BottomEnd).padding(6.dp))
                }
            }
        }
    }
}

@Composable
private fun FileAttachmentCapsule(row: AttachmentEntity, files: NoteAttachmentFiles, onError: (String) -> Unit) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    if (row.mime.startsWith("audio/")) {
        NoteAttachmentAudioCard(files, row)
        return
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .clickable {
                runCatching {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.attachments", files.file(row))
                    context.startActivity(
                        Intent(Intent.ACTION_VIEW).setDataAndType(uri, row.mime)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
                    )
                }.onFailure { onError("无法打开此附件，可从编辑器导出。") }
            },
        color = colors.surfaceContainerLow,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(row.name, maxLines = 1, modifier = Modifier.weight(1f))
            Text("${row.mime.substringAfter('/')} · ${row.size / 1024} KB", color = colors.paperSecondaryText,
                style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun NoteImageViewerTopBar(
    index: Int,
    total: Int,
    hasMultiple: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            if (total > 1) "${index + 1} / $total" else "1 / 1",
            style = MaterialTheme.typography.labelLarge,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (hasMultiple) {
                TextButton(onClick = onPrevious, enabled = index > 0) { Text("上一张") }
                TextButton(onClick = onNext, enabled = index < total - 1) { Text("下一张") }
            }
            TextButton(onClick = onSave) { Text("保存") }
            TextButton(onClick = onClose) { Text("关闭") }
        }
    }
}

@Composable
private fun NoteImageTiledBody(path: String, probe: com.dspro.android.ui.LongImageProbe) {
    val density = LocalDensity.current
    val displayWidth = with(density) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    val tiles = remember(probe, displayWidth) { LongImageTilePlanner.fullscreenTiles(probe, displayWidth) }
    val cache = remember(path) { android.util.LruCache<Int, android.graphics.Bitmap>(12 * 1024 * 1024) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
        itemsIndexed(tiles, key = { index, _ -> index }) { _, plan ->
            @Suppress("ProduceStateDoesNotAssignValue")
            val bitmap by produceState<android.graphics.Bitmap?>(null, path, plan) {
                value = withContext(Dispatchers.IO) {
                    cache.get(plan.sourceTop) ?: LocalImageDecode.decodeTile(path, plan, probe.rawWidth)?.also {
                        cache.put(plan.sourceTop, it)
                    }
                }
            }
            val blockHeight = with(density) { plan.displayHeight.toDp() }
            if (bitmap == null) {
                Box(Modifier.fillMaxWidth().height(blockHeight), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                }
            } else {
                Image(
                    bitmap!!.asImageBitmap(),
                    "长图分块",
                    Modifier.fillMaxWidth().height(blockHeight),
                )
            }
        }
    }
}

@Composable
private fun NoteImageZoomableBody(
    files: NoteAttachmentFiles,
    row: AttachmentEntity,
    probe: com.dspro.android.ui.LongImageProbe?,
) {
    if (probe?.valid == false) {
        AttachmentImageUnavailable(loading = false, code = AttachmentImageFailureCode.PROBE_INVALID)
    } else {
        NativeZoomableGalleryBody(
            files = files,
            row = row,
            pageActive = true,
            onToggleChrome = {},
            scaleListener = {},
        )
    }
}

@Composable
internal fun NoteImageViewer(files: NoteAttachmentFiles, row: AttachmentEntity, onClose: () -> Unit) {
    NoteImageViewer(files, listOf(row), 0, onClose)
}

@Composable
internal fun NoteImageViewer(
    files: NoteAttachmentFiles,
    images: List<AttachmentEntity>,
    startIndex: Int,
    onClose: () -> Unit,
) {
    if (images.isEmpty()) return
    var index by remember(startIndex) { mutableIntStateOf(startIndex.coerceIn(0, images.lastIndex.coerceAtLeast(0))) }
    val row = images[index]
    val path = files.file(row).path
    var probe by remember(path) { mutableStateOf<com.dspro.android.ui.LongImageProbe?>(null) }
    LaunchedEffect(path) {
        probe = withContext(Dispatchers.IO) { LongImageTilePlanner.probeFile(path) }
    }
    val currentProbe = probe
    val previewMode = remember(currentProbe) { AttachmentImageLayout.unifiedPreviewMode(currentProbe) }
    val context = LocalContext.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(horizontal = 4.dp)) {
                NoteImageViewerTopBar(
                    index = index,
                    total = images.size,
                    hasMultiple = images.size > 1,
                    onPrevious = { index = (index - 1).coerceAtLeast(0) },
                    onNext = { index = (index + 1).coerceAtMost(images.lastIndex) },
                    onSave = {
                        runCatching {
                            val uri = android.provider.MediaStore.Images.Media.insertImage(
                                context.contentResolver,
                                files.file(row).absolutePath,
                                row.name,
                                row.name,
                            )
                            if (uri == null) error("保存失败")
                        }.onFailure {
                            android.widget.Toast.makeText(context, "无法保存到相册", android.widget.Toast.LENGTH_SHORT).show()
                        }
                    },
                    onClose = onClose,
                )
                when (previewMode) {
                    AttachmentImageLayout.UnifiedImagePreviewMode.TILED_FULL_WIDTH -> {
                        currentProbe?.let { NoteImageTiledBody(path, it) }
                            ?: Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                    }
                    AttachmentImageLayout.UnifiedImagePreviewMode.ZOOMABLE -> {
                        NoteImageZoomableBody(files, row, currentProbe)
                    }
                }
            }
        }
    }
}

@Composable
internal fun NoteAttachmentPreview(markdown: String, rows: List<AttachmentEntity>, files: NoteAttachmentFiles, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var error by remember { mutableStateOf<String?>(null) }
    var viewingIndex by remember { mutableStateOf<Int?>(null) }
    val byId = remember(rows) { rows.associateBy { it.id } }
    val imageRows = remember(rows) { rows.filter { it.mime.startsWith("image/") } }
    val blocks = remember(markdown) { NoteAttachmentBlockParser.parse(markdown) }
    val width = with(LocalDensity.current) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (block in blocks) {
            when (block) {
                is NoteBodyBlock.Text -> {
                    val text = markdown.substring(block.start, block.end)
                    if (text.isNotBlank()) MarkdownText(text)
                }
                is NoteBodyBlock.Attachment -> renderAttachmentBlock(
                    markdown, block.reference, byId, files, width, imageRows,
                    { idx -> viewingIndex = idx }, { error = it },
                )
                is NoteBodyBlock.ImageGallery -> {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        itemsIndexed(block.references) { _, reference ->
                            val row = byId[reference.id]
                            if (row != null && row.mime.startsWith("image/")) {
                                InlineAttachmentImage(files, row, reference, width / 2) {
                                    viewingIndex = imageRows.indexOfFirst { it.id == row.id }.takeIf { it >= 0 }
                                }
                            }
                        }
                    }
                }
            }
        }
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    }
    viewingIndex?.let { index ->
        if (index in imageRows.indices) {
            NoteGalleryViewer(files, imageRows, index, onClose = { viewingIndex = null })
        }
    }
}

@Composable
private fun renderAttachmentBlock(
    markdown: String,
    reference: NoteAttachmentReference,
    byId: Map<String, AttachmentEntity>,
    files: NoteAttachmentFiles,
    width: Int,
    imageRows: List<AttachmentEntity>,
    onViewImage: (Int) -> Unit,
    onError: (String) -> Unit,
) {
    val row = byId[reference.id]
    key(reference.start) {
        when {
            row == null -> if (reference.image) {
                AttachmentImageUnavailable(loading = false, code = AttachmentImageFailureCode.ID_NOT_FOUND)
            } else {
                Text("附件不可用")
            }
            row.mime.startsWith("image/") -> InlineAttachmentImage(files, row, reference, width) {
                imageRows.indexOfFirst { it.id == row.id }.takeIf { it >= 0 }?.let(onViewImage)
            }
            else -> FileAttachmentCapsule(row, files, onError)
        }
    }
}