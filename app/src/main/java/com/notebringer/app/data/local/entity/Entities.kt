package com.notebringer.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

fun newVaultId(): String = UUID.randomUUID().toString()

@Entity(
    tableName = "folders",
    foreignKeys = [
        ForeignKey(
            entity = FolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["parent_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["parent_id"]),
        Index(value = ["is_trashed", "name"])
    ]
)
data class FolderEntity(
    @PrimaryKey
    val id: String = newVaultId(),
    @ColumnInfo(name = "parent_id")
    val parentId: String? = null,
    val name: String,
    @ColumnInfo(name = "color_argb")
    val colorArgb: Int,
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int = 0,
    @ColumnInfo(name = "is_trashed")
    val isTrashed: Boolean = false,
    @ColumnInfo(name = "trashed_at")
    val trashedAt: Long? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = createdAt
)

@Entity(
    tableName = "notes",
    foreignKeys = [
        ForeignKey(
            entity = FolderEntity::class,
            parentColumns = ["id"],
            childColumns = ["folder_id"],
            onDelete = ForeignKey.SET_NULL
        ),
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["parent_note_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["folder_id"]),
        Index(value = ["parent_note_id"]),
        Index(value = ["is_trashed", "is_pinned", "updated_at"]),
        Index(value = ["is_favorite", "is_trashed"])
    ]
)
data class NoteEntity(
    @PrimaryKey
    val id: String = newVaultId(),
    @ColumnInfo(name = "folder_id")
    val folderId: String? = null,
    @ColumnInfo(name = "parent_note_id")
    val parentNoteId: String? = null,
    @ColumnInfo(name = "is_folder", defaultValue = "0")
    val isFolder: Boolean = false,
    val title: String,
    @ColumnInfo(name = "page_mode")
    val pageMode: PageMode = PageMode.PAGED,
    @ColumnInfo(name = "default_page_size")
    val defaultPageSize: PageSize = PageSize.A4,
    @ColumnInfo(name = "default_template")
    val defaultTemplate: PaperTemplate = PaperTemplate.BLANK,
    @ColumnInfo(name = "paper_theme")
    val paperTheme: PaperTheme = PaperTheme.SYSTEM,
    @ColumnInfo(name = "is_pinned")
    val isPinned: Boolean = false,
    @ColumnInfo(name = "is_favorite")
    val isFavorite: Boolean = false,
    @ColumnInfo(name = "is_locked")
    val isLocked: Boolean = false,
    @ColumnInfo(name = "is_trashed")
    val isTrashed: Boolean = false,
    @ColumnInfo(name = "trashed_at")
    val trashedAt: Long? = null,
    @ColumnInfo(name = "source_pdf_relative_path")
    val sourcePdfRelativePath: String? = null,
    @ColumnInfo(name = "thumbnail_relative_path")
    val thumbnailRelativePath: String? = null,
    /** Denormalized searchable plain text aggregated from ContentBlockEntity.rawContent. */
    @ColumnInfo(name = "plain_text_cache")
    val plainTextCache: String = "",
    /** Denormalized space-separated tag names kept in sync for single-query FTS4 matching. */
    @ColumnInfo(name = "tags_cache")
    val tagsCache: String = "",
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = createdAt
)

/** External-content FTS4 virtual table; Room auto-generates SQLite sync triggers against notes. */
@Fts4(
    contentEntity = NoteEntity::class,
    tokenizer = FtsOptions.TOKENIZER_UNICODE61
)
@Entity(tableName = "notes_fts")
data class NoteFtsEntity(
    val title: String,
    @ColumnInfo(name = "plain_text_cache")
    val plainTextCache: String,
    @ColumnInfo(name = "tags_cache")
    val tagsCache: String
)

@Entity(
    tableName = "pages",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["note_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        // Intentionally non-unique so transactional index shifting never hits transient collisions
        Index(value = ["note_id", "page_index"])
    ]
)
data class PageEntity(
    @PrimaryKey
    val id: String = newVaultId(),
    @ColumnInfo(name = "note_id")
    val noteId: String,
    @ColumnInfo(name = "page_index")
    val pageIndex: Int,
    @ColumnInfo(name = "width_pt")
    val widthPt: Float = PageSize.A4.widthPt,
    @ColumnInfo(name = "height_pt")
    val heightPt: Float = PageSize.A4.heightPt,
    @ColumnInfo(name = "template_override")
    val templateOverride: PaperTemplate? = null,
    @ColumnInfo(name = "paper_theme_override")
    val paperThemeOverride: PaperTheme? = null,
    /** Zero-based page index inside NoteEntity.sourcePdfRelativePath, or null for blank pages. */
    @ColumnInfo(name = "background_pdf_page_index")
    val backgroundPdfPageIndex: Int? = null,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "stroke_layers",
    foreignKeys = [
        ForeignKey(
            entity = PageEntity::class,
            parentColumns = ["id"],
            childColumns = ["page_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["note_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["page_id", "layer_order"]),
        Index(value = ["note_id"])
    ]
)
data class StrokeLayerEntity(
    @PrimaryKey
    val id: String = newVaultId(),
    @ColumnInfo(name = "page_id")
    val pageId: String,
    @ColumnInfo(name = "note_id")
    val noteId: String,
    @ColumnInfo(name = "layer_order")
    val layerOrder: Int = 0,
    @ColumnInfo(name = "file_relative_path")
    val fileRelativePath: String,
    @ColumnInfo(name = "stroke_count")
    val strokeCount: Int = 0,
    @ColumnInfo(name = "byte_size")
    val byteSize: Long = 0L,
    @ColumnInfo(name = "is_visible")
    val isVisible: Boolean = true,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "content_blocks",
    foreignKeys = [
        ForeignKey(
            entity = PageEntity::class,
            parentColumns = ["id"],
            childColumns = ["page_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["note_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["page_id", "z_index"]),
        Index(value = ["note_id"])
    ]
)
data class ContentBlockEntity(
    @PrimaryKey
    val id: String = newVaultId(),
    @ColumnInfo(name = "page_id")
    val pageId: String,
    @ColumnInfo(name = "note_id")
    val noteId: String,
    val type: ContentBlockType,
    val placement: BlockPlacement = BlockPlacement.FLOATING,
    @ColumnInfo(name = "x_pt")
    val xPt: Float = 0f,
    @ColumnInfo(name = "y_pt")
    val yPt: Float = 0f,
    @ColumnInfo(name = "width_pt")
    val widthPt: Float = 300f,
    @ColumnInfo(name = "height_pt")
    val heightPt: Float = 160f,
    @ColumnInfo(name = "rotation_deg")
    val rotationDeg: Float = 0f,
    @ColumnInfo(name = "z_index")
    val zIndex: Int = 0,
    @ColumnInfo(name = "raw_content")
    val rawContent: String = "",
    @ColumnInfo(name = "is_editing_raw")
    val isEditingRaw: Boolean = false,
    /** Optional origin tag such as "CHATGPT", "GEMINI", or "CLAUDE". */
    @ColumnInfo(name = "source_app")
    val sourceApp: String? = null,
    @ColumnInfo(name = "asset_relative_path")
    val assetRelativePath: String? = null,
    /** Extensible JSON payload for image crop rects, font scaling, or audio bookmarks. */
    @ColumnInfo(name = "metadata_json")
    val metadataJson: String? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = createdAt
)

@Entity(
    tableName = "tags",
    indices = [Index(value = ["name"], unique = true)]
)
data class TagEntity(
    @PrimaryKey
    val id: String = newVaultId(),
    @ColumnInfo(name = "name", collate = ColumnInfo.NOCASE)
    val name: String,
    @ColumnInfo(name = "color_argb")
    val colorArgb: Int,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "note_tag_cross_ref",
    primaryKeys = ["note_id", "tag_id"],
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["note_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = TagEntity::class,
            parentColumns = ["id"],
            childColumns = ["tag_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["tag_id"])]
)
data class NoteTagCrossRef(
    @ColumnInfo(name = "note_id")
    val noteId: String,
    @ColumnInfo(name = "tag_id")
    val tagId: String
)

@Entity(
    tableName = "note_links",
    primaryKeys = ["source_note_id", "target_note_id"],
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["source_note_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["target_note_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["target_note_id"])
    ]
)
data class NoteLinkEntity(
    @ColumnInfo(name = "source_note_id")
    val sourceNoteId: String,
    @ColumnInfo(name = "target_note_id")
    val targetNoteId: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "note_revisions",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["note_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["note_id", "created_at"])
    ]
)
data class NoteRevisionEntity(
    @PrimaryKey
    val id: String = newVaultId(),
    @ColumnInfo(name = "note_id")
    val noteId: String,
    val title: String,
    @ColumnInfo(name = "blocks_snapshot_json")
    val blocksSnapshotJson: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Trilium-style DAG tree placement entity decoupling hierarchy position from [NoteEntity].
 * Multiple [BranchEntity] rows may reference the same [noteId], cloning that note across
 * multiple parent notes while sharing one underlying content body.
 */
@Entity(
    tableName = "branches",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["note_id"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["parent_note_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["note_id"]),
        Index(value = ["parent_note_id", "note_position"]),
        Index(value = ["note_id", "parent_note_id"], unique = true)
    ]
)
data class BranchEntity(
    @PrimaryKey
    @ColumnInfo(name = "branch_id")
    val branchId: String = newVaultId(),
    @ColumnInfo(name = "note_id")
    val noteId: String,
    @ColumnInfo(name = "parent_note_id")
    val parentNoteId: String? = null,
    val prefix: String? = null,
    @ColumnInfo(name = "note_position")
    val notePosition: Int = 0,
    @ColumnInfo(name = "is_expanded")
    val isExpanded: Boolean = true,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = createdAt
)

/**
 * Trilium-style attribute attached to a note: either a `#label` (`key=value` or flag) or a
 * `~relation` (`value` holds the target `noteId`), with optional subtree inheritance.
 */
@Entity(
    tableName = "attributes",
    foreignKeys = [
        ForeignKey(
            entity = NoteEntity::class,
            parentColumns = ["id"],
            childColumns = ["note_id"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["note_id", "position"]),
        Index(value = ["type", "name"]),
        Index(value = ["type", "value"])
    ]
)
data class AttributeEntity(
    @PrimaryKey
    val id: String = newVaultId(),
    @ColumnInfo(name = "note_id")
    val noteId: String,
    val type: AttributeType = AttributeType.LABEL,
    @ColumnInfo(collate = ColumnInfo.NOCASE)
    val name: String,
    val value: String = "",
    @ColumnInfo(name = "is_inheritable")
    val isInheritable: Boolean = false,
    val position: Int = 0,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis()
)
