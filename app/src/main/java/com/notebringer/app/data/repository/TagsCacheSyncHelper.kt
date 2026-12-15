package com.notebringer.app.data.repository

import com.notebringer.app.data.local.dao.AttributeDao
import com.notebringer.app.data.local.dao.BranchDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.TagDao
import com.notebringer.app.data.local.util.TagsCacheBuilder
import com.notebringer.app.data.pkm.AttributeInheritanceResolver
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps `NoteEntity.tags_cache` synchronized for FTS4 search by combining `TagEntity` names with
 * both owned and inherited `#label` attributes across cloned/nested branch hierarchies.
 */
@Singleton
class TagsCacheSyncHelper @Inject constructor(
    private val noteDao: NoteDao,
    private val tagDao: TagDao,
    private val branchDao: BranchDao,
    private val attributeDao: AttributeDao
) {
    suspend fun syncSubtree(rootNoteId: String) {
        val allNotes = noteDao.getAllActiveNotes().associateBy { it.id }
        if (rootNoteId !in allNotes) return
        val allBranches = branchDao.getAllActiveBranches()
        val allAttributes = attributeDao.getAllAttributes()
        val descendants = AttributeInheritanceResolver.collectDescendantNoteIds(rootNoteId, allBranches)
        val targets = listOf(rootNoteId) + descendants

        for (targetId in targets) {
            if (targetId !in allNotes) continue
            val tagNames = tagDao.getTagNamesForNote(targetId)
            val resolved = AttributeInheritanceResolver.resolveForNote(
                noteId = targetId,
                notesById = allNotes,
                branches = allBranches,
                attributes = allAttributes
            )
            val effectiveAttrs = resolved.allEffective.map { it.attribute }
            noteDao.updateTagsCache(targetId, TagsCacheBuilder.build(tagNames, effectiveAttrs))
        }
    }
}
