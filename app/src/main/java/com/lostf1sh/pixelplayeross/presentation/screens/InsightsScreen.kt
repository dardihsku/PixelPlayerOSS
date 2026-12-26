package com.lostf1sh.pixelplayeross.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.lostf1sh.pixelplayeross.data.stats.StatsTimeRange
import com.lostf1sh.pixelplayeross.presentation.components.SmartImage
import com.lostf1sh.pixelplayeross.presentation.components.SmartImageCompactListTargetSize
import com.lostf1sh.pixelplayeross.presentation.navigation.Screen
import com.lostf1sh.pixelplayeross.presentation.navigation.navigateSafely
import com.lostf1sh.pixelplayeross.presentation.viewmodel.DistributionViewModel
import com.lostf1sh.pixelplayeross.ui.theme.RoundedSans
import com.lostf1sh.pixelplayeross.utils.formatListeningDurationCompact
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun InsightsScreen(
    navController: NavController,
    selectedRange: StatsTimeRange,
    viewModel: DistributionViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(selectedRange) {
        if (state.selectedRange != selectedRange) viewModel.onRangeSelected(selectedRange)
    }
    val summary = state.summary

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            "Your listening, understood",
            style = MaterialTheme.typography.headlineSmall,
            fontFamily = RoundedSans,
            fontWeight = FontWeight.Bold
        )
        Text(
            "Insights are calculated from the playback history stored on this device.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        if (state.isLoading && summary == null) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Text("Loading your listening insights…", Modifier.padding(16.dp))
            }
        } else if (summary == null || !summary.hasListeningActivity()) {
            Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Text("There isn't enough listening history for this period yet.", Modifier.padding(16.dp))
            }
        } else {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("Your listening identity", style = MaterialTheme.typography.titleMedium, fontFamily = RoundedSans, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        InsightNumber("ARTISTS", summary.uniqueArtists.toString(), Modifier.weight(1f))
                        InsightNumber("ALBUMS", summary.uniqueAlbums.toString(), Modifier.weight(1f))
                        InsightNumber("GENRES", summary.uniqueGenres.toString(), Modifier.weight(1f))
                    }
                    Text(
                        "You played an average of ${String.format(Locale.getDefault(), "%.2f", summary.averagePlaysPerSong)} times per unique track.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "You listened on ${summary.activeDays} days and discovered ${summary.newSongsDiscovered} songs and ${summary.newArtistsDiscovered} artists for the first time in this period.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    val leadingArtist = summary.topArtists.firstOrNull()
                    if (leadingArtist != null && summary.totalDurationMs > 0L) {
                        val share = leadingArtist.totalDurationMs.toDouble() / summary.totalDurationMs.toDouble() * 100.0
                        Text(
                            "Artist loyalty · ${leadingArtist.artist} accounts for ${String.format(Locale.getDefault(), "%.1f%%", share)} of your listening time.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Personal records", style = MaterialTheme.typography.titleMedium, fontFamily = RoundedSans, fontWeight = FontWeight.Bold)
                    Text("Longest listening streak · ${summary.longestStreakDays} days", style = MaterialTheme.typography.bodyMedium)
                    Text("Longest session · ${formatListeningDurationCompact(summary.longestSessionDurationMs)}", style = MaterialTheme.typography.bodyMedium)
                    Text("Average session · ${formatListeningDurationCompact(summary.averageSessionDurationMs)}", style = MaterialTheme.typography.bodyMedium)
                    Text("Total sessions · ${summary.totalSessions}", style = MaterialTheme.typography.bodyMedium)
                    if (summary.peakDayLabel != null && summary.peakDayDurationMs > 0L) {
                        Text("Favourite weekday · ${summary.peakDayLabel} · ${formatListeningDurationCompact(summary.peakDayDurationMs)}", style = MaterialTheme.typography.bodyMedium)
                    }
                    summary.mostReplayedSongInDay?.let { record ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SmartImage(
                                model = record.albumArtUri,
                                contentDescription = record.title,
                                modifier = Modifier.size(48.dp),
                                shape = RoundedCornerShape(9.dp),
                                targetSize = SmartImageCompactListTargetSize
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("Most replayed in one day", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(record.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text("${record.date.format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()))} · ${record.playCount} plays", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    summary.mostDiverseMonth?.let { month ->
                        Text(
                            "Most diverse month · ${month.yearMonth.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${month.yearMonth.year} · ${month.uniqueGenres} distinct genres.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    summary.mostPersistentArtist?.let { artist ->
                        Text(
                            "Artist with the widest month-to-month footprint · ${artist.artist} appeared in ${artist.activeMonths} distinct months.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    summary.mostConsistentAlbum?.let { album ->
                        Text(
                            "Most consistently played album · ${album.album} appeared on ${album.activeDays} listening days.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("Your music diary", style = MaterialTheme.typography.titleMedium, fontFamily = RoundedSans, fontWeight = FontWeight.Bold)
                    Text("The top track recorded for each active day in this period.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    summary.dailyHighlights.take(14).forEach { day ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)).padding(9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(9.dp)
                        ) {
                            SmartImage(
                                model = day.albumArtUri,
                                contentDescription = day.title,
                                modifier = Modifier.size(42.dp),
                                shape = RoundedCornerShape(8.dp),
                                targetSize = SmartImageCompactListTargetSize
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(day.date.format(DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault())), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(day.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(day.artist, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("${day.playCount} plays", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                Text(formatListeningDurationCompact(day.totalDurationMs), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                    if (summary.dailyHighlights.isEmpty()) {
                        Text("No daily highlights are available for this period.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Discovery timeline", style = MaterialTheme.typography.titleMedium, fontFamily = RoundedSans, fontWeight = FontWeight.Bold)
                    Text("Tracks whose first recorded play falls inside this period.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    summary.discoveries.take(10).forEach { discovery ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                            SmartImage(model = discovery.albumArtUri, contentDescription = discovery.title, modifier = Modifier.size(38.dp), shape = RoundedCornerShape(7.dp), targetSize = SmartImageCompactListTargetSize)
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(discovery.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text(discovery.artist, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            }
                            Text(java.time.Instant.ofEpochMilli(discovery.timestamp).atZone(java.time.ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (summary.discoveries.isEmpty()) {
                        Text("No first-time track discoveries were recorded in this period.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Your top artists", style = MaterialTheme.typography.titleMedium, fontFamily = RoundedSans, fontWeight = FontWeight.Bold)
                    summary.topArtists.take(5).forEachIndexed { index, artist ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("${index + 1}", color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            SmartImage(
                                model = state.artistImages[artist.artist],
                                contentDescription = artist.artist,
                                modifier = Modifier.size(42.dp),
                                shape = RoundedCornerShape(50),
                                targetSize = SmartImageCompactListTargetSize
                            )
                            Column(Modifier.weight(1f)) {
                                Text(artist.artist, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text("${artist.uniqueSongs} tracks", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(formatListeningDurationCompact(artist.totalDurationMs), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Album deep dives", style = MaterialTheme.typography.titleMedium, fontFamily = RoundedSans, fontWeight = FontWeight.Bold)
                    summary.topAlbums.take(5).forEach { album ->
                        val totalTracks = album.albumId?.let { state.albumTrackCounts[it.toString()] } ?: album.uniqueSongs
                        val completion = if (totalTracks > 0) album.uniqueSongs * 100 / totalTracks else 0
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            SmartImage(
                                model = album.albumArtUri,
                                contentDescription = album.album,
                                modifier = Modifier.size(48.dp),
                                shape = RoundedCornerShape(9.dp),
                                targetSize = SmartImageCompactListTargetSize
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(album.album, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                Text("${album.uniqueSongs}/$totalTracks tracks played · $completion% library coverage", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(formatListeningDurationCompact(album.totalDurationMs), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Compare periods", style = MaterialTheme.typography.titleMedium, fontFamily = RoundedSans, fontWeight = FontWeight.Bold)
                    Text("Compare this period with the matching previous period using the same listening metrics.", style = MaterialTheme.typography.bodySmall)
                    FilterChip(
                        selected = state.periodComparisonEnabled,
                        onClick = { viewModel.togglePeriodComparison(!state.periodComparisonEnabled) },
                        enabled = selectedRange != StatsTimeRange.ALL,
                        label = { Text(if (state.periodComparisonEnabled) "Hide previous period" else "Compare with previous period") }
                    )
                    state.periodComparisonSummary?.let { previous ->
                        val currentIds = summary.songs.mapTo(HashSet()) { it.songId }
                        val faded = previous.topSongs.firstOrNull { it.songId !in currentIds }
                        if (faded != null) {
                            Text("Faded from rotation · ${faded.title} by ${faded.artist} was played in the previous period but not this one.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text("No previous-period favourite disappeared completely from this period.", style = MaterialTheme.typography.bodySmall)
                        }
                        Text("Previous period · ${formatListeningDurationCompact(previous.totalDurationMs)} listening · ${previous.totalPlayCount} plays.", style = MaterialTheme.typography.bodySmall)
                    }
                    if (state.periodComparisonError) {
                        Text("The previous period couldn't be loaded.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            if (selectedRange == StatsTimeRange.YEAR) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("Year recap", style = MaterialTheme.typography.titleMedium, fontFamily = RoundedSans, fontWeight = FontWeight.Bold)
                        Text("Open the animated recap story and share its recap image.", style = MaterialTheme.typography.bodySmall)
                        androidx.compose.material3.Button(
                            onClick = { navController.navigateSafely(Screen.Recap.createRoute(java.time.LocalDate.now().year)) }
                        ) { Text("Open yearly recap") }
                    }
                }
            }
        }
        Spacer(Modifier.size(8.dp))
    }
}

@Composable
private fun InsightNumber(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(10.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        }
    }
}
