package com.notebringer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.notebringer.app.data.local.entity.BranchEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BranchDao {

    @Upsert
    suspend fun upsert(branch: BranchEntity)

    @Query(
        """
        SELECT branches.* FROM branches
        INNER JOIN notes ON branches.note_id = notes.id
        WHERE notes.is_trashed = 0
        ORDER BY branches.note_position ASC, branches.created_at ASC
        """
    )
    fun observeAllActiveBranches(): Flow<List<BranchEntity>>

    @Query(
        """
        SELECT branches.* FROM branches
        INNER JOIN notes ON branches.note_id = notes.id
        WHERE notes.is_trashed = 0
        ORDER BY branches.note_position ASC, branches.created_at ASC
        """
    )
    suspend fun getAllActiveBranches(): List<BranchEntity>

    @Query("SELECT * FROM branches ORDER BY note_position ASC, created_at ASC")
    suspend fun getAllBranches(): List<BranchEntity>

    @Query("SELECT * FROM branches WHERE branch_id = :branchId LIMIT 1")
    suspend fun getById(branchId: String): BranchEntity?

    @Query("SELECT * FROM branches WHERE note_id = :noteId ORDER BY created_at ASC")
    suspend fun getBranchesForNote(noteId: String): List<BranchEntity>

    @Query("SELECT * FROM branches WHERE note_id = :noteId ORDER BY created_at ASC")
    fun observeBranchesForNote(noteId: String): Flow<List<BranchEntity>>

    @Query("SELECT * FROM branches WHERE note_id = :noteId AND parent_note_id IS NULL LIMIT 1")
    suspend fun findRootBranch(noteId: String): BranchEntity?

    @Query("SELECT * FROM branches WHERE note_id = :noteId AND parent_note_id = :parentNoteId LIMIT 1")
    suspend fun findBranch(noteId: String, parentNoteId: String): BranchEntity?

    @Query("SELECT * FROM branches WHERE parent_note_id = :parentNoteId ORDER BY note_position ASC, created_at ASC")
    suspend fun getChildBranches(parentNoteId: String): List<BranchEntity>

    @Query("SELECT COALESCE(MAX(note_position), -1) + 1 FROM branches WHERE parent_note_id IS NULL")
    suspend fun nextRootPosition(): Int

    @Query("SELECT COALESCE(MAX(note_position), -1) + 1 FROM branches WHERE parent_note_id = :parentNoteId")
    suspend fun nextChildPosition(parentNoteId: String): Int

    @Query("UPDATE branches SET is_expanded = :expanded, updated_at = :now WHERE branch_id = :branchId")
    suspend fun setExpanded(branchId: String, expanded: Boolean, now: Long)

    @Query("UPDATE branches SET parent_note_id = :newParentNoteId, note_position = :newPosition, updated_at = :now WHERE branch_id = :branchId")
    suspend fun moveBranch(branchId: String, newParentNoteId: String?, newPosition: Int, now: Long)

    @Query("UPDATE branches SET prefix = :prefix, updated_at = :now WHERE branch_id = :branchId")
    suspend fun updatePrefix(branchId: String, prefix: String?, now: Long)

    @Query("DELETE FROM branches WHERE branch_id = :branchId")
    suspend fun deleteBranch(branchId: String)

    @Query("DELETE FROM branches WHERE note_id = :noteId")
    suspend fun deleteAllBranchesForNote(noteId: String)
}
