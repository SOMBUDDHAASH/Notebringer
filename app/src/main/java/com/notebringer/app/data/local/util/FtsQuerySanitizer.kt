package com.notebringer.app.data.local.util

/**
 * Converts arbitrary user input (including LaTeX backslashes, slashes, quotes, or operators)
 * into a safe SQLite FTS4 unicode61 prefix query. Returns null when no searchable tokens remain.
 */
object FtsQuerySanitizer {
    private val nonTokenRegex = Regex("[^\\p{L}\\p{N}]+")

    fun toPrefixQuery(rawInput: String): String? {
        val tokens = rawInput
            .trim()
            .replace(nonTokenRegex, " ")
            .split(' ')
            .filter { it.isNotBlank() }
            // Lowercasing prevents bare AND/OR/NOT/NEAR tokens from acting as FTS4 operators
            .map { "${it.lowercase()}*" }

        return tokens.takeIf { it.isNotEmpty() }?.joinToString(" AND ")
    }
}
