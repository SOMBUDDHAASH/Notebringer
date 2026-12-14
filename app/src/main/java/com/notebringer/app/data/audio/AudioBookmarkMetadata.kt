package com.notebringer.app.data.audio

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs

@Serializable
data class AudioBookmarkMetadata(
    val durationMs: Long = 0L,
    val recordedAtEpochMs: Long = 0L,
    val title: String = "Recording",
    val strokeTimestamps: Map<String, Long> = emptyMap(),
    val pageIdByStroke: Map<String, String> = emptyMap()
) {

    fun withStrokeTimestamp(
        strokeId: String,
        pageId: String,
        offsetMs: Long
    ): AudioBookmarkMetadata = copy(
        strokeTimestamps = strokeTimestamps + (strokeId to offsetMs.coerceAtLeast(0L)),
        pageIdByStroke = pageIdByStroke + (strokeId to pageId)
    )

    fun remapStrokeId(
        oldStrokeId: String,
        newStrokeId: String,
        newPageId: String? = null
    ): AudioBookmarkMetadata {
        val existingMs = strokeTimestamps[oldStrokeId] ?: return this
        val targetPageId = newPageId ?: pageIdByStroke[oldStrokeId]
        val nextTimestamps = strokeTimestamps - oldStrokeId + (newStrokeId to existingMs)
        val nextPages = if (targetPageId != null) {
            pageIdByStroke - oldStrokeId + (newStrokeId to targetPageId)
        } else {
            pageIdByStroke - oldStrokeId
        }
        return copy(
            strokeTimestamps = nextTimestamps,
            pageIdByStroke = nextPages
        )
    }

    fun strokesNearPlayhead(
        playheadMs: Long,
        windowMs: Long = 1_000L
    ): Set<String> {
        if (strokeTimestamps.isEmpty()) return emptySet()
        return strokeTimestamps.entries
            .filter { (_, ts) -> abs(ts - playheadMs) <= windowMs }
            .mapTo(HashSet()) { it.key }
    }

    fun findClosestStrokeNearTime(targetMs: Long): String? =
        strokeTimestamps.entries
            .minByOrNull { (_, ts) -> abs(ts - targetMs) }
            ?.key

    fun encodeJson(): String = json.encodeToString(this)

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun decodeOrDefault(raw: String?): AudioBookmarkMetadata {
            if (raw.isNullOrBlank()) return AudioBookmarkMetadata()
            return runCatching {
                json.decodeFromString<AudioBookmarkMetadata>(raw)
            }.getOrDefault(AudioBookmarkMetadata())
        }

        fun formatDurationMs(ms: Long): String {
            val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return if (hours > 0L) {
                String.format("%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format("%02d:%02d", minutes, seconds)
            }
        }
    }
}
