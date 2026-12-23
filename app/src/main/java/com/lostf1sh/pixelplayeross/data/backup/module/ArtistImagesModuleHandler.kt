package com.lostf1sh.pixelplayeross.data.backup.module

import android.content.Context
import android.graphics.BitmapFactory
import android.util.Base64
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.lostf1sh.pixelplayeross.data.backup.model.ArtistImageBackupEntry
import com.lostf1sh.pixelplayeross.data.backup.model.BackupSection
import com.lostf1sh.pixelplayeross.data.database.MusicDao
import com.lostf1sh.pixelplayeross.di.BackupGson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ArtistImagesModuleHandler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val musicDao: MusicDao,
    @BackupGson private val gson: Gson
) : BackupModuleHandler {

    override val section = BackupSection.ARTIST_IMAGES

    private val pendingRestoreFile: File
        get() = File(context.filesDir, PENDING_RESTORE_FILE)

    override suspend fun export(): String = withContext(Dispatchers.IO) {
        val entriesByArtist = linkedMapOf<String, ArtistImageBackupEntry>()
        val allArtists = musicDao.getAllArtistsListRaw()
        val artistNameCounts = allArtists.groupingBy { normalizeArtistName(it.name) }.eachCount()
        allArtists.forEach { artist ->
            val imageUrl = artist.imageUrl?.takeIf { it.isNotBlank() }
            val customImagePath = artist.customImageUri?.takeIf { it.isNotBlank() }
            val customImageBase64 = customImagePath?.let { path ->
                readFileAsBase64(path)
                    ?: throw IllegalStateException(
                        "Cannot back up the custom artist image for '${artist.name}': " +
                            "the saved image file is missing, unreadable, or exceeds the 12MB limit."
                    )
            }
            if (imageUrl != null || customImageBase64 != null) {
                val key = normalizeArtistName(artist.name)
                if (artistNameCounts[key] != 1 || entriesByArtist.containsKey(key)) {
                    throw IllegalStateException(
                        "Cannot back up artist images because more than one library artist is named '${artist.name}'. " +
                            "Rename or resolve the duplicate artist entries first."
                    )
                }
                entriesByArtist[key] = ArtistImageBackupEntry(
                    artistName = artist.name,
                    imageUrl = imageUrl ?: "",
                    customImageBase64 = customImageBase64
                )
            }
        }
        // Include images waiting for the first library scan after a fresh install.
        readPendingEntries().forEach { pending ->
            entriesByArtist.putIfAbsent(normalizeArtistName(pending.artistName), pending)
        }
        gson.toJson(entriesByArtist.values.toList())
    }

    override suspend fun countEntries(): Int = withContext(Dispatchers.IO) {
        val artists = musicDao.getAllArtistsListRaw()
        val nameCounts = artists.groupingBy { normalizeArtistName(it.name) }.eachCount()
        val names = artists
            .filter { artist ->
                nameCounts[normalizeArtistName(artist.name)] == 1 &&
                    (
                        !artist.imageUrl.isNullOrBlank() ||
                            artist.customImageUri
                                ?.takeIf { it.isNotBlank() }
                                ?.let { path ->
                                    File(path).let {
                                        it.isFile && it.canRead() &&
                                            it.length() in 1..MAX_CUSTOM_IMAGE_BYTES.toLong()
                                    }
                                } == true
                        )
            }
            .map { normalizeArtistName(it.name) }
            .toMutableSet()
        readPendingEntries().forEach { pending ->
            val key = normalizeArtistName(pending.artistName)
            if (nameCounts[key] == null) names.add(key)
        }
        names.size
    }

    override suspend fun snapshot(): String = export()

    override suspend fun restore(payload: String) = withContext(Dispatchers.IO) {
        val incoming = parseEntries(payload)
        // Preserve previously deferred entries because restore is additive.
        val combined = (readPendingEntries() + incoming)
            .associateBy { normalizeArtistName(it.artistName) }
            .values
        writePendingEntries(applyEntries(combined.toList()))
    }

    /** Retry unmatched artwork after a library scan has inserted its artist rows. */
    suspend fun applyPendingRestores() = withContext(Dispatchers.IO) {
        val pending = readPendingEntries()
        if (pending.isEmpty()) return@withContext
        writePendingEntries(applyEntries(pending))
    }

    override suspend fun rollback(snapshot: String): Unit = withContext(Dispatchers.IO) {
        val entries = parseEntries(snapshot)
        val snapshotByName = entries.groupBy { normalizeArtistName(it.artistName) }
        val artistsByName = musicDao.getAllArtistsListRaw()
            .groupBy { normalizeArtistName(it.name) }
        val matchedNames = mutableSetOf<String>()
        val failedEntries = mutableListOf<ArtistImageBackupEntry>()

        entries.forEach { entry ->
            val key = normalizeArtistName(entry.artistName)
            val snapshotMatches = snapshotByName[key].orEmpty()
            val artistMatches = artistsByName[key].orEmpty()
            // A name-only snapshot cannot distinguish duplicate rows on either side.
            if (snapshotMatches.size != 1 || artistMatches.size != 1) {
                return@forEach
            }

            val artist = artistMatches.single()
            matchedNames.add(key)
            musicDao.updateArtistImageUrl(artist.id, entry.imageUrl.takeIf { it.isNotBlank() })

            if (entry.customImageBase64 != null) {
                if (!writeCustomImage(artist.id, entry)) failedEntries.add(entry)
            } else {
                val existingPath = musicDao.getArtistCustomImage(artist.id)
                if (!existingPath.isNullOrBlank()) {
                    File(existingPath).delete()
                }
                File(context.filesDir, "artist_art_${artist.id}.jpg").delete()
                musicDao.updateArtistCustomImage(artist.id, null)
            }
        }

        val unmatched = entries.filter { normalizeArtistName(it.artistName) !in matchedNames }
        writePendingEntries((unmatched + failedEntries).distinct())
    }

    private suspend fun applyEntries(
        entries: List<ArtistImageBackupEntry>
    ): List<ArtistImageBackupEntry> {
        val pending = mutableListOf<ArtistImageBackupEntry>()
        entries.forEach { entry ->
            val matchingArtistIds = musicDao.getArtistIdsByNormalizedName(entry.artistName)
            // Names are not unique in a music library. Never assign artwork arbitrarily.
            if (matchingArtistIds.size != 1) {
                pending.add(entry)
                return@forEach
            }
            val artistId = matchingArtistIds.single()
            // Restoring this module replaces the artist's saved image choices.
            // An empty URL or absent custom image means that source was not present
            // in the backup, so clear stale data left by the current installation.
            musicDao.updateArtistImageUrl(artistId, entry.imageUrl.takeIf { it.isNotBlank() })

            if (entry.customImageBase64 != null) {
                if (!writeCustomImage(artistId, entry)) {
                    pending.add(entry)
                }
            } else {
                val existingPath = musicDao.getArtistCustomImage(artistId)
                if (!existingPath.isNullOrBlank()) {
                    File(existingPath).delete()
                }
                File(context.filesDir, "artist_art_${artistId}.jpg").delete()
                musicDao.updateArtistCustomImage(artistId, null)
            }
        }
        return pending
    }

    private suspend fun writeCustomImage(
        artistId: Long,
        entry: ArtistImageBackupEntry
    ): Boolean = try {
        val base64 = entry.customImageBase64 ?: return false
        // Reject oversized or non-image payloads before writing anything to the live image path.
        if (base64.length > MAX_CUSTOM_IMAGE_BASE64_LENGTH) {
            throw IllegalArgumentException("Custom artist image backup is too large")
        }
        val bytes = Base64.decode(base64, Base64.NO_WRAP)
        if (bytes.isEmpty() || bytes.size > MAX_CUSTOM_IMAGE_BYTES) {
            throw IllegalArgumentException("Custom artist image backup has an invalid size")
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0 ||
            bounds.outWidth > MAX_CUSTOM_IMAGE_DIMENSION_PX ||
            bounds.outHeight > MAX_CUSTOM_IMAGE_DIMENSION_PX ||
            bounds.outWidth.toLong() * bounds.outHeight.toLong() > MAX_CUSTOM_IMAGE_TOTAL_PIXELS
        ) {
            throw IllegalArgumentException("Custom artist image backup has invalid or oversized dimensions")
        }

        val file = File(context.filesDir, "artist_art_${artistId}.jpg")
        val temp = File(context.filesDir, "artist_art_${artistId}.jpg.tmp")
        temp.writeBytes(bytes)
        if (!temp.renameTo(file)) {
            temp.delete()
            throw IllegalStateException("Unable to finalize restored artist image")
        }
        musicDao.updateArtistCustomImage(artistId, file.absolutePath)
        true
    } catch (e: Exception) {
        Timber.tag(TAG).w(e, "Failed to restore custom image for artist: ${entry.artistName}")
        false
    }

    private fun parseEntries(payload: String): List<ArtistImageBackupEntry> {
        val type = TypeToken.getParameterized(
            List::class.java,
            ArtistImageBackupEntry::class.java
        ).type
        return gson.fromJson<List<ArtistImageBackupEntry>>(payload, type) ?: emptyList()
    }

    private fun readPendingEntries(): List<ArtistImageBackupEntry> {
        if (!pendingRestoreFile.exists()) return emptyList()
        return try {
            parseEntries(pendingRestoreFile.readText())
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Failed to read pending artist image restores")
            throw IllegalStateException("Pending artist image restore data is unreadable", e)
        }
    }

    private fun writePendingEntries(entries: List<ArtistImageBackupEntry>) {
        if (entries.isEmpty()) {
            if (pendingRestoreFile.exists() && !pendingRestoreFile.delete()) {
                throw IllegalStateException("Unable to clear pending artist image restores")
            }
            return
        }

        val temp = File(context.filesDir, "$PENDING_RESTORE_FILE.tmp")
        try {
            temp.writeText(gson.toJson(entries))
            if (!temp.renameTo(pendingRestoreFile)) {
                throw IllegalStateException("Unable to finalize pending artist image restores")
            }
        } catch (e: Exception) {
            temp.delete()
            Timber.tag(TAG).w(e, "Failed to save pending artist image restores")
            throw e
        }
    }

    private fun normalizeArtistName(name: String): String = name.trim().lowercase(Locale.ROOT)

    private fun readFileAsBase64(path: String): String? {
        return try {
            val file = File(path)
            if (!file.isFile || !file.canRead() || file.length() !in 1..MAX_CUSTOM_IMAGE_BYTES.toLong()) {
                return null
            }
            val bytes = file.readBytes()
            if (bytes.isEmpty() || bytes.size > MAX_CUSTOM_IMAGE_BYTES) return null
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        } catch (e: Exception) {
            Timber.tag(TAG).w(e, "Failed to read artist image: $path")
            null
        }
    }

    companion object {
        private const val TAG = "ArtistImagesHandler"
        private const val PENDING_RESTORE_FILE = "pending_artist_image_restores.json"
        private const val MAX_CUSTOM_IMAGE_BYTES = 12 * 1024 * 1024
        private const val MAX_CUSTOM_IMAGE_BASE64_LENGTH = MAX_CUSTOM_IMAGE_BYTES * 4 / 3 + 8
        private const val MAX_CUSTOM_IMAGE_DIMENSION_PX = 16_384
        private const val MAX_CUSTOM_IMAGE_TOTAL_PIXELS = 80_000_000L
    }
}
