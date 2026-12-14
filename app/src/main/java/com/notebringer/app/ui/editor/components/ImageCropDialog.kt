package com.notebringer.app.ui.editor.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.RestartAlt
import androidx.compose.material.icons.outlined.Rotate90DegreesCw
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.notebringer.app.data.media.ImageBlockMetadata
import com.notebringer.app.data.media.ImageTransformRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot

private enum class CropDragMode {
    NONE,
    TOP_LEFT,
    TOP_RIGHT,
    BOTTOM_LEFT,
    BOTTOM_RIGHT,
    MOVE_BOX
}

@Composable
fun ImageCropDialog(
    imageFilePath: String,
    initialMetadata: ImageBlockMetadata,
    onApply: (ImageBlockMetadata) -> Unit,
    onDismiss: () -> Unit
) {
    var meta by remember(imageFilePath, initialMetadata) {
        mutableStateOf(initialMetadata.normalized())
    }

    val previewBitmap by produceState<ImageBitmap?>(initialValue = null, imageFilePath, meta.quarterTurns) {
        value = withContext(Dispatchers.IO) {
            val rotatedOnlyMeta = ImageBlockMetadata(quarterTurns = meta.quarterTurns)
            ImageTransformRenderer.decodeTransformedBitmap(
                filePath = imageFilePath,
                metadata = rotatedOnlyMeta,
                maxLongestEdgePx = 1280
            )?.asImageBitmap()
        }
    }

    val density = LocalDensity.current
    val handleHitRadiusPx = with(density) { 28.dp.toPx() }
    val primaryColor = MaterialTheme.colorScheme.primary

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Crop & Rotate Image", style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                }

                BoxWithConstraints(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .background(Color.Black.copy(alpha = 0.85f), MaterialTheme.shapes.medium),
                    contentAlignment = Alignment.Center
                ) {
                    val bmp = previewBitmap
                    if (bmp == null) {
                        CircularProgressIndicator()
                    } else {
                        val containerW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                        val containerH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                        val imgAspect = bmp.width.toFloat() / bmp.height.coerceAtLeast(1)
                        val boxAspect = containerW / containerH
                        val fitW: Float
                        val fitH: Float
                        if (imgAspect >= boxAspect) {
                            fitW = containerW
                            fitH = containerW / imgAspect
                        } else {
                            fitH = containerH
                            fitW = containerH * imgAspect
                        }
                        val imgLeft = (containerW - fitW) * 0.5f
                        val imgTop = (containerH - fitH) * 0.5f

                        Image(
                            bitmap = bmp,
                            contentDescription = "Crop preview",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.fillMaxSize()
                        )

                        var dragMode by remember { mutableStateOf(CropDragMode.NONE) }

                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(fitW, fitH, imgLeft, imgTop) {
                                    detectDragGestures(
                                        onDragStart = { start ->
                                            val cLeft = imgLeft + meta.cropLeft * fitW
                                            val cTop = imgTop + meta.cropTop * fitH
                                            val cRight = imgLeft + meta.cropRight * fitW
                                            val cBottom = imgTop + meta.cropBottom * fitH

                                            val corners = listOf(
                                                CropDragMode.TOP_LEFT to Offset(cLeft, cTop),
                                                CropDragMode.TOP_RIGHT to Offset(cRight, cTop),
                                                CropDragMode.BOTTOM_LEFT to Offset(cLeft, cBottom),
                                                CropDragMode.BOTTOM_RIGHT to Offset(cRight, cBottom)
                                            )
                                            val cornerHit = corners
                                                .minByOrNull { (_, p) -> hypot(start.x - p.x, start.y - p.y) }
                                                ?.takeIf { (_, p) -> hypot(start.x - p.x, start.y - p.y) <= handleHitRadiusPx }
                                                ?.first

                                            dragMode = cornerHit ?: if (
                                                start.x in cLeft..cRight && start.y in cTop..cBottom
                                            ) {
                                                CropDragMode.MOVE_BOX
                                            } else {
                                                CropDragMode.NONE
                                            }
                                        },
                                        onDragEnd = { dragMode = CropDragMode.NONE },
                                        onDragCancel = { dragMode = CropDragMode.NONE },
                                        onDrag = { change, dragAmount ->
                                            if (dragMode == CropDragMode.NONE) return@detectDragGestures
                                            change.consume()
                                            val dxNorm = dragAmount.x / fitW.coerceAtLeast(1f)
                                            val dyNorm = dragAmount.y / fitH.coerceAtLeast(1f)
                                            val minSpan = ImageBlockMetadata.MIN_CROP_SPAN

                                            meta = when (dragMode) {
                                                CropDragMode.TOP_LEFT -> meta.copy(
                                                    cropLeft = (meta.cropLeft + dxNorm).coerceIn(0f, meta.cropRight - minSpan),
                                                    cropTop = (meta.cropTop + dyNorm).coerceIn(0f, meta.cropBottom - minSpan)
                                                )
                                                CropDragMode.TOP_RIGHT -> meta.copy(
                                                    cropRight = (meta.cropRight + dxNorm).coerceIn(meta.cropLeft + minSpan, 1f),
                                                    cropTop = (meta.cropTop + dyNorm).coerceIn(0f, meta.cropBottom - minSpan)
                                                )
                                                CropDragMode.BOTTOM_LEFT -> meta.copy(
                                                    cropLeft = (meta.cropLeft + dxNorm).coerceIn(0f, meta.cropRight - minSpan),
                                                    cropBottom = (meta.cropBottom + dyNorm).coerceIn(meta.cropTop + minSpan, 1f)
                                                )
                                                CropDragMode.BOTTOM_RIGHT -> meta.copy(
                                                    cropRight = (meta.cropRight + dxNorm).coerceIn(meta.cropLeft + minSpan, 1f),
                                                    cropBottom = (meta.cropBottom + dyNorm).coerceIn(meta.cropTop + minSpan, 1f)
                                                )
                                                CropDragMode.MOVE_BOX -> {
                                                    val w = meta.cropRight - meta.cropLeft
                                                    val h = meta.cropBottom - meta.cropTop
                                                    val newL = (meta.cropLeft + dxNorm).coerceIn(0f, 1f - w)
                                                    val newT = (meta.cropTop + dyNorm).coerceIn(0f, 1f - h)
                                                    meta.copy(
                                                        cropLeft = newL,
                                                        cropTop = newT,
                                                        cropRight = newL + w,
                                                        cropBottom = newT + h
                                                    )
                                                }
                                                CropDragMode.NONE -> meta
                                            }
                                        }
                                    )
                                }
                        ) {
                            val cLeft = imgLeft + meta.cropLeft * fitW
                            val cTop = imgTop + meta.cropTop * fitH
                            val cRight = imgLeft + meta.cropRight * fitW
                            val cBottom = imgTop + meta.cropBottom * fitH

                            // Outer dimmed scrim masks cropped regions
                            val scrim = Color.Black.copy(alpha = 0.56f)
                            drawRect(scrim, topLeft = Offset(imgLeft, imgTop), size = Size(fitW, (cTop - imgTop).coerceAtLeast(0f)))
                            drawRect(scrim, topLeft = Offset(imgLeft, cBottom), size = Size(fitW, (imgTop + fitH - cBottom).coerceAtLeast(0f)))
                            drawRect(scrim, topLeft = Offset(imgLeft, cTop), size = Size((cLeft - imgLeft).coerceAtLeast(0f), cBottom - cTop))
                            drawRect(scrim, topLeft = Offset(cRight, cTop), size = Size((imgLeft + fitW - cRight).coerceAtLeast(0f), cBottom - cTop))

                            drawRect(
                                color = Color.White,
                                topLeft = Offset(cLeft, cTop),
                                size = Size(cRight - cLeft, cBottom - cTop),
                                style = Stroke(width = 3f)
                            )

                            val r = with(density) { 8.dp.toPx() }
                            listOf(
                                Offset(cLeft, cTop),
                                Offset(cRight, cTop),
                                Offset(cLeft, cBottom),
                                Offset(cRight, cBottom)
                            ).forEach { corner ->
                                drawCircle(color = Color.White, radius = r, center = corner)
                                drawCircle(color = primaryColor, radius = r, center = corner, style = Stroke(width = 3f))
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { meta = meta.rotateQuarterTurnClockwise() }) {
                            Icon(Icons.Outlined.Rotate90DegreesCw, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Rotate 90°")
                        }
                        OutlinedButton(onClick = { meta = ImageBlockMetadata() }) {
                            Icon(Icons.Outlined.RestartAlt, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text("Reset")
                        }
                    }
                    Button(onClick = { onApply(meta.normalized()) }) {
                        Text("Apply")
                    }
                }
            }
        }
    }
}
