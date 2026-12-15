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

    /**
     * Exact SQL statements executed by [MIGRATION_2_3], adding Trilium-style DAG `branches`
     * cloning, `attributes` (`LABEL` & `RELATION` with inheritance flags), and promoting v2
     * folders + `note_attributes` cleanly while reusing `note_links` and `note_revisions`.
     */
    val MIGRATION_2_3_STATEMENTS: List<String> = listOf(
        "ALTER TABLE `notes` ADD COLUMN `is_folder` INTEGER NOT NULL DEFAULT 0",
        """
        CREATE TABLE IF NOT EXISTS `branches` (
            `branch_id` TEXT NOT NULL,
            `note_id` TEXT NOT NULL,
            `parent_note_id` TEXT,
            `prefix` TEXT,
            `note_position` INTEGER NOT NULL,
            `is_expanded` INTEGER NOT NULL,
            `created_at` INTEGER NOT NULL,
            `updated_at` INTEGER NOT NULL,
            PRIMARY KEY(`branch_id`),
            FOREIGN KEY(`note_id`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
            FOREIGN KEY(`parent_note_id`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_branches_note_id` ON `branches` (`note_id`)",
        "CREATE INDEX IF NOT EXISTS `index_branches_parent_note_id_note_position` ON `branches` (`parent_note_id`, `note_position`)",
        "CREATE UNIQUE INDEX IF NOT EXISTS `index_branches_note_id_parent_note_id` ON `branches` (`note_id`, `parent_note_id`)",
        """
        INSERT OR IGNORE INTO `notes` (
            `id`, `folder_id`, `parent_note_id`, `is_folder`, `title`,
            `page_mode`, `default_page_size`, `default_template`, `paper_theme`,
            `is_pinned`, `is_favorite`, `is_locked`, `is_trashed`, `trashed_at`,
            `source_pdf_relative_path`, `thumbnail_relative_path`,
            `plain_text_cache`, `tags_cache`, `created_at`, `updated_at`
        )
        SELECT
            `id`, NULL, NULL, 1, `name`,
            'PAGED', 'A4', 'BLANK', 'SYSTEM',
            0, 0, 0, `is_trashed`, `trashed_at`,
            NULL, NULL,
            '', '', `created_at`, `updated_at`
        FROM `folders`
        """.trimIndent(),
        """
        UPDATE `notes`
        SET `parent_note_id` = (
            SELECT f.`parent_id`
            FROM `folders` f
            WHERE f.`id` = `notes`.`id`
              AND f.`parent_id` IS NOT NULL
              AND EXISTS (SELECT 1 FROM `notes` p WHERE p.`id` = f.`parent_id`)
        )
        WHERE `is_folder` = 1
        """.trimIndent(),
        """
        INSERT OR IGNORE INTO `branches` (
            `branch_id`, `note_id`, `parent_note_id`, `prefix`, `note_position`, `is_expanded`, `created_at`, `updated_at`
        )
        SELECT
            'br_' || `id`,
            `id`,
            CASE
                WHEN `parent_note_id` IS NOT NULL AND EXISTS (SELECT 1 FROM `notes` p WHERE p.`id` = `notes`.`parent_note_id`) THEN `parent_note_id`
                WHEN `folder_id` IS NOT NULL AND EXISTS (SELECT 1 FROM `notes` f WHERE f.`id` = `notes`.`folder_id`) THEN `folder_id`
                ELSE NULL
            END,
            NULL,
            0,
            1,
            `created_at`,
            `updated_at`
        FROM `notes`
        """.trimIndent(),
        """
        CREATE TABLE IF NOT EXISTS `attributes` (
            `id` TEXT NOT NULL,
            `note_id` TEXT NOT NULL,
            `type` TEXT NOT NULL,
            `name` TEXT NOT NULL COLLATE NOCASE,
            `value` TEXT NOT NULL,
            `is_inheritable` INTEGER NOT NULL,
            `position` INTEGER NOT NULL,
            `created_at` INTEGER NOT NULL,
            PRIMARY KEY(`id`),
            FOREIGN KEY(`note_id`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
        )
        """.trimIndent(),
        "CREATE INDEX IF NOT EXISTS `index_attributes_note_id_position` ON `attributes` (`note_id`, `position`)",
        "CREATE INDEX IF NOT EXISTS `index_attributes_type_name` ON `attributes` (`type`, `name`)",
        "CREATE INDEX IF NOT EXISTS `index_attributes_type_value` ON `attributes` (`type`, `value`)",
        """
        INSERT OR IGNORE INTO `attributes` (
            `id`, `note_id`, `type`, `name`, `value`, `is_inheritable`, `position`, `created_at`
        )
        SELECT `id`, `note_id`, 'LABEL', `attr_key`, `attr_value`, 0, 0, `created_at`
        FROM `note_attributes`
        WHERE EXISTS (SELECT 1 FROM `notes` n WHERE n.`id` = `note_attributes`.`note_id`)
        """.trimIndent(),
        "DROP TABLE IF EXISTS `note_attributes`"
    )

    val MIGRATION_2_3: Migration = object : Migration(2, 3) {
        override fun migrate(db: SupportSQLiteDatabase) {
            MIGRATION_2_3_STATEMENTS.forEach { sql ->
                db.execSQL(sql)
            }
        }
    }
}
