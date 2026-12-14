package com.notebringer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import kotlinx.coroutines.flow.Flow

@Dao
interface PageDao {

    @Upsert
    suspend fun upsert(page: PageEntity)

    @Query("SELECT * FROM pages WHERE id = :pageId")
    suspend fun getById(pageId: String): PageEntity?

    @Query("SELECT * FROM pages WHERE note_id = :noteId ORDER BY page_index ASC")
    fun observePagesForNote(noteId: String): Flow<List<PageEntity>>

    @Query("SELECT * FROM pages WHERE note_id = :noteId ORDER BY page_index ASC")
    suspend fun getPagesForNote(noteId: String): List<PageEntity>

    @Query(
        """
        UPDATE pages
        SET template_override = :templateOverride,
            paper_theme_override = :paperThemeOverride,
            updated_at = :now
        WHERE id = :pageId
        """
    )
    suspend fun updateTemplateAndThemeOverride(
        pageId: String,
        templateOverride: PaperTemplate?,
        paperThemeOverride: PaperTheme?,
        now: Long
    )

    @Query("SELECT COUNT(*) FROM pages WHERE note_id = :noteId")
    suspend fun getPageCount(noteId: String): Int

    @Query(
        """
        UPDATE pages
        SET page_index = page_index + 1, updated_at = :now
        WHERE note_id = :noteId AND page_index >= :fromIndex
        """
    )
    suspend fun shiftPagesDown(noteId: String, fromIndex: Int, now: Long)

    @Query(
        """
        UPDATE pages
        SET page_index = page_index - 1, updated_at = :now
        WHERE note_id = :noteId AND page_index > :removedIndex
        """
    )
    suspend fun shiftPagesUp(noteId: String, removedIndex: Int, now: Long)

    @Query(
        """
        UPDATE pages
        SET page_index = :newIndex, updated_at = :now
        WHERE id = :pageId AND note_id = :noteId
        """
    )
    suspend fun updatePageIndex(pageId: String, noteId: String, newIndex: Int, now: Long)

    @Query("DELETE FROM pages WHERE id = :pageId")
    suspend fun deleteById(pageId: String)

    @Transaction
    suspend fun insertPageAt(page: PageEntity, targetIndex: Int, now: Long = System.currentTimeMillis()) {
        val clampedIndex = targetIndex.coerceIn(0, getPageCount(page.noteId))
        shiftPagesDown(page.noteId, clampedIndex, now)
        upsert(page.copy(pageIndex = clampedIndex, updatedAt = now))
    }

    @Transaction
    suspend fun deletePageAndCompact(pageId: String, now: Long = System.currentTimeMillis()) {
        val target = getById(pageId) ?: return
        deleteById(pageId)
        shiftPagesUp(target.noteId, target.pageIndex, now)
    }

    @Transaction
    suspend fun reorderPages(
        noteId: String,
        orderedPageIds: List<String>,
        now: Long = System.currentTimeMillis()
    ) {
        orderedPageIds.forEachIndexed { index, pageId ->
            updatePageIndex(pageId = pageId, noteId = noteId, newIndex = index, now = now)
        }
    }
}
