package com.lostf1sh.pixelplayeross.data.stats

import android.system.Os
import java.io.File

/** Identifies a local audio file independently of its display name and embedded tags. */
internal object AudioFileIdentity {
    /** Device/inode remains stable when the file is renamed or its tags are edited in place. */
    fun fromPath(path: String?): String? {
        if (path.isNullOrBlank()) return null
        return runCatching {
            val file = File(path)
            if (!file.isFile) return null
            val stat = Os.stat(file.absolutePath)
            if (stat.st_ino == 0L) return null
            "local:" + stat.st_dev + ":" + stat.st_ino
        }.getOrNull()
    }
}
