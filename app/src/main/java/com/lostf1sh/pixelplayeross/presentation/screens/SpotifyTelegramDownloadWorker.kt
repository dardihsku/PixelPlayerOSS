package com.lostf1sh.pixelplayeross.presentation.screens

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

class SpotifyTelegramDownloadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val requestId = inputData.getString(KEY_REQUEST_ID) ?: return Result.failure()
        val initial = SpotifyDownloadCoordinator.requests.value.firstOrNull { it.id == requestId }
            ?: return Result.failure()
        if (initial.status == SpotifyDownloadStatus.COMPLETED) return Result.success()
        createNotificationChannel()
        setForeground(foregroundInfo("Connecting to Telegram", 0))
        SpotifyDownloadCoordinator.updateRequest(applicationContext, requestId) {
            it.copy(status = SpotifyDownloadStatus.PROCESSING, error = "")
        }

        try {
            TelegramClientManager.start(applicationContext)
            val auth = withTimeoutOrNull(120_000L) {
                TelegramClientManager.state.first {
                    it.step != TelegramLoginStep.INITIALIZING
                }
            } ?: throw IllegalStateException("Telegram is taking too long to connect. Retry when your connection is available.")
            if (auth.step != TelegramLoginStep.CONNECTED) {
                throw IllegalStateException(
                    if (auth.step == TelegramLoginStep.ERROR) auth.message
                    else "Connect your Telegram account in Add > Telegram before retrying."
                )
            }

            val bot = withTimeoutOrNull(30_000L) {
                TelegramClientManager.resolveBot(BOT_USERNAME)
            } ?: throw IllegalStateException("Telegram could not connect to $BOT_USERNAME.")
            val request = SpotifyDownloadCoordinator.requests.value.firstOrNull { it.id == requestId }
                ?: return Result.failure()
            if (hasUnresolvedBotRequest(SpotifyDownloadCoordinator.requests.value, request, bot.chatId)) {
                throw IllegalStateException(
                    "Another Telegram bot request is still awaiting a complete response. Retry it first to prevent mixing audio."
                )
            }
            val sentMessageId = request.sentMessageId?.takeIf { request.botChatId == bot.chatId }
                ?: findOrSendRequest(request, bot.chatId)
            SpotifyDownloadCoordinator.updateRequest(applicationContext, requestId) {
                it.copy(botChatId = bot.chatId, sentMessageId = sentMessageId)
            }

            setForeground(foregroundInfo("Waiting for $BOT_USERNAME", 0))
            val responses = collectResponse(request, bot, sentMessageId)
            SpotifyDownloadCoordinator.updateRequest(applicationContext, requestId) {
                it.copy(botResponseComplete = true)
            }
            responses.errorMessage?.let {
                throw IllegalStateException("The Telegram bot reported: $it")
            }
            if (request.type == SpotifyLinkType.ALBUM && responses.tracks.isEmpty()) {
                throw IllegalStateException("The bot finished the album request without sending any audio files.")
            }
            val expectedCount = if (request.type == SpotifyLinkType.TRACK) 1 else responses.tracks.size
            SpotifyDownloadCoordinator.updateRequest(applicationContext, requestId) {
                it.copy(expectedTrackCount = expectedCount)
            }
            downloadTracks(requestId, responses.tracks, expectedCount)
            SpotifyDownloadCoordinator.updateRequest(applicationContext, requestId) {
                val completed = it.tracks.count(SpotifyTrackProgress::completed)
                if (completed != expectedCount) {
                    it.copy(
                        status = SpotifyDownloadStatus.FAILED,
                        error = "Saved $completed of $expectedCount expected audio files."
                    )
                } else {
                    it.copy(status = SpotifyDownloadStatus.COMPLETED, error = "")
                }
            }
            val final = SpotifyDownloadCoordinator.requests.value.first { it.id == requestId }
            if (final.status != SpotifyDownloadStatus.COMPLETED) {
                postResultNotification(final.error.ifBlank { "Telegram audio could not be saved." }, failed = true)
                return Result.success()
            }
            setForeground(foregroundInfo("Saved ${final.tracks.size} song(s) to Music", final.tracks.size))
            postResultNotification("Saved ${final.tracks.size} song(s) to Music/PixelPlayer/Telegram.", failed = false)
            return Result.success()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            if (error is TelegramBotResponseException && error.responseComplete) {
                SpotifyDownloadCoordinator.updateRequest(applicationContext, requestId) {
                    it.copy(botResponseComplete = true)
                }
            }
            val retryable = error is IOException || error is TelegramDownloadInterrupted
            if (retryable && runAttemptCount < MAX_RETRIES) {
                SpotifyDownloadCoordinator.updateRequest(applicationContext, requestId) {
                    it.copy(status = SpotifyDownloadStatus.PROCESSING, error = "Connection interrupted; retrying.")
                }
                return Result.retry()
            }
            SpotifyDownloadCoordinator.updateRequest(applicationContext, requestId) {
                it.copy(status = SpotifyDownloadStatus.FAILED, error = error.message ?: "Telegram download failed.")
            }
            setForeground(foregroundInfo("Download failed: ${error.message ?: "Telegram error"}", 0))
            postResultNotification(error.message ?: "Telegram download failed.", failed = true)
            return Result.success()
        }
    }

    private suspend fun findOrSendRequest(
        request: SpotifyDownloadRequest,
        chatId: Long
    ): Long {
        val messages = TelegramClientManager.loadRecentMessages(chatId, preloadFiles = false)
        val recovered = messages.lastOrNull {
            it.outgoing && !it.isSendFailed &&
                parseSupportedSpotifyLink(it.text)?.url == request.url &&
                it.date * 1000L >= request.createdAt - RECOVERY_WINDOW_MS
        }
        val sent = when {
            recovered == null -> TelegramClientManager.sendTextAndWait(chatId, request.url)
            recovered.isSending -> TelegramClientManager.awaitExistingMessageSend(chatId, recovered.id)
            else -> recovered
        }
        if (sent.id <= 0L) throw IllegalStateException("Telegram did not confirm the Spotify link message.")
        return sent.id
    }

    private suspend fun collectResponse(
        request: SpotifyDownloadRequest,
        bot: TelegramBotIdentity,
        sentMessageId: Long
    ): TelegramBotResponseCollector = coroutineScope {
        val events = Channel<TelegramMessage>(Channel.UNLIMITED)
        val collector = launch {
            TelegramClientManager.messageEvents.collect { events.send(it) }
        }
        try {
            val response = TelegramBotResponseCollector(
                chatId = bot.chatId,
                botUserId = bot.userId,
                requestMessageId = sentMessageId,
                requestType = request.type
            )
            val recent = withTimeoutOrNull(HISTORY_TIMEOUT_MS) {
                TelegramClientManager.loadMessagesAfter(bot.chatId, sentMessageId, preloadFiles = false)
            } ?: throw IOException("Telegram history could not be restored before the timeout.")
            recent.forEach(response::accept)
            if (!response.isComplete) {
                val completed = withTimeoutOrNull(RESPONSE_TIMEOUT_MS) {
                    while (!response.isComplete) response.accept(events.receive())
                }
                if (completed == null) {
                    throw IllegalStateException(
                        "The Telegram bot did not send a reply linked to this Spotify request before the timeout."
                    )
                }
            }
            val finalHistory = withTimeoutOrNull(HISTORY_TIMEOUT_MS) {
                TelegramClientManager.loadMessagesAfter(bot.chatId, sentMessageId, preloadFiles = false)
            } ?: throw IOException("Telegram history could not be verified after the bot finished.")
            finalHistory.forEach(response::accept)
            response
        } finally {
            collector.cancel()
            events.close()
        }
    }

    private suspend fun downloadTracks(
        requestId: String,
        tracks: List<TelegramMessage>,
        expectedCount: Int
    ) {
        tracks.forEachIndexed { index, message ->
            val fileId = message.fileId
                ?: throw IllegalStateException("The bot sent an audio message without a downloadable file.")
            val title = message.audioTitle?.takeIf(String::isNotBlank)
                ?: message.fileName?.takeIf(String::isNotBlank)
                ?: "Track ${index + 1}"
            val artist = message.audioPerformer.orEmpty()
            var progress = SpotifyTrackProgress(
                messageId = message.id,
                fileId = fileId,
                title = title,
                artist = artist,
                totalBytes = TelegramClientManager.downloads.value[fileId]?.totalBytes ?: 0L,
                completed = SpotifyDownloadCoordinator.isFileSaved(applicationContext, fileId)
            )
            SpotifyDownloadCoordinator.updateTrack(applicationContext, requestId, progress)
            if (progress.completed) return@forEachIndexed

            setForeground(foregroundInfo("Downloading ${index + 1} of $expectedCount: $title", index))
            val downloaded = withTimeoutOrNull(FILE_TIMEOUT_MS) {
                TelegramClientManager.downloadFileAndWait(fileId) { state ->
                    progress = progress.copy(
                        downloadedBytes = state.downloadedBytes,
                        totalBytes = state.totalBytes
                    )
                    SpotifyDownloadCoordinator.updateTrack(applicationContext, requestId, progress)
                    val percent = if (state.totalBytes > 0) {
                        (state.downloadedBytes * 100 / state.totalBytes).toInt().coerceIn(0, 100)
                    } else 0
                    setForegroundAsync(
                        foregroundInfo(
                            "Downloading ${index + 1} of $expectedCount: $title",
                            index,
                            percent
                        )
                    )
                }
            } ?: false
            if (!downloaded) throw TelegramDownloadInterrupted("Telegram audio transfer did not complete.")

            TelegramClientManager.saveDownloadedAudioToMusic(applicationContext, message)
            SpotifyDownloadCoordinator.markFileSaved(applicationContext, fileId)
            progress = progress.copy(
                downloadedBytes = progress.totalBytes.takeIf { it > 0 } ?: progress.downloadedBytes,
                completed = true
            )
            SpotifyDownloadCoordinator.updateTrack(applicationContext, requestId, progress)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            applicationContext.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Spotify Telegram downloads", NotificationManager.IMPORTANCE_LOW)
                )
        }
    }

    private fun postResultNotification(message: String, failed: Boolean) {
        val manager = NotificationManagerCompat.from(applicationContext)
        if (!manager.areNotificationsEnabled()) return
        manager.notify(
            RESULT_NOTIFICATION_ID,
            NotificationCompat.Builder(applicationContext, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(if (failed) "PixelPlayer download failed" else "PixelPlayer download complete")
                .setContentText(message)
                .setAutoCancel(true)
                .setOngoing(false)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build()
        )
    }

    private fun foregroundInfo(text: String, completed: Int, percent: Int? = null): ForegroundInfo {
        val builder = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("PixelPlayer · Spotify downloads")
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
        if (percent != null) builder.setProgress(100, percent, false)
        else builder.setProgress(0, completed, false)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, builder.build())
        }
    }

    private class TelegramDownloadInterrupted(message: String) : IOException(message)

    companion object {
        private const val BOT_USERNAME = "@MusicsHuntersbot"
        private const val CHANNEL_ID = "spotify_telegram_downloads"
        private const val NOTIFICATION_ID = 7322
        private const val RESULT_NOTIFICATION_ID = 7323
        private const val MAX_RETRIES = 4
        private const val RESPONSE_TIMEOUT_MS = 15 * 60 * 1000L
        private const val FILE_TIMEOUT_MS = 60 * 60 * 1000L
        private const val HISTORY_TIMEOUT_MS = 2 * 60 * 1000L
        private const val RECOVERY_WINDOW_MS = 2 * 60 * 1000L
        const val KEY_REQUEST_ID = "spotify_telegram_request_id"
    }
}

internal fun hasUnresolvedBotRequest(
    requests: List<SpotifyDownloadRequest>,
    request: SpotifyDownloadRequest,
    botChatId: Long
): Boolean = requests.any {
    it.id != request.id &&
        it.botChatId == botChatId &&
        it.sentMessageId != null &&
        !it.botResponseComplete
}
