package com.notebringer.app.data.local

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotebringerMigrationTest {

    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        NotebringerDatabase::class.java
    )

    @Test
    fun migrate1To2_preservesLegacyFoldersNotesAndTags() {
        val dbV1 = helper.createDatabase(TEST_DB_1_TO_2, 1).apply {
            execSQL(
                """
                INSERT INTO folders (id, parent_id, name, color_argb, sort_order, is_trashed, trashed_at, created_at, updated_at)
                VALUES ('f_root', NULL, 'Semesters', -16776961, 0, 0, NULL, 1000, 1000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO notes (id, folder_id, title, page_mode, default_page_size, default_template, paper_theme,
                    is_pinned, is_favorite, is_locked, is_trashed, trashed_at, source_pdf_relative_path,
                    thumbnail_relative_path, plain_text_cache, tags_cache, created_at, updated_at)
                VALUES ('n_in_folder', 'f_root', 'DSP Notes', 'PAGED', 'A4', 'BLANK', 'LIGHT',
                    0, 0, 0, 0, NULL, NULL, NULL, 'fft convolution', '', 1000, 2000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO notes (id, folder_id, title, page_mode, default_page_size, default_template, paper_theme,
                    is_pinned, is_favorite, is_locked, is_trashed, trashed_at, source_pdf_relative_path,
                    thumbnail_relative_path, plain_text_cache, tags_cache, created_at, updated_at)
                VALUES ('n_root_null', NULL, 'Inbox Scratchpad', 'INFINITE', 'A4', 'DOTTED', 'SYSTEM',
                    1, 1, 0, 0, NULL, NULL, NULL, 'quick idea', '', 1100, 2100)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO tags (id, name, color_argb, created_at)
                VALUES ('t_ece', 'ece', -65536, 1000)
                """.trimIndent()
            )
            execSQL("INSERT INTO note_tag_cross_ref (note_id, tag_id) VALUES ('n_in_folder', 't_ece')")
            close()
        }

        val migratedV2 = helper.runMigrationsAndValidate(
            TEST_DB_1_TO_2,
            2,
            true,
            NotebringerMigrations.MIGRATION_1_2
        )

        migratedV2.query("SELECT id, folder_id, parent_note_id, title FROM notes WHERE id = 'n_in_folder'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("f_root", c.getString(1))
            assertNull(c.getString(2))
            assertEquals("DSP Notes", c.getString(3))
        }
        migratedV2.query("SELECT note_id, tag_id FROM note_tag_cross_ref WHERE note_id = 'n_in_folder'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("t_ece", c.getString(1))
        }
        migratedV2.close()
    }

    @Test
    fun migrate2To3_promotesFoldersSeedsBranchesUpgradesAttributesAndPreservesLinksRevisionsTrash() {
        val dbV2 = helper.createDatabase(TEST_DB_2_TO_3, 2).apply {
            execSQL(
                """
                INSERT INTO folders (id, parent_id, name, color_argb, sort_order, is_trashed, trashed_at, created_at, updated_at)
                VALUES ('f_parent', NULL, 'Engineering', -16776961, 0, 0, NULL, 1000, 1000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO folders (id, parent_id, name, color_argb, sort_order, is_trashed, trashed_at, created_at, updated_at)
                VALUES ('f_child', 'f_parent', 'Embedded', -16711936, 1, 0, NULL, 1000, 1000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO folders (id, parent_id, name, color_argb, sort_order, is_trashed, trashed_at, created_at, updated_at)
                VALUES ('f_trashed', NULL, 'Old Term', -7829368, 2, 1, 9000, 1000, 9000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO notes (id, folder_id, parent_note_id, title, page_mode, default_page_size, default_template, paper_theme,
                    is_pinned, is_favorite, is_locked, is_trashed, trashed_at, source_pdf_relative_path,
                    thumbnail_relative_path, plain_text_cache, tags_cache, created_at, updated_at)
                VALUES ('n_course', 'f_child', NULL, 'Microprocessors', 'PAGED', 'A4', 'RULED_WIDE', 'LIGHT',
                    0, 1, 0, 0, NULL, NULL, NULL, '8085 RD WR timing', 'course=ECE', 1200, 2200)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO notes (id, folder_id, parent_note_id, title, page_mode, default_page_size, default_template, paper_theme,
                    is_pinned, is_favorite, is_locked, is_trashed, trashed_at, source_pdf_relative_path,
                    thumbnail_relative_path, plain_text_cache, tags_cache, created_at, updated_at)
                VALUES ('n_subnote', 'f_child', 'n_course', 'Interrupts', 'PAGED', 'A4', 'BLANK', 'DARK',
                    0, 0, 0, 0, NULL, NULL, NULL, 'TRAP RST 7.5', '', 1300, 2300)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO notes (id, folder_id, parent_note_id, title, page_mode, default_page_size, default_template, paper_theme,
                    is_pinned, is_favorite, is_locked, is_trashed, trashed_at, source_pdf_relative_path,
                    thumbnail_relative_path, plain_text_cache, tags_cache, created_at, updated_at)
                VALUES ('n_root_orphan', NULL, NULL, 'Root Note', 'PAGED', 'A4', 'BLANK', 'SYSTEM',
                    0, 0, 0, 0, NULL, NULL, NULL, 'standalone', '', 1400, 2400)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO notes (id, folder_id, parent_note_id, title, page_mode, default_page_size, default_template, paper_theme,
                    is_pinned, is_favorite, is_locked, is_trashed, trashed_at, source_pdf_relative_path,
                    thumbnail_relative_path, plain_text_cache, tags_cache, created_at, updated_at)
                VALUES ('n_trashed', 'f_trashed', NULL, 'Dropped Note', 'PAGED', 'A4', 'BLANK', 'LIGHT',
                    0, 0, 0, 1, 9001, NULL, NULL, 'old', '', 1500, 9001)
                """.trimIndent()
            )
            execSQL("INSERT INTO note_links (source_note_id, target_note_id, created_at) VALUES ('n_course', 'n_subnote', 3000)")
            execSQL(
                """
                INSERT INTO note_revisions (id, note_id, title, blocks_snapshot_json, created_at)
                VALUES ('rev_1', 'n_course', 'Microprocessors v0', '[]', 2000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO note_attributes (id, note_id, attr_key, attr_value, created_at)
                VALUES ('na_1', 'n_course', 'course', 'ECE', 2500)
                """.trimIndent()
            )
            close()
        }

        val migratedV3 = helper.runMigrationsAndValidate(
            TEST_DB_2_TO_3,
            3,
            true,
            NotebringerMigrations.MIGRATION_2_3
        )

        migratedV3.query("SELECT is_folder, title, is_trashed FROM notes WHERE id = 'f_child'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
            assertEquals("Embedded", c.getString(1))
            assertEquals(0, c.getInt(2))
        }
        migratedV3.query("SELECT parent_note_id FROM branches WHERE note_id = 'f_child'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("f_parent", c.getString(0))
        }
        migratedV3.query("SELECT parent_note_id FROM branches WHERE note_id = 'n_subnote'").use { c ->
            assertTrue(c.moveToFirst())
            // Explicit parent_note_id takes precedence over legacy folder_id
            assertEquals("n_course", c.getString(0))
        }
        migratedV3.query("SELECT parent_note_id FROM branches WHERE note_id = 'n_root_orphan'").use { c ->
            assertTrue(c.moveToFirst())
            assertNull(c.getString(0))
        }
        migratedV3.query("SELECT is_folder, is_trashed FROM notes WHERE id = 'f_trashed'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(1, c.getInt(0))
            assertEquals(1, c.getInt(1))
        }
        migratedV3.query("SELECT type, name, value FROM attributes WHERE id = 'na_1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("LABEL", c.getString(0))
            assertEquals("course", c.getString(1))
            assertEquals("ECE", c.getString(2))
        }
        migratedV3.query("SELECT target_note_id FROM note_links WHERE source_note_id = 'n_course'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("n_subnote", c.getString(0))
        }
        migratedV3.query("SELECT title FROM note_revisions WHERE id = 'rev_1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Microprocessors v0", c.getString(0))
        }
        migratedV3.close()
    }

    @Test
    fun migrateAll_1Through3_upgradesFullChainAndOpensRoomDatabaseCleanly() {
        val dbV1 = helper.createDatabase(TEST_DB_1_TO_3, 1).apply {
            execSQL(
                """
                INSERT INTO folders (id, parent_id, name, color_argb, sort_order, is_trashed, trashed_at, created_at, updated_at)
                VALUES ('f_top', NULL, 'Physics', -16776961, 0, 0, NULL, 1000, 1000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO notes (id, folder_id, title, page_mode, default_page_size, default_template, paper_theme,
                    is_pinned, is_favorite, is_locked, is_trashed, trashed_at, source_pdf_relative_path,
                    thumbnail_relative_path, plain_text_cache, tags_cache, created_at, updated_at)
                VALUES ('n_1', 'f_top', 'Electromagnetism', 'PAGED', 'A4', 'SQUARE_GRID', 'LIGHT',
                    0, 0, 0, 0, NULL, NULL, NULL, 'Maxwell equations', '', 1000, 2000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO notes (id, folder_id, title, page_mode, default_page_size, default_template, paper_theme,
                    is_pinned, is_favorite, is_locked, is_trashed, trashed_at, source_pdf_relative_path,
                    thumbnail_relative_path, plain_text_cache, tags_cache, created_at, updated_at)
                VALUES ('n_root', NULL, 'Root Null Note', 'PAGED', 'A4', 'BLANK', 'LIGHT',
                    0, 0, 0, 0, NULL, NULL, NULL, 'unfiled', '', 1000, 2000)
                """.trimIndent()
            )
            close()
        }

        val migrated = helper.runMigrationsAndValidate(
            TEST_DB_1_TO_3,
            3,
            true,
            NotebringerMigrations.MIGRATION_1_2,
            NotebringerMigrations.MIGRATION_2_3
        )
        migrated.close()

        val roomDb = Room.databaseBuilder(
            ApplicationProvider.getApplicationContext(),
            NotebringerDatabase::class.java,
            TEST_DB_1_TO_3
        ).addMigrations(NotebringerMigrations.MIGRATION_1_2, NotebringerMigrations.MIGRATION_2_3)
            .build()
        try {
            roomDb.openHelper.writableDatabase
        } finally {
            roomDb.close()
        }
    }

    companion object {
        private const val TEST_DB_1_TO_2 = "migration-test-1-2.db"
        private const val TEST_DB_2_TO_3 = "migration-test-2-3.db"
        private const val TEST_DB_1_TO_3 = "migration-test-1-3.db"
    }
}
