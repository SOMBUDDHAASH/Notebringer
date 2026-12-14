package com.notebringer.app.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.notebringer.app.data.local.storage.VaultStorageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.max
import kotlin.math.roundToInt

data class ImportedImageResult(
    val relativePath: String,
    val pixelWidth: Int,
    val pixelHeight: Int
)

/**
 * Decodes, downsamples (`<= 2048 px` longest edge for 4 GB RAM safety), applies EXIF orientation,
 * and atomically persists WebP image assets into `vault/notes/<noteId>/assets/<blockId>.webp`.
 */
@Singleton
class ImageImportManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vaultStorageManager: VaultStorageManager
) {

    suspend fun importImageUri(
        noteId: String,
        blockId: String,
        uri: Uri
    ): ImportedImageResult? = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val exifOrientation = runCatching {
            resolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        } ?: return@withContext null

        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return@withContext null

        var inSampleSize = 1
        while (max(rawW, rawH) / (inSampleSize * 2) >= MAX_IMAGE_EDGE_PX) {
            inSampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return@withContext null

        var oriented: Bitmap? = null
        var scaled: Bitmap? = null
        try {
            oriented = applyExifOrientation(decoded, exifOrientation)
            val maxDim = max(oriented.width, oriented.height)
            val finalBitmap = if (maxDim > MAX_IMAGE_EDGE_PX) {
                val factor = MAX_IMAGE_EDGE_PX.toFloat() / maxDim.toFloat()
                val dstW = (oriented.width * factor).roundToInt().coerceAtLeast(1)
                val dstH = (oriented.height * factor).roundToInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(oriented, dstW, dstH, true).also { scaled = it }
            } else {
                oriented
            }

            vaultStorageManager.ensureNoteDirectory(noteId)
            val relativePath = vaultStorageManager.defaultAssetRelativePath(noteId, "$blockId.webp")
            val targetFile = vaultStorageManager.resolveVaultFile(relativePath)
            writeWebpAtomically(targetFile, finalBitmap)

            ImportedImageResult(
                relativePath = relativePath,
                pixelWidth = finalBitmap.width,
                pixelHeight = finalBitmap.height
            )
        } catch (_: Throwable) {
            null
        } finally {
            scaled?.takeIf { !it.isRecycled }?.recycle()
            if (oriented != null && oriented !== decoded && !oriented.isRecycled) {
                oriented.recycle()
            }
            if (!decoded.isRecycled) {
                decoded.recycle()
            }
        }
    }

    private fun applyExifOrientation(source: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            else -> return source
        }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    private fun writeWebpAtomically(targetFile: File, bitmap: Bitmap) {
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmpFile = File(parent, "${targetFile.name}.tmp")
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }
        FileOutputStream(tmpFile).use { fos ->
            bitmap.compress(format, WEBP_QUALITY, fos)
            fos.flush()
            fos.fd.sync()
        }
        try {
            Files.move(
                tmpFile.toPath(),
                targetFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmpFile.toPath(), targetFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        private const val MAX_IMAGE_EDGE_PX = 2048
        private const val WEBP_QUALITY = 88
    }
}
