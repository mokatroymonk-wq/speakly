package com.speakly.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.speakly.app.MainActivity

/** The two small notifications the app uses: the running chat and the update download. */
object AppNotifications {
    const val CHANNEL_SESSION = "speakly_session"
    const val CHANNEL_UPDATES = "speakly_updates"

    const val SESSION_NOTIFICATION_ID = 11
    const val UPDATE_NOTIFICATION_ID = 12
    const val UPDATE_DONE_NOTIFICATION_ID = 13

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_SESSION) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_SESSION,
                    "المحادثة",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "تبين إن المحادثة شغالة والشاشة مقفولة."
                    setShowBadge(false)
                }
            )
        }
        if (manager.getNotificationChannel(CHANNEL_UPDATES) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_UPDATES,
                    "التحديثات",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "تنزيل تحديث التطبيق."
                    setShowBadge(false)
                }
            )
        }
    }

    fun session(context: Context): Notification =
        base(context, CHANNEL_SESSION)
            .setContentTitle("المحادثة شغالة")
            .setContentText("Speakly شغال في الخلفية. اضغط عشان ترجع للمحادثة.")
            .setOngoing(true)
            .setSilent(true)
            .build()

    fun updateProgress(context: Context, percent: Int): Notification =
        base(context, CHANNEL_UPDATES)
            .setContentTitle("بننزّل التحديث")
            .setContentText("$percent٪ — التنزيل هيكمل حتى لو الشاشة مقفولة.")
            .setProgress(100, percent.coerceIn(0, 100), false)
            .setOngoing(true)
            .setSilent(true)
            .build()

    fun updateReady(context: Context): Notification =
        base(context, CHANNEL_UPDATES)
            .setContentTitle("التحديث نزل")
            .setContentText("اضغط عشان تفتح Speakly وتثبّت التحديث.")
            .setOngoing(false)
            .build()

    fun updateStopped(context: Context): Notification =
        base(context, CHANNEL_UPDATES)
            .setContentTitle("التنزيل وقف")
            .setContentText("التحديث ما نزلش. افتح Speakly وجرّب تاني.")
            .setOngoing(false)
            .build()

    fun showUpdateReady(context: Context) {
        ensureChannels(context)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        try {
            manager.notify(UPDATE_DONE_NOTIFICATION_ID, updateReady(context))
        } catch (_: Exception) {
        }
    }

    private fun base(context: Context, channel: String): NotificationCompat.Builder =
        NotificationCompat.Builder(context, channel)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setContentIntent(openApp(context))

    private fun openApp(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getActivity(context, 0, intent, flags)
    }
}
