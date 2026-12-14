package com.notebringer.app.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

@Serializable
data class VaultBackupManifest(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val appVersionName: String,
    val appVersionCode: Int,
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAtEpochMs: Long,
    val noteCount: Int,
    val databaseSha256: String
) {
    fun encodeJson(): String = json.encodeToString(this)

    companion object {
        const val CURRENT_FORMAT_VERSION = 1
        const val CURRENT_SCHEMA_VERSION = 2

        private val json = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun decodeOrNull(raw: String?): VaultBackupManifest? {
            if (raw.isNullOrBlank()) return null
            return runCatching { json.decodeFromString<VaultBackupManifest>(raw) }.getOrNull()
        }
    }
}

object Sha256Helper {
    private const val BUFFER_BYTES = 8 * 1024

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return toHex(digest.digest())
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return toHex(digest.digest(bytes))
    }

    private fun toHex(hash: ByteArray): String = buildString(hash.size * 2) {
        for (b in hash) {
            append(((b.toInt() ushr 4) and 0xF).toString(16))
            append((b.toInt() and 0xF).toString(16))
        }
    }
}

/**
 * Pure-Kotlin Zip-Slip path traversal validator rejecting any `..` segments, absolute UNIX or
 * Windows paths, drive letters (`C:`), or canonical paths escaping [stagingRoot].
 */
object ZipPathSanitizer {

    fun isSafeRelativeEntryName(rawEntryName: String): Boolean {
        if (rawEntryName.isBlank()) return false
        val normalized = rawEntryName.replace('\\', '/')
        if (normalized.startsWith("/")) return false
        if (normalized.length >= 2 && normalized[1] == ':') return false
        if (normalized.contains('\u0000')) return false

        val segments = normalized.split('/')
        return segments.none { seg -> seg == ".." || seg == "." }
    }

    fun resolveEntrySafely(stagingRoot: File, rawEntryName: String): File {
        if (!isSafeRelativeEntryName(rawEntryName)) {
            throw SecurityException("Unsafe ZIP entry rejected: $rawEntryName")
        }
        val normalized = rawEntryName.replace('\\', '/')
        val rootCanonical = stagingRoot.canonicalFile
        val resolved = File(rootCanonical, normalized).canonicalFile
        if (!resolved.path.startsWith(rootCanonical.path + File.separator)) {
            throw SecurityException("Zip-Slip path traversal rejected: $rawEntryName")
        }
        return resolved
    }
}
