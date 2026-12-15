package com.notebringer.app.data.repository

import androidx.room.withTransaction
import com.notebringer.app.data.backup.VaultMutationCoordinator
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

/**
 * Folder lifecycle & tree mutations backed canonically by `branches` and `notes (is_folder = true)`.
 * Mirrors into `folders` only for backwards-compatible UI lists/dialogs until legacy schemas retire.
 */
@Singleton
class FolderRepository @Inject constructor(
    private val database: NotebringerDatabase,
    private val folderDao: FolderDao,
    private val noteDao: NoteDao,
    private val branchDao: BranchDao,
    private val tagsCacheSyncHelper: TagsCacheSyncHelper,
    private val vaultMutationCoordinator: VaultMutationCoordinator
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
    ): FolderEntity = vaultMutationCoordinator.withVaultWriteLock {
        val trimmed = name.trim().ifEmpty { "Untitled Folder" }
        val now = System.currentTimeMillis()
        val id = newVaultId()
        var resolvedParentId = parentId

        database.withTransaction {
            val validParentNote = parentId?.let { noteDao.getById(it) }
                ?.takeIf { !it.isTrashed }
            val canonicalParentId = validParentNote?.id
            resolvedParentId = canonicalParentId

            val existingParentInFolders = canonicalParentId?.let { folderDao.getById(it) }
            val entity = FolderEntity(
                id = id,
                parentId = canonicalParentId,
                name = trimmed,
                colorArgb = colorArgb,
                createdAt = now,
                updatedAt = now
            )
            if (existingParentInFolders != null || canonicalParentId == null) {
                folderDao.upsert(entity)
            }
            val pos = if (canonicalParentId == null) {
                branchDao.nextRootPosition()
            } else {
                branchDao.nextChildPosition(canonicalParentId)
            }
            val mirroredNote = NoteEntity(
                id = id,
                folderId = null,
                parentNoteId = null,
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
                    parentNoteId = resolvedParentId,
                    notePosition = pos,
                    isExpanded = true,
                    createdAt = now,
                    updatedAt = now
                )
            )
            tagsCacheSyncHelper.syncSubtree(id)
        }
        FolderEntity(
            id = id,
            parentId = resolvedParentId,
            name = trimmed,
            colorArgb = colorArgb,
            createdAt = now,
            updatedAt = now
        )
    }

    suspend fun renameFolder(folderId: String, name: String, colorArgb: Int) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        val now = System.currentTimeMillis()
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                folderDao.rename(folderId, trimmed, colorArgb, now)
                noteDao.rename(folderId, trimmed, now)
            }
        }
    }

    suspend fun moveFolder(folderId: String, newParentId: String?): Boolean =
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                if (folderId == newParentId) return@withTransaction false
                val targetFolderNote = noteDao.getById(folderId) ?: return@withTransaction false
                if (targetFolderNote.isTrashed) return@withTransaction false
                if (newParentId != null) {
                    val parentNote = noteDao.getById(newParentId) ?: return@withTransaction false
                    if (parentNote.isTrashed) return@withTransaction false
                }

                val allBranches = branchDao.getAllActiveBranches()
                if (BranchTreeBuilder.wouldCreateCycle(folderId, newParentId, allBranches)) {
                    return@withTransaction false
                }

                val existingBranch = branchDao.getBranchesForNote(folderId).firstOrNull()
                if (existingBranch != null && existingBranch.parentNoteId != newParentId) {
                    val duplicate = if (newParentId == null) {
                        branchDao.findRootBranch(folderId)
                    } else {
                        branchDao.findBranch(folderId, newParentId)
                    }
                    if (duplicate != null && duplicate.branchId != existingBranch.branchId) {
                        return@withTransaction false
                    }
                }

                val now = System.currentTimeMillis()
                folderDao.getById(folderId)?.let {
                    folderDao.move(folderId, newParentId, now)
                }
                val pos = if (newParentId == null) {
                    branchDao.nextRootPosition()
                } else {
                    branchDao.nextChildPosition(newParentId)
                }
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
                noteDao.touchUpdatedAt(folderId, now)
                tagsCacheSyncHelper.syncSubtree(folderId)
                true
            }
        }

    suspend fun moveFolderToTrash(folderId: String) {
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                val target = noteDao.getById(folderId) ?: return@withTransaction
                if (target.isTrashed) return@withTransaction
                val allBranches = branchDao.getAllBranches()
                val allActiveNotes = noteDao.getAllActiveNotes().associateBy { it.id }

                val toTrash = LinkedHashSet<String>()
                toTrash += folderId
                var changed: Boolean
                do {
                    changed = false
                    for ((candidateId, _) in allActiveNotes) {
                        if (candidateId in toTrash) continue
                        val incoming = allBranches.filter { it.noteId == candidateId }
                        if (incoming.isEmpty()) continue
                        val hasSurvivingParent = incoming.any { br ->
                            val pid = br.parentNoteId
                            pid == null || (pid !in toTrash && allActiveNotes[pid]?.isTrashed == false)
                        }
                        if (!hasSurvivingParent) {
                            toTrash += candidateId
                            changed = true
                        }
                    }
                } while (changed)

                val now = System.currentTimeMillis()
                val trashIds = toTrash.toList()
                noteDao.moveToTrashBulk(trashIds, now)
                val folderIds = trashIds.filter { id ->
                    id == folderId || allActiveNotes[id]?.isFolder == true
                }
                if (folderIds.isNotEmpty()) {
                    folderDao.moveToTrashBulk(folderIds, now)
                }
            }
        }
    }

    suspend fun restoreFolderFromTrash(folderId: String) {
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                val allNotes = noteDao.getAllNotes().associateBy { it.id }
                val root = allNotes[folderId] ?: return@withTransaction
                val allBranches = branchDao.getAllBranches()
                val now = System.currentTimeMillis()

                val rootBranches = allBranches.filter { it.noteId == folderId }
                val hasLiveParent = rootBranches.any { br ->
                    br.parentNoteId == null || allNotes[br.parentNoteId]?.isTrashed == false
                }
                if (!hasLiveParent) {
                    folderDao.getById(folderId)?.let { folderDao.moveToRoot(folderId, now) }
                    val primary = rootBranches.firstOrNull()
                    if (primary != null && branchDao.findRootBranch(folderId) == null) {
                        branchDao.moveBranch(primary.branchId, null, branchDao.nextRootPosition(), now)
                    } else if (primary == null) {
                        branchDao.upsert(
                            BranchEntity(
                                branchId = "br_$folderId",
                                noteId = folderId,
                                parentNoteId = null,
                                notePosition = branchDao.nextRootPosition(),
                                createdAt = now,
                                updatedAt = now
                            )
                        )
                    }
                }

                // Collect trashed descendants connected via branches to this folder
                val childrenByParent = allBranches.groupBy { it.parentNoteId }
                val toRestore = LinkedHashSet<String>()
                val queue = ArrayDeque<String>()
                toRestore += folderId
                queue.addLast(folderId)
                while (queue.isNotEmpty()) {
                    val cur = queue.removeFirst()
                    for (childBranch in childrenByParent[cur].orEmpty()) {
                        val cid = childBranch.noteId
                        if (cid in toRestore) continue
                        val childNote = allNotes[cid]
                        if (childNote != null && childNote.isTrashed) {
                            toRestore += cid
                            queue.addLast(cid)
                        }
                    }
                }

                val restoreIds = toRestore.toList()
                noteDao.restoreFromTrashBulk(restoreIds, now)
                val folderIds = restoreIds.filter { id ->
                    id == folderId || allNotes[id]?.isFolder == true
                }
                if (folderIds.isNotEmpty()) {
                    folderDao.restoreFromTrashBulk(folderIds, now)
                }
                tagsCacheSyncHelper.syncSubtree(folderId)
                Unit
            }
        }
    }

    suspend fun deleteFolderPermanently(folderId: String) {
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                folderDao.deletePermanently(folderId)
                noteDao.deletePermanently(folderId)
            }
        }
    }
}
