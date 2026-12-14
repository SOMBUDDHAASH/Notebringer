package com.notebringer.app.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Room schema migrations preserving user notes across database upgrades.
 */
object NotebringerMigrations {

    /**
     * Exact SQL statements executed by [MIGRATION_1_2], exposed as a testable constant list so
     * schema invariants can be validated in JVM unit tests.
     */
    val MIGRATION_1_2_STATEMENTS: List<String> = listOf(
        "ALTER TABLE `notes` ADD COLUMN `parent_note_id` TEXT REFERENCES `notes`(`id`) ON DELETE SET NULL",
        "CREATE INDEX IF NOT EXISTS `index_notes_parent_note_id` ON `notes` (`parent_note_id`)",
        """
        CREATE TABLE IF NOT EXISTS `note_links` (
            `source_note_id` TEXT NOT NULL,
            `target_note_id` TEXT NOT NULL,
            `created_at` INTEGER NOT NULL,
            PRIMARY KEY(`source_note_id`, `target_note_id`),
            FOREIGN KEY(`source_note_id`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(`target_note_id`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_note_links_target_note_id` ON `note_links` (`target_note_id`)",
        """
        CREATE TABLE IF NOT EXISTS `note_revisions` (
            `id` TEXT NOT NULL,
            `note_id` TEXT NOT NULL,
            `title` TEXT NOT NULL,
            `blocks_snapshot_json` TEXT NOT NULL,
            `created_at` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`note_id`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_note_revisions_note_id_created_at` ON `note_revisions` (`note_id`, `created_at`)",
        """
        CREATE TABLE IF NOT EXISTS `note_attributes` (
            `id` TEXT NOT NULL,
            `note_id` TEXT NOT NULL,
            `attr_key` TEXT NOT NULL COLLATE NOCASE,
            `attr_value` TEXT NOT NULL,
            `created_at` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`note_id`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        )
        """.trimIndent(),
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_note_attributes_note_id_attr_key` ON `note_attributes` (`note_id`, `attr_key`)"
    )

    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            MIGRATION_1_2_STATEMENTS.forEach { sql ->
                db.execSQL(sql)
            }
        }
    }
}
