package com.notebringer.app.data.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SmartLinkDetectorTest {

    private val testZone = ZoneId.of("Asia/Kolkata")

    @Test
    fun `urls trim stray trailing punctuation while keeping balanced wiki parens`() {
        val input = "See (https://example.com/docs/intro), https://en.wikipedia.org/wiki/Cache_(computing). Wait: http://test.org/a?b=1!"
        val links = SmartLinkDetector.detect(input, testZone)
        val urls = links.filter { it.kind == SmartLinkKind.URL }.map { it.targetUri }

        assertEquals(
            listOf(
                "https://example.com/docs/intro",
                "https://en.wikipedia.org/wiki/Cache_(computing)",
                "http://test.org/a?b=1"
            ),
            urls
        )
    }

    @Test
    fun `phone detector accepts formatted numbers and ignores hex or plain numbers`() {
        val input = "Call +91 98765 43210 or (415) 555-0192 or 800-555-0140. Ignore hex 0x1234567890, roll 2026121401, and const 123456789012."
        val phones = SmartLinkDetector.detect(input, testZone)
            .filter { it.kind == SmartLinkKind.PHONE }

        assertEquals(
            listOf("tel:+919876543210", "tel:4155550192", "tel:8005550140"),
            phones.map { it.targetUri }
        )
    }

    @Test
    fun `dates parse iso slash and written formats to local midnight millis`() {
        val input = "Deadlines: 2026-12-14, 15/01/2027, Dec 14, 2026, and 18 January 2027."
        val dates = SmartLinkDetector.detect(input, testZone)
            .filter { it.kind == SmartLinkKind.DATE }

        assertEquals(4, dates.size)
        val dec14Millis = LocalDate.of(2026, 12, 14).atStartOfDay(testZone).toInstant().toEpochMilli()
        val jan15Millis = LocalDate.of(2027, 1, 15).atStartOfDay(testZone).toInstant().toEpochMilli()
        val jan18Millis = LocalDate.of(2027, 1, 18).atStartOfDay(testZone).toInstant().toEpochMilli()

        assertEquals(dec14Millis, dates[0].epochMillis)
        assertEquals(jan15Millis, dates[1].epochMillis)
        assertEquals(dec14Millis, dates[2].epochMillis)
        assertEquals(jan18Millis, dates[3].epochMillis)
        assertNotNull(dates[0].targetUri.takeIf { it.startsWith("content://com.android.calendar/time/") })
    }

    @Test
    fun `skips fenced code inline code math delimiters and explicit markdown links`() {
        val input = """
            Inline `https://inside-code.dev 2026-12-14` and math ${'$'}2026-12-14 + 800-555-0100${'$'} or [Docs](https://docs.example.com).
            ```kotlin
            val endpoint = "https://code-block.org/v1"
            val phone = "+1-800-555-0199"
            ```
            Outside URL: https://valid-outside.org
        """.trimIndent()

        val links = SmartLinkDetector.detect(input, testZone)
        assertEquals(1, links.size)
        assertEquals("https://valid-outside.org", links.first().targetUri)
        assertTrue(links.none { it.rawText.contains("code-block") || it.rawText.contains("inside-code") })
    }
}
