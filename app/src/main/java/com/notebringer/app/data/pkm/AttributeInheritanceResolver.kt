package com.notebringer.app.data.pkm

import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity

data class ResolvedAttribute(
    val attribute: AttributeEntity,
    val isInherited: Boolean,
    val sourceNoteId: String,
    val sourceNoteTitle: String
)

data class ResolvedNoteAttributes(
    val noteId: String,
    val owned: List<AttributeEntity>,
    val inherited: List<ResolvedAttribute>,
    val allEffective: List<ResolvedAttribute>
) {
    val ownedLabels: List<AttributeEntity>
        get() = owned.filter { it.type == AttributeType.LABEL }

    val ownedRelations: List<AttributeEntity>
        get() = owned.filter { it.type == AttributeType.RELATION }

    val inheritedLabels: List<ResolvedAttribute>
        get() = inherited.filter { it.attribute.type == AttributeType.LABEL }

    val inheritedRelations: List<ResolvedAttribute>
        get() = inherited.filter { it.attribute.type == AttributeType.RELATION }

    fun getLabelValue(name: String): String? {
        val cleaned = name.trim().removePrefix("#")
        if (cleaned.isEmpty()) return null
        owned.firstOrNull {
            it.type == AttributeType.LABEL && it.name.equals(cleaned, ignoreCase = true)
        }?.let { return it.value }

        return inherited.firstOrNull {
            it.attribute.type == AttributeType.LABEL && it.attribute.name.equals(cleaned, ignoreCase = true)
        }?.attribute?.value
    }

    fun hasLabel(name: String, expectedValue: String? = null): Boolean {
        val cleaned = name.trim().removePrefix("#")
        if (cleaned.isEmpty()) return false
        return allEffective.any { item ->
            item.attribute.type == AttributeType.LABEL &&
                item.attribute.name.equals(cleaned, ignoreCase = true) &&
                (expectedValue == null || item.attribute.value.equals(expectedValue, ignoreCase = true))
        }
    }
}

data class ResolvedBacklink(
    val sourceNote: NoteEntity,
    val viaWikiLink: Boolean,
    val relationNames: List<String>
)

/**
 * Pure-Kotlin port of TriliumNext's attribute inheritance & ancestor resolution (`BNote.__getAttributes`).
 *
 * Walks all parent [BranchEntity] placements up to root and resolves `~template` / `~inherit`
 * relations with cycle protection so cloned DAG notes and deep subtrees propagate `#inheritable`
 * labels and relations deterministically without infinite loops or duplicates.
 */
object AttributeInheritanceResolver {

    const val VERSIONING_LIMIT_LABEL = "versioningLimit"
    private const val MAX_VERSIONING_LIMIT = 200
    private val TEMPLATE_RELATION_NAMES = setOf("template", "inherit")
    private val NON_INHERITED_TEMPLATE_MARKERS = setOf("template", "workspacetemplate")

    fun resolveForNote(
        noteId: String,
        notesById: Map<String, NoteEntity>,
        branches: List<BranchEntity>,
        attributes: List<AttributeEntity>
    ): ResolvedNoteAttributes {
        val targetNote = notesById[noteId]
        if (targetNote == null || targetNote.isTrashed) {
            return ResolvedNoteAttributes(
                noteId = noteId,
                owned = emptyList(),
                inherited = emptyList(),
                allEffective = emptyList()
            )
        }

        val activeBranches = branches.filter { branch ->
            val n = notesById[branch.noteId]
            val p = branch.parentNoteId?.let { notesById[it] }
            n != null && !n.isTrashed && (branch.parentNoteId == null || (p != null && !p.isTrashed))
        }

        val notesWithExplicitBranch = activeBranches.mapTo(HashSet()) { it.noteId }
        val parentIdsByChildId = HashMap<String, MutableList<String>>()
        for (branch in activeBranches) {
            val pid = branch.parentNoteId ?: continue
            val list = parentIdsByChildId.getOrPut(branch.noteId) { mutableListOf() }
            if (pid !in list) list += pid
        }
        // Fallback only when a unit test or unmigrated row has zero BranchEntity records at all
        for ((id, note) in notesById) {
            if (note.isTrashed || id in notesWithExplicitBranch) continue
            val fallbackParent = note.parentNoteId ?: note.folderId
            if (fallbackParent != null && fallbackParent != id) {
                val p = notesById[fallbackParent]
                if (p != null && !p.isTrashed) {
                    parentIdsByChildId[id] = mutableListOf(fallbackParent)
                }
            }
        }

        val attrsByNoteId = attributes
            .groupBy { it.noteId }
            .mapValues { (_, list) ->
                list.sortedWith(compareBy<AttributeEntity> { it.position }.thenBy { it.name.lowercase() })
            }

        val cache = HashMap<String, List<ResolvedAttribute>>()

        fun resolveRecursive(currentId: String, path: Set<String>): List<ResolvedAttribute> {
            if (currentId in path) return emptyList()
            if (path.isEmpty()) {
                cache[currentId]?.let { return it }
            }

            val nextPath = path + currentId
            val candidateEntries = mutableListOf<ResolvedAttribute>()
            val ownAttrs = attrsByNoteId[currentId].orEmpty()
            val ownTitle = notesById[currentId]?.title?.ifBlank { "Untitled Note" } ?: ""

            for (attr in ownAttrs) {
                candidateEntries += ResolvedAttribute(
                    attribute = attr,
                    isInherited = false,
                    sourceNoteId = currentId,
                    sourceNoteTitle = ownTitle
                )
            }

            val parentIds = parentIdsByChildId[currentId].orEmpty()
            for (parentId in parentIds) {
                val parentEffective = resolveRecursive(parentId, nextPath)
                for (entry in parentEffective) {
                    if (entry.attribute.isInheritable) {
                        candidateEntries += entry.copy(isInherited = true)
                    }
                }
            }

            // Support Trilium `~template` / `~inherit` relation inheritance (direct or inherited)
            val templateEntries = mutableListOf<ResolvedAttribute>()
            for (entry in candidateEntries) {
                val attr = entry.attribute
                if (attr.type == AttributeType.RELATION && attr.name.lowercase() in TEMPLATE_RELATION_NAMES) {
                    val templateNoteId = attr.value.trim()
                    if (templateNoteId.isNotEmpty() && notesById[templateNoteId]?.isTrashed == false) {
                        val templateTitle = notesById[templateNoteId]?.title?.ifBlank { "Template" } ?: "Template"
                        val resolvedTemplate = resolveRecursive(templateNoteId, nextPath)
                        for (tEntry in resolvedTemplate) {
                            val isTemplateMarker = tEntry.attribute.type == AttributeType.LABEL &&
                                tEntry.attribute.name.lowercase() in NON_INHERITED_TEMPLATE_MARKERS
                            if (!isTemplateMarker) {
                                templateEntries += tEntry.copy(
                                    isInherited = true,
                                    sourceNoteId = tEntry.sourceNoteId.ifEmpty { templateNoteId },
                                    sourceNoteTitle = tEntry.sourceNoteTitle.ifEmpty { templateTitle }
                                )
                            }
                        }
                    }
                }
            }

            val deduped = mutableListOf<ResolvedAttribute>()
            val seenAttrIds = HashSet<String>()
            for (entry in candidateEntries + templateEntries) {
                if (seenAttrIds.add(entry.attribute.id)) {
                    deduped += entry
                }
            }

            if (path.isEmpty()) {
                cache[currentId] = deduped
            }
            return deduped
        }

        val allEffective = resolveRecursive(noteId, emptySet())
        val owned = allEffective.filter { !it.isInherited && it.attribute.noteId == noteId }
            .map { it.attribute }
        val inherited = allEffective.filter { it.isInherited && it.attribute.noteId != noteId }
        val normalizedAll = owned.map {
            ResolvedAttribute(
                attribute = it,
                isInherited = false,
                sourceNoteId = noteId,
                sourceNoteTitle = targetNote.title.ifBlank { "Untitled Note" }
            )
        } + inherited

        return ResolvedNoteAttributes(
            noteId = noteId,
            owned = owned,
            inherited = inherited,
            allEffective = normalizedAll
        )
    }

    /**
     * Resolves `#versioningLimit` from owned labels first, then inherited labels, defaulting to
     * [defaultLimit] (`15`).
     */
    fun resolveVersioningLimit(
        resolved: ResolvedNoteAttributes,
        defaultLimit: Int = RevisionHistoryPolicy.MAX_REVISIONS_PER_NOTE
    ): Int {
        val rawValue = resolved.getLabelValue(VERSIONING_LIMIT_LABEL)?.trim()
        val parsed = rawValue?.toIntOrNull()
        return if (parsed != null && parsed > 0) {
            parsed.coerceIn(1, MAX_VERSIONING_LIMIT)
        } else {
            defaultLimit.coerceIn(1, MAX_VERSIONING_LIMIT)
        }
    }

    /**
     * Collects all descendant `noteId`s reachable downward from [rootNoteId] via [branches].
     */
    fun collectDescendantNoteIds(
        rootNoteId: String,
        branches: List<BranchEntity>
    ): Set<String> {
        val childrenByParent = branches.groupBy { it.parentNoteId }
        val collected = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        queue.addLast(rootNoteId)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (childBranch in childrenByParent[cur].orEmpty()) {
                if (collected.add(childBranch.noteId)) {
                    queue.addLast(childBranch.noteId)
                }
            }
        }
        collected.remove(rootNoteId)
        return collected
    }

    /**
     * Merges incoming wiki-link backlinks (`note_links`) and incoming `~relation` backlinks
     * (`attributes` where `type = RELATION` and `value = targetNoteId`).
     */
    fun resolveBacklinks(
        targetNoteId: String,
        notesById: Map<String, NoteEntity>,
        wikiLinkSourceIds: Set<String>,
        allAttributes: List<AttributeEntity>
    ): List<ResolvedBacklink> {
        val relationsBySource = HashMap<String, MutableList<String>>()
        for (attr in allAttributes) {
            if (attr.type == AttributeType.RELATION && attr.value == targetNoteId && attr.noteId != targetNoteId) {
                val list = relationsBySource.getOrPut(attr.noteId) { mutableListOf() }
                if (attr.name !in list) {
                    list += attr.name
                }
            }
        }

        val allSourceIds = LinkedHashSet<String>()
        for (id in wikiLinkSourceIds) {
            if (id != targetNoteId) allSourceIds += id
        }
        allSourceIds.addAll(relationsBySource.keys)

        return allSourceIds.mapNotNull { sourceId ->
            val srcNote = notesById[sourceId] ?: return@mapNotNull null
            if (srcNote.isTrashed) return@mapNotNull null
            ResolvedBacklink(
                sourceNote = srcNote,
                viaWikiLink = sourceId in wikiLinkSourceIds,
                relationNames = relationsBySource[sourceId].orEmpty()
            )
        }.sortedByDescending { it.sourceNote.updatedAt }
    }
}
