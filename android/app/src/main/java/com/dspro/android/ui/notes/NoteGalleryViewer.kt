package com.dspro.android.ui.notes

import android.graphics.Bitmap
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.dspro.android.data.notes.AttachmentEntity
import com.dspro.android.data.notes.AttachmentImage
import com.dspro.android.data.notes.AttachmentImageLayout
import com.dspro.android.data.notes.ImageZoomMatrixMath
import com.dspro.android.data.notes.NoteAttachmentFiles
import com.dspro.android.ui.LocalImageDecode
import com.dspro.android.ui.LongImageTilePlanner
import com.dspro.android.ui.components.ZoomableImageView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun NoteGalleryViewer(
    files: NoteAttachmentFiles,
    images: List<AttachmentEntity>,
    startIndex: Int,
    onClose: () -> Unit,
) {
    if (images.isEmpty()) return
    val pagerState = rememberPagerState(initialPage = startIndex.coerceIn(0, images.lastIndex)) { images.size }
    var uiVisible by remember { mutableStateOf(true) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val zoomedPages = remember { mutableStateMapOf<Int, Boolean>() }
    val currentZoomed = zoomedPages[pagerState.currentPage] == true
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.currentPage }.distinctUntilChanged().collect { page ->
            uiVisible = true
            zoomedPages.keys.filter { it != page }.forEach { zoomedPages.remove(it) }
        }
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                if (uiVisible) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            if (images.size > 1) "${pagerState.currentPage + 1} / ${images.size}" else "1 / 1",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (images.size > 1) {
                                TextButton(
                                    onClick = { scope.launch { pagerState.animateScrollToPage((pagerState.currentPage - 1).coerceAtLeast(0)) } },
                                    enabled = pagerState.currentPage > 0,
                                ) { Text("上一张") }
                                TextButton(
                                    onClick = {
                                        scope.launch {
                                            pagerState.animateScrollToPage(
                                                (pagerState.currentPage + 1).coerceAtMost(images.lastIndex),
                                            )
                                        }
                                    },
                                    enabled = pagerState.currentPage < images.lastIndex,
                                ) { Text("下一张") }
                            }
                            TextButton(onClick = {
                                val row = images[pagerState.currentPage]
                                runCatching {
                                    val uri = android.provider.MediaStore.Images.Media.insertImage(
                                        context.contentResolver,
                                        files.file(row).absolutePath,
                                        row.name,
                                        row.name,
                                    )
                                    if (uri == null) error("save failed")
                                }.onFailure {
                                    android.widget.Toast.makeText(context, "无法保存到相册", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }) { Text("保存") }
                            TextButton(onClick = onClose) { Text("关闭") }
                        }
                    }
                }
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    userScrollEnabled = !currentZoomed,
                ) { page ->
                    val row = images[page]
                    val path = files.file(row).path
                    var probe by remember(path) { mutableStateOf<com.dspro.android.ui.LongImageProbe?>(null) }
                    LaunchedEffect(path) {
                        probe = withContext(Dispatchers.IO) { LongImageTilePlanner.probeFile(path) }
                    }
                    val currentProbe = probe
                    val mode = remember(currentProbe) { AttachmentImageLayout.unifiedPreviewMode(currentProbe) }
                    GalleryZoomPage(
                        files = files,
                        row = row,
                        path = path,
                        probe = currentProbe,
                        tiled = mode == AttachmentImageLayout.UnifiedImagePreviewMode.TILED_FULL_WIDTH,
                        onToggleChrome = { uiVisible = !uiVisible },
                        scaleListener = { scale ->
                            val zoomed = scale > ImageZoomMatrixMath.MIN_SCALE + ImageZoomMatrixMath.ZOOM_ACTIVE_EPSILON
                            zoomedPages[page] = zoomed
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun GalleryZoomPage(
    files: NoteAttachmentFiles,
    row: AttachmentEntity,
    path: String,
    probe: com.dspro.android.ui.LongImageProbe?,
    tiled: Boolean,
    onToggleChrome: () -> Unit,
    scaleListener: (Float) -> Unit,
) {
    if (tiled && probe != null) {
        TiledGalleryBody(path, probe, onToggleChrome)
    } else {
        NativeZoomableGalleryBody(
            files = files,
            row = row,
            onToggleChrome = onToggleChrome,
            scaleListener = scaleListener,
        )
    }
}

@Composable
internal fun NativeZoomableGalleryBody(
    files: NoteAttachmentFiles,
    row: AttachmentEntity,
    onToggleChrome: () -> Unit,
    scaleListener: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(row.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(row.id) {
        val (decoded, _) = withContext(Dispatchers.IO) { AttachmentImage.decodeBitmap(files, row, 2560) }
        bitmap = decoded
    }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val image = bitmap
        if (image == null) {
            CircularProgressIndicator(Modifier.size(24.dp))
        } else {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    ZoomableImageView(ctx).apply {
                        onSingleTap = onToggleChrome
                        onScaleChanged = scaleListener
                    }
                },
                update = { view ->
                    view.setImageBitmap(image)
                    view.onSingleTap = onToggleChrome
                    view.onScaleChanged = scaleListener
                },
            )
        }
    }
}

@Composable
private fun TiledGalleryBody(
    path: String,
    probe: com.dspro.android.ui.LongImageProbe,
    onToggleChrome: () -> Unit,
) {
    val density = LocalDensity.current
    val displayWidth = with(density) { LocalConfiguration.current.screenWidthDp.dp.roundToPx() }
    val tiles = remember(probe, displayWidth) {
        LongImageTilePlanner.fullscreenTiles(probe, displayWidth)
    }
    val cache = remember(path) { android.util.LruCache<Int, Bitmap>(12 * 1024 * 1024) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        itemsIndexed(tiles, key = { index, _ -> index }) { _, plan ->
            val bitmap by produceState<Bitmap?>(null, path, plan) {
                value = withContext(Dispatchers.IO) {
                    cache.get(plan.sourceTop) ?: LocalImageDecode.decodeTile(path, plan, probe.rawWidth)?.also {
                        cache.put(plan.sourceTop, it)
                    }
                }
            }
            val blockHeight = with(density) { plan.displayHeight.toDp() }
            Box(Modifier.fillMaxWidth().height(blockHeight)) {
                if (bitmap == null) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(24.dp))
                    }
                } else {
                    Image(
                        bitmap!!.asImageBitmap(),
                        contentDescription = "长图分块",
                        Modifier.fillMaxWidth().height(blockHeight),
                        contentScale = ContentScale.FillWidth,
                    )
                }
            }
        }
    }
}