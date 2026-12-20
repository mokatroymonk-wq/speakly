package com.speakly.app.service

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.speakly.app.updates.UpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

/**
 * Downloads the update while the screen is off.
 * It is a foreground service with a progress notification, so Android keeps the network
 * running and does not stop the app in the middle of the download.
 */
class UpdateService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            UpdateManager.requestCancel()
            job?.cancel()
            stopSelf()
            return START_NOT_STICKY
        }
        AppNotifications.ensureChannels(this)
        if (!showProgress(0)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (job?.isActive == true) return START_NOT_STICKY
        acquireWakeLock()
        job = scope.launch {
            val ok = try {
                UpdateManager.downloadHere(applicationContext) { percent ->
                    showProgress(percent)
                }
            } catch (t: Throwable) {
                UpdateManager.markFailed()
                false
            }
            releaseWakeLock()
            if (ok) {
                notifyDone(AppNotifications.updateReady(this@UpdateService))
            } else if (!UpdateManager.isCancelled()) {
                notifyDone(AppNotifications.updateStopped(this@UpdateService))
            }
            UpdateManager.clearCancel()
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        releaseWakeLock()
        scope.coroutineContext.cancelChildren()
        super.onDestroy()
    }

    private fun showProgress(percent: Int): Boolean {
        val notification = AppNotifications.updateProgress(this, percent)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    AppNotifications.UPDATE_NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(AppNotifications.UPDATE_NOTIFICATION_ID, notification)
            }
            true
        } catch (t: Throwable) {
            false
        }
    }

    private fun notifyDone(notification: android.app.Notification) {
        try {
            NotificationManagerCompat.from(this)
                .notify(AppNotifications.UPDATE_DONE_NOTIFICATION_ID, notification)
        } catch (_: Exception) {
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        try {
            val power = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Speakly:update").apply {
                setReferenceCounted(false)
                acquire(15L * 60L * 1000L)
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.takeIf { it.isHeld }?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    companion object {
        private const val ACTION_CANCEL = "com.speakly.app.CANCEL_UPDATE"

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, UpdateService::class.java)
                )
            } catch (_: Exception) {
            }
        }

        fun cancel(context: Context) {
            try {
                context.startService(
                    Intent(context, UpdateService::class.java).setAction(ACTION_CANCEL)
                )
            } catch (_: Exception) {
            }
        }
    }
}
