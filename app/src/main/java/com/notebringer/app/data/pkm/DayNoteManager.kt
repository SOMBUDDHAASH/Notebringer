package com.notebringer.app.data.pkm

import androidx.room.withTransaction
import com.notebringer.app.data.backup.VaultMutationCoordinator
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.dao.AttributeDao
import com.notebringer.app.data.local.dao.BranchDao
import com.notebringer.app.data.local.dao.FolderDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.PageDao
import com.notebringer.app.data.local.dao.StrokeLayerDao
import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.FolderEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.PageMode
import com.notebringer.app.data.local.entity.PageSize
import com.notebringer.app.data.local.entity.PaperTemplate
import com.notebringer.app.data.local.entity.PaperTheme
import com.notebringer.app.data.local.entity.StrokeLayerEntity
import com.notebringer.app.data.local.entity.newVaultId
import com.notebringer.app.data.local.storage.VaultStorageManager
import com.notebringer.app.data.repository.TagsCacheSyncHelper
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

data class DayNoteHierarchyResolution(
    val journalRootId: String?,
    val yearNoteId: String?,
    val monthNoteId: String?,
    val existingDayNoteId: String?
)

/**
 * Pure-Kotlin Day Note lookup & date-formatting rules matching Trilium's `calendarRoot -> YYYY -> MM -> YYYY-MM-DD`
 * convention over `branches` and `attributes`. Shared across JVM tests and Room persistence.
 */
object DayNoteHierarchyPlanner {
    const val CALENDAR_ROOT_LABEL = "calendarRoot"
    const val YEAR_LABEL = "year"
    const val MONTH_LABEL = "month"
    const val DATE_NOTE_LABEL = "dateNote"

    fun yearTitle(date: LocalDate): String = "%04d".format(date.year)

    fun monthTitle(date: LocalDate): String = "%02d".format(date.monthValue)

    fun monthAttrValue(date: LocalDate): String = "%04d-%02d".format(date.year, date.monthValue)

    fun dayIsoString(date: LocalDate): String = date.toString()

    fun resolveExistingDayNoteDates(
        activeNotes: List<NoteEntity>,
        attributes: List<AttributeEntity>
    ): Map<LocalDate, String> {
        val activeIds = activeNotes.asSequence()
            .filterNot { it.isTrashed }
            .mapTo(HashSet()) { it.id }
        val result = LinkedHashMap<LocalDate, String>()
        for (attr in attributes) {
            if (attr.type != AttributeType.LABEL) continue
            if (!attr.name.equals(DATE_NOTE_LABEL, ignoreCase = true)) continue
            if (attr.noteId !in activeIds) continue
            val parsed = runCatching { LocalDate.parse(attr.value.trim()) }.getOrNull() ?: continue
            result.putIfAbsent(parsed, attr.noteId)
        }
        return result
    }

    fun resolveExistingHierarchy(
        date: LocalDate,
        activeNotes: List<NoteEntity>,
        activeBranches: List<BranchEntity>,
        allAttributes: List<AttributeEntity>
    ): DayNoteHierarchyResolution {
        val activeById = activeNotes.filterNot { it.isTrashed }.associateBy { it.id }
        val attrsByNoteId = allAttributes.groupBy { it.noteId }
        val childrenByParent = activeBranches
            .filter { it.noteId in activeById }
            .groupBy { it.parentNoteId }

        fun findLabelValue(noteId: String, labelName: String): String? =
            attrsByNoteId[noteId].orEmpty().firstOrNull {
                it.type == AttributeType.LABEL && it.name.equals(labelName, ignoreCase = true)
            }?.value?.trim()

        val journalRoot = activeById.values.firstOrNull { note ->
            val rootVal = findLabelValue(note.id, CALENDAR_ROOT_LABEL)
            rootVal != null && (rootVal.isEmpty() || rootVal.equals("true", ignoreCase = true) || rootVal == "1")
        }

        val yearStr = yearTitle(date)
        val yearNote = journalRoot?.let { j ->
            childrenByParent[j.id].orEmpty()
                .mapNotNull { activeById[it.noteId] }
                .firstOrNull { child ->
                    findLabelValue(child.id, YEAR_LABEL) == yearStr || child.title == yearStr
                }
        }

        val monthStr = monthTitle(date)
        val monthAttr = monthAttrValue(date)
        val monthNote = yearNote?.let { y ->
            childrenByParent[y.id].orEmpty()
                .mapNotNull { activeById[it.noteId] }
                .firstOrNull { child ->
                    findLabelValue(child.id, MONTH_LABEL) == monthAttr || child.title == monthStr
                }
        }

        val dayIso = dayIsoString(date)
        val dayNoteUnderMonth = monthNote?.let { m ->
            childrenByParent[m.id].orEmpty()
                .mapNotNull { activeById[it.noteId] }
                .firstOrNull { child ->
                    findLabelValue(child.id, DATE_NOTE_LABEL) == dayIso || child.title == dayIso
                }
        }
        val dayNoteAnywhere = dayNoteUnderMonth ?: activeById.values.firstOrNull { note ->
            findLabelValue(note.id, DATE_NOTE_LABEL) == dayIso
        }

        return DayNoteHierarchyResolution(
            journalRootId = journalRoot?.id,
            yearNoteId = yearNote?.id,
            monthNoteId = monthNote?.id,
            existingDayNoteId = dayNoteAnywhere?.id
        )
    }
}

/**
 * Atomically resolves or creates Trilium-compatible Day Notes (`Journal -> YYYY -> MM -> YYYY-MM-DD`)
 * over canonical `branches` and `attributes` without bumping Room `version = 3`.
 */
@Singleton
class DayNoteManager @Inject constructor(
    private val database: NotebringerDatabase,
    private val noteDao: NoteDao,
    private val folderDao: FolderDao,
    private val pageDao: PageDao,
    private val strokeLayerDao: StrokeLayerDao,
    private val branchDao: BranchDao,
    private val attributeDao: AttributeDao,
    private val tagsCacheSyncHelper: TagsCacheSyncHelper,
    private val vaultStorageManager: VaultStorageManager,
    private val vaultMutationCoordinator: VaultMutationCoordinator
) {

    fun observeExistingDayNoteDates(): Flow<Map<LocalDate, String>> = combine(
        noteDao.observeActiveNoteHierarchy(),
        attributeDao.observeAllAttributes()
    ) { activeNotes, allAttrs ->
        DayNoteHierarchyPlanner.resolveExistingDayNoteDates(activeNotes, allAttrs)
    }

    suspend fun openOrCreateTodayNote(clock: Clock = Clock.systemDefaultZone()): NoteEntity =
        openOrCreateDayNote(LocalDate.now(clock))

    suspend fun openOrCreateDayNote(date: LocalDate): NoteEntity =
        vaultMutationCoordinator.withVaultWriteLock {
            var createdDayNoteId: String? = null
            val resultNote = database.withTransaction {
                val now = System.currentTimeMillis()
                val activeNotes = noteDao.getAllActiveNotes()
                val activeBranches = branchDao.getAllActiveBranches()
                val allAttributes = attributeDao.getAllAttributes()
                val resolved = DayNoteHierarchyPlanner.resolveExistingHierarchy(
                    date = date,
                    activeNotes = activeNotes,
                    activeBranches = activeBranches,
                    allAttributes = allAttributes
                )

                val existingDay = resolved.existingDayNoteId?.let { noteDao.getById(it) }
                if (existingDay != null && !existingDay.isTrashed) {
                    return@withTransaction existingDay
                }

                val journalId = resolved.journalRootId ?: createContainerNoteLocked(
                    title = "Journal",
                    parentNoteId = null,
                    labelName = DayNoteHierarchyPlanner.CALENDAR_ROOT_LABEL,
                    labelValue = "true",
                    colorArgb = JOURNAL_ACCENT_ARGB,
                    now = now
                )
                ensureLabelPresent(journalId, DayNoteHierarchyPlanner.CALENDAR_ROOT_LABEL, "true", now)

                val yearStr = DayNoteHierarchyPlanner.yearTitle(date)
                val yearId = resolved.yearNoteId ?: createContainerNoteLocked(
                    title = yearStr,
                    parentNoteId = journalId,
                    labelName = DayNoteHierarchyPlanner.YEAR_LABEL,
                    labelValue = yearStr,
                    colorArgb = JOURNAL_ACCENT_ARGB,
                    now = now
                )
                ensureLabelPresent(yearId, DayNoteHierarchyPlanner.YEAR_LABEL, yearStr, now)

                val monthTitle = DayNoteHierarchyPlanner.monthTitle(date)
                val monthAttr = DayNoteHierarchyPlanner.monthAttrValue(date)
                val monthId = resolved.monthNoteId ?: createContainerNoteLocked(
                    title = monthTitle,
                    parentNoteId = yearId,
                    labelName = DayNoteHierarchyPlanner.MONTH_LABEL,
                    labelValue = monthAttr,
                    colorArgb = JOURNAL_ACCENT_ARGB,
                    now = now
                )
                ensureLabelPresent(monthId, DayNoteHierarchyPlanner.MONTH_LABEL, monthAttr, now)

                val dayIso = DayNoteHierarchyPlanner.dayIsoString(date)
                val dayNoteId = newVaultId()
                val pageId = newVaultId()
                val layerId = newVaultId()
                val dayNote = NoteEntity(
                    id = dayNoteId,
                    folderId = null,
                    parentNoteId = null,
                    isFolder = false,
                    title = dayIso,
                    pageMode = PageMode.PAGED,
                    defaultPageSize = PageSize.A4,
                    defaultTemplate = PaperTemplate.BLANK,
                    paperTheme = PaperTheme.SYSTEM,
                    createdAt = now,
                    updatedAt = now
                )
                val firstPage = PageEntity(
                    id = pageId,
                    noteId = dayNoteId,
                    pageIndex = 0,
                    widthPt = PageSize.A4.widthPt,
                    heightPt = PageSize.A4.heightPt,
                    updatedAt = now
                )
                val firstLayer = StrokeLayerEntity(
                    id = layerId,
                    pageId = pageId,
                    noteId = dayNoteId,
                    layerOrder = 0,
                    fileRelativePath = vaultStorageManager.defaultStrokeLayerRelativePath(dayNoteId, layerId),
                    updatedAt = now
                )

                noteDao.upsert(dayNote)
                pageDao.upsert(firstPage)
                strokeLayerDao.upsert(firstLayer)
                branchDao.upsert(
                    BranchEntity(
                        branchId = newVaultId(),
                        noteId = dayNoteId,
                        parentNoteId = monthId,
                        notePosition = branchDao.nextChildPosition(monthId),
                        isExpanded = true,
                        createdAt = now,
                        updatedAt = now
                    )
                )
                ensureLabelPresent(dayNoteId, DayNoteHierarchyPlanner.DATE_NOTE_LABEL, dayIso, now)
                tagsCacheSyncHelper.syncSubtree(dayNoteId)
                createdDayNoteId = dayNoteId
                dayNote
            }

            createdDayNoteId?.let { vaultStorageManager.ensureNoteDirectory(it) }
            resultNote
        }

    private suspend fun createContainerNoteLocked(
        title: String,
        parentNoteId: String?,
        labelName: String,
        labelValue: String,
        colorArgb: Int,
        now: Long
    ): String {
        val id = newVaultId()
        val folder = FolderEntity(
            id = id,
            parentId = parentNoteId,
            name = title,
            colorArgb = colorArgb,
            createdAt = now,
            updatedAt = now
        )
        if (parentNoteId == null || folderDao.getById(parentNoteId) != null) {
            folderDao.upsert(folder)
        }
        noteDao.upsert(
            NoteEntity(
                id = id,
                folderId = null,
                parentNoteId = null,
                isFolder = true,
                title = title,
                createdAt = now,
                updatedAt = now
            )
        )
        val pos = if (parentNoteId == null) {
            branchDao.nextRootPosition()
        } else {
            branchDao.nextChildPosition(parentNoteId)
        }
        branchDao.upsert(
            BranchEntity(
                branchId = "br_$id",
                noteId = id,
                parentNoteId = parentNoteId,
                notePosition = pos,
                isExpanded = true,
                createdAt = now,
                updatedAt = now
            )
        )
        ensureLabelPresent(id, labelName, labelValue, now)
        return id
    }

    private suspend fun ensureLabelPresent(
        noteId: String,
        name: String,
        value: String,
        now: Long
    ) {
        val existing = attributeDao.findByTypeAndName(noteId, AttributeType.LABEL, name)
        if (existing == null || existing.value != value) {
            val entity = existing?.copy(value = value) ?: AttributeEntity(
                id = newVaultId(),
                noteId = noteId,
                type = AttributeType.LABEL,
                name = name,
                value = value,
                isInheritable = false,
                position = attributeDao.nextPositionForNote(noteId),
                createdAt = now
            )
            attributeDao.upsert(entity)
        }
    }

    companion object {
        private const val JOURNAL_ACCENT_ARGB = -14575885 // Clean indigo tint matching notebook palettes
    }
}
