package com.notebringer.app.data.backup

import android.content.Context
import com.notebringer.app.BuildConfig
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.storage.VaultStorageManager
import com.notebringer.app.data.pdf.PdfBackgroundRenderer
import com.notebringer.app.data.security.NoteLockSessionStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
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
 * Streams consistent full-vault ZIP backups (`8 KB` buffered IO, SQLite WAL checkpoint, SHA-256
 * verification) and atomic staging-validated ZIP restores with Zip-Slip protection and `.bak` rollback.
 */
@Singleton
class VaultBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: NotebringerDatabase,
    private val vaultStorageManager: VaultStorageManager,
    private val pdfBackgroundRenderer: PdfBackgroundRenderer,
    private val noteLockSessionStore: NoteLockSessionStore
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
                .query("SELECT COUNT(*) FROM notes WHERE is_trashed = 0")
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
        try {
            checkpointDatabaseTruncate()
            val dbFile = context.getDatabasePath(NotebringerDatabase.DATABASE_NAME)
            if (!dbFile.isFile) {
                return@withContext VaultBackupResult.Error("Database file not found.")
            }
            val dbSha256 = Sha256Helper.sha256Hex(dbFile)
            val totalNoteCount = runCatching {
                database.openHelper.readableDatabase
                    .query("SELECT COUNT(*) FROM notes")
                    .use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            }.getOrDefault(0)

            val vaultRoot = vaultStorageManager.vaultRoot
            val vaultFiles = vaultRoot.walkTopDown()
                .filter { it.isFile && !it.name.endsWith(".tmp") }
                .toList()
            val totalEntries = vaultFiles.size + 2 // + manifest.json + db/notebringer.db

            val manifest = VaultBackupManifest(
                formatVersion = VaultBackupManifest.CURRENT_FORMAT_VERSION,
                appVersionName = BuildConfig.VERSION_NAME,
                appVersionCode = BuildConfig.VERSION_CODE,
                schemaVersion = VaultBackupManifest.CURRENT_SCHEMA_VERSION,
                exportedAtEpochMs = System.currentTimeMillis(),
                noteCount = totalNoteCount,
                databaseSha256 = dbSha256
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

                val rootPath = vaultRoot.canonicalFile.path
                for (file in vaultFiles) {
                    coroutineContext.ensureActive()
                    val canonical = file.canonicalFile.path
                    if (!canonical.startsWith(rootPath + File.separator)) continue
                    val rel = canonical.removePrefix(rootPath + File.separator).replace(File.separatorChar, '/')
                    onProgress(VaultBackupProgress(processed, totalEntries, "Archiving $rel"))
                    writeFileToZip(zipOut, file, "$VAULT_PREFIX$rel", buffer)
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

    suspend fun restoreVaultZip(
        inputStream: InputStream,
        onProgress: (VaultBackupProgress) -> Unit = {}
    ): VaultBackupResult = withContext(Dispatchers.IO) {
        val stagingRoot = File(context.cacheDir, STAGING_DIR_NAME)
        val stagedDbDir = File(stagingRoot, "db")
        val stagedVaultDir = File(stagingRoot, "vault")

        try {
            if (stagingRoot.exists()) stagingRoot.deleteRecursively()
            stagingRoot.mkdirs()

            val buffer = ByteArray(STREAM_BUFFER_BYTES)
            var extractedCount = 0

            onProgress(VaultBackupProgress(0, 0, "Extracting and validating archive..."))
            ZipInputStream(BufferedInputStream(inputStream, STREAM_BUFFER_BYTES)).use { zipIn ->
                while (true) {
                    coroutineContext.ensureActive()
                    val entry = zipIn.nextEntry ?: break
                    val entryName = entry.name
                    val target = ZipPathSanitizer.resolveEntrySafely(stagingRoot, entryName)
                    if (entry.isDirectory) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        FileOutputStream(target).use { fos ->
                            while (true) {
                                val read = zipIn.read(buffer)
                                if (read <= 0) break
                                fos.write(buffer, 0, read)
                            }
                            fos.flush()
                        }
                        extractedCount++
                        onProgress(VaultBackupProgress(extractedCount, 0, "Extracted $entryName"))
                    }
                    zipIn.closeEntry()
                }
            }

            val manifestFile = File(stagingRoot, MANIFEST_ENTRY)
            if (!manifestFile.isFile) {
                return@withContext VaultBackupResult.Error("Backup archive is missing manifest.json.")
            }
            val manifest = VaultBackupManifest.decodeOrNull(manifestFile.readText(Charsets.UTF_8))
                ?: return@withContext VaultBackupResult.Error("Backup manifest.json is malformed.")
            if (manifest.schemaVersion > VaultBackupManifest.CURRENT_SCHEMA_VERSION) {
                return@withContext VaultBackupResult.Error(
                    "Backup schema v${manifest.schemaVersion} is newer than this app supports."
                )
            }

            val stagedDbFile = File(stagedDbDir, NotebringerDatabase.DATABASE_NAME)
            if (!stagedDbFile.isFile) {
                return@withContext VaultBackupResult.Error("Backup archive is missing db/notebringer.db.")
            }
            val actualSha = Sha256Helper.sha256Hex(stagedDbFile)
            if (!actualSha.equals(manifest.databaseSha256, ignoreCase = true)) {
                return@withContext VaultBackupResult.Error("Database SHA-256 verification failed.")
            }

            onProgress(VaultBackupProgress(extractedCount, extractedCount, "Swapping vault files..."))
            performAtomicSwap(stagedDbFile = stagedDbFile, stagedVaultDir = stagedVaultDir)

            VaultBackupResult.Success(processedCount = extractedCount, requiresRestart = true)
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SecurityException) {
            VaultBackupResult.Error(se.message ?: "Rejected unsafe path in ZIP archive.")
        } catch (t: Throwable) {
            VaultBackupResult.Error(t.localizedMessage ?: "Restore failed cleanly with original data intact.")
        } finally {
            runCatching { stagingRoot.deleteRecursively() }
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
        val liveDbWal = File("${liveDbFile.path}-wal")
        val liveDbShm = File("${liveDbFile.path}-shm")
        val backupDbFile = File("${liveDbFile.path}.bak")

        val liveVaultDir = vaultStorageManager.vaultRoot
        val backupVaultDir = File(context.filesDir, "${VaultStorageManager.VAULT_DIR_NAME}.bak")

        if (backupDbFile.exists()) backupDbFile.delete()
        if (backupVaultDir.exists()) backupVaultDir.deleteRecursively()

        var dbBackedUp = false
        var vaultBackedUp = false
        try {
            liveDbFile.parentFile?.mkdirs()
            if (liveDbFile.exists()) {
                copyFileBuffered(liveDbFile, backupDbFile)
                dbBackedUp = true
            }
            if (liveDbWal.exists()) liveDbWal.delete()
            if (liveDbShm.exists()) liveDbShm.delete()
            copyFileBuffered(stagedDbFile, liveDbFile)

            if (liveVaultDir.exists()) {
                if (!liveVaultDir.renameTo(backupVaultDir)) {
                    liveVaultDir.copyRecursively(backupVaultDir, overwrite = true)
                    liveVaultDir.deleteRecursively()
                }
                vaultBackedUp = true
            }
            if (stagedVaultDir.isDirectory) {
                if (!stagedVaultDir.renameTo(liveVaultDir)) {
                    stagedVaultDir.copyRecursively(liveVaultDir, overwrite = true)
                }
            } else {
                liveVaultDir.mkdirs()
            }

            if (dbBackedUp) backupDbFile.delete()
            if (vaultBackedUp) backupVaultDir.deleteRecursively()
        } catch (t: Throwable) {
            if (dbBackedUp && backupDbFile.exists()) {
                runCatching { copyFileBuffered(backupDbFile, liveDbFile) }
            }
            if (vaultBackedUp && backupVaultDir.exists()) {
                runCatching {
                    liveVaultDir.deleteRecursively()
                    backupVaultDir.renameTo(liveVaultDir)
                }
            }
            throw t
        }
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

    private fun copyFileBuffered(src: File, dst: File) {
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        FileInputStream(src).use { input ->
            FileOutputStream(dst).use { output ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    output.write(buffer, 0, read)
                }
                output.flush()
                output.fd.sync()
            }
        }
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
