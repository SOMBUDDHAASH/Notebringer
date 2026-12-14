package com.notebringer.app.data.ink

import androidx.ink.brush.Brush
import androidx.ink.brush.BrushFamily
import androidx.ink.brush.StockBrushes
import androidx.ink.strokes.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.roundToInt

enum class InkToolType(
    val displayName: String,
    val brushFamilyId: String,
    val defaultSizePt: Float,
    val defaultOpacity: Float
) {
    PEN(
        displayName = "Pen",
        brushFamilyId = "stock:pressure_pen",
        defaultSizePt = 2.0f,
        defaultOpacity = 1.0f
    ),
    FOUNTAIN_PEN(
        displayName = "Fountain",
        brushFamilyId = "stock:fountain_pen",
        defaultSizePt = 3.2f,
        defaultOpacity = 1.0f
    ),
    HIGHLIGHTER(
        displayName = "Highlighter",
        brushFamilyId = "stock:highlighter",
        defaultSizePt = 14.0f,
        defaultOpacity = 0.42f
    ),
    MARKER(
        displayName = "Marker",
        brushFamilyId = "stock:marker",
        defaultSizePt = 5.0f,
        defaultOpacity = 1.0f
    );

    val isHighlighter: Boolean
        get() = this == HIGHLIGHTER

    companion object {
        fun fromNameOrFamilyId(rawName: String, familyId: String?): InkToolType =
            entries.firstOrNull { it.name == rawName }
                ?: entries.firstOrNull { it.brushFamilyId == familyId }
                ?: PEN
    }
}

enum class EraserMode(val displayName: String) {
    WHOLE_STROKE("Whole Stroke"),
    PARTIAL_AREA("Area Eraser")
}

enum class ActiveToolMode {
    BRUSH,
    ERASER,
    LASSO,
    INTERACT
}

@Serializable
enum class StylusButtonAction(val displayName: String) {
    HOLD_TO_ERASE("Hold to Erase"),
    FLOATING_PALETTE("Floating Palette"),
    LASSO_SELECT("Lasso Select")
}

@Serializable
data class BrushPreset(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val toolType: InkToolType,
    val colorArgb: Int,
    val sizePt: Float,
    val opacity: Float = toolType.defaultOpacity,
    val epsilon: Float = DEFAULT_EPSILON
) {
    companion object {
        const val DEFAULT_EPSILON = 0.1f
    }
}

@Serializable
data class EditorPreferences(
    val stylusOnlyMode: Boolean = false,
    val activeEraserMode: EraserMode = EraserMode.WHOLE_STROKE,
    val eraserRadiusPt: Float = 12f,
    val amoledDarkPaper: Boolean = false,
    val invertPdfInDarkPaper: Boolean = false,
    val shapeAutoSnapEnabled: Boolean = true,
    val stylusButtonAction: StylusButtonAction = StylusButtonAction.HOLD_TO_ERASE,
    val smartLinksEnabled: Boolean = true,
    val syncFolderUri: String? = null,
    val syncFolderLabel: String? = null,
    val lastSyncEpochMs: Long? = null,
    val lastUsedPresetId: String? = null
)

data class PersistedStroke(
    val id: String,
    val toolType: InkToolType,
    val brushFamilyId: String,
    val authoredColorArgb: Int,
    val sizePt: Float,
    val epsilon: Float,
    val stroke: Stroke
)

object InkBrushFactory {

    fun familyFor(toolType: InkToolType): BrushFamily = when (toolType) {
        InkToolType.PEN -> StockBrushes.pressurePen()
        InkToolType.FOUNTAIN_PEN -> StockBrushes.pressurePen()
        InkToolType.HIGHLIGHTER -> StockBrushes.highlighter()
        InkToolType.MARKER -> StockBrushes.marker()
    }

    fun createBrush(
        toolType: InkToolType,
        colorArgb: Int,
        sizePt: Float,
        opacity: Float = 1.0f,
        epsilon: Float = BrushPreset.DEFAULT_EPSILON
    ): Brush {
        val effectiveArgb = applyOpacity(colorArgb, opacity)
        return Brush.createWithColorIntArgb(
            family = familyFor(toolType),
            colorIntArgb = effectiveArgb,
            size = sizePt.coerceIn(MIN_BRUSH_SIZE_PT, MAX_BRUSH_SIZE_PT),
            epsilon = epsilon.coerceAtLeast(0.01f)
        )
    }

    fun adaptStrokeForPaper(
        item: PersistedStroke,
        isDarkPaper: Boolean
    ): Stroke {
        val adaptedArgb = InkColorAdapter.adaptForPaper(
            authoredColorArgb = item.authoredColorArgb,
            isDarkPaper = isDarkPaper,
            isHighlighter = item.toolType.isHighlighter
        )
        if (adaptedArgb == item.authoredColorArgb) return item.stroke
        val adaptedBrush = createBrush(
            toolType = item.toolType,
            colorArgb = adaptedArgb,
            sizePt = item.sizePt,
            opacity = 1.0f,
            epsilon = item.epsilon
        )
        return item.stroke.copy(brush = adaptedBrush)
    }

    fun applyOpacity(colorArgb: Int, opacity: Float): Int {
        val clamped = opacity.coerceIn(0.05f, 1.0f)
        val baseAlpha = (colorArgb ushr 24) and 0xFF
        val effectiveAlpha = if (baseAlpha == 0xFF) {
            (clamped * 255f).roundToInt().coerceIn(1, 255)
        } else {
            (baseAlpha * clamped).roundToInt().coerceIn(1, 255)
        }
        return (colorArgb and 0x00FFFFFF) or (effectiveAlpha shl 24)
    }

    const val MIN_BRUSH_SIZE_PT = 0.75f
    const val MAX_BRUSH_SIZE_PT = 24f

    val CuratedSwatches: List<Int> = listOf(
        0xFF111827.toInt(), // Deep charcoal / auto-flips white on dark paper
        0xFFFFFFFF.toInt(), // Pure white / auto-flips dark on light paper
        0xFF2563EB.toInt(), // Cobalt Blue
        0xFFDC2626.toInt(), // Crimson Red
        0xFF059669.toInt(), // Emerald Green
        0xFFD97706.toInt(), // Amber
        0xFF9333EA.toInt(), // Purple
        0xFFFACC15.toInt(), // Highlighter Yellow
        0xFF38BDF8.toInt(), // Sky Cyan
        0xFFFB7185.toInt()  // Coral Pink
    )

    fun rebuildStrokeWithCoordinates(
        points: List<Pair<Float, Float>>,
        brush: Brush,
        toolType: InputToolType,
        stepMs: Long = 8L,
        defaultPressure: Float = 0.55f,
        strokeUnitLengthCm: Float = 0.03527778f
    ): Stroke? {
        if (points.isEmpty()) return null
        val batch = MutableStrokeInputBatch()
        var elapsed = 0L
        points.forEachIndexed { idx, (px, py) ->
            batch.addOrThrow(
                type = toolType,
                x = px,
                y = py,
                elapsedTimeMillis = elapsed,
                strokeUnitLengthCm = strokeUnitLengthCm,
                pressure = defaultPressure,
                tiltRadians = StrokeInput.NO_TILT,
                orientationRadians = StrokeInput.NO_ORIENTATION
            )
            if (idx < points.lastIndex) {
                elapsed += stepMs
            }
        }
        return Stroke(brush, batch)
    }
}
