package com.lostf1sh.pixelplayeross.presentation.screens

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

class TelegramWebDownloadCoordinatorTest {
    @Test
    fun `sanitizes path components and invalid filename characters`() {
        val result = sanitizeTelegramAudioName("../My:Song?.mp3", "audio/mpeg")

        assertThat(result).isEqualTo("My_Song_.mp3")
        assertThat(result).doesNotContain("/")
        assertThat(result).doesNotContain("\\")
    }

    @Test
    fun `adds an audio extension when Telegram omits one`() {
        assertThat(sanitizeTelegramAudioName("Night Drive", "audio/flac"))
            .isEqualTo("Night Drive.flac")
    }

    @Test
    fun `uses a safe fallback for a blank filename`() {
        assertThat(sanitizeTelegramAudioName("...", "audio/ogg"))
            .isEqualTo("Telegram audio.ogg")
    }
}
