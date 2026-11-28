package com.dspro.android.background

import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.Build
import androidx.core.app.ServiceCompat
import com.dspro.android.DsApplication
import kotlinx.coroutines.*

class GenerationService : Service() {
    private val worker = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val coordinator get() = (application as DsApplication).container.generation
    private var attempt: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == STOP) {
            intent.getStringExtra("attempt")?.let { coordinator.stop(onlyAttempt = it) }
            if (attempt == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        val id = intent?.getStringExtra("attempt")
        val owner = coordinator.active.value
        if (id == null || owner?.id != id || owner.sessionId == null) {
            if (attempt == null) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (attempt == id) return START_NOT_STICKY
        val stop = PendingIntent.getService(this, 0,
            Intent(this, GenerationService::class.java).setAction(STOP)
                .setData(android.net.Uri.Builder().scheme("bugu").authority("stop").appendPath(id).build())
                .putExtra("attempt", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val notification = AppNotifications.builder(this, AppNotifications.RUNNING)
            .setContentTitle("正在生成回答").setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(AppNotifications.open(this, "chat", owner.sessionId.toString()))
            .addAction(0, "停止", stop).build()
        try {
            val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
            ServiceCompat.startForeground(this, 801, notification, type)
        } catch (_: Exception) {
            coordinator.stop("无法启动后台生成，请回到应用后重试", id)
            stopSelf()
            return START_NOT_STICKY
        }
        attempt = id
        if (!coordinator.beginInService(id, worker) {
                attempt = null
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }) {
            attempt = null
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        attempt?.let { coordinator.stop("后台生成达到系统时限，已保留收到的内容", it) }
        stopSelf()
    }

    override fun onDestroy() {
        attempt?.let { coordinator.stop("生成已中断，请手动重新生成", it) }
        worker.cancel()
        super.onDestroy()
    }

    companion object { private const val STOP = "com.dspro.android.STOP_GENERATION" }
}
