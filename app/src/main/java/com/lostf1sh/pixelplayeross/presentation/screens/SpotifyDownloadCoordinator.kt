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
import androidx.work.WorkInfo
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
    val createdAt: Long = System.currentTimeMillis(),
    val workId: String? = null
)

internal data class SpotifyWorkSnapshot(
    val requestId: String,
    val workId: String,
    val state: WorkInfo.State
)

internal data class SpotifyWorkReservation(
    val requestId: String,
    val workId: String,
    val createdAt: Long
)

internal enum class SpotifyEnqueueDecision {
    SCHEDULE,
    DEFER,
    ALREADY_SCHEDULED
}

internal enum class SpotifyRetryResult {
    ACCEPTED_FOR_SCHEDULING,
    REJECTED
}

internal class SpotifyWorkQueueState {
    private val recoveryRetryDelaysMs = longArrayOf(500L, 1_500L, 4_000L)
    private val lock = Any()
    private val reservations = linkedSetOf<SpotifyWorkReservation>()
    private val deferred = linkedMapOf<String, SpotifyWorkReservation>()
    private var recoveryInProgress = false
    private var recoveryRequestedAgain = false
    private var recoveryRetryCount = 0
    private var recoveryRetryExhausted = false

    fun beginRecovery(): Boolean = synchronized(lock) {
        if (recoveryInProgress) {
            recoveryRequestedAgain = true
            false
        } else {
            recoveryInProgress = true
            true
        }
    }

    fun requestEnqueue(reservation: SpotifyWorkReservation): SpotifyEnqueueDecision =
        synchronized(lock) {
            if (reservation in reservations) return@synchronized SpotifyEnqueueDecision.ALREADY_SCHEDULED
            if (deferred[reservation.requestId] == reservation) return@synchronized SpotifyEnqueueDecision.DEFER
            if (recoveryInProgress || reservations.isNotEmpty() || deferred.isNotEmpty()) {
                deferred[reservation.requestId] = reservation
                SpotifyEnqueueDecision.DEFER
            } else {
                reservations += reservation
                SpotifyEnqueueDecision.SCHEDULE
            }
        }

    fun reserveFromRecovery(work: List<SpotifyWorkReservation>) = synchronized(lock) {
        work.forEach { reservation ->
            reservations += reservation
            if (deferred[reservation.requestId] == reservation) deferred.remove(reservation.requestId)
        }
    }

    fun tryReserveRecoveryBatch(work: List<SpotifyWorkReservation>): Boolean = synchronized(lock) {
        if (reservations.isNotEmpty()) return@synchronized false
        val firstWorkTime = work.minOfOrNull(SpotifyWorkReservation::createdAt) ?: return@synchronized true
        if (deferred.values.any { it.createdAt < firstWorkTime }) return@synchronized false
        work.forEach { reservation ->
            reservations += reservation
            if (deferred[reservation.requestId] == reservation) deferred.remove(reservation.requestId)
        }
        true
    }

    fun claimSubmission(
        reservation: SpotifyWorkReservation,
        olderUnscheduledRequestIds: Set<String> = emptySet()
    ): Boolean = synchronized(lock) {
        if (reservations.none { it == reservation }) return@synchronized false
        val hasOlderDeferred = deferred.values.any {
            it.requestId != reservation.requestId && it.createdAt < reservation.createdAt
        }
        if (hasOlderDeferred || olderUnscheduledRequestIds.isNotEmpty()) {
            reservations.remove(reservation)
            deferred[reservation.requestId] = reservation
            false
        } else {
            true
        }
    }

    fun deferFromRecovery(work: List<SpotifyWorkReservation>) = synchronized(lock) {
        work.forEach { deferred[it.requestId] = it }
    }

    fun observe(workInfos: List<SpotifyWorkSnapshot>) = synchronized(lock) {
        val observed = workInfos.mapTo(mutableSetOf()) { it.requestId to it.workId }
        reservations.removeAll { (it.requestId to it.workId) in observed }
        deferred.entries.removeAll { (requestId, reservation) ->
            (requestId to reservation.workId) in observed
        }
    }

    fun completeEnqueue(reservation: SpotifyWorkReservation, succeeded: Boolean) = synchronized(lock) {
        if (!succeeded) reservations -= reservation
    }

    fun discardDeferred(requestId: String) = synchronized(lock) {
        deferred.remove(requestId)
    }

    fun reservationsSnapshot(): Set<SpotifyWorkReservation> =
        synchronized(lock) { reservations.toSet() }

    fun resetRecoveryBackoff() = synchronized(lock) {
        recoveryRetryCount = 0
        recoveryRetryExhausted = false
    }

    fun finishRecovery(succeeded: Boolean): Long? =
        synchronized(lock) {
            recoveryInProgress = false
            if (succeeded) recoveryRequestedAgain = false
            val stillNeedsRecovery = recoveryRequestedAgain || reservations.isNotEmpty() || deferred.isNotEmpty()
            if (!stillNeedsRecovery) {
                recoveryRequestedAgain = false
                recoveryRetryCount = 0
                recoveryRetryExhausted = false
                return@synchronized null
            }
            if (recoveryRetryCount >= recoveryRetryDelaysMs.size) {
                recoveryRequestedAgain = true
                recoveryRetryExhausted = true
                return@synchronized null
            }
            recoveryRetryDelaysMs[recoveryRetryCount++]
        }

    fun recoveryRetryExhausted(): Boolean = synchronized(lock) { recoveryRetryExhausted }

    fun deferredSnapshot(): List<SpotifyWorkReservation> = synchronized(lock) { deferred.values.toList() }
}

internal data class SpotifyWorkRecoveryPlan(
    val requestIdsToEnqueue: List<String>,
    val requestIdsToMarkFailed: Map<String, String?>
)

internal fun prepareSpotifyRetry(request: SpotifyDownloadRequest, workId: String): SpotifyDownloadRequest =
    request.copy(
        status = SpotifyDownloadStatus.WAITING_FOR_BOT,
        expectedTrackCount = null,
        tracks = emptyList(),
        error = "",
        botResponseComplete = false,
        workId = workId
    )

internal fun markSpotifyEnqueueFailure(
    request: SpotifyDownloadRequest,
    workId: String
): SpotifyDownloadRequest =
    if (
        request.workId == workId &&
        request.status != SpotifyDownloadStatus.COMPLETED &&
        request.status != SpotifyDownloadStatus.FAILED
    ) {
        request.copy(status = SpotifyDownloadStatus.FAILED, error = "Could not queue the download.")
    } else {
        request
    }

internal fun spotifyRecoveryWorkId(
    request: SpotifyDownloadRequest,
    matchingWork: List<SpotifyWorkSnapshot>
): String =
    if (
        request.workId == null ||
        matchingWork.any {
            it.state == WorkInfo.State.FAILED || it.state == WorkInfo.State.CANCELLED
        }
    ) {
        UUID.randomUUID().toString()
    } else {
        request.workId
    }

internal fun planSpotifyWorkRecovery(
    requests: List<SpotifyDownloadRequest>,
    workInfos: List<SpotifyWorkSnapshot>,
    reservations: Set<SpotifyWorkReservation>
): SpotifyWorkRecoveryPlan {
    val toEnqueue = mutableListOf<String>()
    val toMarkFailed = linkedMapOf<String, String?>()

    requests.forEach { request ->
        val matchingWork = workInfos.filter {
            it.requestId == request.id && (request.workId == null || it.workId == request.workId)
        }
        when {
            matchingWork.any {
                it.state == WorkInfo.State.ENQUEUED ||
                    it.state == WorkInfo.State.RUNNING ||
                    it.state == WorkInfo.State.BLOCKED
            } -> Unit

            matchingWork.isEmpty() && reservations.any {
                it.requestId == request.id && (request.workId == null || it.workId == request.workId)
            } -> Unit

            matchingWork.any {
                it.state == WorkInfo.State.FAILED || it.state == WorkInfo.State.CANCELLED
            } -> toEnqueue += request.id

            matchingWork.isNotEmpty() && matchingWork.all { it.state == WorkInfo.State.SUCCEEDED } -> {
                toMarkFailed[request.id] = request.workId
            }

            else -> toEnqueue += request.id
        }
    }

    return SpotifyWorkRecoveryPlan(toEnqueue, toMarkFailed)
}

internal object SpotifyDownloadCoordinator {
    private const val PREFERENCES = "spotify_telegram_downloads"
    private const val KEY_ENABLED = "clipboard_detection_enabled"
    private const val KEY_REQUESTS = "requests"
    private const val KEY_SAVED_FILE_IDS = "saved_telegram_file_ids"
    private const val KEY_PENDING_MEDIA_URI_PREFIX = "pending_telegram_media_uri_"
    private const val QUEUE_NAME = "spotify_telegram_download_queue"
    private const val MAX_HISTORY = 100
    private const val RECOVERY_DELAY_ERROR =
        "Queue recovery is delayed. PixelPlayer will check again when it returns to the foreground."
    private val lock = Any()
    private val mutableRequests = MutableStateFlow<List<SpotifyDownloadRequest>>(emptyList())
    private val workQueueState = SpotifyWorkQueueState()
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

    fun requestRetry(context: Context, requestId: String): SpotifyRetryResult {
        initialize(context)
        val workId = UUID.randomUUID().toString()
        val updated = synchronized(lock) {
            val request = mutableRequests.value.firstOrNull { it.id == requestId }
                ?: return SpotifyRetryResult.REJECTED
            if (request.status != SpotifyDownloadStatus.FAILED || request.type == SpotifyLinkType.UNSUPPORTED) {
                return SpotifyRetryResult.REJECTED
            }
            val retry = prepareSpotifyRetry(request, workId)
            try {
                replaceLocked(context.applicationContext, retry, commit = true)
            } catch (error: Exception) {
                mutableRequests.value = mutableRequests.value.map {
                    if (it.id == requestId) request.copy(error = "Could not save retry. Try again.") else it
                }
                Timber.e(error, "Could not persist Spotify download retry")
                return SpotifyRetryResult.REJECTED
            }
            retry
        }
        enqueueWork(context.applicationContext, updated.id, workId)
        return SpotifyRetryResult.ACCEPTED_FOR_SCHEDULING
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

    private fun enqueueWork(
        context: Context,
        requestId: String,
        workId: String = UUID.randomUUID().toString()
    ): Boolean {
        val (reservation, decision) = synchronized(lock) {
            val request = mutableRequests.value.firstOrNull { it.id == requestId } ?: return false
            if (request.status == SpotifyDownloadStatus.COMPLETED ||
                request.status == SpotifyDownloadStatus.FAILED
            ) return false
            if (request.workId != workId) {
                try {
                    replaceLocked(context, request.copy(workId = workId), commit = true)
                } catch (error: Exception) {
                    mutableRequests.value = mutableRequests.value.map {
                        if (it.id == requestId) {
                            it.copy(status = SpotifyDownloadStatus.FAILED, error = "Could not save the download queue state.")
                        } else it
                    }
                    Timber.e(error, "Could not persist Spotify download queue state")
                    return false
                }
            }
            val reservation = SpotifyWorkReservation(requestId, workId, request.createdAt)
            reservation to workQueueState.requestEnqueue(reservation)
        }
        return when (decision) {
            SpotifyEnqueueDecision.SCHEDULE -> {
                updateRequest(context, requestId) { it.copy(error = "") }
                enqueueReservedWork(context, reservation)
            }
            SpotifyEnqueueDecision.DEFER -> {
                updateRequest(context, requestId) {
                    if (it.status == SpotifyDownloadStatus.COMPLETED ||
                        it.status == SpotifyDownloadStatus.FAILED
                    ) {
                        it
                    } else {
                        it.copy(error = "Waiting for the earlier download queue state to recover.")
                    }
                }
                recoverPendingWork(context, resetBackoff = false)
                false
            }
            SpotifyEnqueueDecision.ALREADY_SCHEDULED -> true
        }
    }

    private fun enqueueReservedWork(
        context: Context,
        reservation: SpotifyWorkReservation
    ): Boolean {
        try {
            val work = OneTimeWorkRequestBuilder<SpotifyTelegramDownloadWorker>()
                .setId(UUID.fromString(reservation.workId))
                .setInputData(
                    androidx.work.workDataOf(
                        SpotifyTelegramDownloadWorker.KEY_REQUEST_ID to reservation.requestId
                    )
                )
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            val stillPending = synchronized(lock) {
                mutableRequests.value.any {
                    it.id == reservation.requestId &&
                        it.workId == reservation.workId &&
                        it.status != SpotifyDownloadStatus.COMPLETED &&
                        it.status != SpotifyDownloadStatus.FAILED
                }
            }
            if (!stillPending) {
                workQueueState.completeEnqueue(reservation, succeeded = false)
                recoverPendingWork(context, resetBackoff = false)
                return false
            }
            val operation = WorkManager.getInstance(context)
                .beginUniqueWork(QUEUE_NAME, ExistingWorkPolicy.APPEND_OR_REPLACE, work)
                .enqueue()
            operation.result.addListener({
                val error = runCatching { operation.result.get() }.exceptionOrNull()
                workQueueState.completeEnqueue(reservation, succeeded = error == null)
                error?.let {
                    Timber.e(it, "Could not persist Spotify Telegram download work")
                    updateRequest(context, reservation.requestId) {
                        markSpotifyEnqueueFailure(it, reservation.workId)
                    }
                }
                recoverPendingWork(context, resetBackoff = false)
            }, Executor { command -> command.run() })
            return true
        } catch (error: Exception) {
            workQueueState.completeEnqueue(reservation, succeeded = false)
            Timber.e(error, "Could not queue Spotify Telegram download")
            updateRequest(context, reservation.requestId) {
                markSpotifyEnqueueFailure(it, reservation.workId)
            }
            recoverPendingWork(context, resetBackoff = false)
            return false
        }
    }

    private fun recoverPendingWork(context: Context, resetBackoff: Boolean = true) {
        if (resetBackoff) workQueueState.resetRecoveryBackoff()
        val hasPendingRequests = synchronized(lock) {
            if (!workQueueState.beginRecovery()) return
            mutableRequests.value.any {
                it.status != SpotifyDownloadStatus.COMPLETED &&
                    it.status != SpotifyDownloadStatus.FAILED
            }
        }
        if (!hasPendingRequests) {
            synchronized(lock) {
                mutableRequests.value
                    .filter {
                        it.status == SpotifyDownloadStatus.COMPLETED ||
                            it.status == SpotifyDownloadStatus.FAILED
                    }
                    .forEach { workQueueState.discardDeferred(it.id) }
            }
            if (workQueueState.reservationsSnapshot().isEmpty()) {
                handleRecoveryFollowUp(context, workQueueState.finishRecovery(succeeded = true))
                return
            }
        }

        val workManager = try {
            WorkManager.getInstance(context)
        } catch (error: Exception) {
            handleRecoveryFollowUp(context, workQueueState.finishRecovery(succeeded = false))
            Timber.e(error, "Could not inspect pending Spotify Telegram work")
            return
        }
        val workInfos = try {
            workManager.getWorkInfosForUniqueWork(QUEUE_NAME)
        } catch (error: Exception) {
            handleRecoveryFollowUp(context, workQueueState.finishRecovery(succeeded = false))
            Timber.e(error, "Could not inspect pending Spotify Telegram work")
            return
        }
        try {
            workInfos.addListener({
                var recoverySucceeded = false
                try {
                    val queuedWork: List<WorkInfo> = workInfos.get()
                    // WorkInfo does not expose input Data. The worker UUID is explicitly
                    // set from the persisted request workId when the WorkRequest is built,
                    // so use that stable ID to associate WorkInfo with its request.
                    val requestIdByWorkId = synchronized(lock) {
                        mutableRequests.value.mapNotNull { request ->
                            request.workId?.let { workId -> workId to request.id }
                        }.toMap()
                    }
                    val snapshots = queuedWork.mapNotNull { info ->
                        val workId = info.id.toString()
                        requestIdByWorkId[workId]?.let { requestId ->
                            SpotifyWorkSnapshot(requestId, workId, info.state)
                        }
                    }
                    val (plan, toSchedule) = synchronized(lock) {
                        val currentRequests = mutableRequests.value
                            .filter {
                                it.status != SpotifyDownloadStatus.COMPLETED &&
                                    it.status != SpotifyDownloadStatus.FAILED
                            }
                            .sortedBy(SpotifyDownloadRequest::createdAt)
                        workQueueState.observe(snapshots)
                        val plan = planSpotifyWorkRecovery(
                            currentRequests,
                            snapshots,
                            workQueueState.reservationsSnapshot()
                        )
                        plan.requestIdsToMarkFailed.keys.forEach(workQueueState::discardDeferred)
                        mutableRequests.value
                            .filter {
                                it.status == SpotifyDownloadStatus.COMPLETED ||
                                    it.status == SpotifyDownloadStatus.FAILED
                            }
                            .forEach { workQueueState.discardDeferred(it.id) }

                        val currentById = currentRequests.associateBy(SpotifyDownloadRequest::id)
                        val reservations = plan.requestIdsToEnqueue.mapNotNull { requestId ->
                            val request = currentById[requestId] ?: return@mapNotNull null
                            val matchingWork = snapshots.filter {
                                it.requestId == requestId &&
                                    (request.workId == null || it.workId == request.workId)
                            }
                            val newWorkId = spotifyRecoveryWorkId(request, matchingWork)
                            if (request.workId != newWorkId) {
                                try {
                                    replaceLocked(context, request.copy(workId = newWorkId), commit = true)
                                } catch (error: Exception) {
                                    mutableRequests.value = mutableRequests.value.map {
                                        if (it.id == requestId) {
                                            it.copy(
                                                status = SpotifyDownloadStatus.FAILED,
                                                error = "Could not save the recovery queue state."
                                            )
                                        } else it
                                    }
                                    workQueueState.discardDeferred(requestId)
                                    Timber.e(error, "Could not persist Spotify download recovery state")
                                    return@mapNotNull null
                                }
                            }
                            SpotifyWorkReservation(requestId, newWorkId, request.createdAt)
                        }
                        if (workQueueState.tryReserveRecoveryBatch(reservations)) {
                            plan.requestIdsToMarkFailed.forEach { (requestId, expectedWorkId) ->
                                currentById[requestId]?.let { request ->
                                    if (request.workId == expectedWorkId) workQueueState.discardDeferred(requestId)
                                }
                            }
                            plan to reservations
                        } else {
                            workQueueState.deferFromRecovery(reservations)
                            plan to emptyList()
                        }
                    }

                    plan.requestIdsToMarkFailed.forEach { (requestId, expectedWorkId) ->
                        updateRequest(context, requestId) {
                            if (it.workId != expectedWorkId ||
                                it.status == SpotifyDownloadStatus.COMPLETED ||
                                it.status == SpotifyDownloadStatus.FAILED
                            ) {
                                it
                            } else {
                                it.copy(
                                    status = SpotifyDownloadStatus.FAILED,
                                    error = "Download work finished, but its request status was not saved. Retry to resume safely."
                                )
                            }
                        }
                    }
                    val recoveredRequestIds = synchronized(lock) {
                        mutableRequests.value.filter { request ->
                            request.error == RECOVERY_DELAY_ERROR &&
                                snapshots.any { snapshot ->
                                    snapshot.requestId == request.id &&
                                        (request.workId == null || snapshot.workId == request.workId) &&
                                        snapshot.state in setOf(
                                            WorkInfo.State.ENQUEUED,
                                            WorkInfo.State.RUNNING,
                                            WorkInfo.State.BLOCKED
                                        )
                                }
                        }.map(SpotifyDownloadRequest::id)
                    }
                    recoveredRequestIds.forEach { requestId ->
                        updateRequest(context, requestId) { it.copy(error = "") }
                    }
                    val submittedRequestIds = mutableSetOf<String>()
                    toSchedule.forEach { reservation ->
                        val submitted = synchronized(lock) {
                            val olderUnscheduledRequestIds = mutableRequests.value.filter { request ->
                                request.status != SpotifyDownloadStatus.COMPLETED &&
                                    request.status != SpotifyDownloadStatus.FAILED &&
                                    request.createdAt < reservation.createdAt &&
                                    request.id !in submittedRequestIds &&
                                    snapshots.none { snapshot ->
                                        snapshot.requestId == request.id &&
                                            (request.workId == null || snapshot.workId == request.workId) &&
                                            snapshot.state in setOf(
                                                WorkInfo.State.ENQUEUED,
                                                WorkInfo.State.RUNNING,
                                                WorkInfo.State.BLOCKED
                                            )
                                    }
                            }.mapTo(mutableSetOf(), SpotifyDownloadRequest::id)
                            if (workQueueState.claimSubmission(reservation, olderUnscheduledRequestIds)) {
                                updateRequest(context, reservation.requestId) { it.copy(error = "") }
                                enqueueReservedWork(context, reservation)
                                true
                            } else {
                                false
                            }
                        }
                        if (submitted) {
                            submittedRequestIds += reservation.requestId
                        }
                    }
                    recoverySucceeded = true
                } catch (error: Exception) {
                    Timber.e(error, "Could not restore pending Spotify Telegram work")
                } finally {
                    handleRecoveryFollowUp(context, workQueueState.finishRecovery(recoverySucceeded))
                }
            }, Executor { command -> command.run() })
        } catch (error: Exception) {
            handleRecoveryFollowUp(context, workQueueState.finishRecovery(succeeded = false))
            Timber.e(error, "Could not schedule Spotify Telegram work recovery")
        }
    }

    private fun handleRecoveryFollowUp(context: Context, delayMs: Long?) {
        if (delayMs != null) {
            scheduleRecoveryFollowUp(context, delayMs)
        } else if (workQueueState.recoveryRetryExhausted()) {
            val pendingId = synchronized(lock) {
                mutableRequests.value.firstOrNull {
                    it.status != SpotifyDownloadStatus.COMPLETED &&
                        it.status != SpotifyDownloadStatus.FAILED
                }?.id
            }
            pendingId?.let { requestId ->
                updateRequest(context, requestId) {
                    it.copy(error = RECOVERY_DELAY_ERROR)
                }
            }
        }
    }

    private fun scheduleRecoveryFollowUp(context: Context, delayMs: Long) {
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            recoverPendingWork(context, resetBackoff = false)
        }, delayMs)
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

    private fun replaceLocked(
        context: Context,
        updated: SpotifyDownloadRequest,
        commit: Boolean = false
    ) {
        val previous = mutableRequests.value
        mutableRequests.value = previous.map { if (it.id == updated.id) updated else it }
        try {
            persistLocked(context, commit)
        } catch (error: Exception) {
            mutableRequests.value = previous
            throw error
        }
    }

    private fun persistLocked(context: Context, commit: Boolean = false) {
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
                    .put("workId", request.workId ?: JSONObject.NULL)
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
        val editor = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit().putString(KEY_REQUESTS, array.toString())
        if (commit) {
            if (!editor.commit()) throw IllegalStateException("Could not save Spotify download state.")
        } else {
            editor.apply()
        }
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
                    createdAt = json.optLong("createdAt"),
                    workId = json.opt("workId")
                        ?.takeIf { it != JSONObject.NULL }
                        ?.toString()
                        ?.takeIf(String::isNotBlank)
                )
            }
        }.onFailure { Timber.e(it, "Could not restore Spotify download history") }.getOrDefault(emptyList())
    }
}
