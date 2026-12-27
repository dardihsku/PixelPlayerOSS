package com.lostf1sh.pixelplayeross.presentation.screens

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class SpotifyLinkParserTest {
    @Test
    fun `accepts track and album links and removes sharing parameters`() {
        val track = parseSupportedSpotifyLink(
            "https://open.spotify.com/intl-us/track/0123456789012345678901?si=share"
        )
        val album = parseSupportedSpotifyLink(
            "https://open.spotify.com/album/0123456789012345678901#preview"
        )

        assertThat(track?.type).isEqualTo(SpotifyLinkType.TRACK)
        assertThat(track?.url).isEqualTo("https://open.spotify.com/track/0123456789012345678901")
        assertThat(album?.type).isEqualTo(SpotifyLinkType.ALBUM)
        assertThat(album?.url).isEqualTo("https://open.spotify.com/album/0123456789012345678901")
    }

    @Test
    fun `rejects unrelated hosts types and malformed IDs`() {
        assertThat(parseSupportedSpotifyLink("https://open.spotify.com/playlist/0123456789012345678901")).isNull()
        assertThat(parseSupportedSpotifyLink("https://spotify.com/track/0123456789012345678901")).isNull()
        assertThat(parseSupportedSpotifyLink("https://open.spotify.com.evil.example/track/0123456789012345678901")).isNull()
        assertThat(parseSupportedSpotifyLink("http://open.spotify.com/track/0123456789012345678901")).isNull()
        assertThat(parseSupportedSpotifyLink("https://open.spotify.com/track/not-a-spotify-id")).isNull()
    }

    @Test
    fun `recognizes Spotify short links for an explicit unsupported-type message`() {
        assertThat(canonicalSpotifyUrl("https://spotify.link/abc123?si=share"))
            .isEqualTo("https://spotify.link/abc123")
        assertThat(canonicalSpotifyUrl("https://example.com/spotify/track/0123456789012345678901"))
            .isNull()
    }
}
