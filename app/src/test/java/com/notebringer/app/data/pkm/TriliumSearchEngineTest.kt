package com.notebringer.app.data.pkm

import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteWithTags
import com.notebringer.app.data.local.entity.TagEntity
import com.notebringer.app.data.local.util.TagsCacheBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class TriliumSearchEngineTest {

    private val fixedClock: Clock = Clock.fixed(
        Instant.parse("2026-12-15T12:00:00Z"),
        ZoneOffset.UTC
    )

    private fun epochOn(year: Int, month: Int, day: Int): Long =
        LocalDate.of(year, month, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test
    fun `evaluates inherited attributes numeric comparisons relations dynamic dates phrases and locked exclusion`() {
        val folderEng = NoteEntity(id = "f_eng", isFolder = true, title = "Engineering", createdAt = epochOn(2025, 3, 1), updatedAt = epochOn(2026, 12, 1))
        val folderPrep = NoteEntity(id = "f_prep", isFolder = true, title = "Exam Prep", createdAt = epochOn(2026, 11, 1), updatedAt = epochOn(2026, 12, 10))
        val lockedSecretTarget = NoteEntity(id = "n_secret_target", title = "Secret Formula", isLocked = true, createdAt = epochOn(2026, 12, 15), updatedAt = epochOn(2026, 12, 15))
        val refTarget = NoteEntity(id = "n_linear", title = "Matrix Calculus Basics", createdAt = epochOn(2025, 6, 15), updatedAt = epochOn(2026, 11, 20))

        val nDspRecent = NoteEntity(
            id = "n_dsp",
            title = "Discrete Fourier Transform",
            plainTextCache = "Fast linear algebra convolution DFT formula",
            createdAt = epochOn(2025, 5, 10),
            updatedAt = epochOn(2026, 12, 12)
        )
        val nOldNote = NoteEntity(
            id = "n_old",
            title = "Legacy Signals",
            plainTextCache = "algebra linear outdated draft",
            createdAt = epochOn(2024, 1, 5),
            updatedAt = epochOn(2026, 10, 1)
        )
        val nLocked = NoteEntity(
            id = "n_locked",
            title = "Discrete Fourier Secret",
            plainTextCache = "Fast linear algebra convolution secret",
            isLocked = true,
            createdAt = epochOn(2026, 12, 15),
            updatedAt = epochOn(2026, 12, 15)
        )
        val nTrashed = NoteEntity(
            id = "n_trashed",
            title = "Deleted Fourier",
            plainTextCache = "Fast linear algebra",
            isTrashed = true,
            createdAt = epochOn(2026, 12, 15),
            updatedAt = epochOn(2026, 12, 15)
        )
        val nSavedSearch = NoteEntity(
            id = "n_saved",
            title = "DSP Saved Search",
            tagsCache = TagsCacheBuilder.build(
                tagNames = emptyList(),
                attributes = listOf(
                    AttributeEntity(noteId = "n_saved", type = AttributeType.LABEL, name = "savedSearch", value = "true"),
                    AttributeEntity(noteId = "n_saved", type = AttributeType.LABEL, name = "searchString", value = "#course=DSP")
                )
            ),
            createdAt = epochOn(2026, 12, 15),
            updatedAt = epochOn(2026, 12, 15)
        )

        val allActiveNotes = listOf(folderEng, folderPrep, lockedSecretTarget, refTarget, nDspRecent, nOldNote, nLocked, nSavedSearch)
        val candidates = listOf(
            NoteWithTags(nDspRecent, listOf(TagEntity(id = "t1", name = "midsem", colorArgb = -1))),
            NoteWithTags(nOldNote, emptyList()),
            NoteWithTags(nLocked, emptyList()),
            NoteWithTags(nTrashed, emptyList()),
            NoteWithTags(refTarget, emptyList()),
            NoteWithTags(nSavedSearch, emptyList())
        )

        val branches = listOf(
            BranchEntity(branchId = "b_eng", noteId = "f_eng", parentNoteId = null),
            BranchEntity(branchId = "b_prep", noteId = "f_prep", parentNoteId = null),
            BranchEntity(branchId = "b_dsp_1", noteId = "n_dsp", parentNoteId = "f_eng"),
            // n_dsp cloned into Exam Prep as well
            BranchEntity(branchId = "b_dsp_2", noteId = "n_dsp", parentNoteId = "f_prep"),
            BranchEntity(branchId = "b_old", noteId = "n_old", parentNoteId = "f_eng")
        )

        val attributes = listOf(
            AttributeEntity(id = "a1", noteId = "f_eng", type = AttributeType.LABEL, name = "course", value = "DSP", isInheritable = true),
            AttributeEntity(id = "a2", noteId = "n_dsp", type = AttributeType.LABEL, name = "score", value = "100"),
            AttributeEntity(id = "a3", noteId = "n_old", type = AttributeType.LABEL, name = "score", value = "9"),
            AttributeEntity(id = "a4", noteId = "n_dsp", type = AttributeType.RELATION, name = "prereq", value = "n_linear"),
            AttributeEntity(id = "a5", noteId = "n_dsp", type = AttributeType.RELATION, name = "secretRef", value = "n_secret_target"),
            AttributeEntity(id = "a6", noteId = "n_saved", type = AttributeType.LABEL, name = "savedSearch", value = "true"),
            AttributeEntity(id = "a7", noteId = "n_saved", type = AttributeType.LABEL, name = "searchString", value = "#course=DSP dateModified>=TODAY-7")
        )

        // 1. Inherited #course=DSP + dateModified>=TODAY-7 + numeric #score>=90 matches n_dsp only
        val r1 = TriliumSearchEngine.evaluate(
            candidates = candidates,
            allActiveNotes = allActiveNotes,
            allActiveBranches = branches,
            allAttributes = attributes,
            rawQuery = """@course=DSP #score>=90 dateModified>=TODAY-7 "linear algebra" -outdated""",
            clock = fixedClock
        )
        assertEquals(listOf("n_dsp"), r1.matches.map { it.note.id })

        // 2. Quoted phrase enforces word order ("linear algebra" rejects "algebra linear")
        val rPhrase = TriliumSearchEngine.evaluate(
            candidates = candidates,
            allActiveNotes = allActiveNotes,
            allActiveBranches = branches,
            allAttributes = attributes,
            rawQuery = """"linear algebra"""",
            clock = fixedClock
        )
        assertEquals(listOf("n_dsp"), rPhrase.matches.map { it.note.id })

        // 3. in=<noteId> finds cloned n_dsp inside f_prep cleanly while f_eng returns both children
        val rSubtreePrep = TriliumSearchEngine.evaluate(
            candidates = candidates,
            allActiveNotes = allActiveNotes,
            allActiveBranches = branches,
            allAttributes = attributes,
            rawQuery = "in=f_prep",
            clock = fixedClock
        )
        assertEquals(listOf("n_dsp"), rSubtreePrep.matches.map { it.note.id })

        val rSubtreeEng = TriliumSearchEngine.evaluate(
            candidates = candidates,
            allActiveNotes = allActiveNotes,
            allActiveBranches = branches,
            allAttributes = attributes,
            rawQuery = "in=f_eng",
            clock = fixedClock
        )
        assertEquals(listOf("n_dsp", "n_old"), rSubtreeEng.matches.map { it.note.id })

        // 4. Relation matching by target title succeeds for unlocked refTarget and refuses to leak locked target title
        val rRelOk = TriliumSearchEngine.evaluate(
            candidates = candidates,
            allActiveNotes = allActiveNotes,
            allActiveBranches = branches,
            allAttributes = attributes,
            rawQuery = """~prereq*="Matrix" ~prereq^=Matrix ~prereq$=Basics""",
            clock = fixedClock
        )
        assertEquals(listOf("n_dsp"), rRelOk.matches.map { it.note.id })

        val rRelLocked = TriliumSearchEngine.evaluate(
            candidates = candidates,
            allActiveNotes = allActiveNotes,
            allActiveBranches = branches,
            allAttributes = attributes,
            rawQuery = """~secretRef="Secret Formula"""",
            clock = fixedClock
        )
        assertTrue(rRelLocked.matches.isEmpty())

        // 5. Locked and trashed notes never appear even on negated/match-broad queries
        val rBroad = TriliumSearchEngine.evaluate(
            candidates = candidates,
            allActiveNotes = allActiveNotes,
            allActiveBranches = branches,
            allAttributes = attributes,
            rawQuery = "-#nonexistent_marker",
            clock = fixedClock
        )
        val matchedIds = rBroad.matches.map { it.note.id }.toSet()
        assertFalse("n_locked" in matchedIds)
        assertFalse("n_trashed" in matchedIds)

        // 6. Dynamic date YEAR-1 matches n_dsp (createdAt 2025-05-10 when today is 2026-12-15)
        val rLastYear = TriliumSearchEngine.evaluate(
            candidates = candidates,
            allActiveNotes = allActiveNotes,
            allActiveBranches = branches,
            allAttributes = attributes,
            rawQuery = "dateCreated=YEAR-1 #midsem",
            clock = fixedClock
        )
        assertEquals(listOf("n_dsp"), rLastYear.matches.map { it.note.id })

        // 7. Saved search helper detects n_saved, omits metadata from FTS tagsCache, and excludes self
        assertTrue(SavedSearchHelper.isSavedSearchNote("n_saved", attributes))
        assertEquals("#course=DSP dateModified>=TODAY-7", SavedSearchHelper.getSavedSearchQuery("n_saved", attributes))
        assertEquals(setOf("n_saved"), SavedSearchHelper.collectSavedSearchNoteIds(attributes))
        assertNull(TagsCacheBuilder.build(emptyList(), attributes.filter { it.noteId == "n_saved" }).ifEmpty { null })

        val rSavedExec = TriliumSearchEngine.evaluate(
            candidates = candidates,
            allActiveNotes = allActiveNotes,
            allActiveBranches = branches,
            allAttributes = attributes,
            rawQuery = SavedSearchHelper.getSavedSearchQuery("n_saved", attributes)!!,
            excludeNoteId = "n_saved",
            clock = fixedClock
        )
        assertEquals(listOf("n_dsp"), rSavedExec.matches.map { it.note.id })
    }

    @Test
    fun `subtree search and attribute inheritance terminate safely when raw branches contain a cycle`() {
        val root = NoteEntity(id = "n_a", isFolder = true, title = "Node A")
        val child = NoteEntity(id = "n_b", title = "Node B")
        val cyclicBranches = listOf(
            BranchEntity(branchId = "b1", noteId = "n_a", parentNoteId = null),
            BranchEntity(branchId = "b2", noteId = "n_b", parentNoteId = "n_a"),
            BranchEntity(branchId = "b3", noteId = "n_a", parentNoteId = "n_b")
        )
        val attrs = listOf(
            AttributeEntity(id = "a1", noteId = "n_a", type = AttributeType.LABEL, name = "topic", value = "graph", isInheritable = true)
        )

        val result = TriliumSearchEngine.evaluate(
            candidates = listOf(NoteWithTags(child, emptyList())),
            allActiveNotes = listOf(root, child),
            allActiveBranches = cyclicBranches,
            allAttributes = attrs,
            rawQuery = "in=n_a #topic=graph",
            clock = fixedClock
        )
        assertEquals(listOf("n_b"), result.matches.map { it.note.id })
    }
}
