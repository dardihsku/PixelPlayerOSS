package com.lostf1sh.pixelplayeross.presentation.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@Composable
fun TelegramScreen() {
    val context = LocalContext.current
    val state by TelegramClientManager.state.collectAsState()
    val chats by TelegramClientManager.chats.collectAsState()
    val selectedChatIds by TelegramClientManager.selectedChatIds.collectAsState()
    var input by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        TelegramClientManager.start(context)
    }

    val fieldLabel = when (state.step) {
        TelegramLoginStep.PHONE -> "Phone number (e.g. +212...)"
        TelegramLoginStep.CODE -> "Telegram login code"
        TelegramLoginStep.EMAIL -> "Email address"
        TelegramLoginStep.EMAIL_CODE -> "Email verification code"
        TelegramLoginStep.PASSWORD -> "Two-step verification password"
        else -> ""
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text("Telegram", style = MaterialTheme.typography.headlineMedium)
        Text(state.message, style = MaterialTheme.typography.bodyMedium)

        if (fieldLabel.isNotEmpty()) {
            OutlinedTextField(
                value = input,
                onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text(fieldLabel) },
                singleLine = true,
                visualTransformation = if (state.step == TelegramLoginStep.PASSWORD) {
                    PasswordVisualTransformation()
                } else {
                    androidx.compose.ui.text.input.VisualTransformation.None
                }
            )

            Button(
                onClick = {
                    when (state.step) {
                        TelegramLoginStep.PHONE -> TelegramClientManager.submitPhone(input)
                        TelegramLoginStep.CODE -> TelegramClientManager.submitCode(input)
                        TelegramLoginStep.EMAIL -> TelegramClientManager.submitEmail(input)
                        TelegramLoginStep.EMAIL_CODE -> TelegramClientManager.submitEmailCode(input)
                        TelegramLoginStep.PASSWORD -> TelegramClientManager.submitPassword(input)
                        else -> Unit
                    }
                    input = ""
                },
                enabled = input.isNotBlank()
            ) {
                Text(
                    when (state.step) {
                        TelegramLoginStep.PHONE -> "Send login code"
                        TelegramLoginStep.CODE, TelegramLoginStep.EMAIL_CODE -> "Verify code"
                        TelegramLoginStep.EMAIL -> "Continue"
                        TelegramLoginStep.PASSWORD -> "Log in"
                        else -> "Continue"
                    }
                )
            }
        }

        if (state.step == TelegramLoginStep.CONNECTED) {
            Text(
                "You're signed in. Your Telegram session is stored privately on this device.",
                style = MaterialTheme.typography.bodyMedium
            )
            Text(
                "Choose which chats should appear in PixelPlayer:",
                style = MaterialTheme.typography.titleMedium
            )

            if (chats.isEmpty()) {
                Text(
                    "Loading your Telegram chats… If this stays empty, reopen this screen and try again.",
                    style = MaterialTheme.typography.bodyMedium
                )
            } else {
                Text(
                    "${selectedChatIds.size} selected",
                    style = MaterialTheme.typography.bodySmall
                )
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(chats, key = { it.id }) { chat ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(chat.title, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Show in PixelPlayer",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Checkbox(
                                checked = chat.id in selectedChatIds,
                                onCheckedChange = { checked ->
                                    TelegramClientManager.setChatSelected(chat.id, checked)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
