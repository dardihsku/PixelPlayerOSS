package com.lostf1sh.pixelplayeross.presentation.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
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

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SpotifyWebScreen() {
    val context = LocalContext.current
    var browser by remember { mutableStateOf<WebView?>(null) }
    var pageUrl by remember { mutableStateOf("https://open.spotify.com/") }
    var canGoBack by remember { mutableStateOf(false) }
    val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager

    BackHandler(enabled = canGoBack) {
        browser?.goBack()
    }
    Column(Modifier.fillMaxSize().imePadding()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = { browser?.goBack() }, enabled = canGoBack) { Text("Back") }
            Text("Spotify", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = {
                runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://accounts.spotify.com/login")))
                }
            }) { Text("Login in browser") }
            TextButton(onClick = {
                val url = pageUrl
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Spotify link", url))
            }) { Text("Copy link") }
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, pageUrl)
                }
                context.startActivity(Intent.createChooser(send, "Share Spotify link"))
            }) { Text("Share") }
        }
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    CookieManager.getInstance().setAcceptCookie(true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val uri = request.url
                            val host = uri.host?.lowercase().orEmpty()
                            val allowed = uri.scheme == "https" && (host == "spotify.com" || host.endsWith(".spotify.com"))
                            // Open Spotify authentication in the browser if it cannot run in WebView.
                            if (request.isForMainFrame && uri.scheme == "https" && host == "accounts.spotify.com") {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                                return true
                            }
                            if (allowed) return false
                            if (uri.scheme == "https" && request.isForMainFrame) {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                            }
                            return true
                        }
                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                            super.doUpdateVisitedHistory(view, url, isReload)
                            if (url != null && Uri.parse(url).host == "open.spotify.com") pageUrl = url
                            canGoBack = view.canGoBack()
                        }
                        override fun onPageFinished(view: WebView, url: String?) {
                            super.onPageFinished(view, url)
                            if (url != null && Uri.parse(url).host == "open.spotify.com") pageUrl = url
                            canGoBack = view.canGoBack()
                            CookieManager.getInstance().flush()
                        }
                    }
                    browser = this
                    loadUrl("https://open.spotify.com/")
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
