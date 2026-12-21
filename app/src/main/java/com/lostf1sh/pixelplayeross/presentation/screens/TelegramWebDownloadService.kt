package com.lostf1sh.pixelplayeross.presentation.screens

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import timber.log.Timber

class TelegramWebDownloadService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        if (wakeLock?.isHeld != true) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:telegram-web-download")
                .apply { acquire(6 * 60 * 60 * 1000L) }
        }
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification(TelegramWebDownloadCoordinator.progress.value),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        serviceScope.launch {
            TelegramWebDownloadCoordinator.progress.collect { progress ->
                val manager = getSystemService(NotificationManager::class.java)
                manager.notify(NOTIFICATION_ID, notification(progress))
                if (progress.finished) {
                    ServiceCompat.stopForeground(this@TelegramWebDownloadService, ServiceCompat.STOP_FOREGROUND_DETACH)
                    stopSelf(startId)
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun notification(progress: TelegramWebDownloadProgress): Notification {
        val text = when {
            progress.finished && progress.failed == 0 ->
                "Saved ${progress.completed} song(s), ${progress.skipped} already saved"
            progress.finished ->
                "${progress.completed} saved, ${progress.failed} failed, ${progress.skipped} already saved" +
                    progress.error.takeIf { it.isNotBlank() }?.let { ": ${it.take(100)}" }.orEmpty()
            progress.currentName.isNotBlank() && progress.currentTotalBytes > 0L -> {
                val percent = (progress.currentBytes * 100L / progress.currentTotalBytes).toInt().coerceIn(0, 100)
                "${progress.currentName} · $percent%"
            }
            progress.currentName.isNotBlank() -> "Downloading ${progress.currentName}"
            else -> "Preparing ${progress.total} selected song(s)"
        }
        val completed = progress.completed + progress.failed + progress.skipped
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("PixelPlayer · Telegram downloads")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(!progress.finished)
            .setAutoCancel(progress.finished)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (progress.total > 0) {
            builder.setProgress(progress.total, completed.coerceAtMost(progress.total), false)
        }
        if (!progress.finished && progress.currentTotalBytes > 0L) {
            val percent = (progress.currentBytes * 100L / progress.currentTotalBytes).toInt().coerceIn(0, 100)
            builder.setProgress(100, percent, false)
        }
        return builder.build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Telegram downloads", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    companion object {
        private const val CHANNEL_ID = "telegram_web_downloads"
        private const val NOTIFICATION_ID = 7321
        private const val ACTION_START = "com.lostf1sh.pixelplayeross.action.START_TELEGRAM_WEB_DOWNLOAD"

        fun start(context: Context) {
            val intent = Intent(context, TelegramWebDownloadService::class.java).setAction(ACTION_START)
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (error: Exception) {
                Timber.e(error, "Unable to start Telegram Web download service")
                throw error
            }
        }
    }
}
