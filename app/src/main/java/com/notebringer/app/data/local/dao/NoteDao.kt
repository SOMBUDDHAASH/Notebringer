package com.notebringer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteWithPages
import com.notebringer.app.data.local.entity.NoteWithTags
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PageSize
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import kotlinx.coroutines.flow.Flow

@Dao
interface NoteDao {

    @Upsert
    suspend fun upsert(note: NoteEntity)

    @Query("SELECT * FROM notes WHERE id = :noteId")
    suspend fun getById(noteId: String): NoteEntity?

    @Transaction
    @Query("SELECT * FROM notes WHERE id = :noteId")
    fun observeNoteWithPages(noteId: String): Flow<NoteWithPages?>

    @Transaction
    @Query(
        """
        SELECT * FROM notes
        WHERE is_trashed = 0 AND is_folder = 0
        ORDER BY is_pinned DESC, updated_at DESC
        """
    )
    fun observeAllActiveNotes(): Flow<List<NoteWithTags>>

    @Transaction
    @Query(
        """
        SELECT * FROM notes
        WHERE is_trashed = 0 AND is_locked = 0 AND is_folder = 0
        ORDER BY is_pinned DESC, updated_at DESC
        """
    )
    fun observeAllActiveUnlockedNotes(): Flow<List<NoteWithTags>>

    @Query("SELECT * FROM notes")
    suspend fun getAllNotes(): List<NoteEntity>

    @Transaction
    @Query(
        """
        SELECT DISTINCT notes.* FROM notes
        LEFT JOIN branches ON notes.id = branches.note_id
        WHERE notes.is_trashed = 0
          AND notes.is_folder = 0
          AND (
              (:folderId IS NULL AND (branches.parent_note_id IS NULL OR branches.branch_id IS NULL))
              OR (:folderId IS NOT NULL AND branches.parent_note_id = :folderId)
          )
        ORDER BY notes.is_pinned DESC, branches.note_position ASC, notes.updated_at DESC
        """
    )
    fun observeNotesInFolder(folderId: String?): Flow<List<NoteWithTags>>

    @Transaction
    @Query(
        """
        SELECT DISTINCT notes.* FROM notes
        INNER JOIN branches ON notes.id = branches.note_id
        WHERE branches.parent_note_id = :parentNoteId
          AND notes.is_trashed = 0
        ORDER BY notes.is_pinned DESC, branches.note_position ASC, notes.updated_at DESC
        """
    )
    fun observeDirectBranchChildNotes(parentNoteId: String): Flow<List<NoteWithTags>>

    @Transaction
    @Query(
        """
        SELECT * FROM notes
        WHERE is_trashed = 0 AND is_favorite = 1 AND is_folder = 0
        ORDER BY is_pinned DESC, updated_at DESC
        """
    )
    fun observeFavoriteNotes(): Flow<List<NoteWithTags>>

    @Transaction
    @Query("SELECT * FROM notes WHERE is_trashed = 1 AND is_folder = 0 ORDER BY trashed_at DESC")
    fun observeTrashedNotes(): Flow<List<NoteWithTags>>

    @Transaction
    @Query(
        """
        SELECT notes.* FROM notes
        INNER JOIN note_tag_cross_ref ON notes.id = note_tag_cross_ref.note_id
        WHERE note_tag_cross_ref.tag_id = :tagId AND notes.is_trashed = 0 AND notes.is_folder = 0
        ORDER BY notes.is_pinned DESC, notes.updated_at DESC
        """
    )
    fun observeNotesByTag(tagId: String): Flow<List<NoteWithTags>>

    @Transaction
    @Query(
        """
        SELECT notes.* FROM notes
        JOIN notes_fts ON notes.rowid = notes_fts.rowid
        WHERE notes_fts MATCH :sanitizedFtsQuery
          AND notes.is_trashed = 0
          AND notes.is_locked = 0
          AND notes.is_folder = 0
        ORDER BY notes.is_pinned DESC, notes.updated_at DESC
        """
    )
    fun searchUnlockedNotes(sanitizedFtsQuery: String): Flow<List<NoteWithTags>>

    @Query("UPDATE notes SET title = :title, updated_at = :now WHERE id = :noteId")
    suspend fun rename(noteId: String, title: String, now: Long)

    @Query("UPDATE notes SET page_mode = :pageMode, updated_at = :now WHERE id = :noteId")
    suspend fun updatePageMode(noteId: String, pageMode: PageMode, now: Long)

    @Query(
        """
        UPDATE notes
        SET default_page_size = :pageSize,
            default_template = :template,
            paper_theme = :paperTheme,
            updated_at = :now
        WHERE id = :noteId
        """
    )
    suspend fun updateDefaults(
        noteId: String,
        pageSize: PageSize,
        template: PaperTemplate,
        paperTheme: PaperTheme,
        now: Long
    )

    @Query("UPDATE notes SET thumbnail_relative_path = :relativePath, updated_at = :now WHERE id = :noteId")
    suspend fun updateThumbnailPath(noteId: String, relativePath: String?, now: Long)

    @Query("UPDATE notes SET updated_at = :now WHERE id = :noteId")
    suspend fun touchUpdatedAt(noteId: String, now: Long)

    @Query("UPDATE notes SET folder_id = :folderId, updated_at = :now WHERE id = :noteId")
    suspend fun moveToFolder(noteId: String, folderId: String?, now: Long)

    @Query("UPDATE notes SET folder_id = NULL, updated_at = :now WHERE id = :noteId")
    suspend fun detachFromFolder(noteId: String, now: Long)

    @Query("UPDATE notes SET is_pinned = :isPinned, updated_at = :now WHERE id = :noteId")
    suspend fun setPinned(noteId: String, isPinned: Boolean, now: Long)

    @Query("UPDATE notes SET is_favorite = :isFavorite, updated_at = :now WHERE id = :noteId")
    suspend fun setFavorite(noteId: String, isFavorite: Boolean, now: Long)

    @Query("UPDATE notes SET is_locked = :isLocked, updated_at = :now WHERE id = :noteId")
    suspend fun setLocked(noteId: String, isLocked: Boolean, now: Long)

    @Query("UPDATE notes SET plain_text_cache = :plainText, updated_at = :now WHERE id = :noteId")
    suspend fun updatePlainTextCache(noteId: String, plainText: String, now: Long)

    @Query("UPDATE notes SET tags_cache = :tagsCache WHERE id = :noteId")
    suspend fun updateTagsCache(noteId: String, tagsCache: String)

    @Query("UPDATE notes SET is_trashed = 1, trashed_at = :now, updated_at = :now WHERE id = :noteId")
    suspend fun moveToTrash(noteId: String, now: Long)

    @Query(
        """
        UPDATE notes SET is_trashed = 1, trashed_at = :now, updated_at = :now
        WHERE folder_id IN (:folderIds) AND is_trashed = 0
        """
    )
    suspend fun moveFolderNotesToTrash(folderIds: List<String>, now: Long)

    @Query("UPDATE notes SET is_trashed = 0, trashed_at = NULL, updated_at = :now WHERE id = :noteId")
    suspend fun restoreFromTrash(noteId: String, now: Long)

    @Query(
        """
        UPDATE notes SET is_trashed = 0, trashed_at = NULL, updated_at = :now
        WHERE folder_id IN (:folderIds) AND is_trashed = 1
        """
    )
    suspend fun restoreFolderNotesFromTrash(folderIds: List<String>, now: Long)

    @Query("SELECT id FROM notes WHERE is_trashed = 1")
    suspend fun getTrashedNoteIds(): List<String>

    @Query("SELECT id FROM notes WHERE folder_id = :folderId")
    suspend fun getNoteIdsInFolder(folderId: String): List<String>

    @Query("DELETE FROM notes WHERE id = :noteId")
    suspend fun deletePermanently(noteId: String)

    @Query("DELETE FROM notes WHERE is_trashed = 1")
    suspend fun emptyTrash()

    @Transaction
    @Query(
        """
        SELECT DISTINCT notes.* FROM notes
        INNER JOIN branches ON notes.id = branches.note_id
        WHERE branches.parent_note_id = :parentNoteId AND notes.is_trashed = 0
        ORDER BY notes.is_pinned DESC, branches.note_position ASC, notes.updated_at DESC
        """
    )
    fun observeChildNotes(parentNoteId: String): Flow<List<NoteEntity>>

    @Query(
        """
        SELECT * FROM notes
        WHERE is_trashed = 0
        ORDER BY is_pinned DESC, title COLLATE NOCASE ASC
        """
    )
    fun observeActiveNoteHierarchy(): Flow<List<NoteEntity>>

    @Query("SELECT * FROM notes WHERE is_trashed = 0 ORDER BY updated_at DESC")
    suspend fun getAllActiveNotes(): List<NoteEntity>

    @Query(
        """
        SELECT * FROM notes
        WHERE is_trashed = 0 AND LOWER(TRIM(title)) = LOWER(TRIM(:title))
        ORDER BY updated_at DESC
        LIMIT 1
        """
    )
    suspend fun findActiveNoteByTitle(title: String): NoteEntity?

    @Query("UPDATE notes SET is_trashed = 1, trashed_at = :now, updated_at = :now WHERE id IN (:noteIds)")
    suspend fun moveToTrashBulk(noteIds: List<String>, now: Long)

    @Query("UPDATE notes SET is_trashed = 0, trashed_at = NULL, updated_at = :now WHERE id IN (:noteIds)")
    suspend fun restoreFromTrashBulk(noteIds: List<String>, now: Long)

    @Query("UPDATE notes SET parent_note_id = :parentNoteId, updated_at = :now WHERE id = :noteId")
    suspend fun setParentNote(noteId: String, parentNoteId: String?, now: Long)
}
