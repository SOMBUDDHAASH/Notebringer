package com.notebringer.app.domain.model

import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity

data class NoteTreeNode(
    val note: NoteEntity,
    val children: List<NoteTreeNode>,
    val depth: Int
)

/**
 * Unified Trilium-style branch node for rendering both folders (`NoteEntity.isFolder == true`) and
 * notes/clones in a single DAG tree while preserving per-branch expansion state and clone counts.
 */
data class BranchTreeNode(
    val branch: BranchEntity,
    val note: NoteEntity,
    val children: List<BranchTreeNode>,
    val depth: Int,
    val cloneCount: Int
)

data class BranchBreadcrumbItem(
    val branchId: String?,
    val noteId: String,
    val title: String,
    val isFolder: Boolean
)

object BranchTreeBuilder {

    private const val MAX_TREE_DEPTH = 16
    private const val MAX_BREADCRUMB_PATHS = 8

    fun buildTree(
        notes: List<NoteEntity>,
        branches: List<BranchEntity>
    ): List<BranchTreeNode> {
        val activeNotes = notes.filter { !it.isTrashed }
        if (activeNotes.isEmpty()) return emptyList()
        val notesById = activeNotes.associateBy { it.id }

        val effectiveBranches = resolveEffectiveBranches(activeNotes, notesById, branches)
        val cloneCountByNoteId = effectiveBranches.groupingBy { it.noteId }.eachCount()

        val branchesByParent = effectiveBranches.groupBy { branch ->
            val pid = branch.parentNoteId
            if (pid != null && pid in notesById && pid != branch.noteId) pid else null
        }

        fun buildLevel(parentId: String?, depth: Int, ancestorPathIds: Set<String>): List<BranchTreeNode> {
            if (depth >= MAX_TREE_DEPTH) return emptyList()
            val siblings = branchesByParent[parentId].orEmpty()
                .sortedWith(
                    compareBy<BranchEntity> { it.notePosition }
                        .thenByDescending { notesById[it.noteId]?.isFolder == true }
                        .thenByDescending { notesById[it.noteId]?.isPinned == true }
                        .thenBy { (it.prefix?.takeIf(String::isNotBlank)?.plus(" ") ?: "") + (notesById[it.noteId]?.title?.lowercase() ?: "") }
                )

            return siblings.mapNotNull { branch ->
                val note = notesById[branch.noteId] ?: return@mapNotNull null
                if (note.id in ancestorPathIds) return@mapNotNull null
                val nextPath = ancestorPathIds + note.id
                BranchTreeNode(
                    branch = branch,
                    note = note,
                    children = buildLevel(note.id, depth + 1, nextPath),
                    depth = depth,
                    cloneCount = cloneCountByNoteId[note.id] ?: 1
                )
            }
        }

        val roots = buildLevel(parentId = null, depth = 0, ancestorPathIds = emptySet())

        // Ensure every active note appears even if malformed data detached its cycle from root
        val surfacedNoteIds = HashSet<String>()
        fun collectRendered(nodes: List<BranchTreeNode>) {
            for (n in nodes) {
                surfacedNoteIds += n.note.id
                collectRendered(n.children)
            }
        }
        collectRendered(roots)

        val missingNotes = activeNotes.filter { it.id !in surfacedNoteIds }
        if (missingNotes.isEmpty()) return roots

        val fallbackOrphans = missingNotes.map { orphan ->
            val fallbackBranch = effectiveBranches.firstOrNull { it.noteId == orphan.id }
                ?: BranchEntity(branchId = "br_orphan_${orphan.id}", noteId = orphan.id, parentNoteId = null)
            BranchTreeNode(
                branch = fallbackBranch,
                note = orphan,
                children = emptyList(),
                depth = 0,
                cloneCount = cloneCountByNoteId[orphan.id] ?: 1
            )
        }
        return roots + fallbackOrphans
    }

    /**
     * Returns all ancestor breadcrumb chains leading to [noteId] ordered root-down, prioritizing
     * the chain whose leaf branch matches [preferredBranchId] when a note is cloned in multiple places.
     */
    fun getBreadcrumbPaths(
        noteId: String,
        notesById: Map<String, NoteEntity>,
        branches: List<BranchEntity>,
        preferredBranchId: String? = null
    ): List<List<BranchBreadcrumbItem>> {
        val target = notesById[noteId] ?: return emptyList()
        if (target.isTrashed) return emptyList()

        val activeNotes = notesById.values.filter { !it.isTrashed }
        val activeMap = activeNotes.associateBy { it.id }
        val effectiveBranches = resolveEffectiveBranches(activeNotes, activeMap, branches)
        val parentBranchesByChild = effectiveBranches.groupBy { it.noteId }

        val rawPaths = mutableListOf<Pair<String?, List<BranchBreadcrumbItem>>>()

        fun walkUp(
            currentId: String,
            trailingPath: List<BranchBreadcrumbItem>,
            leafBranchId: String?,
            visitedIds: Set<String>
        ) {
            if (rawPaths.size >= MAX_BREADCRUMB_PATHS) return
            val incoming = parentBranchesByChild[currentId].orEmpty()
                .filter { it.parentNoteId != null && it.parentNoteId in activeMap && it.parentNoteId !in visitedIds }
            if (incoming.isEmpty()) {
                rawPaths += leafBranchId to trailingPath
                return
            }
            val orderedIncoming = if (leafBranchId == null && preferredBranchId != null) {
                incoming.sortedByDescending { it.branchId == preferredBranchId }
            } else {
                incoming
            }
            for (branch in orderedIncoming) {
                val parentId = branch.parentNoteId ?: continue
                val parentNote = activeMap[parentId] ?: continue
                val item = BranchBreadcrumbItem(
                    branchId = branch.branchId,
                    noteId = parentNote.id,
                    title = parentNote.title.ifBlank { "Untitled" },
                    isFolder = parentNote.isFolder
                )
                walkUp(
                    currentId = parentId,
                    trailingPath = listOf(item) + trailingPath,
                    leafBranchId = leafBranchId ?: branch.branchId,
                    visitedIds = visitedIds + parentId
                )
            }
        }

        walkUp(
            currentId = noteId,
            trailingPath = emptyList(),
            leafBranchId = null,
            visitedIds = setOf(noteId)
        )

        val sorted = if (preferredBranchId != null) {
            rawPaths.sortedByDescending { it.first == preferredBranchId }
        } else {
            rawPaths
        }
        return sorted.map { it.second }.distinctBy { path -> path.map { it.noteId } }
    }

    /**
     * Checks whether placing or cloning [noteId] under [candidateParentNoteId] creates a cycle
     * anywhere across all existing parent branches in the DAG.
     */
    fun wouldCreateCycle(
        noteId: String,
        candidateParentNoteId: String?,
        branches: List<BranchEntity>
    ): Boolean {
        if (candidateParentNoteId == null) return false
        if (candidateParentNoteId == noteId) return true
        val parentsByChild = branches.groupBy { it.noteId }
        val seen = HashSet<String>()
        val queue = ArrayDeque<String>()
        queue.addLast(candidateParentNoteId)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (!seen.add(cur)) continue
            if (cur == noteId) return true
            for (branch in parentsByChild[cur].orEmpty()) {
                val pid = branch.parentNoteId ?: continue
                if (pid !in seen) {
                    queue.addLast(pid)
                }
            }
        }
        return false
    }

    private fun resolveEffectiveBranches(
        activeNotes: List<NoteEntity>,
        notesById: Map<String, NoteEntity>,
        branches: List<BranchEntity>
    ): List<BranchEntity> {
        val validBranches = branches.filter { it.noteId in notesById }
        val notedIds = validBranches.mapTo(HashSet()) { it.noteId }
        val fallback = activeNotes
            .filter { it.id !in notedIds }
            .map { note ->
                val parent = (note.parentNoteId ?: note.folderId)
                    ?.takeIf { pid -> pid != note.id && pid in notesById }
                BranchEntity(
                    branchId = "br_fallback_${note.id}",
                    noteId = note.id,
                    parentNoteId = parent
                )
            }
        return validBranches + fallback
    }
}

object NoteHierarchyTreeBuilder {

    private const val MAX_TREE_DEPTH = 16

    fun buildTree(notes: List<NoteEntity>): List<NoteTreeNode> {
        if (notes.isEmpty()) return emptyList()
        val notesById = notes.associateBy { it.id }
        val childrenByParent = notes.groupBy { note ->
            val parentId = note.parentNoteId
            if (parentId != null && parentId in notesById && parentId != note.id) parentId else null
        }
        val visited = HashSet<String>(notes.size)

        fun buildNodes(parentId: String?, depth: Int): List<NoteTreeNode> {
            if (depth >= MAX_TREE_DEPTH) return emptyList()
            val group = childrenByParent[parentId].orEmpty()
                .sortedWith(compareByDescending<NoteEntity> { it.isPinned }.thenBy { it.title.lowercase() })
            return group.mapNotNull { note ->
                if (!visited.add(note.id)) return@mapNotNull null
                NoteTreeNode(
                    note = note,
                    children = buildNodes(note.id, depth + 1),
                    depth = depth
                )
            }
        }

        val roots = buildNodes(parentId = null, depth = 0)
        if (visited.size < notes.size) {
            val orphans = notes.filter { it.id !in visited }
                .sortedBy { it.title.lowercase() }
                .map { NoteTreeNode(note = it, children = emptyList(), depth = 0) }
            return roots + orphans
        }
        return roots
    }

    /**
     * Returns ancestor notes from root down to the immediate parent of [noteId], ordered top-down.
     */
    fun getAncestors(noteId: String, notesById: Map<String, NoteEntity>): List<NoteEntity> {
        val current = notesById[noteId] ?: return emptyList()
        val result = mutableListOf<NoteEntity>()
        val seen = HashSet<String>().apply { add(noteId) }
        var cursorParentId = current.parentNoteId
        var guard = 0
        while (cursorParentId != null && guard++ < MAX_TREE_DEPTH && seen.add(cursorParentId)) {
            val parent = notesById[cursorParentId] ?: break
            result += parent
            cursorParentId = parent.parentNoteId
        }
        return result.asReversed()
    }

    fun wouldCreateCycle(
        noteId: String,
        candidateParentId: String?,
        notesById: Map<String, NoteEntity>
    ): Boolean {
        if (candidateParentId == null) return false
        if (candidateParentId == noteId) return true
        val seen = HashSet<String>()
        var cur: String? = candidateParentId
        var guard = 0
        while (cur != null && guard++ < MAX_TREE_DEPTH && seen.add(cur)) {
            if (cur == noteId) return true
            cur = notesById[cur]?.parentNoteId
        }
        return false
    }
}
