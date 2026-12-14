package com.notebringer.app.data.pdf

import kotlin.math.abs

enum class KeepTogetherPriority(val penalty: Float) {
    /** Slicing mid-text-line, mid-equation, mid-table-row, or orphan heading+line. */
    HIGH(10_000f),
    /** Slicing mid-floating-card, mid-ink-stroke bounds, or mid-short code block. */
    MEDIUM(500f),
    /** Splitting between lines of a tall code block or rows of a tall table. */
    LOW(50f)
}

data class KeepTogetherSpan(
    val topPt: Float,
    val bottomPt: Float,
    val priority: KeepTogetherPriority
)

data class PageSlice(
    val startYPt: Float,
    val endYPt: Float
)

/**
 * Pure-Kotlin pagination planner for splitting `INFINITE` vertical scroll notes into clean
 * fixed-size PDF slices without slicing through text lines, equations, or table rows.
 */
object SmartPaginationPlanner {

    fun plan(
        totalHeightPt: Float,
        printableHeightPt: Float,
        spans: List<KeepTogetherSpan>,
        searchWindowRatio: Float = DEFAULT_SEARCH_WINDOW_RATIO
    ): List<PageSlice> {
        if (totalHeightPt <= 0f || printableHeightPt <= 0f) return emptyList()
        if (totalHeightPt <= printableHeightPt + EPSILON_PT) {
            return listOf(PageSlice(0f, totalHeightPt))
        }

        val validSpans = spans
            .filter { it.bottomPt > it.topPt }
            .sortedBy { it.topPt }

        val clampedRatio = searchWindowRatio.coerceIn(0.05f, 0.50f)
        val slices = mutableListOf<PageSlice>()
        var cursorY = 0f

        while (cursorY < totalHeightPt - EPSILON_PT) {
            val remaining = totalHeightPt - cursorY
            if (remaining <= printableHeightPt + EPSILON_PT) {
                slices += PageSlice(cursorY, totalHeightPt)
                break
            }

            val idealCut = (cursorY + printableHeightPt).coerceAtMost(totalHeightPt)
            val minCut = (idealCut - printableHeightPt * clampedRatio).coerceAtLeast(cursorY + 1f)
            val chosenCut = chooseLowestPenaltyCut(
                minCut = minCut,
                idealCut = idealCut,
                spans = validSpans
            ).coerceIn(cursorY + 1f, idealCut)

            slices += PageSlice(cursorY, chosenCut)
            cursorY = chosenCut
        }

        return slices
    }

    private fun chooseLowestPenaltyCut(
        minCut: Float,
        idealCut: Float,
        spans: List<KeepTogetherSpan>
    ): Float {
        val candidates = LinkedHashSet<Float>()
        candidates += idealCut

        val relevantSpans = spans.filter { it.bottomPt >= minCut && it.topPt <= idealCut }
        for (span in relevantSpans) {
            if (span.topPt in minCut..idealCut) {
                candidates += span.topPt
            }
            if (span.bottomPt in minCut..idealCut) {
                candidates += span.bottomPt
            }
        }

        // Also probe clean midpoints in whitespace gaps inside [minCut, idealCut]
        val highOrMed = relevantSpans.filter { it.priority != KeepTogetherPriority.LOW }
        if (highOrMed.isNotEmpty()) {
            val sortedEdges = highOrMed.sortedBy { it.topPt }
            var freeStart = minCut
            for (span in sortedEdges) {
                if (span.topPt > freeStart + 1f) {
                    val gapMid = ((freeStart + span.topPt.coerceAtMost(idealCut)) * 0.5f)
                        .coerceIn(minCut, idealCut)
                    candidates += gapMid
                }
                if (span.bottomPt > freeStart) {
                    freeStart = span.bottomPt
                }
            }
            if (freeStart < idealCut - 1f) {
                candidates += ((freeStart + idealCut) * 0.5f).coerceIn(minCut, idealCut)
            }
        }

        var bestCut = idealCut
        var bestScore = Float.POSITIVE_INFINITY

        for (candidate in candidates) {
            var penalty = 0f
            for (span in relevantSpans) {
                if (span.topPt < candidate - EPSILON_PT && span.bottomPt > candidate + EPSILON_PT) {
                    penalty += span.priority.penalty
                }
            }
            // Prefer cuts closest to idealCut when penalty is equal (maximizes page fill)
            val distancePenalty = abs(idealCut - candidate) * 0.01f
            val totalScore = penalty + distancePenalty
            if (totalScore < bestScore) {
                bestScore = totalScore
                bestCut = candidate
            }
        }

        return bestCut
    }

    private const val DEFAULT_SEARCH_WINDOW_RATIO = 0.22f
    private const val EPSILON_PT = 0.5f
}
