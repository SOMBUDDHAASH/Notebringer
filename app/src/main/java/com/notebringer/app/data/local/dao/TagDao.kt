package com.notebringer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import com.notebringer.app.data.local.entity.NoteTagCrossRef
import com.notebringer.app.data.local.entity.TagEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface TagDao {

    @Upsert
    suspend fun upsert(tag: TagEntity)

    @Query("SELECT * FROM tags WHERE name = :name LIMIT 1")
    suspend fun getByName(name: String): TagEntity?

    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE ASC")
    fun observeAllTags(): Flow<List<TagEntity>>

    @Query(
        """
        SELECT tags.name FROM tags
        INNER JOIN note_tag_cross_ref ON tags.id = note_tag_cross_ref.tag_id
        WHERE note_tag_cross_ref.note_id = :noteId
        ORDER BY tags.name COLLATE NOCASE ASC
        """
    )
    suspend fun getTagNamesForNote(noteId: String): List<String>

    @Query("SELECT note_id FROM note_tag_cross_ref WHERE tag_id = :tagId")
    suspend fun getNoteIdsForTag(tagId: String): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun attachTag(crossRef: NoteTagCrossRef)

    @Query("DELETE FROM note_tag_cross_ref WHERE note_id = :noteId AND tag_id = :tagId")
    suspend fun detachTag(noteId: String, tagId: String)

    @Query("DELETE FROM tags WHERE id = :tagId")
    suspend fun deleteById(tagId: String)
}
