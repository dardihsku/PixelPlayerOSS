package com.lostf1sh.pixelplayeross.data.stats

import android.system.Os
import android.system.OsConstants
import com.lalilu.fpcalc.Fpcalc
import com.lalilu.fpcalc.FpcalcParams
import java.io.File
import java.security.MessageDigest

/**
 * Creates a local Chromaprint fingerprint from decoded audio.
 *
 * Only the compact fingerprint ID is persisted; no audio is uploaded or copied.
 * A 120-second sample is used to keep matching bounded for long recordings.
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

        var descriptor = -1
        return try {
            descriptor = Os.open(file.absolutePath, OsConstants.O_RDONLY, 0)
            val result = Fpcalc.calc(
                FpcalcParams(
                    targetFd = descriptor,
                    gMaxDuration = MAX_FINGERPRINT_SECONDS,
                    gRaw = true,
                    gSigned = false,
                    gAlgorithm = 2
                )
            )
            val rawFingerprint = result.rawFingerprint
                ?.takeIf { it.isNotBlank() && result.errorMessage.isNullOrBlank() }
                ?: return null
            val words = rawFingerprint.split(',')
            if (words.size < MIN_FINGERPRINT_WORDS || words.any { it.toLongOrNull() == null }) {
                return null
            }
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(rawFingerprint.toByteArray(Charsets.UTF_8))
                .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
            Value(
                id = digest,
                durationMs = result.sourceDurationMs.takeIf { it > 0L } ?: fallbackDurationMs?.takeIf { it > 0L } ?: return null
            )
        } catch (_: Throwable) {
            null
        } finally {
            if (descriptor >= 0) runCatching { Os.close(descriptor) }
        }
    }

    private const val MAX_FINGERPRINT_SECONDS = 120
    private const val MIN_FINGERPRINT_WORDS = 8
}
