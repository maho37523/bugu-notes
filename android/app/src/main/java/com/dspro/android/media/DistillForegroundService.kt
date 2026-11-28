package com.dspro.android.media

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.dspro.android.DsApplication
import com.dspro.android.R
import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.data.notes.DistillProgressSupport
import com.dspro.android.data.notes.DistillStage
import com.dspro.android.media.asr.AsrModelState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

internal data class DistillQueueSnapshot(val activeId: String?, val queuedIds: Set<String>)

internal class DistillForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private data class Request(val localVideo: Uri? = null, val direct: DirectMediaPayload? = null, val force: Boolean = false)

    private val queued = LinkedHashMap<String, Request>()
    private val active = MutableStateFlow<String?>(null)
    private var activeId: String?
        get() = active.value
        set(value) { active.value = value }
    private var worker: Job? = null
    private var activeJob: Job? = null
    private val cancelling = ConcurrentHashMap.newKeySet<String>()
    private var download: Job? = null
    private var notifications: Job? = null
    private val container get() = (application as DsApplication).container
    private var recoverPending = false
    private var latestStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running.set(this)
        publishQueue()
        purgeStaleTrackCaches()
    }

    internal fun cancelActive(noteId: String) {
        if (activeId != noteId) return
        cancelling.add(noteId)
        DistillTrace.i("distill_cancel", mapOf("noteId" to DistillTrace.shortNoteId(noteId)))
        activeJob?.cancel()
    }

    private fun purgeStaleTrackCaches() {
        val cutoff = System.currentTimeMillis() - 60 * 60 * 1000
        cacheDir.listFiles().orEmpty()
            .filter { it.name.startsWith("distill-track-") && it.isFile && it.lastModified() < cutoff }
            .forEach {
                runCatching { it.delete() }
            }
    }

    internal fun removeQueued(noteId: String): Boolean {
        val removed = queued.remove(noteId) != null
        if (removed) publishQueue()
        return removed
    }

    private fun publishQueue() {
        _queue.value = DistillQueueSnapshot(activeId, queued.keys.toSet())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        when (intent?.action) {
            CANCEL_DOWNLOAD -> {
                download?.cancel()
                finishIfIdle()
                return START_NOT_STICKY
            }
            CANCEL_TRANSCRIPT -> {
                intent.getStringExtra(NOTE_ID)?.let { id ->
                    removeQueued(id)
                    cancelActive(id)
                    container.chaos.cancelDistill(id)
                }
                finishIfIdle()
                return START_NOT_STICKY
            }
            DOWNLOAD_MODELS -> {
                if (download == null) {
                    if (promote(startId)) startModelJob() else container.asrModels.reportStartFailure()
                }
                return START_NOT_STICKY
            }
        }
        val id = intent?.getStringExtra(NOTE_ID)
        if (id == null || flags and START_FLAG_REDELIVERY != 0) recoverPending = true
        val force = intent?.getBooleanExtra(FORCE, false) == true
        if (id != null && purgedQueue.contains(id)) {
            finishIfIdle()
            return START_NOT_STICKY
        }
            if (id != null && (id != activeId || force)) {
                DistillTrace.i("distill_enqueue", mapOf("noteId" to DistillTrace.shortNoteId(id)))
            val local = intent.clipData?.takeIf { intent.type == "video/*" && it.itemCount == 1 }
                ?.getItemAt(0)?.uri?.takeIf { it.scheme == "content" }
            val page = intent.getStringExtra(PAGE_URL)
            val video = intent.getStringExtra(VIDEO_URL)
            val pageExtract = intent.getStringExtra(PAGE_EXTRACT_JSON)
            if (local != null || page != null && (video != null || pageExtract != null) || force) {
                queued[id] = Request(
                    local,
                    if (page != null && (video != null || intent.getStringExtra(PAGE_EXTRACT_JSON) != null)) {
                        DirectMediaPayload(
                            page,
                            video,
                            intent.getStringExtra(MEDIA_COOKIE),
                            captureHeaders = intent.getStringExtra(MEDIA_HEADERS).orEmpty().headersFromWire(),
                            pageExtractJson = intent.getStringExtra(PAGE_EXTRACT_JSON),
                        )
                    } else null,
                    force,
                )
            } else queued.putIfAbsent(id, Request())
        }
        publishQueue()
        if (worker != null) return START_REDELIVER_INTENT

        if (!promote(startId)) return START_NOT_STICKY
        val engine = container.chaos
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                while (recoverPending || queued.isNotEmpty()) {
                    if (recoverPending) {
                        recoverPending = false
                        engine.pendingIds().filterNot { it == activeId }.forEach { queued.putIfAbsent(it, Request()) }
                    }
                    var next: String? = queued.keys.firstOrNull()
                    while (next != null && purgedQueue.remove(next)) {
                        queued.remove(next)
                        publishQueue()
                        next = queued.keys.firstOrNull()
                    }
                    if (next == null) continue
                    val request = queued.remove(next) ?: continue
                    activeId = next
                    cancelling.remove(next)
                    publishQueue()
                    val lock = getSystemService(PowerManager::class.java)
                        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sujian:media-distill")
                    lock.acquire(6 * 60 * 60 * 1000L)
                    val started = System.nanoTime()
                    DistillTrace.i("distill_start", mapOf("noteId" to DistillTrace.shortNoteId(next)))
                    val runJob = scope.launch {
                        engine.runQueuedDistill(next, request.localVideo, request.direct, request.force)
                    }
                    activeJob = runJob
                    try {
                        runJob.join()
                    } catch (error: CancellationException) {
                        throw error
                    } finally {
                        if (runJob.isActive) runJob.cancel()
                        val released = awaitDistillJobCleanup(runJob)
                        if (!released) {
                            DistillTrace.w(
                                "distill_cancel_timeout",
                                mapOf("noteId" to DistillTrace.shortNoteId(next), "ms" to 2_000),
                            )
                        }
                        activeJob = null
                        cancelling.remove(next)
                        if (lock.isHeld) lock.release()
                        DistillTrace.i(
                            "distill_end",
                            mapOf("noteId" to DistillTrace.shortNoteId(next), "ms" to (System.nanoTime() - started) / 1_000_000),
                        )
                        activeId = null
                        publishQueue()
                    }
                }
            } finally {
                activeId = null
                worker = null
                finishIfIdle()
            }
        }
        worker = job
        job.start()
        return START_REDELIVER_INTENT
    }

    private fun promote(startId: Int): Boolean {
        if (notifications != null) return true
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "内容解析", NotificationManager.IMPORTANCE_LOW).apply {
            enableVibration(false)
            setSound(null, null)
        })
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(null, null, container.asrModels.state.value), type)
        } catch (_: RuntimeException) {
            stopSelf(startId)
            return false
        }
        notifications = scope.launch {
            combine(active, container.chaos.distillProgress, container.asrModels.state) { id, progress, model ->
                Triple(id, progress[id], model)
            }.distinctUntilChangedBy { (id, progress, model) ->
                if (id != null) id to progress
                else (model as? AsrModelState.Downloading)?.let {
                    com.dspro.android.media.asr.AsrProgressFormatter.formatModelDownloadLabel(it.bytes, it.total)
                }
            }.collect { (id, progress, model) ->
                manager.notify(NOTIFICATION_ID, notification(id, progress, model))
            }
        }
        return true
    }

    private fun notification(id: String?, current: DistillProgress?, model: AsrModelState): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_sujian_notification)
            .setContentTitle("素笺正在解析内容")
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
        if (id != null) {
            when {
                cancelling.contains(id) -> {
                    builder.setContentTitle("正在取消…")
                        .setProgress(0, 0, true)
                        .addAction(0, "取消", cancelIntent(CANCEL_TRANSCRIPT, NOTE_CANCEL_ID, id))
                }
                current != null -> {
                    val percent = current.percent?.coerceIn(0, 100)
                    builder.setContentTitle(DistillProgressSupport.notificationTitle(current)).setProgress(100, percent ?: 0, percent == null)
                        .addAction(0, "取消", cancelIntent(CANCEL_TRANSCRIPT, NOTE_CANCEL_ID, id))
                }
                else -> {
                    builder.setContentTitle("素笺正在解析内容")
                        .addAction(0, "取消", cancelIntent(CANCEL_TRANSCRIPT, NOTE_CANCEL_ID, id))
                }
            }
        } else if (model is AsrModelState.Downloading) {
            val percent = (model.bytes.toDouble() / model.total.coerceAtLeast(1) * 100).toInt()
            builder.setContentTitle("正在下载离线语音模型")
                .setContentText(com.dspro.android.media.asr.AsrProgressFormatter.formatModelDownloadLabel(model.bytes, model.total))
                .setProgress(100, percent, false)
                .addAction(0, "取消", cancelIntent(CANCEL_DOWNLOAD, DOWNLOAD_CANCEL_ID))
        }
        return builder.build()
    }

    private fun cancelIntent(action: String, code: Int, noteId: String? = null): PendingIntent {
        val intent = Intent(this, DistillForegroundService::class.java).setAction(action).putExtra(NOTE_ID, noteId)
        if (noteId != null) intent.data = Uri.fromParts("sujian-distill", noteId, null)
        return PendingIntent.getService(this, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun startModelJob() {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val lock = getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sujian:asr-model-download")
                lock.acquire(60 * 60 * 1000L)
                try {
                    container.asrModels.download()
                } finally {
                    if (lock.isHeld) lock.release()
                }
            } finally {
                download = null
                finishIfIdle()
            }
        }
        download = job
        job.start()
    }

    private fun finishIfIdle() {
        if (worker != null || download != null) return
        notifications?.cancel()
        notifications = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(latestStartId)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        running.compareAndSet(this, null)
        publishQueue()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private val running = AtomicReference<DistillForegroundService?>(null)
        private val _queue = MutableStateFlow(DistillQueueSnapshot(null, emptySet()))
        val queueSnapshot: StateFlow<DistillQueueSnapshot> = _queue.asStateFlow()

        private val purgedQueue = ConcurrentHashMap.newKeySet<String>()

        fun removeQueued(noteId: String) {
            purgedQueue.add(noteId)
            running.get()?.removeQueued(noteId)
        }

        fun cancelActive(noteId: String) {
            running.get()?.cancelActive(noteId)
        }
        private const val DOWNLOAD_MODELS = "com.dspro.android.DOWNLOAD_ASR_MODELS"
        private const val CANCEL_DOWNLOAD = "com.dspro.android.CANCEL_ASR_MODEL_DOWNLOAD"
        private const val CANCEL_TRANSCRIPT = "com.dspro.android.CANCEL_ASR_TRANSCRIPT"
        private const val DOWNLOAD_CANCEL_ID = 3084
        private const val NOTE_CANCEL_ID = 3085
        private const val CHANNEL = "distill"
        private const val FORCE = "force_distill"
        private const val NOTE_ID = "note_id"
        private const val PAGE_URL = "page_url"
        private const val VIDEO_URL = "video_url"
        private const val MEDIA_COOKIE = "media_cookie"
        private const val MEDIA_HEADERS = "media_headers"
        private const val PAGE_EXTRACT_JSON = "page_extract_json"
        private const val NOTIFICATION_ID = 3083

        fun downloadModels(context: Context): Boolean = try {
            ContextCompat.startForegroundService(context,
                Intent(context, DistillForegroundService::class.java).setAction(DOWNLOAD_MODELS))
            true
        } catch (_: RuntimeException) {
            false
        }

        fun cancelModelDownload(context: Context) {
            context.startService(Intent(context, DistillForegroundService::class.java).setAction(CANCEL_DOWNLOAD))
        }

        fun start(
            context: Context, noteId: String? = null, localVideo: Uri? = null, direct: DirectMediaPayload? = null, force: Boolean = false,
        ): Boolean = try {
            val intent = Intent(context, DistillForegroundService::class.java).putExtra(NOTE_ID, noteId).putExtra(FORCE, force)
            if (localVideo != null) {
                intent.type = "video/*"
                intent.clipData = ClipData.newRawUri("shared_video", localVideo)
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            if (direct != null) {
                intent.putExtra(PAGE_URL, direct.pageUrl).putExtra(VIDEO_URL, direct.videoUrl)
                    .putExtra(MEDIA_COOKIE, direct.cookie)
                    .putExtra(PAGE_EXTRACT_JSON, direct.pageExtractJson)
                direct.captureHeaders.takeIf { it.isNotEmpty() }?.let {
                    intent.putExtra(MEDIA_HEADERS, it.headersToWire())
                }
            }
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (_: RuntimeException) {
            false
        }
    }
}
