package com.notebringer.app.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class SyncFileEntry(
    val relativePath: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long
)

@Serializable
data class SyncManifest(
    val updatedAtEpochMs: Long = 0L,
    val files: Map<String, SyncFileEntry> = emptyMap()
) {
    fun encodeJson(): String = json.encodeToString(this)

    companion object {
        private val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun decodeOrNull(raw: String?): SyncManifest? {
            if (raw.isNullOrBlank()) return null
            return runCatching { json.decodeFromString<SyncManifest>(raw) }.getOrNull()
        }
    }
}

data class SyncPlan(
    val toCopy: List<SyncFileEntry>,
    val unchangedCount: Int,
    val removedPaths: List<String>
)

/**
 * Pure-Kotlin diff planner comparing local vault + checkpointed DB metadata against the previous
 * SAF folder sync manifest so only new, modified, or deleted files are touched.
 */
object VaultFolderSyncPlanner {

    fun plan(
        localFiles: List<SyncFileEntry>,
        previousManifest: SyncManifest?
    ): SyncPlan {
        val prevMap = previousManifest?.files.orEmpty()
        val toCopy = mutableListOf<SyncFileEntry>()
        var unchanged = 0
        val currentPathSet = HashSet<String>(localFiles.size)

        for (entry in localFiles) {
            currentPathSet += entry.relativePath
            val prev = prevMap[entry.relativePath]
            if (prev != null &&
                prev.sizeBytes == entry.sizeBytes &&
                prev.lastModifiedMs == entry.lastModifiedMs
            ) {
                unchanged++
            } else {
                toCopy += entry
            }
        }

        val removed = prevMap.keys
            .filterNot { it in currentPathSet }
            .sorted()

        return SyncPlan(
            toCopy = toCopy.sortedBy { it.relativePath },
            unchangedCount = unchanged,
            removedPaths = removed
        )
    }
}
