package com.notebringer.app.data.repository

import androidx.room.withTransaction
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.TagDao
import com.notebringer.app.data.local.entity.NoteTagCrossRef
import com.notebringer.app.data.local.entity.TagEntity
import com.notebringer.app.data.local.entity.newVaultId
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TagRepository @Inject constructor(
    private val database: NotebringerDatabase,
    private val tagDao: TagDao,
    private val noteDao: NoteDao
) {
    fun observeAllTags(): Flow<List<TagEntity>> = tagDao.observeAllTags()

    suspend fun createOrGetTag(name: String, colorArgb: Int): TagEntity? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        val existing = tagDao.getByName(trimmed)
        if (existing != null) return existing
        val created = TagEntity(
            id = newVaultId(),
            name = trimmed,
            colorArgb = colorArgb
        )
        tagDao.upsert(created)
        return created
    }

    suspend fun attachTagToNote(noteId: String, tagId: String) {
        database.withTransaction {
            tagDao.attachTag(NoteTagCrossRef(noteId = noteId, tagId = tagId))
            syncNoteTagsCache(noteId)
        }
    }

    suspend fun detachTagFromNote(noteId: String, tagId: String) {
        database.withTransaction {
            tagDao.detachTag(noteId = noteId, tagId = tagId)
            syncNoteTagsCache(noteId)
        }
    }

    suspend fun deleteTag(tagId: String) {
        database.withTransaction {
            val affectedNoteIds = tagDao.getNoteIdsForTag(tagId)
            tagDao.deleteById(tagId)
            affectedNoteIds.forEach { syncNoteTagsCache(it) }
        }
    }

    private suspend fun syncNoteTagsCache(noteId: String) {
        val names = tagDao.getTagNamesForNote(noteId)
        noteDao.updateTagsCache(noteId, names.joinToString(" "))
    }
}
