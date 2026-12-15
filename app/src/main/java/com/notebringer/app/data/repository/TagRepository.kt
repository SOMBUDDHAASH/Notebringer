package com.notebringer.app.data.repository

import androidx.room.withTransaction
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.dao.AttributeDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.TagDao
import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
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
    private val attributeDao: AttributeDao,
    private val noteDao: NoteDao,
    private val tagsCacheSyncHelper: TagsCacheSyncHelper
) {
    fun observeAllTags(): Flow<List<TagEntity>> = tagDao.observeAllTags()

    fun observeAttributesForNote(noteId: String): Flow<List<AttributeEntity>> =
        attributeDao.observeAttributesForNote(noteId)

    fun observeAllAttributes(): Flow<List<AttributeEntity>> =
        attributeDao.observeAllAttributes()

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
            tagsCacheSyncHelper.syncSubtree(noteId)
        }
    }

    suspend fun detachTagFromNote(noteId: String, tagId: String) {
        database.withTransaction {
            tagDao.detachTag(noteId = noteId, tagId = tagId)
            tagsCacheSyncHelper.syncSubtree(noteId)
        }
    }

    suspend fun deleteTag(tagId: String) {
        database.withTransaction {
            val affectedNoteIds = tagDao.getNoteIdsForTag(tagId)
            tagDao.deleteById(tagId)
            affectedNoteIds.forEach { tagsCacheSyncHelper.syncSubtree(it) }
        }
    }

    suspend fun upsertLabelAttribute(
        noteId: String,
        rawName: String,
        rawValue: String,
        isInheritable: Boolean
    ): Boolean {
        val cleanName = rawName.trim().removePrefix("#").removePrefix("~").trim()
        val cleanValue = rawValue.trim()
        if (cleanName.isEmpty()) return false

        database.withTransaction {
            val existing = attributeDao.findByTypeAndName(noteId, AttributeType.LABEL, cleanName)
            val entity = if (existing != null) {
                existing.copy(
                    name = cleanName,
                    value = cleanValue,
                    isInheritable = isInheritable
                )
            } else {
                AttributeEntity(
                    id = newVaultId(),
                    noteId = noteId,
                    type = AttributeType.LABEL,
                    name = cleanName,
                    value = cleanValue,
                    isInheritable = isInheritable,
                    position = attributeDao.nextPositionForNote(noteId),
                    createdAt = System.currentTimeMillis()
                )
            }
            attributeDao.upsert(entity)
            noteDao.touchUpdatedAt(noteId, System.currentTimeMillis())
            tagsCacheSyncHelper.syncSubtree(noteId)
        }
        return true
    }

    suspend fun addRelationAttribute(
        noteId: String,
        rawRelationName: String,
        targetNoteId: String,
        isInheritable: Boolean
    ): Boolean {
        val cleanName = rawRelationName.trim().removePrefix("~").removePrefix("#").trim()
        if (cleanName.isEmpty() || targetNoteId.isBlank() || targetNoteId == noteId) return false
        val target = noteDao.getById(targetNoteId) ?: return false
        if (target.isTrashed) return false

        database.withTransaction {
            val existing = attributeDao.findRelation(noteId, cleanName, targetNoteId)
            val entity = if (existing != null) {
                existing.copy(isInheritable = isInheritable)
            } else {
                AttributeEntity(
                    id = newVaultId(),
                    noteId = noteId,
                    type = AttributeType.RELATION,
                    name = cleanName,
                    value = targetNoteId,
                    isInheritable = isInheritable,
                    position = attributeDao.nextPositionForNote(noteId),
                    createdAt = System.currentTimeMillis()
                )
            }
            attributeDao.upsert(entity)
            noteDao.touchUpdatedAt(noteId, System.currentTimeMillis())
            tagsCacheSyncHelper.syncSubtree(noteId)
        }
        return true
    }

    suspend fun setAttributeInheritable(
        noteId: String,
        attributeId: String,
        isInheritable: Boolean
    ) {
        database.withTransaction {
            attributeDao.setInheritable(attributeId, isInheritable)
            noteDao.touchUpdatedAt(noteId, System.currentTimeMillis())
            tagsCacheSyncHelper.syncSubtree(noteId)
        }
    }

    suspend fun deleteAttribute(noteId: String, attributeId: String) {
        database.withTransaction {
            attributeDao.deleteById(attributeId)
            noteDao.touchUpdatedAt(noteId, System.currentTimeMillis())
            tagsCacheSyncHelper.syncSubtree(noteId)
        }
    }

    /** Backwards-compatible wrapper updating a non-inheritable label attribute. */
    suspend fun upsertNoteAttribute(noteId: String, rawKey: String, rawValue: String): Boolean =
        upsertLabelAttribute(noteId, rawKey, rawValue, isInheritable = false)
}
