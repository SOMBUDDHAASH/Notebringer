package com.notebringer.app.data.repository

import androidx.room.withTransaction
import com.notebringer.app.data.backup.VaultMutationCoordinator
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
    private val tagsCacheSyncHelper: TagsCacheSyncHelper,
    private val vaultMutationCoordinator: VaultMutationCoordinator
) {
    fun observeAllTags(): Flow<List<TagEntity>> = tagDao.observeAllTags()

    fun observeAttributesForNote(noteId: String): Flow<List<AttributeEntity>> =
        attributeDao.observeAttributesForNote(noteId)

    fun observeAllAttributes(): Flow<List<AttributeEntity>> =
        attributeDao.observeAllAttributes()

    suspend fun createOrGetTag(name: String, colorArgb: Int): TagEntity? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        return vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                val existing = tagDao.getByName(trimmed)
                if (existing != null) return@withTransaction existing
                val created = TagEntity(
                    id = newVaultId(),
                    name = trimmed,
                    colorArgb = colorArgb
                )
                tagDao.upsert(created)
                created
            }
        }
    }

    suspend fun attachTagToNote(noteId: String, tagId: String) {
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                tagDao.attachTag(NoteTagCrossRef(noteId = noteId, tagId = tagId))
                tagsCacheSyncHelper.syncSubtree(noteId)
            }
        }
    }

    suspend fun detachTagFromNote(noteId: String, tagId: String) {
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                tagDao.detachTag(noteId = noteId, tagId = tagId)
                tagsCacheSyncHelper.syncSubtree(noteId)
            }
        }
    }

    suspend fun deleteTag(tagId: String) {
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                val affectedNoteIds = tagDao.getNoteIdsForTag(tagId)
                tagDao.deleteById(tagId)
                affectedNoteIds.forEach { tagsCacheSyncHelper.syncSubtree(it) }
            }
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

        return vaultMutationCoordinator.withVaultWriteLock {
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
            true
            }
        }
    }

    suspend fun addRelationAttribute(
        noteId: String,
        rawRelationName: String,
        targetNoteId: String,
        isInheritable: Boolean
    ): Boolean {
        val cleanName = rawRelationName.trim().removePrefix("~").removePrefix("#").trim()
        if (cleanName.isEmpty() || targetNoteId.isBlank() || targetNoteId == noteId) return false

        return vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
            val target = noteDao.getById(targetNoteId) ?: return@withTransaction false
            if (target.isTrashed) return@withTransaction false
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
            true
            }
        }
    }

    suspend fun setAttributeInheritable(
        noteId: String,
        attributeId: String,
        isInheritable: Boolean
    ) {
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                attributeDao.setInheritable(attributeId, isInheritable)
                noteDao.touchUpdatedAt(noteId, System.currentTimeMillis())
                tagsCacheSyncHelper.syncSubtree(noteId)
            }
        }
    }

    suspend fun deleteAttribute(noteId: String, attributeId: String) {
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                attributeDao.deleteById(attributeId)
                noteDao.touchUpdatedAt(noteId, System.currentTimeMillis())
                tagsCacheSyncHelper.syncSubtree(noteId)
            }
        }
    }

    suspend fun deleteLabelByName(noteId: String, rawName: String) {
        val cleanName = rawName.trim().removePrefix("#").removePrefix("~").trim()
        if (cleanName.isEmpty()) return
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                val existing = attributeDao.findByTypeAndName(noteId, AttributeType.LABEL, cleanName)
                if (existing != null) {
                    attributeDao.deleteById(existing.id)
                    noteDao.touchUpdatedAt(noteId, System.currentTimeMillis())
                    tagsCacheSyncHelper.syncSubtree(noteId)
                }
            }
        }
    }

    /** Backwards-compatible wrapper updating a non-inheritable label attribute. */
    suspend fun upsertNoteAttribute(noteId: String, rawKey: String, rawValue: String): Boolean =
        upsertLabelAttribute(noteId, rawKey, rawValue, isInheritable = false)
}
