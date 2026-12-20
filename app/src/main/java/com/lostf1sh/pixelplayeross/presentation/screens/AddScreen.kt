package com.lostf1sh.pixelplayeross.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lostf1sh.pixelplayeross.ui.theme.RoundedSans

@Composable
fun AddScreen() {
    var showTelegram by rememberSaveable { mutableStateOf(false) }
    val headerContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)

    Column(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.background(headerContainerColor)) {
            TopAppBar(
                title = {
                    Text(
                        text = "Add Music",
                        modifier = Modifier.padding(start = 8.dp),
                        fontFamily = RoundedSans,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 40.sp,
                        letterSpacing = 1.sp
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Color.Transparent,
                    scrolledContainerColor = Color.Transparent
                )
            )

            PrimaryScrollableTabRow(
                selectedTabIndex = 0,
                containerColor = Color.Transparent,
                edgePadding = 12.dp,
                indicator = {},
                divider = {}
            ) {
                Tab(
                    selected = showTelegram,
                    onClick = { showTelegram = true },
                    text = {
                        Text(
                            text = "TELEGRAM",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (showTelegram) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                )
            }
        }

        if (showTelegram) {
            Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                TelegramScreen()
            }
        }
    }
}
