package com.notebringer.app.data.pkm

import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteWithTags

enum class CollectionViewType(val displayLabel: String, val attrValue: String) {
    LIST("List", "list"),
    TABLE("Table", "table"),
    KANBAN("Kanban", "kanban");

    companion object {
        fun fromAttrValue(raw: String?): CollectionViewType =
            entries.firstOrNull { it.attrValue.equals(raw?.trim(), ignoreCase = true) } ?: LIST
    }
}

data class CollectionSettings(
    val viewType: CollectionViewType = CollectionViewType.LIST,
    val kanbanGroupBy: String = CollectionViewMapper.DEFAULT_KANBAN_GROUP_BY
)

data class CollectionTableRow(
    val noteWithTags: NoteWithTags,
    val cellValues: Map<String, String>,
    val inheritedColumnKeys: Set<String>
)

data class CollectionTableModel(
    val labelColumns: List<String>,
    val rows: List<CollectionTableRow>
)

data class CollectionKanbanCard(
    val noteWithTags: NoteWithTags,
    val currentGroupValue: String?,
    val isInheritedGroupValue: Boolean,
    val badgeLabels: List<Pair<String, String>>
)

data class CollectionKanbanColumn(
    val valueKey: String?,
    val title: String,
    val cards: List<CollectionKanbanCard>
)

data class CollectionKanbanModel(
    val groupByKey: String,
    val availableGroupKeys: List<String>,
    val columns: List<CollectionKanbanColumn>
)

/**
 * Pure-Kotlin mapper turning child notes + resolved attributes into Trilium-style Collection
 * Table and Kanban models backed solely by `#viewType`, `#kanbanGroupBy`, and `#label` attributes.
 */
object CollectionViewMapper {
    const val VIEW_TYPE_LABEL = "viewType"
    const val KANBAN_GROUP_BY_LABEL = "kanbanGroupBy"
    const val DEFAULT_KANBAN_GROUP_BY = "status"
    val DEFAULT_STATUS_COLUMNS = listOf("Todo", "Doing", "Done")

    private val INTERNAL_UI_META_LABELS = setOf(
        "savedsearch",
        "searchstring",
        "viewtype",
        "kanbangroupby",
        "calendarroot"
    )

    fun resolveParentCollectionSettings(
        parentNoteId: String?,
        allAttributes: List<AttributeEntity>
    ): CollectionSettings {
        if (parentNoteId == null) return CollectionSettings()
        val owned = allAttributes.filter {
            it.noteId == parentNoteId && it.type == AttributeType.LABEL
        }
        val viewType = CollectionViewType.fromAttrValue(
            owned.firstOrNull { it.name.equals(VIEW_TYPE_LABEL, ignoreCase = true) }?.value
        )
        val groupBy = owned.firstOrNull {
            it.name.equals(KANBAN_GROUP_BY_LABEL, ignoreCase = true)
        }?.value?.trim()?.takeIf { it.isNotEmpty() } ?: DEFAULT_KANBAN_GROUP_BY
        return CollectionSettings(viewType = viewType, kanbanGroupBy = groupBy)
    }

    fun buildTableModel(
        childNotes: List<NoteWithTags>,
        allActiveNotes: List<NoteEntity>,
        allActiveBranches: List<BranchEntity>,
        allAttributes: List<AttributeEntity>
    ): CollectionTableModel {
        val notesById = allActiveNotes.filterNot { it.isTrashed }.associateBy { it.id }
        val resolvedByChildId = childNotes.associate { item ->
            item.note.id to AttributeInheritanceResolver.resolveForNote(
                noteId = item.note.id,
                notesById = notesById,
                branches = allActiveBranches,
                attributes = allAttributes
            )
        }

        val freqByCanonicalKey = LinkedHashMap<String, Pair<String, Int>>()
        for (item in childNotes) {
            val resolved = resolvedByChildId[item.note.id] ?: continue
            val seenForNote = HashSet<String>()
            for (entry in resolved.allEffective) {
                val attr = entry.attribute
                if (attr.type != AttributeType.LABEL) continue
                val cleanName = attr.name.trim()
                val lower = cleanName.lowercase()
                if (lower.isEmpty() || lower in INTERNAL_UI_META_LABELS) continue
                if (!seenForNote.add(lower)) continue
                val prev = freqByCanonicalKey[lower]
                if (prev == null) {
                    freqByCanonicalKey[lower] = cleanName to 1
                } else {
                    freqByCanonicalKey[lower] = prev.first to (prev.second + 1)
                }
            }
        }

        val orderedColumns = freqByCanonicalKey.values
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() })
            .map { it.first }

        val rows = childNotes.map { item ->
            val resolved = resolvedByChildId[item.note.id]
            val values = LinkedHashMap<String, String>()
            val inheritedKeys = LinkedHashSet<String>()
            for (col in orderedColumns) {
                val match = resolved?.allEffective?.firstOrNull {
                    it.attribute.type == AttributeType.LABEL &&
                        it.attribute.name.equals(col, ignoreCase = true)
                }
                if (match != null) {
                    values[col] = match.attribute.value.ifBlank { "✓" }
                    if (match.isInherited) {
                        inheritedKeys += col
                    }
                } else {
                    values[col] = ""
                }
            }
            CollectionTableRow(
                noteWithTags = item,
                cellValues = values,
                inheritedColumnKeys = inheritedKeys
            )
        }

        return CollectionTableModel(
            labelColumns = orderedColumns,
            rows = rows
        )
    }

    fun buildKanbanModel(
        childNotes: List<NoteWithTags>,
        groupByKey: String,
        allActiveNotes: List<NoteEntity>,
        allActiveBranches: List<BranchEntity>,
        allAttributes: List<AttributeEntity>
    ): CollectionKanbanModel {
        val cleanGroupKey = groupByKey.trim().ifEmpty { DEFAULT_KANBAN_GROUP_BY }
        val isStatusGroup = cleanGroupKey.equals(DEFAULT_KANBAN_GROUP_BY, ignoreCase = true)

        val notesById = allActiveNotes.filterNot { it.isTrashed }.associateBy { it.id }
        val resolvedByChildId = childNotes.associate { item ->
            item.note.id to AttributeInheritanceResolver.resolveForNote(
                noteId = item.note.id,
                notesById = notesById,
                branches = allActiveBranches,
                attributes = allAttributes
            )
        }

        val availableGroupKeys = LinkedHashMap<String, String>().apply {
            put(DEFAULT_KANBAN_GROUP_BY.lowercase(), DEFAULT_KANBAN_GROUP_BY)
            put(cleanGroupKey.lowercase(), cleanGroupKey)
        }
        val extraColumnNames = LinkedHashMap<String, String>()
        val cardsByLowerKey = LinkedHashMap<String, MutableList<CollectionKanbanCard>>()
        val uncategorizedCards = mutableListOf<CollectionKanbanCard>()

        for (item in childNotes) {
            val resolved = resolvedByChildId[item.note.id]
            for (entry in resolved?.allEffective.orEmpty()) {
                val attr = entry.attribute
                if (attr.type != AttributeType.LABEL) continue
                val clean = attr.name.trim()
                val lower = clean.lowercase()
                if (lower.isNotEmpty() && lower !in INTERNAL_UI_META_LABELS) {
                    availableGroupKeys.putIfAbsent(lower, clean)
                }
            }

            val groupMatch = resolved?.allEffective?.firstOrNull {
                it.attribute.type == AttributeType.LABEL &&
                    it.attribute.name.equals(cleanGroupKey, ignoreCase = true)
            }
            val rawVal = groupMatch?.attribute?.value?.trim().orEmpty()
            val canonicalDefault = if (isStatusGroup) {
                DEFAULT_STATUS_COLUMNS.firstOrNull { it.equals(rawVal, ignoreCase = true) }
            } else {
                null
            }
            val normalizedValue = canonicalDefault ?: rawVal.takeIf { it.isNotEmpty() }

            val badges = resolved?.allEffective.orEmpty()
                .filter { entry ->
                    entry.attribute.type == AttributeType.LABEL &&
                        entry.attribute.name.lowercase() !in INTERNAL_UI_META_LABELS &&
                        !entry.attribute.name.equals(cleanGroupKey, ignoreCase = true) &&
                        entry.attribute.value.isNotBlank()
                }
                .take(3)
                .map { it.attribute.name to it.attribute.value }

            val card = CollectionKanbanCard(
                noteWithTags = item,
                currentGroupValue = normalizedValue,
                isInheritedGroupValue = groupMatch?.isInherited == true,
                badgeLabels = badges
            )

            if (normalizedValue == null) {
                uncategorizedCards += card
            } else {
                val lowerVal = normalizedValue.lowercase()
                val isDefaultStatus = isStatusGroup && DEFAULT_STATUS_COLUMNS.any { it.equals(normalizedValue, ignoreCase = true) }
                if (!isDefaultStatus) {
                    extraColumnNames.putIfAbsent(lowerVal, normalizedValue)
                }
                cardsByLowerKey.getOrPut(lowerVal) { mutableListOf() }.add(card)
            }
        }

        val columns = mutableListOf<CollectionKanbanColumn>()
        if (isStatusGroup) {
            for (defaultCol in DEFAULT_STATUS_COLUMNS) {
                val lower = defaultCol.lowercase()
                columns += CollectionKanbanColumn(
                    valueKey = defaultCol,
                    title = defaultCol,
                    cards = cardsByLowerKey[lower].orEmpty()
                )
            }
        }
        val sortedExtras = extraColumnNames.values.sortedBy { it.lowercase() }
        for (extraCol in sortedExtras) {
            columns += CollectionKanbanColumn(
                valueKey = extraCol,
                title = extraCol,
                cards = cardsByLowerKey[extraCol.lowercase()].orEmpty()
            )
        }
        columns += CollectionKanbanColumn(
            valueKey = null,
            title = "Uncategorized",
            cards = uncategorizedCards
        )

        return CollectionKanbanModel(
            groupByKey = cleanGroupKey,
            availableGroupKeys = availableGroupKeys.values.toList(),
            columns = columns
        )
    }
}
