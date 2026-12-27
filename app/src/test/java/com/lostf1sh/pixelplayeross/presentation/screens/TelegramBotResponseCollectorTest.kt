package com.lostf1sh.pixelplayeross.presentation.screens

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class TelegramBotResponseCollectorTest {
    @Test
    fun `single track accepts only new audio from the configured bot chat`() {
        val collector = TelegramBotResponseCollector(
            chatId = 100,
            botUserId = 200,
            requestMessageId = 20,
            requestType = SpotifyLinkType.TRACK
        )

        collector.accept(message(id = 19, chatId = 100, senderId = 200, fileId = 1, mime = "audio/mpeg"))
        collector.accept(message(id = 21, chatId = 101, senderId = 200, fileId = 2, mime = "audio/mpeg"))
        collector.accept(message(id = 22, chatId = 100, senderId = 201, fileId = 3, mime = "audio/mpeg"))
        collector.accept(message(id = 23, chatId = 100, senderId = 200, fileId = 4, mime = "image/jpeg"))
        collector.accept(message(id = 23, chatId = 100, senderId = 200, fileId = 4, mime = "audio/mpeg"))
        collector.accept(
            message(
                id = 23,
                chatId = 100,
                senderId = 200,
                fileId = 4,
                mime = "audio/mpeg",
                replyToMessageId = 19
            )
        )
        collector.accept(
            message(
                id = 23,
                chatId = 100,
                senderId = 200,
                fileId = 4,
                fileName = "not-audio.mp3",
                mime = "video/mp4"
            )
        )
        val track = message(
            id = 24,
            chatId = 100,
            senderId = 200,
            fileId = 5,
            mime = "audio/mpeg",
            replyToMessageId = 20
        )
        collector.accept(track)
        collector.accept(track)

        assertThat(collector.isComplete).isTrue()
        assertThat(collector.tracks).containsExactly(track)
    }

    @Test
    fun `album waits for Finished and ignores artwork while collecting audio messages`() {
        val collector = TelegramBotResponseCollector(
            chatId = 100,
            botUserId = 200,
            requestMessageId = 20,
            requestType = SpotifyLinkType.ALBUM
        )

        collector.accept(
            message(id = 21, chatId = 100, senderId = 200, text = "Album information", replyToMessageId = 20)
        )
        collector.accept(
            message(id = 22, chatId = 100, senderId = 200, fileId = 8, mime = "image/jpeg", replyToMessageId = 21)
        )
        val trackOne = message(
            id = 23,
            chatId = 100,
            senderId = 200,
            fileId = 9,
            mime = "audio/mpeg",
            replyToMessageId = 21
        )
        val trackTwo = message(
            id = 24,
            chatId = 100,
            senderId = 200,
            fileId = 10,
            fileName = "second.mp3",
            mime = "application/octet-stream",
            replyToMessageId = 23
        )
        collector.accept(trackOne)
        collector.accept(
            message(
                id = 25,
                chatId = 100,
                senderId = 200,
                text = "Album summary\n\tfInIsHeD.\u00A0",
                replyToMessageId = 24
            )
        )
        assertThat(collector.tracks).containsExactly(trackOne).inOrder()
        assertThat(collector.isComplete).isFalse()

        collector.accept(trackTwo)
        collector.accept(
            message(id = 26, chatId = 100, senderId = 200, fileId = 11, mime = "audio/mpeg", replyToMessageId = 20)
        )

        assertThat(collector.isComplete).isTrue()
        assertThat(collector.tracks).containsExactly(trackOne, trackTwo).inOrder()
    }

    @Test
    fun `album completion requires the bot terminal message and not quiet time`() {
        val collector = TelegramBotResponseCollector(
            chatId = 100,
            botUserId = 200,
            requestMessageId = 20,
            requestType = SpotifyLinkType.ALBUM
        )

        collector.accept(
            message(id = 21, chatId = 100, senderId = 200, fileId = 9, mime = "audio/mpeg", replyToMessageId = 20)
        )

        assertThat(collector.isComplete).isFalse()
    }

    @Test
    fun `unrelated finished text does not complete the request`() {
        val collector = TelegramBotResponseCollector(
            chatId = 100,
            botUserId = 200,
            requestMessageId = 20,
            requestType = SpotifyLinkType.ALBUM
        )

        collector.accept(
            message(id = 21, chatId = 100, senderId = 200, text = "Finished.", replyToMessageId = 19)
        )
        collector.accept(
            message(id = 22, chatId = 100, senderId = 200, text = "Download finished. Try again.", replyToMessageId = 20)
        )
        collector.accept(message(id = 23, chatId = 100, senderId = 200, text = "Finished", replyToMessageId = 20))

        assertThat(collector.isComplete).isFalse()
    }

    @Test
    fun `reply target from another chat cannot complete the request`() {
        val collector = TelegramBotResponseCollector(
            chatId = 100,
            botUserId = 200,
            requestMessageId = 20,
            requestType = SpotifyLinkType.ALBUM
        )

        collector.accept(
            message(
                id = 21,
                chatId = 100,
                senderId = 200,
                text = "Finished.",
                replyToMessageId = 20
            ).copy(replyToChatId = 101)
        )

        assertThat(collector.isComplete).isFalse()
    }

    @Test
    fun `bot error is surfaced instead of waiting for an audio attachment`() {
        val collector = TelegramBotResponseCollector(
            chatId = 100,
            botUserId = 200,
            requestMessageId = 20,
            requestType = SpotifyLinkType.TRACK
        )

        val error = assertThrows(TelegramBotResponseException::class.java) {
            collector.accept(
                message(id = 21, chatId = 100, senderId = 200, text = "Track not found", replyToMessageId = 20)
            )
        }

        assertThat(error.message).contains("Track not found")
    }

    @Test
    fun `updated bot message can become audio without accepting duplicate audio`() {
        val collector = TelegramBotResponseCollector(
            chatId = 100,
            botUserId = 200,
            requestMessageId = 20,
            requestType = SpotifyLinkType.TRACK
        )
        val placeholder = message(
            id = 21,
            chatId = 100,
            senderId = 200,
            text = "Preparing audio",
            replyToMessageId = 20
        )
        val audio = placeholder.copy(
            fileId = 5,
            fileName = "song.mp3",
            mimeType = "audio/mpeg",
            isAudioFile = true
        )

        collector.accept(placeholder)
        collector.accept(audio)
        collector.accept(audio)

        assertThat(collector.tracks).containsExactly(audio)
        assertThat(collector.isComplete).isTrue()
    }

    @Test
    fun `edited terminator with whitespace and capitalization completes a correlated album`() {
        val collector = TelegramBotResponseCollector(
            chatId = 100,
            botUserId = 200,
            requestMessageId = 20,
            requestType = SpotifyLinkType.ALBUM
        )
        val audio = message(
            id = 21,
            chatId = 100,
            senderId = 200,
            fileId = 5,
            mime = "audio/mpeg",
            replyToMessageId = 20
        )
        val placeholder = message(
            id = 22,
            chatId = 100,
            senderId = 200,
            text = "Still processing",
            replyToMessageId = 21
        )

        collector.accept(audio)
        collector.accept(placeholder)
        collector.accept(placeholder.copy(text = "  fInIsHeD.  "))

        assertThat(collector.isComplete).isTrue()
    }

    private fun message(
        id: Long,
        chatId: Long,
        senderId: Long,
        text: String = "",
        fileId: Int? = null,
        fileName: String? = null,
        mime: String? = null,
        replyToMessageId: Long? = null
    ) = TelegramMessage(
        id = id,
        chatId = chatId,
        outgoing = false,
        date = 1,
        text = text,
        fileId = fileId,
        fileName = fileName,
        mimeType = mime,
        senderUserId = senderId,
        isAudioFile = isAudioFile(fileId, fileName, mime),
        replyToMessageId = replyToMessageId,
        replyToChatId = replyToMessageId?.let { chatId }
    )

    private fun isAudioFile(fileId: Int?, fileName: String?, mimeType: String?): Boolean {
        if (fileId == null) return false
        if (mimeType?.startsWith("audio/", ignoreCase = true) == true) return true
        val extension = fileName?.substringAfterLast('.', "")?.lowercase() ?: return false
        val genericMime = mimeType.isNullOrBlank() ||
            mimeType.equals("application/octet-stream", ignoreCase = true)
        return genericMime && extension in setOf("mp3", "m4a", "aac", "ogg", "opus", "flac", "wav", "ape", "wma")
    }
}
