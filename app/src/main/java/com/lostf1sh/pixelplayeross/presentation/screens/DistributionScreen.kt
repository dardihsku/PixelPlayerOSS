package com.lostf1sh.pixelplayeross.presentation.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.stats.StatsTimeRange
import com.lostf1sh.pixelplayeross.presentation.components.CollapsibleCommonTopBar
import com.lostf1sh.pixelplayeross.presentation.viewmodel.DistributionViewModel
import com.lostf1sh.pixelplayeross.utils.formatListeningDurationCompact

@Composable
fun DistributionScreen(
    navController: NavController,
    viewModel: DistributionViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val summary = state.summary

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        CollapsibleCommonTopBar(
            title = stringResource(R.string.tab_distribution),
            collapseFraction = 1f,
            headerHeight = 62.dp,
            onBackClick = { navController.popBackStack() }
        )
        OutlinedTextField(
            value = state.query,
            onValueChange = viewModel::onQueryChanged,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("Search songs, albums, artists or genres") }
        )

        if (state.isSearching) {
            CircularProgressIndicator()
        }
        state.results.forEach { entry ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.selectItem(entry) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(Modifier.padding(14.dp)) {
                    Text(entry.title, style = MaterialTheme.typography.titleMedium)
                    Text(entry.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(entry.scope.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        if (state.selectedItem != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "${state.selectedItem?.title}",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f)
                )
                androidx.compose.material3.TextButton(onClick = viewModel::clearSelection) {
                    Text("Clear")
                }
            }
        } else {
            Text("Select a song, album, artist or genre to see its listening distribution.", style = MaterialTheme.typography.bodyMedium)
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatsTimeRange.entries.forEach { range ->
                FilterChip(
                    selected = state.selectedRange == range,
                    onClick = { viewModel.onRangeSelected(range) },
                    label = { Text(range.name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }) }
                )
            }
        }

        if (state.isLoading) {
            CircularProgressIndicator()
        } else if (summary != null && summary.hasListeningActivity()) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Listening distribution", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "${summary.totalPlayCount} plays · ${formatListeningDurationCompact(summary.totalDurationMs)} listened",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "${summary.uniqueSongs} songs · ${summary.activeDays} active days · ${summary.longestStreakDays}-day longest streak",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Text("Listening over time", style = MaterialTheme.typography.titleMedium)
            summary.timeline.forEach { entry ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text(entry.label, style = MaterialTheme.typography.bodyLarge)
                            Text("${entry.playCount} plays", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(formatListeningDurationCompact(entry.totalDurationMs), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        } else if (!state.isLoading) {
            Text("No listening history for this item in the selected period.", style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(12.dp))
    }
}
