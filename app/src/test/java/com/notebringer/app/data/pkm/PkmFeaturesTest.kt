package com.notebringer.app.data.pkm

import androidx.sqlite.db.SupportSQLiteDatabase
import com.notebringer.app.data.backup.VaultBackupManifest
import com.notebringer.app.data.local.NotebringerMigrations
import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.ContentBlockType
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteRevisionEntity
import com.notebringer.app.data.local.util.TagsCacheBuilder
import com.notebringer.app.domain.model.NoteHierarchyTreeBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Proxy

class PkmFeaturesTest {

    @Test
    fun `revision snapshot codec captures only text and markdown blocks and excludes images or audio`() {
        val blocks = listOf(
            ContentBlockEntity(
                id = "img1",
                pageId = "p1",
                noteId = "n1",
                type = ContentBlockType.IMAGE,
                assetRelativePath = "notes/n1/assets/img1.webp"
            ),
            ContentBlockEntity(
                id = "aud1",
                pageId = "p1",
                noteId = "n1",
                type = ContentBlockType.AUDIO_MARKER,
                assetRelativePath = "notes/n1/assets/aud1.m4a"
            ),
            ContentBlockEntity(
                id = "md1",
                pageId = "p1",
                noteId = "n1",
                type = ContentBlockType.AI_MARKDOWN,
                placement = BlockPlacement.FLOW,
                rawContent = "# Formula\n\n\$\$x = 1\$\$",
                zIndex = 2
            ),
            ContentBlockEntity(
                id = "txt1",
                pageId = "p1",
                noteId = "n1",
                type = ContentBlockType.TEXT_BOX,
                placement = BlockPlacement.FLOATING,
                xPt = 24f,
                yPt = 40f,
                widthPt = 200f,
                heightPt = 90f,
                rawContent = "Margin note",
                zIndex = 1
            )
        )

        val encoded = RevisionSnapshotCodec.encodeTextBlocks(blocks)
        val decoded = RevisionSnapshotCodec.decodeTextBlocks(encoded)

        assertEquals(listOf("txt1", "md1"), decoded.map { it.id })
        assertTrue(decoded.none { it.type == ContentBlockType.IMAGE || it.type == ContentBlockType.AUDIO_MARKER })
        assertEquals("Margin note", decoded[0].rawContent)
        assertTrue(RevisionSnapshotCodec.buildPreviewSummary(encoded).contains("Margin note"))
    }

    @Test
    fun `revision history policy enforces 5 minute interval change check and 15 revision cap constant`() {
        assertEquals(15, RevisionHistoryPolicy.MAX_REVISIONS_PER_NOTE)
        assertEquals(5L * 60L * 1000L, RevisionHistoryPolicy.MIN_REVISION_INTERVAL_MS)

        val emptyJson = RevisionSnapshotCodec.encodeTextBlocks(emptyList())
        assertFalse(
            RevisionHistoryPolicy.shouldCaptureAutoRevision(
                latestRevision = null,
                currentTitle = "Blank Note",
                currentSnapshotJson = emptyJson,
                nowEpochMs = 1_000_000L
            )
        )

        val v1Json = RevisionSnapshotCodec.encodeTextBlocks(
            listOf(
                ContentBlockEntity(
                    id = "b1",
                    pageId = "p1",
                    noteId = "n1",
                    type = ContentBlockType.TEXT_BOX,
                    rawContent = "Initial version"
                )
            )
        )
        assertTrue(
            RevisionHistoryPolicy.shouldCaptureAutoRevision(
                latestRevision = null,
                currentTitle = "Lecture 1",
                currentSnapshotJson = v1Json,
                nowEpochMs = 1_000_000L
            )
        )

        val latest = NoteRevisionEntity(
            id = "rev1",
            noteId = "n1",
            title = "Lecture 1",
            blocksSnapshotJson = v1Json,
            createdAt = 1_000_000L
        )
        val v2Json = RevisionSnapshotCodec.encodeTextBlocks(
            listOf(
                ContentBlockEntity(
                    id = "b1",
                    pageId = "p1",
                    noteId = "n1",
                    type = ContentBlockType.TEXT_BOX,
                    rawContent = "Updated version"
                )
            )
        )

        // Too soon (< 5 min): even with changed content, skip
        assertFalse(
            RevisionHistoryPolicy.shouldCaptureAutoRevision(
                latestRevision = latest,
                currentTitle = "Lecture 1",
                currentSnapshotJson = v2Json,
                nowEpochMs = 1_000_000L + 4L * 60L * 1000L
            )
        )

        // >= 5 min, identical title and blocks: skip
        assertFalse(
            RevisionHistoryPolicy.shouldCaptureAutoRevision(
                latestRevision = latest,
                currentTitle = "Lecture 1",
                currentSnapshotJson = v1Json,
                nowEpochMs = 1_000_000L + 5L * 60L * 1000L
            )
        )

        // >= 5 min and content changed: capture
        assertTrue(
            RevisionHistoryPolicy.shouldCaptureAutoRevision(
                latestRevision = latest,
                currentTitle = "Lecture 1",
                currentSnapshotJson = v2Json,
                nowEpochMs = 1_000_000L + 5L * 60L * 1000L
            )
        )

        // >= 5 min and title changed: capture
        assertTrue(
            RevisionHistoryPolicy.shouldCaptureAutoRevision(
                latestRevision = latest,
                currentTitle = "Lecture 1 (Revised)",
                currentSnapshotJson = v1Json,
                nowEpochMs = 1_000_000L + 6L * 60L * 1000L
            )
        )

        // Pruning excess revisions keeps newest 15 and flags oldest 5 for deletion
        val twentyRevisions = (1..20).map { idx ->
            NoteRevisionEntity(
                id = "rev_$idx",
                noteId = "n1",
                title = "Rev $idx",
                blocksSnapshotJson = v1Json,
                createdAt = idx * 1_000L
            )
        }
        val excessIds = RevisionHistoryPolicy.selectExcessRevisionIdsForPruning(twentyRevisions)
        assertEquals(5, excessIds.size)
        assertEquals(setOf("rev_1", "rev_2", "rev_3", "rev_4", "rev_5"), excessIds.toSet())
    }

    @Test
    fun `tags cache builder merges tag names and label attributes cleanly while skipping relation uuids`() {
        val attributes = listOf(
            AttributeEntity(noteId = "n1", type = AttributeType.LABEL, name = "course", value = "DSP"),
            AttributeEntity(noteId = "n1", type = AttributeType.LABEL, name = "status", value = "Review"),
            AttributeEntity(noteId = "n1", type = AttributeType.LABEL, name = "priority", value = " "),
            AttributeEntity(noteId = "n1", type = AttributeType.RELATION, name = "relatedTo", value = "uuid-should-skip")
        )
        val combined = TagsCacheBuilder.build(listOf("exam", "ece", "exam"), attributes)
        assertEquals("exam ece course=DSP status=Review priority", combined)
    }

    @Test
    fun `note hierarchy tree builder builds nested subnotes breadcrumbs and blocks cycles`() {
        val root = NoteEntity(id = "n_root", title = "Course Root", isPinned = true)
        val lec1 = NoteEntity(id = "n_l1", parentNoteId = "n_root", title = "Lecture 1")
        val lab1 = NoteEntity(id = "n_lab1", parentNoteId = "n_l1", title = "Lab Notes")
        val standalone = NoteEntity(id = "n_other", title = "Scratchpad")
        val notesById = listOf(root, lec1, lab1, standalone).associateBy { it.id }

        val tree = NoteHierarchyTreeBuilder.buildTree(listOf(lab1, standalone, root, lec1))
        assertEquals(listOf("n_root", "n_other"), tree.map { it.note.id })
        assertEquals(listOf("n_l1"), tree[0].children.map { it.note.id })
        assertEquals(listOf("n_lab1"), tree[0].children[0].children.map { it.note.id })
        assertEquals(2, tree[0].children[0].children[0].depth)

        val ancestors = NoteHierarchyTreeBuilder.getAncestors("n_lab1", notesById)
        assertEquals(listOf("n_root", "n_l1"), ancestors.map { it.id })

        assertTrue(NoteHierarchyTreeBuilder.wouldCreateCycle("n_root", "n_root", notesById))
        assertTrue(NoteHierarchyTreeBuilder.wouldCreateCycle("n_root", "n_lab1", notesById))
        assertFalse(NoteHierarchyTreeBuilder.wouldCreateCycle("n_other", "n_lab1", notesById))
        assertFalse(NoteHierarchyTreeBuilder.wouldCreateCycle("n_lab1", null, notesById))
    }

    @Test
    fun `migration 1 to 2 defines valid additive sql matching room schema invariants`() {
        assertEquals(3, VaultBackupManifest.CURRENT_SCHEMA_VERSION)
        assertEquals(1, NotebringerMigrations.MIGRATION_1_2.startVersion)
        assertEquals(2, NotebringerMigrations.MIGRATION_1_2.endVersion)

        val statements = NotebringerMigrations.MIGRATION_1_2_STATEMENTS
        assertEquals(8, statements.size)

        val alterNotesSql = statements[0]
        assertTrue(alterNotesSql.contains("ALTER TABLE `notes` ADD COLUMN `parent_note_id` TEXT"))
        assertTrue(alterNotesSql.contains("REFERENCES `notes`(`id`) ON DELETE SET NULL"))
        // Must have no SQL DEFAULT so PRAGMA table_info dflt_value matches nullable Room field
        assertFalse(alterNotesSql.contains("DEFAULT", ignoreCase = true))

        val joined = statements.joinToString("\n")
        assertTrue(joined.contains("index_notes_parent_note_id"))
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS `note_links`"))
        assertTrue(joined.contains("PRIMARY KEY(`source_note_id`, `target_note_id`)"))
        assertTrue(joined.contains("index_note_links_target_note_id"))
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS `note_revisions`"))
        assertTrue(joined.contains("`blocks_snapshot_json` TEXT NOT NULL"))
        assertTrue(joined.contains("index_note_revisions_note_id_created_at"))
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS `note_attributes`"))
        assertTrue(joined.contains("`attr_key` TEXT NOT NULL COLLATE NOCASE"))
        assertTrue(joined.contains("CREATE UNIQUE INDEX IF NOT EXISTS `index_note_attributes_note_id_attr_key`"))

        // Verify non-destructive SQL and balanced parentheses/backticks
        val forbidden = listOf("DROP TABLE", "DROP COLUMN", "DELETE FROM", "TRUNCATE")
        for (sql in statements) {
            assertTrue(sql.isNotBlank())
            forbidden.forEach { kw ->
                assertFalse("Unexpected destructive SQL '$kw' in: $sql", sql.uppercase().contains(kw))
            }
            assertEquals("Unbalanced parentheses in: $sql", sql.count { it == '(' }, sql.count { it == ')' })
            assertEquals("Even backticks required in: $sql", 0, sql.count { it == '`' } % 2)
        }

        // Verify Migration.migrate() executes the exact statements via SupportSQLiteDatabase
        val executed = mutableListOf<String>()
        val dbProxy = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty() && args[0] is String) {
                executed += args[0] as String
            }
            null
        } as SupportSQLiteDatabase

        NotebringerMigrations.MIGRATION_1_2.migrate(dbProxy)
        assertEquals(statements, executed)
    }

    @Test
    fun `migration 2 to 3 defines valid sql for branches attributes folder promotion and attribute upgrade`() {
        assertEquals(2, NotebringerMigrations.MIGRATION_2_3.startVersion)
        assertEquals(3, NotebringerMigrations.MIGRATION_2_3.endVersion)

        val statements = NotebringerMigrations.MIGRATION_2_3_STATEMENTS
        assertEquals(14, statements.size)

        val alterIsFolder = statements[0]
        assertTrue(alterIsFolder.contains("ALTER TABLE `notes` ADD COLUMN `is_folder` INTEGER NOT NULL DEFAULT 0"))

        val joined = statements.joinToString("\n")
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS `branches`"))
        assertTrue(joined.contains("PRIMARY KEY(`branch_id`)"))
        assertTrue(joined.contains("CREATE UNIQUE INDEX IF NOT EXISTS `index_branches_note_id_parent_note_id` ON `branches` (`note_id`, `parent_note_id`)"))
        assertTrue(joined.contains("FROM `folders`"))
        assertTrue(joined.contains("CREATE TABLE IF NOT EXISTS `attributes`"))
        assertTrue(joined.contains("`name` TEXT NOT NULL COLLATE NOCASE"))
        assertTrue(joined.contains("index_attributes_note_id_position"))
        assertTrue(joined.contains("FROM `note_attributes`"))

        val copyIdx = statements.indexOfFirst { it.contains("FROM `note_attributes`") }
        val dropIdx = statements.indexOfFirst { it.contains("DROP TABLE IF EXISTS `note_attributes`") }
        assertTrue(copyIdx in 0 until dropIdx)

        for (sql in statements) {
            assertTrue(sql.isNotBlank())
            assertFalse("Unexpected TRUNCATE in: $sql", sql.uppercase().contains("TRUNCATE"))
            assertEquals("Unbalanced parentheses in: $sql", sql.count { it == '(' }, sql.count { it == ')' })
            assertEquals("Even backticks required in: $sql", 0, sql.count { it == '`' } % 2)
        }

        val executed = mutableListOf<String>()
        val dbProxy = Proxy.newProxyInstance(
            SupportSQLiteDatabase::class.java.classLoader,
            arrayOf(SupportSQLiteDatabase::class.java)
        ) { _, method, args ->
            if (method.name == "execSQL" && args != null && args.isNotEmpty() && args[0] is String) {
                executed += args[0] as String
            }
            null
        } as SupportSQLiteDatabase

        NotebringerMigrations.MIGRATION_2_3.migrate(dbProxy)
        assertEquals(statements, executed)
    }
}
