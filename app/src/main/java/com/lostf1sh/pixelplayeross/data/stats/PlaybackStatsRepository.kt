package com.lostf1sh.pixelplayeross.data.stats

import android.content.Context
import android.util.AtomicFile
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.reflect.TypeToken
import com.lostf1sh.pixelplayeross.R
import com.lostf1sh.pixelplayeross.data.model.Song
import com.lostf1sh.pixelplayeross.utils.GenreParser
import kotlin.math.abs
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.Year
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import timber.log.Timber

@Singleton
class PlaybackStatsRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val gson = Gson()
    private val historyFile = File(context.filesDir, "playback_history.json")
    private val atomicHistoryFile = AtomicFile(historyFile)
    private val fileLock = Any()
    private var cachedEvents: List<PlaybackEvent>? = null
    private val eventsType = object : TypeToken<MutableList<PlaybackEvent>>() {}.type
    private val _refreshVersion = MutableStateFlow(0L)
    val refreshFlow: StateFlow<Long> = _refreshVersion.asStateFlow()

    private val sessionGapThresholdMs = TimeUnit.MINUTES.toMillis(30)

    data class PlaybackPositionRange(val startMs: Long, val endMs: Long, val timestamp: Long)

    data class PlaybackEvent(
        val songId: String,
        val timestamp: Long,
        val durationMs: Long,
        val startTimestamp: Long? = null,
        val endTimestamp: Long? = null,
        val fileIdentity: String? = null,
        val audioFingerprint: String? = null,
        val fingerprintDurationMs: Long? = null,
        val positionRanges: List<PlaybackPositionRange> = emptyList()
    )

    data class PlaybackHistoryEntry(
        val songId: String,
        val timestamp: Long
    )

    data class SongPlaybackSummary(
        val songId: String,
        val title: String,
        val artist: String,
        val albumArtUri: String?,
        val album: String,
        val albumTotalDurationMs: Long,
        val totalDurationMs: Long,
        val playCount: Int
    )

    data class ArtistPlaybackSummary(
        val artist: String,
        val totalDurationMs: Long,
        val playCount: Int,
        val uniqueSongs: Int,
        val activeDays: Int = 0,
        val activeMonths: Int = 0
    )

    data class GenrePlaybackSummary(
        val genre: String,
        val totalDurationMs: Long,
        val playCount: Int,
        val uniqueArtists: Int
    )

    data class AlbumPlaybackSummary(
        val album: String,
        val albumArtUri: String?,
        val totalDurationMs: Long,
        val playCount: Int,
        val uniqueSongs: Int,
        val albumId: Long? = null,
        val activeDays: Int = 0
    )

    data class TimelineEntry(
        val label: String,
        val totalDurationMs: Long,
        val playCount: Int
    )

    data class DistributionDay(val date: LocalDate, val totalDurationMs: Long, val playCount: Int)
    data class DistributionHour(val hour: Int, val totalDurationMs: Long, val playCount: Int)
    data class DistributionWeekday(val dayOfWeek: DayOfWeek, val totalDurationMs: Long, val playCount: Int)
    data class PlaybackDistributionBreakdown(
        val days: List<DistributionDay>,
        val hours: List<DistributionHour>,
        val weekdays: List<DistributionWeekday>,
        val totalDurationMs: Long,
        val totalPlayCount: Int
    )

    data class PlaybackSegment(
        val songId: String,
        val startMillis: Long,
        val endMillis: Long
    ) {
        val durationMs: Long
            get() = (endMillis - startMillis).coerceAtLeast(0L)
    }

    data class PlaybackSpan(
        val startMillis: Long,
        val endMillis: Long
    ) {
        val durationMs: Long
            get() = (endMillis - startMillis).coerceAtLeast(0L)
    }

    data class DayListeningDistribution(
        val bucketSizeMinutes: Int,
        val buckets: List<DailyListeningBucket>,
        val maxBucketDurationMs: Long,
        val days: List<DailyListeningDay>
    )

    data class DailyListeningBucket(
        val startMinute: Int,
        val endMinuteExclusive: Int,
        val totalDurationMs: Long
    )

    data class DailyListeningDay(
        val date: LocalDate,
        val buckets: List<DailyListeningBucket>,
        val totalDurationMs: Long
    )

    data class DailySongRecord(
        val date: LocalDate,
        val songId: String,
        val title: String,
        val artist: String,
        val albumArtUri: String?,
        val playCount: Int,
        val totalDurationMs: Long
    )

    data class MonthGenreDiversity(
        val yearMonth: YearMonth,
        val uniqueGenres: Int,
        val playCount: Int,
        val totalDurationMs: Long
    )

    data class DiscoveryEntry(
        val timestamp: Long,
        val songId: String,
        val title: String,
        val artist: String,
        val albumArtUri: String?
    )

    data class AlbumDiscoveryEntry(val timestamp: Long, val albumKey: String, val album: String, val albumArtUri: String?, val artist: String, val qualifyingSongs: Int)
    data class DailyAlbumRecord(val date: LocalDate, val albumKey: String, val album: String, val albumArtUri: String?, val artists: List<String>, val uniqueSongs: Int, val totalDurationMs: Long)
    data class DailyArtistRecord(val date: LocalDate, val artist: String, val albumArtUri: String?, val totalDurationMs: Long)
    data class AlbumJourney(val albumKey: String, val album: String, val albumArtUri: String?, val totalDurationMs: Long, val uniqueSongs: Int, val activeDays: Int, val firstListenTimestamp: Long, val lastListenTimestamp: Long)
    data class MusicConnection(val left: String, val right: String, val type: String, val sharedDays: Int)
    data class MonthlyListeningProfile(val yearMonth: YearMonth, val topArtist: String?, val topGenre: String?, val totalDurationMs: Long, val uniqueSongs: Int, val uniqueGenres: Int)

    data class PlaybackStatsSummary(
        val range: StatsTimeRange,
        val startTimestamp: Long?,
        val endTimestamp: Long,
        val totalDurationMs: Long,
        val totalPlayCount: Int,
        val uniqueSongs: Int,
        val averageDailyDurationMs: Long,
        val songs: List<SongPlaybackSummary> = emptyList(),
        val topSongs: List<SongPlaybackSummary> = emptyList(),
        val topGenres: List<GenrePlaybackSummary> = emptyList(),
        val timeline: List<TimelineEntry>,
        val topArtists: List<ArtistPlaybackSummary>,
        val topAlbums: List<AlbumPlaybackSummary>,
        val activeDays: Int,
        val longestStreakDays: Int,
        val totalSessions: Int,
        val averageSessionDurationMs: Long,
        val longestSessionDurationMs: Long,
        val averageSessionsPerDay: Double,
        val dayListeningDistribution: DayListeningDistribution?,
        val peakTimeline: TimelineEntry?,
        val peakDayLabel: String?,
        val peakDayDurationMs: Long,
        val newSongsDiscovered: Int = 0,
        val newArtistsDiscovered: Int = 0,
        val uniqueArtists: Int = 0,
        val uniqueAlbums: Int = 0,
        val uniqueGenres: Int = 0,
        val averagePlaysPerSong: Double = 0.0,
        val mostReplayedSongInDay: DailySongRecord? = null,
        val mostDiverseMonth: MonthGenreDiversity? = null,
        val dailyHighlights: List<DailySongRecord> = emptyList(),
        val mostConsistentAlbum: AlbumPlaybackSummary? = null,
        val mostPersistentArtist: ArtistPlaybackSummary? = null,
        val discoveries: List<DiscoveryEntry> = emptyList(),
        val albumDiscoveries: List<AlbumDiscoveryEntry> = emptyList(),
        val dailyAlbums: List<DailyAlbumRecord> = emptyList(),
        val dailyArtists: List<DailyArtistRecord> = emptyList(),
        val albumJourneys: List<AlbumJourney> = emptyList(),
        val musicConnections: List<MusicConnection> = emptyList(),
        val monthlyProfiles: List<MonthlyListeningProfile> = emptyList()
    ) {
        /** True when anything was listened to in [range]; an all-zero summary means no history yet. */
        fun hasListeningActivity(): Boolean =
            totalDurationMs > 0L ||
                totalPlayCount > 0 ||
                uniqueSongs > 0 ||
                activeDays > 0 ||
                totalSessions > 0
    }

    suspend fun recordPlayback(
        songId: String,
        durationMs: Long,
        timestamp: Long = System.currentTimeMillis(),
        fileIdentity: String? = null,
        positionRanges: List<PlaybackPositionRange> = emptyList()
    ) = withContext(Dispatchers.IO) {
        if (songId.isBlank()) return@withContext
        val coercedTimestamp = timestamp.coerceAtLeast(0L)
        val coercedDuration = durationMs.coerceAtLeast(0L)
        val start = (coercedTimestamp - coercedDuration).coerceAtLeast(0L)
        val sanitizedEvent = PlaybackEvent(
            songId = songId,
            timestamp = coercedTimestamp,
            durationMs = coercedDuration,
            startTimestamp = start,
            endTimestamp = coercedTimestamp,
            fileIdentity = fileIdentity,
            positionRanges = positionRanges.filter { it.endMs > it.startMs }
        )
        val writeSucceeded = updateEventsAtomically { events ->
            events += sanitizedEvent
            events
        }
        if (writeSucceeded) {
            notifyStatsChanged()
        }
    }

    /** Ids of the songs with at least one recorded play: the only songs a summary can show. */
    suspend fun loadPlayedSongIds(): Set<String> = withContext(Dispatchers.IO) {
        readEvents().mapTo(HashSet()) { it.songId }
    }

    suspend fun loadSummary(
        range: StatsTimeRange,
        songs: List<Song>,
        nowMillis: Long = System.currentTimeMillis(),
        anchorDate: LocalDate? = null,
        rankingLimit: Int = STATS_RANKING_LIMIT
    ): PlaybackStatsSummary = withContext(Dispatchers.IO) {
        val zoneId = ZoneId.systemDefault()
        val allEvents = reconcileEventsWithSongs(songs, readEvents())
        buildSummaryFromEvents(
            range = range,
            songs = songs,
            nowMillis = nowMillis,
            allEvents = allEvents,
            zoneId = zoneId,
            rankingLimit = rankingLimit,
            anchorDate = anchorDate
        )
    }

    internal fun buildSummaryFromEvents(
        range: StatsTimeRange,
        songs: List<Song>,
        nowMillis: Long,
        allEvents: List<PlaybackEvent>,
        zoneId: ZoneId = ZoneId.systemDefault(),
        rankingLimit: Int = STATS_RANKING_LIMIT,
        periodBounds: Pair<Long?, Long>? = null,
        anchorDate: LocalDate? = null
    ): PlaybackStatsSummary {
        val (startBound, endBound) = periodBounds ?: range.resolveBounds(allEvents, nowMillis, zoneId, anchorDate)
        val filteredEvents = clipEvents(allEvents, lowerBound = startBound, upperBound = endBound)

        val songMap = songs.associateBy { it.id }
        val firstPlayBySong = allEvents.groupBy { it.songId }.mapValues { (_, events) -> events.minOf { it.timestamp } }
        val newSongIds = firstPlayBySong.filter { (songId, firstPlayedAt) ->
            (startBound == null || firstPlayedAt >= startBound) && firstPlayedAt < endBound && songMap.containsKey(songId)
        }.keys
        val firstPlayByArtist = firstPlayBySong.entries
            .filter { songMap.containsKey(it.key) }
            .flatMap { (songId, firstPlayedAt) ->
                statsArtistNames(songMap[songId]).map { it to firstPlayedAt }
            }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, timestamps) -> timestamps.minOrNull() ?: Long.MAX_VALUE }
        val newArtistCount = firstPlayByArtist.values.count { firstPlayedAt ->
            (startBound == null || firstPlayedAt >= startBound) && firstPlayedAt < endBound
        }
        // Plays of songs that are no longer in the library are dropped, so deleted songs do not
        // linger in the top lists as "Unknown Artist" / "Unknown Album".
        val normalizedEvents = filteredEvents.filter { songMap.containsKey(it.songId) }

        val segmentsBySong = normalizedEvents
            .groupBy { it.songId }
            .mapValues { (_, eventsForSong) -> mergeSongEvents(eventsForSong) }

        val overallSpans = mergeSpans(segmentsBySong.values.flatten().map { PlaybackSpan(it.startMillis, it.endMillis) })
        val uniqueArtistCount = segmentsBySong.keys
            .flatMap { songId -> statsArtistNames(songMap[songId]) }
            .distinctBy { it.normalizedArtistKey() }
            .size
        val uniqueAlbumCount = segmentsBySong.keys
            .mapNotNull { songId -> songMap[songId] }
            .distinctBy { song -> if (song.albumId > 0L) "id:${song.albumId}" else "name:${song.album.trim().lowercase(Locale.ROOT)}" }
            .size
        val uniqueGenreCount = segmentsBySong.keys
            .flatMap { songId -> GenreParser.split(songMap[songId]?.genre) }
            .distinctBy { GenreParser.key(it) }
            .size
        val averagePlaysPerSong = if (segmentsBySong.isNotEmpty()) {
            segmentsBySong.values.sumOf { it.size }.toDouble() / segmentsBySong.size.toDouble()
        } else 0.0
        val mostReplayedSongInDay = segmentsBySong.entries
            .flatMap { (songId, songSegments) ->
                songSegments.map { segment ->
                    val date = Instant.ofEpochMilli(segment.endMillis.coerceAtLeast(0L)).atZone(zoneId).toLocalDate()
                    Triple(date, songId, segment)
                }
            }
            .groupBy { it.first to it.second }
            .mapNotNull { (key, plays) ->
                val song = songMap[key.second] ?: return@mapNotNull null
                DailySongRecord(
                    date = key.first,
                    songId = key.second,
                    title = song.title,
                    artist = song.displayArtist,
                    albumArtUri = song.albumArtUriString,
                    playCount = plays.size,
                    totalDurationMs = plays.sumOf { it.third.durationMs }
                )
            }
            .maxWithOrNull(compareBy<DailySongRecord> { it.playCount }.thenBy { it.totalDurationMs })
        val dailyHighlights = segmentsBySong.entries
            .flatMap { (songId, songSegments) ->
                songSegments.map { segment ->
                    val date = Instant.ofEpochMilli(segment.endMillis.coerceAtLeast(0L)).atZone(zoneId).toLocalDate()
                    Triple(date, songId, segment)
                }
            }
            .groupBy { it.first to it.second }
            .mapNotNull { (key, plays) ->
                val song = songMap[key.second] ?: return@mapNotNull null
                DailySongRecord(
                    date = key.first,
                    songId = key.second,
                    title = song.title,
                    artist = song.displayArtist,
                    albumArtUri = song.albumArtUriString,
                    playCount = plays.size,
                    totalDurationMs = plays.sumOf { it.third.durationMs }
                )
            }
            .groupBy { it.date }
            .mapNotNull { (_, records) -> records.maxWithOrNull(compareBy<DailySongRecord> { it.playCount }.thenBy { it.totalDurationMs }) }
            .sortedByDescending { it.date }
        val mostDiverseMonth = segmentsBySong.entries
            .flatMap { (songId, songSegments) ->
                val genres = GenreParser.split(songMap[songId]?.genre).map { GenreParser.key(it) }.toSet()
                songSegments.map { segment ->
                    val month = YearMonth.from(Instant.ofEpochMilli(segment.endMillis.coerceAtLeast(0L)).atZone(zoneId).toLocalDate())
                    Triple(month, segment, genres)
                }
            }
            .groupBy { it.first }
            .map { (month, entries) ->
                MonthGenreDiversity(
                    yearMonth = month,
                    uniqueGenres = entries.flatMap { it.third }.distinct().size,
                    playCount = entries.size,
                    totalDurationMs = entries.sumOf { it.second.durationMs }
                )
            }
            .maxWithOrNull(compareBy<MonthGenreDiversity> { it.uniqueGenres }.thenBy { it.playCount })

        val effectiveStart = startBound
            ?: overallSpans.minOfOrNull { it.startMillis }
            ?: normalizedEvents.minOfOrNull { it.startMillis() }
            ?: allEvents.minOfOrNull { it.startMillis() }
        val effectiveEnd = overallSpans.maxOfOrNull { it.endMillis } ?: endBound

        val totalDuration = overallSpans.sumOf { it.durationMs }
        val totalPlays = segmentsBySong.values.sumOf { it.size }
        val uniqueSongs = segmentsBySong.keys.size

        val albumDurationById = segmentsBySong.entries
            .groupBy { songMap[it.key]?.albumId ?: -1L }
            .mapValues { (_, entries) -> entries.sumOf { entry -> entry.value.sumOf { it.durationMs } } }

        val allSongs = segmentsBySong
            .mapNotNull { (songId, segmentsForSong) ->
                val song = songMap[songId] ?: return@mapNotNull null
                val title = song.title.takeIf { it.isNotBlank() }
                    ?: song.path.substringAfterLast('/').ifBlank { return@mapNotNull null }
                val artist = song.displayArtist.takeIf { it.isNotBlank() } ?: UNKNOWN_ARTIST
                SongPlaybackSummary(
                    songId = songId,
                    title = title,
                    artist = artist,
                    albumArtUri = song.albumArtUriString,
                    album = song.album,
                    albumTotalDurationMs = albumDurationById[song.albumId] ?: segmentsForSong.sumOf { it.durationMs },
                    totalDurationMs = segmentsForSong.sumOf { it.durationMs },
                    playCount = segmentsForSong.size
                )
            }
            .sortedWith(
                compareByDescending<SongPlaybackSummary> { it.totalDurationMs }
                    .thenByDescending { it.playCount }
            )
            .take(MAX_SONG_STATS_COUNT)
        val topSongs = allSongs.take(rankingLimit)

        // A song tagged "House; Electronic" counts towards both genres.
        val topGenres = segmentsBySong.entries
            .flatMap { entry ->
                GenreParser.split(songMap[entry.key]?.genre)
                    .ifEmpty { listOf(UNKNOWN_GENRE) }
                    .map { genre -> genre to entry }
            }
            .groupBy { (genre, _) -> GenreParser.key(genre) }
            .map { (_, genreEntries) ->
                // Named after the first spelling seen; "rock" and "Rock" are one genre.
                val genre = genreEntries.first().first
                val groupedSongs = genreEntries.map { (_, entry) -> entry }
                val flattened = groupedSongs.flatMap { it.value }
                val uniqueArtists = groupedSongs
                    .flatMap { (songId, _) ->
                        statsArtistNames(songMap[songId])
                    }
                    .distinctBy { it.normalizedArtistKey() }
                    .size
                GenrePlaybackSummary(
                    genre = genre,
                    totalDurationMs = flattened.sumOf { it.durationMs },
                    playCount = flattened.size,
                    uniqueArtists = uniqueArtists
                )
            }
            .sortedWith(
                compareByDescending<GenrePlaybackSummary> { it.totalDurationMs }
                    .thenByDescending { it.playCount }
            )
            .take(rankingLimit)

        var daySpan = 1L
        val averageDailyDuration = if (effectiveStart != null) {
            val startInstant = Instant.ofEpochMilli(effectiveStart)
            val endInstant = Instant.ofEpochMilli(effectiveEnd)
            val startDate = startInstant.atZone(zoneId).toLocalDate()
            val endDate = endInstant.atZone(zoneId).toLocalDate()
            daySpan = max(1L, java.time.temporal.ChronoUnit.DAYS.between(startDate, endDate) + 1)
            if (daySpan > 0) totalDuration / daySpan else totalDuration
        } else {
            totalDuration
        }

        val daySlices = overallSpans.flatMap { sliceSpanByDay(it, zoneId) }
        val eventsByDay = daySlices.groupBy { it.date }
        val activeDays = eventsByDay.size
        val sortedDays = eventsByDay.keys.sorted()
        var longestStreak = 0
        var currentStreak = 0
        var lastDay: java.time.LocalDate? = null
        sortedDays.forEach { day ->
            if (lastDay == null || day == lastDay.plusDays(1)) {
                currentStreak += 1
            } else {
                currentStreak = 1
            }
            if (currentStreak > longestStreak) {
                longestStreak = currentStreak
            }
            lastDay = day
        }

        val sessions = computeListeningSessions(overallSpans)
        val totalSessions = sessions.size
        val totalSessionDuration = sessions.sumOf { it.totalDuration }
        val averageSessionDuration = if (totalSessions > 0) totalSessionDuration / totalSessions else 0L
        val longestSessionDuration = sessions.maxOfOrNull { it.totalDuration } ?: 0L
        val averageSessionsPerDay = if (daySpan > 0) totalSessions.toDouble() / daySpan else 0.0

        val timelineBuckets = createTimelineBuckets(
            range = range,
            zoneId = zoneId,
            now = Instant.ofEpochMilli((endBound - 1L).coerceAtLeast(0L)),
            spans = overallSpans,
            fallbackStart = effectiveStart ?: endBound
        )
        val timelineEntries = accumulateTimelineEntries(timelineBuckets, overallSpans)

        val topArtists = segmentsBySong.entries
            .flatMap { (songId, segmentsForSong) ->
                statsArtistNames(songMap[songId]).map { artist ->
                    ArtistSongPlayback(
                        artist = artist,
                        songId = songId,
                        segments = segmentsForSong
                    )
                }
            }
            .groupBy { it.artist }
            .map { (artist, artistSongs) ->
                val flattened = artistSongs.flatMap { it.segments }
                val uniqueSongCount = artistSongs
                    .map { it.songId }
                    .toSet()
                    .size
                ArtistPlaybackSummary(
                    artist = artist,
                    totalDurationMs = flattened.sumOf { it.durationMs },
                    playCount = flattened.size,
                    uniqueSongs = uniqueSongCount,
                    activeDays = flattened.map { Instant.ofEpochMilli(it.endMillis.coerceAtLeast(0L)).atZone(zoneId).toLocalDate() }.distinct().size,
                    activeMonths = flattened.map { YearMonth.from(Instant.ofEpochMilli(it.endMillis.coerceAtLeast(0L)).atZone(zoneId).toLocalDate()) }.distinct().size
                )
            }
            .sortedWith(
                compareByDescending<ArtistPlaybackSummary> { it.totalDurationMs }
                    .thenByDescending { it.playCount }
            )
            .take(rankingLimit)

        val topAlbums = segmentsBySong.entries
            .groupBy { (songId, _) ->
                val song = songMap[songId]
                song?.album?.takeIf { it.isNotBlank() } ?: UNKNOWN_ALBUM
            }
            .map { (album, groupedSongs) ->
                val flattened = groupedSongs.flatMap { it.value }
                val uniqueSongCount = groupedSongs.size
                val firstSong = groupedSongs
                    .asSequence()
                    .mapNotNull { songMap[it.key] }
                    .firstOrNull()
                AlbumPlaybackSummary(
                    album = album,
                    albumArtUri = firstSong?.albumArtUriString,
                    totalDurationMs = flattened.sumOf { it.durationMs },
                    playCount = flattened.size,
                    uniqueSongs = uniqueSongCount,
                    albumId = firstSong?.albumId,
                    activeDays = flattened.map { Instant.ofEpochMilli(it.endMillis.coerceAtLeast(0L)).atZone(zoneId).toLocalDate() }.distinct().size
                )
            }
            .sortedWith(
                compareByDescending<AlbumPlaybackSummary> { it.totalDurationMs }
                    .thenByDescending { it.playCount }
            )
            .take(rankingLimit)

        val peakTimeline = timelineEntries
            .filter { it.totalDurationMs > 0L }
            .maxByOrNull { it.totalDurationMs }

        val durationsByDayOfWeek = daySlices.groupBy { slice ->
            slice.date.dayOfWeek
        }
        val peakDay = durationsByDayOfWeek.maxByOrNull { entry ->
            entry.value.sumOf { it.durationMs }
        }
        val peakDayLabel = peakDay?.key?.getDisplayName(TextStyle.FULL, Locale.getDefault())
        val peakDayDuration = peakDay?.value?.sumOf { it.durationMs } ?: 0L
        val dayListeningDistribution = if (range == StatsTimeRange.DAY || range == StatsTimeRange.WEEK) {
            computeDayListeningDistribution(
                spans = overallSpans,
                zoneId = zoneId,
                range = range,
                startBound = startBound,
                endBound = endBound
            )
        } else null

        return PlaybackStatsSummary(
            range = range,
            startTimestamp = startBound,
            endTimestamp = endBound,
            totalDurationMs = totalDuration,
            totalPlayCount = totalPlays,
            uniqueSongs = uniqueSongs,
            averageDailyDurationMs = averageDailyDuration,
            songs = allSongs,
            topSongs = topSongs,
            timeline = timelineEntries,
            topGenres = topGenres,
            topArtists = topArtists,
            topAlbums = topAlbums,
            activeDays = activeDays,
            longestStreakDays = longestStreak,
            totalSessions = totalSessions,
            averageSessionDurationMs = averageSessionDuration,
            longestSessionDurationMs = longestSessionDuration,
            averageSessionsPerDay = averageSessionsPerDay,
            dayListeningDistribution = dayListeningDistribution,
            peakTimeline = peakTimeline,
            peakDayLabel = peakDayLabel,
            peakDayDurationMs = peakDayDuration,
            newSongsDiscovered = newSongIds.size,
            newArtistsDiscovered = newArtistCount,
            uniqueArtists = uniqueArtistCount,
            uniqueAlbums = uniqueAlbumCount,
            uniqueGenres = uniqueGenreCount,
            averagePlaysPerSong = averagePlaysPerSong,
            mostReplayedSongInDay = mostReplayedSongInDay,
            mostDiverseMonth = mostDiverseMonth,
            dailyHighlights = dailyHighlights,
            mostConsistentAlbum = topAlbums.maxWithOrNull(compareBy<AlbumPlaybackSummary> { it.activeDays }.thenBy { it.totalDurationMs }),
            mostPersistentArtist = topArtists.maxWithOrNull(compareBy<ArtistPlaybackSummary> { it.activeMonths }.thenBy { it.totalDurationMs }),
            discoveries = buildQualifiedSongDiscoveries(allEvents, songMap, zoneId)
                .filter { (startBound == null || it.timestamp >= startBound) && it.timestamp < endBound }
                .sortedByDescending { it.timestamp },
            albumDiscoveries = buildQualifiedAlbumDiscoveries(allEvents, songMap, zoneId)
                .filter { (startBound == null || it.timestamp >= startBound) && it.timestamp < endBound }
                .sortedByDescending { it.timestamp },
            dailyAlbums = buildDailyAlbumRecords(segmentsBySong, songMap, zoneId)
                .filter { (startBound == null || it.date.atStartOfDay(zoneId).toInstant().toEpochMilli() < endBound) && it.date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() > (startBound ?: Long.MIN_VALUE) }
                .sortedByDescending { it.date },
            dailyArtists = buildDailyArtistRecords(segmentsBySong, songMap, zoneId)
                .filter { (startBound == null || it.date.atStartOfDay(zoneId).toInstant().toEpochMilli() < endBound) && it.date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli() > (startBound ?: Long.MIN_VALUE) }
                .sortedByDescending { it.date },
            albumJourneys = buildAlbumJourneys(segmentsBySong, songMap, allEvents, zoneId),
            musicConnections = buildMusicConnections(segmentsBySong, songMap, zoneId),
            monthlyProfiles = buildMonthlyProfiles(segmentsBySong, songMap, zoneId)
        )
    }

    /**
     * The recap of calendar [year] as of [nowMillis], or null when that year has not started.
     * Its summary is aggregated exactly like the Stats year view, so both screens agree.
     */
    suspend fun loadRecap(
        year: Int,
        songs: List<Song>,
        nowMillis: Long = System.currentTimeMillis()
    ): ListeningRecap? {
        val allEvents = withContext(Dispatchers.IO) {
            reconcileEventsWithSongs(songs, readEvents())
        }
        return withContext(Dispatchers.Default) {
            buildRecapFromEvents(
                year = year,
                songs = songs,
                nowMillis = nowMillis,
                allEvents = allEvents,
                zoneId = ZoneId.systemDefault()
            )
        }
    }

    /** A snapshot for an arbitrary calendar period, using the same rankings as Stats. */
    suspend fun loadPeriodSummary(
        period: RecapPeriod,
        songs: List<Song>,
        nowMillis: Long = System.currentTimeMillis()
    ): PlaybackStatsSummary? = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val bounds = period.bounds(nowMillis, zone) ?: return@withContext null
        val range = when (period.type) {
            RecapPeriodType.ALL_TIME -> StatsTimeRange.ALL
            RecapPeriodType.YEAR -> StatsTimeRange.YEAR
            RecapPeriodType.MONTH -> StatsTimeRange.MONTH
            RecapPeriodType.WEEK -> StatsTimeRange.WEEK
            RecapPeriodType.DAY -> StatsTimeRange.DAY
        }
        buildSummaryFromEvents(
            range = range,
            songs = songs,
            nowMillis = bounds.second,
            allEvents = reconcileEventsWithSongs(songs, readEvents()),
            zoneId = zone,
            rankingLimit = RECAP_RANKING_LIMIT,
            periodBounds = bounds
        )
    }

    /** Listened time per local calendar year across the whole history, oldest year first. */
    suspend fun loadRecapYearTotals(): List<RecapYearTotal> {
        val allEvents = withContext(Dispatchers.IO) { readEvents() }
        return withContext(Dispatchers.Default) {
            recapYearTotals(allEvents, ZoneId.systemDefault())
        }
    }

    internal fun buildRecapFromEvents(
        year: Int,
        songs: List<Song>,
        nowMillis: Long,
        allEvents: List<PlaybackEvent>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): ListeningRecap? {
        return buildPeriodRecapFromEvents(RecapPeriod(RecapPeriodType.YEAR, LocalDate.of(year, 1, 1)), songs, nowMillis, allEvents, zoneId)
    }

    suspend fun loadPeriodRecap(period: RecapPeriod, songs: List<Song>, nowMillis: Long = System.currentTimeMillis()): ListeningRecap? {
        val events = withContext(Dispatchers.IO) {
            reconcileEventsWithSongs(songs, readEvents())
        }
        return withContext(Dispatchers.Default) { buildPeriodRecapFromEvents(period, songs, nowMillis, events, ZoneId.systemDefault()) }
    }

    internal fun buildPeriodRecapFromEvents(period: RecapPeriod, songs: List<Song>, nowMillis: Long, allEvents: List<PlaybackEvent>, zoneId: ZoneId): ListeningRecap? {
        val bounds = period.bounds(nowMillis, zoneId) ?: return null
        val year = period.date.year
        // With "now" at the recap's end, the year range is exactly this calendar year,
        // twelve month buckets included.
        val summary = buildSummaryFromEvents(
            range = StatsTimeRange.YEAR,
            songs = songs,
            nowMillis = bounds.second,
            periodBounds = bounds,
            allEvents = allEvents,
            zoneId = zoneId,
            rankingLimit = RECAP_RANKING_LIMIT
        )

        val songMap = songs.associateBy { it.id }
        val segmentsBySong = clipEvents(allEvents, lowerBound = bounds.first, upperBound = bounds.second)
            .groupBy { it.songId }
            .mapValues { (_, eventsForSong) -> mergeSongEvents(eventsForSong) }
        val spans = mergeSpans(segmentsBySong.values.flatten().map { PlaybackSpan(it.startMillis, it.endMillis) })

        val uniqueArtists = segmentsBySong.keys
            .flatMap { songId -> statsArtistNames(songMap[songId]) }
            .filter { it != UNKNOWN_ARTIST }
            .distinctBy { it.normalizedArtistKey() }
            .size
        val uniqueAlbums = segmentsBySong.keys
            .mapNotNull { songMap[it] }
            .filter { it.album.isNotBlank() }
            .distinctBy { it.albumId }
            .size

        val daySlices = spans.flatMap { sliceSpanByDay(it, zoneId) }
        // Ties go to the earliest date.
        val biggestDay = daySlices
            .groupBy { it.date }
            .mapValues { (_, slices) -> slices.sumOf { it.durationMs } }
            .maxWithOrNull(compareBy<Map.Entry<LocalDate, Long>> { it.value }.thenByDescending { it.key })
        val favoriteDayOfWeek = daySlices
            .groupBy { it.date.dayOfWeek }
            .mapValues { (_, slices) -> slices.sumOf { it.durationMs } }
            .maxByOrNull { it.value }
            ?.key
        val hourly = hourlyDurations(spans, zoneId)

        // Segments are sorted per song, so each song's first one is its earliest play.
        val firstSong = segmentsBySong
            .mapNotNull { (songId, segments) ->
                val song = songMap[songId] ?: return@mapNotNull null
                segments.first().startMillis to song
            }
            .minByOrNull { it.first }
            ?.second
            ?.let { song ->
                RecapSong(
                    songId = song.id,
                    title = song.title.ifBlank { song.path.substringAfterLast('/') },
                    artist = song.displayArtist,
                    albumArtUri = song.albumArtUriString
                )
            }

        // Per-song time, so overlapping plays (crossfades) weigh the same as in the top lists.
        val listenedMsBySong = segmentsBySong.mapValues { (_, segments) -> segments.sumOf { it.durationMs } }
        val listenedMsByReleaseYear = listenedMsBySong.entries
            .groupBy({ (songId, _) -> songMap[songId]?.year ?: 0 }, { it.value })
            .mapValues { (_, durations) -> durations.sum() }
        val decade = dominantDecade(listenedMsByReleaseYear, listenedMsBySong.values.sum())

        return ListeningRecap(
            year = year,
            isYearComplete = run {
                val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
                !period.isOngoing(today) || (period.type == RecapPeriodType.YEAR && today.month == java.time.Month.DECEMBER)
            },
            summary = summary,
            daysInRange = if (bounds.first == null) 1 else java.time.temporal.ChronoUnit.DAYS.between(period.startDate!!, Instant.ofEpochMilli(bounds.second - 1).atZone(zoneId).toLocalDate()).toInt() + 1,
            uniqueArtists = uniqueArtists,
            uniqueAlbums = uniqueAlbums,
            monthlyDurationsMs = summary.timeline.map { it.totalDurationMs },
            hourlyDurationsMs = hourly.toList(),
            personality = classifyPersonality(hourly),
            favoriteDayOfWeek = favoriteDayOfWeek,
            biggestDay = biggestDay?.key,
            biggestDayDurationMs = biggestDay?.value ?: 0L,
            firstSong = firstSong,
            topDecade = decade?.decade,
            topDecadeShare = decade?.share ?: 0f
        )
    }

    /**
     * Listened time per local calendar year, oldest first. Overlapping events count once, and
     * a play running past midnight on New Year's Eve is split between both years.
     */
    internal fun recapYearTotals(
        allEvents: List<PlaybackEvent>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<RecapYearTotal> {
        val spans = mergeSpans(
            allEvents
                .map { PlaybackSpan(it.startMillis(), it.endMillis()) }
                .filter { it.durationMs > 0L }
        )
        val totals = sortedMapOf<Int, Long>()
        spans.forEach { span ->
            var cursor = span.startMillis
            while (cursor < span.endMillis) {
                val year = Instant.ofEpochMilli(cursor).atZone(zoneId).year
                val nextYearStart = LocalDate.of(year + 1, 1, 1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                val sliceEnd = min(span.endMillis, nextYearStart)
                totals[year] = (totals[year] ?: 0L) + (sliceEnd - cursor)
                cursor = sliceEnd
            }
        }
        return totals.map { (year, listenedMs) -> RecapYearTotal(year = year, listenedMs = listenedMs) }
    }

    /**
     * Builds a history summary for one library item. Artist, album and genre scopes are resolved
     * from the current Song metadata, so editing a song's tags moves its existing listening
     * history into the newly assigned artist, album or genre.
     *
     * [scope] is one of: song, album, artist, genre. Album accepts an album ID or title.
     */
    suspend fun loadScopedSummary(
        scope: String,
        value: String,
        range: StatsTimeRange,
        songs: List<Song>,
        nowMillis: Long = System.currentTimeMillis(),
        anchorDate: LocalDate? = null,
        additionalScope: Pair<String, String>? = null,
        rankingLimit: Int = STATS_RANKING_LIMIT
    ): PlaybackStatsSummary = withContext(Dispatchers.IO) {
        fun songsForScope(scopeName: String, rawValue: String): List<Song> {
            val normalizedValue = rawValue.trim()
            return when (scopeName.lowercase(Locale.ROOT)) {
                "song" -> songs.filter { it.id == normalizedValue }
                "album" -> songs.filter { it.albumId.toString() == normalizedValue || it.album.equals(normalizedValue, ignoreCase = true) }
                "artist" -> songs.filter { song -> statsArtistNames(song).any { it.equals(normalizedValue, ignoreCase = true) } || song.artistId.toString() == normalizedValue }
                "genre" -> songs.filter { song -> GenreParser.split(song.genre).any { it.equals(normalizedValue, ignoreCase = true) } }
                else -> emptyList()
            }
        }
        val scopedSongs = (songsForScope(scope, value) + additionalScope?.let { songsForScope(it.first, it.second) }.orEmpty()).distinctBy { it.id }
        buildSummaryFromEvents(
            range = range, songs = scopedSongs, nowMillis = nowMillis,
            allEvents = reconcileEventsWithSongs(songs, readEvents()),
            zoneId = ZoneId.systemDefault(), rankingLimit = rankingLimit, anchorDate = anchorDate
        )
    }

    /** Builds an exact calendar-date summary for custom comparisons. End date is inclusive. */
    suspend fun loadCustomSummary(
        scope: String?,
        value: String?,
        startDate: LocalDate,
        endDateInclusive: LocalDate,
        songs: List<Song>,
        nowMillis: Long = System.currentTimeMillis()
    ): PlaybackStatsSummary = withContext(Dispatchers.IO) {
        require(!endDateInclusive.isBefore(startDate)) { "End date must not be before start date." }
        val zone = ZoneId.systemDefault()
        val scopedSongs = when (scope?.lowercase(Locale.ROOT)) {
            "song" -> songs.filter { it.id == value }
            "album" -> songs.filter { it.albumId.toString() == value || it.album.equals(value.orEmpty(), true) }
            "artist" -> songs.filter { song ->
                statsArtistNames(song).any { it.equals(value.orEmpty(), true) } || song.artistId.toString() == value
            }
            "genre" -> songs.filter { song -> GenreParser.split(song.genre).any { it.equals(value.orEmpty(), true) } }
            else -> songs
        }
        val startBound = minOf(startDate.atStartOfDay(zone).toInstant().toEpochMilli(), nowMillis)
        val requestedEnd = endDateInclusive.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val endBound = maxOf(startBound, minOf(requestedEnd, nowMillis))
        buildSummaryFromEvents(
            range = StatsTimeRange.ALL,
            songs = scopedSongs,
            nowMillis = nowMillis,
            allEvents = reconcileEventsWithSongs(songs, readEvents()),
            zoneId = zone,
            periodBounds = startBound to endBound
        )
    }

    /**
     * Detailed Distribution buckets. Durations are split across local hour/day boundaries;
     * each play is counted once in the hour and date where its recorded interval ends.
     */
    suspend fun loadDistributionBreakdown(
        scope: String?,
        value: String?,
        range: StatsTimeRange,
        songs: List<Song>,
        nowMillis: Long = System.currentTimeMillis(),
        additionalScope: Pair<String, String>? = null
    ): PlaybackDistributionBreakdown = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        fun songsForScope(scopeName: String?, rawValue: String?): List<Song> = when (scopeName?.lowercase(Locale.ROOT)) {
            "song" -> songs.filter { it.id == rawValue }
            "album" -> songs.filter { it.albumId.toString() == rawValue || it.album.equals(rawValue.orEmpty(), true) }
            "artist" -> songs.filter { song -> statsArtistNames(song).any { it.equals(rawValue.orEmpty(), true) } || song.artistId.toString() == rawValue }
            "genre" -> songs.filter { song -> GenreParser.split(song.genre).any { it.equals(rawValue.orEmpty(), true) } }
            else -> songs
        }
        val scopedSongs = (songsForScope(scope, value) + additionalScope?.let { songsForScope(it.first, it.second) }.orEmpty()).distinctBy { it.id }
        val events = reconcileEventsWithSongs(songs, readEvents())
        val (lower, upper) = range.resolveBounds(events, nowMillis, zone)
        val allowedIds = scopedSongs.mapTo(HashSet()) { it.id }
        val scopedEvents = clipEvents(events, lowerBound = lower, upperBound = upper)
            .filter { it.songId in allowedIds }
        val spans = mergeSpans(
            scopedEvents.groupBy { it.songId }.flatMap { (_, songEvents) ->
                mergeSongEvents(songEvents).map { PlaybackSpan(it.startMillis, it.endMillis) }
            }
        )
        val dayDurations = sortedMapOf<LocalDate, Long>()
        val hourDurations = LongArray(24)
        val weekdayDurations = LongArray(7)
        spans.forEach { span ->
            var cursor = span.startMillis
            while (cursor < span.endMillis) {
                val local = Instant.ofEpochMilli(cursor).atZone(zone)
                val nextHour = local.withMinute(0).withSecond(0).withNano(0).plusHours(1).toInstant().toEpochMilli()
                val sliceEnd = min(span.endMillis, nextHour)
                val duration = (sliceEnd - cursor).coerceAtLeast(0L)
                if (duration > 0L) {
                    dayDurations[local.toLocalDate()] = (dayDurations[local.toLocalDate()] ?: 0L) + duration
                    hourDurations[local.hour] += duration
                    weekdayDurations[local.dayOfWeek.value - 1] += duration
                }
                cursor = if (sliceEnd > cursor) sliceEnd else span.endMillis
            }
        }
        val dayPlays = mutableMapOf<LocalDate, Int>()
        val hourPlays = IntArray(24)
        val weekdayPlays = IntArray(7)
        scopedEvents.forEach { event ->
            val local = Instant.ofEpochMilli(event.endMillis()).atZone(zone)
            dayPlays[local.toLocalDate()] = (dayPlays[local.toLocalDate()] ?: 0) + 1
            hourPlays[local.hour] += 1
            weekdayPlays[local.dayOfWeek.value - 1] += 1
        }
        PlaybackDistributionBreakdown(
            days = dayDurations.map { (date, duration) -> DistributionDay(date, duration, dayPlays[date] ?: 0) },
            hours = (0 until 24).map { hour -> DistributionHour(hour, hourDurations[hour], hourPlays[hour]) },
            weekdays = DayOfWeek.values().map { day ->
                val index = day.value - 1
                DistributionWeekday(day, weekdayDurations[index], weekdayPlays[index])
            },
            totalDurationMs = spans.sumOf { it.durationMs },
            totalPlayCount = scopedEvents.size
        )
    }

    suspend fun exportEventsForBackup(songs: List<Song> = emptyList()): List<PlaybackEvent> = withContext(Dispatchers.IO) {
        val events = if (songs.isEmpty()) {
            readEvents()
        } else {
            reconcileEventsWithSongs(
                songs = songs,
                events = readEvents(),
                generateMissingFingerprints = true
            )
        }
        events.map { event -> sanitizeEvent(event) }
    }

    /**
     * Reconnect history by same-device file identity first, then by a portable acoustic
     * fingerprint. Fingerprints are generated only for songs with history or matching durations.
     */
    private suspend fun reconcileEventsWithSongs(
        songs: List<Song>,
        events: List<PlaybackEvent>,
        generateMissingFingerprints: Boolean = false
    ): List<PlaybackEvent> {
        if (songs.isEmpty() || events.isEmpty()) return events

        val songsById = songs.associateBy { it.id }
        val identityBySongId = songs.mapNotNull { song ->
            AudioFileIdentity.fromPath(song.path)?.let { identity -> song.id to identity }
        }.toMap()
        val songIdByIdentity = identityBySongId.entries.associate { (songId, identity) -> identity to songId }

        val songsNeedingFingerprint = linkedSetOf<String>()
        if (generateMissingFingerprints) events.forEach { event ->
            if (event.audioFingerprint == null) {
                val currentId = event.fileIdentity?.let(songIdByIdentity::get)
                    ?: if (event.fileIdentity == null && songsById.containsKey(event.songId)) event.songId else null
                if (currentId != null) songsNeedingFingerprint += currentId
            }
        }

        val targetFingerprintDurations = events
            .filter { it.audioFingerprint != null && it.fileIdentity?.let(songIdByIdentity::get) == null }
            .mapNotNull { it.fingerprintDurationMs?.takeIf { duration -> duration > 0L } }
            .distinct()

        // Fingerprint matching reads audio files. Keep it out of interactive Stats,
        // Recap, and Distribution loads; it is only enabled for explicit backup export.
        val fingerprintCandidates = if (generateMissingFingerprints) {
            songs.filter { song ->
                song.id in songsNeedingFingerprint ||
                    (song.duration > 0L && targetFingerprintDurations.any { duration ->
                        abs(song.duration - duration) <= FINGERPRINT_DURATION_TOLERANCE_MS
                    })
            }
        } else {
            emptyList()
        }

        val fingerprintBySongId = fingerprintCandidates.associateNotNull { song ->
            AudioContentFingerprint.fromPath(song.path, song.duration)?.let { song.id to it }
        }
        val songIdsByFingerprint = fingerprintBySongId.entries
            .groupBy({ it.value.id }, { it.key })
        var changed = false

        val reconciled = events.map { event ->
            val identitySongId = event.fileIdentity?.let(songIdByIdentity::get)
            val fingerprintSongId = event.audioFingerprint
                ?.let(songIdsByFingerprint::get)
                ?.singleOrNull()
            val legacySongId = if (
                event.audioFingerprint == null &&
                event.fileIdentity == null &&
                songsById.containsKey(event.songId)
            ) event.songId else null

            val resolvedSongId = identitySongId ?: fingerprintSongId ?: legacySongId
            val targetSong = resolvedSongId?.let(songsById::get)
            val generatedFingerprint = if (generateMissingFingerprints) {
                targetSong?.let { fingerprintBySongId[it.id] }
            } else {
                null
            }
            val fingerprint = event.audioFingerprint ?: generatedFingerprint?.id
            val fingerprintDuration = event.fingerprintDurationMs
                ?: generatedFingerprint?.durationMs
            val currentIdentity = targetSong?.let { identityBySongId[it.id] }
            val finalSongId = when {
                resolvedSongId != null -> resolvedSongId
                fingerprint != null -> "unresolved:fingerprint:$fingerprint"
                event.fileIdentity != null -> "unresolved:" + event.fileIdentity
                else -> event.songId
            }

            val updated = event.copy(
                songId = finalSongId,
                fileIdentity = currentIdentity ?: event.fileIdentity,
                audioFingerprint = fingerprint,
                fingerprintDurationMs = fingerprintDuration
            )
            if (updated != event) changed = true
            updated
        }

        if (changed) {
            val writeSucceeded = updateEventsAtomically { reconciled.toMutableList() }
            if (writeSucceeded) notifyStatsChanged()
        }
        return reconciled
    }

    private inline fun <K, V : Any> Iterable<K>.associateNotNull(
        transform: (K) -> Pair<String, V>?
    ): Map<String, V> = mapNotNull(transform).toMap()

    suspend fun loadPlaybackHistory(limit: Int = DEFAULT_PLAYBACK_HISTORY_LIMIT): List<PlaybackHistoryEntry> = withContext(Dispatchers.IO) {
        if (limit <= 0) return@withContext emptyList()
        val safeLimit = limit.coerceAtMost(MAX_PLAYBACK_HISTORY_LIMIT)
        readEvents()
            .asSequence()
            .sortedByDescending { event -> event.timestamp }
            .take(safeLimit)
            .map { event ->
                PlaybackHistoryEntry(
                    songId = event.songId,
                    timestamp = event.timestamp.coerceAtLeast(0L)
                )
            }
            .toList()
    }

    suspend fun importEventsFromBackup(
        events: List<PlaybackEvent>,
        clearExisting: Boolean = true
    ) = withContext(Dispatchers.IO) {
        val writeSucceeded = updateEventsAtomically { existingEvents ->
            val base = if (clearExisting) {
                emptyList()
            } else {
                existingEvents
            }
            val merged = (base + events)
                .map { event -> sanitizeEvent(event) }
                .distinctBy { event ->
                    "${event.audioFingerprint ?: event.fileIdentity ?: event.songId}:${event.startMillis()}:${event.endMillis()}:${event.durationMs}"
                }
                .sortedBy { event -> event.timestamp }
                .toMutableList()
            merged
        }
        if (writeSucceeded) {
            notifyStatsChanged()
        }
    }

    fun requestRefresh() {
        notifyStatsChanged()
    }

    private fun readEvents(): List<PlaybackEvent> {
        synchronized(fileLock) { cachedEvents }?.let { return it }
        val raw = synchronized(fileLock) { readRawHistoryLocked() }
        return parseEvents(raw).also { parsed ->
            synchronized(fileLock) { if (cachedEvents == null) cachedEvents = parsed }
        }
    }

    private fun readRawHistoryLocked(): String? {
        return runCatching {
            atomicHistoryFile.openRead().bufferedReader(Charsets.UTF_8).use { it.readText() }
        }
            .onFailure { throwable ->
                if (throwable !is FileNotFoundException) {
                    Timber.e(throwable, "Failed reading playback history")
                }
            }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    private fun parseEvents(raw: String?): MutableList<PlaybackEvent> {
        if (raw.isNullOrBlank()) {
            return mutableListOf()
        }

        return runCatching {
            val element = gson.fromJson(raw, JsonElement::class.java)
            parseElement(element)
        }.getOrElse { throwable ->
            Timber.e(throwable, "Failed parsing playback history")
            mutableListOf()
        }
    }

    private fun parseElement(element: JsonElement?): MutableList<PlaybackEvent> {
        if (element == null || element.isJsonNull) return mutableListOf()
        if (element.isJsonArray) {
            val parsed: MutableList<PlaybackEvent> = gson.fromJson(element, eventsType)
            return parsed.mapTo(mutableListOf()) { sanitizeEvent(it) }
        }
        return mutableListOf()
    }

    private fun sanitizeEvent(event: PlaybackEvent): PlaybackEvent {
        val safeDuration = event.durationMs.coerceAtLeast(0L)
        val safeEnd = (event.endTimestamp ?: event.timestamp).coerceAtLeast(0L)
        val safeStart = when {
            event.startTimestamp != null -> event.startTimestamp.coerceIn(0L, safeEnd)
            safeDuration > 0L -> (safeEnd - safeDuration).coerceAtLeast(0L)
            else -> safeEnd
        }
        val normalizedDuration = (safeEnd - safeStart).coerceAtLeast(0L)
        val finalDuration = when {
            event.startTimestamp == null && safeDuration in 1 until normalizedDuration -> safeDuration
            else -> normalizedDuration
        }
        val finalStart = (safeEnd - finalDuration).coerceAtLeast(0L)
        return event.copy(
            songId = event.songId,
            timestamp = safeEnd,
            durationMs = finalDuration,
            startTimestamp = finalStart,
            endTimestamp = safeEnd,
            fileIdentity = event.fileIdentity?.takeIf { it.isNotBlank() },
            audioFingerprint = event.audioFingerprint?.takeIf { it.isNotBlank() },
            fingerprintDurationMs = event.fingerprintDurationMs?.takeIf { it > 0L }
        )
    }

    /** [events] clipped to [lowerBound]..[upperBound]; events with nothing left inside are dropped. */
    private fun clipEvents(
        events: List<PlaybackEvent>,
        lowerBound: Long?,
        upperBound: Long
    ): List<PlaybackEvent> {
        val lower = lowerBound ?: Long.MIN_VALUE
        return events.mapNotNull { event ->
            val start = event.startMillis()
            val end = event.endMillis()
            if (end < lower || start > upperBound) {
                return@mapNotNull null
            }

            val clippedStart = max(start, lower)
            val clippedEnd = min(end, upperBound)
            val clippedDuration = (clippedEnd - clippedStart).coerceAtLeast(0L)
            if (clippedDuration <= 0L) {
                return@mapNotNull null
            }

            event.copy(
                timestamp = clippedEnd,
                durationMs = clippedDuration,
                startTimestamp = clippedStart,
                endTimestamp = clippedEnd
            )
        }
    }

    private fun buildQualifiedSongDiscoveries(events: List<PlaybackEvent>, songMap: Map<String, Song>, zoneId: ZoneId): List<DiscoveryEntry> {
        return events.flatMap { event -> event.positionRanges.orEmpty().map { event.songId to it } }
            .groupBy({ it.first }, { it.second }).mapNotNull { (songId, ranges) ->
                val song = songMap[songId] ?: return@mapNotNull null
                val firstQualified = ranges.groupBy { Instant.ofEpochMilli(it.timestamp).atZone(zoneId).toLocalDate() }
                    .mapNotNull { (_, dayRanges) ->
                        val spans = dayRanges.map { PlaybackSpan(it.startMs, it.endMs) }
                        if (mergeSpans(spans).sumOf { it.durationMs } < DISCOVERY_COVERAGE_THRESHOLD_MS) null
                        else dayRanges.maxOf { it.timestamp }
                    }.minOrNull() ?: return@mapNotNull null
                DiscoveryEntry(firstQualified, songId, song.title, song.displayArtist, song.albumArtUriString)
            }
    }

    private fun buildQualifiedAlbumDiscoveries(events: List<PlaybackEvent>, songMap: Map<String, Song>, zoneId: ZoneId): List<AlbumDiscoveryEntry> {
        val qualified = buildQualifiedSongDiscoveries(events, songMap, zoneId).mapNotNull { discovery ->
            val song = songMap[discovery.songId] ?: return@mapNotNull null
            val key = if (song.albumId > 0L) "id:${song.albumId}" else "name:${song.album.trim().lowercase(Locale.ROOT)}"
            Triple(Instant.ofEpochMilli(discovery.timestamp).atZone(zoneId).toLocalDate(), key, discovery)
        }
        return qualified.groupBy { it.first to it.second }.mapNotNull { (key, entries) ->
            val unique = entries.distinctBy { it.third.songId }
            if (unique.size < 3) return@mapNotNull null
            val song = songMap[unique.first().third.songId] ?: return@mapNotNull null
            AlbumDiscoveryEntry(unique.maxOf { it.third.timestamp }, key.second, song.album, song.albumArtUriString, song.displayArtist, unique.size)
        }
    }

    private fun buildDailyAlbumRecords(segmentsBySong: Map<String, List<PlaybackSegment>>, songMap: Map<String, Song>, zoneId: ZoneId): List<DailyAlbumRecord> {
        data class Part(val date: LocalDate, val key: String, val songId: String, val song: Song, val duration: Long)
        val parts = segmentsBySong.flatMap { (songId, segments) ->
            val song = songMap[songId] ?: return@flatMap emptyList()
            val key = if (song.albumId > 0L) "id:${song.albumId}" else "name:${song.album.trim().lowercase(Locale.ROOT)}"
            segments.flatMap { segment -> sliceSpanByDay(PlaybackSpan(segment.startMillis, segment.endMillis), zoneId).map { Part(it.date, key, songId, song, it.durationMs) } }
        }
        return parts.groupBy { it.date to it.key }.map { (key, entries) ->
            val song = entries.first().song
            DailyAlbumRecord(key.first, key.second, song.album, song.albumArtUriString, entries.map { it.song.displayArtist }.filter { it.isNotBlank() }.distinct(), entries.map { it.songId }.distinct().size, entries.sumOf { it.duration })
        }
    }

    private fun buildDailyArtistRecords(segmentsBySong: Map<String, List<PlaybackSegment>>, songMap: Map<String, Song>, zoneId: ZoneId): List<DailyArtistRecord> {
        data class Part(val date: LocalDate, val artist: String, val art: String?, val duration: Long)
        val parts = segmentsBySong.flatMap { (songId, segments) ->
            val song = songMap[songId] ?: return@flatMap emptyList()
            segments.flatMap { segment -> sliceSpanByDay(PlaybackSpan(segment.startMillis, segment.endMillis), zoneId).map { Part(it.date, song.displayArtist, song.albumArtUriString, it.durationMs) } }
        }
        return parts.groupBy { it.date to it.artist }.map { (key, entries) ->
            DailyArtistRecord(key.first, key.second, entries.firstOrNull()?.art, entries.sumOf { it.duration })
        }
    }

    private fun buildAlbumJourneys(segmentsBySong: Map<String, List<PlaybackSegment>>, songMap: Map<String, Song>, events: List<PlaybackEvent>, zoneId: ZoneId): List<AlbumJourney> {
        val albums = segmentsBySong.keys.mapNotNull { id -> songMap[id]?.let { id to it } }.groupBy { (_, song) ->
            if (song.albumId > 0L) "id:${song.albumId}" else "name:${song.album.trim().lowercase(Locale.ROOT)}"
        }
        return albums.map { (key, entries) ->
            val ids = entries.map { it.first }.toSet()
            val song = entries.first().second
            val segments = entries.flatMap { segmentsBySong[it.first].orEmpty() }
            val albumEvents = events.filter { it.songId in ids }
            val activeDays = segments.flatMap { sliceSpanByDay(PlaybackSpan(it.startMillis, it.endMillis), zoneId) }.map { it.date }.distinct().size
            AlbumJourney(key, song.album, song.albumArtUriString, segments.sumOf { it.durationMs }, ids.size, activeDays, albumEvents.minOfOrNull { it.timestamp } ?: 0L, albumEvents.maxOfOrNull { it.timestamp } ?: 0L)
        }.sortedByDescending { it.totalDurationMs }.take(12)
    }

    private fun buildMusicConnections(segmentsBySong: Map<String, List<PlaybackSegment>>, songMap: Map<String, Song>, zoneId: ZoneId): List<MusicConnection> {
        val artists = mutableMapOf<LocalDate, MutableSet<String>>()
        val genres = mutableMapOf<LocalDate, MutableSet<String>>()
        segmentsBySong.forEach { (id, segments) ->
            val song = songMap[id] ?: return@forEach
            segments.forEach { segment ->
                sliceSpanByDay(PlaybackSpan(segment.startMillis, segment.endMillis), zoneId).forEach { slice ->
                    artists.getOrPut(slice.date) { linkedSetOf() }.addAll(statsArtistNames(song).filter { it != UNKNOWN_ARTIST })
                    genres.getOrPut(slice.date) { linkedSetOf() }.addAll(GenreParser.split(song.genre).filter { it != UNKNOWN_GENRE })
                }
            }
        }
        fun pairs(source: Map<LocalDate, Set<String>>, type: String): List<MusicConnection> = source.values.flatMap { values ->
            val sorted = values.sorted()
            sorted.flatMapIndexed { index, left -> sorted.drop(index + 1).map { left to it } }
        }.groupingBy { it }.eachCount().map { (pair, days) -> MusicConnection(pair.first, pair.second, type, days) }
        return (pairs(artists, "Artists") + pairs(genres, "Genres")).sortedByDescending { it.sharedDays }.take(12)
    }

    private fun buildMonthlyProfiles(segmentsBySong: Map<String, List<PlaybackSegment>>, songMap: Map<String, Song>, zoneId: ZoneId): List<MonthlyListeningProfile> {
        data class Part(val id: String, val song: Song, val duration: Long)
        val months = mutableMapOf<YearMonth, MutableList<Part>>()
        segmentsBySong.forEach { (id, segments) ->
            val song = songMap[id] ?: return@forEach
            segments.forEach { segment ->
                sliceSpanByDay(PlaybackSpan(segment.startMillis, segment.endMillis), zoneId).forEach { slice ->
                    months.getOrPut(YearMonth.from(slice.date)) { mutableListOf() }.add(Part(id, song, slice.durationMs))
                }
            }
        }
        return months.map { (month, parts) ->
            val topArtist = parts.groupBy { it.song.displayArtist }.maxByOrNull { it.value.sumOf(Part::duration) }?.key
            val topGenre = parts.flatMap { part -> GenreParser.split(part.song.genre).map { it to part.duration } }
                .groupBy { it.first }.maxByOrNull { it.value.sumOf { pair -> pair.second } }?.key
            MonthlyListeningProfile(month, topArtist, topGenre, parts.sumOf { it.duration }, parts.map { it.id }.distinct().size, parts.flatMap { GenreParser.split(it.song.genre) }.distinctBy { GenreParser.key(it) }.size)
        }.sortedBy { it.yearMonth }
    }

    private fun mergeSongEvents(events: List<PlaybackEvent>): List<PlaybackSegment> {
        if (events.isEmpty()) return emptyList()
        val sorted = events.sortedBy { it.startMillis() }
        val songId = sorted.first().songId
        val segments = mutableListOf<PlaybackSegment>()
        var currentStart = sorted.first().startMillis()
        var currentEnd = sorted.first().endMillis()
        for (index in 1 until sorted.size) {
            val event = sorted[index]
            val start = event.startMillis()
            val end = event.endMillis()
            if (start <= currentEnd + SEGMENT_JOIN_TOLERANCE_MS) {
                currentEnd = max(currentEnd, end)
            } else {
                segments += PlaybackSegment(songId, currentStart, currentEnd)
                currentStart = start
                currentEnd = end
            }
        }
        segments += PlaybackSegment(songId, currentStart, currentEnd)
        return segments
    }

    private fun mergeSpans(spans: List<PlaybackSpan>): List<PlaybackSpan> {
        if (spans.isEmpty()) return emptyList()
        val sorted = spans.sortedBy { it.startMillis }
        val merged = mutableListOf<PlaybackSpan>()
        var currentStart = sorted.first().startMillis
        var currentEnd = sorted.first().endMillis
        for (index in 1 until sorted.size) {
            val span = sorted[index]
            val start = span.startMillis
            val end = span.endMillis
            if (start <= currentEnd + SEGMENT_JOIN_TOLERANCE_MS) {
                currentEnd = max(currentEnd, end)
            } else {
                merged += PlaybackSpan(currentStart, currentEnd)
                currentStart = start
                currentEnd = end
            }
        }
        merged += PlaybackSpan(currentStart, currentEnd)
        return merged
    }

    private data class DaySlice(
        val date: LocalDate,
        val durationMs: Long
    )

    private data class ArtistSongPlayback(
        val artist: String,
        val songId: String,
        val segments: List<PlaybackSegment>
    )

    private fun statsArtistNames(song: Song?): List<String> {
        if (song == null) return listOf(UNKNOWN_ARTIST)

        val separatedArtists = song.artists
            .sortedByDescending { it.isPrimary }
            .map { it.name.trim() }
            .filter { it.isNotBlank() }
            .distinctBy { it.normalizedArtistKey() }
        if (separatedArtists.isNotEmpty()) {
            return separatedArtists
        }

        val fallbackArtist = song.displayArtist.trim()
        return listOf(fallbackArtist.ifBlank { UNKNOWN_ARTIST })
    }

    private fun String.normalizedArtistKey(): String = trim().lowercase(Locale.ROOT)

    private fun sliceSpanByDay(span: PlaybackSpan, zoneId: ZoneId): List<DaySlice> {
        if (span.durationMs <= 0L) return emptyList()
        val slices = mutableListOf<DaySlice>()
        var cursor = span.startMillis
        val end = span.endMillis
        while (cursor < end) {
            val zoned = Instant.ofEpochMilli(cursor).atZone(zoneId)
            val dayStart = zoned.toLocalDate().atStartOfDay(zoneId).toInstant().toEpochMilli()
            val nextDayStart = zoned.toLocalDate().plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
            val sliceEnd = min(end, nextDayStart)
            val sliceDuration = (sliceEnd - cursor).coerceAtLeast(0L)
            if (sliceDuration > 0L) {
                slices += DaySlice(zoned.toLocalDate(), sliceDuration)
            }
            cursor = sliceEnd
        }
        return slices
    }

    private fun computeDayListeningDistribution(
        spans: List<PlaybackSpan>,
        zoneId: ZoneId,
        range: StatsTimeRange,
        startBound: Long?,
        endBound: Long,
        bucketSizeMinutes: Int = 5
    ): DayListeningDistribution? {
        if (spans.isEmpty()) return null
        val bucketDurationMs = TimeUnit.MINUTES.toMillis(bucketSizeMinutes.toLong())
        val minutesPerDay = TimeUnit.DAYS.toMinutes(1)
        val bucketCount = (minutesPerDay / bucketSizeMinutes).toInt().coerceAtLeast(1)
        val totals = LongArray(bucketCount)
        val totalsByDay = mutableMapOf<LocalDate, LongArray>()
        spans.forEach { span ->
            var cursor = span.startMillis
            val end = span.endMillis
            while (cursor < end) {
                val zoned = Instant.ofEpochMilli(cursor).atZone(zoneId)
                val day = zoned.toLocalDate()
                val dayStart = day.atStartOfDay(zoneId).toInstant().toEpochMilli()
                var bucketIndex = ((cursor - dayStart) / bucketDurationMs).toInt()
                if (bucketIndex >= bucketCount) {
                    bucketIndex = bucketCount - 1
                } else if (bucketIndex < 0) {
                    bucketIndex = 0
                }
                val bucketStart = dayStart + bucketIndex * bucketDurationMs
                val bucketEnd = min(end, bucketStart + bucketDurationMs)
                val contribution = (bucketEnd - cursor).coerceAtLeast(0L)
                if (contribution > 0L) {
                    totals[bucketIndex] += contribution
                    val dayTotals = totalsByDay.getOrPut(day) { LongArray(bucketCount) }
                    dayTotals[bucketIndex] += contribution
                }
                cursor = if (bucketEnd > cursor) bucketEnd else end
            }
        }
        val buckets = buildList {
            for (index in 0 until bucketCount) {
                val durationMs = totals[index]
                if (durationMs > 0L) {
                    add(
                        DailyListeningBucket(
                            startMinute = index * bucketSizeMinutes,
                            endMinuteExclusive = (index + 1) * bucketSizeMinutes,
                            totalDurationMs = durationMs
                        )
                    )
                }
            }
        }
        if (buckets.isEmpty()) return null
        val maxBucketDuration = buckets.maxOf { it.totalDurationMs }.coerceAtLeast(0L)

        val daySequence: List<LocalDate> = when (range) {
            StatsTimeRange.DAY -> {
                val anchor = startBound?.let { Instant.ofEpochMilli(it) }
                    ?: spans.minOfOrNull { Instant.ofEpochMilli(it.startMillis) }
                    ?: Instant.ofEpochMilli(endBound)
                listOf(anchor.atZone(zoneId).toLocalDate())
            }
            StatsTimeRange.WEEK -> {
                val anchor = startBound?.let { Instant.ofEpochMilli(it) }
                    ?: spans.minOfOrNull { Instant.ofEpochMilli(it.startMillis) }
                    ?: Instant.ofEpochMilli(endBound)
                val startDate = anchor.atZone(zoneId).toLocalDate()
                val lastDate = Instant.ofEpochMilli((endBound - 1L).coerceAtLeast(0L)).atZone(zoneId).toLocalDate()
                val dayCount = (java.time.temporal.ChronoUnit.DAYS.between(startDate, lastDate) + 1L)
                    .coerceIn(1L, 7L).toInt()
                (0 until dayCount).map { offset -> startDate.plusDays(offset.toLong()) }
            }
            else -> totalsByDay.keys.sorted()
        }

        val days = daySequence.map { date ->
            val bucketTotals = totalsByDay[date]
            val dayBuckets = buildList {
                if (bucketTotals != null) {
                    for (index in 0 until bucketCount) {
                        val duration = bucketTotals[index]
                        if (duration > 0L) {
                            add(
                                DailyListeningBucket(
                                    startMinute = index * bucketSizeMinutes,
                                    endMinuteExclusive = (index + 1) * bucketSizeMinutes,
                                    totalDurationMs = duration
                                )
                            )
                        }
                    }
                }
            }
            val totalDuration = bucketTotals?.sumOf { it } ?: 0L
            DailyListeningDay(
                date = date,
                buckets = dayBuckets,
                totalDurationMs = totalDuration
            )
        }

        return DayListeningDistribution(
            bucketSizeMinutes = bucketSizeMinutes,
            buckets = buckets,
            maxBucketDurationMs = maxBucketDuration,
            days = days
        )
    }

    private data class ListeningSessionAggregate(
        var start: Long,
        var end: Long,
        var totalDuration: Long,
        var playCount: Int
    )

    private fun computeListeningSessions(spans: List<PlaybackSpan>): List<ListeningSessionAggregate> {
        if (spans.isEmpty()) return emptyList()
        val sorted = spans.sortedBy { it.startMillis }
        val sessions = mutableListOf<ListeningSessionAggregate>()

        var current = ListeningSessionAggregate(
            start = sorted.first().startMillis,
            end = sorted.first().endMillis,
            totalDuration = sorted.first().durationMs,
            playCount = 1
        )

        for (index in 1 until sorted.size) {
            val span = sorted[index]
            val spanStart = span.startMillis
            val spanEnd = span.endMillis
            val gap = spanStart - current.end
            if (gap <= sessionGapThresholdMs) {
                current.end = max(current.end, spanEnd)
                current.totalDuration += span.durationMs
                current.playCount += 1
            } else {
                sessions += current
                current = ListeningSessionAggregate(
                    start = spanStart,
                    end = spanEnd,
                    totalDuration = span.durationMs,
                    playCount = 1
                )
            }
        }

        sessions += current
        return sessions
    }

    private fun updateEventsAtomically(
        transform: (MutableList<PlaybackEvent>) -> MutableList<PlaybackEvent>
    ): Boolean {
        repeat(MAX_FILE_UPDATE_RETRIES) {
            val rawSnapshot = synchronized(fileLock) { readRawHistoryLocked() }
            val updatedEvents = transform(parseEvents(rawSnapshot))
            val payload = serializeEvents(updatedEvents)

            val writeSucceeded = synchronized(fileLock) {
                val latestRaw = readRawHistoryLocked()
                if (latestRaw != rawSnapshot) {
                    return@synchronized false
                }
                val result = writePayloadLocked(payload)
                if (result) cachedEvents = null
                result
            }
            if (writeSucceeded) {
                return true
            }
        }

        val fallbackRawSnapshot = synchronized(fileLock) { readRawHistoryLocked() }
        val payload = serializeEvents(transform(parseEvents(fallbackRawSnapshot)))
        return synchronized(fileLock) {
            val result = writePayloadLocked(payload)
            if (result) cachedEvents = null
            result
        }
    }

    private fun serializeEvents(events: List<PlaybackEvent>): ByteArray {
        val sanitized = events.map { sanitizeEvent(it) }
        return gson.toJson(sanitized).toByteArray(Charsets.UTF_8)
    }

    private fun writePayloadLocked(payload: ByteArray): Boolean {
        var outputStream: FileOutputStream? = null
        return runCatching {
            val parent = historyFile.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                Timber.w("Unable to ensure playback history directory: ${parent.absolutePath}")
            }
            outputStream = atomicHistoryFile.startWrite()
            outputStream?.write(payload)
            outputStream?.fd?.sync()
            outputStream?.let { atomicHistoryFile.finishWrite(it) }
            outputStream = null
            true
        }.onFailure { throwable ->
            outputStream?.let { stream -> atomicHistoryFile.failWrite(stream) }
            Timber.e(throwable, "Failed to persist playback history")
        }.getOrDefault(false)
    }

    private fun accumulateTimelineEntries(
        buckets: List<TimelineBucket>,
        spans: List<PlaybackSpan>
    ): List<TimelineEntry> {
        if (buckets.isEmpty()) return emptyList()
        val durationByBucket = LongArray(buckets.size)
        val playCountByBucket = DoubleArray(buckets.size)
        spans.forEach { span ->
            val spanStart = span.startMillis
            val spanEnd = span.endMillis
            val spanDuration = span.durationMs
            if (spanDuration <= 0L) return@forEach
            buckets.forEachIndexed { index, bucket ->
                val bucketEndExclusive = if (bucket.inclusiveEnd) bucket.endMillis + 1 else bucket.endMillis
                val overlapStart = max(spanStart, bucket.startMillis)
                val overlapEnd = min(spanEnd, bucketEndExclusive)
                val overlap = (overlapEnd - overlapStart).coerceAtLeast(0L)
                if (overlap > 0) {
                    durationByBucket[index] += overlap
                    playCountByBucket[index] += overlap.toDouble() / spanDuration.toDouble()
                }
            }
        }
        return buckets.mapIndexed { index, bucket ->
            TimelineEntry(
                label = bucket.label,
                totalDurationMs = durationByBucket[index],
                playCount = playCountByBucket[index].roundToInt()
            )
        }
    }

    private fun createTimelineBuckets(
        range: StatsTimeRange,
        zoneId: ZoneId,
        now: Instant,
        spans: List<PlaybackSpan>,
        fallbackStart: Long
    ): List<TimelineBucket> {
        return when (range) {
            StatsTimeRange.DAY -> createDayBuckets(zoneId, now)
            StatsTimeRange.WEEK -> createWeekBuckets(zoneId, now)
            StatsTimeRange.MONTH -> createMonthBuckets(zoneId, now)
            StatsTimeRange.YEAR -> createYearBuckets(zoneId, now)
            StatsTimeRange.ALL -> createAllTimeBuckets(zoneId, spans, fallbackStart, now)
        }
    }

    private fun createDayBuckets(zoneId: ZoneId, now: Instant): List<TimelineBucket> {
        val dayStart = now.atZone(zoneId).toLocalDate().atStartOfDay(zoneId).toInstant()
        // Kept as English "7am"-style labels on purpose: StatsScreen.convertHourLabel parses
        // them and re-formats the hour for the current locale and 12/24-hour setting.
        val formatter = DateTimeFormatter.ofPattern("ha", Locale.US)
        return (0 until 6).map { index ->
            val bucketStart = dayStart.plus(Duration.ofHours((index * 4).toLong()))
            val bucketEnd = bucketStart.plus(Duration.ofHours(4))
            val label = formatter.format(bucketStart.atZone(zoneId)).lowercase(Locale.US)
            TimelineBucket(
                label = label,
                startMillis = bucketStart.toEpochMilli(),
                endMillis = bucketEnd.toEpochMilli(),
                inclusiveEnd = false
            )
        }
    }

    private fun createWeekBuckets(zoneId: ZoneId, now: Instant): List<TimelineBucket> {
        val selectedDay = now.atZone(zoneId).toLocalDate()
        val startOfWeek = selectedDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        // Always expose the full Monday-to-Sunday week, including days after today.
        return (0 until 7).map { index ->
            val day = startOfWeek.plusDays(index.toLong())
            val start = day.atStartOfDay(zoneId).toInstant()
            val end = day.plusDays(1).atStartOfDay(zoneId).toInstant()
            TimelineBucket(
                // Standalone forms: these are chart axis labels, not words inside a date.
                label = day.dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, Locale.getDefault()),
                startMillis = start.toEpochMilli(),
                endMillis = end.toEpochMilli(),
                inclusiveEnd = false
            )
        }
    }

    private fun createMonthBuckets(zoneId: ZoneId, now: Instant): List<TimelineBucket> {
        val yearMonth = YearMonth.from(now.atZone(zoneId))
        val daysInMonth = yearMonth.lengthOfMonth()
        val bucketCount = 4
        return buildList {
            repeat(bucketCount) { index ->
                val startDay = index * 7 + 1
                if (startDay > daysInMonth) {
                    return@repeat
                }
                val endDay = if (index == bucketCount - 1) {
                    daysInMonth
                } else {
                    minOf(startDay + 6, daysInMonth)
                }
                val start = yearMonth.atDay(startDay).atStartOfDay(zoneId).toInstant()
                val end = yearMonth.atDay(endDay).plusDays(1).atStartOfDay(zoneId).toInstant()
                add(
                    TimelineBucket(
                        label = context.getString(R.string.presentation_batch_g_stats_week_label, index + 1),
                        startMillis = start.toEpochMilli(),
                        endMillis = end.toEpochMilli(),
                        inclusiveEnd = false
                    )
                )
            }
        }
    }

    private fun createYearBuckets(zoneId: ZoneId, now: Instant): List<TimelineBucket> {
        val year = Year.from(now.atZone(zoneId))
        return (1..12).map { monthIndex ->
            val start = year.atMonth(monthIndex).atDay(1).atStartOfDay(zoneId).toInstant()
            val end = year.atMonth(monthIndex).atEndOfMonth().plusDays(1).atStartOfDay(zoneId).toInstant()
            TimelineBucket(
                // Standalone, not the in-date form: Russian would otherwise show "мая" ("of May").
                label = year.atMonth(monthIndex).month.getDisplayName(TextStyle.SHORT_STANDALONE, Locale.getDefault()),
                startMillis = start.toEpochMilli(),
                endMillis = end.toEpochMilli(),
                inclusiveEnd = false
            )
        }
    }

    private fun createAllTimeBuckets(
        zoneId: ZoneId,
        spans: List<PlaybackSpan>,
        fallbackStart: Long,
        now: Instant
    ): List<TimelineBucket> {
        val allSpans = if (spans.isEmpty()) listOf(PlaybackSpan(fallbackStart, fallbackStart)) else spans
        val minTimestamp = allSpans.minOfOrNull { it.startMillis } ?: fallbackStart
        val maxTimestamp = allSpans.maxOfOrNull { it.endMillis } ?: now.toEpochMilli()
        val startYear = Instant.ofEpochMilli(minTimestamp).atZone(zoneId).year
        val endYear = Instant.ofEpochMilli(maxTimestamp).atZone(zoneId).year
        if (startYear > endYear) return emptyList()
        return (startYear..endYear).map { yearValue ->
            val year = Year.of(yearValue)
            val start = year.atDay(1).atStartOfDay(zoneId).toInstant()
            val end = year.plusYears(1).atDay(1).atStartOfDay(zoneId).toInstant()
            TimelineBucket(
                label = yearValue.toString(),
                startMillis = start.toEpochMilli(),
                endMillis = end.toEpochMilli(),
                inclusiveEnd = false
            )
        }
    }

    private fun StatsTimeRange.resolveBounds(
        events: List<PlaybackEvent>,
        nowMillis: Long,
        zoneId: ZoneId,
        anchorDate: LocalDate? = null
    ): Pair<Long?, Long> {
        if (anchorDate != null) {
            val today = Instant.ofEpochMilli(nowMillis).atZone(zoneId).toLocalDate()
            val selectedDate = minOf(anchorDate, today)
            val startDate = when (this) {
                StatsTimeRange.DAY -> selectedDate
                StatsTimeRange.WEEK -> selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                StatsTimeRange.MONTH -> selectedDate.withDayOfMonth(1)
                StatsTimeRange.YEAR -> selectedDate.withDayOfYear(1)
                StatsTimeRange.ALL -> null
            }
            val start = startDate?.atStartOfDay(zoneId)?.toInstant()?.toEpochMilli()
                ?: events.minOfOrNull { it.startMillis() }
            val end = selectedDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
                .coerceAtMost(nowMillis)
            return start to end
        }
        val nowInstant = Instant.ofEpochMilli(nowMillis)
        return when (this) {
            StatsTimeRange.DAY -> {
                val start = nowInstant.atZone(zoneId).toLocalDate().atStartOfDay(zoneId).toInstant().toEpochMilli()
                start to nowMillis
            }
            StatsTimeRange.WEEK -> {
                val start = nowInstant.atZone(zoneId)
                    .toLocalDate()
                    .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli()
                start to nowMillis
            }
            StatsTimeRange.MONTH -> {
                val start = YearMonth.from(nowInstant.atZone(zoneId))
                    .atDay(1)
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli()
                start to nowMillis
            }
            StatsTimeRange.YEAR -> {
                val start = nowInstant.atZone(zoneId)
                    .toLocalDate()
                    .withDayOfYear(1)
                    .atStartOfDay(zoneId)
                    .toInstant()
                    .toEpochMilli()
                start to nowMillis
            }
            StatsTimeRange.ALL -> {
                val start = events.minOfOrNull { it.startMillis() }
                start to nowMillis
            }
        }
    }

    private data class TimelineBucket(
        val label: String,
        val startMillis: Long,
        val endMillis: Long,
        val inclusiveEnd: Boolean
    )

    private fun PlaybackEvent.startMillis(): Long {
        val end = (endTimestamp ?: timestamp).coerceAtLeast(0L)
        val inferredStart = (startTimestamp ?: (end - durationMs)).coerceAtLeast(0L)
        return min(inferredStart, end)
    }

    private fun PlaybackEvent.endMillis(): Long {
        val end = (endTimestamp ?: timestamp).coerceAtLeast(0L)
        val start = startMillis()
        return max(end, start)
    }

    private fun notifyStatsChanged() {
        _refreshVersion.update { current ->
            if (current == Long.MAX_VALUE) {
                1L
            } else {
                current + 1L
            }
        }
    }

    companion object {
        private const val DEFAULT_PLAYBACK_HISTORY_LIMIT = 500
        private const val MAX_PLAYBACK_HISTORY_LIMIT = 5_000
        private const val MAX_FILE_UPDATE_RETRIES = 3

        /**
         * Buckets the summaries use for songs without an artist, album or genre, and for plays of
         * songs no longer in the library. They are grouping keys, not display text.
         */
        internal const val UNKNOWN_ARTIST = "Unknown Artist"
        internal const val UNKNOWN_ALBUM = "Unknown Album"
        internal const val UNKNOWN_GENRE = "Unknown Genre"

        /** Entries in each top list of a summary. */
        private const val TOP_RANKING_LIMIT = 10

        /** Entries in each top list shown on the stats screen. */
        private const val STATS_RANKING_LIMIT = 100

        /**
         * Entries in each top list of a recap: enough that its top ten stay full once the
         * entries it hides are left out. Genres hide the most: the unknown bucket and every
         * cloud source placeholder.
         */
        private val RECAP_RANKING_LIMIT = TOP_RANKING_LIMIT + 1 + GenreParser.SOURCE_PLACEHOLDERS.size

        private const val SEGMENT_JOIN_TOLERANCE_MS = 0L
        private const val MAX_SONG_STATS_COUNT = 100
        private const val FINGERPRINT_DURATION_TOLERANCE_MS = 15_000L
        private const val DISCOVERY_COVERAGE_THRESHOLD_MS = 90_000L
    }
}

enum class StatsTimeRange(val displayName: String) {
    DAY("Today"),
    WEEK("Week to Date"),
    MONTH("Month to Date"),
    YEAR("Year to Date"),
    ALL("All Time")
}
