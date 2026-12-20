package com.lostf1sh.pixelplayeross.presentation.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun TelegramScreen() {
    val context = LocalContext.current
    val state by TelegramClientManager.state.collectAsState()
    val chats by TelegramClientManager.chats.collectAsState()
    val selectedChatIds by TelegramClientManager.selectedChatIds.collectAsState()
    val messages by TelegramClientManager.messages.collectAsState()
    var input by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf("") }
    var selectionConfirmed by rememberSaveable { mutableStateOf(false) }
    var activeChatId by rememberSaveable { mutableStateOf<Long?>(null) }
    var messageFilter by rememberSaveable { mutableStateOf("Messages") }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val chatId = activeChatId
        if (uri != null && chatId != null) TelegramClientManager.sendAudio(context, chatId, uri)
    }

    LaunchedEffect(Unit) { TelegramClientManager.start(context) }

    val fieldLabel = when (state.step) {
        TelegramLoginStep.PHONE -> "Phone number"
        TelegramLoginStep.CODE -> "Telegram login code"
        TelegramLoginStep.EMAIL -> "Email address"
        TelegramLoginStep.EMAIL_CODE -> "Email verification code"
        TelegramLoginStep.PASSWORD -> "Two-step verification password"
        else -> ""
    }

    Column(modifier = Modifier.fillMaxSize().imePadding().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.step != TelegramLoginStep.CONNECTED) {
            Text("Telegram", style = MaterialTheme.typography.headlineMedium)
            Text(state.message, style = MaterialTheme.typography.bodyMedium)
            if (fieldLabel.isNotEmpty()) {
                OutlinedTextField(
                    value = input, onValueChange = { input = it }, modifier = Modifier.fillMaxWidth(),
                    label = { Text(fieldLabel) }, singleLine = true,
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
                OutlinedButton(onClick = { activeChatId = null }) { Text("Back") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Messages", "Media", "Links").forEach { filter ->
                    if (messageFilter == filter) Button(onClick = { messageFilter = filter }) { Text(filter) }
                    else OutlinedButton(onClick = { messageFilter = filter }) { Text(filter) }
                }
            }
            val visibleMessages = when (messageFilter) {
                "Media" -> messages.filter { it.fileId != null }
                "Links" -> messages.filter { it.links.isNotEmpty() }
                else -> messages
            }
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(visibleMessages, key = { it.id }) { message ->
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                            .background(if (message.outgoing) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(message.text, style = MaterialTheme.typography.bodyLarge)
                        if (message.fileId != null) {
                            OutlinedButton(onClick = { TelegramClientManager.downloadFile(message.fileId) }) {
                                Text("Download ${message.fileName ?: "media"}")
                            }
                        }
                        message.links.forEach { url ->
                            Text(url, color = MaterialTheme.colorScheme.primary, modifier = Modifier.clickable {
                                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                            })
                        }
                        message.buttons.forEach { button ->
                            OutlinedButton(onClick = {
                                if (button.url != null) {
                                    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(button.url))) }
                                } else TelegramClientManager.pressButton(message.chatId, message.id, button)
                            }) { Text(button.label) }
                        }
                        Text(if (message.outgoing) "You" else "Telegram", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { audioPicker.launch("audio/*") }) { Text("Audio") }
                OutlinedTextField(value = draft, onValueChange = { draft = it }, modifier = Modifier.weight(1f), placeholder = { Text("Message") }, maxLines = 4)
                Button(onClick = { TelegramClientManager.sendText(activeChatId!!, draft); draft = "" }, enabled = draft.isNotBlank()) { Text("Send") }
            }
        } else if (!selectionConfirmed) {
            Text("Choose chats", style = MaterialTheme.typography.headlineSmall)
            Text("Select the Telegram chats you want to show in PixelPlayer. This only changes this app's list; it won't delete or archive anything in Telegram.", style = MaterialTheme.typography.bodyMedium)
            Text("${selectedChatIds.size} selected", style = MaterialTheme.typography.labelLarge)
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(chats, key = { it.id }) { chat ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(modifier = Modifier.weight(1f)) { Text(chat.title, style = MaterialTheme.typography.bodyLarge); Text("Show in PixelPlayer", style = MaterialTheme.typography.bodySmall) }
                        Checkbox(checked = chat.id in selectedChatIds, onCheckedChange = { TelegramClientManager.setChatSelected(chat.id, it) })
                    }
                }
            }
            Button(onClick = { selectionConfirmed = true }, modifier = Modifier.fillMaxWidth(), enabled = selectedChatIds.isNotEmpty()) { Text("Proceed") }
        } else {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Chats", style = MaterialTheme.typography.headlineSmall)
                OutlinedButton(onClick = { selectionConfirmed = false }) { Text("Change chats") }
            }
            val visibleChats = chats.filter { it.id in selectedChatIds }
            if (visibleChats.isEmpty()) Text("No chats selected. Choose chats to display.")
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(visibleChats, key = { it.id }) { chat ->
                    Card(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).clickable {
                            activeChatId = chat.id
                            messageFilter = "Messages"
                            TelegramClientManager.openChat(chat.id)
                        },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Text(chat.title, modifier = Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}
