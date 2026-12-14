package com.notebringer.app.domain.model

import com.notebringer.app.data.local.entity.NoteEntity

data class NoteTreeNode(
    val note: NoteEntity,
    val children: List<NoteTreeNode>,
    val depth: Int
)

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
            // Safely surface any disconnected cycle members at root depth so no note disappears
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
