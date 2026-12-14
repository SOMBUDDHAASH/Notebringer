package com.notebringer.app.data.local.entity

import androidx.room.Embedded
import androidx.room.Junction
import androidx.room.Relation

data class NoteWithTags(
    @Embedded val note: NoteEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(
            value = NoteTagCrossRef::class,
            parentColumn = "note_id",
            entityColumn = "tag_id"
        )
    )
    val tags: List<TagEntity>
)

data class PageWithContent(
    @Embedded val page: PageEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "page_id"
    )
    val strokeLayers: List<StrokeLayerEntity>,
    @Relation(
        parentColumn = "id",
        entityColumn = "page_id"
    )
    val contentBlocks: List<ContentBlockEntity>
)

data class NoteWithPages(
    @Embedded val note: NoteEntity,
    @Relation(
        entity = PageEntity::class,
        parentColumn = "id",
        entityColumn = "note_id"
    )
    val pages: List<PageWithContent>,
    @Relation(
        parentColumn = "id",
        entityColumn = "id",
        associateBy = Junction(
            value = NoteTagCrossRef::class,
            parentColumn = "note_id",
            entityColumn = "tag_id"
        )
    )
    val tags: List<TagEntity>
)
