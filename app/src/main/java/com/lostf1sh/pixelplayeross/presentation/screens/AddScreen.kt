package com.lostf1sh.pixelplayeross.presentation.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun AddScreen(onTelegramClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Add",
            style = MaterialTheme.typography.headlineMedium
        )

        Text(
            text = "Connect your favourite services.",
            style = MaterialTheme.typography.bodyMedium
        )

        Button(
            onClick = onTelegramClick,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Telegram")
        }

        Text(
            text = "Connect your Telegram account to access your chats.",
            style = MaterialTheme.typography.bodyMedium
        )
    }
}
