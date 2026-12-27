package com.lostf1sh.pixelplayeross.presentation.screens

import android.annotation.SuppressLint
import android.Manifest
import android.app.DownloadManager
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.URLUtil
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.lostf1sh.pixelplayeross.presentation.components.MiniPlayerHeight
import com.lostf1sh.pixelplayeross.presentation.components.MiniPlayerBottomSpacer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

// Telegram's official web client handles sign-in and its own chat interface.
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun TelegramWebScreen(reserveMiniPlayerSpace: Boolean = false) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    val downloadScript = remember(context) {
        context.applicationContext.assets.open("telegram_selection_download.js")
            .bufferedReader()
            .use { it.readText() }
    }
    var browser by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> browser?.let { webView ->
                    TelegramWebDownloadCoordinator.persistCurrentState(context, webView)
                    if (!TelegramWebDownloadCoordinator.isBatchActive()) webView.onPause()
                }
                Lifecycle.Event.ON_RESUME -> browser?.apply {
                    onResume()
                    resumeTimers()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Keep the web page clear of the mini player even while the keyboard is open.
    // The IME inset and player clearance are separate occupied areas.
    val playerClearance = if (reserveMiniPlayerSpace) {
        MiniPlayerHeight + MiniPlayerBottomSpacer
    } else 0.dp

    BackHandler(enabled = canGoBack) { browser?.goBack() }
    Column(Modifier.fillMaxSize().imePadding().padding(bottom = playerClearance)) {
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
                val retainedWebView = TelegramWebDownloadCoordinator.acquireRetainedWebView()
                val webView = retainedWebView ?: WebView(ctx.applicationContext)
                var restoredFromDisk = false
                val bridgeToken = TelegramWebDownloadCoordinator.bridgeToken(webView)
                val pageDownloadScript = downloadScript.replace(
                    "__PIXELPLAYER_BRIDGE_TOKEN__",
                    bridgeToken
                )
                webView.apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    CookieManager.getInstance().setAcceptCookie(true)
                    removeJavascriptInterface("PixelPlayerTelegramDownloads")
                    addJavascriptInterface(
                        TelegramWebDownloadBridge(ctx.applicationContext, bridgeToken) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        },
                        "PixelPlayerTelegramDownloads"
                    )
                    setDownloadListener { url, userAgent, disposition, mimeType, _ ->
                        val uri = android.net.Uri.parse(url)
                        val host = uri.host?.lowercase().orEmpty()
                        val trustedTelegramHost = host == "telegram.org" ||
                            host.endsWith(".telegram.org") ||
                            host == "telegram-cdn.org" ||
                            host.endsWith(".telegram-cdn.org")
                        if (uri.scheme != "https" || !trustedTelegramHost) {
                            Toast.makeText(context, "This download link is not supported.", Toast.LENGTH_LONG).show()
                            return@setDownloadListener
                        }
                        try {
                            val name = URLUtil.guessFileName(url, disposition, mimeType)
                            val request = DownloadManager.Request(uri)
                                .setTitle(name)
                                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                                .setDestinationInExternalPublicDir(Environment.DIRECTORY_MUSIC, name)
                            CookieManager.getInstance().getCookie(url)?.let {
                                request.addRequestHeader("Cookie", it)
                            }
                            if (!userAgent.isNullOrBlank()) request.addRequestHeader("User-Agent", userAgent)
                            val manager = context.getSystemService(DownloadManager::class.java)
                            manager.enqueue(request)
                            Toast.makeText(context, "Download queued.", Toast.LENGTH_SHORT).show()
                        } catch (error: Exception) {
                            Toast.makeText(
                                context,
                                "Could not start download: ${error.message ?: "storage error"}",
                                Toast.LENGTH_LONG
                            ).show()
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
                            if (restoredFromDisk) {
                                TelegramWebDownloadCoordinator.restoreScrollPosition(context, view)
                                restoredFromDisk = false
                            }
                            if (url?.let(android.net.Uri::parse)?.host == "web.telegram.org") {
                                view.evaluateJavascript(pageDownloadScript, null)
                            }
                        }
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                            if (request.isForMainFrame) {
                                loading = false
                                failed = true
                            }
                        }
                    }
                    browser = this
                    if (retainedWebView != null && getUrl().isNullOrBlank().not()) {
                        loading = false
                        failed = false
                        canGoBack = canGoBack()
                    }
                    if (retainedWebView == null || getUrl().isNullOrBlank()) {
                        if (retainedWebView == null) {
                            restoredFromDisk = TelegramWebDownloadCoordinator.restoreWebViewState(
                                ctx.applicationContext,
                                this
                            )
                        }
                        if (!restoredFromDisk) {
                            val restoredUrl = TelegramWebDownloadCoordinator.lastWebUrl(ctx.applicationContext)
                                ?.takeIf { it.let(android.net.Uri::parse).host == "web.telegram.org" }
                            loadUrl(restoredUrl ?: "https://web.telegram.org/k/")
                        }
                    } else {
                        onResume()
                        resumeTimers()
                        if (getUrl()?.let(android.net.Uri::parse)?.host == "web.telegram.org") {
                            evaluateJavascript(pageDownloadScript, null)
                        }
                    }
                }
            },
            onRelease = { view ->
                val batchActive = TelegramWebDownloadCoordinator.isBatchActive()
                if (!batchActive) view.onPause()
                browser = null
                view.webViewClient = WebViewClient()
                view.webChromeClient = WebChromeClient()
                view.setDownloadListener(null)
                if (!batchActive) view.removeJavascriptInterface("PixelPlayerTelegramDownloads")
                TelegramWebDownloadCoordinator.retainReleasedWebView(view)
            }
        )
    }
}
