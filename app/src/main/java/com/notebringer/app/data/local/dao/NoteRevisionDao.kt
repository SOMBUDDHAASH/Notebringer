package com.notebringer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.notebringer.app.data.local.entity.NoteRevisionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteRevisionDao {

    @Query("SELECT * FROM note_revisions WHERE note_id = :noteId ORDER BY created_at DESC")
    fun observeRevisionsForNote(noteId: String): Flow<List<NoteRevisionEntity>>

    @Query("SELECT * FROM note_revisions WHERE note_id = :noteId ORDER BY created_at DESC LIMIT 1")
    suspend fun getLatestRevision(noteId: String): NoteRevisionEntity?

    @Query("SELECT * FROM note_revisions WHERE id = :revisionId LIMIT 1")
    suspend fun getById(revisionId: String): NoteRevisionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(revision: NoteRevisionEntity)

    @Query(
        """
        DELETE FROM note_revisions
        WHERE note_id = :noteId
          AND id NOT IN (
              SELECT id FROM note_revisions
              WHERE note_id = :noteId
              ORDER BY created_at DESC
              LIMIT :keepLimit
          )
        """
    )
    suspend fun pruneOldRevisions(noteId: String, keepLimit: Int)
}
