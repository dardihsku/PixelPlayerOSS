package com.lostf1sh.pixelplayeross.presentation.screens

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
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Surface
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
import racra.compose.smooth_corner_rect_library.AbsoluteSmoothCornerShape
import com.lostf1sh.pixelplayeross.ui.theme.RoundedSans

@Composable
fun AddScreen(paddingValues: PaddingValues = PaddingValues()) {
    var selectedTab by rememberSaveable { mutableStateOf(0) }
    var nativeTelegram by rememberSaveable { mutableStateOf(true) }
    val headerContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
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
        if (selectedTab == 0) {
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
                        TextButton(onClick = { nativeTelegram = !nativeTelegram }) {
                            Text(if (nativeTelegram) "Open Telegram Web (separate login)" else "Music downloads (separate client)")
                        }
                        if (nativeTelegram) TelegramScreen() else TelegramWebScreen()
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
                ) { SpotifyWebScreen() }
            }
        }
    }
}
