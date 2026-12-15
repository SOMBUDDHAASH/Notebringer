package com.notebringer.app.data.markdown

import android.content.Context
import android.content.Intent
import android.net.Uri
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder
import java.time.format.ResolverStyle
import java.util.Locale

enum class SmartLinkKind {
    URL,
    PHONE,
    DATE
}

data class DetectedSmartLink(
    val start: Int,
    val end: Int,
    val rawText: String,
    val kind: SmartLinkKind,
    val targetUri: String,
    val epochMillis: Long? = null
)

/**
 * Pure-Kotlin detector for clickable URLs, conservatively formatted phone numbers, and calendar
 * dates, excluding fenced code blocks, inline code spans, math delimiters, and existing
 * Markdown links `[label](url)`.
 */
object SmartLinkDetector {

    private val urlRegex = Regex("https?://[^\\s<>\\[\\]\"']+")

    // Conservative phone rules:
    // 1) International prefix +CC followed by digit groups (+91 98765 43210, +1-800-555-0199)
    // 2) Parenthesized area code (xxx) xxx-xxxx or (xxx) xxx xxxx
    // 3) Separated groups xxx-xxx-xxxx or xxx xxx xxxx (at least 10 digits total)
    private val phoneRegex = Regex(
        "(?<![\\p{L}\\p{N}_])(?:\\+\\d{1,3}[\\s.-]?(?:\\(\\d{2,4}\\)[\\s.-]?)?\\d{2,5}(?:[\\s.-]?\\d{2,5}){1,3}|" +
            "\\(\\d{3,4}\\)[\\s.-]?\\d{3,4}[\\s.-]?\\d{4}|" +
            "\\d{3}[-\\s]\\d{3}[-\\s]\\d{4})(?![\\p{L}\\p{N}_])"
    )

    private val isoDateRegex = Regex("\\b(\\d{4})-(\\d{2})-(\\d{2})\\b")
    private val slashDateRegex = Regex("\\b(\\d{1,2})/(\\d{1,2})/(\\d{4})\\b")
    private val monthFirstDateRegex = Regex(
        "\\b(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|" +
            "Sep(?:tember)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s+(\\d{4})\\b",
        RegexOption.IGNORE_CASE
    )
    private val dayFirstDateRegex = Regex(
        "\\b(\\d{1,2})(?:st|nd|rd|th)?\\s+" +
            "(Jan(?:uary)?|Feb(?:ruary)?|Mar(?:ch)?|Apr(?:il)?|May|Jun(?:e)?|Jul(?:y)?|Aug(?:ust)?|" +
            "Sep(?:tember)?|Oct(?:ober)?|Nov(?:ember)?|Dec(?:ember)?)\\s+(\\d{4})\\b",
        RegexOption.IGNORE_CASE
    )

    private val writtenMonthFormatter = DateTimeFormatterBuilder()
        .parseCaseInsensitive()
        .appendPattern("[MMMM][MMM] d uuuu")
        .toFormatter(Locale.US)
        .withResolverStyle(ResolverStyle.STRICT)

    private val fenceLineRegex = Regex("^\\s{0,3}(`{3,}|~{3,}).*$")
    private val markdownLinkRegex = Regex("\\[[^\\]]+\\]\\((?:[^()\\s]|\\([^)]*\\))+\\)")
    private val collapseWhitespaceRegex = Regex("\\s+")

    fun detect(
        text: String,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<DetectedSmartLink> {
        if (text.isBlank()) return emptyList()
        val excluded = collectExcludedIntervals(text)
        val candidates = mutableListOf<DetectedSmartLink>()

        // 1. URLs
        for (m in urlRegex.findAll(text)) {
            if (isOverlappingAny(m.range.first, m.range.last + 1, excluded)) continue
            val trimmed = trimTrailingUrlPunctuation(m.value)
            if (trimmed.length <= "https://".length) continue
            val end = m.range.first + trimmed.length
            candidates += DetectedSmartLink(
                start = m.range.first,
                end = end,
                rawText = trimmed,
                kind = SmartLinkKind.URL,
                targetUri = trimmed
            )
        }

        // 2. Dates (ISO, Slash, Written)
        for (m in isoDateRegex.findAll(text)) {
            val end = m.range.last + 1
            if (isOverlappingAny(m.range.first, end, excluded)) continue
            if (hasDisqualifyingNumericNeighbor(text, m.range.first, end)) continue
            val year = m.groupValues[1].toIntOrNull() ?: continue
            val month = m.groupValues[2].toIntOrNull() ?: continue
            val day = m.groupValues[3].toIntOrNull() ?: continue
            val date = validCalendarDateOrNull(year, month, day) ?: continue
            candidates += buildDateMatch(m.range.first, end, m.value, date, zoneId)
        }

        for (m in slashDateRegex.findAll(text)) {
            val end = m.range.last + 1
            if (isOverlappingAny(m.range.first, end, excluded)) continue
            if (hasDisqualifyingNumericNeighbor(text, m.range.first, end)) continue
            val first = m.groupValues[1].toIntOrNull() ?: continue
            val second = m.groupValues[2].toIntOrNull() ?: continue
            val year = m.groupValues[3].toIntOrNull() ?: continue
            // Try DD/MM/YYYY first, falling back to MM/DD/YYYY when first <= 12 and second > 12
            val date = validCalendarDateOrNull(year, second, first)
                ?: validCalendarDateOrNull(year, first, second)
                ?: continue
            candidates += buildDateMatch(m.range.first, end, m.value, date, zoneId)
        }

        for (m in monthFirstDateRegex.findAll(text)) {
            val end = m.range.last + 1
            if (isOverlappingAny(m.range.first, end, excluded)) continue
            val parsed = parseWrittenDate("${m.groupValues[1]} ${m.groupValues[2]} ${m.groupValues[3]}") ?: continue
            candidates += buildDateMatch(m.range.first, end, m.value, parsed, zoneId)
        }

        for (m in dayFirstDateRegex.findAll(text)) {
            val end = m.range.last + 1
            if (isOverlappingAny(m.range.first, end, excluded)) continue
            val parsed = parseWrittenDate("${m.groupValues[2]} ${m.groupValues[1]} ${m.groupValues[3]}") ?: continue
            candidates += buildDateMatch(m.range.first, end, m.value, parsed, zoneId)
        }

        // 3. Phone numbers (lower priority than URL/Date, guarded against equations/hex/roll numbers)
        for (m in phoneRegex.findAll(text)) {
            val end = m.range.last + 1
            if (isOverlappingAny(m.range.first, end, excluded)) continue
            if (hasDisqualifyingPhoneNeighbor(text, m.range.first, end)) continue
            val digits = m.value.filter { it.isDigit() }
            if (digits.length !in 10..15) continue
            val dialDigits = if (m.value.trimStart().startsWith('+')) "+$digits" else digits
            candidates += DetectedSmartLink(
                start = m.range.first,
                end = end,
                rawText = m.value,
                kind = SmartLinkKind.PHONE,
                targetUri = "tel:$dialDigits"
            )
        }

        // Resolve overlaps preferring URL > DATE > PHONE, then earliest start
        val sorted = candidates.sortedWith(
            compareBy<DetectedSmartLink> { it.start }
                .thenBy { priorityRank(it.kind) }
                .thenByDescending { it.end - it.start }
        )
        val accepted = mutableListOf<DetectedSmartLink>()
        for (cand in sorted) {
            val conflicting = accepted.filter { cand.start < it.end && cand.end > it.start }
            if (conflicting.isEmpty()) {
                accepted += cand
            } else if (conflicting.all { priorityRank(cand.kind) < priorityRank(it.kind) }) {
                accepted.removeAll { cand.start < it.end && cand.end > it.start }
                accepted += cand
            }
        }
        return accepted.sortedBy { it.start }
    }

    private fun priorityRank(kind: SmartLinkKind): Int = when (kind) {
        SmartLinkKind.URL -> 0
        SmartLinkKind.DATE -> 1
        SmartLinkKind.PHONE -> 2
    }

    private fun buildDateMatch(
        start: Int,
        end: Int,
        raw: String,
        date: LocalDate,
        zoneId: ZoneId
    ): DetectedSmartLink {
        val epochMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        return DetectedSmartLink(
            start = start,
            end = end,
            rawText = raw,
            kind = SmartLinkKind.DATE,
            targetUri = "content://com.android.calendar/time/$epochMs",
            epochMillis = epochMs
        )
    }

    private fun validCalendarDateOrNull(year: Int, month: Int, day: Int): LocalDate? {
        if (year !in 1900..2100) return null
        return runCatching { LocalDate.of(year, month, day) }.getOrNull()
    }

    private fun parseWrittenDate(normalized: String): LocalDate? =
        runCatching {
            val cleaned = normalized.replace(collapseWhitespaceRegex, " ").trim()
            LocalDate.parse(cleaned, writtenMonthFormatter)
        }.getOrNull()

    private fun trimTrailingUrlPunctuation(raw: String): String {
        var s = raw
        while (s.isNotEmpty()) {
            val last = s.last()
            if (last in URL_TRAILING_PUNCTUATION) {
                s = s.dropLast(1)
            } else if (last == ')') {
                // Keep closing parentheses that balance a Wikipedia style path, but trim
                // closing punctuation that has no matching opener in the URL.
                var depth = 0
                for (ch in s) {
                    when (ch) {
                        '(' -> depth++
                        ')' -> depth--
                    }
                }
                if (depth < 0) {
                    s = s.dropLast(1)
                } else {
                    break
                }
            } else {
                break
            }
        }
        return s
    }

    private val URL_TRAILING_PUNCTUATION = setOf('.', ',', ';', ':', '!', '?', '\'')

    private fun hasDisqualifyingNumericNeighbor(text: String, start: Int, end: Int): Boolean {
        val before = text.getOrNull(start - 1)
        val after = text.getOrNull(end)
        if (before != null && (before.isLetterOrDigit() || before == '-' || before == '.')) return true
        if (after != null && (after.isLetterOrDigit() || after == '-')) return true
        return false
    }

    private fun hasDisqualifyingPhoneNeighbor(text: String, start: Int, end: Int): Boolean {
        val before = text.getOrNull(start - 1)
        val beforePrev = text.getOrNull(start - 2)
        val after = text.getOrNull(end)
        val afterNext = text.getOrNull(end + 1)
        if (before != null && (before.isLetterOrDigit() || before == '_' || before == '/' || before == '-')) return true
        if (before == '.' && beforePrev?.isDigit() == true) return true
        if (after != null && (after.isLetterOrDigit() || after == '_' || after == '/' || after == '-')) return true
        if (after == '.' && afterNext?.isDigit() == true) return true
        return false
    }

    private fun collectExcludedIntervals(text: String): List<IntRange> {
        val excluded = mutableListOf<IntRange>()

        // 1. Fenced code blocks
        var offset = 0
        var inFence = false
        var fenceChar = ' '
        var fenceLen = 0
        var fenceStart = 0
        val lines = text.split('\n')
        for (line in lines) {
            val trimmed = line.trimEnd('\r')
            val m = fenceLineRegex.matchEntire(trimmed)
            if (!inFence && m != null) {
                val fence = m.groupValues[1]
                inFence = true
                fenceChar = fence[0]
                fenceLen = fence.length
                fenceStart = offset
            } else if (inFence) {
                val close = trimmed.trim()
                if (close.length >= fenceLen && close.all { it == fenceChar }) {
                    inFence = false
                    excluded += fenceStart..(offset + line.length)
                }
            }
            offset += line.length + 1
        }
        if (inFence) {
            excluded += fenceStart..text.length
        }

        // 2. Explicit Markdown links [label](url) outside fenced blocks
        for (m in markdownLinkRegex.findAll(text)) {
            if (!isOverlappingAny(m.range.first, m.range.last + 1, excluded)) {
                excluded += m.range.first..(m.range.last + 1)
            }
        }

        // 3. Inline code spans (`...`) and math spans ($...$, $$...$$) outside fences
        var i = 0
        val n = text.length
        while (i < n) {
            val containingFence = excluded.firstOrNull { i in it }
            if (containingFence != null && containingFence.last > i) {
                i = containingFence.last
                continue
            }
            val ch = text[i]
            if (ch == '\\' && i + 1 < n) {
                i += 2
                continue
            }
            if (ch == '`') {
                var ticks = 0
                while (i + ticks < n && text[i + ticks] == '`') ticks++
                val closePattern = "`".repeat(ticks)
                val closeIdx = text.indexOf(closePattern, i + ticks)
                if (closeIdx != -1) {
                    val end = closeIdx + ticks
                    excluded += i..end
                    i = end
                    continue
                }
            } else if (ch == '$') {
                val isDisplay = i + 1 < n && text[i + 1] == '$'
                if (isDisplay) {
                    val closeIdx = text.indexOf("$$", i + 2)
                    if (closeIdx != -1) {
                        val end = closeIdx + 2
                        excluded += i..end
                        i = end
                        continue
                    }
                } else {
                    var j = i + 1
                    var found = -1
                    while (j < n && text[j] != '\n') {
                        if (text[j] == '\\') {
                            j += 2
                            continue
                        }
                        if (text[j] == '$') {
                            found = j
                            break
                        }
                        j++
                    }
                    if (found > i + 1) {
                        val end = found + 1
                        excluded += i..end
                        i = end
                        continue
                    }
                }
            }
            i++
        }

        return excluded
    }

    private fun isOverlappingAny(start: Int, end: Int, ranges: List<IntRange>): Boolean =
        ranges.any { start < it.last && end > it.first }
}

object SmartLinkIntentHelper {

    fun openSmartLink(
        context: Context,
        link: DetectedSmartLink,
        onError: (String) -> Unit
    ) {
        val intent = when (link.kind) {
            SmartLinkKind.URL -> Intent(Intent.ACTION_VIEW, Uri.parse(link.targetUri))
            SmartLinkKind.PHONE -> Intent(Intent.ACTION_DIAL, Uri.parse(link.targetUri))
            SmartLinkKind.DATE -> Intent(Intent.ACTION_VIEW, Uri.parse(link.targetUri))
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        runCatching {
            context.startActivity(intent)
        }.onFailure {
            val fallbackMsg = when (link.kind) {
                SmartLinkKind.URL -> "No browser found to open link."
                SmartLinkKind.PHONE -> "No dialer app found on this device."
                SmartLinkKind.DATE -> "No calendar app found for date link."
            }
            onError(fallbackMsg)
        }
    }
}
