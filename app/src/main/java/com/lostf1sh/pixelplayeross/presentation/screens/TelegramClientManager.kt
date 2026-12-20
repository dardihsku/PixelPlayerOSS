package com.lostf1sh.pixelplayeross.presentation.screens

import android.content.Context
import android.os.Build
import com.lostf1sh.pixelplayeross.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.util.Locale

enum class TelegramLoginStep {
    INITIALIZING, PHONE, CODE, EMAIL, EMAIL_CODE, PASSWORD, CONNECTED, ERROR
}

data class TelegramLoginState(
    val step: TelegramLoginStep = TelegramLoginStep.INITIALIZING,
    val message: String = "Starting Telegram…"
)

data class TelegramChat(
    val id: Long,
    val title: String
)

object TelegramClientManager {
    private val mutableState = MutableStateFlow(TelegramLoginState())
    val state: StateFlow<TelegramLoginState> = mutableState.asStateFlow()

    private val mutableChats = MutableStateFlow<List<TelegramChat>>(emptyList())
    val chats: StateFlow<List<TelegramChat>> = mutableChats.asStateFlow()

    private val mutableSelectedChatIds = MutableStateFlow<Set<Long>>(emptySet())
    val selectedChatIds: StateFlow<Set<Long>> = mutableSelectedChatIds.asStateFlow()

    private val chatsById = LinkedHashMap<Long, TelegramChat>()

    @Volatile private var client: Client? = null
    @Volatile private var parametersSent = false
    @Volatile private var chatsRequested = false
    @Volatile private var preferences: android.content.SharedPreferences? = null

    @Synchronized
    fun start(context: Context) {
        if (client != null) return

        val appContext = context.applicationContext
        preferences = appContext.getSharedPreferences("telegram_chat_preferences", Context.MODE_PRIVATE)
        mutableSelectedChatIds.value = preferences?.getStringSet("selected_chat_ids", emptySet())
            ?.mapNotNull { it.toLongOrNull() }
            ?.toSet()
            ?: emptySet()

        val apiId = BuildConfig.TELEGRAM_API_ID.toIntOrNull()
        val apiHash = BuildConfig.TELEGRAM_API_HASH
        if (apiId == null || apiId <= 0 || apiHash.isBlank()) {
            mutableState.value = TelegramLoginState(
                TelegramLoginStep.ERROR,
                "Telegram API credentials are missing. Check the GitHub Actions secrets."
            )
            return
        }

        mutableState.value = TelegramLoginState(
            TelegramLoginStep.INITIALIZING,
            "Initializing secure Telegram storage…"
        )

        val databaseDir = appContext.getDir("telegram", Context.MODE_PRIVATE)
        val filesDir = appContext.getDir("telegram_files", Context.MODE_PRIVATE)

        client = Client.create(
            { update ->
                when (update) {
                    is TdApi.UpdateAuthorizationState -> handleAuthorizationState(
                        update.authorizationState,
                        apiId,
                        apiHash,
                        databaseDir.absolutePath,
                        filesDir.absolutePath
                    )
                    is TdApi.UpdateNewChat -> updateChat(update.chat)
                    is TdApi.UpdateChatTitle -> updateChatTitle(update.chatId, update.title)
                }
            },
            { error -> error.printStackTrace() },
            { error -> error.printStackTrace() }
        )
        client?.send(TdApi.GetAuthorizationState(), null)
    }

    private fun handleAuthorizationState(
        auth: TdApi.AuthorizationState?,
        apiId: Int,
        apiHash: String,
        databasePath: String,
        filesPath: String
    ) {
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
                mutableState.value = TelegramLoginState(
                    TelegramLoginStep.INITIALIZING,
                    "Connecting to Telegram…"
                )
            }
            is TdApi.AuthorizationStateWaitPhoneNumber ->
                mutableState.value = TelegramLoginState(TelegramLoginStep.PHONE, "Enter your phone number in international format.")
            is TdApi.AuthorizationStateWaitCode ->
                mutableState.value = TelegramLoginState(TelegramLoginStep.CODE, "Enter the login code Telegram sent you.")
            is TdApi.AuthorizationStateWaitPassword ->
                mutableState.value = TelegramLoginState(TelegramLoginStep.PASSWORD, "Enter your Telegram two-step verification password.")
            is TdApi.AuthorizationStateWaitEmailAddress ->
                mutableState.value = TelegramLoginState(TelegramLoginStep.EMAIL, "Enter the email address requested by Telegram.")
            is TdApi.AuthorizationStateWaitEmailCode ->
                mutableState.value = TelegramLoginState(TelegramLoginStep.EMAIL_CODE, "Enter the email verification code.")
            is TdApi.AuthorizationStateReady -> {
                mutableState.value = TelegramLoginState(TelegramLoginStep.CONNECTED, "Your Telegram account is connected.")
                if (!chatsRequested) {
                    chatsRequested = true
                    loadChats()
                }
            }
            is TdApi.AuthorizationStateWaitRegistration ->
                mutableState.value = TelegramLoginState(TelegramLoginStep.ERROR, "This Telegram account needs registration. Registration is not supported in this first version.")
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation ->
                mutableState.value = TelegramLoginState(TelegramLoginStep.ERROR, "Telegram is requesting confirmation from another logged-in device. QR login will be added later.")
            is TdApi.AuthorizationStateClosed -> {
                client = null
                parametersSent = false
                chatsRequested = false
                mutableState.value = TelegramLoginState(TelegramLoginStep.INITIALIZING, "Telegram connection closed.")
            }
        }
    }

    private fun loadChats() {
        val activeClient = client ?: return
        mutableChats.value = emptyList()
        chatsById.clear()
        activeClient.send(TdApi.GetChats(TdApi.ChatListMain(), 100)) { result ->
            if (result is TdApi.Chats) {
                result.chatIds.forEach { chatId ->
                    activeClient.send(TdApi.GetChat(chatId)) { chatResult ->
                        if (chatResult is TdApi.Chat) {
                            updateChat(chatResult)
                        }
                    }
                }
            } else if (result is TdApi.Error) {
                mutableState.value = mutableState.value.copy(
                    message = "Connected, but Telegram chats could not be loaded: ${result.message}"
                )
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
            val existing = chatsById[chatId] ?: return
            chatsById[chatId] = existing.copy(title = title)
            mutableChats.value = chatsById.values.toList()
        }
    }

    fun setChatSelected(chatId: Long, selected: Boolean) {
        val updated = mutableSelectedChatIds.value.toMutableSet()
        if (selected) updated.add(chatId) else updated.remove(chatId)
        mutableSelectedChatIds.value = updated
        preferences?.edit()
            ?.putStringSet("selected_chat_ids", updated.map { it.toString() }.toSet())
            ?.apply()
    }

    fun submitPhone(phone: String) = send(TdApi.SetAuthenticationPhoneNumber(phone.trim(), null))
    fun submitCode(code: String) = send(TdApi.CheckAuthenticationCode(code.trim()))
    fun submitPassword(password: String) = send(TdApi.CheckAuthenticationPassword(password))
    fun submitEmail(email: String) = send(TdApi.SetAuthenticationEmailAddress(email.trim()))
    fun submitEmailCode(code: String) =
        send(TdApi.CheckAuthenticationEmailCode(TdApi.EmailAddressAuthenticationCode(code.trim())))

    private fun send(function: TdApi.Function<*>) {
        val activeClient = client
        if (activeClient == null) {
            mutableState.value = TelegramLoginState(TelegramLoginStep.ERROR, "Telegram is not initialized. Close and reopen this screen.")
            return
        }
        activeClient.send(function) { result ->
            if (result is TdApi.Error) {
                val message = if (result.code == 406) {
                    "Telegram rejected this request."
                } else {
                    result.message ?: "Telegram request failed."
                }
                mutableState.value = mutableState.value.copy(message = message)
            }
        }
    }
}
