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
    val listState = rememberLazyListState()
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
    LaunchedEffect(activeChatId, messageFilter) {
        snapshotFlow { listState.isScrollInProgress to listState.firstVisibleItemIndex }.collect { position ->
            if (position.first && position.second <= 2) TelegramClientManager.loadMoreMessages()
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
                        Text(selectedMessageIds.size.toString() + " selected", style = MaterialTheme.typography.titleSmall)
                        OutlinedButton(onClick = { selectedMessageIds = emptySet() }) { Text("Cancel") }
                    }
                    val selectedMessages = messages.filter { it.id in selectedMessageIds }
                    val selectedAudioIds = selectedMessages.filter { it.mimeType?.startsWith("audio/") == true }.mapNotNull { it.fileId }
                    val downloadedAudioIds = selectedMessages.filter { it.mimeType?.startsWith("audio/") == true && it.fileId?.let { id -> downloads[id]?.isComplete == true } == true }.mapNotNull { it.fileId }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedButton(onClick = {
                            val selectedText = selectedMessages.joinToString("\n\n") { it.text }
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("Telegram messages", selectedText))
                        }) { Text("Copy") }
                        OutlinedButton(onClick = {
                            val selectedText = selectedMessages.joinToString("\n\n") { it.text }
                            runCatching {
                                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, selectedText), "Share messages"))
                            }
                        }) { Text("Share") }
                    }
                    if (selectedAudioIds.isNotEmpty() || downloadedAudioIds.isNotEmpty()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (selectedAudioIds.isNotEmpty()) {
                                Button(onClick = {
                                    TelegramAudioDownloadWorker.enqueue(context, selectedAudioIds)
                                    selectedMessageIds = emptySet()
                                    Toast.makeText(context, "Queued ${selectedAudioIds.size} song(s). Downloads continue in the background.", Toast.LENGTH_LONG).show()
                                }) { Text("Download selected") }
                            }
                            if (downloadedAudioIds.isNotEmpty()) {
                                OutlinedButton(onClick = {
                                    TelegramClientManager.exportDownloadedAudiosToPhone(context, downloadedAudioIds)
                                    selectedMessageIds = emptySet()
                                }) { Text("Export selected") }
                            }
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
                modifier = Modifier.weight(1f).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(visibleMessages, key = { it.id }) { message ->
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
                                    if (selectedMessageIds.isNotEmpty()) {
                                        selectedMessageIds = if (isSelected) selectedMessageIds - message.id else selectedMessageIds + message.id
                                    }
                                },
                                onLongClick = {
                                    selectedMessageIds = selectedMessageIds + message.id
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
                                url,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                                }
                            )
                        }
                        message.buttonRows.forEach { row ->
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                row.forEach { button ->
                                    OutlinedButton(
                                        modifier = Modifier.weight(1f),
                                        onClick = {
                                            when {
                                                button.url != null -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(button.url))) }
                                                button.actionType.startsWith("request_") -> Toast.makeText(context, "This Telegram button requires a device permission or picker that isn't available in this interface yet.", Toast.LENGTH_LONG).show()
                                                else -> TelegramClientManager.pressButton(message.chatId, message.id, button)
                                            }
                                        }
                                    ) { Text(button.label) }
                                }
                            }
                        }
                        Text(if (message.outgoing) "You" else "Telegram", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (messagesLoading && visibleMessages.isNotEmpty()) {
                    item { Text("Loading older messages…", style = MaterialTheme.typography.labelSmall) }
                }
                if (canLoadMoreMessages && !messagesLoading) {
                    item {
                        OutlinedButton(onClick = { TelegramClientManager.loadMoreMessages() }, modifier = Modifier.fillMaxWidth()) {
                            Text(if (messageFilter == "Media") "Load more shared media" else if (messageFilter == "Links") "Load more links" else "Load older messages")
                        }
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { audioPicker.launch("audio/*") }) { Text("Audio") }
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Message") },
                    maxLines = 4
                )
                Button(onClick = {
                    TelegramClientManager.sendText(activeChatId!!, draft)
                    draft = ""
                }, enabled = draft.isNotBlank()) { Text("Send") }
            }
        } else if (!selectionConfirmed) {
            Text("Choose chats", style = MaterialTheme.typography.headlineSmall)
            Text(
                "Select the Telegram chats you want to show in PixelPlayer. This only changes this app's list; it won't delete or archive anything in Telegram.",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(selectedChatIds.size.toString() + " selected", style = MaterialTheme.typography.labelLarge)
            if (chats.isEmpty()) Text("Loading your Telegram chats…", style = MaterialTheme.typography.bodyMedium)
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(chats, key = { it.id }) { chat ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(chat.title, style = MaterialTheme.typography.bodyLarge)
                            Text("Show in PixelPlayer", style = MaterialTheme.typography.bodySmall)
                        }
                        Checkbox(checked = chat.id in selectedChatIds, onCheckedChange = { TelegramClientManager.setChatSelected(chat.id, it) })
                    }
                }
            }
            Button(
                onClick = {
                    selectionConfirmed = true
                    TelegramClientManager.setChatSelectionConfirmed(true)
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = selectedChatIds.isNotEmpty()
            ) { Text("Proceed") }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Chats", style = MaterialTheme.typography.headlineSmall)
                    Text("Your Telegram conversations", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OutlinedButton(onClick = {
                    selectionConfirmed = false
                    TelegramClientManager.setChatSelectionConfirmed(false)
                }) { Text("Edit") }
            }
            val visibleChats = chats.filter { it.id in selectedChatIds }
            if (visibleChats.isEmpty()) Text("No chats selected. Choose chats to display.")
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(visibleChats, key = { it.id }) { chat ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                activeChatId = chat.id
                                messageFilter = "Messages"
                                selectedMessageIds = emptySet()
                                TelegramClientManager.openChat(chat.id)
                            }
                            .padding(horizontal = 2.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            modifier = Modifier.size(52.dp),
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    chat.title.trim().take(1).uppercase(),
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(chat.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                if (chat.lastMessageDate > 0) {
                                    Text(
                                        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(chat.lastMessageDate * 1000L)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Text(
                                chat.lastMessage.ifBlank { "Open conversation" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1
                            )
                        }
                        if (chat.unreadCount > 0) {
                            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primary) {
                                Text(
                                    chat.unreadCount.toString(),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                }
            }
        }
    }
}
