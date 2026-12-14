package com.notebringer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.notebringer.app.data.local.entity.NoteAttributeEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteAttributeDao {

    @Query("SELECT * FROM note_attributes WHERE note_id = :noteId ORDER BY attr_key COLLATE NOCASE ASC")
    fun observeAttributesForNote(noteId: String): Flow<List<NoteAttributeEntity>>

    @Query("SELECT * FROM note_attributes WHERE note_id = :noteId ORDER BY attr_key COLLATE NOCASE ASC")
    suspend fun getAttributesForNote(noteId: String): List<NoteAttributeEntity>

    @Query("SELECT * FROM note_attributes WHERE note_id = :noteId AND attr_key = :attrKey LIMIT 1")
    suspend fun findByKey(noteId: String, attrKey: String): NoteAttributeEntity?

    @Upsert
    suspend fun upsert(attribute: NoteAttributeEntity)

    @Query("DELETE FROM note_attributes WHERE id = :attributeId")
    suspend fun deleteById(attributeId: String)
}
