package com.notebringer.app.data.backup

import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipInputStream

data class BackupArchiveLimits(
    val maxArchiveEntries: Int = DEFAULT_MAX_ARCHIVE_ENTRIES,
    val maxEntryUncompressedBytes: Long = DEFAULT_MAX_ENTRY_UNCOMPRESSED_BYTES,
    val maxTotalUncompressedBytes: Long = DEFAULT_MAX_TOTAL_UNCOMPRESSED_BYTES,
    val maxCompressionRatio: Double = DEFAULT_MAX_COMPRESSION_RATIO,
    val ratioCheckMinBytes: Long = DEFAULT_RATIO_CHECK_MIN_BYTES
) {
    companion object {
        const val DEFAULT_MAX_ARCHIVE_ENTRIES = 25_000
        const val DEFAULT_MAX_ENTRY_UNCOMPRESSED_BYTES = 256L * 1024L * 1024L
        const val DEFAULT_MAX_TOTAL_UNCOMPRESSED_BYTES = 1024L * 1024L * 1024L
        const val DEFAULT_MAX_COMPRESSION_RATIO = 100.0
        const val DEFAULT_RATIO_CHECK_MIN_BYTES = 1024L * 1024L
    }
}

data class StagedBackupResult(
    val manifest: VaultBackupManifest,
    val stagedDbFile: File,
    val stagedVaultDir: File,
    val extractedFileCount: Int
)

/**
 * Pure streaming ZIP extractor & verifier enforcing Zip-Slip protection, permitted root paths,
 * entry/byte/compression-ratio bounds, duplicate-entry rejection, SQLite magic header check,
 * database SHA-256 verification, and v2 per-file vault digest verification (with v1 compatibility).
 */
object VaultArchiveExtractor {

    private const val STREAM_BUFFER_BYTES = 8 * 1024
    private const val MANIFEST_ENTRY = "manifest.json"
    private const val DB_ENTRY = "db/notebringer.db"
    private const val VAULT_PREFIX = "vault/"

    private data class ExtractedFileStats(
        val sizeBytes: Long,
        val sha256: String
    )

    fun extractAndVerify(
        inputStream: InputStream,
        stagingRoot: File,
        maxSupportedSchemaVersion: Int,
        limits: BackupArchiveLimits = BackupArchiveLimits(),
        checkCancelled: () -> Unit = {},
        onEntryExtracted: (extractedCount: Int, entryPath: String) -> Unit = { _, _ -> }
    ): StagedBackupResult {
        val stagedDbDir = File(stagingRoot, "db")
        val stagedVaultDir = File(stagingRoot, "vault")
        val buffer = ByteArray(STREAM_BUFFER_BYTES)

        val seenEntries = HashSet<String>()
        val extractedStats = LinkedHashMap<String, ExtractedFileStats>()
        var totalEntriesSeen = 0
        var extractedFileCount = 0
        var totalBytesWritten = 0L

        ZipInputStream(BufferedInputStream(inputStream, STREAM_BUFFER_BYTES)).use { zipIn ->
            while (true) {
                checkCancelled()
                val entry = zipIn.nextEntry ?: break
                totalEntriesSeen++
                if (totalEntriesSeen > limits.maxArchiveEntries) {
                    throw IllegalStateException(
                        "Backup archive exceeds maximum entry limit (${limits.maxArchiveEntries})."
                    )
                }

                val rawName = entry.name
                val normalized = ZipPathSanitizer.normalizeRelativeEntryPath(
                    rawEntryName = rawName,
                    isDirectory = entry.isDirectory
                ) ?: throw SecurityException("Unsafe ZIP entry rejected: $rawName")

                if (!ZipPathSanitizer.isPermittedRestorePath(normalized, entry.isDirectory)) {
                    throw SecurityException("Unexpected entry outside backup roots rejected: $rawName")
                }

                val target = ZipPathSanitizer.resolveEntrySafely(stagingRoot, rawName)
                if (entry.isDirectory) {
                    target.mkdirs()
                    zipIn.closeEntry()
                } else {
                    if (!seenEntries.add(normalized)) {
                        throw IllegalStateException("Duplicate entry rejected in backup archive: $normalized")
                    }
                    if (entry.size > limits.maxEntryUncompressedBytes) {
                        throw IllegalStateException("Backup entry exceeds maximum allowed size: $normalized")
                    }

                    target.parentFile?.mkdirs()
                    val digest = MessageDigest.getInstance("SHA-256")
                    var entryBytes = 0L

                    FileOutputStream(target).use { fos ->
                        while (true) {
                            checkCancelled()
                            val read = zipIn.read(buffer)
                            if (read <= 0) break
                            entryBytes += read
                            totalBytesWritten += read

                            if (entryBytes > limits.maxEntryUncompressedBytes) {
                                throw IllegalStateException(
                                    "Backup entry exceeds maximum uncompressed size: $normalized"
                                )
                            }
                            if (totalBytesWritten > limits.maxTotalUncompressedBytes) {
                                throw IllegalStateException(
                                    "Backup archive exceeds maximum total extracted size."
                                )
                            }
                            val compressedSize = entry.compressedSize
                            if (compressedSize > 0L && entryBytes >= limits.ratioCheckMinBytes) {
                                val ratio = entryBytes.toDouble() / compressedSize.toDouble()
                                if (ratio > limits.maxCompressionRatio) {
                                    throw IllegalStateException(
                                        "Suspicious compression ratio detected in archive: $normalized"
                                    )
                                }
                            }

                            digest.update(buffer, 0, read)
                            fos.write(buffer, 0, read)
                        }
                        fos.flush()
                    }

                    extractedStats[normalized] = ExtractedFileStats(
                        sizeBytes = entryBytes,
                        sha256 = Sha256Helper.toHex(digest.digest())
                    )
                    zipIn.closeEntry()

                    // Re-check ratio after closeEntry() because streaming ZIP data descriptors populate compressedSize on close.
                    val postCompressedSize = entry.compressedSize
                    if (postCompressedSize > 0L && entryBytes >= limits.ratioCheckMinBytes) {
                        val ratio = entryBytes.toDouble() / postCompressedSize.toDouble()
                        if (ratio > limits.maxCompressionRatio) {
                            throw IllegalStateException(
                                "Suspicious compression ratio detected in archive: $normalized"
                            )
                        }
                    }
                    extractedFileCount++
                    onEntryExtracted(extractedFileCount, normalized)
                }
            }
        }

        if (extractedFileCount == 0) {
            throw IllegalStateException("Backup archive is empty or invalid.")
        }

        val manifestFile = File(stagingRoot, MANIFEST_ENTRY)
        if (!manifestFile.isFile || MANIFEST_ENTRY !in extractedStats) {
            throw IllegalStateException("Backup archive is missing manifest.json.")
        }
        val manifest = VaultBackupManifest.decodeOrNull(manifestFile.readText(Charsets.UTF_8))
            ?: throw IllegalStateException("Backup manifest.json is malformed.")

        if (manifest.formatVersion !in 1..VaultBackupManifest.CURRENT_FORMAT_VERSION) {
            throw IllegalStateException(
                "Unsupported backup format v${manifest.formatVersion}."
            )
        }
        if (manifest.schemaVersion !in 1..maxSupportedSchemaVersion) {
            throw IllegalStateException(
                "Backup schema v${manifest.schemaVersion} is newer than this app supports."
            )
        }

        val stagedDbFile = File(stagedDbDir, "notebringer.db")
        val dbStats = extractedStats[DB_ENTRY]
        if (!stagedDbFile.isFile || dbStats == null) {
            throw IllegalStateException("Backup archive is missing db/notebringer.db.")
        }
        if (!dbStats.sha256.equals(manifest.databaseSha256, ignoreCase = true)) {
            throw IllegalStateException("Database SHA-256 verification failed.")
        }
        if (!ZipPathSanitizer.hasValidSqliteHeader(stagedDbFile)) {
            throw IllegalStateException("Backup database file is corrupt or not a valid SQLite database.")
        }

        val actualVaultPaths = extractedStats.keys.filter { it.startsWith(VAULT_PREFIX) }.toSet()
        if (manifest.formatVersion >= 2) {
            val expectedEntries = LinkedHashMap<String, VaultBackupFileEntry>()
            for (item in manifest.vaultFiles) {
                val normalizedItemPath = ZipPathSanitizer.normalizeRelativeEntryPath(item.path)
                    ?: throw SecurityException("Unsafe path listed in manifest: ${item.path}")
                if (!normalizedItemPath.startsWith(VAULT_PREFIX)) {
                    throw SecurityException("Non-vault path listed in manifest: ${item.path}")
                }
                if (item.sizeBytes < 0L) {
                    throw IllegalStateException("Negative file size in manifest for $normalizedItemPath")
                }
                if (expectedEntries.put(normalizedItemPath, item) != null) {
                    throw IllegalStateException("Duplicate vault entry listed in manifest: $normalizedItemPath")
                }
            }

            if (actualVaultPaths != expectedEntries.keys) {
                val missing = expectedEntries.keys - actualVaultPaths
                val unexpected = actualVaultPaths - expectedEntries.keys
                val detail = when {
                    missing.isNotEmpty() -> "missing ${missing.first()}"
                    unexpected.isNotEmpty() -> "unexpected ${unexpected.first()}"
                    else -> "file mismatch"
                }
                throw IllegalStateException("Backup archive contents do not match manifest ($detail).")
            }

            for ((path, expected) in expectedEntries) {
                val actual = extractedStats[path]
                    ?: throw IllegalStateException("Missing extracted vault entry: $path")
                if (actual.sizeBytes != expected.sizeBytes ||
                    !actual.sha256.equals(expected.sha256, ignoreCase = true)
                ) {
                    throw IllegalStateException("Vault file checksum verification failed for $path.")
                }
            }
        }

        return StagedBackupResult(
            manifest = manifest,
            stagedDbFile = stagedDbFile,
            stagedVaultDir = stagedVaultDir,
            extractedFileCount = extractedFileCount
        )
    }
}
