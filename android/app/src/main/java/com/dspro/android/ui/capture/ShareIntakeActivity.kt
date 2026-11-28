package com.dspro.android.ui.capture

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.dspro.android.DsApplication
import com.dspro.android.media.DistillForegroundService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class ShareIntakeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action != Intent.ACTION_SEND) {
            finish()
            return
        }
        lifecycleScope.launch {
            try {
                val shared = intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)
                val text = (intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: shared?.text)
                    ?.take(30_000)?.toString().orEmpty()
                val source = intent.sharedStream() ?: shared?.uri
                val engine = (application as DsApplication).container.chaos
                val video = source?.takeIf { it.authority != "${packageName}.attachments" && engine.mediaKind(it, intent.type) == "VIDEO" }
                val noteId = if (video != null) engine.captureSharedVideo(text) else engine.captureShared(text, source, intent.type)
                val queued = lifecycle.withResumed {
                    DistillForegroundService.start(this@ShareIntakeActivity, noteId, localVideo = video)
                }
                if (!queued) engine.recordDistillStartFailure(noteId, sharedVideo = video != null)
                val status = when {
                    queued -> "已收进素笺，后台整理中"
                    video != null -> "已创建条目，请重新分享视频以整理"
                    else -> "已收进素笺，打开应用后可重试整理"
                }
                Toast.makeText(applicationContext, status, Toast.LENGTH_SHORT).show()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                Toast.makeText(applicationContext, "无法保存分享内容", Toast.LENGTH_SHORT).show()
            } finally {
                finish()
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun Intent.sharedStream(): Uri? = if (Build.VERSION.SDK_INT >= 33) {
        getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
    } else {
        getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
    }
}
