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

object TelegramClientManager {
    private val mutableState = MutableStateFlow(TelegramLoginState())
    val state: StateFlow<TelegramLoginState> = mutableState.asStateFlow()

    @Volatile private var client: Client? = null
    @Volatile private var parametersSent = false

    @Synchronized
    fun start(context: Context) {
        if (client != null) return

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

        val appContext = context.applicationContext
        val databaseDir = appContext.getDir("telegram", Context.MODE_PRIVATE)
        val filesDir = appContext.getDir("telegram_files", Context.MODE_PRIVATE)

        client = Client.create(
            { update ->
                if (update is TdApi.UpdateAuthorizationState) {
                    handleAuthorizationState(update.authorizationState, apiId, apiHash, databaseDir.absolutePath, filesDir.absolutePath)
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
            is TdApi.AuthorizationStateReady ->
                mutableState.value = TelegramLoginState(TelegramLoginStep.CONNECTED, "Your Telegram account is connected.")
            is TdApi.AuthorizationStateWaitRegistration ->
                mutableState.value = TelegramLoginState(TelegramLoginStep.ERROR, "This Telegram account needs registration. Registration is not supported in this first version.")
            is TdApi.AuthorizationStateWaitOtherDeviceConfirmation ->
                mutableState.value = TelegramLoginState(TelegramLoginStep.ERROR, "Telegram is requesting confirmation from another logged-in device. QR login will be added later.")
            is TdApi.AuthorizationStateClosed -> {
                client = null
                parametersSent = false
                mutableState.value = TelegramLoginState(TelegramLoginStep.INITIALIZING, "Telegram connection closed.")
            }
        }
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
        activeClient.send(function, { result ->
            if (result is TdApi.Error) {
                val message = if (result.code == 406) {
                    "Telegram rejected this request."
                } else {
                    result.message ?: "Telegram request failed."
                }
                mutableState.value = mutableState.value.copy(message = message)
            }
        })
    }
}
