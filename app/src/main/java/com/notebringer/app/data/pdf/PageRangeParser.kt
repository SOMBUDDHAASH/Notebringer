package com.notebringer.app.data.pdf

import java.util.TreeSet

sealed interface PageRangeParseResult {
    data class Valid(val zeroBasedIndices: List<Int>) : PageRangeParseResult
    data class Error(val reason: String) : PageRangeParseResult
}

/**
 * Pure-Kotlin parser for 1-based inclusive page range expressions (e.g. `"1-3, 5, 8-10"`).
 */
object PageRangeParser {

    fun parse(rawInput: String, totalPages: Int): PageRangeParseResult {
        if (totalPages <= 0) {
            return PageRangeParseResult.Error("This note has no pages.")
        }
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return PageRangeParseResult.Error("Enter at least one page number (e.g. 1-$totalPages).")
        }

        val segments = trimmed.split(',')
        val selected = TreeSet<Int>()

        for (segment in segments) {
            val token = segment.trim()
            if (token.isEmpty()) {
                return PageRangeParseResult.Error("Empty segment in page range.")
            }

            if ('-' in token) {
                val bounds = token.split('-')
                if (bounds.size != 2) {
                    return PageRangeParseResult.Error("Invalid range \"$token\". Use start-end.")
                }
                val start = bounds[0].trim().toIntOrNull()
                    ?: return PageRangeParseResult.Error("Invalid start page in \"$token\".")
                val end = bounds[1].trim().toIntOrNull()
                    ?: return PageRangeParseResult.Error("Invalid end page in \"$token\".")

                if (start <= 0 || end <= 0) {
                    return PageRangeParseResult.Error("Page numbers must start at 1.")
                }
                if (start > end) {
                    return PageRangeParseResult.Error("Reversed range \"$token\" ($start > $end).")
                }
                if (end > totalPages) {
                    return PageRangeParseResult.Error("Page $end exceeds total pages ($totalPages).")
                }
                for (p in start..end) {
                    selected.add(p - 1)
                }
            } else {
                val pageNum = token.toIntOrNull()
                    ?: return PageRangeParseResult.Error("Invalid page number \"$token\".")
                if (pageNum <= 0) {
                    return PageRangeParseResult.Error("Page numbers must start at 1.")
                }
                if (pageNum > totalPages) {
                    return PageRangeParseResult.Error("Page $pageNum exceeds total pages ($totalPages).")
                }
                selected.add(pageNum - 1)
            }
        }

        return if (selected.isEmpty()) {
            PageRangeParseResult.Error("No pages selected.")
        } else {
            PageRangeParseResult.Valid(selected.toList())
        }
    }
}
