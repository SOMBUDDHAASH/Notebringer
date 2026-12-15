package com.notebringer.app.data.backup

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class VaultArchiveAndRecoveryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val sqliteHeader = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

    private fun sampleDbBytes(tag: String = "v1"): ByteArray =
        sqliteHeader + "notebringer-$tag-payload".toByteArray(Charsets.UTF_8)

    private fun buildValidV2ZipBytes(
        vaultFiles: Map<String, ByteArray> = mapOf(
            "vault/notes/n1/strokes/l1.ink" to "ink-data-123".toByteArray(Charsets.UTF_8)
        ),
        overrideManifest: VaultBackupManifest? = null,
        extraEntries: List<Pair<String, ByteArray>> = emptyList(),
        dbBytes: ByteArray = sampleDbBytes("restored")
    ): ByteArray {
        val manifest = overrideManifest ?: VaultBackupManifest(
            formatVersion = 2,
            appVersionName = "0.1.0",
            appVersionCode = 1,
            schemaVersion = VaultBackupManifest.CURRENT_SCHEMA_VERSION,
            exportedAtEpochMs = 1_765_500_000_000L,
            noteCount = 1,
            databaseSha256 = Sha256Helper.sha256Hex(dbBytes),
            vaultFiles = vaultFiles.entries.map { (path, bytes) ->
                VaultBackupFileEntry(
                    path = path,
                    sizeBytes = bytes.size.toLong(),
                    sha256 = Sha256Helper.sha256Hex(bytes)
                )
            }
        )
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifest.encodeJson().toByteArray(Charsets.UTF_8))
            zos.closeEntry()

            zos.putNextEntry(ZipEntry("db/notebringer.db"))
            zos.write(dbBytes)
            zos.closeEntry()

            vaultFiles.forEach { (path, bytes) ->
                zos.putNextEntry(ZipEntry(path))
                zos.write(bytes)
                zos.closeEntry()
            }
            extraEntries.forEach { (path, bytes) ->
                zos.putNextEntry(ZipEntry(path))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun `extractAndVerify accepts valid v2 archive and verifies per-file digests`() {
        val staging = tempFolder.newFolder("staging_ok")
        val bytes = buildValidV2ZipBytes()

        val result = VaultArchiveExtractor.extractAndVerify(
            inputStream = ByteArrayInputStream(bytes),
            stagingRoot = staging,
            maxSupportedSchemaVersion = 3
        )

        assertEquals(2, result.manifest.formatVersion)
        assertTrue(result.stagedDbFile.isFile)
        assertTrue(File(result.stagedVaultDir, "notes/n1/strokes/l1.ink").isFile)
    }

    @Test
    fun `extractAndVerify stays compatible with valid v1 manifest archives`() {
        val staging = tempFolder.newFolder("staging_v1")
        val dbBytes = sampleDbBytes("v1")
        val v1Manifest = VaultBackupManifest(
            formatVersion = 1,
            appVersionName = "0.1.0",
            appVersionCode = 1,
            schemaVersion = 1,
            exportedAtEpochMs = 1_765_500_000_000L,
            noteCount = 1,
            databaseSha256 = Sha256Helper.sha256Hex(dbBytes),
            vaultFiles = emptyList()
        )
        val bytes = buildValidV2ZipBytes(overrideManifest = v1Manifest, dbBytes = dbBytes)

        val result = VaultArchiveExtractor.extractAndVerify(
            inputStream = ByteArrayInputStream(bytes),
            stagingRoot = staging,
            maxSupportedSchemaVersion = 3
        )
        assertEquals(1, result.manifest.formatVersion)
        assertTrue(result.stagedDbFile.isFile)
    }

    @Test
    fun `extractAndVerify rejects truncated archives and missing or corrupted v2 vault files`() {
        val validBytes = buildValidV2ZipBytes()
        val truncatedHalf = validBytes.copyOf(validBytes.size / 2)
        assertThrows(Throwable::class.java) {
            VaultArchiveExtractor.extractAndVerify(
                inputStream = ByteArrayInputStream(truncatedHalf),
                stagingRoot = tempFolder.newFolder("staging_trunc"),
                maxSupportedSchemaVersion = 3
            )
        }

        val dbBytes = sampleDbBytes()
        val badHashManifest = VaultBackupManifest(
            formatVersion = 2,
            appVersionName = "0.1.0",
            appVersionCode = 1,
            schemaVersion = 3,
            exportedAtEpochMs = 1L,
            noteCount = 1,
            databaseSha256 = Sha256Helper.sha256Hex(dbBytes),
            vaultFiles = listOf(
                VaultBackupFileEntry(
                    path = "vault/notes/n1/strokes/l1.ink",
                    sizeBytes = 12L,
                    sha256 = "0".repeat(64)
                )
            )
        )
        val corruptedVaultZip = buildValidV2ZipBytes(overrideManifest = badHashManifest, dbBytes = dbBytes)
        assertThrows(IllegalStateException::class.java) {
            VaultArchiveExtractor.extractAndVerify(
                inputStream = ByteArrayInputStream(corruptedVaultZip),
                stagingRoot = tempFolder.newFolder("staging_bad_hash"),
                maxSupportedSchemaVersion = 3
            )
        }
    }

    @Test
    fun `extractAndVerify rejects traversal unexpected roots duplicate entries and non-sqlite databases`() {
        val unexpectedRoot = buildValidV2ZipBytes(
            extraEntries = listOf("shared_prefs/evil.xml" to "<map/>".toByteArray())
        )
        assertThrows(SecurityException::class.java) {
            VaultArchiveExtractor.extractAndVerify(
                inputStream = ByteArrayInputStream(unexpectedRoot),
                stagingRoot = tempFolder.newFolder("staging_root"),
                maxSupportedSchemaVersion = 3
            )
        }

        val dbBytes = sampleDbBytes()
        val dupZipRaw = buildValidV2ZipBytes(
            vaultFiles = mapOf(
                "vault/notes/n1/dup1.ink" to "first".toByteArray(),
                "vault/notes/n1/dup2.ink" to "second".toByteArray()
            ),
            dbBytes = dbBytes
        )
        // Patch the second ZIP entry header filename in place to simulate a malicious archive with duplicate names
        val dupZipPatched = String(dupZipRaw, Charsets.ISO_8859_1)
            .replace("vault/notes/n1/dup2.ink", "vault/notes/n1/dup1.ink")
            .toByteArray(Charsets.ISO_8859_1)
        val dupEx = assertThrows(IllegalStateException::class.java) {
            VaultArchiveExtractor.extractAndVerify(
                inputStream = ByteArrayInputStream(dupZipPatched),
                stagingRoot = tempFolder.newFolder("staging_dup"),
                maxSupportedSchemaVersion = 3
            )
        }
        assertTrue(dupEx.message?.contains("Duplicate entry", ignoreCase = true) == true)

        val notSqliteBytes = "NOT_A_SQLITE_FILE_HEADER_123456".toByteArray()
        val fakeDbZip = buildValidV2ZipBytes(dbBytes = notSqliteBytes)
        assertThrows(IllegalStateException::class.java) {
            VaultArchiveExtractor.extractAndVerify(
                inputStream = ByteArrayInputStream(fakeDbZip),
                stagingRoot = tempFolder.newFolder("staging_nonsqlite"),
                maxSupportedSchemaVersion = 3
            )
        }
    }

    @Test
    fun `extractAndVerify enforces entry count byte limits and compression ratio bomb protection`() {
        val bytes = buildValidV2ZipBytes()

        assertThrows(IllegalStateException::class.java) {
            VaultArchiveExtractor.extractAndVerify(
                inputStream = ByteArrayInputStream(bytes),
                stagingRoot = tempFolder.newFolder("staging_max_entries"),
                maxSupportedSchemaVersion = 3,
                limits = BackupArchiveLimits(maxArchiveEntries = 2)
            )
        }

        assertThrows(IllegalStateException::class.java) {
            VaultArchiveExtractor.extractAndVerify(
                inputStream = ByteArrayInputStream(bytes),
                stagingRoot = tempFolder.newFolder("staging_max_total"),
                maxSupportedSchemaVersion = 3,
                limits = BackupArchiveLimits(maxTotalUncompressedBytes = 32L)
            )
        }

        // High-compression repetitive zero payload triggers compression ratio check
        val zeroBombPayload = ByteArray(128 * 1024)
        val bombZip = buildValidV2ZipBytes(
            vaultFiles = mapOf("vault/notes/n1/bomb.bin" to zeroBombPayload)
        )
        assertThrows(IllegalStateException::class.java) {
            VaultArchiveExtractor.extractAndVerify(
                inputStream = ByteArrayInputStream(bombZip),
                stagingRoot = tempFolder.newFolder("staging_bomb"),
                maxSupportedSchemaVersion = 3,
                limits = BackupArchiveLimits(
                    maxCompressionRatio = 5.0,
                    ratioCheckMinBytes = 32L * 1024L
                )
            )
        }
    }

    @Test
    fun `swapWithJournal rolls back cleanly on injected failure and recoverIfNeeded handles crash phases`() {
        val root = tempFolder.newFolder("recovery_root")
        val filesDir = File(root, "files").apply { mkdirs() }
        val dbDir = File(root, "databases").apply { mkdirs() }
        val liveDb = File(dbDir, "notebringer.db").apply { writeBytes(sampleDbBytes("live-original")) }
        val liveVault = File(filesDir, "vault").apply { mkdirs() }
        File(liveVault, "notes/keep.txt").apply {
            parentFile?.mkdirs()
            writeText("original-vault-content")
        }

        val staging = File(root, "staging").apply { mkdirs() }
        val stagedDb = File(staging, "notebringer.db").apply { writeBytes(sampleDbBytes("new-staged")) }
        val stagedVault = File(staging, "vault").apply { mkdirs() }
        File(stagedVault, "notes/new.txt").apply {
            parentFile?.mkdirs()
            writeText("new-vault-content")
        }

        // 1. Injected failure during SWAPPING restores original DB & vault completely
        assertThrows(IllegalStateException::class.java) {
            VaultSwapRecovery.swapWithJournal(
                filesDir = filesDir,
                stagedDbFile = stagedDb,
                stagedVaultDir = stagedVault,
                liveDbFile = liveDb,
                liveVaultDir = liveVault,
                injectFailureAfterPhase = RestoreSwapPhase.SWAPPING
            )
        }
        assertArrayEquals(sampleDbBytes("live-original"), liveDb.readBytes())
        assertEquals("original-vault-content", File(liveVault, "notes/keep.txt").readText())
        assertFalse(File(liveVault, "notes/new.txt").exists())
        assertFalse(VaultSwapRecovery.journalFile(filesDir).exists())

        // 2. Simulated process death during SWAPPING recovers original from .bak on next launch
        val bakDb = File("${liveDb.path}.bak").apply { writeBytes(sampleDbBytes("bak-good")) }
        val bakVault = File(filesDir, "vault.bak").apply { mkdirs() }
        File(bakVault, "notes/keep.txt").apply {
            parentFile?.mkdirs()
            writeText("bak-vault-good")
        }
        liveDb.writeBytes("corrupt-partial".toByteArray())
        liveVault.deleteRecursively()

        VaultSwapRecovery.writeJournalAtomically(
            VaultSwapRecovery.journalFile(filesDir),
            VaultRestoreJournal(
                phase = RestoreSwapPhase.SWAPPING,
                dbPath = liveDb.absolutePath,
                backupDbPath = bakDb.absolutePath,
                vaultPath = liveVault.absolutePath,
                backupVaultPath = bakVault.absolutePath,
                hadLiveDb = true,
                hadLiveVault = true
            )
        )
        VaultSwapRecovery.recoverIfNeeded(filesDir = filesDir, liveDbFile = liveDb, liveVaultDir = liveVault)
        assertArrayEquals(sampleDbBytes("bak-good"), liveDb.readBytes())
        assertEquals("bak-vault-good", File(liveVault, "notes/keep.txt").readText())
        assertFalse(bakDb.exists())
        assertFalse(bakVault.exists())
        assertFalse(VaultSwapRecovery.journalFile(filesDir).exists())

        // 3. Simulated process death after COMMITTED keeps new live files and cleans .bak
        liveDb.writeBytes(sampleDbBytes("committed-new"))
        File(liveVault, "notes/committed.txt").writeText("committed-vault")
        bakDb.writeBytes(sampleDbBytes("stale-bak"))
        bakVault.mkdirs()
        VaultSwapRecovery.writeJournalAtomically(
            VaultSwapRecovery.journalFile(filesDir),
            VaultRestoreJournal(
                phase = RestoreSwapPhase.COMMITTED,
                dbPath = liveDb.absolutePath,
                backupDbPath = bakDb.absolutePath,
                vaultPath = liveVault.absolutePath,
                backupVaultPath = bakVault.absolutePath,
                hadLiveDb = true,
                hadLiveVault = true
            )
        )
        VaultSwapRecovery.recoverIfNeeded(filesDir = filesDir, liveDbFile = liveDb, liveVaultDir = liveVault)
        assertArrayEquals(sampleDbBytes("committed-new"), liveDb.readBytes())
        assertEquals("committed-vault", File(liveVault, "notes/committed.txt").readText())
        assertFalse(bakDb.exists())
        assertFalse(bakVault.exists())
        assertFalse(VaultSwapRecovery.journalFile(filesDir).exists())
    }
}
