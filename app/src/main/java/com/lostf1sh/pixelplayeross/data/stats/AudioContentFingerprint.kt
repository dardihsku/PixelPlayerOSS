package com.lostf1sh.pixelplayeross.data.stats

import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Creates a portable identity from the encoded audio stream, not the surrounding file.
 *
 * MediaExtractor exposes audio samples without filename or embedded tag data. Hashing the
 * concatenated encoded samples therefore survives renames, tag edits, and copies to another
 * filesystem/device, as long as the encoded audio stream itself is unchanged.
 */
internal object AudioContentFingerprint {
    data class Value(
        val id: String,
        val durationMs: Long
    )

    fun fromPath(path: String?, fallbackDurationMs: Long? = null): Value? {
        if (path.isNullOrBlank()) return null
        val file = File(path)
        if (!file.isFile || !file.canRead()) return null

        val extractor = MediaExtractor()
        return try {
            extractor.setDataSource(file.absolutePath)
            val audioTrackIndex = (0 until extractor.trackCount).firstOrNull { index ->
                extractor.getTrackFormat(index)
                    .getString(MediaFormat.KEY_MIME)
                    ?.startsWith("audio/") == true
            } ?: return null

            val format = extractor.getTrackFormat(audioTrackIndex)
            val mimeType = format.getString(MediaFormat.KEY_MIME) ?: return null
            val sampleRate = format.intOrZero(MediaFormat.KEY_SAMPLE_RATE)
            val channelCount = format.intOrZero(MediaFormat.KEY_CHANNEL_COUNT)
            val extractedDurationMs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(0L) / 1_000L
            } else {
                0L
            }
            val durationMs = extractedDurationMs.takeIf { it > 0L }
                ?: fallbackDurationMs?.takeIf { it > 0L }
                ?: return null

            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(mimeType.toByteArray(Charsets.UTF_8))
            val formatBytes = ByteBuffer.allocate(8)
                .putInt(sampleRate)
                .putInt(channelCount)
                .array()
            digest.update(formatBytes)

            extractor.selectTrack(audioTrackIndex)
            val sampleBuffer = ByteBuffer.allocate(SAMPLE_BUFFER_BYTES)
            var sampleCount = 0

            while (true) {
                sampleBuffer.clear()
                val sampleSize = extractor.readSampleData(sampleBuffer, 0)
                if (sampleSize < 0) break
                if (sampleSize > 0) {
                    digest.update(sampleBuffer.array(), 0, sampleSize)
                    sampleCount++
                }
                if (!extractor.advance()) break
            }

            if (sampleCount < MIN_AUDIO_SAMPLES) return null
            val fingerprint = digest.digest().joinToString("") { byte ->
                "%02x".format(byte.toInt() and 0xff)
            }
            Value(id = fingerprint, durationMs = durationMs)
        } catch (_: Exception) {
            null
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun MediaFormat.intOrZero(key: String): Int =
        if (containsKey(key)) getInteger(key) else 0

    private const val SAMPLE_BUFFER_BYTES = 1 shl 20
    private const val MIN_AUDIO_SAMPLES = 1
}
