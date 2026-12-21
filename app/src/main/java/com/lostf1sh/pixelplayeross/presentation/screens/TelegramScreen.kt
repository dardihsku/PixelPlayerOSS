package com.lostf1sh.pixelplayeross.presentation.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import coil.compose.AsyncImage
import java.io.File

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TelegramScreen() {
    val context = LocalContext.current
    val state by TelegramClientManager.state.collectAsState()
    val chats by TelegramClientManager.chats.collectAsState()
    val selectedChatIds by TelegramClientManager.selectedChatIds.collectAsState()
    val messages by TelegramClientManager.messages.collectAsState()
    val downloads by TelegramClientManager.downloads.collectAsState()
    val messagesLoading by TelegramClientManager.messagesLoading.collectAsState()
    val messagesError by TelegramClientManager.messagesError.collectAsState()
    val canLoadMoreMessages by TelegramClientManager.canLoadMoreMessages.collectAsState()
    var input by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var selectionConfirmed by rememberSaveable { mutableStateOf(false) }
    var activeChatId by rememberSaveable { mutableStateOf<Long?>(null) }
    var messageFilter by rememberSaveable { mutableStateOf("Messages") }
    var selectedMessageIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val listState = remember(activeChatId, messageFilter) { LazyListState() }
    val callbackAnswer by TelegramClientManager.callbackAnswer.collectAsState()
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val chatId = activeChatId
        if (uri != null && chatId != null) TelegramClientManager.sendAudio(context, chatId, uri)
    }

    LaunchedEffect(Unit) { TelegramClientManager.start(context) }
    LaunchedEffect(state.step) {
        if (state.step == TelegramLoginStep.CONNECTED) {
            selectionConfirmed = TelegramClientManager.isChatSelectionConfirmed()
        }
    }
    // Load older messages when the user scrolls near the top.
    LaunchedEffect(listState) {
        snapshotFlow {
            val info = listState.layoutInfo
            listState.isScrollInProgress &&
                (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 3
        }.collect { nearTop -> if (nearTop) TelegramClientManager.loadMoreMessages() }
    }
    // Follow new messages only if already at the bottom.
    LaunchedEffect(messages.lastOrNull()?.id) {
        if (listState.firstVisibleItemIndex <= 1) listState.scrollToItem(0)
    }
    LaunchedEffect(callbackAnswer) {
        callbackAnswer?.let { answer ->
            if (answer.text.isNotBlank()) Toast.makeText(context, answer.text, Toast.LENGTH_LONG).show()
            if (answer.url.isNotBlank()) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(answer.url))) }
            TelegramClientManager.clearCallbackAnswer()
        }
    }
    LaunchedEffect(messagesError) {
        if (!messagesError.isNullOrBlank()) Toast.makeText(context, messagesError, Toast.LENGTH_LONG).show()
    }

    val fieldLabel = when (state.step) {
        TelegramLoginStep.PHONE -> "Phone number"
        TelegramLoginStep.CODE -> "Telegram login code"
        TelegramLoginStep.EMAIL -> "Email address"
        TelegramLoginStep.EMAIL_CODE -> "Email verification code"
        TelegramLoginStep.PASSWORD -> "Two-step verification password"
        else -> ""
    }

    Column(
        modifier = Modifier.fillMaxSize().imePadding().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.step != TelegramLoginStep.CONNECTED) {
            Text("Connect your Telegram account", style = MaterialTheme.typography.headlineSmall)
            Text(
                state.message,
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.step == TelegramLoginStep.ERROR) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (state.step == TelegramLoginStep.INITIALIZING) {
                androidx.compose.material3.CircularProgressIndicator()
            }
            if (fieldLabel.isNotEmpty()) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(fieldLabel) },
                    placeholder = { Text(when (state.step) {
                        TelegramLoginStep.PHONE -> "+country code and phone number"
                        TelegramLoginStep.CODE -> "Enter the code from Telegram"
                        TelegramLoginStep.EMAIL -> "name@example.com"
                        TelegramLoginStep.EMAIL_CODE -> "Enter the email code"
                        else -> "Enter your Telegram password"
                    }) },
                    singleLine = true,
                    visualTransformation = if (state.step == TelegramLoginStep.PASSWORD) PasswordVisualTransformation() else VisualTransformation.None
                )
                Button(onClick = {
                    when (state.step) {
                        TelegramLoginStep.PHONE -> TelegramClientManager.submitPhone(input)
                        TelegramLoginStep.CODE -> TelegramClientManager.submitCode(input)
                        TelegramLoginStep.EMAIL -> TelegramClientManager.submitEmail(input)
                        TelegramLoginStep.EMAIL_CODE -> TelegramClientManager.submitEmailCode(input)
                        TelegramLoginStep.PASSWORD -> TelegramClientManager.submitPassword(input)
                        else -> Unit
                    }
                    input = ""
                }, enabled = input.isNotBlank()) {
                    Text(if (state.step == TelegramLoginStep.PHONE) "Send login code" else "Continue")
                }
            }
        } else if (activeChatId != null) {
            val chat = chats.firstOrNull { it.id == activeChatId }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(chat?.title ?: "Telegram chat", style = MaterialTheme.typography.titleLarge)
                OutlinedButton(onClick = {
                    activeChatId = null
                    selectedMessageIds = emptySet()
                }) { Text("Back") }
            }
            if (selectedMessageIds.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(selectedMessageIds.size.toString() + " songs selected", style = MaterialTheme.typography.titleSmall)
                        OutlinedButton(onClick = { selectedMessageIds = emptySet() }) { Text("Cancel") }
                    }
                    val selectedMessages = messages.filter { it.id in selectedMessageIds }
                    val selectedAudioIds = selectedMessages
                        .filter { it.mimeType?.startsWith("audio/") == true }
                        .mapNotNull { it.fileId }
                        .distinct()
                    if (selectedAudioIds.isNotEmpty()) {
                        Button(
                            onClick = {
                                TelegramAudioDownloadWorker.enqueue(context, selectedAudioIds)
                                selectedMessageIds = emptySet()
                                Toast.makeText(
                                    context,
                                    "Queued ${selectedAudioIds.size} song(s). They'll be downloaded and added to your music library in the background.",
                                    Toast.LENGTH_LONG
                                ).show()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Download & add to library")
                        }
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Messages", "Media", "Links").forEach { filter ->
                        if (messageFilter == filter) Button(onClick = { messageFilter = filter }) { Text(filter) }
                        else OutlinedButton(onClick = {
                            messageFilter = filter
                            selectedMessageIds = emptySet()
                            TelegramClientManager.loadSharedMessages(activeChatId!!, filter)
                        }) { Text(filter) }
                    }
                }
            }
            val visibleMessages = when (messageFilter) {
                "Media" -> messages.filter { it.fileId != null }
                else -> messages
            }
            if (messagesError != null) {
                Text(messagesError ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            if (messagesLoading && visibleMessages.isEmpty()) {
                Text("Loading messages…", style = MaterialTheme.typography.bodyMedium)
            } else if (!messagesLoading && visibleMessages.isEmpty()) {
                Text(
                    when (messageFilter) {
                        "Media" -> "No shared media found in this chat."
                        "Links" -> "No shared links found in this chat."
                        else -> "No messages yet."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
            LazyColumn(
                state = listState,
                reverseLayout = true,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom)
            ) {
                items(visibleMessages.asReversed(), key = { it.id }) { message ->
                    val isSelected = message.id in selectedMessageIds
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                            .background(
                                if (isSelected) MaterialTheme.colorScheme.secondaryContainer
                                else if (message.outgoing) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceVariant,
                                RoundedCornerShape(16.dp)
                            )
                            .combinedClickable(
                                onClick = {
                                    if (message.mimeType?.startsWith("audio/") == true && selectedMessageIds.isNotEmpty()) {
                                        selectedMessageIds = if (isSelected) selectedMessageIds - message.id else selectedMessageIds + message.id
                                    }
                                },
                                onLongClick = {
                                    if (message.mimeType?.startsWith("audio/") == true) {
                                        selectedMessageIds = selectedMessageIds + message.id
                                    }
                                }
                            )
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isSelected) Text("Selected", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(message.text, style = MaterialTheme.typography.bodyLarge)
                        message.fileId?.let { fileId ->
                            val download = downloads[fileId]
                            val completedPath = download?.path?.takeIf { download.isComplete && it.isNotBlank() }
                            if (message.mimeType?.startsWith("audio/") == true) {
                                val thumbnailPath = message.thumbnailFileId?.let { downloads[it] }?.let { if (it.isComplete) it.path else null }?.takeIf { it.isNotBlank() }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Surface(
                                        modifier = Modifier.size(68.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant
                                    ) {
                                        if (thumbnailPath != null) {
                                            AsyncImage(model = File(thumbnailPath), contentDescription = "Album cover")
                                        } else {
                                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                                Text("♫", style = MaterialTheme.typography.headlineMedium)
                                            }
                                        }
                                    }
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(message.audioTitle?.takeIf { it.isNotBlank() } ?: message.fileName ?: "Audio", style = MaterialTheme.typography.titleSmall)
                                        if (!message.audioPerformer.isNullOrBlank()) Text(message.audioPerformer, style = MaterialTheme.typography.bodySmall)
                                        Text(if (download?.isComplete == true) "Downloaded in PixelPlayer" else "Telegram audio", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        if (download?.isDownloading == true) {
                                            val fraction = if (download.totalBytes > 0L) (download.downloadedBytes.toFloat() / download.totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                                            LinearProgressIndicator(progress = fraction, modifier = Modifier.fillMaxWidth())
                                            Text(if (download.totalBytes > 0L) (download.downloadedBytes / 1024).toString() + " KB / " + (download.totalBytes / 1024).toString() + " KB" else "Downloading…", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                    if (download?.isComplete == true) {
                                        OutlinedButton(onClick = { TelegramClientManager.openDownloadedFile(context, fileId) }) { Text("Open") }
                                    } else if (download?.isDownloading == true) {
                                        Text("Queued", style = MaterialTheme.typography.labelSmall)
                                    } else {
                                        OutlinedButton(onClick = {
                                            TelegramAudioDownloadWorker.enqueue(context, listOf(fileId))
                                            Toast.makeText(context, "Song queued for background download.", Toast.LENGTH_SHORT).show()
                                        }) { Text("Download") }
                                    }
                                }
                            } else if (completedPath != null && message.mimeType?.startsWith("image/") == true) {
                                AsyncImage(
                                    model = File(completedPath),
                                    contentDescription = message.fileName ?: "Telegram image",
                                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp)
                                )
                                OutlinedButton(onClick = { TelegramClientManager.openDownloadedFile(context, fileId) }) { Text("Open " + (message.fileName ?: "media")) }
                            } else if (download?.isDownloading == true) {
                                val fraction = if (download.totalBytes > 0L) (download.downloadedBytes.toFloat() / download.totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
                                LinearProgressIndicator(progress = fraction, modifier = Modifier.fillMaxWidth())
                                Text("Downloading…", style = MaterialTheme.typography.labelSmall)
                                OutlinedButton(onClick = { TelegramClientManager.pauseDownload(fileId) }) { Text("Pause download") }
                            } else if (download?.isComplete == true) {
                                OutlinedButton(onClick = { TelegramClientManager.openDownloadedFile(context, fileId) }) { Text("Open " + (message.fileName ?: "media")) }
                            } else {
                                OutlinedButton(onClick = { TelegramClientManager.downloadFile(fileId) }) { Text("Download " + (message.fileName ?: "media")) }
                            }
                        }
                        message.links.forEach { url ->
                            Text(
               
