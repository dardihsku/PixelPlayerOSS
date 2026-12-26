package com.lostf1sh.pixelplayeross.presentation.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import com.lostf1sh.pixelplayeross.data.model.SearchFilterType
import com.lostf1sh.pixelplayeross.data.model.SearchResultItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DockedSearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import java.time.LocalDate
import java.time.DayOfWeek
import java.time.temporal.TemporalAdjusters
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.stats.StatsTimeRange
import com.lostf1sh.pixelplayeross.presentation.components.CollapsibleCommonTopBar
import com.lostf1sh.pixelplayeross.presentation.viewmodel.DistributionViewModel
import com.lostf1sh.pixelplayeross.presentation.viewmodel.PlayerViewModel
import com.lostf1sh.pixelplayeross.presentation.navigation.Screen
import com.lostf1sh.pixelplayeross.presentation.navigation.navigateSafely
import com.lostf1sh.pixelplayeross.presentation.components.subcomps.EnhancedSongListItem
import com.lostf1sh.pixelplayeross.presentation.components.SmartImage
import com.lostf1sh.pixelplayeross.presentation.components.SmartImageCompactListTargetSize
import com.lostf1sh.pixelplayeross.ui.theme.RoundedSans
import com.lostf1sh.pixelplayeross.utils.formatListeningDurationCompact

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DistributionScreen(
    navController: NavController,
    embedded: Boolean = false,
    playerViewModel: PlayerViewModel = hiltViewModel(),
    viewModel: DistributionViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val summary = state.summary
    val breakdown = state.breakdown
    var usePlayCount by remember { mutableStateOf(false) }
    var selectedMix by remember { mutableStateOf("Songs") }
    var selectedCalendarDate by remember { mutableStateOf<LocalDate?>(null) }
    var customPickerStep by remember { mutableStateOf(0) }
    var customFirstStart by remember { mutableStateOf<LocalDate?>(null) }
    var customFirstEnd by remember { mutableStateOf<LocalDate?>(null) }

    if (customPickerStep in 1..2) {
        key(customPickerStep) {
            val rangePickerState = rememberDateRangePickerState()
            DatePickerDialog(
                onDismissRequest = { customPickerStep = 0 },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val startMillis = rangePickerState.selectedStartDateMillis
                            val endMillis = rangePickerState.selectedEndDateMillis
                            if (startMillis != null && endMillis != null) {
                                val startDate = java.time.Instant.ofEpochMilli(startMillis).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                                val endDate = java.time.Instant.ofEpochMilli(endMillis).atZone(java.time.ZoneOffset.UTC).toLocalDate()
                                if (customPickerStep == 1) {
                                    customFirstStart = startDate
                                    customFirstEnd = endDate
                                    customPickerStep = 2
                                } else {
                                    val firstStart = customFirstStart
                                    val firstEnd = customFirstEnd
                                    if (firstStart != null && firstEnd != null) {
                                        viewModel.compareCustomRanges(firstStart, firstEnd, startDate, endDate)
                                    }
                                    customPickerStep = 0
                                }
                            }
                        },
                        enabled = rangePickerState.selectedStartDateMillis != null && rangePickerState.selectedEndDateMillis != null
                    ) { Text(if (customPickerStep == 1) "Next" else "Compare") }
                },
                dismissButton = {
                    TextButton(onClick = { customPickerStep = 0 }) { Text("Cancel") }
                }
            ) {
                DateRangePicker(
                    state = rangePickerState,
                    title = { Text(if (customPickerStep == 1) "Choose period A" else "Choose period B") },
                    showModeToggle = false,
                    modifier = Modifier.fillMaxWidth().height(500.dp)
                )
            }
        }
    }

    Column(
        modifier = if (embedded) {
            Modifier.fillMaxWidth().padding(horizontal = 20.dp)
        } else {
            Modifier.fillMaxSize().padding(horizontal = 20.dp).verticalScroll(rememberScrollState())
        },
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!embedded) {
            CollapsibleCommonTopBar(
                title = stringResource(R.string.tab_distribution),
                collapseFraction = 1f,
                headerHeight = 62.dp,
                onBackClick = { navController.popBackStack() }
            )
        }
        DockedSearchBar(
            inputField = {
                SearchBarDefaults.InputField(
                    query = state.query,
                    onQueryChange = viewModel::onQueryChanged,
                    onSearch = {},
                    expanded = false,
                    onExpandedChange = {},
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("Search songs, albums, artists or genres") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) }
                )
            },
            expanded = false,
            onExpandedChange = {},
            modifier = Modifier.fillMaxWidth()
        ) { }

        if (state.isChoosingComparison) {
            Text(
                "Choose another song, album, artist or genre to compare",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary
            )
        }
        if (state.isSearching) {
            CircularProgressIndicator()
        }
        if (state.searchError) {
            Text("Search failed. Please try again.", color = MaterialTheme.colorScheme.error)
        }
        if (state.query.isNotBlank() && state.results.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
            ) {
                listOf(
                    SearchFilterType.ALL to "All",
                    SearchFilterType.SONGS to "Songs",
                    SearchFilterType.ALBUMS to "Albums",
                    SearchFilterType.ARTISTS to "Artists"
                ).forEach { (filter, label) ->
                    FilterChip(
                        selected = state.selectedFilter == filter,
                        onClick = { viewModel.onFilterChanged(filter) },
                        label = { Text(label) }
                    )
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = viewModel::toggleSortOrder) {
                    Text(if (state.sortAscending) "A–Z" else "Z–A")
                }
            }
        }
        val visibleResults = state.results
            .filter { entry ->
                state.selectedFilter == SearchFilterType.ALL ||
                    (state.selectedFilter == SearchFilterType.SONGS && entry.scope == "song") ||
                    (state.selectedFilter == SearchFilterType.ALBUMS && entry.scope == "album") ||
                    (state.selectedFilter == SearchFilterType.ARTISTS && entry.scope == "artist")
            }
            .let { entries -> if (state.sortAscending) entries.sortedBy { it.title.lowercase() } else entries.sortedByDescending { it.title.lowercase() } }
        visibleResults.forEach { entry ->
            when (val result = entry.resultItem) {
                is SearchResultItem.SongItem -> {
                    EnhancedSongListItem(
                        song = result.song,
                        isPlaying = false,
                        isCurrentSong = false,
                        showMoreOptionsButton = false,
                        onMoreOptionsClick = { _ -> },
                        onClick = { viewModel.selectItem(entry) }
                    )
                }
                is SearchResultItem.AlbumItem -> {
                    SearchResultAlbumItem(
                        album = result.album,
                        onOpenClick = { viewModel.selectItem(entry) },
                        onPlayClick = { playerViewModel.playAlbum(result.album) }
                    )
                }
                is SearchResultItem.ArtistItem -> {
                    SearchResultArtistItem(
                        artist = result.artist,
                        onOpenClick = { viewModel.selectItem(entry) },
                        onPlayClick = { playerViewModel.playArtist(result.artist) }
                    )
                }
                else -> {
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { viewModel.selectItem(entry) },
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(entry.title, style = MaterialTheme.typography.titleMedium)
                            Text(entry.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        DistributionSelectionCard(
            selectedItem = state.selectedItem,
            onClear = viewModel::clearSelection
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (state.comparisonItem == null && !state.isChoosingComparison) {
                TextButton(onClick = viewModel::beginComparisonSelection) {
                    Text("Compare with…")
                }
            } else if (state.isChoosingComparison) {
                TextButton(onClick = viewModel::clearComparison) {
                    Text("Cancel comparison")
                }
            } else {
                Text(
                    "Comparing with ${state.comparisonItem?.title}",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                TextButton(onClick = viewModel::clearComparison) {
                    Text("Remove")
                }
            }
        }

        DistributionRangeSelector(
            selected = state.selectedRange,
            onSelected = viewModel::onRangeSelected
        )
        if (state.selectedRange != StatsTimeRange.ALL) {
            FilterChip(
                selected = state.periodComparisonEnabled,
                onClick = { viewModel.togglePeriodComparison(!state.periodComparisonEnabled) },
                label = { Text(if (state.periodComparisonEnabled) "Hide period comparison" else "Compare with previous period") }
            )
        }
        FilterChip(
            selected = state.customRangeComparison != null,
            onClick = { customPickerStep = 1 },
            label = { Text("Compare custom date ranges") }
        )
        if (state.customRangeLoading) {
            Text("Loading custom comparison…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.customRangeError) {
            Text("Couldn't load those date ranges. Check that each end date is on or after its start date.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }


        if (state.isLoading) {
            CircularProgressIndicator()
        } else if (state.loadError) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Couldn't load this listening data.", color = MaterialTheme.colorScheme.error)
                TextButton(onClick = viewModel::retryCurrentSummary) { Text("Retry") }
            }
        } else if (summary != null && summary.hasListeningActivity()) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DistributionHeroCard(
                        label = "Listening time",
                        value = formatListeningDurationCompact(summary.totalDurationMs),
                        footer = "${summary.activeDays} active days",
                        icon = Icons.Rounded.Headphones,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                    DistributionHeroCard(
                        label = "Plays",
                        value = summary.totalPlayCount.toString(),
                        footer = "${summary.uniqueSongs} tracks",
                        icon = Icons.Rounded.MusicNote,
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DistributionQuickStat(
                        label = "ACTIVE DAYS",
                        value = summary.activeDays.toString(),
                        modifier = Modifier.weight(1f)
                    )
                    DistributionQuickStat(
                        label = "TRACKS",
                        value = summary.uniqueSongs.toString(),
                        modifier = Modifier.weight(1f)
                    )
                    DistributionQuickStat(
                        label = "LONGEST STREAK",
                        value = "${summary.longestStreakDays}d",
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DistributionQuickStat(
                        label = "SESSIONS",
                        value = summary.totalSessions.toString(),
                        modifier = Modifier.weight(1f)
                    )
                    DistributionQuickStat(
                        label = "AVG SESSION",
                        value = formatListeningDurationCompact(summary.averageSessionDurationMs),
                        modifier = Modifier.weight(1f)
                    )
                    DistributionQuickStat(
                        label = "LONGEST SESSION",
                        value = formatListeningDurationCompact(summary.longestSessionDurationMs),
                        modifier = Modifier.weight(1f)
                    )
                }
                val leadingArtist = summary.topArtists.firstOrNull()
                val leadingArtistShare = if (leadingArtist != null && summary.totalDurationMs > 0L) {
                    leadingArtist.totalDurationMs.toDouble() / summary.totalDurationMs.toDouble() * 100.0
                } else 0.0
                val rangeDays = if (summary.startTimestamp != null) {
                    val zone = java.time.ZoneId.systemDefault()
                    val startDay = java.time.Instant.ofEpochMilli(summary.startTimestamp).atZone(zone).toLocalDate()
                    val endDay = java.time.Instant.ofEpochMilli(summary.endTimestamp).atZone(zone).toLocalDate()
                    java.time.temporal.ChronoUnit.DAYS.between(startDay, endDay).toInt().coerceAtLeast(1) + 1
                } else summary.activeDays.coerceAtLeast(1)
                val consistency = (summary.activeDays.toDouble() / rangeDays.toDouble() * 100.0).coerceIn(0.0, 100.0)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text("Listening personality", style = MaterialTheme.typography.titleSmall, fontFamily = RoundedSans, fontWeight = FontWeight.Bold)
                        if (leadingArtist != null) {
                            Text(
                                "Artist loyalty · ${leadingArtist.artist} takes ${String.format(java.util.Locale.getDefault(), "%.1f%%", leadingArtistShare)} of your listening time.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Text(
                            "Discovery · ${summary.newSongsDiscovered} new songs and ${summary.newArtistsDiscovered} new artists first appeared in this period.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        Text(
                            "Listening consistency · ${String.format(java.util.Locale.getDefault(), "%.1f%%", consistency)} of days in this period had listening.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (summary.peakDayLabel != null && summary.peakDayDurationMs > 0L) {
                            Text(
                                "Favourite weekday · ${summary.peakDayLabel} · ${formatListeningDurationCompact(summary.peakDayDurationMs)} total.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Listening DNA", style = MaterialTheme.typography.titleSmall, fontFamily = RoundedSans, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DistributionQuickStat(label = "ARTISTS", value = summary.uniqueArtists.toString(), modifier = Modifier.weight(1f))
                            DistributionQuickStat(label = "ALBUMS", value = summary.uniqueAlbums.toString(), modifier = Modifier.weight(1f))
                            DistributionQuickStat(label = "GENRES", value = summary.uniqueGenres.toString(), modifier = Modifier.weight(1f))
                        }
                        Text(
                            "Replay score · ${String.format(java.util.Locale.getDefault(), "%.2f", summary.averagePlaysPerSong)} plays per played track on average.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        summary.mostReplayedSongInDay?.let { record ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                                SmartImage(model = record.albumArtUri, contentDescription = record.title, modifier = Modifier.size(42.dp), shape = RoundedCornerShape(8.dp), targetSize = SmartImageCompactListTargetSize)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text("Most replayed in one day", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(record.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                    Text("${record.date.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.getDefault()))} · ${record.playCount} plays · ${formatListeningDurationCompact(record.totalDurationMs)}", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                        summary.mostDiverseMonth?.let { record ->
                            Text(
                                "Most diverse month · ${record.yearMonth.month.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())} ${record.yearMonth.year} · ${record.uniqueGenres} genres across ${record.playCount} plays.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        val currentSongIds = summary.songs.mapTo(HashSet()) { it.songId }
                        val fadedFavourite = state.periodComparisonSummary?.topSongs?.firstOrNull { it.songId !in currentSongIds }
                        if (state.periodComparisonEnabled && fadedFavourite != null) {
                            Text(
                                "Faded from rotation · ${fadedFavourite.title} by ${fadedFavourite.artist} was a previous-period favourite but has no recorded plays in this period.",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        if (state.selectedRange == StatsTimeRange.YEAR) {
                            val standoutMonth = summary.timeline.maxByOrNull { it.totalDurationMs }
                            if (standoutMonth != null && standoutMonth.totalDurationMs > 0L) {
                                Text(
                                    "Monthly recap highlight · ${standoutMonth.label} was your biggest listening month with ${formatListeningDurationCompact(standoutMonth.totalDurationMs)}.",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
            state.customRangeComparison?.let { custom ->
                DistributionComparisonSection(
                    primaryTitle = "A · ${custom.firstStart} – ${custom.firstEnd}",
                    primary = custom.firstSummary,
                    comparisonTitle = "B · ${custom.secondStart} – ${custom.secondEnd}",
                    comparison = custom.secondSummary,
                    subtitle = "Custom date ranges · same selected item",
                    onClear = viewModel::clearCustomRangeComparison
                )
            }
            val comparisonItem = state.comparisonItem
            val comparisonSummary = state.comparisonSummary
            if (state.periodComparisonEnabled) {
                val previousPeriodSummary = state.periodComparisonSummary
                if (previousPeriodSummary != null) {
                    DistributionComparisonSection(
                        primaryTitle = "Current ${state.selectedRange.displayName}",
                        primary = summary,
                        comparisonTitle = "Previous ${state.selectedRange.displayName}",
                        comparison = previousPeriodSummary,
                        subtitle = "Matching periods · current vs previous",
                        onClear = { viewModel.togglePeriodComparison(false) }
                    )
                } else if (state.periodComparisonError) {
                    Text(
                        "Couldn't load the previous period comparison.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            if (comparisonItem != null) {
                if (comparisonSummary != null) {
                    DistributionComparisonSection(
                        primaryTitle = state.selectedItem?.title ?: "All music",
                        primary = summary,
                        comparisonTitle = comparisonItem.title,
                        comparison = comparisonSummary,
                        albumTrackComparisons = if (state.selectedItem?.scope == "album" && comparisonItem.scope == "album") state.albumTrackComparisons else emptyList(),
                        onClear = viewModel::clearComparison
                    )
                } else if (state.comparisonError) {
                    Text(
                        "Couldn't load the comparison. Try changing the selection or date range.",
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
            DistributionSectionTitle(
                if (state.selectedItem == null) "Overall music distribution" else "Selected item distribution"
            )
            Text(
                "Explore how your listening is divided across your library.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("Songs", "Albums", "Artists", "Genres").forEach { dimension ->
                    FilterChip(
                        selected = selectedMix == dimension,
                        onClick = { selectedMix = dimension },
                        label = { Text(dimension) }
                    )
                }
            }
            val mixEntries = when (selectedMix) {
                "Albums" -> summary.topAlbums.map { it.album to it.totalDurationMs }
                "Artists" -> summary.topArtists.map { it.artist to it.totalDurationMs }
                "Genres" -> summary.topGenres.map { it.genre to it.totalDurationMs }
                else -> summary.topSongs.map { it.title to it.totalDurationMs }
            }
            DistributionMixSection(
                title = "$selectedMix listening share",
                entries = mixEntries,
                totalDurationMs = summary.totalDurationMs
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = !usePlayCount,
                    onClick = { usePlayCount = false },
                    label = { Text("Listening time") }
                )
                FilterChip(
                    selected = usePlayCount,
                    onClick = { usePlayCount = true },
                    label = { Text("Play count") }
                )
            }

            if (breakdown != null) {
                DistributionSectionTitle("Listening calendar")
                val today = LocalDate.now()
                val firstDate = when (state.selectedRange) {
                    StatsTimeRange.DAY -> today
                    StatsTimeRange.WEEK -> today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    StatsTimeRange.MONTH -> today.withDayOfMonth(1)
                    StatsTimeRange.YEAR -> today.withDayOfYear(1)
                    StatsTimeRange.ALL -> today.minusDays(363)
                }
                val calendarStart = firstDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                val calendarDays = (0..java.time.temporal.ChronoUnit.DAYS.between(calendarStart, today).toInt())
                    .map { calendarStart.plusDays(it.toLong()) }
                val durationByDate = breakdown.days.associate { it.date to it.totalDurationMs }
                val countByDate = breakdown.days.associate { it.date to it.playCount }
                val maxDaily = (if (usePlayCount) countByDate.values.maxOrNull()?.toLong() else durationByDate.values.maxOrNull())?.coerceAtLeast(1L) ?: 1L
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        calendarDays.chunked(7).forEach { week ->
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                week.forEach { date ->
                                    val value = if (usePlayCount) countByDate[date]?.toLong() ?: 0L else durationByDate[date] ?: 0L
                                    val intensity = if (value == 0L) 0.08f else (0.22f + 0.78f * value.toFloat() / maxDaily.toFloat()).coerceIn(0.22f, 1f)
                                    Box(
                                        Modifier.weight(1f).aspectRatio(1f)
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(MaterialTheme.colorScheme.primary.copy(alpha = intensity))
                                            .clickable { selectedCalendarDate = date },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            date.dayOfMonth.toString(),
                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                                            color = if (value > maxDaily / 2L) MaterialTheme.colorScheme.onPrimary
                                                else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                                        )
                                    }
                                }
                            }
                        }
                        selectedCalendarDate?.let { date ->
                            val duration = durationByDate[date] ?: 0L
                            val plays = countByDate[date] ?: 0
                            Text(
                                "${date.dayOfMonth} ${date.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())} · $plays plays · ${formatListeningDurationCompact(duration)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            summary.dailyHighlights.firstOrNull { it.date == date }?.let { highlight ->
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SmartImage(model = highlight.albumArtUri, contentDescription = highlight.title, modifier = Modifier.size(38.dp), shape = RoundedCornerShape(7.dp), targetSize = SmartImageCompactListTargetSize)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                        Text("Daily diary · top track", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        Text(highlight.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                                        Text("${highlight.artist} · ${highlight.playCount} plays · ${formatListeningDurationCompact(highlight.totalDurationMs)}", style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                        Text(
                            "${calendarStart.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.getDefault()))} – ${today.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy", java.util.Locale.getDefault()))} · darker means more listening",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                val busiestDate = breakdown.days.maxByOrNull { if (usePlayCount) it.playCount.toLong() else it.totalDurationMs }
                if (busiestDate != null && (if (usePlayCount) busiestDate.playCount > 0 else busiestDate.totalDurationMs > 0L)) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            DistributionSectionTitle("Your busiest listening day")
                            Text(
                                busiestDate.date.format(java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM", java.util.Locale.getDefault())),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                            Text(
                                if (usePlayCount) "${busiestDate.playCount} plays" else formatListeningDurationCompact(busiestDate.totalDurationMs),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onTertiaryContainer
                            )
                        }
                    }
                }

                val busiestHour = breakdown.hours.maxByOrNull { if (usePlayCount) it.playCount.toLong() else it.totalDurationMs }
                val busiestWeekday = breakdown.weekdays.maxByOrNull { if (usePlayCount) it.playCount.toLong() else it.totalDurationMs }
                if ((busiestHour?.totalDurationMs ?: 0L) > 0L || (busiestWeekday?.totalDurationMs ?: 0L) > 0L) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            DistributionSectionTitle("Listening habits")
                            busiestHour?.let {
                                Text(
                                    "Most active hour: ${it.hour.toString().padStart(2, '0')}:00 · " +
                                        if (usePlayCount) "${it.playCount} plays" else formatListeningDurationCompact(it.totalDurationMs),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                            busiestWeekday?.let {
                                Text(
                                    "Most active day: ${it.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.getDefault())} · " +
                                        if (usePlayCount) "${it.playCount} plays" else formatListeningDurationCompact(it.totalDurationMs),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }
                }

                DistributionSectionTitle("By hour of day")
                val hourlyValues = breakdown.hours.map { if (usePlayCount) it.playCount.toLong() else it.totalDurationMs }
                val maxHourly = (hourlyValues.maxOrNull() ?: 0L).coerceAtLeast(1L)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Row(
                        Modifier.fillMaxWidth().height(142.dp).padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.Bottom
                    ) {
                        breakdown.hours.forEachIndexed { index, hour ->
                            val value = hourlyValues[index]
                            Column(
                                Modifier.weight(1f),
                                horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom
                            ) {
                                Box(
                                    Modifier.fillMaxWidth().height((100f * value / maxHourly).coerceAtLeast(if (value > 0) 3f else 0f).dp)
                                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                                if (hour.hour % 3 == 0) {
                                    Text(
                                        String.format(java.util.Locale.getDefault(), "%02d:00", hour.hour),
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        fontSize = 8.sp
                                    )
                                }
                            }
                        }
                    }
                }

                val busiestHours = breakdown.hours
                    .filter { it.totalDurationMs > 0L }
                    .sortedByDescending { if (usePlayCount) it.playCount.toLong() else it.totalDurationMs }
                    .take(6)
                if (busiestHours.isNotEmpty()) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Most active hours", style = MaterialTheme.typography.titleSmall, fontFamily = RoundedSans, fontWeight = FontWeight.Bold)
                            busiestHours.chunked(2).forEach { rowHours ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    rowHours.forEach { hour ->
                                        Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainer).padding(9.dp)) {
                                            Text(String.format(java.util.Locale.getDefault(), "%02d:00", hour.hour), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                            Text(if (usePlayCount) "${hour.playCount} plays" else formatListeningDurationCompact(hour.totalDurationMs), style = MaterialTheme.typography.bodySmall)
                                        }
                                    }
                                    if (rowHours.size == 1) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                DistributionSectionTitle("By weekday")
                val weekdayValues = breakdown.weekdays.map { it.totalDurationMs }
                val maxWeekday = (weekdayValues.maxOrNull() ?: 0L).coerceAtLeast(1L)
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        breakdown.weekdays.forEachIndexed { index, day ->
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Text(day.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Box(Modifier.weight(3f).height(9.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                                    Box(Modifier.fillMaxWidth(weekdayValues[index].toFloat() / maxWeekday.toFloat()).height(9.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primary))
                                }
                                val share = if (breakdown.totalDurationMs > 0L) day.totalDurationMs.toDouble() / breakdown.totalDurationMs.toDouble() * 100.0 else 0.0
                                Column(modifier = Modifier.weight(1.35f), horizontalAlignment = Alignment.End) {
                                    Text(formatListeningDurationCompact(day.totalDurationMs), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    Text(String.format(java.util.Locale.getDefault(), "%.1f%%", share), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            DistributionSectionTitle("Listening over time")
            val timelineValues = summary.timeline.map { if (usePlayCount) it.playCount.toLong() else it.totalDurationMs }
            val timelineMax = (timelineValues.maxOrNull() ?: 0L).coerceAtLeast(1L)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    summary.timeline.forEachIndexed { index, entry ->
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                                Text(entry.label, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    if (usePlayCount) "${entry.playCount} plays" else formatListeningDurationCompact(entry.totalDurationMs),
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                            Box(Modifier.fillMaxWidth().height(9.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                                Box(
                                    Modifier.fillMaxWidth(timelineValues[index].toFloat() / timelineMax.toFloat())
                                        .height(9.dp).clip(RoundedCornerShape(8.dp))
                                        .background(MaterialTheme.colorScheme.primary)
                                )
                            }
                        }
                    }
                }
            }

            DistributionSectionTitle("Top songs")
            summary.topSongs.take(10).forEachIndexed { index, song ->
                val albumShare = if (song.albumTotalDurationMs > 0L) song.totalDurationMs.toDouble() / song.albumTotalDurationMs.toDouble() * 100.0 else 0.0
                val overallShare = if (summary.totalDurationMs > 0L) song.totalDurationMs.toDouble() / summary.totalDurationMs.toDouble() * 100.0 else 0.0
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text((index + 1).toString(), color = MaterialTheme.colorScheme.primary)
                        SmartImage(
                            model = song.albumArtUri,
                            contentDescription = song.title,
                            modifier = Modifier.size(52.dp),
                            shape = RoundedCornerShape(9.dp),
                            targetSize = SmartImageCompactListTargetSize
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(song.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            Text(song.artist, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            Text(song.album.ifBlank { "Unknown album" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                            Text(
                                String.format(java.util.Locale.getDefault(), "%.1f%% of album · %.1f%% overall", albumShare, overallShare),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        Text(if (usePlayCount) "${song.playCount} plays" else formatListeningDurationCompact(song.totalDurationMs), style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            DistributionSectionTitle("Top artists")
            summary.topArtists.take(10).forEachIndexed { index, artist ->
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow).clickable {
                            state.artistIds[artist.artist]?.let { navController.navigateSafely(Screen.ArtistDetail.createRoute(it)) }
                        }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text((index + 1).toString(), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    SmartImage(
                        model = state.artistImages[artist.artist],
                        contentDescription = artist.artist,
                        modifier = Modifier.size(48.dp),
                        shape = RoundedCornerShape(50),
                        targetSize = SmartImageCompactListTargetSize
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(artist.artist, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        Text("${artist.uniqueSongs} songs", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(if (usePlayCount) "${artist.playCount} plays" else formatListeningDurationCompact(artist.totalDurationMs), style = MaterialTheme.typography.labelLarge)
                }
            }
            DistributionSectionTitle("Top albums")
            summary.topAlbums.take(10).forEachIndexed { index, album ->
                Row(
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerLow).clickable {
                            album.albumId?.let { navController.navigateSafely(Screen.AlbumDetail.createRoute(it)) }
                        }.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text((index + 1).toString(), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    SmartImage(
                        model = album.albumArtUri,
                        contentDescription = album.album,
                        modifier = Modifier.size(48.dp),
                        shape = RoundedCornerShape(9.dp),
                        targetSize = SmartImageCompactListTargetSize
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(album.album, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        val totalTracks = album.albumId?.let { state.albumTrackCounts[it.toString()] } ?: album.uniqueSongs
                        val completion = if (totalTracks > 0) album.uniqueSongs.toFloat() / totalTracks.toFloat() else 0f
                        Text("${album.uniqueSongs}/$totalTracks tracks · ${(completion * 100f).toInt()}% complete", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(if (usePlayCount) "${album.playCount} plays" else formatListeningDurationCompact(album.totalDurationMs), style = MaterialTheme.typography.labelLarge)
                }
            }
            DistributionSectionTitle("Top genres")
            summary.topGenres.take(10).forEachIndexed { index, genre ->
                RankingRow(
                    rank = index + 1,
                    title = genre.genre,
                    subtitle = "${genre.uniqueArtists} artists",
                    value = if (usePlayCount) "${genre.playCount} plays" else formatListeningDurationCompact(genre.totalDurationMs)
                )
            }
        } else if (!state.isLoading) {
            Text("No listening history for this item in the selected period.", style = MaterialTheme.typography.bodyMedium)
        }
        Spacer(Modifier.height(12.dp))
    }
}





@Composable
private fun DistributionSelectionCard(
    selectedItem: DistributionViewModel.SearchEntry?,
    onClear: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (selectedItem != null) {
                SmartImage(
                    model = selectedItem.imageUrl,
                    contentDescription = selectedItem.title,
                    modifier = Modifier.size(68.dp),
                    shape = RoundedCornerShape(18.dp),
                    targetSize = SmartImageCompactListTargetSize
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.1f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Headphones,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    if (selectedItem == null) "OVERALL DISTRIBUTION" else "CURRENT SELECTION",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                    fontWeight = FontWeight.Bold
                )
                Text(
                    selectedItem?.title ?: "All music",
                    style = MaterialTheme.typography.titleLarge,
                    fontFamily = RoundedSans,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 2
                )
                Text(
                    selectedItem?.subtitle ?: "Your complete listening history",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                    maxLines = 2
                )
            }
            if (selectedItem != null) {
                TextButton(onClick = onClear) { Text("Clear") }
            }
        }
    }
}

@Composable
private fun DistributionMixSection(
    title: String,
    entries: List<Pair<String, Long>>,
    totalDurationMs: Long
) {
    if (entries.isEmpty()) return
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            DistributionSectionTitle(title)
            entries.take(8).forEach { (name, duration) ->
                val share = if (totalDurationMs > 0L) {
                    (duration.toDouble() / totalDurationMs.toDouble() * 100.0).toInt().coerceIn(0, 100)
                } else 0
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            name,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1
                        )
                        Text(
                            "$share%",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Box(
                        Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Box(
                            Modifier.fillMaxWidth(share / 100f).height(8.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.primary)
                        )
                    }
                }
            }
            Text(
                "Percentages use total listening time for the selected period.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun DistributionComparisonSection(
    primaryTitle: String,
    primary: com.lostf1sh.pixelplayeross.data.stats.PlaybackStatsRepository.PlaybackStatsSummary,
    comparisonTitle: String,
    comparison: com.lostf1sh.pixelplayeross.data.stats.PlaybackStatsRepository.PlaybackStatsSummary,
    subtitle: String = "Same date range · compare listening",
    albumTrackComparisons: List<DistributionViewModel.AlbumTrackComparison> = emptyList(),
    onClear: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    DistributionSectionTitle("Side-by-side")
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                TextButton(onClick = onClear) { Text("Remove") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(primaryTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2)
                    Text("A", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(comparisonTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2)
                    Text("B", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                }
            }
            DistributionComparisonMetric(
                label = "Listening time",
                firstValue = primary.totalDurationMs,
                secondValue = comparison.totalDurationMs,
                firstText = formatListeningDurationCompact(primary.totalDurationMs),
                secondText = formatListeningDurationCompact(comparison.totalDurationMs)
            )
            DistributionComparisonMetric(
                label = "Plays",
                firstValue = primary.totalPlayCount.toLong(),
                secondValue = comparison.totalPlayCount.toLong(),
                firstText = primary.totalPlayCount.toString(),
                secondText = comparison.totalPlayCount.toString()
            )
            DistributionComparisonMetric(
                label = "Active days",
                firstValue = primary.activeDays.toLong(),
                secondValue = comparison.activeDays.toLong(),
                firstText = primary.activeDays.toString(),
                secondText = comparison.activeDays.toString()
            )
            DistributionComparisonMetric(
                label = "Tracks played",
                firstValue = primary.uniqueSongs.toLong(),
                secondValue = comparison.uniqueSongs.toLong(),
                firstText = primary.uniqueSongs.toString(),
                secondText = comparison.uniqueSongs.toString()
            )
            DistributionComparisonMetric(
                label = "Artists",
                firstValue = primary.uniqueArtists.toLong(),
                secondValue = comparison.uniqueArtists.toLong(),
                firstText = primary.uniqueArtists.toString(),
                secondText = comparison.uniqueArtists.toString()
            )
            DistributionComparisonMetric(
                label = "Albums",
                firstValue = primary.uniqueAlbums.toLong(),
                secondValue = comparison.uniqueAlbums.toLong(),
                firstText = primary.uniqueAlbums.toString(),
                secondText = comparison.uniqueAlbums.toString()
            )
            DistributionComparisonMetric(
                label = "Genres",
                firstValue = primary.uniqueGenres.toLong(),
                secondValue = comparison.uniqueGenres.toLong(),
                firstText = primary.uniqueGenres.toString(),
                secondText = comparison.uniqueGenres.toString()
            )
            DistributionComparisonMetric(
                label = "Average plays per track",
                firstValue = (primary.averagePlaysPerSong * 100.0).toLong(),
                secondValue = (comparison.averagePlaysPerSong * 100.0).toLong(),
                firstText = String.format(java.util.Locale.getDefault(), "%.2f", primary.averagePlaysPerSong),
                secondText = String.format(java.util.Locale.getDefault(), "%.2f", comparison.averagePlaysPerSong)
            )
            DistributionComparisonMetric(
                label = "New songs discovered",
                firstValue = primary.newSongsDiscovered.toLong(),
                secondValue = comparison.newSongsDiscovered.toLong(),
                firstText = primary.newSongsDiscovered.toString(),
                secondText = comparison.newSongsDiscovered.toString()
            )
            DistributionComparisonMetric(
                label = "New artists discovered",
                firstValue = primary.newArtistsDiscovered.toLong(),
                secondValue = comparison.newArtistsDiscovered.toLong(),
                firstText = primary.newArtistsDiscovered.toString(),
                secondText = comparison.newArtistsDiscovered.toString()
            )
            DistributionComparisonMetric(
                label = "Listening sessions",
                firstValue = primary.totalSessions.toLong(),
                secondValue = comparison.totalSessions.toLong(),
                firstText = primary.totalSessions.toString(),
                secondText = comparison.totalSessions.toString()
            )
            DistributionComparisonMetric(
                label = "Average session length",
                firstValue = primary.averageSessionDurationMs,
                secondValue = comparison.averageSessionDurationMs,
                firstText = formatListeningDurationCompact(primary.averageSessionDurationMs),
                secondText = formatListeningDurationCompact(comparison.averageSessionDurationMs)
            )
            DistributionComparisonMetric(
                label = "Longest session",
                firstValue = primary.longestSessionDurationMs,
                secondValue = comparison.longestSessionDurationMs,
                firstText = formatListeningDurationCompact(primary.longestSessionDurationMs),
                secondText = formatListeningDurationCompact(comparison.longestSessionDurationMs)
            )
            DistributionComparisonMetric(
                label = "Longest listening streak",
                firstValue = primary.longestStreakDays.toLong(),
                secondValue = comparison.longestStreakDays.toLong(),
                firstText = "${primary.longestStreakDays} days",
                secondText = "${comparison.longestStreakDays} days"
            )
            DistributionComparisonMetric(
                label = "Average listening per active day",
                firstValue = if (primary.activeDays > 0) primary.totalDurationMs / primary.activeDays else 0L,
                secondValue = if (comparison.activeDays > 0) comparison.totalDurationMs / comparison.activeDays else 0L,
                firstText = formatListeningDurationCompact(if (primary.activeDays > 0) primary.totalDurationMs / primary.activeDays else 0L),
                secondText = formatListeningDurationCompact(if (comparison.activeDays > 0) comparison.totalDurationMs / comparison.activeDays else 0L)
            )
            if (albumTrackComparisons.isNotEmpty()) {
                androidx.compose.material3.HorizontalDivider(color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.18f))
                DistributionSectionTitle("Track-by-track")
                val firstTrackCount = albumTrackComparisons.count { it.inFirstAlbum }
                val secondTrackCount = albumTrackComparisons.count { it.inSecondAlbum }
                val firstPlayedCount = albumTrackComparisons.count { it.inFirstAlbum && it.firstPlayCount > 0 }
                val secondPlayedCount = albumTrackComparisons.count { it.inSecondAlbum && it.secondPlayCount > 0 }
                Text(
                    "Every track · A: $firstPlayedCount/$firstTrackCount played · B: $secondPlayedCount/$secondTrackCount played. Unplayed tracks count as 0.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer
                )
                albumTrackComparisons.forEach { track ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.45f)).padding(9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SmartImage(
                            model = track.albumArtUri,
                            contentDescription = track.title,
                            modifier = Modifier.size(38.dp),
                            shape = RoundedCornerShape(7.dp),
                            targetSize = SmartImageCompactListTargetSize
                        )
                        Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(track.title, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text(track.artist, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                        }
                        Column(Modifier.weight(0.85f), horizontalAlignment = Alignment.End) {
                            Text(formatListeningDurationCompact(track.firstDurationMs), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Text("${track.firstPlayCount} plays · A", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        }
                        Column(Modifier.weight(0.85f), horizontalAlignment = Alignment.End) {
                            Text(formatListeningDurationCompact(track.secondDurationMs), style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            Text("${track.secondPlayCount} plays · B", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DistributionComparisonMetric(
    label: String,
    firstValue: Long,
    secondValue: Long,
    firstText: String,
    secondText: String
) {
    val maximum = maxOf(firstValue, secondValue, 1L)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(firstText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.12f))) {
                    Box(Modifier.fillMaxWidth(firstValue.toFloat() / maximum.toFloat()).height(7.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.primary))
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(secondText, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Box(Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.12f))) {
                    Box(Modifier.fillMaxWidth(secondValue.toFloat() / maximum.toFloat()).height(7.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.tertiary))
                }
            }
        }
    }
}

@Composable
private fun DistributionRangeSelector(
    selected: StatsTimeRange,
    onSelected: (StatsTimeRange) -> Unit
) {
    val ranges = StatsTimeRange.entries
    val selectedIndex = ranges.indexOf(selected).coerceAtLeast(0)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ranges.forEachIndexed { index, range ->
                val label = range.name.replace('_', ' ').uppercase(java.util.Locale.getDefault())
                TabAnimation(
                    index = index,
                    selectedIndex = selectedIndex,
                    onClick = { onSelected(range) },
                    selectedColor = MaterialTheme.colorScheme.primary,
                    onSelectedColor = MaterialTheme.colorScheme.onPrimary,
                    unselectedColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    onUnselectedColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    title = label
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (index == selectedIndex) FontWeight.Bold else FontWeight.Medium
                    )
                }
            }
        }
    }
}

@Composable
private fun DistributionHeroCard(
    label: String,
    value: String,
    footer: String,
    icon: ImageVector,
    containerColor: androidx.compose.ui.graphics.Color,
    contentColor: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = containerColor)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(19.dp))
                Text(label, style = MaterialTheme.typography.labelLarge, color = contentColor, fontWeight = FontWeight.Bold)
            }
            Text(
                value,
                style = MaterialTheme.typography.headlineMedium,
                fontFamily = RoundedSans,
                fontWeight = FontWeight.ExtraBold,
                fontSize = 30.sp,
                color = contentColor,
                maxLines = 1
            )
            Text(footer, style = MaterialTheme.typography.labelSmall, color = contentColor.copy(alpha = 0.85f))
        }
    }
}

@Composable
private fun DistributionQuickStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
            Text(
                value,
                style = MaterialTheme.typography.titleLarge,
                fontFamily = RoundedSans,
                fontWeight = FontWeight.ExtraBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun DistributionSectionTitle(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleLarge,
        fontFamily = RoundedSans,
        fontWeight = FontWeight.ExtraBold,
        color = MaterialTheme.colorScheme.onSurface
    )
}

@Composable
private fun RankingRow(
    rank: Int,
    title: String,
    subtitle: String,
    value: String
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
        ) {
            Text(rank.toString(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.bodyMedium)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(value, style = MaterialTheme.typography.labelMedium)
        }
    }
}
