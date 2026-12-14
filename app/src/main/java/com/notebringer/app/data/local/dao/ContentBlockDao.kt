package com.notebringer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.notebringer.app.data.local.entity.ContentBlockEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ContentBlockDao {

    @Upsert
    suspend fun upsert(block: ContentBlockEntity)

    @Query("SELECT * FROM content_blocks WHERE page_id = :pageId ORDER BY z_index ASC")
    fun observeBlocksForPage(pageId: String): Flow<List<ContentBlockEntity>>

    @Query("SELECT * FROM content_blocks WHERE note_id = :noteId ORDER BY page_id ASC, z_index ASC")
    suspend fun getAllBlocksForNote(noteId: String): List<ContentBlockEntity>

    @Query("SELECT raw_content FROM content_blocks WHERE note_id = :noteId AND raw_content != ''")
    suspend fun getAllRawTextForNote(noteId: String): List<String>

    @Query("DELETE FROM content_blocks WHERE id = :blockId")
    suspend fun deleteById(blockId: String)

    @Query("DELETE FROM content_blocks WHERE note_id = :noteId AND type IN ('AI_MARKDOWN', 'TEXT_BOX')")
    suspend fun deleteTextAndMarkdownBlocksForNote(noteId: String)
}
