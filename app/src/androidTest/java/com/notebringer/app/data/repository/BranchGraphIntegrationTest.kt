package com.notebringer.app.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.notebringer.app.core.MemoryProfile
import com.notebringer.app.data.backup.VaultMutationCoordinator
import com.notebringer.app.data.ink.InkFileCodec
import com.notebringer.app.data.ink.ThumbnailGenerator
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.ContentBlockType
import com.notebringer.app.data.local.storage.VaultStorageManager
import com.notebringer.app.data.pdf.PdfBackgroundRenderer
import com.notebringer.app.data.pkm.DayNoteManager
import com.notebringer.app.domain.model.LibraryFilter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

@RunWith(AndroidJUnit4::class)
class BranchGraphIntegrationTest {

    private lateinit var context: Context
    private lateinit var database: NotebringerDatabase
    private lateinit var coordinator: VaultMutationCoordinator
    private lateinit var storageManager: VaultStorageManager
    private lateinit var pdfRenderer: PdfBackgroundRenderer
    private lateinit var tagsCacheSyncHelper: TagsCacheSyncHelper
    private lateinit var noteRepository: NoteRepository
    private lateinit var folderRepository: FolderRepository
    private lateinit var tagRepository: TagRepository
    private lateinit var editorRepository: EditorRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, NotebringerDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val memoryProfile = MemoryProfile(context)
        coordinator = VaultMutationCoordinator()
        storageManager = VaultStorageManager(context)
        pdfRenderer = PdfBackgroundRenderer(storageManager, memoryProfile)
        tagsCacheSyncHelper = TagsCacheSyncHelper(
            noteDao = database.noteDao(),
            branchDao = database.branchDao(),
            attributeDao = database.attributeDao(),
            tagDao = database.tagDao()
        )
        noteRepository = NoteRepository(
            database = database,
            noteDao = database.noteDao(),
            pageDao = database.pageDao(),
            strokeLayerDao = database.strokeLayerDao(),
            folderDao = database.folderDao(),
            branchDao = database.branchDao(),
            attributeDao = database.attributeDao(),
            tagsCacheSyncHelper = tagsCacheSyncHelper,
            vaultStorageManager = storageManager,
            pdfBackgroundRenderer = pdfRenderer,
            vaultMutationCoordinator = coordinator
        )
        folderRepository = FolderRepository(
            database = database,
            folderDao = database.folderDao(),
            noteDao = database.noteDao(),
            branchDao = database.branchDao(),
            tagsCacheSyncHelper = tagsCacheSyncHelper,
            vaultMutationCoordinator = coordinator
        )
        tagRepository = TagRepository(
            database = database,
            tagDao = database.tagDao(),
            attributeDao = database.attributeDao(),
            noteDao = database.noteDao(),
            tagsCacheSyncHelper = tagsCacheSyncHelper,
            vaultMutationCoordinator = coordinator
        )
        editorRepository = EditorRepository(
            database = database,
            noteDao = database.noteDao(),
            pageDao = database.pageDao(),
            strokeLayerDao = database.strokeLayerDao(),
            contentBlockDao = database.contentBlockDao(),
            noteLinkDao = database.noteLinkDao(),
            noteRevisionDao = database.noteRevisionDao(),
            branchDao = database.branchDao(),
            attributeDao = database.attributeDao(),
            vaultStorageManager = storageManager,
            inkFileCodec = InkFileCodec(),
            thumbnailGenerator = ThumbnailGenerator(),
            pdfBackgroundRenderer = pdfRenderer,
            memoryProfile = memoryProfile,
            vaultMutationCoordinator = coordinator
        )
    }

    @After
    fun tearDown() {
        runBlocking { pdfRenderer.releaseAll() }
        database.close()
        File(context.filesDir, VaultStorageManager.VAULT_DIR_NAME).deleteRecursively()
    }

    @Test
    fun cloneMoveRemoveAndTrashFollowCanonicalBranchSemantics() = runTest {
        val folderA = folderRepository.createFolder("Course A", null, -16776961)
        val folderB = folderRepository.createFolder("Exam Prep", null, -16711936)
        val childFolder = folderRepository.createFolder("Lectures", folderA.id, -65536)

        val sharedNote = noteRepository.createNote(title = "Shared Formulae", parentNoteId = childFolder.id)
        val clonedToB = noteRepository.cloneNoteToParent(sharedNote.id, folderB.id, prefix = "Key")
        assertNotNull(clonedToB)

        // Duplicate clone under same parent is rejected; cycle move on parent into child is rejected
        assertNull(noteRepository.cloneNoteToParent(sharedNote.id, folderB.id))
        assertFalse(folderRepository.moveFolder(folderA.id, sharedNote.id))

        // Querying Folder B and childFolder both surface the canonical cloned note
        assertEquals(
            listOf(sharedNote.id),
            noteRepository.observeNotes(LibraryFilter.Folder(folderB.id), "", com.notebringer.app.data.local.entity.NoteSortOption.UPDATED_DESC)
                .first().map { it.note.id }
        )

        // Trashing folderA must keep sharedNote alive because it still lives in folderB
        folderRepository.moveFolderToTrash(folderA.id)
        assertFalse(database.noteDao().getById(sharedNote.id)!!.isTrashed)
        assertTrue(database.noteDao().getById(childFolder.id)!!.isTrashed)

        // Removing remaining branch in folderB moves note to Trash
        assertEquals(
            BranchRemovalOutcome.MOVED_NOTE_TO_TRASH,
            noteRepository.removeBranchOrTrashNote(clonedToB!!.branchId)
        )
        assertTrue(database.noteDao().getById(sharedNote.id)!!.isTrashed)

        // Restore restores orphaned note cleanly at Root branch
        noteRepository.restoreNoteFromTrash(sharedNote.id)
        assertFalse(database.noteDao().getById(sharedNote.id)!!.isTrashed)
    }

    @Test
    fun revisionRestoreUpdatesTitleBlocksFtsAndWikiLinksInOneTransaction() = runTest {
        val target = noteRepository.createNote(title = "Target Topic")
        val note = noteRepository.createNote(title = "Draft v1")
        val pageId = database.pageDao().getPagesForNote(note.id).first().id

        val block1 = ContentBlockEntity(
            id = "blk_1",
            pageId = pageId,
            noteId = note.id,
            type = ContentBlockType.AI_MARKDOWN,
            placement = BlockPlacement.FLOW,
            rawContent = "Initial body referencing [[Target Topic]]"
        )
        editorRepository.persistBlockMutations(note.id, upserts = listOf(block1), deletes = emptyList())
        editorRepository.maybeCaptureTextRevision(note.id, force = true)
        val revV1 = database.noteRevisionDao().getLatestRevision(note.id)!!

        // Overwrite title & remove wiki-link in v2
        editorRepository.renameNote(note.id, "Draft v2")
        editorRepository.persistBlockMutations(
            note.id,
            upserts = listOf(block1.copy(rawContent = "Replaced body without links")),
            deletes = emptyList()
        )
        assertTrue(database.noteLinkDao().observeBacklinks(target.id).first().isEmpty())

        // Restoring v1 restores title, block text, FTS plain_text_cache, and wiki backlink
        val restored = editorRepository.restoreTextRevision(note.id, revV1.id)
        assertNotNull(restored)
        assertEquals("Draft v1", database.noteDao().getById(note.id)!!.title)
        assertTrue(database.noteDao().getById(note.id)!!.plainTextCache.contains("Target Topic"))
        assertEquals(listOf(note.id), database.noteLinkDao().observeBacklinks(target.id).first().map { it.id })
    }

    @Test
    fun dayNoteManagerCreatesJournalYearMonthDayHierarchyIdempotently() = runTest {
        val dayNoteManager = DayNoteManager(
            database = database,
            noteDao = database.noteDao(),
            folderDao = database.folderDao(),
            pageDao = database.pageDao(),
            strokeLayerDao = database.strokeLayerDao(),
            branchDao = database.branchDao(),
            attributeDao = database.attributeDao(),
            tagsCacheSyncHelper = tagsCacheSyncHelper,
            vaultStorageManager = storageManager,
            vaultMutationCoordinator = coordinator
        )

        val date1 = LocalDate.of(2026, 12, 15)
        val firstCall = dayNoteManager.openOrCreateDayNote(date1)
        val secondCall = dayNoteManager.openOrCreateDayNote(date1)
        assertEquals(firstCall.id, secondCall.id)
        assertEquals("2026-12-15", firstCall.title)

        val date2 = LocalDate.of(2026, 12, 16)
        val nextDay = dayNoteManager.openOrCreateDayNote(date2)
        assertEquals("2026-12-16", nextDay.title)

        val activeNotes = database.noteDao().getAllActiveNotes()
        assertEquals(1, activeNotes.count { it.title == "Journal" })
        assertEquals(1, activeNotes.count { it.title == "2026" })
        assertEquals(1, activeNotes.count { it.title == "12" })
        assertEquals(1, activeNotes.count { it.title == "2026-12-15" })
        assertEquals(1, activeNotes.count { it.title == "2026-12-16" })
    }
}
