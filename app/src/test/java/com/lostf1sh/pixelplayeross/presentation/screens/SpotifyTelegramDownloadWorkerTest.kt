package com.lostf1sh.pixelplayeross.presentation.screens

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SpotifyTelegramDownloadWorkerTest {
    @Test
    fun `an unresolved bot response blocks other requests in that chat`() {
        val unresolved = SpotifyDownloadRequest(
            id = "unresolved",
            url = "https://open.spotify.com/track/0123456789012345678901",
            type = SpotifyLinkType.TRACK,
            botChatId = 10,
            sentMessageId = 20,
            createdAt = 300
        )
        val current = SpotifyDownloadRequest(
            id = "current",
            url = "https://open.spotify.com/track/1123456789012345678901",
            type = SpotifyLinkType.TRACK,
            createdAt = 200
        )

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
}
