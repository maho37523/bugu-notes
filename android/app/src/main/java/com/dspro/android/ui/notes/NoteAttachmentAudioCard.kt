package com.dspro.android.ui.notes

import android.media.MediaPlayer
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dspro.android.data.notes.AttachmentEntity
import com.dspro.android.data.notes.NoteAttachmentFiles
import com.dspro.android.ui.paperSecondaryText

@Composable
internal fun NoteAttachmentAudioCard(
    files: NoteAttachmentFiles,
    row: AttachmentEntity,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
  var player by remember(row.id) { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember(row.id) { mutableStateOf(false) }
    var duration by remember(row.id) { mutableIntStateOf(0) }
    var position by remember(row.id) { mutableIntStateOf(0) }
    val path = remember(row.id) { files.file(row).absolutePath }
    DisposableEffect(row.id) {
        val media = MediaPlayer()
        runCatching {
            media.setDataSource(path)
            media.prepare()
            duration = media.duration.coerceAtLeast(1)
        }.onFailure {
            media.release()
            return@DisposableEffect onDispose { }
        }
        player = media
        onDispose {
            runCatching {
                if (media.isPlaying) media.stop()
            }.onFailure { /* log via player state only */ }
            media.release()
            player = null
        }
    }
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .fillMaxWidth()
            .border(1.dp, colors.outlineVariant.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
            Text(row.name, maxLines = 1)
            TextButton(onClick = {
                val media = player ?: return@TextButton
                runCatching {
                    if (media.isPlaying) {
                        media.pause()
                        playing = false
                        position = media.currentPosition
                    } else {
                        media.start()
                        playing = true
                    }
                }.onFailure {
                    playing = false
                }
            }) { Text(if (playing) "暂停" else "播放") }
        }
        LinearProgressIndicator(
            progress = { position / duration.toFloat() },
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            "${formatMs(position)} / ${formatMs(duration)} · ${row.size / 1024} KB",
            color = colors.paperSecondaryText,
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

private fun formatMs(value: Int): String {
    val seconds = value / 1000
    val minutes = seconds / 60
    val remain = seconds % 60
    return "%d:%02d".format(minutes, remain)
}