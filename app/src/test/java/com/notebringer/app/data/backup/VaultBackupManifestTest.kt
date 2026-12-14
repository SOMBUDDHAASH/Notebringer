package com.notebringer.app.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultBackupManifestTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `manifest json round trip preserves fields and tolerates unknown keys`() {
        val original = VaultBackupManifest(
            formatVersion = 1,
            appVersionName = "1.0.0",
            appVersionCode = 1,
            schemaVersion = 1,
            exportedAtEpochMs = 1_765_500_000_000L,
            noteCount = 42,
            databaseSha256 = "abcdef0123456789"
        )

        val decoded = VaultBackupManifest.decodeOrNull(original.encodeJson())
        assertEquals(original, decoded)

        val withExtraField = """
            {
              "formatVersion": 1,
              "appVersionName": "1.0.0",
              "appVersionCode": 1,
              "schemaVersion": 1,
              "exportedAtEpochMs": 1765500000000,
              "noteCount": 42,
              "databaseSha256": "abcdef0123456789",
              "futureProperty": "ignored"
            }
        """.trimIndent()
        assertEquals(original, VaultBackupManifest.decodeOrNull(withExtraField))
        assertNull(VaultBackupManifest.decodeOrNull(""))
        assertNull(VaultBackupManifest.decodeOrNull("{broken"))
    }

    @Test
    fun `sha256 helper matches standard digests for bytes and files`() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256Helper.sha256Hex("abc".toByteArray(Charsets.UTF_8))
        )
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            Sha256Helper.sha256Hex(ByteArray(0))
        )

        val sampleFile = tempFolder.newFile("sample.bin")
        sampleFile.writeText("abc", Charsets.UTF_8)
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            Sha256Helper.sha256Hex(sampleFile)
        )
    }

    @Test
    fun `zip path sanitizer accepts valid relative vault paths and rejects traversal`() {
        assertTrue(ZipPathSanitizer.isSafeRelativeEntryName("manifest.json"))
        assertTrue(ZipPathSanitizer.isSafeRelativeEntryName("db/notebringer.db"))
        assertTrue(ZipPathSanitizer.isSafeRelativeEntryName("vault/notes/n1/strokes/l1.ink"))

        assertFalse(ZipPathSanitizer.isSafeRelativeEntryName(""))
        assertFalse(ZipPathSanitizer.isSafeRelativeEntryName("."))
        assertFalse(ZipPathSanitizer.isSafeRelativeEntryName("../evil.db"))
        assertFalse(ZipPathSanitizer.isSafeRelativeEntryName("vault/../../evil.db"))
        assertFalse(ZipPathSanitizer.isSafeRelativeEntryName("/etc/passwd"))
        assertFalse(ZipPathSanitizer.isSafeRelativeEntryName("\\Windows\\System32\\cmd.exe"))
        assertFalse(ZipPathSanitizer.isSafeRelativeEntryName("C:\\temp\\bad.db"))
        assertFalse(ZipPathSanitizer.isSafeRelativeEntryName("vault/bad\u0000name.ink"))

        val stagingRoot = tempFolder.newFolder("staging")
        val resolvedSafe = ZipPathSanitizer.resolveEntrySafely(stagingRoot, "vault/notes/a/thumb.webp")
        assertNotNull(resolvedSafe)
        assertTrue(resolvedSafe.canonicalPath.startsWith(stagingRoot.canonicalFile.path))

        assertThrows(SecurityException::class.java) {
            ZipPathSanitizer.resolveEntrySafely(stagingRoot, "../outside.txt")
        }
        assertThrows(SecurityException::class.java) {
            ZipPathSanitizer.resolveEntrySafely(stagingRoot, "vault/../../outside.txt")
        }
    }
}
