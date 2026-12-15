package com.notebringer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
import kotlinx.coroutines.flow.Flow

@Dao
interface AttributeDao {

    @Query("SELECT * FROM attributes ORDER BY position ASC, name COLLATE NOCASE ASC")
    fun observeAllAttributes(): Flow<List<AttributeEntity>>

    @Query("SELECT * FROM attributes ORDER BY position ASC, name COLLATE NOCASE ASC")
    suspend fun getAllAttributes(): List<AttributeEntity>

    @Query("SELECT * FROM attributes WHERE note_id = :noteId ORDER BY position ASC, name COLLATE NOCASE ASC")
    fun observeAttributesForNote(noteId: String): Flow<List<AttributeEntity>>

    @Query("SELECT * FROM attributes WHERE note_id = :noteId ORDER BY position ASC, name COLLATE NOCASE ASC")
    suspend fun getAttributesForNote(noteId: String): List<AttributeEntity>

    @Query(
        """
        SELECT * FROM attributes
        WHERE note_id = :noteId AND type = :type AND name = :name
        LIMIT 1
        """
    )
    suspend fun findByTypeAndName(
        noteId: String,
        type: AttributeType,
        name: String
    ): AttributeEntity?

    @Query(
        """
        SELECT * FROM attributes
        WHERE note_id = :noteId AND type = 'RELATION' AND name = :name AND value = :targetNoteId
        LIMIT 1
        """
    )
    suspend fun findRelation(
        noteId: String,
        name: String,
        targetNoteId: String
    ): AttributeEntity?

    @Query("SELECT * FROM attributes WHERE type = 'RELATION' AND value = :targetNoteId")
    suspend fun getIncomingRelations(targetNoteId: String): List<AttributeEntity>

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM attributes WHERE note_id = :noteId")
    suspend fun nextPositionForNote(noteId: String): Int

    @Upsert
    suspend fun upsert(attribute: AttributeEntity)

    @Query("UPDATE attributes SET is_inheritable = :isInheritable WHERE id = :attributeId")
    suspend fun setInheritable(attributeId: String, isInheritable: Boolean)

    @Query("DELETE FROM attributes WHERE id = :attributeId")
    suspend fun deleteById(attributeId: String)
}
