package com.lostf1sh.pixelplayeross.presentation.screens

import android.content.ClipboardManager
import android.content.Context
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

internal enum class SpotifyDownloadStatus {
    WAITING_FOR_BOT,
    PROCESSING,
    DOWNLOADING,
    COMPLETED,
    FAILED
}

internal data class SpotifyTrackProgress(
    val messageId: Long,
    val fileId: Int,
    val title: String,
    val artist: String,
    val downloadedBytes: Long = 0,
    val totalBytes: Long = 0,
    val completed: Boolean = false
)

internal data class SpotifyDownloadRequest(
    val id: String,
    val url: String,
    val type: SpotifyLinkType,
    val status: SpotifyDownloadStatus = SpotifyDownloadStatus.WAITING_FOR_BOT,
    val expectedTrackCount: Int? = null,
    val tracks: List<SpotifyTrackProgress> = emptyList(),
    val error: String = "",
    val botChatId: Long? = null,
    val sentMessageId: Long? = null,
    val botResponseComplete: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

internal object SpotifyDownloadCoordinator {
    private const val PREFERENCES = "spotify_telegram_downloads"
    private const val KEY_ENABLED = "clipboard_detection_enabled"
    private const val KEY_REQUESTS = "requests"
    private const val KEY_SAVED_FILE_IDS = "saved_telegram_file_ids"
    private const val KEY_PENDING_MEDIA_URI_PREFIX = "pending_telegram_media_uri_"
    private const val QUEUE_NAME = "spotify_telegram_download_queue"
    private const val MAX_HISTORY = 100
    private val lock = Any()
    private val mutableRequests = MutableStateFlow<List<SpotifyDownloadRequest>>(emptyList())
    private val enqueuedThisProcess = mutableSetOf<String>()
    private var recoveryScheduled = false
    val requests: StateFlow<List<SpotifyDownloadRequest>> = mutableRequests.asStateFlow()
    private val mutableAutomaticEnabled = MutableStateFlow(false)
    val automaticEnabled: StateFlow<Boolean> = mutableAutomaticEnabled.asStateFlow()
    @Volatile private var appContext: Context? = null
    @Volatile private var clipboardManager: ClipboardManager? = null
    private var clipboardListener: ClipboardManager.OnPrimaryClipChangedListener? = null

    fun initialize(context: Context) {
        val initialized = synchronized(lock) {
            val app = context.applicationContext
            if (appContext === app) return@synchronized false
            appContext = app
            val preferences = app.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            mutableAutomaticEnabled.value = preferences.getBoolean(KEY_ENABLED, false)
            mutableRequests.value = decodeRequests(preferences.getString(KEY_REQUESTS, null))
            true
        }
        if (initialized) recoverPendingWork(context.applicationContext)
    }

    fun setAutomaticEnabled(context: Context, enabled: Boolean) {
        initialize(context)
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
        mutableAutomaticEnabled.value = enabled
        if (enabled) {
            onAppForeground(context)
        } else {
            stopClipboardWatching()
        }
    }

    fun onAppForeground(context: Context) {
        initialize(context)
        recoverPendingWork(context.applicationContext)
        if (!mutableAutomaticEnabled.value ||
            !ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) return
        synchronized(lock) {
            if (clipboardListener != null) {
                inspectClipboard()
                return
            }
            val manager = context.applicationContext.getSystemService(ClipboardManager::class.java) ?: return
            val listener = ClipboardManager.OnPrimaryClipChangedListener { inspectClipboard() }
            clipboardManager = manager
            clipboardListener = listener
            manager.addPrimaryClipChangedListener(listener)
        }
        inspectClipboard()
    }

    fun onAppBackground() = stopClipboardWatching()

    fun enqueueLink(context: Context, parsed: SpotifyLink): Boolean {
        initialize(context)
        if (parsed.type == SpotifyLinkType.UNSUPPORTED) return false
        val request = synchronized(lock) {
            if (mutableRequests.value.any { it.url == parsed.url }) return false
            SpotifyDownloadRequest(
                id = UUID.randomUUID().toString(),
                url = parsed.url,
                type = parsed.type
            ).also { current ->
                val latest = listOf(current) + mutableRequests.value
                val active = latest.filter {
                    it.status != SpotifyDownloadStatus.COMPLETED && it.status != SpotifyDownloadStatus.FAILED
                }
                val terminal = latest.filter {
                    it.status == SpotifyDownloadStatus.COMPLETED || it.status == SpotifyDownloadStatus.FAILED
                }.take((MAX_HISTORY - active.size).coerceAtLeast(0))
                mutableRequests.value = active + terminal
                persistLocked(context.applicationContext)
            }
        }
        enqueueWork(context.applicationContext, request.id)
        return true
    }

    fun recordUnsupportedLink(context: Context, value: String) {
        initialize(context)
        val url = canonicalSpotifyUrl(value) ?: return
        synchronized(lock) {
            if (mutableRequests.value.any { it.url == url }) return
            val request = SpotifyDownloadRequest(
                id = UUID.randomUUID().toString(),
                url = url,
                type = SpotifyLinkType.UNSUPPORTED,
                status = SpotifyDownloadStatus.FAILED,
                error = "This Spotify link type is not supported automatically. Track and album URLs are supported."
            )
            val active = mutableRequests.value.filter {
                it.status != SpotifyDownloadStatus.COMPLETED && it.status != SpotifyDownloadStatus.FAILED
            }
            val terminal = (listOf(request) + mutableRequests.value.filter {
                it.status == SpotifyDownloadStatus.COMPLETED || it.status == SpotifyDownloadStatus.FAILED
            }).take((MAX_HISTORY - active.size).coerceAtLeast(0))
            mutableRequests.value = active + terminal
            persistLocked(context.applicationContext)
        }
    }

    fun retry(context: Context, requestId: String): Boolean {
        initialize(context)
        val updated = synchronized(lock) {
            val request = mutableRequests.value.firstOrNull { it.id == requestId } ?: return false
            if (request.status != SpotifyDownloadStatus.FAILED || request.type == SpotifyLinkType.UNSUPPORTED) return false
            request.copy(
                status = SpotifyDownloadStatus.WAITING_FOR_BOT,
                expectedTrackCount = null,
                tracks = emptyList(),
                error = "",
                botResponseComplete = false
            ).also { replaceLocked(context.applicationContext, it) }
        }
        enqueueWork(context.applicationContext, updated.id)
        return true
    }

    fun updateRequest(context: Context, requestId: String, transform: (SpotifyDownloadRequest) -> SpotifyDownloadRequest) {
        initialize(context)
        synchronized(lock) {
            val current = mutableRequests.value.firstOrNull { it.id == requestId } ?: return
            replaceLocked(context.applicationContext, transform(current))
        }
    }

    fun isFileSaved(context: Context, fileId: Int): Boolean =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getStringSet(KEY_SAVED_FILE_IDS, emptySet())
            ?.contains(fileId.toString()) == true

    fun pendingMediaStoreUri(context: Context, fileId: Int): String? =
        context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getString("$KEY_PENDING_MEDIA_URI_PREFIX$fileId", null)

    fun recordPendingMediaStoreUri(context: Context, fileId: Int, uri: String) {
        val saved = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putString("$KEY_PENDING_MEDIA_URI_PREFIX$fileId", uri)
            .commit()
        if (!saved) throw IllegalStateException("PixelPlayer couldn't persist the Music save checkpoint.")
    }

    fun clearPendingMediaStoreUri(context: Context, fileId: Int) {
        val saved = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .remove("$KEY_PENDING_MEDIA_URI_PREFIX$fileId")
            .commit()
        if (!saved) throw IllegalStateException("PixelPlayer couldn't clear the Music save checkpoint.")
    }

    fun markFileSaved(context: Context, fileId: Int) {
        val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val saved = preferences.getStringSet(KEY_SAVED_FILE_IDS, emptySet()).orEmpty().toMutableSet()
        saved += fileId.toString()
        val committed = preferences.edit()
            .putStringSet(KEY_SAVED_FILE_IDS, saved)
            .remove("$KEY_PENDING_MEDIA_URI_PREFIX$fileId")
            .commit()
        if (!committed) throw IllegalStateException("PixelPlayer couldn't persist the completed Music save.")
    }

    fun updateTrack(
        context: Context,
        requestId: String,
        track: SpotifyTrackProgress
    ) = updateRequest(context, requestId) { request ->
        val previous = request.tracks.indexOfFirst { it.messageId == track.messageId }
        val tracks = request.tracks.toMutableList()
        if (previous >= 0) tracks[previous] = track else tracks += track
        request.copy(status = SpotifyDownloadStatus.DOWNLOADING, tracks = tracks)
    }

    private fun enqueueWork(context: Context, requestId: String) {
        val work = OneTimeWorkRequestBuilder<SpotifyTelegramDownloadWorker>()
            .setInputData(androidx.work.workDataOf(SpotifyTelegramDownloadWorker.KEY_REQUEST_ID to requestId))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        try {
            synchronized(lock) { enqueuedThisProcess += requestId }
            val operation = WorkManager.getInstance(context)
                .beginUniqueWork(QUEUE_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, work)
                .enqueue()
            operation.result.addListener({
                runCatching { operation.result.get() }.exceptionOrNull()?.let { error ->
                    synchronized(lock) { enqueuedThisProcess -= requestId }
                    Timber.e(error, "Could not persist Spotify Telegram download work")
                    updateRequest(context, requestId) {
                        it.copy(status = SpotifyDownloadStatus.FAILED, error = "Could not queue the download.")
                    }
                }
            }, Executor { command -> command.run() })
        } catch (error: Exception) {
            synchronized(lock) { enqueuedThisProcess -= requestId }
            Timber.e(error, "Could not queue Spotify Telegram download")
            updateRequest(context, requestId) {
                it.copy(status = SpotifyDownloadStatus.FAILED, error = "Could not queue the download.")
            }
        }
    }

    private fun recoverPendingWork(context: Context) {
        val candidates = synchronized(lock) {
            if (recoveryScheduled) return
            recoveryScheduled = true
            mutableRequests.value
                .filter {
                    it.status != SpotifyDownloadStatus.COMPLETED &&
                        it.status != SpotifyDownloadStatus.FAILED
                }
                .sortedBy(SpotifyDownloadRequest::createdAt)
        }
        if (candidates.isEmpty()) {
            synchronized(lock) { recoveryScheduled = false }
            return
        }

        val workManager = try {
            WorkManager.getInstance(context)
        } catch (error: Exception) {
            synchronized(lock) { recoveryScheduled = false }
            Timber.e(error, "Could not inspect pending Spotify Telegram work")
            return
        }
        val workInfos = try {
            workManager.getWorkInfosForUniqueWork(QUEUE_NAME)
        } catch (error: Exception) {
            synchronized(lock) { recoveryScheduled = false }
            Timber.e(error, "Could not inspect pending Spotify Telegram work")
            return
        }
        workInfos.addListener({
            try {
                val scheduledIds = workInfos.get()
                    .filter {
                        it.state == androidx.work.WorkInfo.State.ENQUEUED ||
                            it.state == androidx.work.WorkInfo.State.RUNNING ||
                            it.state == androidx.work.WorkInfo.State.BLOCKED
                    }
                    .mapNotNull { it.inputData.getString(SpotifyTelegramDownloadWorker.KEY_REQUEST_ID) }
                    .toSet()
                val currentRequests = synchronized(lock) {
                    mutableRequests.value.associateBy(SpotifyDownloadRequest::id)
                }
                val missing = candidates.filter { request ->
                    val current = currentRequests[request.id]
                    current != null &&
                        current.status != SpotifyDownloadStatus.COMPLETED &&
                        current.status != SpotifyDownloadStatus.FAILED &&
                        request.id !in scheduledIds &&
                        synchronized(lock) { request.id !in enqueuedThisProcess }
                }
                missing.forEach { enqueueWork(context, it.id) }
            } catch (error: Exception) {
                Timber.e(error, "Could not restore pending Spotify Telegram work")
            } finally {
                synchronized(lock) { recoveryScheduled = false }
            }
        }, Executor { command -> command.run() })
    }

    private fun inspectClipboard() {
        if (!mutableAutomaticEnabled.value ||
            !ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
        ) return
        val manager = clipboardManager ?: return
        val text = try {
            if (!manager.hasPrimaryClip()) return
            manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text
                ?.toString()
        } catch (error: SecurityException) {
            Timber.w(error, "Android denied foreground clipboard access")
            return
        } ?: return
        val context = appContext ?: return
        val parsed = parseSupportedSpotifyLink(text)
        if (parsed != null) {
            enqueueLink(context, parsed)
        } else {
            recordUnsupportedLink(context, text)
        }
    }

    private fun stopClipboardWatching() {
        synchronized(lock) {
            clipboardListener?.let { listener ->
                clipboardManager?.removePrimaryClipChangedListener(listener)
            }
            clipboardListener = null
            clipboardManager = null
        }
    }

    private fun replaceLocked(context: Context, updated: SpotifyDownloadRequest) {
        mutableRequests.value = mutableRequests.value.map { if (it.id == updated.id) updated else it }
        persistLocked(context)
    }

    private fun persistLocked(context: Context) {
        val array = JSONArray()
        mutableRequests.value.forEach { request ->
            array.put(
                JSONObject()
                    .put("id", request.id)
                    .put("url", request.url)
                    .put("type", request.type.name)
                    .put("status", request.status.name)
                    .put("expectedTrackCount", request.expectedTrackCount ?: JSONObject.NULL)
                    .put("error", request.error)
                    .put("botChatId", request.botChatId ?: JSONObject.NULL)
                    .put("sentMessageId", request.sentMessageId ?: JSONObject.NULL)
                    .put("botResponseComplete", request.botResponseComplete)
                    .put("createdAt", request.createdAt)
                    .put("tracks", JSONArray().apply {
                        request.tracks.forEach { track ->
                            put(
                                JSONObject()
                                .put("messageId", track.messageId)
                                    .put("fileId", track.fileId)
                                    .put("title", track.title)
                                    .put("artist", track.artist)
                                    .put("downloadedBytes", track.downloadedBytes)
                                    .put("totalBytes", track.totalBytes)
                                    .put("completed", track.completed)
                            )
                        }
                    })
            )
        }
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().putString(KEY_REQUESTS, array.toString()).apply()
    }

    private fun decodeRequests(encoded: String?): List<SpotifyDownloadRequest> {
        if (encoded.isNullOrBlank()) return emptyList()
        return runCatching {
            val array = JSONArray(encoded)
            (0 until array.length()).mapNotNull { index ->
                val json = array.optJSONObject(index) ?: return@mapNotNull null
                val tracks = json.optJSONArray("tracks") ?: JSONArray()
                SpotifyDownloadRequest(
                    id = json.getString("id"),
                    url = json.getString("url"),
                    type = SpotifyLinkType.valueOf(json.getString("type")),
                    status = SpotifyDownloadStatus.valueOf(json.getString("status")),
                    expectedTrackCount = json.optInt("expectedTrackCount").takeIf { it > 0 },
                    tracks = (0 until tracks.length()).mapNotNull { trackIndex ->
                        tracks.optJSONObject(trackIndex)?.let { track ->
                            SpotifyTrackProgress(
                                messageId = track.getLong("messageId"),
                                fileId = track.getInt("fileId"),
                                title = track.optString("title"),
                                artist = track.optString("artist"),
                                downloadedBytes = track.optLong("downloadedBytes"),
                                totalBytes = track.optLong("totalBytes"),
                                completed = track.optBoolean("completed")
                            )
                        }
                    },
                    error = json.optString("error"),
                    botChatId = json.optLong("botChatId").takeIf { it != 0L },
                    sentMessageId = json.optLong("sentMessageId").takeIf { it != 0L },
                    botResponseComplete = json.optBoolean("botResponseComplete"),
                    createdAt = json.optLong("createdAt")
                )
            }
        }.onFailure { Timber.e(it, "Could not restore Spotify download history") }.getOrDefault(emptyList())
    }
}
