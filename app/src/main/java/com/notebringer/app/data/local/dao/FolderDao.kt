package com.notebringer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.notebringer.app.data.local.entity.FolderEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface FolderDao {

    @Upsert
    suspend fun upsert(folder: FolderEntity)

    @Query("SELECT * FROM folders WHERE id = :folderId")
    suspend fun getById(folderId: String): FolderEntity?

    @Query("SELECT * FROM folders WHERE is_trashed = 0 ORDER BY sort_order ASC, name COLLATE NOCASE ASC")
    fun observeAllActiveFolders(): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE is_trashed = 0 ORDER BY sort_order ASC, name COLLATE NOCASE ASC")
    suspend fun getAllActiveFolders(): List<FolderEntity>

    @Query("SELECT * FROM folders ORDER BY sort_order ASC, name COLLATE NOCASE ASC")
    suspend fun getAllFolders(): List<FolderEntity>

    @Query(
        """
        SELECT * FROM folders
        WHERE parent_id IS NULL AND is_trashed = 0
        ORDER BY sort_order ASC, name COLLATE NOCASE ASC
        """
    )
    fun observeRootFolders(): Flow<List<FolderEntity>>

    @Query(
        """
        SELECT * FROM folders
        WHERE parent_id = :parentId AND is_trashed = 0
        ORDER BY sort_order ASC, name COLLATE NOCASE ASC
        """
    )
    fun observeChildFolders(parentId: String): Flow<List<FolderEntity>>

    @Query("SELECT * FROM folders WHERE is_trashed = 1 ORDER BY trashed_at DESC")
    fun observeTrashedFolders(): Flow<List<FolderEntity>>

    @Query("UPDATE folders SET name = :name, color_argb = :colorArgb, updated_at = :now WHERE id = :folderId")
    suspend fun rename(folderId: String, name: String, colorArgb: Int, now: Long)

    @Query("UPDATE folders SET parent_id = :newParentId, updated_at = :now WHERE id = :folderId")
    suspend fun move(folderId: String, newParentId: String?, now: Long)

    @Query("UPDATE folders SET is_trashed = 1, trashed_at = :now, updated_at = :now WHERE id IN (:folderIds)")
    suspend fun moveToTrashBulk(folderIds: List<String>, now: Long)

    @Query("UPDATE folders SET is_trashed = 0, trashed_at = NULL, updated_at = :now WHERE id IN (:folderIds)")
    suspend fun restoreFromTrashBulk(folderIds: List<String>, now: Long)

    @Query("UPDATE folders SET parent_id = NULL, updated_at = :now WHERE id = :folderId")
    suspend fun moveToRoot(folderId: String, now: Long)

    @Query("DELETE FROM folders WHERE id = :folderId")
    suspend fun deletePermanently(folderId: String)

    @Query("DELETE FROM folders WHERE is_trashed = 1")
    suspend fun emptyTrashedFolders()
}
