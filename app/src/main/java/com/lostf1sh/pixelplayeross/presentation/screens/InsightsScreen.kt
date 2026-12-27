package com.lostf1sh.pixelplayeross.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.lostf1sh.pixelplayeross.data.stats.PlaybackStatsRepository
import com.lostf1sh.pixelplayeross.data.stats.StatsTimeRange
import com.lostf1sh.pixelplayeross.presentation.components.SmartImage
import com.lostf1sh.pixelplayeross.presentation.components.SmartImageCompactListTargetSize
import com.lostf1sh.pixelplayeross.presentation.viewmodel.DistributionViewModel
import com.lostf1sh.pixelplayeross.presentation.viewmodel.PlayerViewModel
import com.lostf1sh.pixelplayeross.presentation.navigation.Screen
import com.lostf1sh.pixelplayeross.presentation.navigation.navigateSafely
import com.lostf1sh.pixelplayeross.ui.theme.RoundedSans
import com.lostf1sh.pixelplayeross.utils.formatListeningDurationCompact
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun InsightsScreen(
    navController: NavController,
    selectedRange: StatsTimeRange,
    viewModel: DistributionViewModel = hiltViewModel(),
    playerViewModel: PlayerViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val librarySongs by playerViewModel.allSongsFlow.collectAsStateWithLifecycle()
    val libraryAlbums by playerViewModel.albumsFlow.collectAsStateWithLifecycle()
    val libraryArtists by playerViewModel.artistsFlow.collectAsStateWithLifecycle()

    fun playLibrarySong(songId: String) {
        librarySongs.firstOrNull { it.id == songId }?.let(playerViewModel::playSong)
    }
    fun openLibraryAlbum(title: String, artist: String? = null) {
        val album = libraryAlbums.firstOrNull {
            it.title.equals(title, ignoreCase = true) &&
                (artist.isNullOrBlank() || it.artist.equals(artist, ignoreCase = true))
        } ?: libraryAlbums.firstOrNull { it.title.equals(title, ignoreCase = true) }
        album?.let { navController.navigateSafely(Screen.AlbumDetail.createRoute(it.id)) }
    }
    fun openLibraryArtist(name: String) {
        libraryArtists.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let {
            navController.navigateSafely(Screen.ArtistDetail.createRoute(it.id))
        }
    }
    LaunchedEffect(selectedRange) {
        if (state.selectedRange != selectedRange) viewModel.onRangeSelected(selectedRange)
    }
    val summary = state.summary
    var diaryMonth by remember(summary) {
        mutableStateOf(YearMonth.from(summary?.dailyAlbums?.firstOrNull()?.date ?: LocalDate.now()))
    }
    var diaryDate by remember(summary) {
        mutableStateOf(summary?.dailyAlbums?.firstOrNull()?.date ?: LocalDate.now())
    }
    var discoveryMonth by remember(summary) {
        mutableStateOf(YearMonth.from(summary?.discoveries?.firstOrNull()?.let {
            Instant.ofEpochMilli(it.timestamp).atZone(ZoneId.systemDefault()).toLocalDate()
        } ?: LocalDate.now()))
    }
    var discoveryDate by remember(summary) { mutableStateOf<LocalDate?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                "Your music, in perspective",
                style = MaterialTheme.typography.headlineMedium,
                fontFamily = RoundedSans,
                fontWeight = FontWeight.Bold
            )
            Text(
                "A living portrait of what you listen to, what you discover, and how your taste changes.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (state.isLoading && summary == null) {
            InsightMessage("Putting your listening story together…")
        } else if (summary == null || !summary.hasListeningActivity()) {
            InsightMessage("Your music story will start appearing as listening history builds up.")
        } else {
            // Listening identity and its evolution.
            InsightPanel(
                title = "Your listening identity",
                subtitle = "The shape of your taste during this period."
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InsightNumber("ARTISTS", summary.uniqueArtists.toString(), Modifier.weight(1f))
                    InsightNumber("ALBUMS", summary.uniqueAlbums.toString(), Modifier.weight(1f))
                    InsightNumber("GENRES", summary.uniqueGenres.toString(), Modifier.weight(1f))
                }
                val leadingArtist = summary.topArtists.firstOrNull()
                if (leadingArtist != null && summary.totalDurationMs > 0L) {
                    val share = leadingArtist.totalDurationMs.toDouble() / summary.totalDurationMs * 100.0
                    Text(
                        "${String.format(Locale.getDefault(), "%.1f", share)}% of your listening belonged to ${leadingArtist.artist}.",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Text(
                    "You listened on ${summary.activeDays} days and averaged ${String.format(Locale.getDefault(), "%.1f", summary.averagePlaysPerSong)} plays per track.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (summary.monthlyProfiles.isNotEmpty()) {
                    Text("How your taste moved", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    summary.monthlyProfiles.takeLast(4).forEach { profile ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .clickable { profile.topArtist?.let(::openLibraryArtist) }.padding(11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    "${profile.yearMonth.month.getDisplayName(TextStyle.SHORT, Locale.getDefault())} ${profile.yearMonth.year}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    listOfNotNull(profile.topArtist, profile.topGenre).joinToString(" · ").ifBlank { "A varied listening month" },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text("${profile.uniqueSongs} tracks · ${profile.uniqueGenres} genres", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                val maxMonthDuration = summary.monthlyProfiles.maxOfOrNull { it.totalDurationMs }?.coerceAtLeast(1L) ?: 1L
                                Row(
                                    Modifier.fillMaxWidth().padding(top = 4.dp).height(7.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant)
                                ) {
                                    Box(
                                        Modifier.weight((profile.totalDurationMs.toFloat() / maxMonthDuration).coerceIn(0.04f, 1f))
                                            .fillMaxSize()
                                            .background(MaterialTheme.colorScheme.primary)
                                    )
                                    if (profile.totalDurationMs < maxMonthDuration) {
                                        Spacer(Modifier.weight((1f - profile.totalDurationMs.toFloat() / maxMonthDuration).coerceAtLeast(0.001f)))
                                    }
                                }
                            }
                            Text(formatListeningDurationCompact(profile.totalDurationMs), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            // Milestones and unexpected listening records.
            InsightPanel(
                title = "Personal records",
                subtitle = "Little milestones hidden in your listening history."
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InsightNumber("LONGEST STREAK", "${summary.longestStreakDays} days", Modifier.weight(1f))
                    InsightNumber("SESSIONS", summary.totalSessions.toString(), Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    InsightNumber("LONGEST SESSION", formatListeningDurationCompact(summary.longestSessionDurationMs), Modifier.weight(1f))
                    InsightNumber("AVERAGE SESSION", formatListeningDurationCompact(summary.averageSessionDurationMs), Modifier.weight(1f))
                }
                summary.mostReplayedSongInDay?.let { record ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.tertiaryContainer)
                            .clickable { playLibrarySong(record.songId) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SmartImage(model = record.albumArtUri, contentDescription = record.title, modifier = Modifier.size(58.dp), shape = RoundedCornerShape(12.dp), targetSize = SmartImageCompactListTargetSize)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Replay champion", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onTertiaryContainer)
                            Text(record.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onTertiaryContainer, maxLines = 1)
                            Text("${record.playCount} plays in one day", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                        }
                    }
                }
                val milestone = when {
                    summary.uniqueAlbums >= 100 -> "100 albums explored — a century of album journeys."
                    summary.uniqueArtists >= 100 -> "100 artists explored — your listening map keeps growing."
                    summary.uniqueSongs >= 1000 -> "1,000 tracks played — a huge collection of listening moments."
                    summary.uniqueAlbums >= 25 -> "25 albums explored — you're building a wide album collection."
                    else -> null
                }
                milestone?.let {
                    Text(it, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                }
                if (summary.peakDayLabel != null && summary.peakDayDurationMs > 0L) {
                    Text("Your busiest weekday was ${summary.peakDayLabel}, with ${formatListeningDurationCompact(summary.peakDayDurationMs)} listened.", style = MaterialTheme.typography.bodyMedium)
                }
            }

            // Diary: album and artist based, not song based.
            InsightPanel(
                title = "Music diary",
                subtitle = "Your days in albums and artists. Artwork marks every day you listened.",
                contentPadding = 14.dp
            ) {
                val diaryArt = remember(summary) {
                    summary.dailyAlbums.groupBy { it.date }.mapValues { (_, albums) ->
                        albums.maxByOrNull { it.totalDurationMs }?.albumArtUri
                    }
                }
                val diaryDays = remember(summary) { summary.dailyAlbums.map { it.date }.toSet() + summary.dailyArtists.map { it.date } }
                InsightsCalendar(
                    month = diaryMonth,
                    activeDates = diaryDays,
                    artworkByDate = diaryArt,
                    selectedDate = diaryDate,
                    onDateSelected = { diaryDate = it },
                    onMonthChanged = { diaryMonth = it }
                )
                val albumsForDay = summary.dailyAlbums.filter { it.date == diaryDate }.sortedByDescending { it.totalDurationMs }
                val artistsForDay = summary.dailyArtists.filter { it.date == diaryDate }.sortedByDescending { it.totalDurationMs }
                Text(diaryDate.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault())), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                if (albumsForDay.isEmpty() && artistsForDay.isEmpty()) {
                    Text("No listening recorded for this date.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    albumsForDay.firstOrNull()?.let { album ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer)
                                .clickable { openLibraryAlbum(album.album, album.artists.firstOrNull()) }
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            SmartImage(
                                model = album.albumArtUri,
                                contentDescription = album.album,
                                modifier = Modifier.size(76.dp),
                                shape = RoundedCornerShape(12.dp),
                                targetSize = SmartImageCompactListTargetSize
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("MOST LISTENED ALBUM", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                                Text(album.album, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text("${album.artists.joinToString()} · ${album.uniqueSongs} tracks", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(formatListeningDurationCompact(album.totalDurationMs), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                        }
                    }
                    albumsForDay.drop(1).forEach { album ->
                        ArtworkStatRow(
                            artwork = album.albumArtUri,
                            title = album.album,
                            subtitle = "${album.artists.joinToString()} · ${album.uniqueSongs} tracks",
                            stat = formatListeningDurationCompact(album.totalDurationMs),
                            onClick = { openLibraryAlbum(album.album, album.artists.firstOrNull()) }
                        )
                    }
                    if (artistsForDay.isNotEmpty()) {
                        Text("Artists that soundtracked this day", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        artistsForDay.take(6).forEach { artist ->
                            ArtworkStatRow(artist.albumArtUri, artist.artist, "Artist", formatListeningDurationCompact(artist.totalDurationMs), circular = true, onClick = { openLibraryArtist(artist.artist) })
                        }
                    }
                }
            }

            // Artwork wall: a visual catalogue of albums actually heard in this period.
            InsightPanel(
                title = "Your album wall",
                subtitle = null,
                contentPadding = 8.dp
            ) {
                val wallAlbums = summary.dailyAlbums.groupBy { it.albumKey }
                    .values.map { entries ->
                        entries.first().copy(totalDurationMs = entries.sumOf { it.totalDurationMs })
                    }
                    .sortedByDescending { it.totalDurationMs }
                    .take(50)
                if (wallAlbums.isEmpty()) {
                    Text("Your album wall will fill as you explore more music.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    // Five columns by ten rows: an artwork-only Topster grid.
                    wallAlbums.chunked(5).forEach { albumRow ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            albumRow.forEach { album ->
                                SmartImage(
                                    model = album.albumArtUri,
                                    contentDescription = album.album,
                                    modifier = Modifier.weight(1f).aspectRatio(1f)
                                        .clip(RoundedCornerShape(5.dp))
                                        .clickable { openLibraryAlbum(album.album, album.artists.firstOrNull()) },
                                    shape = RoundedCornerShape(5.dp),
                                    targetSize = SmartImageCompactListTargetSize
                                )
                            }
                            repeat(5 - albumRow.size) {
                                Spacer(Modifier.weight(1f).aspectRatio(1f))
                            }
                        }
                    }
                }
            }

            // Discovery timeline: unique audio coverage, plus albums with three qualifying tracks.
            InsightPanel(
                title = "Discovery calendar",
                subtitle = "A song is discovered after 90 seconds of distinct audio. Replaying the same section never adds extra coverage."
            ) {
                val songDiscoveryDates = summary.discoveries.mapNotNull {
                    Instant.ofEpochMilli(it.timestamp).atZone(ZoneId.systemDefault()).toLocalDate()
                }
                val albumDiscoveryDates = summary.albumDiscoveries.mapNotNull {
                    Instant.ofEpochMilli(it.timestamp).atZone(ZoneId.systemDefault()).toLocalDate()
                }
                val discoveryDates = (songDiscoveryDates + albumDiscoveryDates).toSet()
                val discoveryArt = remember(summary) {
                    val songs = summary.discoveries.associate { Instant.ofEpochMilli(it.timestamp).atZone(ZoneId.systemDefault()).toLocalDate() to it.albumArtUri }
                    val albums = summary.albumDiscoveries.associate { Instant.ofEpochMilli(it.timestamp).atZone(ZoneId.systemDefault()).toLocalDate() to it.albumArtUri }
                    songs + albums
                }
                InsightsCalendar(
                    month = discoveryMonth,
                    activeDates = discoveryDates,
                    artworkByDate = discoveryArt,
                    selectedDate = discoveryDate,
                    onDateSelected = { discoveryDate = it },
                    onMonthChanged = { discoveryMonth = it }
                )
                if (discoveryDate != null) {
                    Text(discoveryDate!!.format(DateTimeFormatter.ofPattern("EEEE, d MMMM yyyy", Locale.getDefault())), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    val songsForDay = summary.discoveries.filter { Instant.ofEpochMilli(it.timestamp).atZone(ZoneId.systemDefault()).toLocalDate() == discoveryDate }
                    val albumsForDay = summary.albumDiscoveries.filter { Instant.ofEpochMilli(it.timestamp).atZone(ZoneId.systemDefault()).toLocalDate() == discoveryDate }
                    albumsForDay.forEach { album ->
                        ArtworkStatRow(album.albumArtUri, album.album, "${album.qualifyingSongs} tracks individually reached 1:30", "ALBUM", onClick = { openLibraryAlbum(album.album, album.artist) })
                    }
                    songsForDay.forEach { song ->
                        ArtworkStatRow(song.albumArtUri, song.title, song.artist, "SONG", onClick = { playLibrarySong(song.songId) })
                    }
                    if (songsForDay.isEmpty() && albumsForDay.isEmpty()) {
                        Text("No discoveries on this date.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Text("${summary.discoveries.size} song discoveries · ${summary.albumDiscoveries.size} album discoveries in this period.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }

            // Album journeys are distinct from the top-album ranking elsewhere.
            InsightPanel(
                title = "Album journeys",
                subtitle = "How your relationship with an album grows over time."
            ) {
                summary.albumJourneys.take(8).forEach { album ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                            .clickable { openLibraryAlbum(album.album) }.padding(11.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SmartImage(model = album.albumArtUri, contentDescription = album.album, modifier = Modifier.size(66.dp), shape = RoundedCornerShape(12.dp), targetSize = SmartImageCompactListTargetSize)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(album.album, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${album.uniqueSongs} tracks explored · ${album.activeDays} listening days", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text("${formatDate(album.firstListenTimestamp)} → ${formatDate(album.lastListenTimestamp)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(formatListeningDurationCompact(album.totalDurationMs), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                    }
                }
                if (summary.albumJourneys.isEmpty()) {
                    Text("Album journeys will appear as your listening history grows.", style = MaterialTheme.typography.bodyMedium)
                }
            }

            // Shared-day co-listening gives grounded artist and genre connections.
            InsightPanel(
                title = "Music connections",
                subtitle = "Artists and genres that repeatedly appeared in the same listening days."
            ) {
                summary.musicConnections.take(10).forEach { connection ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(connection.type, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(connection.left, modifier = Modifier.clickable(enabled = connection.type == "Artists") { openLibraryArtist(connection.left) }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                Text("+", style = MaterialTheme.typography.bodyMedium)
                                Text(connection.right, modifier = Modifier.clickable(enabled = connection.type == "Artists") { openLibraryArtist(connection.right) }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Text("${connection.sharedDays} days", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (summary.musicConnections.isEmpty()) {
                    Text("Connections appear when artists or genres share listening days.", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Spacer(Modifier.size(8.dp))
    }
}

@Composable
private fun InsightPanel(
    title: String,
    subtitle: String?,
    contentPadding: androidx.compose.ui.unit.Dp = 16.dp,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(Modifier.fillMaxWidth().padding(contentPadding), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontFamily = RoundedSans, fontWeight = FontWeight.Bold)
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            content()
        }
    }
}

@Composable
private fun InsightMessage(message: String) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Text(message, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun InsightNumber(label: String, value: String, modifier: Modifier = Modifier) {
    Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.fillMaxWidth().padding(11.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, maxLines = 1)
        }
    }
}

@Composable
private fun ArtworkStatRow(
    artwork: String?,
    title: String,
    subtitle: String,
    stat: String,
    circular: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(enabled = onClick != null) { onClick?.invoke() }.padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SmartImage(
            model = artwork,
            contentDescription = title,
            modifier = Modifier.size(48.dp),
            shape = if (circular) RoundedCornerShape(50) else RoundedCornerShape(9.dp),
            targetSize = SmartImageCompactListTargetSize
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text(stat, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun InsightsCalendar(
    month: YearMonth,
    activeDates: Set<LocalDate>,
    artworkByDate: Map<LocalDate, String?>,
    selectedDate: LocalDate?,
    onDateSelected: (LocalDate) -> Unit,
    onMonthChanged: (YearMonth) -> Unit
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onMonthChanged(month.minusMonths(1)) }) { Text("‹") }
            Text(
                "${month.month.getDisplayName(TextStyle.FULL, Locale.getDefault())} ${month.year}",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            TextButton(onClick = { onMonthChanged(month.plusMonths(1)) }) { Text("›") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach { day ->
                Box(Modifier.weight(1f).aspectRatio(1f), contentAlignment = Alignment.Center) {
                    Text(day, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        val calendarCells: List<LocalDate?> =
            List(month.atDay(1).dayOfWeek.value - 1) { null } +
                (1..month.lengthOfMonth()).map(month::atDay)
        calendarCells.chunked(7).forEach { week ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                week.forEach { date ->
                    if (date == null) {
                        Spacer(Modifier.weight(1f).aspectRatio(1f))
                    } else {
                        val artwork = artworkByDate[date]
                        val active = date in activeDates
                        val selected = date == selectedDate
                        Box(
                            modifier = Modifier.weight(1f).aspectRatio(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                .border(if (selected) 2.dp else 0.dp, if (selected) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(10.dp))
                                .clickable { onDateSelected(date) },
                            contentAlignment = Alignment.Center
                        ) {
                            if (artwork != null) {
                                SmartImage(model = artwork, contentDescription = null, modifier = Modifier.fillMaxSize(), shape = RoundedCornerShape(10.dp), targetSize = SmartImageCompactListTargetSize)
                            }
                            if (active && artwork != null) {
                                Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.38f)))
                            }
                            Text(
                                date.dayOfMonth.toString(),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (artwork != null) Color.White else MaterialTheme.colorScheme.onSurface,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
                repeat(7 - week.size) { Spacer(Modifier.weight(1f).aspectRatio(1f)) }
            }
        }
        Text("Each day shows the album you listened to most. Tap a date to open its story.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun formatDate(timestamp: Long): String {
    if (timestamp <= 0L) return "—"
    return Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("d MMM yyyy", Locale.getDefault()))
}
