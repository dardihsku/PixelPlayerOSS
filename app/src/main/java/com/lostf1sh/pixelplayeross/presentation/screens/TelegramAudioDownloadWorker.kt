package com.lostf1sh.pixelplayeross.presentation.screens

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

class TelegramAudioDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val fileIds = inputData.getIntArray(KEY_FILE_IDS)?.distinct()?.toIntArray()
            ?: return Result.failure()
        if (fileIds.isEmpty()) return Result.success()

        createNotificationChannel()
        setForeground(foregroundInfo("Connecting to Telegram", 0, fileIds.size))
        TelegramClientManager.start(applicationContext)

        val auth = withTimeoutOrNull(120_000L) {
            TelegramClientManager.state.first {
                it.step == TelegramLoginStep.CONNECTED || it.step == TelegramLoginStep.ERROR
            }
        } ?: return Result.retry()

        if (auth.step != TelegramLoginStep.CONNECTED) return Result.failure()

        fileIds.forEachIndexed { index, fileId ->
            setForeground(foregroundInfo("Downloading song ${index + 1} of ${fileIds.size}", index, fileIds.size))
            setProgress(Data.Builder().putInt(KEY_DONE, index).putInt(KEY_TOTAL, fileIds.size).build())
            val completed = withTimeoutOrNull(60 * 60 * 1000L) {
                TelegramClientManager.downloadFileAndWait(fileId) { state ->
                    val percent = if (state.totalBytes > 0L) {
                        ((state.downloadedBytes * 100L) / state.totalBytes).toInt().coerceIn(0, 100)
                    } else 0
                    setProgressAsync(
                        Data.Builder()
                            .putInt(KEY_CURRENT_FILE, fileId)
                            .putInt(KEY_FILE_PERCENT, percent)
                            .putInt(KEY_DONE, index)
                            .putInt(KEY_TOTAL, fileIds.size)
                            .build()
                    )
                }
            } ?: false
            if (!completed) return Result.retry()
            setProgress(Data.Builder().putInt(KEY_DONE, index + 1).putInt(KEY_TOTAL, fileIds.size).build())
        }

        val exportedCount = TelegramClientManager.exportDownloadedAudiosToPhone(
            applicationContext,
            fileIds.toList()
        )
        val completionMessage = if (exportedCount == fileIds.size) {
            "Downloaded and added to your music library"
        } else {
            "Downloaded songs; some couldn't be added to the music library"
        }
        setForeground(foregroundInfo(completionMessage, fileIds.size, fileIds.size))
        return Result.success()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Telegram downloads", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun foregroundInfo(message: String, completed: Int, total: Int): ForegroundInfo {
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("PixelPlayer · Telegram downloads")
            .setContentText(message)
            .setProgress(total, completed.coerceIn(0, total), false)
            .setOngoing(completed < total)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val CHANNEL_ID = "telegram_audio_downloads"
        private const val NOTIFICATION_ID = 7304
        const val KEY_FILE_IDS = "telegram_audio_file_ids"
        const val KEY_DONE = "telegram_audio_done"
        const val KEY_TOTAL = "telegram_audio_total"
        const val KEY_CURRENT_FILE = "telegram_audio_current_file"
        const val KEY_FILE_PERCENT = "telegram_audio_file_percent"
        private const val UNIQUE_WORK_NAME = "pixelplayer_telegram_audio_downloads"

        fun enqueue(context: Context, fileIds: List<Int>) {
            val ids = fileIds.distinct()
            if (ids.isEmpty()) return
            val request = OneTimeWorkRequestBuilder<TelegramAudioDownloadWorker>()
                .setInputData(Data.Builder().putIntArray(KEY_FILE_IDS, ids.toIntArray()).build())
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
