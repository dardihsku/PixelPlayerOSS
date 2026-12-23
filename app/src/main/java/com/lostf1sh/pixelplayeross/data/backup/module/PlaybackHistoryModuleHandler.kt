package com.lostf1sh.pixelplayeross.data.backup.module

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.lostf1sh.pixelplayeross.data.backup.model.BackupSection
import com.lostf1sh.pixelplayeross.data.backup.model.PlaybackHistoryBackupEntry
import com.lostf1sh.pixelplayeross.data.stats.PlaybackStatsRepository
import com.lostf1sh.pixelplayeross.data.repository.MusicRepository
import kotlinx.coroutines.flow.first
import com.lostf1sh.pixelplayeross.di.BackupGson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlaybackHistoryModuleHandler @Inject constructor(
    private val playbackStatsRepository: PlaybackStatsRepository,
    private val musicRepository: MusicRepository,
    @BackupGson private val gson: Gson
) : BackupModuleHandler {

    override val section = BackupSection.PLAYBACK_HISTORY

    override suspend fun export(): String = withContext(Dispatchers.IO) {
        val songs = musicRepository.getAudioFiles().first()
        val entries = playbackStatsRepository.exportEventsForBackup(songs).map { event ->
            PlaybackHistoryBackupEntry(
                songId = event.songId,
                timestamp = event.timestamp,
                durationMs = event.durationMs,
                startTimestamp = event.startTimestamp,
                endTimestamp = event.endTimestamp,
                fileIdentity = event.fileIdentity,
                audioFingerprint = event.audioFingerprint,
                fingerprintDurationMs = event.fingerprintDurationMs
            )
        }
        gson.toJson(entries)
    }

    override suspend fun countEntries(): Int = withContext(Dispatchers.IO) {
        val songs = musicRepository.getAudioFiles().first()
        playbackStatsRepository.exportEventsForBackup(songs).size
    }

    override suspend fun snapshot(): String = export()

    override suspend fun restore(payload: String) = restorePayload(payload, clearExisting = false)

    override suspend fun rollback(snapshot: String) = restorePayload(snapshot, clearExisting = true)

    private suspend fun restorePayload(payload: String, clearExisting: Boolean) =
        withContext(Dispatchers.IO) {
            val type = TypeToken.getParameterized(List::class.java, PlaybackHistoryBackupEntry::class.java).type
            val entries: List<PlaybackHistoryBackupEntry> = gson.fromJson(payload, type)
            playbackStatsRepository.importEventsFromBackup(
                events = entries.map { entry ->
                    PlaybackStatsRepository.PlaybackEvent(
                        songId = entry.songId,
                        timestamp = entry.timestamp,
                        durationMs = entry.durationMs,
                        startTimestamp = entry.startTimestamp,
                        endTimestamp = entry.endTimestamp,
                        fileIdentity = entry.fileIdentity,
                        audioFingerprint = entry.audioFingerprint,
                        fingerprintDurationMs = entry.fingerprintDurationMs
                    )
                },
                clearExisting = clearExisting
            )
        }
}
