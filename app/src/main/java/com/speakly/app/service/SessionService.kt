package com.speakly.app.service

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat

/**
 * Keeps the conversation alive while the screen is off.
 * The microphone and the voice stay in use because this is a foreground service,
 * and the phone does not put the app to sleep in the middle of a sentence.
 */
class SessionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!showNotification()) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun showNotification(): Boolean {
        AppNotifications.ensureChannels(this)
        val notification = AppNotifications.session(this)
        val canRecord = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                if (canRecord) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                startForeground(
                    AppNotifications.SESSION_NOTIFICATION_ID,
                    notification,
                    types
                )
            } else {
                startForeground(AppNotifications.SESSION_NOTIFICATION_ID, notification)
            }
            true
        } catch (t: Throwable) {
            false
        }
    }

    companion object {
        private const val ACTION_STOP = "com.speakly.app.STOP_SESSION"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, SessionService::class.java)
                )
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, SessionService::class.java))
            } catch (_: Exception) {
            }
        }
    }
}
