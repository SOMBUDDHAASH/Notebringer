package com.notebringer.app.data.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AudioBookmarkMetadataTest {

    @Test
    fun `json round trip preserves duration title and stroke timestamps`() {
        val original = AudioBookmarkMetadata(
            durationMs = 124_500L,
            recordedAtEpochMs = 1_765_000_000_000L,
            title = "OS Lecture 4",
            strokeTimestamps = mapOf("s1" to 4_200L, "s2" to 19_800L, "s3" to 25_000L),
            pageIdByStroke = mapOf("s1" to "p1", "s2" to "p1", "s3" to "p2")
        )

        val encoded = original.encodeJson()
        val decoded = AudioBookmarkMetadata.decodeOrDefault(encoded)

        assertEquals(original, decoded)
    }

    @Test
    fun `playhead proximity lookup and closest stroke behave deterministically`() {
        val meta = AudioBookmarkMetadata(
            durationMs = 60_000L,
            strokeTimestamps = mapOf(
                "early" to 2_000L,
                "near_before" to 14_250L,
                "exact" to 15_000L,
                "near_after" to 15_950L,
                "late" to 24_000L
            )
        )

        val near15s = meta.strokesNearPlayhead(playheadMs = 15_000L, windowMs = 1_000L)
        assertEquals(setOf("near_before", "exact", "near_after"), near15s)

        assertEquals("near_before", meta.findClosestStrokeNearTime(14_400L))
        assertEquals("late", meta.findClosestStrokeNearTime(23_500L))
        assertNull(AudioBookmarkMetadata().findClosestStrokeNearTime(5_000L))
    }

    @Test
    fun `remapping replaced stroke id carries over timestamp and page mapping`() {
        val meta = AudioBookmarkMetadata(
            strokeTimestamps = mapOf("raw-1" to 8_450L),
            pageIdByStroke = mapOf("raw-1" to "page-A")
        )
        val updated = meta.remapStrokeId("raw-1", "snapped-1")

        assertNull(updated.strokeTimestamps["raw-1"])
        assertEquals(8_450L, updated.strokeTimestamps["snapped-1"])
        assertEquals("page-A", updated.pageIdByStroke["snapped-1"])
    }
}
