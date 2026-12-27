package com.lostf1sh.pixelplayeross.presentation.screens

import androidx.work.WorkInfo
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class SpotifyTelegramDownloadWorkerTest {
    @Test
    fun `an unresolved bot response blocks other requests in that chat`() {
        val unresolved = request("unresolved", createdAt = 300).copy(
            botChatId = 10,
            sentMessageId = 20
        )
        val current = request("current", createdAt = 200)

        assertThat(hasUnresolvedBotRequest(listOf(current, unresolved), current, 10)).isTrue()
        assertThat(hasUnresolvedBotRequest(listOf(current, unresolved), current, 11)).isFalse()
        assertThat(
            hasUnresolvedBotRequest(
                listOf(current, unresolved.copy(botResponseComplete = true)),
                current,
                10
            )
        ).isFalse()
    }

    @Test
    fun `active work states prevent duplicate recovery`() {
        listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING, WorkInfo.State.BLOCKED).forEach { state ->
            val request = request()
            val plan = recoveryPlan(request, listOf(work(request, state)))

            assertThat(plan.requestIdsToEnqueue).isEmpty()
            assertThat(plan.requestIdsToMarkFailed).isEmpty()
        }
    }

    @Test
    fun `failed or cancelled work is queued again with a new work id`() {
        listOf(WorkInfo.State.FAILED, WorkInfo.State.CANCELLED).forEach { state ->
            val request = request()
            val plan = recoveryPlan(request, listOf(work(request, state)))

            assertThat(plan.requestIdsToEnqueue).containsExactly(request.id)
            assertThat(plan.requestIdsToMarkFailed).isEmpty()
            assertThat(spotifyRecoveryWorkId(request, listOf(work(request, state))))
                .isNotEqualTo(request.workId)
        }
    }

    @Test
    fun `succeeded work with a persisted pending request is surfaced instead of rerun`() {
        val request = request()
        val plan = recoveryPlan(request, listOf(work(request, WorkInfo.State.SUCCEEDED)))

        assertThat(plan.requestIdsToEnqueue).isEmpty()
        assertThat(plan.requestIdsToMarkFailed).containsExactly(request.id, request.workId)
    }

    @Test
    fun `stale empty snapshot does not clear a reservation and later exact observation does`() {
        val request = request()
        val reservation = reservation(request)
        val state = SpotifyWorkQueueState()
        assertThat(state.requestEnqueue(reservation)).isEqualTo(SpotifyEnqueueDecision.SCHEDULE)

        state.observe(emptyList())
        val stalePlan = recoveryPlan(request, emptyList(), state.reservationsSnapshot())
        assertThat(stalePlan.requestIdsToEnqueue).isEmpty()
        assertThat(state.reservationsSnapshot()).containsExactly(reservation)

        state.observe(listOf(work(request, WorkInfo.State.ENQUEUED)))
        assertThat(state.reservationsSnapshot()).isEmpty()
        assertThat(recoveryPlan(request, listOf(work(request, WorkInfo.State.ENQUEUED))).requestIdsToEnqueue)
            .isEmpty()
    }

    @Test
    fun `concurrent recovery attempts request one follow up instead of overlapping`() {
        val state = SpotifyWorkQueueState()
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val recoveryCount = AtomicInteger()
        val workers = List(2) {
            Thread {
                ready.countDown()
                start.await()
                if (state.beginRecovery()) recoveryCount.incrementAndGet()
            }
        }

        workers.forEach(Thread::start)
        ready.await()
        start.countDown()
        workers.forEach(Thread::join)

        assertThat(recoveryCount.get()).isEqualTo(1)
        assertThat(state.finishRecovery(succeeded = true)).isNull()
    }

    @Test
    fun `recovery requested during a failed query is retried and request is not discarded`() {
        val state = SpotifyWorkQueueState()
        assertThat(state.beginRecovery()).isTrue()
        assertThat(state.beginRecovery()).isFalse()

        assertThat(state.finishRecovery(succeeded = false)).isEqualTo(500L)
        assertThat(state.beginRecovery()).isTrue()
        assertThat(state.finishRecovery(succeeded = true)).isNull()
    }

    @Test
    fun `stale empty snapshot keeps reservation until a later exact id query`() {
        val state = SpotifyWorkQueueState()
        val reservation = SpotifyWorkReservation("request", "work-uuid", 1)
        assertThat(state.requestEnqueue(reservation)).isEqualTo(SpotifyEnqueueDecision.SCHEDULE)

        assertThat(state.beginRecovery()).isTrue()
        state.observe(emptyList())
        assertThat(state.reservationsSnapshot()).containsExactly(reservation)
        assertThat(state.finishRecovery(succeeded = true)).isEqualTo(500L)

        assertThat(state.beginRecovery()).isTrue()
        state.observe(listOf(SpotifyWorkSnapshot("request", "work-uuid", WorkInfo.State.ENQUEUED)))
        assertThat(state.reservationsSnapshot()).isEmpty()
        assertThat(state.finishRecovery(succeeded = true)).isNull()
    }

    @Test
    fun `recovery retry backoff is bounded and foreground can restart it`() {
        val state = SpotifyWorkQueueState()
        val reservation = SpotifyWorkReservation("request", "work-uuid", 1)
        state.requestEnqueue(reservation)

        val delays = mutableListOf<Long?>()
        repeat(4) {
            assertThat(state.beginRecovery()).isTrue()
            delays += state.finishRecovery(succeeded = false)
        }
        assertThat(delays).containsExactly(500L, 1_500L, 4_000L, null).inOrder()
        assertThat(state.recoveryRetryExhausted()).isTrue()

        state.resetRecoveryBackoff()
        assertThat(state.recoveryRetryExhausted()).isFalse()
        assertThat(state.beginRecovery()).isTrue()
        assertThat(state.finishRecovery(succeeded = false)).isEqualTo(500L)
    }

    @Test
    fun `retry during an existing reservation is deferred then recovered`() {
        val original = request().copy(status = SpotifyDownloadStatus.FAILED)
        val retry = prepareSpotifyRetry(original, "retry-work")
        val oldReservation = reservation(original)
        val retryReservation = reservation(retry)
        val state = SpotifyWorkQueueState()

        assertThat(state.requestEnqueue(oldReservation)).isEqualTo(SpotifyEnqueueDecision.SCHEDULE)
        assertThat(state.requestEnqueue(retryReservation)).isEqualTo(SpotifyEnqueueDecision.DEFER)
        assertThat(state.deferredSnapshot()).containsExactly(retryReservation)

        val oldWork = work(original, WorkInfo.State.FAILED)
        state.observe(listOf(oldWork))
        val plan = recoveryPlan(retry, listOf(oldWork), state.reservationsSnapshot())
        assertThat(plan.requestIdsToEnqueue).containsExactly(retry.id)
        state.reserveFromRecovery(listOf(retryReservation))
        assertThat(state.deferredSnapshot()).isEmpty()
        assertThat(state.reservationsSnapshot()).containsExactly(retryReservation)
    }

    @Test
    fun `older retry arriving during recovery submission keeps newer batch deferred`() {
        val olderFailed = request("older", createdAt = 1).copy(status = SpotifyDownloadStatus.FAILED)
        val newer = request("newer", createdAt = 2)
        val state = SpotifyWorkQueueState()
        assertThat(state.beginRecovery()).isTrue()

        val olderRetry = prepareSpotifyRetry(olderFailed, "older-retry-work")
        val newerReservation = reservation(newer)
        assertThat(state.requestEnqueue(reservation(olderRetry))).isEqualTo(SpotifyEnqueueDecision.DEFER)
        assertThat(state.tryReserveRecoveryBatch(listOf(newerReservation))).isFalse()
        assertThat(state.reservationsSnapshot()).isEmpty()

        state.finishRecovery(succeeded = true)
        assertThat(state.beginRecovery()).isTrue()
        assertThat(state.tryReserveRecoveryBatch(listOf(reservation(olderRetry), newerReservation))).isTrue()
        assertThat(state.reservationsSnapshot().map(SpotifyWorkReservation::requestId))
            .containsExactly("older", "newer").inOrder()
    }

    @Test
    fun `older retry recorded after batch reservation prevents newer submission`() {
        val olderFailed = request("older", createdAt = 1).copy(status = SpotifyDownloadStatus.FAILED)
        val newer = request("newer", createdAt = 2)
        val olderRetry = prepareSpotifyRetry(olderFailed, "older-retry-work")
        val newerReservation = reservation(newer)
        val state = SpotifyWorkQueueState()

        assertThat(state.tryReserveRecoveryBatch(listOf(newerReservation))).isTrue()
        assertThat(state.requestEnqueue(reservation(olderRetry))).isEqualTo(SpotifyEnqueueDecision.DEFER)
        assertThat(state.claimSubmission(newerReservation)).isFalse()
        assertThat(state.reservationsSnapshot()).isEmpty()
        assertThat(state.deferredSnapshot().map(SpotifyWorkReservation::requestId))
            .containsExactly("older", "newer").inOrder()
    }

    @Test
    fun `persisted older retry is checked atomically before a newer reservation is submitted`() {
        val newerReservation = reservation(request("newer", createdAt = 2))
        val state = SpotifyWorkQueueState()
        assertThat(state.tryReserveRecoveryBatch(listOf(newerReservation))).isTrue()

        assertThat(state.claimSubmission(newerReservation, setOf("older-retry"))).isFalse()
        assertThat(state.reservationsSnapshot()).isEmpty()
        assertThat(state.deferredSnapshot()).containsExactly(newerReservation)
    }

    @Test
    fun `asynchronous enqueue failure does not turn accepted retry into confirmed scheduling`() {
        val failed = request().copy(status = SpotifyDownloadStatus.FAILED)
        val retry = prepareSpotifyRetry(failed, "retry-work")
        val reservation = reservation(retry)
        val state = SpotifyWorkQueueState()
        assertThat(state.requestEnqueue(reservation)).isEqualTo(SpotifyEnqueueDecision.SCHEDULE)

        val returnedResult = SpotifyRetryResult.ACCEPTED_FOR_SCHEDULING
        state.completeEnqueue(reservation, succeeded = false)
        val afterFailure = markSpotifyEnqueueFailure(retry, reservation.workId)

        assertThat(returnedResult).isEqualTo(SpotifyRetryResult.ACCEPTED_FOR_SCHEDULING)
        assertThat(state.reservationsSnapshot()).isEmpty()
        assertThat(afterFailure.status).isEqualTo(SpotifyDownloadStatus.FAILED)
        assertThat(afterFailure.error).isNotNull()
        assertThat(afterFailure.error.orEmpty()).isNotEmpty()
    }

    @Test
    fun `retry intent without an in process reservation is recoverable without losing bot message reference`() {
        val failed = request().copy(
            status = SpotifyDownloadStatus.FAILED,
            botChatId = 42,
            sentMessageId = 73
        )
        val persistedRetry = prepareSpotifyRetry(failed, "new-retry-work")

        assertThat(persistedRetry.botChatId).isEqualTo(42)
        assertThat(persistedRetry.sentMessageId).isEqualTo(73)
        assertThat(
            recoveryPlan(persistedRetry, emptyList(), SpotifyWorkQueueState().reservationsSnapshot())
                .requestIdsToEnqueue
        ).containsExactly(persistedRetry.id)
        assertThat(spotifyRecoveryWorkId(persistedRetry, emptyList())).isEqualTo(persistedRetry.workId)
        assertThat(SpotifyWorkQueueState().requestEnqueue(reservation(persistedRetry)))
            .isEqualTo(SpotifyEnqueueDecision.SCHEDULE)
    }

    @Test
    fun `older missing work stays ahead of newly submitted work`() {
        val older = request("older", createdAt = 1)
        val newer = request("newer", createdAt = 2)
        val oldReservation = reservation(older)
        val newReservation = reservation(newer)
        val state = SpotifyWorkQueueState()
        assertThat(state.requestEnqueue(oldReservation)).isEqualTo(SpotifyEnqueueDecision.SCHEDULE)
        assertThat(state.requestEnqueue(newReservation)).isEqualTo(SpotifyEnqueueDecision.DEFER)

        val blockedPlan = recoveryPlan(listOf(older, newer), emptyList(), state.reservationsSnapshot())
        assertThat(blockedPlan.requestIdsToEnqueue).containsExactly(newer.id)
        assertThat(state.reservationsSnapshot()).containsExactly(oldReservation)
        assertThat(state.deferredSnapshot()).containsExactly(newReservation)

        val olderObserved = work(older, WorkInfo.State.ENQUEUED)
        state.observe(listOf(olderObserved))
        val nextPlan = recoveryPlan(listOf(older, newer), listOf(olderObserved), state.reservationsSnapshot())
        assertThat(nextPlan.requestIdsToEnqueue).containsExactly(newer.id)
    }

    @Test
    fun `legacy request without work id remains recoverable and recognizes active work`() {
        val legacy = request().copy(workId = null)

        assertThat(recoveryPlan(legacy, emptyList()).requestIdsToEnqueue).containsExactly(legacy.id)
        assertThat(
            recoveryPlan(legacy, listOf(work(legacy, WorkInfo.State.RUNNING, "legacy-work"))).requestIdsToEnqueue
        ).isEmpty()
    }

    @Test
    fun `retry preserves sent message id and creates a fresh work id`() {
        val failed = request().copy(
            status = SpotifyDownloadStatus.FAILED,
            botChatId = 123,
            sentMessageId = 456
        )
        val retry = prepareSpotifyRetry(failed, "fresh-work")

        assertThat(retry.workId).isEqualTo("fresh-work")
        assertThat(retry.workId).isNotEqualTo(failed.workId)
        assertThat(retry.botChatId).isEqualTo(failed.botChatId)
        assertThat(retry.sentMessageId).isEqualTo(failed.sentMessageId)
        assertThat(retry.url).isEqualTo(failed.url)
    }

    private fun request(
        id: String = "spotify-request",
        createdAt: Long = 1,
        workId: String? = "current-work"
    ) = SpotifyDownloadRequest(
        id = id,
        url = "https://open.spotify.com/track/0123456789012345678901",
        type = SpotifyLinkType.TRACK,
        createdAt = createdAt,
        workId = workId
    )

    private fun reservation(request: SpotifyDownloadRequest) = SpotifyWorkReservation(
        requestId = request.id,
        workId = request.workId ?: "legacy-work",
        createdAt = request.createdAt
    )

    private fun work(
        request: SpotifyDownloadRequest,
        state: WorkInfo.State,
        workId: String = request.workId ?: "legacy-work"
    ) = SpotifyWorkSnapshot(request.id, workId, state)

    private fun recoveryPlan(
        request: SpotifyDownloadRequest,
        workInfos: List<SpotifyWorkSnapshot>,
        reservations: Set<SpotifyWorkReservation> = emptySet()
    ) = recoveryPlan(listOf(request), workInfos, reservations)

    private fun recoveryPlan(
        requests: List<SpotifyDownloadRequest>,
        workInfos: List<SpotifyWorkSnapshot>,
        reservations: Set<SpotifyWorkReservation> = emptySet()
    ) = planSpotifyWorkRecovery(requests, workInfos, reservations)
}
