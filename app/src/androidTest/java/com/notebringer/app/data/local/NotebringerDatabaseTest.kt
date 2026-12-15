package com.notebringer.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteRevisionEntity
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.util.FtsQuerySanitizer
import com.notebringer.app.data.pkm.RevisionHistoryPolicy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NotebringerDatabaseTest {

    private lateinit var database: NotebringerDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, NotebringerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun ftsSearchMatchesTitlePlainTextAndTagsWhileExcludingLockedNotes() = runTest {
        val noteDao = database.noteDao()
        noteDao.upsert(
            NoteEntity(
                id = "n1",
                title = "Digital Logic",
                plainTextCache = "IO / overline M timing diagram",
                tagsCache = "ece hardware"
            )
        )
        noteDao.upsert(
            NoteEntity(
                id = "n2",
                title = "Secret Logic",
                plainTextCache = "overline M private",
                isLocked = true
            )
        )

        val query = FtsQuerySanitizer.toPrefixQuery("overline M")!!
        val results = noteDao.searchUnlockedNotes(query).first()

        assertEquals(listOf("n1"), results.map { it.note.id })
    }

    @Test
    fun insertPageAtShiftsSubsequentPagesAndDeleteCompactsIndices() = runTest {
        val noteDao = database.noteDao()
        val pageDao = database.pageDao()
        noteDao.upsert(NoteEntity(id = "n1", title = "Multi Page"))

        pageDao.upsert(PageEntity(id = "p0", noteId = "n1", pageIndex = 0))
        pageDao.upsert(PageEntity(id = "p1", noteId = "n1", pageIndex = 1))
        pageDao.insertPageAt(PageEntity(id = "p_mid", noteId = "n1", pageIndex = 0), targetIndex = 1)

        val afterInsert = pageDao.observePagesForNote("n1").first()
        assertEquals(listOf("p0", "p_mid", "p1"), afterInsert.map { it.id })
        assertEquals(listOf(0, 1, 2), afterInsert.map { it.pageIndex })

        pageDao.deletePageAndCompact("p_mid")
        val afterDelete = pageDao.observePagesForNote("n1").first()
        assertEquals(listOf("p0", "p1"), afterDelete.map { it.id })
        assertEquals(listOf(0, 1), afterDelete.map { it.pageIndex })
    }

    @Test
    fun noteRevisionPruneKeepsLatestFifteenRevisions() = runTest {
        val noteDao = database.noteDao()
        val revisionDao = database.noteRevisionDao()
        noteDao.upsert(NoteEntity(id = "n_rev", title = "Revision Test"))

        for (i in 1..20) {
            revisionDao.insert(
                NoteRevisionEntity(
                    id = "r$i",
                    noteId = "n_rev",
                    title = "Revision $i",
                    blocksSnapshotJson = "[]",
                    createdAt = i * 1_000L
                )
            )
        }
        revisionDao.pruneOldRevisions("n_rev", RevisionHistoryPolicy.MAX_REVISIONS_PER_NOTE)

        val remaining = revisionDao.observeRevisionsForNote("n_rev").first()
        assertEquals(15, remaining.size)
        assertEquals((20 downTo 6).map { "r$it" }, remaining.map { it.id })
    }

    @Test
    fun branchDaoClonesNoteUnderTwoParentsAndAttributeDaoStoresLabelsAndRelations() = runTest {
        val noteDao = database.noteDao()
        val branchDao = database.branchDao()
        val attributeDao = database.attributeDao()

        noteDao.upsert(NoteEntity(id = "f1", isFolder = true, title = "Course A"))
        noteDao.upsert(NoteEntity(id = "f2", isFolder = true, title = "Exam Prep"))
        noteDao.upsert(NoteEntity(id = "n_shared", title = "Shared Formula Sheet"))

        branchDao.upsert(BranchEntity(branchId = "b_f1", noteId = "f1", parentNoteId = null))
        branchDao.upsert(BranchEntity(branchId = "b_f2", noteId = "f2", parentNoteId = null))
        branchDao.upsert(BranchEntity(branchId = "b_clone1", noteId = "n_shared", parentNoteId = "f1"))
        branchDao.upsert(BranchEntity(branchId = "b_clone2", noteId = "n_shared", parentNoteId = "f2"))

        assertEquals(2, branchDao.getBranchesForNote("n_shared").size)
        assertEquals(1, noteDao.observeDirectBranchChildNotes("f1").first().size)
        assertEquals(1, noteDao.observeDirectBranchChildNotes("f2").first().size)

        attributeDao.upsert(
            AttributeEntity(
                id = "a1",
                noteId = "f1",
                type = AttributeType.LABEL,
                name = "course",
                value = "DSP",
                isInheritable = true
            )
        )
        attributeDao.upsert(
            AttributeEntity(
                id = "a2",
                noteId = "n_shared",
                type = AttributeType.RELATION,
                name = "belongsTo",
                value = "f1"
            )
        )

        assertEquals(1, attributeDao.getAttributesForNote("f1").size)
        assertEquals(1, attributeDao.getIncomingRelations("f1").size)
    }
}
