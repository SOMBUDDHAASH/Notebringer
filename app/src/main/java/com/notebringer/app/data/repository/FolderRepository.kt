package com.notebringer.app.data.repository

import androidx.room.withTransaction
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.dao.FolderDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.entity.FolderEntity
import com.notebringer.app.data.local.entity.newVaultId
import com.notebringer.app.domain.model.FolderTreeBuilder
import com.notebringer.app.domain.model.FolderTreeNode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FolderRepository @Inject constructor(
    private val database: NotebringerDatabase,
    private val folderDao: FolderDao,
    private val noteDao: NoteDao
) {
    fun observeActiveFolderTree(): Flow<List<FolderTreeNode>> =
        folderDao.observeAllActiveFolders().map { FolderTreeBuilder.build(it) }

    fun observeAllActiveFolders(): Flow<List<FolderEntity>> =
        folderDao.observeAllActiveFolders()

    fun observeTrashedFolders(): Flow<List<FolderEntity>> =
        folderDao.observeTrashedFolders()

    suspend fun createFolder(
        name: String,
        parentId: String?,
        colorArgb: Int
    ): FolderEntity {
        val trimmed = name.trim().ifEmpty { "Untitled Folder" }
        val now = System.currentTimeMillis()
        val entity = FolderEntity(
            id = newVaultId(),
            parentId = parentId,
            name = trimmed,
            colorArgb = colorArgb,
            createdAt = now,
            updatedAt = now
        )
        folderDao.upsert(entity)
        return entity
    }

    suspend fun renameFolder(folderId: String, name: String, colorArgb: Int) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        folderDao.rename(folderId, trimmed, colorArgb, System.currentTimeMillis())
    }

    suspend fun moveFolder(folderId: String, newParentId: String?): Boolean {
        if (folderId == newParentId) return false
        val allFolders = folderDao.getAllActiveFolders()
        if (newParentId != null && isDescendant(allFolders, ancestorId = folderId, candidateId = newParentId)) {
            return false
        }
        folderDao.move(folderId, newParentId, System.currentTimeMillis())
        return true
    }

    suspend fun moveFolderToTrash(folderId: String) {
        database.withTransaction {
            val allFolders = folderDao.getAllFolders()
            val subtreeIds = collectSubtreeIds(allFolders, rootId = folderId)
            if (subtreeIds.isEmpty()) return@withTransaction
            val now = System.currentTimeMillis()
            folderDao.moveToTrashBulk(subtreeIds, now)
            noteDao.moveFolderNotesToTrash(subtreeIds, now)
        }
    }

    suspend fun restoreFolderFromTrash(folderId: String) {
        database.withTransaction {
            val allFolders = folderDao.getAllFolders()
            val byId = allFolders.associateBy { it.id }
            val root = byId[folderId] ?: return@withTransaction
            val now = System.currentTimeMillis()

            // Detach to root if parent is missing or still trashed so restored folder stays visible
            val parent = root.parentId?.let { byId[it] }
            if (parent == null || parent.isTrashed) {
                folderDao.moveToRoot(folderId, now)
            }

            val subtreeIds = collectSubtreeIds(allFolders, rootId = folderId)
            if (subtreeIds.isNotEmpty()) {
                folderDao.restoreFromTrashBulk(subtreeIds, now)
                noteDao.restoreFolderNotesFromTrash(subtreeIds, now)
            }
        }
    }

    suspend fun deleteFolderPermanently(folderId: String) {
        folderDao.deletePermanently(folderId)
    }

    private fun collectSubtreeIds(allFolders: List<FolderEntity>, rootId: String): List<String> {
        val exists = allFolders.any { it.id == rootId }
        if (!exists) return emptyList()

        val childrenMap = allFolders.groupBy { it.parentId }
        val collected = mutableListOf<String>()
        val queue = ArrayDeque<String>()
        val visited = HashSet<String>()

        queue.addLast(rootId)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            if (!visited.add(current)) continue
            collected += current
            childrenMap[current].orEmpty().forEach { child ->
                queue.addLast(child.id)
            }
        }
        return collected
    }

    private fun isDescendant(
        allFolders: List<FolderEntity>,
        ancestorId: String,
        candidateId: String
    ): Boolean {
        val byId = allFolders.associateBy { it.id }
        var cursor = byId[candidateId]
        val visited = HashSet<String>()
        while (cursor != null) {
            if (cursor.id == ancestorId) return true
            if (!visited.add(cursor.id)) return false
            cursor = cursor.parentId?.let { byId[it] }
        }
        return false
    }
}
