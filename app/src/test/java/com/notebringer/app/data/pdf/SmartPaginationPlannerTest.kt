package com.notebringer.app.data.pdf

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartPaginationPlannerTest {

    @Test
    fun `empty or zero height input returns empty list`() {
        assertEquals(emptyList<PageSlice>(), SmartPaginationPlanner.plan(0f, 700f, emptyList()))
        assertEquals(emptyList<PageSlice>(), SmartPaginationPlanner.plan(-10f, 700f, emptyList()))
        assertEquals(emptyList<PageSlice>(), SmartPaginationPlanner.plan(500f, 0f, emptyList()))
    }

    @Test
    fun `prefers whitespace gap over cutting through display equation or table row`() {
        val printableH = 780f
        // Display equation spans right across y = 780 (from 745 to 825)
        val spans = listOf(
            KeepTogetherSpan(100f, 730f, KeepTogetherPriority.LOW),
            KeepTogetherSpan(745f, 825f, KeepTogetherPriority.HIGH)
        )

        val slices = SmartPaginationPlanner.plan(
            totalHeightPt = 1400f,
            printableHeightPt = printableH,
            spans = spans
        )

        assertTrue(slices.size >= 2)
        val firstCut = slices[0].endYPt
        assertTrue(
            "Expected cut ($firstCut) before display equation start 745f",
            firstCut <= 745.5f && firstCut >= 600f
        )
        assertEquals(firstCut, slices[1].startYPt, 0.01f)
        assertEquals(1400f, slices.last().endYPt, 0.01f)
    }

    @Test
    fun `honors heading plus first line orphan prevention`() {
        val printableH = 780f
        // Heading at 735..760 paired with first paragraph line ending at 790 -> HIGH span 735..790
        val spans = listOf(
            KeepTogetherSpan(735f, 790f, KeepTogetherPriority.HIGH)
        )

        val slices = SmartPaginationPlanner.plan(
            totalHeightPt = 1200f,
            printableHeightPt = printableH,
            spans = spans
        )

        val cut = slices[0].endYPt
        assertTrue(
            "Expected heading + first line kept together by cutting at or before 735f, got $cut",
            cut <= 735.5f
        )
    }

    @Test
    fun `splits cleanly across multiple A4 printable slices`() {
        val printableH = 785f
        val lineSpans = (0 until 120).map { i ->
            val top = i * 20f
            KeepTogetherSpan(top, top + 16f, KeepTogetherPriority.HIGH)
        }

        val slices = SmartPaginationPlanner.plan(
            totalHeightPt = 2400f,
            printableHeightPt = printableH,
            spans = lineSpans
        )

        assertTrue(slices.size >= 3)
        assertEquals(0f, slices.first().startYPt, 0.01f)
        assertEquals(2400f, slices.last().endYPt, 0.01f)
        for (i in 0 until slices.lastIndex) {
            assertEquals(slices[i].endYPt, slices[i + 1].startYPt, 0.01f)
            assertTrue(slices[i].endYPt > slices[i].startYPt)
        }
        // None of the cuts slice through the interior of any line span
        for (slice in slices.dropLast(1)) {
            val cut = slice.endYPt
            assertTrue(lineSpans.none { cut > it.topPt + 0.6f && cut < it.bottomPt - 0.6f })
        }
    }

    @Test
    fun `oversized indivisible element terminates without infinite loop`() {
        val printableH = 700f
        val hugeEquation = listOf(
            KeepTogetherSpan(topPt = 100f, bottomPt = 1500f, priority = KeepTogetherPriority.HIGH)
        )

        val slices = SmartPaginationPlanner.plan(
            totalHeightPt = 1600f,
            printableHeightPt = printableH,
            spans = hugeEquation
        )

        assertEquals(3, slices.size)
        assertEquals(0f, slices.first().startYPt, 0.01f)
        assertEquals(1600f, slices.last().endYPt, 0.01f)
    }
}
