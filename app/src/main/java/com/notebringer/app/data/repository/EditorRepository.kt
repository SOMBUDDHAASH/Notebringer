package com.notebringer.app.data.repository

import android.graphics.Bitmap
import android.util.LruCache
import androidx.room.withTransaction
import com.notebringer.app.core.MemoryProfile
import com.notebringer.app.data.backup.VaultMutationCoordinator
import com.notebringer.app.data.ink.InkFileCodec
import com.notebringer.app.data.ink.PersistedStroke
import com.notebringer.app.data.ink.ThumbnailGenerator
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.dao.AttributeDao
import com.notebringer.app.data.local.dao.BranchDao
import com.notebringer.app.data.local.dao.ContentBlockDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.NoteLinkDao
import com.notebringer.app.data.local.dao.NoteRevisionDao
import com.notebringer.app.data.local.dao.PageDao
import com.notebringer.app.data.local.dao.StrokeLayerDao
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteLinkEntity
import com.notebringer.app.data.local.entity.NoteRevisionEntity
import com.notebringer.app.data.local.entity.NoteWithPages
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PageSize
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.data.local.entity.StrokeLayerEntity
import com.notebringer.app.data.local.entity.newVaultId
import com.notebringer.app.data.local.storage.VaultStorageManager
import com.notebringer.app.data.markdown.AiClipboardNormalizer
import com.notebringer.app.data.markdown.MarkdownMathParser
import com.notebringer.app.data.pdf.NoteExportSnapshot
import com.notebringer.app.data.pdf.PageExportSnapshot
import com.notebringer.app.data.pdf.PdfBackgroundRenderer
import com.notebringer.app.data.pkm.AttributeInheritanceResolver
import com.notebringer.app.data.pkm.ResolvedBacklink
import com.notebringer.app.data.pkm.ResolvedNoteAttributes
import com.notebringer.app.data.pkm.RevisionHistoryPolicy
import com.notebringer.app.data.pkm.RevisionSnapshotCodec
import com.notebringer.app.domain.model.BranchBreadcrumbItem
import com.notebringer.app.domain.model.BranchTreeBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class EditorPkmGraph(
    val resolvedAttributes: ResolvedNoteAttributes,
    val backlinks: List<ResolvedBacklink>,
    val noteBranches: List<BranchEntity>,
    val breadcrumbPaths: List<List<BranchBreadcrumbItem>>,
    val childNotes: List<NoteEntity>,
    val effectiveVersioningLimit: Int
)

/**
 * Coordinates note/page Room transactions, `.ink` layer serialization, content block persistence,
 * FTS4 plain-text cache synchronization, wiki-link graph sync, lightweight text revisions,
 * page duplication/deletion, LRU-bounded stroke caching, and thumbnail generation.
 */
@Singleton
class EditorRepository @Inject constructor(
    private val database: NotebringerDatabase,
    private val noteDao: NoteDao,
    private val pageDao: PageDao,
    private val strokeLayerDao: StrokeLayerDao,
    private val contentBlockDao: ContentBlockDao,
    private val noteLinkDao: NoteLinkDao,
    private val noteRevisionDao: NoteRevisionDao,
    private val branchDao: BranchDao,
    private val attributeDao: AttributeDao,
    private val vaultStorageManager: VaultStorageManager,
    private val inkFileCodec: InkFileCodec,
    private val thumbnailGenerator: ThumbnailGenerator,
    private val pdfBackgroundRenderer: PdfBackgroundRenderer,
    private val memoryProfile: MemoryProfile,
    private val vaultMutationCoordinator: VaultMutationCoordinator
) {
    /** Bounded per-page decoded stroke cache sized adaptively (`4` pages LOW tier, `8` STANDARD). */
    private val strokeCache = object : LruCache<String, List<PersistedStroke>>(
        memoryProfile.config.decodedStrokeCachePages.coerceAtLeast(2)
    ) {}

    fun observeNoteWithPages(noteId: String): Flow<NoteWithPages?> =
        noteDao.observeNoteWithPages(noteId)

    /**
     * Lazily provisions Page 0 + Layer 0 when opening a promoted folder container note whose
     * migration record started without pages.
     */
    suspend fun ensureInitialPageIfEmpty(noteId: String) {
        vaultMutationCoordinator.withVaultWriteLock {
            val existingCount = pageDao.getPageCount(noteId)
            if (existingCount > 0) return@withVaultWriteLock
            val note = noteDao.getById(noteId) ?: return@withVaultWriteLock
            val now = System.currentTimeMillis()
            val pageId = newVaultId()
            val layerId = newVaultId()
            val firstPage = PageEntity(
                id = pageId,
                noteId = noteId,
                pageIndex = 0,
                widthPt = note.defaultPageSize.widthPt,
                heightPt = note.defaultPageSize.heightPt,
                updatedAt = now
            )
            val firstLayer = StrokeLayerEntity(
                id = layerId,
                pageId = pageId,
                noteId = noteId,
                layerOrder = 0,
                fileRelativePath = vaultStorageManager.defaultStrokeLayerRelativePath(noteId, layerId),
                updatedAt = now
            )
            vaultStorageManager.ensureNoteDirectory(noteId)
            database.withTransaction {
                if (pageDao.getPageCount(noteId) == 0) {
                    pageDao.upsert(firstPage)
                    strokeLayerDao.upsert(firstLayer)
                }
            }
        }
    }

    suspend fun loadPageStrokes(pageId: String, primaryLayer: StrokeLayerEntity?): List<PersistedStroke> {
        strokeCache.get(pageId)?.let { return it }
        val layer = primaryLayer ?: strokeLayerDao.getLayersForPage(pageId).firstOrNull()
        val decoded = if (layer == null) {
            emptyList()
        } else {
            withContext(Dispatchers.IO) {
                val file = vaultStorageManager.resolveVaultFile(layer.fileRelativePath)
                runCatching { inkFileCodec.decode(file) }.getOrDefault(emptyList())
            }
        }
        strokeCache.put(pageId, decoded)
        return decoded
    }

    fun updateCachedPageStrokes(pageId: String, strokes: List<PersistedStroke>) {
        strokeCache.put(pageId, strokes)
    }

    fun evictPageCache(pageId: String) {
        strokeCache.remove(pageId)
    }

    fun trimStrokeCache(maxPages: Int) {
        strokeCache.trimToSize(maxPages.coerceAtLeast(0))
    }

    suspend fun savePageStrokes(
        noteId: String,
        pageId: String,
        strokes: List<PersistedStroke>
    ) {
        strokeCache.put(pageId, strokes)
        vaultMutationCoordinator.withVaultWriteLock {
            vaultStorageManager.ensureNoteDirectory(noteId)

            val existingLayer = strokeLayerDao.getLayersForPage(pageId).firstOrNull()
            val layer = existingLayer ?: run {
                val newLayerId = newVaultId()
                StrokeLayerEntity(
                    id = newLayerId,
                    pageId = pageId,
                    noteId = noteId,
                    layerOrder = 0,
                    fileRelativePath = vaultStorageManager.defaultStrokeLayerRelativePath(noteId, newLayerId)
                ).also { created ->
                    strokeLayerDao.upsert(created)
                }
            }

            val targetFile = vaultStorageManager.resolveVaultFile(layer.fileRelativePath)
            val byteSize = withContext(Dispatchers.IO) {
                inkFileCodec.writeAtomically(targetFile, strokes)
            }
            val now = System.currentTimeMillis()
            database.withTransaction {
                strokeLayerDao.updateStats(
                    layerId = layer.id,
                    strokeCount = strokes.size,
                    byteSize = byteSize,
                    now = now
                )
                noteDao.touchUpdatedAt(noteId, now)
            }
        }
    }

    suspend fun renameNote(noteId: String, title: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        vaultMutationCoordinator.withVaultWriteLock {
            noteDao.rename(noteId, trimmed, System.currentTimeMillis())
        }
    }

    suspend fun setPageMode(noteId: String, pageMode: PageMode) {
        vaultMutationCoordinator.withVaultWriteLock {
            noteDao.updatePageMode(noteId, pageMode, System.currentTimeMillis())
        }
    }

    suspend fun setNoteLocked(noteId: String, isLocked: Boolean) {
        vaultMutationCoordinator.withVaultWriteLock {
            noteDao.setLocked(noteId, isLocked, System.currentTimeMillis())
        }
    }

    suspend fun updateNoteDefaults(
        noteId: String,
        pageSize: PageSize,
        template: PaperTemplate,
        paperTheme: PaperTheme
    ) {
        vaultMutationCoordinator.withVaultWriteLock {
            noteDao.updateDefaults(noteId, pageSize, template, paperTheme, System.currentTimeMillis())
        }
    }

    suspend fun updatePageOverrides(
        pageId: String,
        templateOverride: PaperTemplate?,
        paperThemeOverride: PaperTheme?
    ) {
        vaultMutationCoordinator.withVaultWriteLock {
            pageDao.updateTemplateAndThemeOverride(
                pageId = pageId,
                templateOverride = templateOverride,
                paperThemeOverride = paperThemeOverride,
                now = System.currentTimeMillis()
            )
        }
    }

    suspend fun insertBlankPageAt(
        noteId: String,
        targetIndex: Int,
        templateOverride: PaperTemplate? = null,
        paperThemeOverride: PaperTheme? = null,
        widthPt: Float? = null,
        heightPt: Float? = null
    ): PageEntity? = vaultMutationCoordinator.withVaultWriteLock {
        val note = noteDao.getById(noteId) ?: return@withVaultWriteLock null
        val existingPages = if (widthPt == null || heightPt == null) {
            pageDao.getPagesForNote(noteId)
        } else {
            emptyList()
        }
        val adjacentPage = existingPages.getOrNull(targetIndex)
            ?: existingPages.getOrNull((targetIndex - 1).coerceAtLeast(0))
        val effectiveWidthPt = widthPt
            ?: if (note.defaultPageSize == PageSize.CUSTOM && adjacentPage != null) {
                adjacentPage.widthPt
            } else {
                note.defaultPageSize.widthPt
            }
        val effectiveHeightPt = heightPt
            ?: if (note.defaultPageSize == PageSize.CUSTOM && adjacentPage != null) {
                adjacentPage.heightPt
            } else {
                note.defaultPageSize.heightPt
            }

        val now = System.currentTimeMillis()
        val pageId = newVaultId()
        val layerId = newVaultId()
        val page = PageEntity(
            id = pageId,
            noteId = noteId,
            pageIndex = targetIndex,
            widthPt = effectiveWidthPt,
            heightPt = effectiveHeightPt,
            templateOverride = templateOverride,
            paperThemeOverride = paperThemeOverride,
            backgroundPdfPageIndex = null,
            updatedAt = now
        )
        val layer = StrokeLayerEntity(
            id = layerId,
            pageId = pageId,
            noteId = noteId,
            layerOrder = 0,
            fileRelativePath = vaultStorageManager.defaultStrokeLayerRelativePath(noteId, layerId),
            updatedAt = now
        )

        vaultStorageManager.ensureNoteDirectory(noteId)
        database.withTransaction {
            pageDao.insertPageAt(page, targetIndex, now)
            strokeLayerDao.upsert(layer)
            noteDao.touchUpdatedAt(noteId, now)
        }
        strokeCache.put(pageId, emptyList())
        page
    }

    suspend fun duplicatePage(noteId: String, sourcePageId: String): PageEntity? =
        vaultMutationCoordinator.withVaultWriteLock {
            val sourcePage = pageDao.getById(sourcePageId) ?: return@withVaultWriteLock null
            val sourceLayers = strokeLayerDao.getLayersForPage(sourcePageId)
            val sourceBlocks = contentBlockDao.observeBlocksForPage(sourcePageId).first()
            val now = System.currentTimeMillis()
            val newPageId = newVaultId()
            val targetIndex = sourcePage.pageIndex + 1

            val clonedPage = sourcePage.copy(
                id = newPageId,
                pageIndex = targetIndex,
                updatedAt = now
            )

            vaultStorageManager.ensureNoteDirectory(noteId)
            val clonedLayers = mutableListOf<StrokeLayerEntity>()
            withContext(Dispatchers.IO) {
                if (sourceLayers.isEmpty()) {
                    val layerId = newVaultId()
                    clonedLayers += StrokeLayerEntity(
                        id = layerId,
                        pageId = newPageId,
                        noteId = noteId,
                        layerOrder = 0,
                        fileRelativePath = vaultStorageManager.defaultStrokeLayerRelativePath(noteId, layerId),
                        updatedAt = now
                    )
                } else {
                    sourceLayers.forEach { srcLayer ->
                        val newLayerId = newVaultId()
                        val newPath = vaultStorageManager.defaultStrokeLayerRelativePath(noteId, newLayerId)
                        val srcFile = vaultStorageManager.resolveVaultFile(srcLayer.fileRelativePath)
                        val dstFile = vaultStorageManager.resolveVaultFile(newPath)
                        if (srcFile.exists()) {
                            srcFile.copyTo(dstFile, overwrite = true)
                        }
                        clonedLayers += srcLayer.copy(
                            id = newLayerId,
                            pageId = newPageId,
                            fileRelativePath = newPath,
                            updatedAt = now
                        )
                    }
                }
            }

            val clonedBlocks = sourceBlocks.map { srcBlock ->
                srcBlock.copy(
                    id = newVaultId(),
                    pageId = newPageId,
                    createdAt = now,
                    updatedAt = now
                )
            }

            database.withTransaction {
                pageDao.insertPageAt(clonedPage, targetIndex, now)
                clonedLayers.forEach { strokeLayerDao.upsert(it) }
                clonedBlocks.forEach { contentBlockDao.upsert(it) }
                if (clonedBlocks.isNotEmpty()) {
                    syncPlainTextCacheInternal(noteId, now)
                } else {
                    noteDao.touchUpdatedAt(noteId, now)
                }
            }
            strokeCache.get(sourcePageId)?.let { cached ->
                strokeCache.put(newPageId, cached)
            }
            clonedPage
        }

    suspend fun reorderPages(noteId: String, orderedPageIds: List<String>) {
        vaultMutationCoordinator.withVaultWriteLock {
            val now = System.currentTimeMillis()
            database.withTransaction {
                pageDao.reorderPages(noteId, orderedPageIds, now)
                noteDao.touchUpdatedAt(noteId, now)
            }
        }
    }

    /**
     * Deletes a page and its orphaned `.ink` files unless it is the last remaining page in the note.
     */
    suspend fun deletePage(noteId: String, pageId: String): Boolean =
        vaultMutationCoordinator.withVaultWriteLock {
            val deletedPaths = database.withTransaction {
                val pageCount = pageDao.getPageCount(noteId)
                if (pageCount <= 1) return@withTransaction null
                val relativePaths = strokeLayerDao.getFilePathsForPage(pageId)
                val now = System.currentTimeMillis()
                pageDao.deletePageAndCompact(pageId)
                syncPlainTextCacheInternal(noteId, now)
                syncOutgoingWikiLinksInternal(noteId, now)
                relativePaths
            } ?: return@withVaultWriteLock false

            strokeCache.remove(pageId)
            withContext(Dispatchers.IO) {
                deletedPaths.forEach { rel ->
                    runCatching {
                        val f = vaultStorageManager.resolveVaultFile(rel)
                        if (f.exists()) f.delete()
                    }
                }
            }
            true
        }

    suspend fun persistBlockMutations(
        noteId: String,
        upserts: List<ContentBlockEntity>,
        deletes: List<String>
    ) {
        if (upserts.isEmpty() && deletes.isEmpty()) return
        vaultMutationCoordinator.withVaultWriteLock {
            val now = System.currentTimeMillis()
            database.withTransaction {
                upserts.forEach { contentBlockDao.upsert(it) }
                deletes.forEach { contentBlockDao.deleteById(it) }
                syncPlainTextCacheInternal(noteId, now)
                syncOutgoingWikiLinksInternal(noteId, now)
            }
        }
    }

    fun observeBacklinks(targetNoteId: String): Flow<List<NoteEntity>> =
        noteLinkDao.observeBacklinks(targetNoteId)

    fun observeRevisions(noteId: String): Flow<List<NoteRevisionEntity>> =
        noteRevisionDao.observeRevisionsForNote(noteId)

    fun observeEditorPkmGraph(
        noteId: String,
        preferredBranchId: String? = null
    ): Flow<EditorPkmGraph> = combine(
        noteDao.observeActiveNoteHierarchy(),
        branchDao.observeAllActiveBranches(),
        attributeDao.observeAllAttributes(),
        noteLinkDao.observeBacklinks(noteId)
    ) { allNotes, allBranches, allAttributes, wikiLinkSources ->
        val notesById = allNotes.associateBy { it.id }
        val resolvedAttributes = AttributeInheritanceResolver.resolveForNote(
            noteId = noteId,
            notesById = notesById,
            branches = allBranches,
            attributes = allAttributes
        )
        val wikiSourceIds = wikiLinkSources.mapTo(HashSet()) { it.id }
        val backlinks = AttributeInheritanceResolver.resolveBacklinks(
            targetNoteId = noteId,
            notesById = notesById,
            wikiLinkSourceIds = wikiSourceIds,
            allAttributes = allAttributes
        )
        val noteBranches = allBranches.filter { it.noteId == noteId }
        val breadcrumbPaths = BranchTreeBuilder.getBreadcrumbPaths(
            noteId = noteId,
            notesById = notesById,
            branches = allBranches,
            preferredBranchId = preferredBranchId
        )
        val childIds = allBranches
            .filter { it.parentNoteId == noteId }
            .sortedBy { it.notePosition }
            .map { it.noteId }
            .distinct()
        val childNotes = childIds.mapNotNull { notesById[it] }
        val limit = AttributeInheritanceResolver.resolveVersioningLimit(resolvedAttributes)

        EditorPkmGraph(
            resolvedAttributes = resolvedAttributes,
            backlinks = backlinks,
            noteBranches = noteBranches,
            breadcrumbPaths = breadcrumbPaths,
            childNotes = childNotes,
            effectiveVersioningLimit = limit
        )
    }

    suspend fun linkNotesDirectly(sourceNoteId: String, targetNoteId: String) {
        if (sourceNoteId == targetNoteId) return
        noteLinkDao.insertLinks(
            listOf(
                NoteLinkEntity(
                    sourceNoteId = sourceNoteId,
                    targetNoteId = targetNoteId,
                    createdAt = System.currentTimeMillis()
                )
            )
        )
    }

    suspend fun maybeCaptureTextRevision(noteId: String, force: Boolean = false) {
        vaultMutationCoordinator.withVaultWriteLock {
            val now = System.currentTimeMillis()
            database.withTransaction {
                captureTextRevisionInTransactionIfNeeded(noteId = noteId, now = now, force = force)
            }
        }
    }

    private suspend fun captureTextRevisionInTransactionIfNeeded(
        noteId: String,
        now: Long,
        force: Boolean
    ) {
        val note = noteDao.getById(noteId) ?: return
        val blocks = contentBlockDao.getAllBlocksForNote(noteId)
        val snapshotJson = RevisionSnapshotCodec.encodeTextBlocks(blocks)
        val latest = noteRevisionDao.getLatestRevision(noteId)
        val shouldCapture = if (force) {
            latest == null ||
                latest.title.trim() != note.title.trim() ||
                latest.blocksSnapshotJson != snapshotJson
        } else {
            RevisionHistoryPolicy.shouldCaptureAutoRevision(
                latestRevision = latest,
                currentTitle = note.title,
                currentSnapshotJson = snapshotJson,
                nowEpochMs = now
            )
        }
        if (!shouldCapture) return

        val allNotes = noteDao.getAllActiveNotes().associateBy { it.id }
        val allBranches = branchDao.getAllActiveBranches()
        val allAttributes = attributeDao.getAllAttributes()
        val resolvedAttrs = AttributeInheritanceResolver.resolveForNote(
            noteId = noteId,
            notesById = allNotes,
            branches = allBranches,
            attributes = allAttributes
        )
        val revisionLimit = AttributeInheritanceResolver.resolveVersioningLimit(resolvedAttrs)

        noteRevisionDao.insert(
            NoteRevisionEntity(
                id = newVaultId(),
                noteId = noteId,
                title = note.title,
                blocksSnapshotJson = snapshotJson,
                createdAt = now
            )
        )
        noteRevisionDao.pruneOldRevisions(noteId, revisionLimit)
    }

    suspend fun restoreTextRevision(noteId: String, revisionId: String): List<ContentBlockEntity>? =
        vaultMutationCoordinator.withVaultWriteLock {
            database.withTransaction {
                val revision = noteRevisionDao.getById(revisionId) ?: return@withTransaction null
                if (revision.noteId != noteId) return@withTransaction null
                val pages = pageDao.getPagesForNote(noteId)
                val fallbackPageId = pages.firstOrNull()?.id ?: return@withTransaction null
                val validPageIds = pages.mapTo(HashSet()) { it.id }
                val now = System.currentTimeMillis()

                // Capture current state inside the same transaction so restore never interleaves with autosave
                captureTextRevisionInTransactionIfNeeded(noteId = noteId, now = now, force = true)

                val decodedSnapshots = RevisionSnapshotCodec.decodeTextBlocks(revision.blocksSnapshotJson)
                val restoredBlocks = decodedSnapshots.map { snap ->
                    ContentBlockEntity(
                        id = snap.id,
                        pageId = if (snap.pageId in validPageIds) snap.pageId else fallbackPageId,
                        noteId = noteId,
                        type = snap.type,
                        placement = snap.placement,
                        xPt = snap.xPt,
                        yPt = snap.yPt,
                        widthPt = snap.widthPt,
                        heightPt = snap.heightPt,
                        rotationDeg = snap.rotationDeg,
                        zIndex = snap.zIndex,
                        rawContent = snap.rawContent,
                        isEditingRaw = false,
                        sourceApp = snap.sourceApp,
                        createdAt = now,
                        updatedAt = now
                    )
                }

                if (revision.title.isNotBlank()) {
                    noteDao.rename(noteId, revision.title.trim(), now)
                }
                contentBlockDao.deleteTextAndMarkdownBlocksForNote(noteId)
                restoredBlocks.forEach { contentBlockDao.upsert(it) }
                syncPlainTextCacheInternal(noteId, now)
                syncOutgoingWikiLinksInternal(noteId, now)
                contentBlockDao.getAllBlocksForNote(noteId)
            }
        }

    private suspend fun syncPlainTextCacheInternal(noteId: String, now: Long) {
        val rawSegments = contentBlockDao.getAllRawTextForNote(noteId)
        val combined = rawSegments.joinToString("\n\n") {
            AiClipboardNormalizer.toSearchablePlainText(it)
        }.trim()
        noteDao.updatePlainTextCache(noteId, combined, now)
    }

    private suspend fun syncOutgoingWikiLinksInternal(noteId: String, now: Long) {
        val rawSegments = contentBlockDao.getAllRawTextForNote(noteId)
        val targetTitles = rawSegments
            .flatMap { MarkdownMathParser.extractWikiLinkTargets(it) }
            .distinctBy { it.lowercase() }

        noteLinkDao.deleteOutgoingLinks(noteId)
        if (targetTitles.isEmpty()) return

        val links = targetTitles.mapNotNull { title ->
            val target = noteDao.findActiveNoteByTitle(title)
            if (target != null && target.id != noteId) {
                NoteLinkEntity(
                    sourceNoteId = noteId,
                    targetNoteId = target.id,
                    createdAt = now
                )
            } else {
                null
            }
        }
        if (links.isNotEmpty()) {
            noteLinkDao.insertLinks(links)
        }
    }

    suspend fun clearPageStrokes(noteId: String, pageId: String) {
        savePageStrokes(noteId, pageId, emptyList())
    }

    suspend fun loadPdfDisplayPage(
        relativePath: String,
        pdfPageIndex: Int,
        requestedLongestEdgePx: Int
    ): Bitmap? = pdfBackgroundRenderer.renderDisplayPage(
        relativePath = relativePath,
        pageIndex = pdfPageIndex,
        requestedLongestEdgePx = requestedLongestEdgePx
    )

    suspend fun getNoteExportSnapshot(
        noteId: String,
        systemInDarkTheme: Boolean,
        amoledDarkPaper: Boolean,
        invertPdfInDarkPaper: Boolean
    ): NoteExportSnapshot? = withContext(Dispatchers.IO) {
        val noteWithPages = noteDao.observeNoteWithPages(noteId).first() ?: return@withContext null
        val pageSnapshots = noteWithPages.pages
            .sortedBy { it.page.pageIndex }
            .map { pwc ->
                val strokes = loadPageStrokes(pwc.page.id, pwc.strokeLayers.firstOrNull())
                PageExportSnapshot(
                    page = pwc.page,
                    strokes = strokes,
                    blocks = pwc.contentBlocks.sortedBy { it.zIndex }
                )
            }
        NoteExportSnapshot(
            note = noteWithPages.note,
            pages = pageSnapshots,
            systemInDarkTheme = systemInDarkTheme,
            amoledDarkPaper = amoledDarkPaper,
            invertPdfInDarkPaper = invertPdfInDarkPaper
        )
    }

    suspend fun generateAndSaveThumbnail(
        noteId: String,
        firstPage: PageEntity,
        firstPageStrokes: List<PersistedStroke>,
        template: PaperTemplate,
        paperTheme: PaperTheme,
        systemInDarkTheme: Boolean,
        amoledDarkPaper: Boolean
    ) {
        vaultMutationCoordinator.withVaultWriteLock {
            val pdfRelPath = noteDao.getById(noteId)?.sourcePdfRelativePath
            val pdfBgBitmap = if (firstPage.backgroundPdfPageIndex != null && !pdfRelPath.isNullOrBlank()) {
                pdfBackgroundRenderer.renderDisplayPage(
                    relativePath = pdfRelPath,
                    pageIndex = firstPage.backgroundPdfPageIndex,
                    requestedLongestEdgePx = 720
                )
            } else {
                null
            }
            val relPath = vaultStorageManager.defaultThumbnailRelativePath(noteId)
            val file = vaultStorageManager.resolveVaultFile(relPath)
            thumbnailGenerator.writeThumbnailWebpAtomically(
                targetFile = file,
                page = firstPage,
                strokes = firstPageStrokes,
                template = template,
                paperTheme = paperTheme,
                systemInDarkTheme = systemInDarkTheme,
                amoledDarkPaper = amoledDarkPaper,
                pdfBackgroundBitmap = pdfBgBitmap
            )
            noteDao.updateThumbnailPath(noteId, relPath, System.currentTimeMillis())
        }
    }

    companion object {
        private const val MAX_CACHED_PAGES = 24
    }
}
