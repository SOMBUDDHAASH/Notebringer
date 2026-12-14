package com.notebringer.app.data.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.LruCache
import com.notebringer.app.core.MemoryProfile
import com.notebringer.app.data.local.storage.VaultStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt

private data class PdfTileCacheKey(
    val relativePath: String,
    val pageIndex: Int,
    val bucketLongestEdgePx: Int
)

private class ManagedPdfDocument(
    val file: File,
    val pfd: ParcelFileDescriptor,
    val renderer: PdfRenderer,
    val mutex: Mutex = Mutex()
) {
    fun closeQuietly() {
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

/**
 * Thread-safe manager around Android's `PdfRenderer`.
 *
 * `PdfRenderer` is not thread-safe and allows only one open `PdfRenderer.Page` at a time per
 * renderer instance; each document handle is guarded by a dedicated Kotlin `Mutex`.
 */
@Singleton
class PdfBackgroundRenderer @Inject constructor(
    private val vaultStorageManager: VaultStorageManager,
    private val memoryProfile: MemoryProfile
) {
    private val openDocuments = ConcurrentHashMap<String, ManagedPdfDocument>()
    private val openLock = Mutex()

    private val maxCacheBytes: Int = memoryProfile.config.pdfCacheMaxBytes

    private val bitmapCache = object : LruCache<PdfTileCacheKey, Bitmap>(maxCacheBytes) {
        override fun sizeOf(key: PdfTileCacheKey, value: Bitmap): Int = value.byteCount
    }

    suspend fun renderDisplayPage(
        relativePath: String,
        pageIndex: Int,
        requestedLongestEdgePx: Int
    ): Bitmap? {
        val bucketedEdge = bucketLongestEdgePx(requestedLongestEdgePx)
        val cacheKey = PdfTileCacheKey(relativePath, pageIndex, bucketedEdge)
        bitmapCache.get(cacheKey)?.takeIf { !it.isRecycled }?.let { return it }

        val rendered = renderInternal(
            relativePath = relativePath,
            pageIndex = pageIndex,
            targetWidthPx = null,
            targetHeightPx = null,
            longestEdgePx = bucketedEdge,
            renderMode = PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY
        ) ?: return null

        bitmapCache.put(cacheKey, rendered)
        return rendered
    }

    suspend fun renderExactForExport(
        relativePath: String,
        pageIndex: Int,
        targetWidthPx: Int,
        targetHeightPx: Int
    ): Bitmap? = renderInternal(
        relativePath = relativePath,
        pageIndex = pageIndex,
        targetWidthPx = targetWidthPx.coerceAtLeast(1),
        targetHeightPx = targetHeightPx.coerceAtLeast(1),
        longestEdgePx = max(targetWidthPx, targetHeightPx),
        renderMode = PdfRenderer.Page.RENDER_MODE_FOR_PRINT
    )

    suspend fun releaseDocument(relativePath: String) {
        openLock.withLock {
            val removed = openDocuments.remove(relativePath)
            if (removed != null) {
                removed.mutex.withLock {
                    removed.closeQuietly()
                }
            }
        }
        evictCacheForPath(relativePath)
    }

    suspend fun releaseNoteDocuments(noteId: String) {
        val prefix = "${VaultStorageManager.NOTES_DIR_NAME}/$noteId/"
        val matching = openDocuments.keys.filter { it.startsWith(prefix) }
        matching.forEach { releaseDocument(it) }
    }

    suspend fun releaseAll() {
        openLock.withLock {
            val entries = openDocuments.values.toList()
            openDocuments.clear()
            entries.forEach { doc ->
                doc.mutex.withLock {
                    doc.closeQuietly()
                }
            }
        }
        bitmapCache.evictAll()
    }

    private suspend fun renderInternal(
        relativePath: String,
        pageIndex: Int,
        targetWidthPx: Int?,
        targetHeightPx: Int?,
        longestEdgePx: Int,
        renderMode: Int
    ): Bitmap? = withContext(Dispatchers.IO) {
        val doc = getOrOpenDocument(relativePath) ?: return@withContext null
        doc.mutex.withLock {
            if (pageIndex < 0 || pageIndex >= doc.renderer.pageCount) {
                return@withLock null
            }
            doc.renderer.openPage(pageIndex).use { page ->
                val pageW = page.width.coerceAtLeast(1)
                val pageH = page.height.coerceAtLeast(1)

                val (outW, outH) = if (targetWidthPx != null && targetHeightPx != null) {
                    targetWidthPx to targetHeightPx
                } else {
                    val scale = longestEdgePx.toFloat() / max(pageW, pageH).toFloat()
                    (pageW * scale).roundToInt().coerceAtLeast(1) to
                        (pageH * scale).roundToInt().coerceAtLeast(1)
                }

                val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
                // Fill opaque white so transparent PDF backgrounds never render black
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, renderMode)
                bitmap
            }
        }
    }

    private suspend fun getOrOpenDocument(relativePath: String): ManagedPdfDocument? {
        openDocuments[relativePath]?.let { return it }
        return openLock.withLock {
            openDocuments[relativePath]?.let { return@withLock it }
            val file = runCatching { vaultStorageManager.resolveVaultFile(relativePath) }.getOrNull()
                ?: return@withLock null
            if (!file.exists()) return@withLock null

            val opened = runCatching {
                val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                val renderer = PdfRenderer(pfd)
                ManagedPdfDocument(file, pfd, renderer)
            }.getOrNull() ?: return@withLock null

            openDocuments[relativePath] = opened
            opened
        }
    }

    fun trimCache(keepFraction: Float) {
        val target = (maxCacheBytes * keepFraction.coerceIn(0f, 1f)).toInt()
        bitmapCache.trimToSize(target)
    }

    fun evictAllCache() {
        bitmapCache.evictAll()
    }

    private fun evictCacheForPath(relativePath: String) {
        val snapshot = bitmapCache.snapshot()
        snapshot.keys
            .filter { it.relativePath == relativePath }
            .forEach { bitmapCache.remove(it) }
    }

    companion object {
        fun bucketLongestEdgePx(requestedPx: Int): Int {
            val edges = MemoryProfile.activeBucketEdges
            val maxEdge = MemoryProfile.activeMaxPdfEdgePx
            val clamped = requestedPx.coerceIn(360, maxEdge)
            return edges.firstOrNull { it >= clamped } ?: maxEdge
        }

        /**
         * Hue-preserving luminance inversion (`L' = 255 - L`) for displaying white PDF slides on
         * dark paper without distorting saturated diagram colors (`red`, `blue`, `green`).
         */
        val luminanceInversionColorFilter: ColorMatrixColorFilter by lazy {
            ColorMatrixColorFilter(
                ColorMatrix(
                    floatArrayOf(
                        0.5748f, -1.4304f, -0.1444f, 0f, 255f,
                        -0.4252f, -0.4304f, -0.1444f, 0f, 255f,
                        -0.4252f, -1.4304f, 0.8556f, 0f, 255f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
    }
}
