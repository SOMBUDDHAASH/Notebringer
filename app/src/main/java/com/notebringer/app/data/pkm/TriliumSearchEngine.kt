package com.notebringer.app.data.pkm

import com.notebringer.app.data.local.entity.AttributeEntity
import com.notebringer.app.data.local.entity.AttributeType
import com.notebringer.app.data.local.entity.BranchEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteWithTags
import java.time.Clock

object SavedSearchHelper {
    const val SAVED_SEARCH_LABEL = "savedSearch"
    const val SEARCH_STRING_LABEL = "searchString"

    fun isSavedSearchNote(noteId: String, attributes: List<AttributeEntity>): Boolean =
        attributes.any { attr ->
            attr.noteId == noteId &&
                attr.type == AttributeType.LABEL &&
                attr.name.equals(SAVED_SEARCH_LABEL, ignoreCase = true) &&
                (attr.value.isBlank() ||
                    attr.value.equals("true", ignoreCase = true) ||
                    attr.value == "1")
        }

    fun getSavedSearchQuery(noteId: String, attributes: List<AttributeEntity>): String? =
        attributes.firstOrNull { attr ->
            attr.noteId == noteId &&
                attr.type == AttributeType.LABEL &&
                attr.name.equals(SEARCH_STRING_LABEL, ignoreCase = true)
        }?.value?.trim()

    fun collectSavedSearchNoteIds(attributes: List<AttributeEntity>): Set<String> =
        attributes.asSequence()
            .filter { attr ->
                attr.type == AttributeType.LABEL &&
                    attr.name.equals(SAVED_SEARCH_LABEL, ignoreCase = true) &&
                    (attr.value.isBlank() ||
                        attr.value.equals("true", ignoreCase = true) ||
                        attr.value == "1")
            }
            .mapTo(HashSet()) { it.noteId }
}

data class SearchEvaluationResult(
    val matches: List<NoteWithTags>,
    val parseResult: SearchParseResult
)

/**
 * Pure-Kotlin evaluator for [TriliumSearchParser] ASTs against active notes, authoritative
 * `branches`, and [AttributeInheritanceResolver].
 *
 * Always excludes trashed (`isTrashed == true`), locked (`isLocked == true`), and folder container
 * rows from search hits, and prevents locked relation targets from leaking via `~rel=title`.
 */
object TriliumSearchEngine {

    private val COLLAPSE_WHITESPACE = Regex("\\s+")

    fun evaluate(
        candidates: List<NoteWithTags>,
        allActiveNotes: List<NoteEntity>,
        allActiveBranches: List<BranchEntity>,
        allAttributes: List<AttributeEntity>,
        rawQuery: String,
        excludeNoteId: String? = null,
        clock: Clock = Clock.systemDefaultZone()
    ): SearchEvaluationResult {
        val parseResult = TriliumSearchParser.parse(rawQuery)
        val evaluated = evaluateParsed(
            candidates = candidates,
            allActiveNotes = allActiveNotes,
            allActiveBranches = allActiveBranches,
            allAttributes = allAttributes,
            parseResult = parseResult,
            excludeNoteId = excludeNoteId,
            clock = clock
        )
        return SearchEvaluationResult(
            matches = evaluated,
            parseResult = parseResult
        )
    }

    fun evaluateParsed(
        candidates: List<NoteWithTags>,
        allActiveNotes: List<NoteEntity>,
        allActiveBranches: List<BranchEntity>,
        allAttributes: List<AttributeEntity>,
        parseResult: SearchParseResult,
        excludeNoteId: String? = null,
        clock: Clock = Clock.systemDefaultZone()
    ): List<NoteWithTags> {
        val expr = parseResult.expression
        val eligibleCandidates = candidates.filter { item ->
            val n = item.note
            !n.isTrashed && !n.isLocked && !n.isFolder && n.id != excludeNoteId
        }
        if (expr == null) {
            return if (parseResult.rawQuery.isBlank()) eligibleCandidates else emptyList()
        }

        val notesById = allActiveNotes.filterNot { it.isTrashed }.associateBy { it.id }
        val activeBranches = allActiveBranches.filter { br ->
            br.noteId in notesById && (br.parentNoteId == null || br.parentNoteId in notesById)
        }

        val resolvedCache = HashMap<String, ResolvedNoteAttributes>()
        val subtreeCache = HashMap<String, Set<String>>()

        fun resolvedFor(noteId: String): ResolvedNoteAttributes =
            resolvedCache.getOrPut(noteId) {
                AttributeInheritanceResolver.resolveForNote(
                    noteId = noteId,
                    notesById = notesById,
                    branches = activeBranches,
                    attributes = allAttributes
                )
            }

        fun descendantsOf(parentId: String): Set<String> =
            subtreeCache.getOrPut(parentId) {
                if (parentId !in notesById) {
                    emptySet()
                } else {
                    AttributeInheritanceResolver.collectDescendantNoteIds(parentId, activeBranches)
                }
            }

        fun matches(node: SearchExpr, item: NoteWithTags): Boolean {
            val note = item.note
            return when (node) {
                is SearchExpr.TextToken -> matchesTextToken(note, item, node.term, resolvedFor(note.id))
                is SearchExpr.QuotedPhrase -> matchesQuotedPhrase(note, item, node.phrase, resolvedFor(note.id))
                is SearchExpr.LabelExists -> hasLabel(item, resolvedFor(note.id), node.name)
                is SearchExpr.LabelComparison -> matchesLabelComparison(
                    resolved = resolvedFor(note.id),
                    name = node.name,
                    op = node.op,
                    expected = node.value,
                    clock = clock
                )
                is SearchExpr.RelationExists -> hasRelation(resolvedFor(note.id), notesById, node.name)
                is SearchExpr.RelationComparison -> matchesRelationComparison(
                    resolved = resolvedFor(note.id),
                    notesById = notesById,
                    name = node.name,
                    op = node.op,
                    expectedTarget = node.targetValue
                )
                is SearchExpr.PropertyComparison -> matchesPropertyComparison(
                    note = note,
                    property = node.property,
                    op = node.op,
                    expected = node.value,
                    clock = clock
                )
                is SearchExpr.SubtreeFilter -> note.id in descendantsOf(node.parentNoteId)
                is SearchExpr.Not -> !matches(node.inner, item)
                is SearchExpr.And -> node.children.all { child -> matches(child, item) }
                is SearchExpr.Or -> node.children.any { child -> matches(child, item) }
            }
        }

        return eligibleCandidates.filter { item -> matches(expr, item) }
    }

    private fun matchesTextToken(
        note: NoteEntity,
        item: NoteWithTags,
        term: String,
        resolved: ResolvedNoteAttributes
    ): Boolean {
        val needle = term.trim()
        if (needle.isEmpty()) return true
        if (note.title.contains(needle, ignoreCase = true)) return true
        if (note.plainTextCache.contains(needle, ignoreCase = true)) return true
        if (note.tagsCache.contains(needle, ignoreCase = true)) return true
        if (item.tags.any { it.name.contains(needle, ignoreCase = true) }) return true
        return resolved.allEffective.any { entry ->
            val a = entry.attribute
            a.type == AttributeType.LABEL &&
                !a.name.equals(SavedSearchHelper.SAVED_SEARCH_LABEL, ignoreCase = true) &&
                !a.name.equals(SavedSearchHelper.SEARCH_STRING_LABEL, ignoreCase = true) &&
                (a.name.contains(needle, ignoreCase = true) || a.value.contains(needle, ignoreCase = true))
        }
    }

    private fun matchesQuotedPhrase(
        note: NoteEntity,
        item: NoteWithTags,
        phrase: String,
        resolved: ResolvedNoteAttributes
    ): Boolean {
        val needle = normalizeSpaces(phrase)
        if (needle.isEmpty()) return true
        if (normalizeSpaces(note.title).contains(needle, ignoreCase = true)) return true
        if (normalizeSpaces(note.plainTextCache).contains(needle, ignoreCase = true)) return true
        if (normalizeSpaces(note.tagsCache).contains(needle, ignoreCase = true)) return true
        if (item.tags.any { normalizeSpaces(it.name).contains(needle, ignoreCase = true) }) return true
        return resolved.allEffective.any { entry ->
            val a = entry.attribute
            a.type == AttributeType.LABEL &&
                !a.name.equals(SavedSearchHelper.SAVED_SEARCH_LABEL, ignoreCase = true) &&
                !a.name.equals(SavedSearchHelper.SEARCH_STRING_LABEL, ignoreCase = true) &&
                normalizeSpaces(a.value).contains(needle, ignoreCase = true)
        }
    }

    private fun hasLabel(
        item: NoteWithTags,
        resolved: ResolvedNoteAttributes,
        labelName: String
    ): Boolean {
        if (item.tags.any { it.name.equals(labelName, ignoreCase = true) }) return true
        return resolved.allEffective.any { entry ->
            entry.attribute.type == AttributeType.LABEL &&
                entry.attribute.name.equals(labelName, ignoreCase = true)
        }
    }

    private fun matchesLabelComparison(
        resolved: ResolvedNoteAttributes,
        name: String,
        op: SearchCompareOp,
        expected: String,
        clock: Clock
    ): Boolean {
        val matchingAttrs = resolved.allEffective
            .map { it.attribute }
            .filter { it.type == AttributeType.LABEL && it.name.equals(name, ignoreCase = true) }
        if (matchingAttrs.isEmpty()) return false
        return matchingAttrs.any { attr ->
            compareScalarOrDate(actualRaw = attr.value, op = op, expectedRaw = expected, clock = clock)
        }
    }

    private fun hasRelation(
        resolved: ResolvedNoteAttributes,
        notesById: Map<String, NoteEntity>,
        relationName: String
    ): Boolean = resolved.allEffective.any { entry ->
        val attr = entry.attribute
        if (attr.type != AttributeType.RELATION || !attr.name.equals(relationName, ignoreCase = true)) {
            return@any false
        }
        val target = notesById[attr.value]
        target != null && !target.isTrashed && !target.isLocked
    }

    private fun matchesRelationComparison(
        resolved: ResolvedNoteAttributes,
        notesById: Map<String, NoteEntity>,
        name: String,
        op: SearchCompareOp,
        expectedTarget: String
    ): Boolean {
        val matchingAttrs = resolved.allEffective
            .map { it.attribute }
            .filter { it.type == AttributeType.RELATION && it.name.equals(name, ignoreCase = true) }
        if (matchingAttrs.isEmpty()) return false
        return matchingAttrs.any { attr ->
            val target = notesById[attr.value] ?: return@any false
            if (target.isTrashed || target.isLocked) return@any false
            val titleMatches = compareStringValue(target.title, op, expectedTarget)
            val idMatches = op == SearchCompareOp.EQ && target.id.equals(expectedTarget.trim(), ignoreCase = true)
            titleMatches || idMatches
        }
    }

    private fun matchesPropertyComparison(
        note: NoteEntity,
        property: VirtualProperty,
        op: SearchCompareOp,
        expected: String,
        clock: Clock
    ): Boolean = when (property) {
        VirtualProperty.TITLE -> compareStringValue(note.title, op, expected)
        VirtualProperty.DATE_CREATED -> compareEpochDate(note.createdAt, op, expected, clock)
        VirtualProperty.DATE_MODIFIED -> compareEpochDate(note.updatedAt, op, expected, clock)
    }

    private fun compareEpochDate(
        epochMs: Long,
        op: SearchCompareOp,
        expectedRaw: String,
        clock: Clock
    ): Boolean {
        val range = TriliumDateResolver.parseDateRange(
            rawValue = expectedRaw,
            clock = clock,
            allowBareYear = true
        ) ?: return false
        val noteDate = TriliumDateResolver.toLocalDate(epochMs, clock.zone)
        return range.matches(noteDate, op)
    }

    private fun compareScalarOrDate(
        actualRaw: String,
        op: SearchCompareOp,
        expectedRaw: String,
        clock: Clock
    ): Boolean {
        val expectedRange = TriliumDateResolver.parseDateRange(
            rawValue = expectedRaw,
            clock = clock,
            allowBareYear = true
        )
        val actualRange = if (expectedRange != null) {
            TriliumDateResolver.parseDateRange(rawValue = actualRaw, clock = clock, allowBareYear = true)
        } else {
            null
        }
        if (expectedRange != null && actualRange != null) {
            return when (op) {
                SearchCompareOp.EQ -> !actualRange.startDate.isBefore(expectedRange.startDate) &&
                    !actualRange.endDate.isAfter(expectedRange.endDate)
                SearchCompareOp.NEQ -> actualRange.startDate.isBefore(expectedRange.startDate) ||
                    actualRange.endDate.isAfter(expectedRange.endDate)
                SearchCompareOp.GTE -> !actualRange.endDate.isBefore(expectedRange.startDate)
                SearchCompareOp.GT -> actualRange.startDate.isAfter(expectedRange.endDate)
                SearchCompareOp.LTE -> !actualRange.startDate.isAfter(expectedRange.endDate)
                SearchCompareOp.LT -> actualRange.endDate.isBefore(expectedRange.startDate)
                SearchCompareOp.CONTAINS,
                SearchCompareOp.STARTS_WITH,
                SearchCompareOp.ENDS_WITH -> compareStringValue(actualRaw, op, expectedRaw)
            }
        }

        if (op in setOf(SearchCompareOp.EQ, SearchCompareOp.NEQ, SearchCompareOp.GT, SearchCompareOp.GTE, SearchCompareOp.LT, SearchCompareOp.LTE)) {
            val aNum = actualRaw.trim().toDoubleOrNull()
            val eNum = expectedRaw.trim().toDoubleOrNull()
            if (aNum != null && eNum != null && aNum.isFinite() && eNum.isFinite()) {
                return when (op) {
                    SearchCompareOp.EQ -> aNum == eNum
                    SearchCompareOp.NEQ -> aNum != eNum
                    SearchCompareOp.GT -> aNum > eNum
                    SearchCompareOp.GTE -> aNum >= eNum
                    SearchCompareOp.LT -> aNum < eNum
                    SearchCompareOp.LTE -> aNum <= eNum
                    else -> false
                }
            }
        }

        return compareStringValue(actualRaw, op, expectedRaw)
    }

    private fun compareStringValue(
        actualRaw: String,
        op: SearchCompareOp,
        expectedRaw: String
    ): Boolean {
        val actual = actualRaw.trim()
        val expected = expectedRaw.trim()
        return when (op) {
            SearchCompareOp.EQ -> actual.equals(expected, ignoreCase = true)
            SearchCompareOp.NEQ -> !actual.equals(expected, ignoreCase = true)
            SearchCompareOp.CONTAINS -> actual.contains(expected, ignoreCase = true)
            SearchCompareOp.STARTS_WITH -> actual.startsWith(expected, ignoreCase = true)
            SearchCompareOp.ENDS_WITH -> actual.endsWith(expected, ignoreCase = true)
            SearchCompareOp.GT -> actual.lowercase() > expected.lowercase()
            SearchCompareOp.GTE -> actual.lowercase() >= expected.lowercase()
            SearchCompareOp.LT -> actual.lowercase() < expected.lowercase()
            SearchCompareOp.LTE -> actual.lowercase() <= expected.lowercase()
        }
    }

    private fun normalizeSpaces(raw: String): String =
        raw.trim().replace(COLLAPSE_WHITESPACE, " ")
}
