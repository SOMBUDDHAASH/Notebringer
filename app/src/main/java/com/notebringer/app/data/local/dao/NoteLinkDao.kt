package com.notebringer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteLinkEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteLinkDao {

    @Query("DELETE FROM note_links WHERE source_note_id = :sourceNoteId")
    suspend fun deleteOutgoingLinks(sourceNoteId: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertLinks(links: List<NoteLinkEntity>)

    @Query(
        """
        SELECT notes.* FROM notes
        INNER JOIN note_links ON notes.id = note_links.source_note_id
        WHERE note_links.target_note_id = :targetNoteId AND notes.is_trashed = 0
        ORDER BY notes.updated_at DESC
        """
    )
    fun observeBacklinks(targetNoteId: String): Flow<List<NoteEntity>>

    @Query("SELECT target_note_id FROM note_links WHERE source_note_id = :sourceNoteId")
    suspend fun getOutgoingTargetIds(sourceNoteId: String): List<String>
}
