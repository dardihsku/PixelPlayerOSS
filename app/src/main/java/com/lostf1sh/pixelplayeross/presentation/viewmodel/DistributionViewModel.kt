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

    data class UiState(
        val query: String = "",
        val results: List<SearchEntry> = emptyList(),
        val selectedItem: SearchEntry? = null,
        val comparisonItem: SearchEntry? = null,
        val isChoosingComparison: Boolean = false,
        val comparisonSummary: PlaybackStatsSummary? = null,
        val comparisonError: Boolean = false,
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
                comparisonError = false,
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
                comparisonError = false,
                isChoosingComparison = false,
                query = "",
                results = emptyList()
            )
        }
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
                comparisonError = false,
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
        _uiState.update { it.copy(selectedRange = range) }
        loadCurrentSummary()
    }

    private fun loadCurrentSummary() {
        summaryJob?.cancel()
        val item = _uiState.value.selectedItem
        val range = _uiState.value.selectedRange
        summaryJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, loadError = false) }
            try {
                val (summary, breakdown, comparisonSummary) = withContext(dispatchers.io) {
                    // Distribution only needs songs that have recorded plays. Loading the
                    // entire library for every range change made this screen unnecessarily slow
                    // on large music collections.
                    val playedSongIds = playbackStatsRepository.loadPlayedSongIds()
                    val songs = if (playedSongIds.isEmpty()) {
                        emptyList()
                    } else {
                        musicRepository.getSongsByIdsOnce(playedSongIds)
                    }
                    val summary = if (item == null) {
                        playbackStatsRepository.loadSummary(range, songs)
                    } else {
                        playbackStatsRepository.loadScopedSummary(item.scope, item.value, range, songs)
                    }
                    val breakdown = playbackStatsRepository.loadDistributionBreakdown(
                        scope = item?.scope,
                        value = item?.value,
                        range = range,
                        songs = songs
                    )
                    val comparison = _uiState.value.comparisonItem
                    val comparisonSummary = comparison?.let {
                        playbackStatsRepository.loadScopedSummary(it.scope, it.value, range, songs)
                    }
                    Triple(summary, breakdown, comparisonSummary)
                }
                _uiState.update {
                    it.copy(
                        summary = summary,
                        breakdown = breakdown,
                        comparisonSummary = comparisonSummary,
                        comparisonError = false,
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
                        comparisonError = it.comparisonItem != null,
                        isLoading = false,
                        loadError = true
                    )
                }
            }
        }
    }

}
