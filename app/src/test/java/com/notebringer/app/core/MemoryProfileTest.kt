package com.notebringer.app.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryProfileTest {

    @Test
    fun `4gb tablet selects LOW memory tier caps and pdf buckets`() {
        val config = MemoryProfileResolver.resolve(
            totalMemBytes = 4_000_000_000L,
            isLowRamDevice = false
        )

        assertEquals(MemoryTier.LOW, config.tier)
        assertEquals(24 * 1024 * 1024, config.pdfCacheMaxBytes)
        assertArrayEquals(intArrayOf(600, 1024, 1600), config.pdfBucketEdgesPx)
        assertEquals(1600, config.pdfMaxDisplayEdgePx)
        assertEquals(4, config.decodedStrokeCachePages)
        assertEquals(12 * 1024 * 1024, config.latexBitmapCacheMaxBytes)
    }

    @Test
    fun `exact threshold and lowRam flag force LOW tier`() {
        val atThreshold = MemoryProfileResolver.resolve(
            totalMemBytes = MemoryProfileResolver.LOW_RAM_THRESHOLD_BYTES,
            isLowRamDevice = false
        )
        assertEquals(MemoryTier.LOW, atThreshold.tier)

        val flaggedLowRamOnLargeMem = MemoryProfileResolver.resolve(
            totalMemBytes = 8L * 1024 * 1024 * 1024,
            isLowRamDevice = true
        )
        assertEquals(MemoryTier.LOW, flaggedLowRamOnLargeMem.tier)
    }

    @Test
    fun `8gb tablet selects STANDARD memory tier caps`() {
        val config = MemoryProfileResolver.resolve(
            totalMemBytes = 8L * 1024 * 1024 * 1024,
            isLowRamDevice = false
        )

        assertEquals(MemoryTier.STANDARD, config.tier)
        assertEquals(48 * 1024 * 1024, config.pdfCacheMaxBytes)
        assertArrayEquals(intArrayOf(720, 1240, 1860, 2200), config.pdfBucketEdgesPx)
        assertEquals(2200, config.pdfMaxDisplayEdgePx)
        assertEquals(8, config.decodedStrokeCachePages)
        assertEquals(24 * 1024 * 1024, config.latexBitmapCacheMaxBytes)
    }
}
