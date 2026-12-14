package com.notebringer.app.ui.editor.blocks

import android.content.Context
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

private sealed interface LatexRenderState {
    data object Loading : LatexRenderState
    data class Ready(val entry: LatexBitmapEntry) : LatexRenderState
    data object Failed : LatexRenderState
}

data class LatexMeasureKey(
    val latex: String,
    val isDisplay: Boolean,
    val widthBucketPt: Int,
    val textColorArgb: Int
)

data class LatexMeasuredSize(
    val widthDp: Float,
    val heightDp: Float
)

object LatexSizeCache {
    private val cache = object : LinkedHashMap<LatexMeasureKey, LatexMeasuredSize>(256, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<LatexMeasureKey, LatexMeasuredSize>?
        ): Boolean = size > 512
    }

    @Synchronized
    fun get(key: LatexMeasureKey): LatexMeasuredSize? = cache[key]

    @Synchronized
    fun put(key: LatexMeasureKey, size: LatexMeasuredSize) {
        cache[key] = size
    }
}

object KatexAssetAvailability {
    @Volatile
    private var cachedAvailable: Boolean? = null

    fun hasRequiredAssets(context: Context): Boolean = isAvailable(context)

    fun isAvailable(context: Context): Boolean {
        cachedAvailable?.let { return it }
        val entries = runCatching { context.assets.list("katex").orEmpty().toSet() }
            .getOrDefault(emptySet())
        val available = "katex.min.js" in entries &&
            "katex.min.css" in entries &&
            "katex_template.html" in entries
        cachedAvailable = available
        return available
    }
}

/**
 * Lightweight offline LaTeX renderer displaying pre-snapshotted `ImageBitmap`s backed by
 * [SharedLatexBitmapRenderer] instead of mounting a live `WebView` per equation. Wide display
 * equations preserve smooth horizontal scrolling.
 */
@Composable
fun OfflineLatexView(
    latex: String,
    isDisplay: Boolean,
    textColorArgb: Int,
    fontSizePx: Float = if (isDisplay) 16f else 15f,
    widthBucketPt: Int = 300,
    onMeasured: ((LatexMeasuredSize) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current.density.coerceIn(1f, 4f)
    val assetsReady = remember(context) { KatexAssetAvailability.isAvailable(context) }

    if (!assetsReady) {
        Surface(
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
            shape = MaterialTheme.shapes.small,
            modifier = modifier
        ) {
            Text(
                text = "Offline KaTeX assets missing — run scripts/fetch_katex.ps1 ($latex)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
        return
    }

    val normalizedBucketPt = (widthBucketPt / 24) * 24
    val measureKey = remember(latex, isDisplay, normalizedBucketPt, textColorArgb) {
        LatexMeasureKey(
            latex = latex,
            isDisplay = isDisplay,
            widthBucketPt = normalizedBucketPt,
            textColorArgb = textColorArgb
        )
    }
    val bitmapKey = remember(measureKey, fontSizePx, density) {
        LatexBitmapKey(
            latex = latex,
            isDisplay = isDisplay,
            widthBucketPt = normalizedBucketPt.coerceAtLeast(48),
            textColorArgb = textColorArgb,
            fontSizeTenthsPt = (fontSizePx * 10f).roundToInt(),
            densityBucket = (density * 100f).roundToInt().coerceIn(100, 400)
        )
    }

    val renderer = remember(context) { SharedLatexBitmapRenderer.getOrCreate(context) }
    val cachedEntry = remember(bitmapKey) { renderer.getCached(bitmapKey) }

    val renderState by produceState<LatexRenderState>(
        initialValue = if (cachedEntry != null) LatexRenderState.Ready(cachedEntry) else LatexRenderState.Loading,
        key1 = bitmapKey
    ) {
        val current = renderer.getCached(bitmapKey)
        if (current != null) {
            val size = LatexMeasuredSize(current.widthDp, current.heightDp)
            LatexSizeCache.put(measureKey, size)
            onMeasured?.invoke(size)
            value = LatexRenderState.Ready(current)
            return@produceState
        }
        val rendered = runCatching {
            renderer.renderEquation(
                latex = latex,
                isDisplay = isDisplay,
                widthBucketPt = normalizedBucketPt.coerceAtLeast(48),
                textColorArgb = textColorArgb,
                fontSizePt = fontSizePx,
                density = density
            )
        }.getOrNull()
        if (rendered != null) {
            val size = LatexMeasuredSize(rendered.widthDp, rendered.heightDp)
            LatexSizeCache.put(measureKey, size)
            onMeasured?.invoke(size)
            value = LatexRenderState.Ready(rendered)
        } else {
            value = LatexRenderState.Failed
        }
    }

    val fallbackSize = remember(measureKey) {
        LatexSizeCache.get(measureKey) ?: LatexMeasuredSize(
            widthDp = if (isDisplay) 260f else (latex.length * 7f).coerceIn(28f, 240f),
            heightDp = if (isDisplay) 44f else 22f
        )
    }

    when (val state = renderState) {
        is LatexRenderState.Ready -> {
            val currentEntry = state.entry
            val safeWidthDp = currentEntry.widthDp.takeIf { it.isFinite() }?.coerceIn(14f, 2000f) ?: 24f
            val safeHeightDp = currentEntry.heightDp.takeIf { it.isFinite() }?.coerceIn(18f, 1200f) ?: 22f
            if (isDisplay) {
                Box(
                    modifier = modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        bitmap = currentEntry.imageBitmap,
                        contentDescription = latex,
                        contentScale = ContentScale.None,
                        modifier = Modifier.size(
                            width = safeWidthDp.dp,
                            height = safeHeightDp.dp
                        )
                    )
                }
            } else {
                Image(
                    bitmap = currentEntry.imageBitmap,
                    contentDescription = latex,
                    contentScale = ContentScale.FillBounds,
                    modifier = modifier.size(
                        width = safeWidthDp.dp,
                        height = safeHeightDp.dp
                    )
                )
            }
        }
        LatexRenderState.Loading -> {
            val pulseTransition = rememberInfiniteTransition(label = "katex_placeholder")
            val alpha by pulseTransition.animateFloat(
                initialValue = 0.08f,
                targetValue = 0.18f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 700),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "katex_alpha"
            )
            val safeW = fallbackSize.widthDp.takeIf { it.isFinite() }?.coerceIn(16f, 320f) ?: 28f
            val safeH = fallbackSize.heightDp.takeIf { it.isFinite() }?.coerceIn(18f, 160f) ?: 22f
            val placeholderModifier = if (isDisplay) {
                modifier
                    .fillMaxWidth()
                    .height(safeH.coerceAtLeast(28f).dp)
            } else {
                modifier
                    .width(safeW.dp)
                    .height(safeH.dp)
            }
            Box(
                modifier = placeholderModifier.background(
                    color = Color(textColorArgb).copy(alpha = alpha),
                    shape = MaterialTheme.shapes.extraSmall
                ),
                contentAlignment = Alignment.Center
            ) {
                if (isDisplay) {
                    Text(
                        text = latex,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = Color(textColorArgb).copy(alpha = 0.5f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 8.dp)
                    )
                }
            }
        }
        LatexRenderState.Failed -> {
            // Safe styled monospace fallback when KaTeX WebView fails or times out
            Surface(
                color = Color(textColorArgb).copy(alpha = 0.08f),
                shape = MaterialTheme.shapes.extraSmall,
                modifier = if (isDisplay) modifier.fillMaxWidth() else modifier
            ) {
                Text(
                    text = latex,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontSize = if (isDisplay) 13.sp else 12.sp
                    ),
                    color = Color(textColorArgb),
                    maxLines = if (isDisplay) 4 else 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = if (isDisplay) 6.dp else 2.dp)
                )
            }
        }
    }
}
