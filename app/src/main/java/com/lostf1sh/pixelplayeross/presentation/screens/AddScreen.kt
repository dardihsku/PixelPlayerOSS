package com.lostf1sh.pixelplayeross.presentation.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun AddScreen() {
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

        Text(
            text = "Telegram",
            style = MaterialTheme.typography.titleLarge
        )

        Text(
            text = "Connect your Telegram account to get started.",
            style = MaterialTheme.typography.bodyMedium
        )
    }
}
