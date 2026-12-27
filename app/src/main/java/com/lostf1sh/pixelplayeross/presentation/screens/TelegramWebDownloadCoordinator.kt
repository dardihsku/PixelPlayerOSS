package com.lostf1sh.pixelplayeross.presentation.screens

import android.Manifest
import android.app.NotificationManager
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.provider.MediaStore
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import timber.log.Timber
import java.security.MessageDigest
import java.util.UUID
import java.util.WeakHashMap

internal data class TelegramWebDownloadProgress(
    val batchId: String = "",
    val total: Int = 0,
    val completed: Int = 0,
    val failed: Int = 0,
    val skipped: Int = 0,
    val currentName: String = "",
    val currentBytes: Long = 0,
    val currentTotalBytes: Long = 0,
    val finished: Boolean = true,
    val error: String = ""
)

internal object TelegramWebDownloadCoordinator {
    private const val PREFERENCES = "telegram_web_downloads"
    private const val WEB_STATE_PREFERENCES = "telegram_web_state"
    private const val WEB_STATE_KEY = "webview_state"
    private const val WEB_URL_KEY = "last_url"
    private const val WEB_SCROLL_X_KEY = "scroll_x"
    private const val WEB_SCROLL_Y_KEY = "scroll_y"
    private const val MAX_WEB_STATE_BYTES = 1024 * 1024
    private val MUSIC_PATH = "${Environment.DIRECTORY_MUSIC}/PixelPlayer/Telegram"
    private const val MAX_CHUNK_BASE64_LENGTH = 360_000
    private val lock = Any()
    private val activeFiles = linkedMapOf<String, ActiveFile>()
    private val bridgeTokens = WeakHashMap<WebView, String>()
    private val mutableProgress = MutableStateFlow(TelegramWebDownloadProgress())
    val progress: StateFlow<TelegramWebDownloadProgress> = mutableProgress
    private var retainedWebView: WebView? = null

    private data class ActiveFile(
        val documentId: String,
        val displayName: String,
        val uri: Uri,
        val contentResolver: ContentResolver,
        val output: java.io.OutputStream,
        val expectedBytes: Long,
        var receivedBytes: Long = 0,
        var lastChunkIndex: Int = -1
    )

    fun beginBatch(context: Context, batchId: String, total: Int): Boolean {
        if (!batchId.matches(Regex("[A-Za-z0-9_-]{1,80}")) || total !in 1..500) return false
        synchronized(lock) {
            if (!mutableProgress.value.finished) return false
            mutableProgress.value = TelegramWebDownloadProgress(
                batchId = batchId,
                total = total,
                finished = false
            )
            return try {
                TelegramWebDownloadService.start(context.applicationContext)
                true
            } catch (error: Exception) {
                mutableProgress.value = mutableProgress.value.copy(
                    failed = total,
                    finished = true,
                    error = error.message ?: "Could not start background downloads"
                )
                false
            }
        }
    }

    fun beginFile(
        context: Context,
        documentId: String,
        requestedName: String,
        requestedMimeType: String,
        expectedBytes: Long
    ): String {
        synchronized(lock) {
            val current = mutableProgress.value
            if (current.finished || current.batchId.isBlank()) return "error"
            if (!documentId.matches(Regex("[0-9]{1,32}")) ||
                expectedBytes < 0 || expectedBytes > MAX_AUDIO_BYTES
            ) {
                failOne(current, "Telegram returned invalid audio metadata.")
                return "error"
            }
            if (activeFiles.containsKey(documentId)) return "duplicate"
            val preferences = context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            if (preferences.getBoolean(documentId, false)) {
                mutableProgress.value = current.copy(skipped = current.skipped + 1)
                return "duplicate"
            }
            val displayName = sanitizeTelegramAudioName(requestedName.take(1024), requestedMimeType)
            val mimeType = requestedMimeType.takeIf {
                it.matches(Regex("audio/[A-Za-z0-9.+-]{1,32}"))
            } ?: "audio/mpeg"
            val uri = try {
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                    put(MediaStore.Audio.Media.TITLE, displayName.substringBeforeLast('.', displayName))
                    put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, MUSIC_PATH)
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                context.contentResolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Android could not create the Music folder entry.")
            } catch (error: Exception) {
                failOne(current, "Could not create ${displayName}: ${error.message ?: "storage error"}")
                Timber.e(error, "Could not create Telegram music entry")
                return "error"
            }
            val output = try {
                context.contentResolver.openOutputStream(uri, "w")
                    ?: throw IllegalStateException("Android could not open the Music folder entry.")
            } catch (error: Exception) {
                context.contentResolver.delete(uri, null, null)
                failOne(current, "Could not write ${displayName}: ${error.message ?: "storage error"}")
                Timber.e(error, "Could not open Telegram music entry")
                return "error"
            }
            activeFiles[documentId] = ActiveFile(
                documentId = documentId,
                displayName = displayName,
                uri = uri,
                contentResolver = context.contentResolver,
                output = output,
                expectedBytes = expectedBytes
            )
            mutableProgress.value = current.copy(
                currentName = displayName,
                currentBytes = 0,
                currentTotalBytes = expectedBytes
            )
            return "started"
        }
    }

    fun reportWebProgress(documentId: String, downloadedBytes: Long, totalBytes: Long) {
        synchronized(lock) {
            val file = activeFiles[documentId] ?: return
            val current = mutableProgress.value
            mutableProgress.value = current.copy(
                currentName = file.displayName,
                currentBytes = downloadedBytes.coerceAtLeast(file.receivedBytes).coerceAtLeast(0),
                currentTotalBytes = totalBytes.takeIf { it > 0 } ?: file.expectedBytes
            )
        }
    }

    fun writeChunk(documentId: String, chunkIndex: Int, base64Data: String): Boolean {
        if (chunkIndex < 0 || base64Data.isEmpty() || base64Data.length > MAX_CHUNK_BASE64_LENGTH) return false
        val bytes = try {
            Base64.decode(base64Data, Base64.NO_WRAP)
        } catch (error: IllegalArgumentException) {
            Timber.e(error, "Invalid Telegram audio data chunk")
            return false
        }
        if (bytes.isEmpty() || bytes.size > MAX_CHUNK_BYTES) return false
        synchronized(lock) {
            val file = activeFiles[documentId] ?: return false
            if (chunkIndex != file.lastChunkIndex + 1) return false
            if (file.receivedBytes + bytes.size > MAX_AUDIO_BYTES ||
                (file.expectedBytes > 0 && file.receivedBytes + bytes.size > file.expectedBytes)
            ) return false
            return try {
                file.output.write(bytes)
                file.receivedBytes += bytes.size
                file.lastChunkIndex = chunkIndex
                mutableProgress.value = mutableProgress.value.copy(
                    currentName = file.displayName,
                    currentBytes = file.receivedBytes,
                    currentTotalBytes = file.expectedBytes
                )
                true
            } catch (error: Exception) {
                Timber.e(error, "Could not save Telegram audio chunk")
                abortFile(documentId, error.message ?: "Could not write downloaded audio")
                false
            }
        }
    }

    fun finishFile(context: Context, documentId: String): Boolean {
        synchronized(lock) {
            val file = activeFiles[documentId] ?: return false
            if (file.receivedBytes == 0L || (file.expectedBytes > 0 && file.receivedBytes != file.expectedBytes)) {
                abortFile(documentId, "Downloaded ${file.displayName} was incomplete.")
                return false
            }
            return try {
                file.output.close()
                val ready = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
                if (context.contentResolver.update(file.uri, ready, null, null) != 1) {
                    throw IllegalStateException("Android could not publish ${file.displayName}.")
                }
                context.applicationContext.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
                    .edit().putBoolean(file.documentId, true).apply()
                activeFiles.remove(documentId)
                val current = mutableProgress.value
                mutableProgress.value = current.copy(
                    completed = current.completed + 1,
                    currentName = "",
                    currentBytes = 0,
                    currentTotalBytes = 0
                )
                true
            } catch (error: Exception) {
                Timber.e(error, "Could not finish Telegram audio file")
                abortFile(documentId, error.message ?: "Could not finish downloaded audio")
                false
            }
        }
    }

    fun failFile(documentId: String, reason: String) {
        synchronized(lock) {
            val file = activeFiles[documentId] ?: return
            try {
                file.output.close()
            } catch (error: Exception) {
                Timber.w(error, "Could not close partial Telegram audio")
            }
            runCatching { file.contentResolver.delete(file.uri, null, null) }
                .onFailure { Timber.e(it, "Could not remove partial Telegram audio") }
            activeFiles.remove(documentId)
            failOne(mutableProgress.value, reason.take(200).ifBlank { "Telegram download failed" })
        }
    }

    fun finishBatch(batchId: String) {
        synchronized(lock) {
            val current = mutableProgress.value
            if (current.batchId != batchId || current.finished) return
            activeFiles.keys.toList().forEach { abortFile(it, "Download ended before the file was complete.") }
            val final = mutableProgress.value
            mutableProgress.value = final.copy(
                currentName = "",
                currentBytes = 0,
                currentTotalBytes = 0,
                finished = true,
                error = final.error.ifBlank {
                    if (final.failed > 0) "${final.failed} Telegram audio download(s) failed." else ""
                }
            )
        }
        releaseRetainedWebViewIfIdle()
    }

    fun isBatchActive(): Boolean = !mutableProgress.value.finished

    fun bridgeToken(webView: WebView): String = synchronized(lock) {
        bridgeTokens[webView] ?: UUID.randomUUID().toString().also { bridgeTokens[webView] = it }
    }

    fun retainReleasedWebView(webView: WebView) {
        synchronized(lock) {
            persistWebViewState(webView.context.applicationContext, webView)
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            retainedWebView?.let(::destroyWebView)
            retainedWebView = webView
        }
    }

    fun acquireRetainedWebView(): WebView? {
        synchronized(lock) {
            val webView = retainedWebView ?: return null
            retainedWebView = null
            (webView.parent as? android.view.ViewGroup)?.removeView(webView)
            return webView
        }
    }

    fun restoreWebViewState(context: Context, webView: WebView): Boolean {
        val preferences = context.applicationContext
            .getSharedPreferences(WEB_STATE_PREFERENCES, Context.MODE_PRIVATE)
        val encoded = preferences.getString(WEB_STATE_KEY, null) ?: return false
        val parcel = Parcel.obtain()
        return try {
            val bytes = Base64.decode(encoded, Base64.NO_WRAP)
            parcel.unmarshall(bytes, 0, bytes.size)
            parcel.setDataPosition(0)
            val bundle = parcel.readBundle(WebView::class.java.classLoader) ?: return false
            webView.restoreState(bundle) != null
        } catch (error: Exception) {
            Timber.w(error, "Could not restore Telegram WebView history")
            false
        } finally {
            parcel.recycle()
        }
    }

    fun restoreScrollPosition(context: Context, webView: WebView) {
        val preferences = context.applicationContext
            .getSharedPreferences(WEB_STATE_PREFERENCES, Context.MODE_PRIVATE)
        val x = preferences.getInt(WEB_SCROLL_X_KEY, 0)
        val y = preferences.getInt(WEB_SCROLL_Y_KEY, 0)
        webView.post { webView.scrollTo(x, y) }
    }

    fun lastWebUrl(context: Context): String? =
        context.applicationContext.getSharedPreferences(WEB_STATE_PREFERENCES, Context.MODE_PRIVATE)
            .getString(WEB_URL_KEY, null)

    fun persistCurrentState(context: Context, webView: WebView) =
        persistWebViewState(context.applicationContext, webView)

    private fun persistWebViewState(context: Context, webView: WebView) {
        CookieManager.getInstance().flush()
        val preferences = context.applicationContext
            .getSharedPreferences(WEB_STATE_PREFERENCES, Context.MODE_PRIVATE)
        val bundle = Bundle()
        val parcel = Parcel.obtain()
        try {
            webView.saveState(bundle)
            parcel.writeBundle(bundle)
            val bytes = parcel.marshall()
            val editor = preferences.edit()
                .putString(WEB_URL_KEY, webView.url.orEmpty())
                .putInt(WEB_SCROLL_X_KEY, webView.scrollX)
                .putInt(WEB_SCROLL_Y_KEY, webView.scrollY)
            if (bytes.size <= MAX_WEB_STATE_BYTES) {
                editor.putString(WEB_STATE_KEY, Base64.encodeToString(bytes, Base64.NO_WRAP))
            } else {
                editor.remove(WEB_STATE_KEY)
            }
            editor.apply()
        } catch (error: Exception) {
            Timber.w(error, "Could not persist Telegram WebView state")
            preferences.edit()
                .putString(WEB_URL_KEY, webView.url.orEmpty())
                .putInt(WEB_SCROLL_X_KEY, webView.scrollX)
                .putInt(WEB_SCROLL_Y_KEY, webView.scrollY)
                .remove(WEB_STATE_KEY)
                .apply()
        } finally {
            parcel.recycle()
        }
    }

    private fun abortFile(documentId: String, reason: String) {
        val file = activeFiles.remove(documentId) ?: return
        try {
            file.output.close()
        } catch (error: Exception) {
            Timber.w(error, "Could not close partial Telegram audio")
        }
        runCatching {
            // A failed or partial MediaStore item must not be visible as a playable song.
            file.contentResolver.delete(file.uri, null, null)
        }.onFailure { Timber.e(it, "Could not remove partial Telegram audio") }
        failOne(mutableProgress.value, reason.take(200))
    }

    private fun failOne(current: TelegramWebDownloadProgress, reason: String) {
        mutableProgress.value = current.copy(
            failed = current.failed + 1,
            currentName = "",
            currentBytes = 0,
            currentTotalBytes = 0,
            error = reason
        )
    }

    private fun releaseRetainedWebViewIfIdle() {
        Handler(Looper.getMainLooper()).post {
            retainedWebView?.let { persistWebViewState(it.context.applicationContext, it) }
        }
    }

    private fun destroyWebView(webView: WebView) {
        (webView.parent as? android.view.ViewGroup)?.removeView(webView)
        webView.stopLoading()
        webView.removeJavascriptInterface("PixelPlayerTelegramDownloads")
        bridgeTokens.remove(webView)
        webView.destroy()
    }

    private const val MAX_AUDIO_BYTES = 2L * 1024 * 1024 * 1024
    private const val MAX_CHUNK_BYTES = 256 * 1024
}

internal class TelegramWebDownloadBridge(
    context: Context,
    private val expectedToken: String,
    requestNotificationPermission: () -> Unit
) {
    private val appContext = context.applicationContext
    private var requestNotificationPermission: (() -> Unit)? = requestNotificationPermission

    @JavascriptInterface
    fun beginBatch(token: String?, batchId: String, total: Int): String {
        if (!accepts(token)) return "unauthorized"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestNotificationPermission?.let { request ->
                Handler(Looper.getMainLooper()).post { request() }
            }
            return "notification_permission"
        }
        val notificationManager = appContext.getSystemService(NotificationManager::class.java)
        if (!notificationManager.areNotificationsEnabled()) return "notifications_disabled"
        val started = TelegramWebDownloadCoordinator.beginBatch(appContext, batchId, total)
        if (started) requestNotificationPermission = null
        return if (started) "started" else "error"
    }

    @JavascriptInterface
    fun beginFile(token: String?, documentId: String, fileName: String, mimeType: String, size: Long): String =
        if (accepts(token)) {
            TelegramWebDownloadCoordinator.beginFile(appContext, documentId, fileName, mimeType, size)
        } else {
            "unauthorized"
        }

    @JavascriptInterface
    fun progress(token: String?, documentId: String, downloadedBytes: Long, totalBytes: Long) {
        if (accepts(token)) {
            TelegramWebDownloadCoordinator.reportWebProgress(documentId, downloadedBytes, totalBytes)
        }
    }

    @JavascriptInterface
    fun writeChunk(token: String?, documentId: String, chunkIndex: Int, base64Data: String): Boolean =
        accepts(token) && TelegramWebDownloadCoordinator.writeChunk(documentId, chunkIndex, base64Data)

    @JavascriptInterface
    fun finishFile(token: String?, documentId: String): Boolean =
        accepts(token) && TelegramWebDownloadCoordinator.finishFile(appContext, documentId)

    @JavascriptInterface
    fun failFile(token: String?, documentId: String, reason: String) {
        if (accepts(token)) TelegramWebDownloadCoordinator.failFile(documentId, reason)
    }

    @JavascriptInterface
    fun finishBatch(token: String?, batchId: String) {
        if (accepts(token)) TelegramWebDownloadCoordinator.finishBatch(batchId)
    }

    private fun accepts(token: String?): Boolean = token != null && MessageDigest.isEqual(
        expectedToken.toByteArray(Charsets.UTF_8),
        token.toByteArray(Charsets.UTF_8)
    )
}

internal fun sanitizeTelegramAudioName(requestedName: String, requestedMimeType: String): String {
    val name = requestedName
        .take(1024)
        .substringAfterLast('/')
        .substringAfterLast('\\')
        .replace(Regex("[\\p{Cc}/\\\\:*?\"<>|]"), "_")
        .trim()
        .trim('.')
        .take(140)
        .ifBlank { "Telegram audio" }
    if (name.contains('.') && name.substringAfterLast('.').isNotBlank()) return name
    val extension = when (requestedMimeType.lowercase()) {
        "audio/mpeg", "audio/mp3" -> "mp3"
        "audio/mp4", "audio/aac" -> "m4a"
        "audio/ogg", "audio/opus" -> "ogg"
        "audio/flac" -> "flac"
        "audio/wav", "audio/x-wav" -> "wav"
        else -> "audio"
    }
    return "$name.$extension"
}
