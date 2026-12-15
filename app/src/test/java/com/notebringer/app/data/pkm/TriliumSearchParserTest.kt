package com.notebringer.app.data.pkm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class TriliumSearchParserTest {

    private val fixedClock: Clock = Clock.fixed(
        Instant.parse("2026-12-15T10:30:00Z"),
        ZoneOffset.UTC
    )

    @Test
    fun `parses plain text quoted phrases negations and respects AND OR grouping precedence`() {
        val grouped = TriliumSearchParser.parse("""(#dsp OR @signals) "fourier transform" -draft NOT #archived""")
        assertTrue(grouped.parseHints.isEmpty())

        val root = grouped.expression as SearchExpr.And
        assertEquals(4, root.children.size)

        val orGroup = root.children[0] as SearchExpr.Or
        assertEquals(SearchExpr.LabelExists("dsp"), orGroup.children[0])
        assertEquals(SearchExpr.LabelExists("signals"), orGroup.children[1])

        assertEquals(SearchExpr.QuotedPhrase("fourier transform"), root.children[1])
        assertEquals(SearchExpr.Not(SearchExpr.TextToken("draft")), root.children[2])
        assertEquals(SearchExpr.Not(SearchExpr.LabelExists("archived")), root.children[3])

        // FTS pre-filter collects only guaranteed positive text tokens, skipping OR/NOT clauses
        assertEquals(listOf("fourier", "transform"), grouped.requiredPositiveFtsTerms)

        // Explicit OR binds looser than implicit/explicit AND
        val prec = TriliumSearchParser.parse("#a OR #b #c")
        val topOr = prec.expression as SearchExpr.Or
        assertEquals(SearchExpr.LabelExists("a"), topOr.children[0])
        assertEquals(
            SearchExpr.And(listOf(SearchExpr.LabelExists("b"), SearchExpr.LabelExists("c"))),
            topOr.children[1]
        )
    }

    @Test
    fun `parses all label relation and virtual property operators without breaking inline symbols`() {
        val q = TriliumSearchParser.parse(
            """@year>=2026 #tag!=done #notes*=wave #prefix^=Lab #file$=pdf #temp=-5 ~ref="Linear Algebra" title*=DSP dateModified>=TODAY-7 in=folder_42"""
        )
        assertTrue(q.parseHints.isEmpty())
        val children = (q.expression as SearchExpr.And).children

        assertEquals(SearchExpr.LabelComparison("year", SearchCompareOp.GTE, "2026"), children[0])
        assertEquals(SearchExpr.LabelComparison("tag", SearchCompareOp.NEQ, "done"), children[1])
        assertEquals(SearchExpr.LabelComparison("notes", SearchCompareOp.CONTAINS, "wave"), children[2])
        assertEquals(SearchExpr.LabelComparison("prefix", SearchCompareOp.STARTS_WITH, "Lab"), children[3])
        assertEquals(SearchExpr.LabelComparison("file", SearchCompareOp.ENDS_WITH, "pdf"), children[4])
        assertEquals(SearchExpr.LabelComparison("temp", SearchCompareOp.EQ, "-5"), children[5])
        assertEquals(SearchExpr.RelationComparison("ref", SearchCompareOp.EQ, "Linear Algebra"), children[6])
        assertEquals(SearchExpr.PropertyComparison(VirtualProperty.TITLE, SearchCompareOp.CONTAINS, "DSP"), children[7])
        assertEquals(SearchExpr.PropertyComparison(VirtualProperty.DATE_MODIFIED, SearchCompareOp.GTE, "TODAY-7"), children[8])
        assertEquals(SearchExpr.SubtreeFilter("folder_42"), children[9])

        // Words containing #, @, or bare property keywords without operators remain plain text
        val plain = TriliumSearchParser.parse("c# user@example.com title in notes")
        assertTrue(plain.parseHints.isEmpty())
        assertEquals(
            listOf("c", "user", "example", "com", "title", "in", "notes"),
            plain.requiredPositiveFtsTerms
        )
        assertTrue((plain.expression as SearchExpr.And).children.all { it is SearchExpr.TextToken })
    }

    @Test
    fun `date resolver handles dynamic TODAY MONTH YEAR offsets accurately`() {
        val today = TriliumDateResolver.parseDateRange("TODAY", fixedClock)
        assertEquals(ResolvedDateRange(LocalDate.of(2026, 12, 15), LocalDate.of(2026, 12, 15)), today)

        val weekAgo = TriliumDateResolver.parseDateRange("TODAY-7", fixedClock)
        assertEquals(ResolvedDateRange(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 8)), weekAgo)

        val tomorrow = TriliumDateResolver.parseDateRange("TODAY+1", fixedClock)
        assertEquals(ResolvedDateRange(LocalDate.of(2026, 12, 16), LocalDate.of(2026, 12, 16)), tomorrow)

        val thisMonth = TriliumDateResolver.parseDateRange("MONTH", fixedClock)
        assertEquals(ResolvedDateRange(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)), thisMonth)

        val lastYear = TriliumDateResolver.parseDateRange("YEAR-1", fixedClock)
        assertEquals(ResolvedDateRange(LocalDate.of(2025, 1, 1), LocalDate.of(2025, 12, 31)), lastYear)
    }

    @Test
    fun `malformed queries never throw and produce helpful parse hints or plain text fallback`() {
        val malformedInputs = listOf(
            """"unclosed phrase""",
            "(#dsp OR",
            "(((",
            ")))",
            "#course=",
            "#=",
            "~",
            "AND OR NOT",
            "fourier ((",
            "'; DROP TABLE notes; --",
            "x=5"
        )

        for (raw in malformedInputs) {
            val res = TriliumSearchParser.parse(raw)
            assertNotNull("Expected non-null parse result for '$raw'", res)
            assertTrue("Expected parse hint for malformed '$raw'", res.parseHints.isNotEmpty())
        }

        val partial = TriliumSearchParser.parse("fourier ((")
        assertNotNull(partial.expression)
        assertTrue(partial.parseHints.isNotEmpty())

        val emptyBroken = TriliumSearchParser.parse("#=")
        assertNull(emptyBroken.expression)
        assertFalse(emptyBroken.parseHints.isEmpty())
    }
}
