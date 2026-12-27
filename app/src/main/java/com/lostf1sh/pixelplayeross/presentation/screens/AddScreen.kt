package com.lostf1sh.pixelplayeross.presentation.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.text.style.TextOverflow
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape
import com.lostf1sh.pixelplayeross.ui.theme.RoundedSans

@Composable
fun AddScreen(paddingValues: PaddingValues = PaddingValues(), reserveMiniPlayerSpace: Boolean = false) {
    val context = LocalContext.current
    var selectedTab by rememberSaveable { mutableStateOf(0) }
    var showTelegramAccount by rememberSaveable { mutableStateOf(false) }
    var showDownloadHistory by rememberSaveable { mutableStateOf(false) }
    val automaticEnabled by SpotifyDownloadCoordinator.automaticEnabled.collectAsState()
    val requests by SpotifyDownloadCoordinator.requests.collectAsState()
    val telegramState by TelegramClientManager.state.collectAsState()
    val headerContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            SpotifyDownloadCoordinator.setAutomaticEnabled(context, true)
        } else {
            Toast.makeText(
                context,
                "Allow PixelPlayer notifications to see Spotify download progress.",
                Toast.LENGTH_LONG
            ).show()
        }
    }
    LaunchedEffect(Unit) {
        SpotifyDownloadCoordinator.initialize(context)
        TelegramClientManager.start(context)
    }

    if (showDownloadHistory) {
        AlertDialog(
            onDismissRequest = { showDownloadHistory = false },
            title = { Text("Spotify downloads") },
            text = {
                if (requests.isEmpty()) {
                    Text("No Spotify downloads yet.")
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(requests, key = SpotifyDownloadRequest::id) { request ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    request.tracks.firstOrNull()?.title
                                        ?: request.url.substringAfterLast('/'),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    spotifyRequestStatus(request),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (request.status == SpotifyDownloadStatus.FAILED) {
                                        MaterialTheme.colorScheme.error
                                    } else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (request.status == SpotifyDownloadStatus.FAILED) {
                                    Text(
                                        request.error,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    if (request.type != SpotifyLinkType.UNSUPPORTED) {
                                        TextButton(onClick = {
                                            if (SpotifyDownloadCoordinator.requestRetry(context, request.id) ==
                                                SpotifyRetryResult.REJECTED
                                            ) {
                                                Toast.makeText(
                                                    context,
                                                    "Retry could not be accepted. Check the download status and try again.",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }) {
                                            Text("Retry")
                                        }
                                    }
                                } else if (request.error.isNotBlank()) {
                                    Text(
                                        request.error,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (request.status == SpotifyDownloadStatus.DOWNLOADING) {
                                    val activeTrack = request.tracks.firstOrNull { !it.completed }
                                    val fraction = activeTrack?.let { track ->
                                        if (track.totalBytes > 0) {
                                            track.downloadedBytes.toFloat() / track.totalBytes
                                        } else 0f
                                    } ?: 0f
                                    LinearProgressIndicator(
                                        progress = { fraction.coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDownloadHistory = false }) { Text("Close") }
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = headerContainerColor
        ) {
            Column {
                TopAppBar(
                    modifier = Modifier.height(60.dp),
                    title = {
                        Text(
                            "Add Music",
                            modifier = Modifier.padding(start = 8.dp),
                            fontFamily = RoundedSans,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 36.sp,
                            letterSpacing = 0.5.sp
                        )
                    },
                    windowInsets = WindowInsets(0.dp),
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                        scrolledContainerColor = Color.Transparent
                    )
                )
                PrimaryScrollableTabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = Color.Transparent,
                    edgePadding = 12.dp,
                    indicator = {},
                    divider = {}
                ) {
                    TabAnimation(
                        index = 0,
                        title = "telegram",
                        selectedIndex = selectedTab,
                        onClick = { selectedTab = 0 }
                    ) {
                        Text(
                            "TELEGRAM",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    TabAnimation(index = 1, title = "spotify", selectedIndex = selectedTab, onClick = { selectedTab = 1 }) {
                        Text("SPOTIFY", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text("Automatic Spotify downloads", style = MaterialTheme.typography.labelLarge)
                Text(
                    if (automaticEnabled) "Checks clipboard only while PixelPlayer is active"
                    else "Copy a track or album link, then return to PixelPlayer",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(onClick = {
                showTelegramAccount = !showTelegramAccount
                if (showTelegramAccount) TelegramClientManager.start(context)
            }) {
                Text(if (telegramState.step == TelegramLoginStep.CONNECTED) "Telegram account" else "Connect")
            }
            Switch(
                checked = automaticEnabled,
                onCheckedChange = { enabled ->
                    if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        SpotifyDownloadCoordinator.setAutomaticEnabled(context, enabled)
                    }
                }
            )
        }
        if (requests.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    spotifyRequestStatus(requests.first()),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                TextButton(onClick = { showDownloadHistory = true }) { Text("Downloads") }
            }
        }
        if (showTelegramAccount) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Telegram account", modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { showTelegramAccount = false }) { Text("Back") }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { TelegramScreen() }
        } else if (selectedTab == 0) {
            // Header color behind the Surface so the rounded corners are visible.
            Box(modifier = Modifier.weight(1f).fillMaxWidth().background(headerContainerColor)) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.surface,
                shape = AbsoluteSmoothCornerShape(
                    cornerRadiusTL = 34.dp,
                    smoothnessAsPercentTL = 60,
                    cornerRadiusTR = 34.dp,
                    smoothnessAsPercentTR = 60,
                    cornerRadiusBL = 0.dp,
                    smoothnessAsPercentBL = 60,
                    cornerRadiusBR = 0.dp,
                    smoothnessAsPercentBR = 60
                )
            ) {
                Box(modifier = Modifier.fillMaxSize().padding(top = 8.dp)) {
                    Column(Modifier.fillMaxSize()) {
                        TelegramWebScreen(reserveMiniPlayerSpace = reserveMiniPlayerSpace)
                    }
                }
            }
            }
        } else {
            Box(modifier = Modifier.weight(1f).fillMaxWidth().background(headerContainerColor)) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface,
                    shape = AbsoluteSmoothCornerShape(
                        cornerRadiusTL = 34.dp, smoothnessAsPercentTL = 60,
                        cornerRadiusTR = 34.dp, smoothnessAsPercentTR = 60,
                        cornerRadiusBL = 0.dp, smoothnessAsPercentBL = 60,
                        cornerRadiusBR = 0.dp, smoothnessAsPercentBR = 60
                    )
                ) { SpotifyWebScreen(reserveMiniPlayerSpace = reserveMiniPlayerSpace) }
            }
        }
    }
}

private fun spotifyRequestStatus(request: SpotifyDownloadRequest): String {
    val trackSummary = if (request.expectedTrackCount != null) {
        " · ${request.tracks.count(SpotifyTrackProgress::completed)}/${request.expectedTrackCount} tracks"
    } else {
        ""
    }
    val state = when (request.status) {
        SpotifyDownloadStatus.WAITING_FOR_BOT -> "Waiting for Telegram bot"
        SpotifyDownloadStatus.PROCESSING -> "Processing Spotify link"
        SpotifyDownloadStatus.DOWNLOADING -> "Downloading audio"
        SpotifyDownloadStatus.COMPLETED -> "Completed"
        SpotifyDownloadStatus.FAILED -> "Failed"
    }
    return state + trackSummary
}
