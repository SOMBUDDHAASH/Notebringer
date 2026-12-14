package com.notebringer.app.data.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageRangeParserTest {

    @Test
    fun `single page parses to zero-based index`() {
        val result = PageRangeParser.parse("3", totalPages = 5)
        assertEquals(PageRangeParseResult.Valid(listOf(2)), result)
    }

    @Test
    fun `contiguous range parses inclusive bounds`() {
        val result = PageRangeParser.parse("2-4", totalPages = 6)
        assertEquals(PageRangeParseResult.Valid(listOf(1, 2, 3)), result)
    }

    @Test
    fun `mixed unsorted overlapping ranges deduplicate and sort ascending`() {
        val result = PageRangeParser.parse(" 5, 1-3, 2-4 , 5 ", totalPages = 8)
        assertEquals(PageRangeParseResult.Valid(listOf(0, 1, 2, 3, 4)), result)
    }

    @Test
    fun `empty or blank input returns error`() {
        assertTrue(PageRangeParser.parse("   ", totalPages = 4) is PageRangeParseResult.Error)
        assertTrue(PageRangeParser.parse("", totalPages = 4) is PageRangeParseResult.Error)
    }

    @Test
    fun `reversed range returns error`() {
        val result = PageRangeParser.parse("4-2", totalPages = 6)
        assertTrue(result is PageRangeParseResult.Error)
    }

    @Test
    fun `zero negative or out of bounds indices return error`() {
        assertTrue(PageRangeParser.parse("0", totalPages = 5) is PageRangeParseResult.Error)
        assertTrue(PageRangeParser.parse("-1", totalPages = 5) is PageRangeParseResult.Error)
        assertTrue(PageRangeParser.parse("0-3", totalPages = 5) is PageRangeParseResult.Error)
        assertTrue(PageRangeParser.parse("6", totalPages = 5) is PageRangeParseResult.Error)
        assertTrue(PageRangeParser.parse("3-7", totalPages = 5) is PageRangeParseResult.Error)
        assertTrue(PageRangeParser.parse("1,", totalPages = 5) is PageRangeParseResult.Error)
        assertTrue(PageRangeParser.parse("abc", totalPages = 5) is PageRangeParseResult.Error)
        assertTrue(PageRangeParser.parse("1", totalPages = 0) is PageRangeParseResult.Error)
    }
}
