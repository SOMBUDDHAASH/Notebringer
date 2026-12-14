package com.notebringer.app.data.pkm

import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.ContentBlockType
import com.notebringer.app.data.local.entity.NoteRevisionEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class RevisionBlockSnapshot(
    val id: String,
    val pageId: String,
    val type: ContentBlockType,
    val placement: BlockPlacement,
    val xPt: Float,
    val yPt: Float,
    val widthPt: Float,
    val heightPt: Float,
    val rotationDeg: Float = 0f,
    val zIndex: Int = 0,
    val rawContent: String,
    val sourceApp: String? = null
)

object RevisionSnapshotCodec {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun isTextSnapshotBlock(block: ContentBlockEntity): Boolean =
        block.type == ContentBlockType.AI_MARKDOWN || block.type == ContentBlockType.TEXT_BOX

    fun encodeTextBlocks(blocks: List<ContentBlockEntity>): String {
        val sortedSnapshots = blocks
            .filter(::isTextSnapshotBlock)
            .sortedWith(compareBy<ContentBlockEntity> { it.pageId }.thenBy { it.zIndex }.thenBy { it.id })
            .map { block ->
                RevisionBlockSnapshot(
                    id = block.id,
                    pageId = block.pageId,
                    type = block.type,
                    placement = block.placement,
                    xPt = block.xPt,
                    yPt = block.yPt,
                    widthPt = block.widthPt,
                    heightPt = block.heightPt,
                    rotationDeg = block.rotationDeg,
                    zIndex = block.zIndex,
                    rawContent = block.rawContent,
                    sourceApp = block.sourceApp
                )
            }
        return json.encodeToString(sortedSnapshots)
    }

    fun decodeTextBlocks(snapshotJson: String): List<RevisionBlockSnapshot> {
        if (snapshotJson.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString<List<RevisionBlockSnapshot>>(snapshotJson)
        }.getOrDefault(emptyList())
    }

    fun buildPreviewSummary(snapshotJson: String, maxChars: Int = 180): String {
        val snapshots = decodeTextBlocks(snapshotJson)
        if (snapshots.isEmpty()) return "(No text/Markdown content)"
        val joined = snapshots
            .map { it.rawContent.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n• ")
        if (joined.isEmpty()) return "(Empty text boxes)"
        return if (joined.length <= maxChars) joined else joined.substring(0, maxChars).trimEnd() + "…"
    }
}

object RevisionHistoryPolicy {
    const val MIN_REVISION_INTERVAL_MS: Long = 5L * 60L * 1000L
    const val MAX_REVISIONS_PER_NOTE: Int = 15

    fun shouldCaptureAutoRevision(
        latestRevision: NoteRevisionEntity?,
        currentTitle: String,
        currentSnapshotJson: String,
        nowEpochMs: Long,
        minIntervalMs: Long = MIN_REVISION_INTERVAL_MS
    ): Boolean {
        val decodedCurrent = RevisionSnapshotCodec.decodeTextBlocks(currentSnapshotJson)
        val hasAnyNonBlankText = decodedCurrent.any { it.rawContent.isNotBlank() }
        if (!hasAnyNonBlankText && latestRevision == null) {
            return false
        }
        if (latestRevision == null) {
            return true
        }
        val elapsedMs = nowEpochMs - latestRevision.createdAt
        if (elapsedMs < minIntervalMs) {
            return false
        }
        val titleChanged = latestRevision.title.trim() != currentTitle.trim()
        val blocksChanged = latestRevision.blocksSnapshotJson != currentSnapshotJson
        return titleChanged || blocksChanged
    }

    /**
     * Given a list of revisions for one note, returns IDs exceeding [keepLimit] starting from
     * the oldest timestamps so at most [keepLimit] newest revisions are retained.
     */
    fun selectExcessRevisionIdsForPruning(
        revisions: List<NoteRevisionEntity>,
        keepLimit: Int = MAX_REVISIONS_PER_NOTE
    ): List<String> {
        if (keepLimit <= 0) return revisions.map { it.id }
        if (revisions.size <= keepLimit) return emptyList()
        return revisions
            .sortedByDescending { it.createdAt }
            .drop(keepLimit)
            .map { it.id }
    }
}
