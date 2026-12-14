package com.notebringer.app.data.local.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FtsQuerySanitizerTest {

    @Test
    fun `blank or punctuation-only input returns null`() {
        assertNull(FtsQuerySanitizer.toPrefixQuery(""))
        assertNull(FtsQuerySanitizer.toPrefixQuery("   \\ / $ * \"  "))
    }

    @Test
    fun `latex expressions sanitize into safe prefix tokens`() {
        assertEquals(
            "overline* AND text* AND rd*",
            FtsQuerySanitizer.toPrefixQuery("\\overline{\\text{RD}}")
        )
        assertEquals(
            "overline* AND rd*",
            FtsQuerySanitizer.toPrefixQuery("\\overline{RD}")
        )
    }

    @Test
    fun `fts boolean keywords are lowercased so they do not act as operators`() {
        assertEquals(
            "notes* AND and* AND or* AND not*",
            FtsQuerySanitizer.toPrefixQuery("Notes AND OR NOT")
        )
    }
}
