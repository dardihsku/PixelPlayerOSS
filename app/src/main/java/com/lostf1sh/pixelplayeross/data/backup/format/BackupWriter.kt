package com.lostf1sh.pixelplayeross.data.backup.format

import android.content.Context
import android.net.Uri
import com.google.gson.Gson
import com.lostf1sh.pixelplayeross.data.backup.model.BackupManifest
import com.lostf1sh.pixelplayeross.data.backup.model.BackupModuleInfo
import com.lostf1sh.pixelplayeross.di.BackupGson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FilterOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BackupWriter @Inject constructor(
    @ApplicationContext private val context: Context,
    @BackupGson private val gson: Gson
) {
    companion object {
        private const val MAX_BACKUP_SIZE_BYTES = 50L * 1024 * 1024
        private const val MAX_TOTAL_DECOMPRESSED_BYTES = 256L * 1024 * 1024
    }

    suspend fun write(
        uri: Uri,
        manifest: BackupManifest,
        modulePayloads: Map<String, String>,
        onProgress: (current: Int, total: Int) -> Unit = { _, _ -> },
        passphrase: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val totalSteps = modulePayloads.size + 1
            var currentStep = 0

            val modulesInfo = mutableMapOf<String, BackupModuleInfo>()
            val payloadBytes = mutableMapOf<String, ByteArray>()
            var totalUncompressedBytes = 0L

            modulePayloads.forEach { (key, jsonPayload) ->
                val bytes = jsonPayload.toByteArray(Charsets.UTF_8)
                val maxBytes = BackupReader.maxPayloadBytes(key)
                require(bytes.size <= maxBytes) {
                    "Backup module '$key' exceeds the ${maxBytes / (1024 * 1024)}MB safety limit."
                }
                totalUncompressedBytes += bytes.size
                require(totalUncompressedBytes <= MAX_TOTAL_DECOMPRESSED_BYTES) {
                    "Backup contents exceed the ${MAX_TOTAL_DECOMPRESSED_BYTES / (1024 * 1024)}MB safety limit."
                }
                payloadBytes[key] = bytes
                modulesInfo[key] = BackupModuleInfo(
                    checksum = "sha256:${sha256(bytes)}",
                    entryCount = countJsonArrayEntries(jsonPayload),
                    sizeBytes = bytes.size.toLong()
                )
            }

            val finalManifest = manifest.copy(modules = modulesInfo)
            val manifestBytes = gson.toJson(finalManifest).toByteArray(Charsets.UTF_8)
            require(manifestBytes.size <= BackupReader.MAX_MANIFEST_BYTES) {
                "Backup manifest exceeds the ${BackupReader.MAX_MANIFEST_BYTES / 1024}KB safety limit."
            }
            totalUncompressedBytes += manifestBytes.size
            require(totalUncompressedBytes <= MAX_TOTAL_DECOMPRESSED_BYTES) {
                "Backup contents exceed the ${MAX_TOTAL_DECOMPRESSED_BYTES / (1024 * 1024)}MB safety limit."
            }

            context.contentResolver.openOutputStream(uri)?.use { rawOutput ->
                val limitedOutput = SizeLimitedOutputStream(rawOutput, MAX_BACKUP_SIZE_BYTES)
                limitedOutput.write(BackupFormatDetector.PXPL_MAGIC)

                // With a passphrase, everything after the magic is the
                // encrypted container (header + AES-GCM ciphertext of the ZIP).
                val archiveOutput = if (passphrase != null) {
                    BackupCrypto.encryptingStream(limitedOutput, passphrase)
                } else {
                    limitedOutput
                }

                ZipOutputStream(archiveOutput).use { zip ->
                    zip.putNextEntry(ZipEntry(BackupManifest.MANIFEST_FILENAME))
                    zip.write(manifestBytes)
                    zip.closeEntry()
                    onProgress(++currentStep, totalSteps)

                    payloadBytes.forEach { (key, bytes) ->
                        zip.putNextEntry(ZipEntry("$key.json"))
                        zip.write(bytes)
                        zip.closeEntry()
                        onProgress(++currentStep, totalSteps)
                    }
                }
            } ?: throw IllegalStateException("Unable to open output stream for backup")
        }
    }

    private class SizeLimitedOutputStream(
        output: OutputStream,
        private val maxBytes: Long
    ) : FilterOutputStream(output) {
        private var bytesWritten = 0L

        override fun write(value: Int) {
            ensureCapacity(1)
            out.write(value)
            bytesWritten++
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            ensureCapacity(length)
            out.write(buffer, offset, length)
            bytesWritten += length
        }

        private fun ensureCapacity(additionalBytes: Int) {
            if (additionalBytes < 0 || bytesWritten + additionalBytes > maxBytes) {
                throw IOException("Backup file exceeds the ${maxBytes / (1024 * 1024)}MB size limit.")
            }
        }
    }

    private fun sha256(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(data).joinToString("") { "%02x".format(it) }
    }

    private fun countJsonArrayEntries(json: String): Int {
        return try {
            val trimmed = json.trim()
            if (trimmed.startsWith("[")) {
                gson.fromJson(trimmed, com.google.gson.JsonArray::class.java)?.size() ?: 0
            } else {
                1
            }
        } catch (_: Exception) {
            0
        }
    }
}
