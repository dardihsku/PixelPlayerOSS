package com.lostf1sh.pixelplayeross.presentation.screens

internal class TelegramBotResponseCollector(
    private val chatId: Long,
    private val botUserId: Long,
    private val requestMessageId: Long,
    private val requestType: SpotifyLinkType
) {
    private val seenMessages = linkedMapOf<Long, TelegramMessage>()
    private val pendingReplies = linkedMapOf<Long, TelegramMessage>()
    private var finishedMessageId: Long? = null
    val tracks: List<TelegramMessage>
        get() = seenMessages.values
            .asSequence()
            .filter { it.id > requestMessageId }
            .filter { message -> finishedMessageId?.let { message.id < it } ?: true }
            .filter(::isAudioMessage)
            .sortedBy { it.id }
            .let { messages ->
                if (requestType == SpotifyLinkType.TRACK) messages.take(1).toList()
                else messages.toList()
            }
    var errorMessage: String? = null
        private set

    val isComplete: Boolean
        get() = when (requestType) {
            SpotifyLinkType.TRACK -> tracks.isNotEmpty()
            SpotifyLinkType.ALBUM -> finishedMessageId != null
            SpotifyLinkType.UNSUPPORTED -> false
        }

    fun accept(message: TelegramMessage) {
        if (message.outgoing ||
            message.chatId != chatId ||
            message.senderUserId != botUserId ||
            message.id <= requestMessageId ||
            finishedMessageId?.let { message.id > it } == true
        ) return
        val replyToMessageId = message.replyToMessageId ?: return
        if (message.replyToChatId != chatId) return
        if (replyToMessageId != requestMessageId && replyToMessageId !in seenMessages) {
            pendingReplies[message.id] = message
            while (pendingReplies.size > MAX_PENDING_REPLIES) {
                pendingReplies.remove(pendingReplies.keys.first())
            }
            return
        }
        acceptCorrelated(message)
        acceptPendingReplies()
    }

    private fun acceptCorrelated(message: TelegramMessage) {
        if (seenMessages[message.id] == message) return
        seenMessages[message.id] = message

        if (!isAudioMessage(message)) {
            if (requestType == SpotifyLinkType.ALBUM && FINISHED_PATTERN.containsMatchIn(message.text)) {
                finishedMessageId = minOf(finishedMessageId ?: message.id, message.id)
            }
            if (BOT_ERROR_PATTERN.containsMatchIn(message.text)) {
                errorMessage = message.text.take(180)
                throw TelegramBotResponseException("The Telegram bot reported: $errorMessage", responseComplete = true)
            }
        }
    }

    private fun acceptPendingReplies() {
        var acceptedPending = true
        while (acceptedPending) {
            acceptedPending = false
            pendingReplies.values.sortedBy { it.id }.forEach { message ->
                if (finishedMessageId?.let { message.id > it } == true) {
                    pendingReplies.remove(message.id)
                    acceptedPending = true
                    return@forEach
                }
                val replyToMessageId = message.replyToMessageId ?: return@forEach
                if (replyToMessageId == requestMessageId || replyToMessageId in seenMessages) {
                    pendingReplies.remove(message.id)
                    acceptCorrelated(message)
                    acceptedPending = true
                }
            }
        }
    }

    private companion object {
        const val MAX_PENDING_REPLIES = 1_000
        val FINISHED_PATTERN = Regex("(?U)(?im)^\\s*Finished\\.\\s*$")
        val BOT_ERROR_PATTERN = Regex(
            "\\b(unsupported|unavailable|not found|no results|could not process|failed|error)\\b",
            RegexOption.IGNORE_CASE
        )
    }
}

internal class TelegramBotResponseException(
    message: String,
    val responseComplete: Boolean
) : IllegalStateException(message)

private fun isAudioMessage(message: TelegramMessage): Boolean {
    return message.fileId != null &&
        message.isAudioFile &&
        !message.fileName.equals("Voice message", ignoreCase = true)
}
