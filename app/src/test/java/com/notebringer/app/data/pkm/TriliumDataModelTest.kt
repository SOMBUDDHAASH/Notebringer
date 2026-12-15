package com.notebringer.app.data.pkm

import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.domain.model.BranchTreeBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TriliumDataModelTest {

    @Test
    fun `branch tree builder supports cloning one note into multiple parents and builds breadcrumb paths`() {
        val csFolder = NoteEntity(id = "f_cs", isFolder = true, title = "Computer Science")
        val dsp = NoteEntity(id = "n_dsp", title = "DSP")
        val exams = NoteEntity(id = "f_exam", isFolder = true, title = "Midsem Prep")
        val fft = NoteEntity(id = "n_fft", title = "Fast Fourier Transform")

        val branches = listOf(
            BranchEntity(branchId = "b_cs", noteId = "f_cs", parentNoteId = null, notePosition = 0),
            BranchEntity(branchId = "b_dsp", noteId = "n_dsp", parentNoteId = "f_cs", notePosition = 0),
            BranchEntity(branchId = "b_exam", noteId = "f_exam", parentNoteId = null, notePosition = 1),
            BranchEntity(branchId = "b_fft_1", noteId = "n_fft", parentNoteId = "n_dsp", prefix = "Lec 5", notePosition = 0),
            BranchEntity(branchId = "b_fft_2", noteId = "n_fft", parentNoteId = "f_exam", prefix = "Must Know", notePosition = 0)
        )

        val notes = listOf(csFolder, dsp, exams, fft)
        val tree = BranchTreeBuilder.buildTree(notes, branches)

        assertEquals(2, tree.size)
        val fftUnderDsp = tree[0].children[0].children[0]
        val fftUnderExam = tree[1].children[0]
        assertEquals("n_fft", fftUnderDsp.note.id)
        assertEquals("n_fft", fftUnderExam.note.id)
        assertEquals("b_fft_1", fftUnderDsp.branch.branchId)
        assertEquals("b_fft_2", fftUnderExam.branch.branchId)
        assertEquals(2, fftUnderDsp.cloneCount)
        assertEquals(2, fftUnderExam.cloneCount)

        val pathsPreferExam = BranchTreeBuilder.getBreadcrumbPaths(
            noteId = "n_fft",
            notesById = notes.associateBy { it.id },
            branches = branches,
            preferredBranchId = "b_fft_2"
        )
        assertEquals(2, pathsPreferExam.size)
        assertEquals(listOf("f_exam"), pathsPreferExam[0].map { it.noteId })
        assertEquals(listOf("f_cs", "n_dsp"), pathsPreferExam[1].map { it.noteId })

        assertTrue(BranchTreeBuilder.wouldCreateCycle("f_cs", "n_fft", branches))
        assertTrue(BranchTreeBuilder.wouldCreateCycle("f_exam", "n_fft", branches))
        assertFalse(BranchTreeBuilder.wouldCreateCycle("n_dsp", "f_exam", branches))
    }

    @Test
    fun `attribute inheritance propagates inheritable labels templates versioningLimit and stops cycles safely`() {
        val semester = NoteEntity(id = "n_sem", isFolder = true, title = "Fall 2026")
        val course = NoteEntity(id = "n_course", parentNoteId = "n_sem", title = "Signals & Systems")
        val lecture = NoteEntity(id = "n_lec", parentNoteId = "n_course", title = "Lecture 3")
        val templateNote = NoteEntity(id = "n_tpl", title = "Lecture Template")
        val notes = listOf(semester, course, lecture, templateNote)
        val notesById = notes.associateBy { it.id }

        val branches = listOf(
            BranchEntity(branchId = "b1", noteId = "n_sem", parentNoteId = null),
            BranchEntity(branchId = "b2", noteId = "n_course", parentNoteId = "n_sem"),
            BranchEntity(branchId = "b3", noteId = "n_lec", parentNoteId = "n_course"),
            // Cyclic clone edge in raw data to verify resolver terminates safely
            BranchEntity(branchId = "b_cycle", noteId = "n_sem", parentNoteId = "n_lec")
        )

        val attrs = listOf(
            AttributeEntity(
                id = "a1",
                noteId = "n_sem",
                type = AttributeType.LABEL,
                name = "term",
                value = "Fall26",
                isInheritable = true
            ),
            AttributeEntity(
                id = "a2",
                noteId = "n_sem",
                type = AttributeType.LABEL,
                name = "secretLocalOnly",
                value = "yes",
                isInheritable = false
            ),
            AttributeEntity(
                id = "a3",
                noteId = "n_sem",
                type = AttributeType.LABEL,
                name = "versioningLimit",
                value = "25",
                isInheritable = true
            ),
            AttributeEntity(
                id = "a4",
                noteId = "n_course",
                type = AttributeType.RELATION,
                name = "template",
                value = "n_tpl",
                isInheritable = true
            ),
            AttributeEntity(
                id = "a5",
                noteId = "n_tpl",
                type = AttributeType.LABEL,
                name = "template",
                value = "",
                isInheritable = false
            ),
            AttributeEntity(
                id = "a6",
                noteId = "n_tpl",
                type = AttributeType.LABEL,
                name = "layout",
                value = "cornell",
                isInheritable = false
            ),
            AttributeEntity(
                id = "a7",
                noteId = "n_lec",
                type = AttributeType.LABEL,
                name = "topic",
                value = "Convolution",
                isInheritable = false
            )
        )

        val resolvedLecture = AttributeInheritanceResolver.resolveForNote(
            noteId = "n_lec",
            notesById = notesById,
            branches = branches,
            attributes = attrs
        )

        assertEquals("Convolution", resolvedLecture.getLabelValue("topic"))
        assertEquals("Fall26", resolvedLecture.getLabelValue("term"))
        assertEquals("cornell", resolvedLecture.getLabelValue("layout"))
        assertNull(resolvedLecture.getLabelValue("secretLocalOnly"))
        assertFalse(resolvedLecture.hasLabel("template"))
        assertEquals(25, AttributeInheritanceResolver.resolveVersioningLimit(resolvedLecture))

        // Owned #versioningLimit overrides inherited #versioningLimit
        val withOverride = attrs + AttributeEntity(
            id = "a8",
            noteId = "n_lec",
            type = AttributeType.LABEL,
            name = "versioningLimit",
            value = "6",
            isInheritable = false
        )
        val resolvedOverride = AttributeInheritanceResolver.resolveForNote(
            noteId = "n_lec",
            notesById = notesById,
            branches = branches,
            attributes = withOverride
        )
        assertEquals(6, AttributeInheritanceResolver.resolveVersioningLimit(resolvedOverride))
    }

    @Test
    fun `resolveBacklinks merges wiki links and relation attributes while excluding trashed notes`() {
        val target = NoteEntity(id = "n_target", title = "Fourier Transform", updatedAt = 100L)
        val srcWikiAndRel = NoteEntity(id = "n_s1", title = "Lecture 5", updatedAt = 300L)
        val srcRelOnly = NoteEntity(id = "n_s2", title = "Lab Sheet", updatedAt = 200L)
        val srcTrashed = NoteEntity(id = "n_trash", title = "Deleted", isTrashed = true, updatedAt = 999L)

        val notesById = listOf(target, srcWikiAndRel, srcRelOnly, srcTrashed).associateBy { it.id }
        val attrs = listOf(
            AttributeEntity(id = "r1", noteId = "n_s1", type = AttributeType.RELATION, name = "buildsOn", value = "n_target"),
            AttributeEntity(id = "r2", noteId = "n_s2", type = AttributeType.RELATION, name = "seeAlso", value = "n_target"),
            AttributeEntity(id = "r3", noteId = "n_trash", type = AttributeType.RELATION, name = "old", value = "n_target"),
            AttributeEntity(id = "r4", noteId = "n_target", type = AttributeType.RELATION, name = "self", value = "n_target")
        )

        val backlinks = AttributeInheritanceResolver.resolveBacklinks(
            targetNoteId = "n_target",
            notesById = notesById,
            wikiLinkSourceIds = setOf("n_s1", "n_trash"),
            allAttributes = attrs
        )

        assertEquals(2, backlinks.size)
        assertEquals("n_s1", backlinks[0].sourceNote.id)
        assertTrue(backlinks[0].viaWikiLink)
        assertEquals(listOf("buildsOn"), backlinks[0].relationNames)

        assertEquals("n_s2", backlinks[1].sourceNote.id)
        assertFalse(backlinks[1].viaWikiLink)
        assertEquals(listOf("seeAlso"), backlinks[1].relationNames)
    }

    @Test
    fun `explicit root branch overrides stale legacy folderId and parentNoteId during attribute inheritance`() {
        val oldFolder = NoteEntity(id = "f_old", isFolder = true, title = "Old Folder")
        val movedNote = NoteEntity(
            id = "n_moved",
            folderId = "f_old",
            parentNoteId = "f_old",
            title = "Moved To Root"
        )
        val branches = listOf(
            BranchEntity(branchId = "b_old", noteId = "f_old", parentNoteId = null),
            BranchEntity(branchId = "b_moved", noteId = "n_moved", parentNoteId = null)
        )
        val attrs = listOf(
            AttributeEntity(
                id = "a_old",
                noteId = "f_old",
                type = AttributeType.LABEL,
                name = "legacy",
                value = "shouldNotLeak",
                isInheritable = true
            )
        )

        val resolved = AttributeInheritanceResolver.resolveForNote(
            noteId = "n_moved",
            notesById = listOf(oldFolder, movedNote).associateBy { it.id },
            branches = branches,
            attributes = attrs
        )

        assertTrue(resolved.inherited.isEmpty())
        assertNull(resolved.getLabelValue("legacy"))
    }
}
