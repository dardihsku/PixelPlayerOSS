package com.lostf1sh.pixelplayeross.presentation.screens

import android.content.Context
import android.os.Build
import android.net.Uri
import java.io.File
import com.lostf1sh.pixelplayeross.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.util.Locale

enum class TelegramLoginStep { INITIALIZING, PHONE, CODE, EMAIL, EMAIL_CODE, PASSWORD, CONNECTED, ERROR }

data class TelegramLoginState(
    val step: TelegramLoginStep = TelegramLoginStep.INITIALIZING,
    val message: String = "Starting Telegram…"
)

data class TelegramChat(val id: Long, val title: String)

data class TelegramButton(val label: String, val url: String? = null, val callbackData: ByteArray? = null)

data class TelegramMessage(
    val id: Long,
    val chatId: Long,
    val outgoing: Boolean,
    val date: Int,
    val text: String,
    val fileId: Int? = null,
    val fileName: String? = null,
    val links: List<String> = emptyList(),
    val buttons: List<TelegramButton> = emptyList()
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

    private val chatsById = LinkedHashMap<Long, TelegramChat>()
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
            chatsById[chat.id] = TelegramChat(chat.id, chat.title)
            mutableChats.value = chatsById.values.toList()
        }
    }

    private fun updateChatTitle(chatId: Long, title: String) {
        synchronized(chatsById) {
            chatsById[chatId]?.let { chatsById[chatId] = it.copy(title = title); mutableChats.value = chatsById.values.toList() }
        }
    }

    fun setChatSelected(chatId: Long, selected: Boolean) {
        val updated = mutableSelectedChatIds.value.toMutableSet()
        if (selected) updated.add(chatId) else updated.remove(chatId)
        mutableSelectedChatIds.value = updated
        preferences?.edit()?.putStringSet("selected_chat_ids", updated.map { it.toString() }.toSet())?.apply()
    }

    fun openChat(chatId: Long) {
        activeChatId = chatId
        mutableMessages.value = emptyList()
        client?.send(TdApi.GetChatHistory(chatId, 0, 0, 100, false)) { result ->
            if (result is TdApi.Messages) {
                mutableMessages.value = result.messages.mapNotNull { toTelegramMessage(it) }.sortedBy { it.id }
            } else if (result is TdApi.Error) {
                mutableState.value = mutableState.value.copy(message = "Could not load chat history: ${result.message}")
            }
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

    private fun toTelegramMessage(message: TdApi.Message): TelegramMessage? {
        var body = ""
        var fileId: Int? = null
        var fileName: String? = null
        when (val content = message.content) {
            is TdApi.MessageText -> body = content.text.text
            is TdApi.MessagePhoto -> {
                body = content.caption?.text.orEmpty().ifBlank { "Photo" }
                fileId = content.photo.sizes.lastOrNull()?.photo?.id
                fileName = "Photo"
            }
            is TdApi.MessageDocument -> { body = content.caption?.text.orEmpty().ifBlank { content.document.fileName }; fileId = content.document.document.id; fileName = content.document.fileName }
            is TdApi.MessageAudio -> { body = content.caption?.text.orEmpty().ifBlank { content.audio.title.ifBlank { content.audio.fileName } }; fileId = content.audio.audio.id; fileName = content.audio.fileName }
            is TdApi.MessageVideo -> { body = content.caption?.text.orEmpty().ifBlank { "Video" }; fileId = content.video.video.id; fileName = "Video" }
            is TdApi.MessageAnimation -> { body = content.caption?.text.orEmpty().ifBlank { "Animation" }; fileId = content.animation.animation.id; fileName = "Animation" }
            else -> body = "Unsupported message type"
        }
        val buttons = mutableListOf<TelegramButton>()
        when (val markup = message.replyMarkup) {
            is TdApi.ReplyMarkupInlineKeyboard -> markup.rows.forEach { row -> row.forEach { button ->
                when (val type = button.type) {
                    is TdApi.InlineKeyboardButtonTypeUrl -> buttons.add(TelegramButton(button.text, url = type.url))
                    is TdApi.InlineKeyboardButtonTypeCallback -> buttons.add(TelegramButton(button.text, callbackData = type.data))
                    else -> buttons.add(TelegramButton(button.text))
                }
            } }
            is TdApi.ReplyMarkupShowKeyboard -> markup.rows.forEach { row -> row.forEach { button -> buttons.add(TelegramButton(button.text)) } }
        }
        val links = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).findAll(body).map { it.value.trimEnd('.', ',', ')') }.toList()
        return TelegramMessage(message.id, message.chatId, message.isOutgoing, message.date, body, fileId, fileName, links, buttons)
    }

    fun sendText(chatId: Long, text: String) {
        val value = text.trim()
        if (value.isEmpty()) return
        val formatted = TdApi.FormattedText(value, emptyArray())
        send(TdApi.SendMessage(chatId, null, null, null, null, TdApi.InputMessageText(formatted, null, true)))
    }

    fun pressButton(chatId: Long, messageId: Long, button: TelegramButton) {
        when {
            button.callbackData != null -> send(TdApi.GetCallbackQueryAnswer(chatId, messageId, TdApi.CallbackQueryPayloadData(button.callbackData)))
            button.url != null -> Unit
            else -> sendText(chatId, button.label)
        }
    }

    fun downloadFile(fileId: Int) {
        send(TdApi.DownloadFile(fileId, 16, 0, 0, true))
    }

    fun sendAudio(context: Context, chatId: Long, uri: Uri) {
        try {
            val name = context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                if (index >= 0 && cursor.moveToFirst()) cursor.getString(index) else null
            } ?: "audio"
            val safeName = name.replace(Regex("[^A-Za-z0-9._ -]"), "_")
            val target = File(context.cacheDir, "telegram_outgoing_audio").apply { mkdirs() }
            val file = File(target, "${System.currentTimeMillis()}_$safeName")
            context.contentResolver.openInputStream(uri)?.use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IllegalStateException("Can't read the selected audio file.")
            val audio = TdApi.InputAudio(TdApi.InputFileLocal(file.absolutePath), null, 0, name.take(64), "")
            send(TdApi.SendMessage(chatId, null, null, null, null, TdApi.InputMessageAudio(audio, null)))
        } catch (error: Exception) {
            mutableState.value = mutableState.value.copy(message = "Couldn't attach audio: ${error.message ?: "unknown error"}")
        }
    }

    fun submitPhone(phone: String) = send(TdApi.SetAuthenticationPhoneNumber(phone.trim(), null))
    fun submitCode(code: String) = send(TdApi.CheckAuthenticationCode(code.trim()))
    fun submitPassword(password: String) = send(TdApi.CheckAuthenticationPassword(password))
    fun submitEmail(email: String) = send(TdApi.SetAuthenticationEmailAddress(email.trim()))
    fun submitEmailCode(code: String) = send(TdApi.CheckAuthenticationEmailCode(TdApi.EmailAddressAuthenticationCode(code.trim())))

    private fun send(function: TdApi.Function<*>) {
        val activeClient = client
        if (activeClient == null) {
            mutableState.value = TelegramLoginState(TelegramLoginStep.ERROR, "Telegram is not initialized. Close and reopen this screen.")
            return
        }
        activeClient.send(function) { result ->
            if (result is TdApi.Error) mutableState.value = mutableState.value.copy(message = result.message ?: "Telegram request failed.")
        }
    }
}
