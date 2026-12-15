package com.notebringer.app.ui.editor.history

import com.notebringer.app.data.ink.PersistedStroke
import com.notebringer.app.data.local.entity.BlockPlacement
import com.notebringer.app.data.local.entity.ContentBlockEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Extensible command contract for per-note Undo/Redo.
 * Phase 2 covers ink stroke commands; Phase 3 will add ContentBlock commands without
 * altering the stack mechanics.
 */
sealed interface EditorCommand {
    val pageId: String
}

sealed interface InkEditorCommand : EditorCommand {
    fun apply(current: List<PersistedStroke>): List<PersistedStroke>
    fun revert(current: List<PersistedStroke>): List<PersistedStroke>

    data class AddStroke(
        override val pageId: String,
        val stroke: PersistedStroke
    ) : InkEditorCommand {
        override fun apply(current: List<PersistedStroke>): List<PersistedStroke> =
            if (current.any { it.id == stroke.id }) current else current + stroke

        override fun revert(current: List<PersistedStroke>): List<PersistedStroke> =
            current.filterNot { it.id == stroke.id }
    }

    data class AddStrokes(
        override val pageId: String,
        val strokes: List<PersistedStroke>
    ) : InkEditorCommand {
        override fun apply(current: List<PersistedStroke>): List<PersistedStroke> {
            val existing = current.map { it.id }.toHashSet()
            return current + strokes.filterNot { it.id in existing }
        }

        override fun revert(current: List<PersistedStroke>): List<PersistedStroke> {
            val ids = strokes.map { it.id }.toHashSet()
            return current.filterNot { it.id in ids }
        }
    }

    data class RemoveStrokes(
        override val pageId: String,
        val removed: List<IndexedStroke>
    ) : InkEditorCommand {
        override fun apply(current: List<PersistedStroke>): List<PersistedStroke> {
            val ids = removed.map { it.stroke.id }.toHashSet()
            return current.filterNot { it.id in ids }
        }

        override fun revert(current: List<PersistedStroke>): List<PersistedStroke> {
            val mutable = current.toMutableList()
            val existingIds = mutable.map { it.id }.toHashSet()
            for (entry in removed.sortedBy { it.originalIndex }) {
                if (entry.stroke.id !in existingIds) {
                    val idx = entry.originalIndex.coerceIn(0, mutable.size)
                    mutable.add(idx, entry.stroke)
                    existingIds += entry.stroke.id
                }
            }
            return mutable
        }
    }

    data class ReplaceStrokes(
        override val pageId: String,
        val replacements: List<StrokeReplacement>
    ) : InkEditorCommand {
        override fun apply(current: List<PersistedStroke>): List<PersistedStroke> {
            val byId = replacements.associateBy { it.original.stroke.id }
            return buildList(current.size + replacements.size) {
                for (item in current) {
                    val rep = byId[item.id]
                    if (rep != null) {
                        addAll(rep.replacements)
                    } else {
                        add(item)
                    }
                }
            }
        }

        override fun revert(current: List<PersistedStroke>): List<PersistedStroke> {
            val replacementIds = replacements.flatMap { it.replacements }.map { it.id }.toHashSet()
            val mutable = current.filterNot { it.id in replacementIds }.toMutableList()
            val existingIds = mutable.map { it.id }.toHashSet()
            for (rep in replacements.sortedBy { it.original.originalIndex }) {
                val orig = rep.original
                if (orig.stroke.id !in existingIds) {
                    val idx = orig.originalIndex.coerceIn(0, mutable.size)
                    mutable.add(idx, orig.stroke)
                    existingIds += orig.stroke.id
                }
            }
            return mutable
        }
    }
}

data class IndexedStroke(
    val originalIndex: Int,
    val stroke: PersistedStroke
)

data class StrokeReplacement(
    val original: IndexedStroke,
    val replacements: List<PersistedStroke>
)

sealed interface BlockEditorCommand : EditorCommand {
    fun apply(current: List<ContentBlockEntity>): List<ContentBlockEntity>
    fun revert(current: List<ContentBlockEntity>): List<ContentBlockEntity>

    data class AddBlock(
        override val pageId: String,
        val block: ContentBlockEntity
    ) : BlockEditorCommand {
        override fun apply(current: List<ContentBlockEntity>): List<ContentBlockEntity> =
            if (current.any { it.id == block.id }) current else current + block

        override fun revert(current: List<ContentBlockEntity>): List<ContentBlockEntity> =
            current.filterNot { it.id == block.id }
    }

    data class RemoveBlock(
        override val pageId: String,
        val block: ContentBlockEntity
    ) : BlockEditorCommand {
        override fun apply(current: List<ContentBlockEntity>): List<ContentBlockEntity> =
            current.filterNot { it.id == block.id }

        override fun revert(current: List<ContentBlockEntity>): List<ContentBlockEntity> =
            if (current.any { it.id == block.id }) current else current + block
    }

    data class UpdateBlockContent(
        override val pageId: String,
        val blockId: String,
        val beforeContent: String,
        val afterContent: String,
        val beforeEditingRaw: Boolean,
        val afterEditingRaw: Boolean
    ) : BlockEditorCommand {
        override fun apply(current: List<ContentBlockEntity>): List<ContentBlockEntity> =
            current.map { b ->
                if (b.id == blockId) {
                    b.copy(
                        rawContent = afterContent,
                        isEditingRaw = afterEditingRaw,
                        updatedAt = System.currentTimeMillis()
                    )
                } else b
            }

        override fun revert(current: List<ContentBlockEntity>): List<ContentBlockEntity> =
            current.map { b ->
                if (b.id == blockId) {
                    b.copy(
                        rawContent = beforeContent,
                        isEditingRaw = beforeEditingRaw,
                        updatedAt = System.currentTimeMillis()
                    )
                } else b
            }
    }

    data class TransformBlock(
        override val pageId: String,
        val blockId: String,
        val beforeXPt: Float,
        val beforeYPt: Float,
        val beforeWidthPt: Float,
        val beforeHeightPt: Float,
        val beforeZIndex: Int,
        val beforePlacement: BlockPlacement,
        val afterXPt: Float,
        val afterYPt: Float,
        val afterWidthPt: Float,
        val afterHeightPt: Float,
        val afterZIndex: Int,
        val afterPlacement: BlockPlacement
    ) : BlockEditorCommand {
        override fun apply(current: List<ContentBlockEntity>): List<ContentBlockEntity> =
            current.map { b ->
                if (b.id == blockId) {
                    b.copy(
                        xPt = afterXPt,
                        yPt = afterYPt,
                        widthPt = afterWidthPt,
                        heightPt = afterHeightPt,
                        zIndex = afterZIndex,
                        placement = afterPlacement,
                        updatedAt = System.currentTimeMillis()
                    )
                } else b
            }

        override fun revert(current: List<ContentBlockEntity>): List<ContentBlockEntity> =
            current.map { b ->
                if (b.id == blockId) {
                    b.copy(
                        xPt = beforeXPt,
                        yPt = beforeYPt,
                        widthPt = beforeWidthPt,
                        heightPt = beforeHeightPt,
                        zIndex = beforeZIndex,
                        placement = beforePlacement,
                        updatedAt = System.currentTimeMillis()
                    )
                } else b
            }
    }

    data class UpdateBlockMetadataAndSize(
        override val pageId: String,
        val blockId: String,
        val beforeMetadataJson: String?,
        val beforeWidthPt: Float,
        val beforeHeightPt: Float,
        val afterMetadataJson: String?,
        val afterWidthPt: Float,
        val afterHeightPt: Float
    ) : BlockEditorCommand {
        override fun apply(current: List<ContentBlockEntity>): List<ContentBlockEntity> =
            current.map { b ->
                if (b.id == blockId) {
                    b.copy(
                        metadataJson = afterMetadataJson,
                        widthPt = afterWidthPt,
                        heightPt = afterHeightPt,
                        updatedAt = System.currentTimeMillis()
                    )
                } else b
            }

        override fun revert(current: List<ContentBlockEntity>): List<ContentBlockEntity> =
            current.map { b ->
                if (b.id == blockId) {
                    b.copy(
                        metadataJson = beforeMetadataJson,
                        widthPt = beforeWidthPt,
                        heightPt = beforeHeightPt,
                        updatedAt = System.currentTimeMillis()
                    )
                } else b
            }
    }
}

/** A single reversible move that changes a block's owning page without duplicating its row. */
data class CrossPageBlockMoveCommand(
    override val pageId: String,
    val targetPageId: String,
    val before: ContentBlockEntity,
    val after: ContentBlockEntity
) : EditorCommand

/**
 * Bounded per-note Command Pattern Undo/Redo stack (max 100 steps).
 */
class EditorHistoryManager(
    private val maxSteps: Int = DEFAULT_MAX_STEPS
) {
    private val undoStack = ArrayDeque<EditorCommand>()
    private val redoStack = ArrayDeque<EditorCommand>()

    private val _canUndo = MutableStateFlow(false)
    val canUndo: StateFlow<Boolean> = _canUndo.asStateFlow()

    private val _canRedo = MutableStateFlow(false)
    val canRedo: StateFlow<Boolean> = _canRedo.asStateFlow()

    fun record(command: EditorCommand) {
        if (undoStack.size >= maxSteps) {
            undoStack.removeFirst()
        }
        undoStack.addLast(command)
        redoStack.clear()
        publishFlags()
    }

    fun popUndo(): EditorCommand? {
        if (undoStack.isEmpty()) return null
        val cmd = undoStack.removeLast()
        redoStack.addLast(cmd)
        publishFlags()
        return cmd
    }

    fun popRedo(): EditorCommand? {
        if (redoStack.isEmpty()) return null
        val cmd = redoStack.removeLast()
        undoStack.addLast(cmd)
        publishFlags()
        return cmd
    }

    fun purgeForPage(pageId: String) {
        fun belongsToPage(command: EditorCommand): Boolean =
            command.pageId == pageId ||
                (command is CrossPageBlockMoveCommand && command.targetPageId == pageId)
        undoStack.removeAll(::belongsToPage)
        redoStack.removeAll(::belongsToPage)
        publishFlags()
    }

    fun clear() {
        undoStack.clear()
        redoStack.clear()
        publishFlags()
    }

    private fun publishFlags() {
        _canUndo.value = undoStack.isNotEmpty()
        _canRedo.value = redoStack.isNotEmpty()
    }

    companion object {
        const val DEFAULT_MAX_STEPS = 100
    }
}
