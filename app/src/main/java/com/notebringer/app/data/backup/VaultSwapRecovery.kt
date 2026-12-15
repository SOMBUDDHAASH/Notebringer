package com.notebringer.app.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@Serializable
enum class RestoreSwapPhase {
    PREPARING,
    SWAPPING,
    COMMITTED
}

@Serializable
data class VaultRestoreJournal(
    val phase: RestoreSwapPhase,
    val dbPath: String,
    val backupDbPath: String,
    val vaultPath: String,
    val backupVaultPath: String,
    val hadLiveDb: Boolean,
    val hadLiveVault: Boolean,
    val createdAtEpochMs: Long = System.currentTimeMillis()
)

/**
 * Durable crash-recovery journal & swap engine for backup restore.
 *
 * Writes `filesDir/vault_restore_journal.json` atomically through key swap transitions so if the
 * Android process is killed mid-swap:
 * - [RestoreSwapPhase.PREPARING] / [RestoreSwapPhase.SWAPPING] rolls back `.bak` copies over
 *   any partial live state on next app launch (before Room opens `notebringer.db`).
 * - [RestoreSwapPhase.COMMITTED] keeps the newly swapped DB & vault and cleans leftover `.bak` files.
 */
object VaultSwapRecovery {

    private const val JOURNAL_FILE_NAME = "vault_restore_journal.json"
    private const val STREAM_BUFFER_BYTES = 8 * 1024

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun journalFile(filesDir: File): File = File(filesDir, JOURNAL_FILE_NAME)

    fun recoverIfNeeded(
        filesDir: File,
        liveDbFile: File,
        liveVaultDir: File = File(filesDir, "vault")
    ) {
        val jFile = journalFile(filesDir)
        val journal = if (jFile.isFile) {
            runCatching { json.decodeFromString<VaultRestoreJournal>(jFile.readText(Charsets.UTF_8)) }
                .getOrNull()
        } else {
            null
        }

        if (journal == null) {
            // Heuristic fallback when no valid journal survived: never overwrite an intact live vault,
            // only rescue an orphaned `vault.bak` when live `vault` went missing mid-rename.
            val orphanVaultBak = File(filesDir, "${liveVaultDir.name}.bak")
            if (!liveVaultDir.exists() && orphanVaultBak.exists()) {
                moveOrCopyDirectory(orphanVaultBak, liveVaultDir)
            }
            if (jFile.exists()) {
                runCatching { jFile.delete() }
            }
            return
        }

        val jDb = File(journal.dbPath)
        val jBakDb = File(journal.backupDbPath)
        val jVault = File(journal.vaultPath)
        val jBakVault = File(journal.backupVaultPath)

        when (journal.phase) {
            RestoreSwapPhase.PREPARING,
            RestoreSwapPhase.SWAPPING -> {
                rollbackInternal(
                    liveDbFile = jDb,
                    backupDbFile = jBakDb,
                    hadLiveDb = journal.hadLiveDb,
                    liveVaultDir = jVault,
                    backupVaultDir = jBakVault,
                    hadLiveVault = journal.hadLiveVault
                )
            }
            RestoreSwapPhase.COMMITTED -> {
                if (jBakDb.exists()) runCatching { jBakDb.delete() }
                if (jBakVault.exists()) runCatching { jBakVault.deleteRecursively() }
            }
        }
        runCatching { jFile.delete() }
    }

    fun swapWithJournal(
        filesDir: File,
        stagedDbFile: File,
        stagedVaultDir: File,
        liveDbFile: File,
        liveVaultDir: File,
        injectFailureAfterPhase: RestoreSwapPhase? = null
    ) {
        val liveDbWal = File("${liveDbFile.path}-wal")
        val liveDbShm = File("${liveDbFile.path}-shm")
        val backupDbFile = File("${liveDbFile.path}.bak")
        val backupVaultDir = File(filesDir, "${liveVaultDir.name}.bak")
        val jFile = journalFile(filesDir)

        if (backupDbFile.exists()) backupDbFile.delete()
        if (backupVaultDir.exists()) backupVaultDir.deleteRecursively()

        val hadLiveDb = liveDbFile.exists()
        val hadLiveVault = liveVaultDir.exists()
        var journal = VaultRestoreJournal(
            phase = RestoreSwapPhase.PREPARING,
            dbPath = liveDbFile.absolutePath,
            backupDbPath = backupDbFile.absolutePath,
            vaultPath = liveVaultDir.absolutePath,
            backupVaultPath = backupVaultDir.absolutePath,
            hadLiveDb = hadLiveDb,
            hadLiveVault = hadLiveVault
        )
        writeJournalAtomically(jFile, journal)

        try {
            liveDbFile.parentFile?.mkdirs()
            if (hadLiveDb) {
                copyFileBufferedSynced(liveDbFile, backupDbFile)
            }
            if (hadLiveVault) {
                moveOrCopyDirectory(liveVaultDir, backupVaultDir)
            }
            if (injectFailureAfterPhase == RestoreSwapPhase.PREPARING) {
                throw IllegalStateException("Injected restore swap failure after PREPARING phase")
            }

            journal = journal.copy(phase = RestoreSwapPhase.SWAPPING)
            writeJournalAtomically(jFile, journal)

            if (liveDbWal.exists()) liveDbWal.delete()
            if (liveDbShm.exists()) liveDbShm.delete()
            copyFileBufferedSynced(stagedDbFile, liveDbFile)

            if (injectFailureAfterPhase == RestoreSwapPhase.SWAPPING) {
                throw IllegalStateException("Injected restore swap failure during SWAPPING phase")
            }

            if (liveVaultDir.exists()) {
                liveVaultDir.deleteRecursively()
            }
            if (stagedVaultDir.isDirectory) {
                moveOrCopyDirectory(stagedVaultDir, liveVaultDir)
            } else {
                liveVaultDir.mkdirs()
            }

            journal = journal.copy(phase = RestoreSwapPhase.COMMITTED)
            writeJournalAtomically(jFile, journal)

            if (backupDbFile.exists()) backupDbFile.delete()
            if (backupVaultDir.exists()) backupVaultDir.deleteRecursively()
            runCatching { jFile.delete() }
        } catch (t: Throwable) {
            rollbackInternal(
                liveDbFile = liveDbFile,
                backupDbFile = backupDbFile,
                hadLiveDb = hadLiveDb,
                liveVaultDir = liveVaultDir,
                backupVaultDir = backupVaultDir,
                hadLiveVault = hadLiveVault
            )
            runCatching { jFile.delete() }
            throw t
        }
    }

    private fun rollbackInternal(
        liveDbFile: File,
        backupDbFile: File,
        hadLiveDb: Boolean,
        liveVaultDir: File,
        backupVaultDir: File,
        hadLiveVault: Boolean
    ) {
        val liveDbWal = File("${liveDbFile.path}-wal")
        val liveDbShm = File("${liveDbFile.path}-shm")
        runCatching { if (liveDbWal.exists()) liveDbWal.delete() }
        runCatching { if (liveDbShm.exists()) liveDbShm.delete() }

        if (hadLiveDb && backupDbFile.exists()) {
            runCatching {
                copyFileBufferedSynced(backupDbFile, liveDbFile)
                backupDbFile.delete()
            }
        } else if (!hadLiveDb && liveDbFile.exists()) {
            runCatching { liveDbFile.delete() }
        }

        if (hadLiveVault && backupVaultDir.exists()) {
            runCatching {
                if (liveVaultDir.exists()) liveVaultDir.deleteRecursively()
                moveOrCopyDirectory(backupVaultDir, liveVaultDir)
            }
        } else if (!hadLiveVault && liveVaultDir.exists()) {
            runCatching { liveVaultDir.deleteRecursively() }
        }
    }

    internal fun writeJournalAtomically(journalFile: File, journal: VaultRestoreJournal) {
        journalFile.parentFile?.mkdirs()
        val tmp = File(journalFile.parentFile, "${journalFile.name}.tmp")
        val bytes = json.encodeToString(journal).toByteArray(Charsets.UTF_8)
        FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.flush()
            fos.fd.sync()
        }
        try {
            Files.move(
                tmp.toPath(),
                journalFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), journalFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun moveOrCopyDirectory(srcDir: File, dstDir: File) {
        if (!srcDir.exists()) return
        dstDir.parentFile?.mkdirs()
        if (srcDir.renameTo(dstDir)) return
        srcDir.copyRecursively(dstDir, overwrite = true)
        srcDir.deleteRecursively()
    }

    internal fun copyFileBufferedSynced(src: File, dst: File) {
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        dst.parentFile?.mkdirs()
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
}
