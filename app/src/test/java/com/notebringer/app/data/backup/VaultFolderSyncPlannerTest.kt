package com.notebringer.app.data.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VaultFolderSyncPlannerTest {

    @Test
    fun `sync manifest json round trip and invalid handling`() {
        val original = SyncManifest(
            updatedAtEpochMs = 1_765_600_000_000L,
            files = mapOf(
                "db/notebringer.db" to SyncFileEntry("db/notebringer.db", 16384L, 1000L),
                "vault/brush_presets.json" to SyncFileEntry("vault/brush_presets.json", 512L, 2000L)
            )
        )

        val decoded = SyncManifest.decodeOrNull(original.encodeJson())
        assertEquals(original, decoded)
        assertNull(SyncManifest.decodeOrNull("   "))
        assertNull(SyncManifest.decodeOrNull("{invalid"))
    }

    @Test
    fun `initial sync plans all local files as copies sorted by path`() {
        val local = listOf(
            SyncFileEntry("vault/notes/n1/strokes/s1.ink", 1200L, 50L),
            SyncFileEntry("db/notebringer.db", 4096L, 60L)
        )

        val plan = VaultFolderSyncPlanner.plan(localFiles = local, previousManifest = null)

        assertEquals(
            listOf(
                SyncFileEntry("db/notebringer.db", 4096L, 60L),
                SyncFileEntry("vault/notes/n1/strokes/s1.ink", 1200L, 50L)
            ),
            plan.toCopy
        )
        assertEquals(0, plan.unchangedCount)
        assertEquals(emptyList<String>(), plan.removedPaths)
    }

    @Test
    fun `incremental sync skips unchanged entries and detects modified added and deleted paths`() {
        val previous = SyncManifest(
            updatedAtEpochMs = 100L,
            files = mapOf(
                "db/notebringer.db" to SyncFileEntry("db/notebringer.db", 8192L, 1000L),
                "vault/brush_presets.json" to SyncFileEntry("vault/brush_presets.json", 400L, 900L),
                "vault/notes/old/thumb.webp" to SyncFileEntry("vault/notes/old/thumb.webp", 2048L, 800L),
                "vault/notes/n1/strokes/l1.ink" to SyncFileEntry("vault/notes/n1/strokes/l1.ink", 1500L, 950L)
            )
        )

        val local = listOf(
            // Modified timestamp
            SyncFileEntry("db/notebringer.db", 8192L, 1050L),
            // Unchanged
            SyncFileEntry("vault/brush_presets.json", 400L, 900L),
            // Modified size
            SyncFileEntry("vault/notes/n1/strokes/l1.ink", 1640L, 950L),
            // Brand new file
            SyncFileEntry("vault/notes/n2/source.pdf", 95000L, 1100L)
        )

        val plan = VaultFolderSyncPlanner.plan(localFiles = local, previousManifest = previous)

        assertEquals(1, plan.unchangedCount)
        assertEquals(
            listOf(
                "db/notebringer.db",
                "vault/notes/n1/strokes/l1.ink",
                "vault/notes/n2/source.pdf"
            ),
            plan.toCopy.map { it.relativePath }
        )
        assertEquals(listOf("vault/notes/old/thumb.webp"), plan.removedPaths)
    }
}
