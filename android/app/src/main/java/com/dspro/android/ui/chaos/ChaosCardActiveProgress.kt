package com.dspro.android.ui.chaos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.data.notes.DistillProgressSupport
import com.dspro.android.data.notes.DistillStage
import com.dspro.android.ui.ChaosCompactAction
import com.dspro.android.ui.PaperMotionPolicy
import com.dspro.android.ui.PaperTokens
import com.dspro.android.ui.paperAccentText
import com.dspro.android.ui.rememberAnimatedProgress
import kotlinx.coroutines.delay

@Composable
internal fun ChaosCardActiveProgress(
    stage: DistillStage,
    progress: DistillProgress?,
    cancel: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val capsuleProgress = progress?.takeIf { it.stage == stage }
    val percent = capsuleProgress?.percent
    val animated = rememberAnimatedProgress(PaperMotionPolicy.progressFromPercent(percent))
    var nowMs by remember(capsuleProgress?.stageStartedAtMs) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(capsuleProgress?.stageStartedAtMs ?: stage.name) {
        while (true) {
            delay(1_000)
            nowMs = System.currentTimeMillis()
        }
    }
    val statusLabel = DistillProgressSupport.formatActiveLabel(
        capsuleProgress ?: DistillProgress(stage),
        stage.label,
        nowMs,
    )
    val barModifier = Modifier.fillMaxWidth().height(2.dp).clip(PaperTokens.PillShape)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.weight(1f).heightIn(min = 28.dp).clip(PaperTokens.ShapeSm)
                    .background(colors.secondaryContainer).padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.5.dp, color = colors.paperAccentText)
                key(statusLabel, capsuleProgress?.cloudPhase, capsuleProgress?.completedChunks, capsuleProgress?.totalChunks,
                    capsuleProgress?.downloadPercent, capsuleProgress?.downloadBytesRead to capsuleProgress?.downloadBytesPerSecond,
                    capsuleProgress?.localPercent, capsuleProgress?.unitCompleted, capsuleProgress?.unitTotal,
                ) {
                    Text(statusLabel, fontSize = 12.sp, color = colors.onSecondaryContainer, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            ChaosCompactAction("取消", emphasized = false, click = cancel)
        }
        if (percent != null) {
            LinearProgressIndicator(progress = { animated }, modifier = barModifier, color = colors.paperAccentText, trackColor = colors.outlineVariant.copy(alpha = 0.5f))
        } else {
            LinearProgressIndicator(modifier = barModifier, color = colors.paperAccentText, trackColor = colors.outlineVariant.copy(alpha = 0.5f))
        }
    }
}