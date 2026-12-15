package com.notebringer.app.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

@Serializable
data class VaultBackupFileEntry(
    val path: String,
    val sizeBytes: Long,
    val sha256: String
)

@Serializable
data class VaultBackupManifest(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val appVersionName: String,
    val appVersionCode: Int,
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val exportedAtEpochMs: Long,
    val noteCount: Int,
    val databaseSha256: String,
    val vaultFiles: List<VaultBackupFileEntry> = emptyList()
) {
    fun encodeJson(): String = json.encodeToString(this)

    companion object {
        const val CURRENT_FORMAT_VERSION = 2
        const val CURRENT_SCHEMA_VERSION = 3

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

    fun toHex(hash: ByteArray): String = buildString(hash.size * 2) {
        for (b in hash) {
            append(((b.toInt() ushr 4) and 0xF).toString(16))
            append((b.toInt() and 0xF).toString(16))
        }
    }
}

/**
 * Pure-Kotlin Zip-Slip path traversal & archive boundary validator rejecting `..` segments,
 * `.` segments, empty segments (`a//b`), absolute UNIX/Windows paths, drive letters (`C:`),
 * unexpected top-level archive roots, and non-SQLite database files.
 */
object ZipPathSanitizer {

    private val SQLITE_MAGIC_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    fun normalizeRelativeEntryPath(rawEntryName: String, isDirectory: Boolean = false): String? {
        if (rawEntryName.isBlank()) return null
        if (rawEntryName.contains('\u0000')) return null
        val slashNormalized = rawEntryName.replace('\\', '/')
        if (slashNormalized.startsWith("/")) return null
        if (slashNormalized.length >= 2 && slashNormalized[1] == ':') return null

        val trimmed = if (isDirectory) slashNormalized.trimEnd('/') else slashNormalized
        if (trimmed.isEmpty()) return null
        val segments = trimmed.split('/')
        if (segments.any { seg -> seg.isEmpty() || seg == "." || seg == ".." }) {
            return null
        }
        return trimmed
    }

    fun isSafeRelativeEntryName(rawEntryName: String): Boolean =
        normalizeRelativeEntryPath(rawEntryName, isDirectory = false) != null

    fun isPermittedRestorePath(normalizedPath: String, isDirectory: Boolean): Boolean {
        if (isDirectory) {
            return normalizedPath == "db" ||
                normalizedPath == "vault" ||
                normalizedPath.startsWith("vault/")
        }
        return normalizedPath == "manifest.json" ||
            normalizedPath == "db/notebringer.db" ||
            normalizedPath.startsWith("vault/")
    }

    fun resolveEntrySafely(stagingRoot: File, rawEntryName: String): File {
        val isDirectoryHint = rawEntryName.endsWith("/") || rawEntryName.endsWith("\\")
        val normalized = normalizeRelativeEntryPath(rawEntryName, isDirectory = isDirectoryHint)
            ?: throw SecurityException("Unsafe ZIP entry rejected: $rawEntryName")
        val rootCanonical = stagingRoot.canonicalFile
        val resolved = File(rootCanonical, normalized).canonicalFile
        if (!resolved.path.startsWith(rootCanonical.path + File.separator)) {
            throw SecurityException("Zip-Slip path traversal rejected: $rawEntryName")
        }
        return resolved
    }

    fun hasValidSqliteHeader(file: File): Boolean {
        if (!file.isFile || file.length() < SQLITE_MAGIC_HEADER.size) return false
        val header = ByteArray(SQLITE_MAGIC_HEADER.size)
        val readCount = runCatching {
            FileInputStream(file).use { fis -> fis.read(header) }
        }.getOrDefault(-1)
        return readCount == SQLITE_MAGIC_HEADER.size && header.contentEquals(SQLITE_MAGIC_HEADER)
    }
}
