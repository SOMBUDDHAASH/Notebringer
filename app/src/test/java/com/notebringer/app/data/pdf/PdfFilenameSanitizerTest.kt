package com.notebringer.app.data.pdf

import org.junit.Assert.assertEquals
import org.junit.Test

class PdfFilenameSanitizerTest {

    @Test
    fun `strips single or repeated pdf suffixes case insensitively`() {
        assertEquals("Lecture_04.pdf", PdfFilenameSanitizer.toPdfFileName("Lecture_04.pdf"))
        assertEquals("Lecture_04.pdf", PdfFilenameSanitizer.toPdfFileName("Lecture_04.PDF.pdf"))
        assertEquals("Notes", PdfFilenameSanitizer.sanitizeBaseName("  Notes .pdf  "))
    }

    @Test
    fun `replaces illegal filesystem characters`() {
        assertEquals(
            "OS_Notes_Unit_1.pdf",
            PdfFilenameSanitizer.toPdfFileName("OS/Notes:Unit*1")
        )
        assertEquals(
            "a_b_c_d_e_f_g_h_i_.pdf",
            PdfFilenameSanitizer.toPdfFileName("a/b\\c:d*e?f\"g<h>i|")
        )
    }

    @Test
    fun `blank or punctuation-only names fall back cleanly`() {
        assertEquals("Notebringer_Note.pdf", PdfFilenameSanitizer.toPdfFileName(""))
        assertEquals("Notebringer_Note.pdf", PdfFilenameSanitizer.toPdfFileName("   .pdf  "))
        assertEquals("Notebringer_Note.pdf", PdfFilenameSanitizer.toPdfFileName("..."))
    }
}
