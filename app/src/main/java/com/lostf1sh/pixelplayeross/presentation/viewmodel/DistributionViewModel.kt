package com.lostf1sh.pixelplayeross.presentation.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.lostf1sh.pixelplayeross.data.model.SearchFilterType
import com.lostf1sh.pixelplayeross.data.model.SearchResultItem
import com.lostf1sh.pixelplayeross.data.stats.PlaybackStatsRepository
import com.lostf1sh.pixelplayeross.data.stats.PlaybackStatsRepository.PlaybackStatsSummary
import com.lostf1sh.pixelplayeross.data.stats.PlaybackStatsRepository.PlaybackDistributionBreakdown
import com.lostf1sh.pixelplayeross.data.stats.StatsTimeRange
import com.lostf1sh.pixelplayeross.data.repository.MusicRepository
import com.lostf1sh.pixelplayeross.di.DispatcherProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber

@HiltViewModel
class DistributionViewModel @Inject constructor(
    private val musicRepository: MusicRepository,
    private val playbackStatsRepository: PlaybackStatsRepository,
    private val dispatchers: DispatcherProvider
) : ViewModel() {

    data class SearchEntry(
        val scope: String,
        val value: String,
        val title: String,
        val subtitle: String,
        val imageUrl: String? = null,
        val resultItem: SearchResultItem? = null
    )

    data class AlbumTrackComparison(
        val title: String,
        val artist: String,
        val albumTitle: String,
        val albumArtUri: String?,
        val isFirstAlbum: Boolean,
        val durationMs: Long,
        val playCount: Int
    )

    data class CustomRangeComparison(
        val firstStart: java.time.LocalDate,
        val firstEnd: java.time.LocalDate,
        val firstSummary: PlaybackStatsSummary,
        val secondStart: java.time.LocalDate,
        val secondEnd: java.time.LocalDate,
        val secondSummary: PlaybackStatsSummary
    )

    data class UiState(
        val query: String = "",
        val results: List<SearchEntry> = emptyList(),
        val selectedItem: SearchEntry? = null,
        val comparisonItem: SearchEntry? = null,
        val isChoosingComparison: Boolean = false,
        val comparisonSummary: PlaybackStatsSummary? = null,
        val comparisonBreakdown: PlaybackStatsRepository.PlaybackDistributionBreakdown? = null,
        val combinedSummary: PlaybackStatsSummary? = null,
        val combinedBreakdown: PlaybackStatsRepository.PlaybackDistributionBreakdown? = null,
        val comparisonError: Boolean = false,
        val periodComparisonEnabled: Boolean = false,
        val periodComparisonSummary: PlaybackStatsSummary? = null,
        val periodComparisonError: Boolean = false,
        val artistImages: Map<String, String> = emptyMap(),
        val artistIds: Map<String, Long> = emptyMap(),
        val albumTrackCounts: Map<String, Int> = emptyMap(),
        val albumTrackComparisons: List<AlbumTrackComparison> = emptyList(),
        val customRangeComparison: CustomRangeComparison? = null,
        val customRangeLoading: Boolean = false,
        val customRangeError: Boolean = false,
        val selectedRange: StatsTimeRange = StatsTimeRange.ALL,
        val summary: PlaybackStatsSummary? = null,
        val breakdown: PlaybackDistributionBreakdown? = null,
        val isSearching: Boolean = false,
        val searchError: Boolean = false,
        val isLoading: Boolean = false,
        val loadError: Boolean = false,
        val selectedFilter: SearchFilterType = SearchFilterType.ALL,
        val sortAscending: Boolean = true
    )

    private val _uiState = MutableStateFlow(UiState())
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()
    private var searchJob: Job? = null
    private var summaryJob: Job? = null

    init {
        loadCurrentSummary()
    }

    fun onQueryChanged(query: String) {
        val choosingComparison = _uiState.value.isChoosingComparison
        _uiState.update {
            it.copy(
                query = query,
                selectedItem = if (choosingComparison) it.selectedItem else null,
                summary = if (choosingComparison) it.summary else null,
                breakdown = if (choosingComparison) it.breakdown else null,
                searchError = false
            )
        }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(results = emptyList(), isSearching = false, searchError = false) }
            if (!_uiState.value.isChoosingComparison) loadCurrentSummary()
            return
        }
        searchJob = viewModelScope.launch {
            delay(180)
            _uiState.update { it.copy(isSearching = true) }
            try {
                val entries = withContext(dispatchers.io) {
                    val libraryResults = musicRepository.searchAll(query.trim(), SearchFilterType.ALL).first()
                    val genres = musicRepository.getGenres().first()
                    val entries = buildList {
                        libraryResults.forEach { item ->
                            when (item) {
                                is SearchResultItem.SongItem -> add(
                                    SearchEntry("song", item.song.id, item.song.title, item.song.displayArtist, item.song.albumArtUriString, item)
                                )
                                is SearchResultItem.AlbumItem -> add(
                                    SearchEntry("album", item.album.id.toString(), item.album.title, item.album.artist, item.album.albumArtUriString, item)
                                )
                                is SearchResultItem.ArtistItem -> add(
                                    SearchEntry("artist", item.artist.id.toString(), item.artist.name, "${item.artist.songCount} songs", item.artist.effectiveImageUrl, item)
                                )
                                is SearchResultItem.PlaylistItem -> Unit
                            }
                        }
                        genres.filter { it.name.contains(query.trim(), ignoreCase = true) }.forEach { genre ->
                            add(SearchEntry("genre", genre.name, genre.name, "Genre"))
                        }
                    }
                    entries.distinctBy { "${it.scope}:${it.value}" }
                }
                _uiState.update { it.copy(results = entries, isSearching = false) }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Timber.e(error, "Failed to search Distribution library")
                _uiState.update { it.copy(results = emptyList(), isSearching = false, searchError = true) }
            }
        }
    }

    fun onFilterChanged(filter: SearchFilterType) {
        _uiState.update { it.copy(selectedFilter = filter) }
    }

    fun toggleSortOrder() {
        _uiState.update { it.copy(sortAscending = !it.sortAscending) }
    }

    fun selectItem(entry: SearchEntry) {
        if (_uiState.value.isChoosingComparison) {
            selectComparisonItem(entry)
            return
        }
        summaryJob?.cancel()
        _uiState.update {
            it.copy(
                selectedItem = entry,
                comparisonItem = null,
                comparisonSummary = null,
                comparisonBreakdown = null,
                combinedSummary = null,
                combinedBreakdown = null,
                comparisonError = false,
                customRangeComparison = null,
                customRangeError = false,
                customRangeLoading = false,
                isChoosingComparison = false,
                query = entry.title,
                results = emptyList(),
                isLoading = true,
                summary = null,
                breakdown = null
            )
        }
        loadCurrentSummary()
    }

    fun beginComparisonSelection() {
        searchJob?.cancel()
        _uiState.update {
            it.copy(
                isChoosingComparison = true,
                query = "",
                results = emptyList(),
                isSearching = false,
                searchError = false,
                comparisonItem = null,
                comparisonSummary = null,
                comparisonBreakdown = null,
                combinedSummary = null,
                combinedBreakdown = null,
                comparisonError = false
            )
        }
    }

    fun selectComparisonItem(entry: SearchEntry) {
        val primary = _uiState.value.selectedItem
        if (primary != null && primary.scope == entry.scope && primary.value == entry.value) {
            _uiState.update { it.copy(isChoosingComparison = false, query = "", results = emptyList()) }
            return
        }
        _uiState.update {
            it.copy(
                comparisonItem = entry,
                isChoosingComparison = false,
                query = "",
                results = emptyList(),
                comparisonSummary = null,
                comparisonBreakdown = null,
                combinedSummary = null,
                combinedBreakdown = null,
                comparisonError = false
            )
        }
        loadCurrentSummary()
    }

    fun clearComparison() {
        _uiState.update {
            it.copy(
                comparisonItem = null,
                comparisonSummary = null,
                comparisonBreakdown = null,
                combinedSummary = null,
                combinedBreakdown = null,
                comparisonError = false,
                isChoosingComparison = false,
                query = "",
                results = emptyList()
            )
        }
    }

    fun compareCustomRanges(
        firstStart: java.time.LocalDate,
        firstEnd: java.time.LocalDate,
        secondStart: java.time.LocalDate,
        secondEnd: java.time.LocalDate
    ) {
        if (firstEnd.isBefore(firstStart) || secondEnd.isBefore(secondStart)) {
            _uiState.update { it.copy(customRangeError = true, customRangeLoading = false) }
            return
        }
        val item = _uiState.value.selectedItem
        viewModelScope.launch {
            _uiState.update { it.copy(customRangeLoading = true, customRangeError = false, customRangeComparison = null) }
            try {
                val comparison = withContext(dispatchers.io) {
                    val playedSongIds = playbackStatsRepository.loadPlayedSongIds()
                    val songs = if (playedSongIds.isEmpty()) emptyList() else musicRepository.getSongsByIdsOnce(playedSongIds)
                    val first = playbackStatsRepository.loadCustomSummary(item?.scope, item?.value, firstStart, firstEnd, songs)
                    val second = playbackStatsRepository.loadCustomSummary(item?.scope, item?.value, secondStart, secondEnd, songs)
                    CustomRangeComparison(firstStart, firstEnd, first, secondStart, secondEnd, second)
                }
                _uiState.update { it.copy(customRangeComparison = comparison, customRangeLoading = false, customRangeError = false) }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Timber.e(error, "Failed to load custom date range comparison")
                _uiState.update { it.copy(customRangeComparison = null, customRangeLoading = false, customRangeError = true) }
            }
        }
    }

    fun clearCustomRangeComparison() {
        _uiState.update { it.copy(customRangeComparison = null, customRangeLoading = false, customRangeError = false) }
    }

    fun retryCurrentSummary() {
        loadCurrentSummary()
    }

    fun clearSelection() {
        summaryJob?.cancel()
        _uiState.update {
            it.copy(
                selectedItem = null,
                comparisonItem = null,
                comparisonSummary = null,
                comparisonBreakdown = null,
                combinedSummary = null,
                combinedBreakdown = null,
                comparisonError = false,
                customRangeComparison = null,
                customRangeLoading = false,
                customRangeError = false,
                isChoosingComparison = false,
                summary = null,
                breakdown = null,
                query = "",
                results = emptyList()
            )
        }
        loadCurrentSummary()
    }

    fun onRangeSelected(range: StatsTimeRange) {
        if (_uiState.value.selectedRange == range) return
        _uiState.update {
            it.copy(
                selectedRange = range,
                periodComparisonEnabled = it.periodComparisonEnabled && range != StatsTimeRange.ALL,
                periodComparisonSummary = null,
                periodComparisonError = false
            )
        }
        loadCurrentSummary()
    }

    fun togglePeriodComparison(enabled: Boolean) {
        if (enabled && _uiState.value.selectedRange == StatsTimeRange.ALL) return
        _uiState.update {
            it.copy(
                periodComparisonEnabled = enabled,
                periodComparisonSummary = null,
                periodComparisonError = false
            )
        }
        loadCurrentSummary()
    }

    private fun loadCurrentSummary() {
        summaryJob?.cancel()
        val item = _uiState.value.selectedItem
        val comparisonItem = _uiState.value.comparisonItem
        val range = _uiState.value.selectedRange
        val periodComparisonEnabled = _uiState.value.periodComparisonEnabled
        summaryJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadError = false) }
            try {
                val nowMillis = System.currentTimeMillis()
                val previousAnchorDate = if (periodComparisonEnabled) {
                    val today = java.time.Instant.ofEpochMilli(nowMillis)
                        .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
                    when (range) {
                        StatsTimeRange.DAY -> today.minusDays(1)
                        StatsTimeRange.WEEK -> today.minusWeeks(1)
                        StatsTimeRange.MONTH -> today.minusMonths(1)
                        StatsTimeRange.YEAR -> today.minusYears(1)
                        StatsTimeRange.ALL -> null
                    }
                } else null
                val loaded = withContext(dispatchers.io) {
                    // Only songs with recorded plays are needed for Distribution analytics.
                    val playedSongIds = playbackStatsRepository.loadPlayedSongIds()
                    val songs = if (playedSongIds.isEmpty()) emptyList()
                    else musicRepository.getSongsByIdsOnce(playedSongIds)
                    val libraryArtists = musicRepository.getAllArtistsOnce()
                    val artistImages = libraryArtists
                        .mapNotNull { artist -> artist.effectiveImageUrl?.let { artist.name to it } }
                        .toMap()
                    val artistIds = libraryArtists.associate { it.name to it.id }
                    val librarySongs = musicRepository.getAllSongsOnce()
                    val albumTrackCounts = librarySongs
                        .filter { it.albumId > 0L }
                        .groupingBy { it.albumId.toString() }
                        .eachCount()
                    val summary = if (item == null) {
                        playbackStatsRepository.loadSummary(range, songs, nowMillis, rankingLimit = 50)
                    } else {
                        playbackStatsRepository.loadScopedSummary(item.scope, item.value, range, songs, nowMillis, rankingLimit = 50)
                    }
                    val breakdown = playbackStatsRepository.loadDistributionBreakdown(
                        scope = item?.scope,
                        value = item?.value,
                        range = range,
                        songs = songs,
                        nowMillis = nowMillis
                    )
                    val comparisonSummary = try {
                        comparisonItem?.let {
                            playbackStatsRepository.loadScopedSummary(it.scope, it.value, range, songs, nowMillis, rankingLimit = 50)
                        }
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Exception) {
                        Timber.w(error, "Failed to load item comparison")
                        null
                    }
                    val comparisonBreakdown = try {
                        comparisonItem?.let { playbackStatsRepository.loadDistributionBreakdown(it.scope, it.value, range, songs, nowMillis) }
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Exception) {
                        Timber.w(error, "Failed to load comparison distribution")
                        null
                    }
                    val isAlbumPair = item?.scope == "album" && comparisonItem?.scope == "album"
                    val combinedSummary = if (isAlbumPair) playbackStatsRepository.loadScopedSummary(
                        item!!.scope, item!!.value, range, songs, nowMillis,
                        additionalScope = comparisonItem!!.scope to comparisonItem!!.value, rankingLimit = 50
                    ) else null
                    val combinedBreakdown = if (isAlbumPair) playbackStatsRepository.loadDistributionBreakdown(
                        item!!.scope, item!!.value, range, songs, nowMillis,
                        additionalScope = comparisonItem!!.scope to comparisonItem!!.value
                    ) else null
                    val albumTrackComparisons = if (isAlbumPair) {
                        val firstAlbumSongs = librarySongs.filter { it.albumId.toString() == item!!.value || it.album.equals(item!!.value, true) }
                        val secondAlbumSongs = librarySongs.filter { it.albumId.toString() == comparisonItem!!.value || it.album.equals(comparisonItem!!.value, true) }
                        val firstStats = summary.songs.associateBy { it.songId }
                        val secondStats = comparisonSummary?.songs.orEmpty().associateBy { it.songId }
                        (firstAlbumSongs.map { it to true } + secondAlbumSongs.map { it to false })
                            .distinctBy { it.first.id }
                            .map { (song, isFirst) ->
                                val playback = (if (isFirst) firstStats else secondStats)[song.id]
                                AlbumTrackComparison(
                                    title = song.title, artist = song.displayArtist,
                                    albumTitle = if (isFirst) item!!.title else comparisonItem!!.title,
                                    albumArtUri = song.albumArtUriString, isFirstAlbum = isFirst,
                                    durationMs = playback?.totalDurationMs ?: 0L, playCount = playback?.playCount ?: 0
                                )
                            }
                            .sortedWith(compareByDescending<AlbumTrackComparison> { it.durationMs }.thenBy { it.title.lowercase() })
                    } else emptyList()
                    val periodSummary = try {
                        if (previousAnchorDate == null) null
                        else if (item == null) {
                            playbackStatsRepository.loadSummary(range, songs, nowMillis, previousAnchorDate)
                        } else {
                            playbackStatsRepository.loadScopedSummary(
                                item.scope, item.value, range, songs, nowMillis, previousAnchorDate
                            )
                        }
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Exception) {
                        Timber.w(error, "Failed to load previous-period comparison")
                        null
                    }
                    LoadedDistribution(
                        summary = summary,
                        breakdown = breakdown,
                        comparisonSummary = comparisonSummary,
                        comparisonBreakdown = comparisonBreakdown,
                        combinedSummary = combinedSummary,
                        combinedBreakdown = combinedBreakdown,
                        comparisonError = comparisonItem != null && comparisonSummary == null,
                        periodSummary = periodSummary,
                        periodError = periodComparisonEnabled && periodSummary == null,
                        artistImages = artistImages,
                        artistIds = artistIds,
                        albumTrackCounts = albumTrackCounts,
                        albumTrackComparisons = albumTrackComparisons
                    )
                }
                _uiState.update {
                    it.copy(
                        summary = loaded.summary,
                        breakdown = loaded.breakdown,
                        comparisonSummary = loaded.comparisonSummary,
                        comparisonBreakdown = loaded.comparisonBreakdown,
                        combinedSummary = loaded.combinedSummary,
                        combinedBreakdown = loaded.combinedBreakdown,
                        comparisonError = loaded.comparisonError,
                        periodComparisonSummary = loaded.periodSummary,
                        periodComparisonError = loaded.periodError,
                        artistImages = loaded.artistImages,
                        artistIds = loaded.artistIds,
                        albumTrackCounts = loaded.albumTrackCounts,
                        albumTrackComparisons = loaded.albumTrackComparisons,
                        isLoading = false,
                        loadError = false
                    )
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                Timber.e(error, "Failed to load Distribution analytics")
                _uiState.update {
                    it.copy(
                        summary = null,
                        breakdown = null,
                        comparisonSummary = null,
                        comparisonBreakdown = null,
                        combinedSummary = null,
                        combinedBreakdown = null,
                        comparisonError = it.comparisonItem != null,
                        periodComparisonSummary = null,
                        periodComparisonError = it.periodComparisonEnabled,
                        isLoading = false,
                        loadError = true
                    )
                }
            }
        }
    }

    private data class LoadedDistribution(
        val summary: PlaybackStatsSummary,
        val breakdown: PlaybackDistributionBreakdown,
        val comparisonSummary: PlaybackStatsSummary?,
        val comparisonBreakdown: PlaybackStatsRepository.PlaybackDistributionBreakdown?,
        val combinedSummary: PlaybackStatsSummary?,
        val combinedBreakdown: PlaybackStatsRepository.PlaybackDistributionBreakdown?,
        val comparisonError: Boolean,
        val periodSummary: PlaybackStatsSummary?,
        val periodError: Boolean,
        val artistImages: Map<String, String>,
        val artistIds: Map<String, Long>,
        val albumTrackCounts: Map<String, Int>,
        val albumTrackComparisons: List<AlbumTrackComparison>
    )

}
