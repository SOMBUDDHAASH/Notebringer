package com.notebringer.app.data.repository

import androidx.room.withTransaction
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.dao.BranchDao
import com.notebringer.app.data.local.dao.FolderDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.FolderEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.newVaultId
import com.notebringer.app.domain.model.BranchTreeBuilder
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
    private val noteDao: NoteDao,
    private val branchDao: BranchDao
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
        val id = newVaultId()
        val entity = FolderEntity(
            id = id,
            parentId = parentId,
            name = trimmed,
            colorArgb = colorArgb,
            createdAt = now,
            updatedAt = now
        )
        database.withTransaction {
            val existingParentInFolders = parentId?.let { folderDao.getById(it) }
            if (existingParentInFolders != null || parentId == null) {
                folderDao.upsert(entity)
            }
            val pos = if (parentId == null) branchDao.nextRootPosition() else branchDao.nextChildPosition(parentId)
            val mirroredNote = NoteEntity(
                id = id,
                folderId = null,
                parentNoteId = parentId,
                isFolder = true,
                title = trimmed,
                createdAt = now,
                updatedAt = now
            )
            noteDao.upsert(mirroredNote)
            branchDao.upsert(
                BranchEntity(
                    branchId = "br_$id",
                    noteId = id,
                    parentNoteId = parentId,
                    notePosition = pos,
                    isExpanded = true,
                    createdAt = now,
                    updatedAt = now
                )
            )
        }
        return entity
    }

    suspend fun renameFolder(folderId: String, name: String, colorArgb: Int) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val now = System.currentTimeMillis()
        database.withTransaction {
            folderDao.rename(folderId, trimmed, colorArgb, now)
            noteDao.rename(folderId, trimmed, now)
        }
    }

    suspend fun moveFolder(folderId: String, newParentId: String?): Boolean {
        if (folderId == newParentId) return false
        val allFolders = folderDao.getAllActiveFolders()
        if (newParentId != null && isDescendant(allFolders, ancestorId = folderId, candidateId = newParentId)) {
            return false
        }
        val allBranches = branchDao.getAllActiveBranches()
        if (BranchTreeBuilder.wouldCreateCycle(folderId, newParentId, allBranches)) {
            return false
        }
        val now = System.currentTimeMillis()
        database.withTransaction {
            folderDao.move(folderId, newParentId, now)
            noteDao.setParentNote(folderId, newParentId, now)
            val existingBranch = branchDao.getBranchesForNote(folderId).firstOrNull()
            val pos = if (newParentId == null) branchDao.nextRootPosition() else branchDao.nextChildPosition(newParentId)
            if (existingBranch != null) {
                branchDao.moveBranch(existingBranch.branchId, newParentId, pos, now)
            } else {
                branchDao.upsert(
                    BranchEntity(
                        branchId = "br_$folderId",
                        noteId = folderId,
                        parentNoteId = newParentId,
                        notePosition = pos,
                        createdAt = now,
                        updatedAt = now
                    )
                )
            }
        }
        return true
    }

    suspend fun moveFolderToTrash(folderId: String) {
        database.withTransaction {
            val allFolders = folderDao.getAllFolders()
            val subtreeIds = collectSubtreeIds(allFolders, rootId = folderId)
            if (subtreeIds.isEmpty()) return@withTransaction
            val now = System.currentTimeMillis()
            folderDao.moveToTrashBulk(subtreeIds, now)
            noteDao.moveToTrashBulk(subtreeIds, now)
            noteDao.moveFolderNotesToTrash(subtreeIds, now)
        }
    }

    suspend fun restoreFolderFromTrash(folderId: String) {
        database.withTransaction {
            val allFolders = folderDao.getAllFolders()
            val byId = allFolders.associateBy { it.id }
            val root = byId[folderId] ?: return@withTransaction
            val now = System.currentTimeMillis()

            val parent = root.parentId?.let { byId[it] }
            if (parent == null || parent.isTrashed) {
                folderDao.moveToRoot(folderId, now)
                noteDao.setParentNote(folderId, null, now)
                branchDao.getBranchesForNote(folderId).firstOrNull()?.let { br ->
                    branchDao.moveBranch(br.branchId, null, branchDao.nextRootPosition(), now)
                }
            }

            val subtreeIds = collectSubtreeIds(allFolders, rootId = folderId)
            if (subtreeIds.isNotEmpty()) {
                folderDao.restoreFromTrashBulk(subtreeIds, now)
                noteDao.restoreFromTrashBulk(subtreeIds, now)
                noteDao.restoreFolderNotesFromTrash(subtreeIds, now)
            }
        }
    }

    suspend fun deleteFolderPermanently(folderId: String) {
        database.withTransaction {
            folderDao.deletePermanently(folderId)
            noteDao.deletePermanently(folderId)
        }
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
