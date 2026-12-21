package com.lostf1sh.pixelplayeross.presentation.screens

import android.content.Context
import android.os.Build
import android.net.Uri
import android.content.ContentValues
import android.content.Intent
import android.media.MediaScannerConnection
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import com.lostf1sh.pixelplayeross.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapNotNull
import kotlin.coroutines.resume
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.util.Locale

enum class TelegramLoginStep { INITIALIZING, PHONE, CODE, EMAIL, EMAIL_CODE, PASSWORD, CONNECTED, ERROR }

data class TelegramLoginState(
    val step: TelegramLoginStep = TelegramLoginStep.INITIALIZING,
    val message: String = "Starting Telegram…"
)

data class TelegramChat(val id: Long, val title: String, val lastMessage: String = "", val lastMessageDate: Int = 0, val unreadCount: Int = 0)

data class TelegramButton(val label: String, val url: String? = null, val callbackData: ByteArray? = null, val actionType: String = "text")
data class TelegramDownloadState(val fileId: Int, val downloadedBytes: Long, val totalBytes: Long, val isDownloading: Boolean, val isComplete: Boolean, val path: String)

data class TelegramMessage(
    val id: Long,
    val chatId: Long,
    val outgoing: Boolean,
    val date: Int,
    val text: String,
    val fileId: Int? = null,
    val fileName: String? = null,
    val links: List<String> = emptyList(),
    val mimeType: String? = null,
    val buttonRows: List<List<TelegramButton>> = emptyList(),
    val audioTitle: String? = null,
    val audioPerformer: String? = null,
    val audioDuration: Int? = null,
    val thumbnailFileId: Int? = null
)

object TelegramClientManager {
    private val mutableState = MutableStateFlow(TelegramLoginState())
    val state: StateFlow<TelegramLoginState> = mutableState.asStateFlow()
    private val mutableChats = MutableStateFlow<List<TelegramChat>>(emptyList())
    val chats: StateFlow<List<TelegramChat>> = mutableChats.asStateFlow()
    private val mutableSelectedChatIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedChatIds: StateFlow<Set<Long>> = mutableSelectedChatIds.asStateFlow()
    private val mutableMessages = MutableStateFlow<List<TelegramMessage>>(emptyList())
    val messages: StateFlow<List<TelegramMessage>> = mutableMessages.asStateFlow()
    private val mutableDownloads = MutableStateFlow<Map<Int, TelegramDownloadState>>(emptyMap())
    val downloads: StateFlow<Map<Int, TelegramDownloadState>> = mutableDownloads.asStateFlow()
    private val mutableMessagesLoading = MutableStateFlow(false)
    val messagesLoading: StateFlow<Boolean> = mutableMessagesLoading.asStateFlow()
    private val mutableMessagesError = MutableStateFlow<String?>(null)
    val messagesError: StateFlow<String?> = mutableMessagesError.asStateFlow()
    private val mutableCanLoadMoreMessages = MutableStateFlow(false)
    val canLoadMoreMessages: StateFlow<Boolean> = mutableCanLoadMoreMessages.asStateFlow()

    private val mutableCallbackAnswer = MutableStateFlow<TdApi.CallbackQueryAnswer?>(null)
    val callbackAnswer: StateFlow<TdApi.CallbackQueryAnswer?> = mutableCallbackAnswer.asStateFlow()
    fun clearCallbackAnswer() { mutableCallbackAnswer.value = null }

    private val chatsById = LinkedHashMap<Long, TelegramChat>()
    private val filesById = java.util.concurrent.ConcurrentHashMap<Int, TdApi.File>()
    private var oldestMessageId = 0L
    private var nextSharedFromMessageId = 0L
    private var currentHistoryFilter = "Messages"
    private var canLoadMore = false
    private var loadingMore = false
    @Volatile private var client: Client? = null
    @Volatile private var parametersSent = false
    @Volatile private var chatsRequested = false
    @Volatile private var preferences: android.content.SharedPreferences? = null
    @Volatile private var activeChatId: Long? = null

    @Synchronized
    fun start(context: Context) {
        if (client != null) return
        val appContext = context.applicationContext
        preferences = appContext.getSharedPreferences("telegram_chat_preferences", Context.MODE_PRIVATE)
        mutableSelectedChatIds.value = preferences?.getStringSet("selected_chat_ids", emptySet())
            ?.mapNotNull { it.toLongOrNull() }?.toSet() ?: emptySet()

        val apiId = BuildConfig.TELEGRAM_API_ID.toIntOrNull()
        val apiHash = BuildConfig.TELEGRAM_API_HASH
        if (apiId == null || apiId <= 0 || apiHash.isBlank()) {
            mutableState.value = TelegramLoginState(TelegramLoginStep.ERROR, "Telegram API credentials are missing. Check the GitHub Actions secrets.")
            return
        }

        val databaseDir = appContext.getDir("telegram", Context.MODE_PRIVATE)
        val filesDir = appContext.getDir("telegram_files", Context.MODE_PRIVATE)
        mutableState.value = TelegramLoginState(message = "Initializing secure Telegram storage…")
        client = Client.create({ update ->
            when (update) {
                is TdApi.UpdateAuthorizationState -> handleAuthorizationState(update.authorizationState, apiId, apiHash, databaseDir.absolutePath, filesDir.absolutePath)
                is TdApi.UpdateNewChat -> updateChat(update.chat)
                is TdApi.UpdateChatTitle -> updateChatTitle(update.chatId, update.title)
                is TdApi.UpdateNewMessage -> updateMessage(update.message)
                is TdApi.UpdateMessageContent -> refreshMessage(update.chatId, update.messageId)
                is TdApi.UpdateMessageEdited -> refreshMessage(update.chatId, update.messageId)
                is TdApi.UpdateFile -> updateFile(update.file)
            }
        }, { it.printStackTrace() }, { it.printStackTrace() })
        client?.send(TdApi.GetAuthorizationState(), null)
    }

    private fun handleAuthorizationState(auth: TdApi.AuthorizationState?, apiId: Int, apiHash: String, databasePath: String, filesPath: String) {
        when (auth) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                if (parametersSent) return
                parametersSent = true
                val parameters = TdApi.SetTdlibParameters().apply {
                    useTestDc = false
                    databaseDirectory = databasePath
                    filesDirectory = filesPath
                    databaseEncryptionKey = byteArrayOf()
                    useFileDatabase = true
                    useChatInfoDatabase = true
                    useMessageDatabase = true
                    useSecretChats = false
                    this.apiId = apiId
                    this.apiHash = apiHash
                    systemLanguageCode = Locale.getDefault().toLanguageTag().ifBlank { "en" }
                    deviceModel = Build.MODEL?.ifBlank { "Android device" } ?: "Android device"
                    systemVersion = Build.VERSION.RELEASE ?: "Android"
                    applicationVersion = BuildConfig.VERSION_NAME
                }
                send(parameters)
                mutableState.value = TelegramLoginState(message = "Connecting to Telegram…")
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> mutableState.value = TelegramLoginState(TelegramLoginStep.PHONE, "Enter your phone number in international format.")
            is TdApi.AuthorizationStateWaitCode -> mutableState.value = TelegramLoginState(TelegramLoginStep.CODE, "Enter the login code Telegram sent you.")
            is TdApi.AuthorizationStateWaitPassword -> mutableState.value = TelegramLoginState(TelegramLoginStep.PASSWORD, "Enter your Telegram two-step verification password.")
            is TdApi.AuthorizationStateWaitEmailAddress -> mutableState.value = TelegramLoginState(TelegramLoginStep.EMAIL, "Enter the email address requested by Telegram.")
            is TdApi.AuthorizationStateWaitEmailCode -> mutableState.value = TelegramLoginState(TelegramLoginStep.EMAIL_CODE, "Enter the email verification code.")
            is TdApi.AuthorizationStateReady -> {
                mutableState.value = TelegramLoginState(TelegramLoginStep.CONNECTED, "Your Telegram account is connected.")
                if (!chatsRequested) { chatsRequested = true; loadChats() }
            }
            is TdApi.AuthorizationStateWaitRegistration -> mutableState.value = TelegramLoginState(TelegramLoginStep.ERROR, "This Telegram account needs registration. Registration is not supported in this version.")
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation -> mutableState.value = TelegramLoginState(TelegramLoginStep.ERROR, "Telegram is requesting confirmation from another logged-in device. QR login is not supported yet.")
            is TdApi.AuthorizationStateClosed -> {
                client = null; parametersSent = false; chatsRequested = false
                mutableState.value = TelegramLoginState(message = "Telegram connection closed.")
            }
        }
    }

    private fun loadChats() {
        val activeClient = client ?: return
        mutableChats.value = emptyList()
        synchronized(chatsById) { chatsById.clear() }
        activeClient.send(TdApi.GetChats(TdApi.ChatListMain(), 100)) { result ->
            if (result is TdApi.Chats) result.chatIds.forEach { id ->
                activeClient.send(TdApi.GetChat(id)) { chat -> if (chat is TdApi.Chat) updateChat(chat) }
            } else if (result is TdApi.Error) {
                mutableState.value = mutableState.value.copy(message = "Connected, but chats could not be loaded: ${result.message}")
            }
        }
    }

    private fun updateChat(chat: TdApi.Chat?) {
        if (chat == null) return
        synchronized(chatsById) {
            val last = chat.lastMessage
            val preview = when (val content = last?.content) {
                is TdApi.MessageText -> content.text.text
                is TdApi.MessagePhoto -> "Photo"
                is TdApi.MessageAudio -> content.audio.title.ifBlank { content.audio.fileName.ifBlank { "Audio" } }
                is TdApi.MessageVideo -> "Video"
                is TdApi.MessageDocument -> content.document.fileName.ifBlank { "File" }
                is TdApi.MessageVoiceNote -> "Voice message"
                is TdApi.MessageSticker -> "Sticker " + content.sticker.emoji.orEmpty()
                else -> ""
            }
            chatsById[chat.id] = TelegramChat(chat.id, chat.title, preview, last?.date ?: 0, chat.unreadCount)
            mutableChats.value = chatsById.values.toList()
        }
    }

    private fun updateChatTitle(chatId: Long, title: String) {
        synchronized(chatsById) {
            chatsById[chatId]?.let { chatsById[chatId] = it.copy(title = title); mutableChats.value = chatsById.values.toList() }
        }
    }

    fun isChatSelectionConfirmed(): Boolean = preferences?.getBoolean("chat_selection_confirmed", false) ?: false

    fun setChatSelectionConfirmed(confirmed: Boolean) {
        preferences?.edit()?.putBoolean("chat_selection_confirmed", confirmed)?.apply()
    }

    fun setChatSelected(chatId: Long, selected: Boolean) {
        val updated = mutableSelectedChatIds.value.toMutableSet()
        if (selected) updated.add(chatId) else updated.remove(chatId)
        mutableSelectedChatIds.value = updated
        preferences?.edit()?.putStringSet("selected_chat_ids", updated.map { it.toString() }.toSet())?.apply()
    }

    fun openChat(chatId: Long) {
        activeChatId = chatId
        currentHistoryFilter = "Messages"
        oldestMessageId = 0L
        nextSharedFromMessageId = 0L
        canLoadMore = false
        mutableCanLoadMoreMessages.value = false
        loadingMore = false
        mutableMessages.value = emptyList()
        mutableMessagesError.value = null
        mutableMessagesLoading.value = true
        loadingMore = true
        loadInitialHistory(chatId, 0L)
    }

    // TDLib may return only a few messages at first, so keep asking until there are enough.
    private fun loadInitialHistory(chatId: Long, fromId: Long) {
        client?.send(TdApi.GetChatHistory(chatId, fromId, 0, 100, false)) { result ->
            if (activeChatId != chatId || currentHistoryFilter != "Messages") return@send
            var again = false
            if (result is TdApi.Messages) {
                val converted = result.messages.mapNotNull { toTelegramMessage(it) }
                mutableMessages.value = (mutableMessages.value + converted).distinctBy { it.id }.sortedBy { it.id }
                oldestMessageId = mutableMessages.value.firstOrNull()?.id ?: 0L
                canLoadMore = converted.isNotEmpty()
                mutableCanLoadMoreMessages.value = canLoadMore
                again = canLoadMore && mutableMessages.value.size < 30 && oldestMessageId != fromId
            } else if (result is TdApi.Error) {
                mutableMessagesError.value = result.message
            }
            if (again) {
                loadInitialHistory(chatId, oldestMessageId)
            } else {
                loadingMore = false
                mutableMessagesLoading.value = false
            }
        }
    }

    fun loadSharedMessages(chatId: Long, filter: String) {
        activeChatId = chatId
        currentHistoryFilter = filter
        nextSharedFromMessageId = 0L
        canLoadMore = true
        mutableCanLoadMoreMessages.value = true
        loadingMore = false
        mutableMessages.value = emptyList()
        mutableMessagesError.value = null
        mutableMessagesLoading.value = true
        requestSharedMessages(chatId, filter, 0L, true)
    }

    private fun requestSharedMessages(chatId: Long, filter: String, fromMessageId: Long, replace: Boolean) {
        val searchFilter: TdApi.SearchMessagesFilter = when (filter) {
            "Links" -> TdApi.SearchMessagesFilterUrl()
            "Media" -> TdApi.SearchMessagesFilterEmpty()
            else -> TdApi.SearchMessagesFilterEmpty()
        }
        client?.send(TdApi.SearchChatMessages(chatId, null, "", null, fromMessageId, 0, 50, searchFilter)) { result ->
            mutableMessagesLoading.value = false
            loadingMore = false
            if (result is TdApi.FoundChatMessages) {
                val converted = result.messages.mapNotNull { toTelegramMessage(it) }.sortedBy { it.id }
                val combined = if (replace) converted else (mutableMessages.value + converted).distinctBy { it.id }.sortedBy { it.id }
                mutableMessages.value = if (filter == "Media") combined.filter { it.fileId != null } else combined
                nextSharedFromMessageId = result.nextFromMessageId
                canLoadMore = result.nextFromMessageId != 0L
                mutableCanLoadMoreMessages.value = canLoadMore
            } else if (result is TdApi.Error) {
                mutableMessagesError.value = result.message
            }
        }
    }

    fun loadMoreMessages() {
        val chatId = activeChatId ?: return
        if (loadingMore || !canLoadMore) return
        loadingMore = true
        mutableMessagesLoading.value = true
        if (currentHistoryFilter == "Messages") {
            val fromId = oldestMessageId
            if (fromId == 0L) {
                loadingMore = false
                mutableMessagesLoading.value = false
                return
            }
            client?.send(TdApi.GetChatHistory(chatId, fromId, 0, 50, false)) { result ->
                mutableMessagesLoading.value = false
                loadingMore = false
                if (result is TdApi.Messages) {
                    val converted = result.messages.mapNotNull { toTelegramMessage(it) }
                    mutableMessages.value = (converted + mutableMessages.value).distinctBy { it.id }.sortedBy { it.id }
                    oldestMessageId = mutableMessages.value.firstOrNull()?.id ?: oldestMessageId
                    canLoadMore = converted.isNotEmpty()
                    mutableCanLoadMoreMessages.value = canLoadMore
                } else if (result is TdApi.Error) mutableMessagesError.value = result.message
            }
        } else {
            val fromId = nextSharedFromMessageId
            if (fromId == 0L) {
                loadingMore = false
                mutableMessagesLoading.value = false
                canLoadMore = false
                mutableCanLoadMoreMessages.value = false
                return
            }
            requestSharedMessages(chatId, currentHistoryFilter, fromId, false)
        }
    }

    private fun updateMessage(message: TdApi.Message?) {
        if (message == null || message.chatId != activeChatId) return
        val item = toTelegramMessage(message) ?: return
        val current = mutableMessages.value.toMutableList()
        val index = current.indexOfFirst { it.id == item.id }
        if (index >= 0) current[index] = item else current.add(item)
        mutableMessages.value = current.sortedBy { it.id }
    }

    // Bots edit their message when a button is pressed, so reload it.
    private fun refreshMessage(chatId: Long, messageId: Long) {
        if (chatId != activeChatId) return
        client?.send(TdApi.GetMessage(chatId, messageId)) { result ->
            if (result is TdApi.Message && mutableMessages.value.any { it.id == messageId }) updateMessage(result)
        }
    }

    private fun toTelegramMessage(message: TdApi.Message): TelegramMessage? {
        var body = ""
        var fileId: Int? = null
        var fileName: String? = null
        var mimeType: String? = null
        var audioTitle: String? = null
        var audioPerformer: String? = null
        var audioDuration: Int? = null
        var thumbnailFileId: Int? = null
        when (val content = message.content) {
            is TdApi.MessageText -> body = content.text.text
            is TdApi.MessagePhoto -> {
                body = content.caption?.text.orEmpty().ifBlank { "Photo" }
                fileId = content.photo.sizes.lastOrNull()?.photo?.id
                fileName = "Photo"
                mimeType = "image/jpeg"
            }
            is TdApi.MessageDocument -> {
                body = content.caption?.text.orEmpty().ifBlank { content.document.fileName }
                fileId = content.document.document.id
                fileName = content.document.fileName
                mimeType = content.document.mimeType
            }
            is TdApi.MessageAudio -> {
                body = content.caption?.text.orEmpty().ifBlank { content.audio.title.ifBlank { content.audio.fileName } }
                fileId = content.audio.audio.id
                fileName = content.audio.fileName
                mimeType = content.audio.mimeType
                audioTitle = content.audio.title
                audioPerformer = content.audio.performer
                audioDuration = content.audio.duration
                thumbnailFileId = content.audio.albumCoverThumbnail?.file?.id
                    ?: content.audio.externalAlbumCovers?.firstOrNull()?.file?.id
            }
            is TdApi.MessageVideo -> {
                body = content.caption?.text.orEmpty().ifBlank { "Video" }
                fileId = content.video.video.id
                fileName = content.video.fileName
                mimeType = content.video.mimeType
            }
            is TdApi.MessageAnimation -> {
                body = content.caption?.text.orEmpty().ifBlank { "Animation" }
                fileId = content.animation.animation.id
                fileName = content.animation.fileName
   
