package com.notebringer.app.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.util.FtsQuerySanitizer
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
}
