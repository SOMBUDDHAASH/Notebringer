package com.notebringer.app.data.pkm

import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DayNoteManagerTest {

    @Test
    fun `date title and attribute formatters produce canonical zero-padded calendar hierarchy keys`() {
        val janFifth = LocalDate.of(2026, 1, 5)
        assertEquals("2026", DayNoteHierarchyPlanner.yearTitle(janFifth))
        assertEquals("01", DayNoteHierarchyPlanner.monthTitle(janFifth))
        assertEquals("2026-01", DayNoteHierarchyPlanner.monthAttrValue(janFifth))
        assertEquals("2026-01-05", DayNoteHierarchyPlanner.dayIsoString(janFifth))
    }

    @Test
    fun `resolveExistingHierarchy reuses Journal Year Month across sibling days idempotently`() {
        val journal = NoteEntity(id = "n_journal", isFolder = true, title = "Journal")
        val year2026 = NoteEntity(id = "n_2026", isFolder = true, title = "2026")
        val month12 = NoteEntity(id = "n_12", isFolder = true, title = "12")
        val dec15 = NoteEntity(id = "n_dec15", title = "2026-12-15")
        val dec16Trashed = NoteEntity(id = "n_dec16_trash", title = "2026-12-16", isTrashed = true)

        val notes = listOf(journal, year2026, month12, dec15, dec16Trashed)
        val branches = listOf(
            BranchEntity(branchId = "b_j", noteId = "n_journal", parentNoteId = null, notePosition = 0),
            BranchEntity(branchId = "b_y", noteId = "n_2026", parentNoteId = "n_journal", notePosition = 0),
            BranchEntity(branchId = "b_m", noteId = "n_12", parentNoteId = "n_2026", notePosition = 0),
            BranchEntity(branchId = "b_d15", noteId = "n_dec15", parentNoteId = "n_12", notePosition = 0),
            BranchEntity(branchId = "b_d16", noteId = "n_dec16_trash", parentNoteId = "n_12", notePosition = 1)
        )
        val attrs = listOf(
            AttributeEntity(noteId = "n_journal", type = AttributeType.LABEL, name = "calendarRoot", value = "true"),
            AttributeEntity(noteId = "n_2026", type = AttributeType.LABEL, name = "year", value = "2026"),
            AttributeEntity(noteId = "n_12", type = AttributeType.LABEL, name = "month", value = "2026-12"),
            AttributeEntity(noteId = "n_dec15", type = AttributeType.LABEL, name = "dateNote", value = "2026-12-15"),
            AttributeEntity(noteId = "n_dec16_trash", type = AttributeType.LABEL, name = "dateNote", value = "2026-12-16")
        )

        // Same existing day returns all four IDs directly so no duplicate Journal/Year/Month/Day is created
        val existingDec15 = DayNoteHierarchyPlanner.resolveExistingHierarchy(
            date = LocalDate.of(2026, 12, 15),
            activeNotes = notes,
            activeBranches = branches,
            allAttributes = attrs
        )
        assertEquals("n_journal", existingDec15.journalRootId)
        assertEquals("n_2026", existingDec15.yearNoteId)
        assertEquals("n_12", existingDec15.monthNoteId)
        assertEquals("n_dec15", existingDec15.existingDayNoteId)

        // Same month different day (ignoring trashed dec16) reuses Journal, 2026, and 12
        val dec16Resolution = DayNoteHierarchyPlanner.resolveExistingHierarchy(
            date = LocalDate.of(2026, 12, 16),
            activeNotes = notes,
            activeBranches = branches,
            allAttributes = attrs
        )
        assertEquals("n_journal", dec16Resolution.journalRootId)
        assertEquals("n_2026", dec16Resolution.yearNoteId)
        assertEquals("n_12", dec16Resolution.monthNoteId)
        assertNull(dec16Resolution.existingDayNoteId)

        // Different month in same year reuses Journal + 2026 only
        val novResolution = DayNoteHierarchyPlanner.resolveExistingHierarchy(
            date = LocalDate.of(2026, 11, 3),
            activeNotes = notes,
            activeBranches = branches,
            allAttributes = attrs
        )
        assertEquals("n_journal", novResolution.journalRootId)
        assertEquals("n_2026", novResolution.yearNoteId)
        assertNull(novResolution.monthNoteId)
        assertNull(novResolution.existingDayNoteId)

        // resolveExistingDayNoteDates excludes trashed notes
        val activeDateMap = DayNoteHierarchyPlanner.resolveExistingDayNoteDates(notes, attrs)
        assertEquals(1, activeDateMap.size)
        assertEquals("n_dec15", activeDateMap[LocalDate.of(2026, 12, 15)])
        assertTrue(LocalDate.of(2026, 12, 16) !in activeDateMap)
    }
}
