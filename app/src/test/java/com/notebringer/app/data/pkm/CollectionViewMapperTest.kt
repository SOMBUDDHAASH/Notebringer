package com.notebringer.app.data.pkm

import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteWithTags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CollectionViewMapperTest {

    @Test
    fun `resolveParentCollectionSettings reads persisted viewType and kanbanGroupBy attributes`() {
        val attrs = listOf(
            AttributeEntity(noteId = "p1", type = AttributeType.LABEL, name = "viewType", value = "kanban"),
            AttributeEntity(noteId = "p1", type = AttributeType.LABEL, name = "kanbanGroupBy", value = "priority")
        )
        val resolved = CollectionViewMapper.resolveParentCollectionSettings("p1", attrs)
        assertEquals(CollectionViewType.KANBAN, resolved.viewType)
        assertEquals("priority", resolved.kanbanGroupBy)

        val fallback = CollectionViewMapper.resolveParentCollectionSettings("missing", attrs)
        assertEquals(CollectionViewType.LIST, fallback.viewType)
        assertEquals("status", fallback.kanbanGroupBy)
    }

    @Test
    fun `buildTableModel derives label columns preserves inheritance flags and hides UI meta attributes`() {
        val parent = NoteEntity(id = "n_parent", isFolder = true, title = "DSP Project")
        val childA = NoteEntity(id = "n_a", title = "FFT Filter")
        val childB = NoteEntity(id = "n_b", title = "IIR Design")
        val childC = NoteEntity(id = "n_c", title = "Reading Notes")

        val allNotes = listOf(parent, childA, childB, childC)
        val branches = listOf(
            BranchEntity(branchId = "b_p", noteId = "n_parent", parentNoteId = null),
            BranchEntity(branchId = "b_a", noteId = "n_a", parentNoteId = "n_parent"),
            BranchEntity(branchId = "b_b", noteId = "n_b", parentNoteId = "n_parent"),
            BranchEntity(branchId = "b_c", noteId = "n_c", parentNoteId = "n_parent")
        )
        val attrs = listOf(
            // Parent UI meta attrs must never leak into Table columns; #course IS inheritable
            AttributeEntity(noteId = "n_parent", type = AttributeType.LABEL, name = "viewType", value = "table"),
            AttributeEntity(noteId = "n_parent", type = AttributeType.LABEL, name = "course", value = "DSP", isInheritable = true),
            AttributeEntity(noteId = "n_a", type = AttributeType.LABEL, name = "status", value = "Doing"),
            AttributeEntity(noteId = "n_a", type = AttributeType.LABEL, name = "exam", value = ""),
            AttributeEntity(noteId = "n_b", type = AttributeType.LABEL, name = "status", value = "Done"),
            AttributeEntity(noteId = "n_b", type = AttributeType.LABEL, name = "course", value = "Advanced DSP")
        )

        val childItems = listOf(childA, childB, childC).map { NoteWithTags(it, emptyList()) }
        val table = CollectionViewMapper.buildTableModel(
            childNotes = childItems,
            allActiveNotes = allNotes,
            allActiveBranches = branches,
            allAttributes = attrs
        )

        // `course` appears in all 3 notes (inherited on A & C, owned on B), `status` in 2, `exam` in 1
        assertEquals(listOf("course", "status", "exam"), table.labelColumns)

        val rowA = table.rows.first { it.noteWithTags.note.id == "n_a" }
        assertEquals("DSP", rowA.cellValues["course"])
        assertTrue("course" in rowA.inheritedColumnKeys)
        assertEquals("Doing", rowA.cellValues["status"])
        assertFalse("status" in rowA.inheritedColumnKeys)
        // Flag-only label without value displays check marker
        assertEquals("✓", rowA.cellValues["exam"])

        val rowB = table.rows.first { it.noteWithTags.note.id == "n_b" }
        assertEquals("Advanced DSP", rowB.cellValues["course"])
        assertFalse("course" in rowB.inheritedColumnKeys)

        val rowC = table.rows.first { it.noteWithTags.note.id == "n_c" }
        assertEquals("", rowC.cellValues["status"])
    }

    @Test
    fun `buildKanbanModel groups default status columns extras uncategorized and updates cleanly on reassignment`() {
        val parent = NoteEntity(id = "n_parent", isFolder = true, title = "Sprint")
        val t1 = NoteEntity(id = "t1", title = "Implement FFT")
        val t2 = NoteEntity(id = "t2", title = "Write Report")
        val t3 = NoteEntity(id = "t3", title = "Blocked Experiment")
        val t4 = NoteEntity(id = "t4", title = "Backlog Idea")

        val notes = listOf(parent, t1, t2, t3, t4)
        val branches = listOf(
            BranchEntity(branchId = "b_p", noteId = "n_parent", parentNoteId = null),
            BranchEntity(branchId = "b_1", noteId = "t1", parentNoteId = "n_parent"),
            BranchEntity(branchId = "b_2", noteId = "t2", parentNoteId = "n_parent"),
            BranchEntity(branchId = "b_3", noteId = "t3", parentNoteId = "n_parent"),
            BranchEntity(branchId = "b_4", noteId = "t4", parentNoteId = "n_parent")
        )
        val attrs = mutableListOf(
            AttributeEntity(id = "a1", noteId = "t1", type = AttributeType.LABEL, name = "status", value = "todo"),
            AttributeEntity(id = "a2", noteId = "t2", type = AttributeType.LABEL, name = "status", value = "Done"),
            AttributeEntity(id = "a3", noteId = "t3", type = AttributeType.LABEL, name = "status", value = "Blocked"),
            AttributeEntity(id = "a4", noteId = "t1", type = AttributeType.LABEL, name = "priority", value = "High")
        )
        val childItems = listOf(t1, t2, t3, t4).map { NoteWithTags(it, emptyList()) }

        val board = CollectionViewMapper.buildKanbanModel(
            childNotes = childItems,
            groupByKey = "status",
            allActiveNotes = notes,
            allActiveBranches = branches,
            allAttributes = attrs
        )

        assertEquals(listOf("Todo", "Doing", "Done", "Blocked", "Uncategorized"), board.columns.map { it.title })
        assertEquals(listOf("t1"), board.columns[0].cards.map { it.noteWithTags.note.id })
        assertTrue(board.columns[1].cards.isEmpty())
        assertEquals(listOf("t2"), board.columns[2].cards.map { it.noteWithTags.note.id })
        assertEquals(listOf("t3"), board.columns[3].cards.map { it.noteWithTags.note.id })
        assertEquals(listOf("t4"), board.columns[4].cards.map { it.noteWithTags.note.id })
        assertTrue("priority" in board.availableGroupKeys)

        // Move card `t4` to `Doing` by upserting its `#status` label and re-mapping
        attrs += AttributeEntity(id = "a5", noteId = "t4", type = AttributeType.LABEL, name = "status", value = "Doing")
        val updatedBoard = CollectionViewMapper.buildKanbanModel(
            childNotes = childItems,
            groupByKey = "status",
            allActiveNotes = notes,
            allActiveBranches = branches,
            allAttributes = attrs
        )
        assertEquals(listOf("t4"), updatedBoard.columns[1].cards.map { it.noteWithTags.note.id })
        assertTrue(updatedBoard.columns[4].cards.isEmpty())

        // Grouping by custom attribute `#priority` shows dynamic column + Uncategorized
        val priorityBoard = CollectionViewMapper.buildKanbanModel(
            childNotes = childItems,
            groupByKey = "priority",
            allActiveNotes = notes,
            allActiveBranches = branches,
            allAttributes = attrs
        )
        assertEquals(listOf("High", "Uncategorized"), priorityBoard.columns.map { it.title })
        assertEquals(listOf("t1"), priorityBoard.columns[0].cards.map { it.noteWithTags.note.id })
        assertEquals(3, priorityBoard.columns[1].cards.size)
    }
}
