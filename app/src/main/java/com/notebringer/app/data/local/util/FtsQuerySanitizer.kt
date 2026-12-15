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
            // Space-separated prefix tokens mean implicit AND under both Android's Standard FTS4
            // Query Syntax (where uppercase `AND` would match the literal word "and") and Enhanced
            // Query Syntax, while lowercasing neutralizes boolean keywords in user input.
            .map { "${it.lowercase()}*" }

        return tokens.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }
}
