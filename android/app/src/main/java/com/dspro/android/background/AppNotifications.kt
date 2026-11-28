package com.dspro.android.background

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.dspro.android.MainActivity
import com.dspro.android.R

internal object AppNotifications {
    const val RUNNING = "generation-running"
    const val COMPLETED = "generation-completed"
    const val REMINDERS = "note-reminders"
    const val ACTION_OPEN = "com.dspro.android.OPEN_LOCAL_CONTENT"

    fun prepare(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannels(listOf(
            NotificationChannel(RUNNING, context.getString(R.string.notification_generation_running), NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(COMPLETED, context.getString(R.string.notification_generation_completed), NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(REMINDERS, context.getString(R.string.notification_reminders), NotificationManager.IMPORTANCE_HIGH),
        ))
    }

    fun enabled(context: Context, channel: String): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() && manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun open(context: Context, kind: String, id: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).setAction(ACTION_OPEN)
            .setData(Uri.Builder().scheme("bugu").authority(kind).appendPath(id).build())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun builder(context: Context, channel: String): NotificationCompat.Builder =
        NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_sujian_notification)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(context, channel).setSmallIcon(R.drawable.ic_sujian_notification)
                .setContentTitle(context.getString(R.string.app_name)).setVisibility(NotificationCompat.VISIBILITY_PUBLIC).build())

    fun post(context: Context, channel: String, tag: String, notification: Notification) {
        if (enabled(context, channel)) {
            runCatching { context.getSystemService(NotificationManager::class.java).notify(tag, 1, notification) }
        }
    }
}
