package com.lostf1sh.pixelplayeross.presentation.screens

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.webkit.URLUtil
import android.widget.Toast
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

// Telegram's official web client handles sign-in and its own chat interface.
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TelegramWebScreen() {
    val context = LocalContext.current
    var browser by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }

    BackHandler(enabled = canGoBack) { browser?.goBack() }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { browser?.goBack() }, enabled = canGoBack) { Text("Back") }
            Text("Telegram", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = {
                failed = false
                browser?.loadUrl("https://web.telegram.org/k/")
            }) { Text("Reload") }
        }
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (failed) Text("Telegram could not load. Check your connection and reload.", Modifier.padding(12.dp))
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    CookieManager.getInstance().setAcceptCookie(true)
                    setDownloadListener { url, userAgent, disposition, mimeType, _ ->
                        // Download only direct HTTPS files from Telegram Web. Blob URLs
                        // cannot be handled by Android's DownloadManager.
                        val uri = android.net.Uri.parse(url)
                        if (uri.scheme == "https" && (uri.host == "web.telegram.org" || uri.host?.endsWith(".telegram.org") == true || uri.host == "telegram.org" || uri.host?.endsWith(".telegram-cdn.org") == true || uri.host == "telegram-cdn.org")) {
                            runCatching {
                                val name = URLUtil.guessFileName(url, disposition, mimeType)
                                val request = DownloadManager.Request(uri)
                                    .setTitle(name)
                                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                    .setDestinationInExternalPublicDir(Environment.DIRECTORY_MUSIC, name)
                                CookieManager.getInstance().getCookie(url)?.let {
                                    request.addRequestHeader("Cookie", it)
                                }
                                if (!userAgent.isNullOrBlank()) request.addRequestHeader("User-Agent", userAgent)
                                val manager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                                manager.enqueue(request)
                                Toast.makeText(context, "Download queued", Toast.LENGTH_SHORT).show()
                            }.onFailure {
                                Toast.makeText(context, "Could not start download", Toast.LENGTH_LONG).show()
                            }
                        } else {
                            Toast.makeText(context, "This download link is not supported", Toast.LENGTH_LONG).show()
                        }
                    }
                    webChromeClient = WebChromeClient()
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val uri = request.url
                            val host = uri.host?.lowercase().orEmpty()
                            if (uri.scheme == "https" && host == "web.telegram.org") return false
                            if (request.isForMainFrame && uri.scheme == "https") {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                            }
                            return true
                        }
                        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                            loading = true
                            failed = false
                        }
                        override fun onPageFinished(view: WebView, url: String?) {
                            loading = false
                            canGoBack = view.canGoBack()
                            CookieManager.getInstance().flush()
                            view.evaluateJavascript(TELEGRAM_SELECTION_DOWNLOAD_SCRIPT, null)
                        }
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                            if (request.isForMainFrame) {
                                loading = false
                                failed = true
                            }
                        }
                    }
                    browser = this
                    loadUrl("https://web.telegram.org/k/")
                }
            },
            onRelease = { view ->
                CookieManager.getInstance().flush()
                browser = null
                view.stopLoading()
                view.destroy()
            }
        )
    }
}

/**
 * Adds a download action to Telegram Web K's message-selection toolbar.
 * Telegram resolves selected messages using the already authenticated WebView.
 */
private val TELEGRAM_SELECTION_DOWNLOAD_SCRIPT = """
(function () {
    if (window.__pixelPlayerTelegramBatchDownloadInstalled) return;
    window.__pixelPlayerTelegramBatchDownloadInstalled = true;

    function installButton() {
        const bars = Array.from(document.querySelectorAll('.selection-container'));
        const bar = bars.find((node) => node.getClientRects().length > 0);
        if (!bar || bar.querySelector('#pixelplayer-download-selected')) return;

        const button = document.createElement('button');
        button.id = 'pixelplayer-download-selected';
        button.type = 'button';
        button.className = 'btn-primary btn-transparent text-bold';
        button.title = 'Download selected songs';
        button.textContent = '↓ Download';
        button.style.cssText = 'margin-inline-start:8px;white-space:nowrap;cursor:pointer;';
        button.addEventListener('click', async function () {
            const originalLabel = button.textContent;
            button.disabled = true;
            try {
                const selection = window.appImManager && window.appImManager.chat &&
                    window.appImManager.chat.selection;
                const manager = window.appDownloadManager;
                if (!selection || !manager || typeof manager.downloadToDisc !== 'function') {
                    button.textContent = 'Unavailable';
                    return;
                }
                const messages = await selection.getSelectedMessages();
                const songs = (messages || []).filter(function (message) {
                    const attrs = message && message.media && message.media.document &&
                        message.media.document.attributes;
                    return Array.isArray(attrs) && attrs.some(function (attribute) {
                        return attribute && attribute._ === 'documentAttributeAudio' && !attribute.voice;
                    });
                });
                if (!songs.length) {
                    button.textContent = 'No songs selected';
                    return;
                }
                for (let index = 0; index < songs.length; index++) {
                    button.textContent = 'Downloading ' + (index + 1) + '/' + songs.length;
                    await manager.downloadToDisc({ media: songs[index].media });
                }
                button.textContent = 'Downloads started';
            } catch (error) {
                console.error('[PixelPlayer] Telegram batch download failed', error);
                button.textContent = 'Download failed';
            } finally {
                setTimeout(function () {
                    button.disabled = false;
                    button.textContent = originalLabel;
                }, 2500);
            }
        });
        bar.appendChild(button);
    }

    const observer = new MutationObserver(installButton);
    observer.observe(document.documentElement, { childList: true, subtree: true });
    installButton();
})();
""".trimIndent()
