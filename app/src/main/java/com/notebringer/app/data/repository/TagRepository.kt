package com.notebringer.app.data.repository

import androidx.room.withTransaction
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.dao.NoteAttributeDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.TagDao
import com.notebringer.app.data.local.entity.NoteAttributeEntity
import com.notebringer.app.data.local.entity.NoteTagCrossRef
import com.notebringer.app.data.local.entity.TagEntity
import com.notebringer.app.data.local.entity.newVaultId
import com.notebringer.app.data.local.util.TagsCacheBuilder
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TagRepository @Inject constructor(
    private val database: NotebringerDatabase,
    private val tagDao: TagDao,
    private val noteAttributeDao: NoteAttributeDao,
    private val noteDao: NoteDao
) {
    fun observeAllTags(): Flow<List<TagEntity>> = tagDao.observeAllTags()

    fun observeAttributesForNote(noteId: String): Flow<List<NoteAttributeEntity>> =
        noteAttributeDao.observeAttributesForNote(noteId)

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

    suspend fun upsertNoteAttribute(noteId: String, rawKey: String, rawValue: String): Boolean {
        val key = rawKey.trim()
        val value = rawValue.trim()
        if (key.isEmpty() || value.isEmpty()) return false

        database.withTransaction {
            val existing = noteAttributeDao.findByKey(noteId, key)
            val entity = if (existing != null) {
                existing.copy(attrKey = key, attrValue = value)
            } else {
                NoteAttributeEntity(
                    id = newVaultId(),
                    noteId = noteId,
                    attrKey = key,
                    attrValue = value,
                    createdAt = System.currentTimeMillis()
                )
            }
            noteAttributeDao.upsert(entity)
            syncNoteTagsCache(noteId)
        }
        return true
    }

    suspend fun deleteNoteAttribute(noteId: String, attributeId: String) {
        database.withTransaction {
            noteAttributeDao.deleteById(attributeId)
            syncNoteTagsCache(noteId)
        }
    }

    private suspend fun syncNoteTagsCache(noteId: String) {
        val tagNames = tagDao.getTagNamesForNote(noteId)
        val attributes = noteAttributeDao.getAttributesForNote(noteId)
        noteDao.updateTagsCache(noteId, TagsCacheBuilder.build(tagNames, attributes))
    }
}
