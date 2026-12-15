package com.notebringer.app.data.backup

import android.content.Context
import com.notebringer.app.BuildConfig
import com.notebringer.app.data.audio.AudioNoteRecorder
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.storage.VaultStorageManager
import com.notebringer.app.data.pdf.PdfBackgroundRenderer
import com.notebringer.app.data.security.NoteLockSessionStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.coroutineContext

data class VaultStorageBreakdown(
    val noteCount: Int = 0,
    val databaseBytes: Long = 0L,
    val strokesBytes: Long = 0L,
    val pdfsBytes: Long = 0L,
    val mediaAndOtherBytes: Long = 0L
) {
    val totalBytes: Long
        get() = databaseBytes + strokesBytes + pdfsBytes + mediaAndOtherBytes
}

data class VaultBackupProgress(
    val processedFiles: Int,
    val totalFiles: Int,
    val currentLabel: String
)

sealed interface VaultBackupResult {
    data class Success(val processedCount: Int, val requiresRestart: Boolean = false) : VaultBackupResult
    data object Cancelled : VaultBackupResult
    data class Error(val message: String) : VaultBackupResult
}

/**
 * Streams consistent full-vault ZIP backups (`8 KB` buffered IO, write-barrier coordination,
 * SQLite WAL checkpoint, v2 per-file SHA-256 manifest) and bounded staging-validated ZIP restores
 * (supporting v1 and v2 archives) with journaled atomic swap and startup rollback recovery.
 */
@Singleton
class VaultBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: NotebringerDatabase,
    private val vaultStorageManager: VaultStorageManager,
    private val pdfBackgroundRenderer: PdfBackgroundRenderer,
    private val noteLockSessionStore: NoteLockSessionStore,
    private val vaultMutationCoordinator: VaultMutationCoordinator,
    private val audioNoteRecorder: AudioNoteRecorder
) {

    suspend fun inspectVaultStorage(): VaultStorageBreakdown = withContext(Dispatchers.IO) {
        val dbFile = context.getDatabasePath(NotebringerDatabase.DATABASE_NAME)
        val walFile = File("${dbFile.path}-wal")
        val shmFile = File("${dbFile.path}-shm")
        val dbBytes = fileSizeOrZero(dbFile) + fileSizeOrZero(walFile) + fileSizeOrZero(shmFile)

        var strokesBytes = 0L
        var pdfsBytes = 0L
        var otherBytes = 0L

        vaultStorageManager.vaultRoot.walkTopDown().forEach { file ->
            if (!file.isFile) return@forEach
            val len = file.length()
            val name = file.name.lowercase()
            when {
                name.endsWith(".ink") -> strokesBytes += len
                name.endsWith(".pdf") -> pdfsBytes += len
                else -> otherBytes += len
            }
        }

        val activeNoteCount = runCatching {
            database.openHelper.readableDatabase
                .query("SELECT COUNT(*) FROM notes WHERE is_trashed = 0 AND is_folder = 0")
                .use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }.getOrDefault(0)

        VaultStorageBreakdown(
            noteCount = activeNoteCount,
            databaseBytes = dbBytes,
            strokesBytes = strokesBytes,
            pdfsBytes = pdfsBytes,
            mediaAndOtherBytes = otherBytes
        )
    }

    suspend fun exportVaultZip(
        outputStream: OutputStream,
        onProgress: (VaultBackupProgress) -> Unit = {}
    ): VaultBackupResult = withContext(Dispatchers.IO) {
        if (audioNoteRecorder.session.value != null) {
            return@withContext VaultBackupResult.Error(
                "Stop the active audio recording before creating a backup."
            )
        }
        vaultMutationCoordinator.withExclusiveBackupLock {
            try {
                checkpointDatabaseTruncate()
                val dbFile = context.getDatabasePath(NotebringerDatabase.DATABASE_NAME)
                if (!dbFile.isFile) {
                    return@withExclusiveBackupLock VaultBackupResult.Error("Database file not found.")
                }
                val dbSha256 = Sha256Helper.sha256Hex(dbFile)
                val totalNoteCount = runCatching {
                    database.openHelper.readableDatabase
                        .query("SELECT COUNT(*) FROM notes WHERE is_folder = 0")
                        .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                }.getOrDefault(0)

                val vaultRoot = vaultStorageManager.vaultRoot
                val rootPath = vaultRoot.canonicalFile.path
                val vaultFilesWithPaths = vaultRoot.walkTopDown()
                    .filter { it.isFile && !it.name.endsWith(".tmp") && !it.name.endsWith(".bak") }
                    .mapNotNull { file ->
                        val canonical = file.canonicalFile.path
                        if (!canonical.startsWith(rootPath + File.separator)) {
                            null
                        } else {
                            val rel = canonical.removePrefix(rootPath + File.separator)
                                .replace(File.separatorChar, '/')
                            "$VAULT_PREFIX$rel" to file
                        }
                    }
                    .sortedBy { it.first }
                    .toList()

                val totalEntries = vaultFilesWithPaths.size + 2
                val manifestEntries = ArrayList<VaultBackupFileEntry>(vaultFilesWithPaths.size)
                for ((idx, pair) in vaultFilesWithPaths.withIndex()) {
                    coroutineContext.ensureActive()
                    val (zipPath, file) = pair
                    if (idx % 16 == 0) {
                        onProgress(
                            VaultBackupProgress(
                                processedFiles = 0,
                                totalFiles = totalEntries,
                                currentLabel = "Hashing vault files (${idx + 1}/${vaultFilesWithPaths.size})..."
                            )
                        )
                    }
                    manifestEntries += VaultBackupFileEntry(
                        path = zipPath,
                        sizeBytes = file.length(),
                        sha256 = Sha256Helper.sha256Hex(file)
                    )
                }

                val manifest = VaultBackupManifest(
                    formatVersion = VaultBackupManifest.CURRENT_FORMAT_VERSION,
                    appVersionName = BuildConfig.VERSION_NAME,
                    appVersionCode = BuildConfig.VERSION_CODE,
                    schemaVersion = VaultBackupManifest.CURRENT_SCHEMA_VERSION,
                    exportedAtEpochMs = System.currentTimeMillis(),
                    noteCount = totalNoteCount,
                    databaseSha256 = dbSha256,
                    vaultFiles = manifestEntries
                )

                val buffer = ByteArray(STREAM_BUFFER_BYTES)
                var processed = 0

                ZipOutputStream(BufferedOutputStream(outputStream, STREAM_BUFFER_BYTES)).use { zipOut ->
                    coroutineContext.ensureActive()
                    onProgress(VaultBackupProgress(processed, totalEntries, "Writing manifest.json..."))
                    zipOut.putNextEntry(ZipEntry(MANIFEST_ENTRY))
                    zipOut.write(manifest.encodeJson().toByteArray(Charsets.UTF_8))
                    zipOut.closeEntry()
                    processed++

                    coroutineContext.ensureActive()
                    onProgress(VaultBackupProgress(processed, totalEntries, "Archiving database..."))
                    writeFileToZip(zipOut, dbFile, DB_ENTRY, buffer)
                    processed++

                    for (pair in vaultFilesWithPaths) {
                        coroutineContext.ensureActive()
                        val (zipPath, file) = pair
                        onProgress(VaultBackupProgress(processed, totalEntries, "Archiving $zipPath"))
                        writeFileToZip(zipOut, file, zipPath, buffer)
                        processed++
                    }
                }

                onProgress(VaultBackupProgress(totalEntries, totalEntries, "Backup complete"))
                VaultBackupResult.Success(processedCount = processed)
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                VaultBackupResult.Error(t.localizedMessage ?: "Failed to create backup archive.")
            }
        }
    }

    suspend fun restoreVaultZip(
        inputStream: InputStream,
        onProgress: (VaultBackupProgress) -> Unit = {}
    ): VaultBackupResult = withContext(Dispatchers.IO) {
        if (audioNoteRecorder.session.value != null) {
            return@withContext VaultBackupResult.Error(
                "Stop the active audio recording before restoring a backup."
            )
        }
        vaultMutationCoordinator.withExclusiveBackupLock {
            val stagingRoot = File(context.cacheDir, STAGING_DIR_NAME)
            try {
                if (stagingRoot.exists()) stagingRoot.deleteRecursively()
                stagingRoot.mkdirs()

                onProgress(VaultBackupProgress(0, 0, "Extracting and validating archive..."))
                val staged = VaultArchiveExtractor.extractAndVerify(
                    inputStream = inputStream,
                    stagingRoot = stagingRoot,
                    maxSupportedSchemaVersion = VaultBackupManifest.CURRENT_SCHEMA_VERSION,
                    checkCancelled = { coroutineContext.ensureActive() },
                    onEntryExtracted = { count, entryPath ->
                        onProgress(VaultBackupProgress(count, 0, "Verified $entryPath"))
                    }
                )

                onProgress(
                    VaultBackupProgress(
                        staged.extractedFileCount,
                        staged.extractedFileCount,
                        "Swapping vault files..."
                    )
                )
                performAtomicSwap(
                    stagedDbFile = staged.stagedDbFile,
                    stagedVaultDir = staged.stagedVaultDir
                )

                VaultBackupResult.Success(
                    processedCount = staged.extractedFileCount,
                    requiresRestart = true
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: SecurityException) {
                VaultBackupResult.Error(se.message ?: "Rejected unsafe path in ZIP archive.")
            } catch (t: Throwable) {
                VaultBackupResult.Error(
                    t.localizedMessage ?: "Restore failed cleanly with original data intact."
                )
            } finally {
                runCatching { stagingRoot.deleteRecursively() }
            }
        }
    }

    fun checkpointDatabaseTruncate() {
        runCatching {
            database.openHelper.writableDatabase
                .query("PRAGMA wal_checkpoint(TRUNCATE)")
                .use { cursor -> cursor.moveToFirst() }
        }
    }

    private suspend fun performAtomicSwap(stagedDbFile: File, stagedVaultDir: File) {
        pdfBackgroundRenderer.releaseAll()
        noteLockSessionStore.clearAll()
        runCatching { checkpointDatabaseTruncate() }
        runCatching { database.close() }

        val liveDbFile = context.getDatabasePath(NotebringerDatabase.DATABASE_NAME)
        val liveVaultDir = vaultStorageManager.vaultRoot

        VaultSwapRecovery.swapWithJournal(
            filesDir = context.filesDir,
            stagedDbFile = stagedDbFile,
            stagedVaultDir = stagedVaultDir,
            liveDbFile = liveDbFile,
            liveVaultDir = liveVaultDir
        )
    }

    private fun writeFileToZip(
        zipOut: ZipOutputStream,
        sourceFile: File,
        entryPath: String,
        buffer: ByteArray
    ) {
        zipOut.putNextEntry(ZipEntry(entryPath))
        FileInputStream(sourceFile).use { fis ->
            while (true) {
                val read = fis.read(buffer)
                if (read <= 0) break
                zipOut.write(buffer, 0, read)
            }
        }
        zipOut.closeEntry()
    }

    private fun fileSizeOrZero(f: File): Long = if (f.isFile) f.length() else 0L

    companion object {
        private const val STREAM_BUFFER_BYTES = 8 * 1024
        private const val MANIFEST_ENTRY = "manifest.json"
        private const val DB_ENTRY = "db/${NotebringerDatabase.DATABASE_NAME}"
        private const val VAULT_PREFIX = "vault/"
        private const val STAGING_DIR_NAME = "restore_staging"
    }
}
