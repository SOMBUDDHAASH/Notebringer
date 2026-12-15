package com.notebringer.app.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import com.notebringer.app.data.backup.VaultMutationCoordinator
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
 * Copies picked URIs once into a cache temp file, reads EXIF orientation cleanly, downsamples
 * (`<= 2048 px` longest edge for 4 GB RAM safety), and atomically persists WebP image assets into
 * `vault/notes/<noteId>/assets/<blockId>.webp`.
 */
@Singleton
class ImageImportManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vaultStorageManager: VaultStorageManager,
    private val vaultMutationCoordinator: VaultMutationCoordinator
) {

    suspend fun importImageUri(
        noteId: String,
        blockId: String,
        uri: Uri
    ): ImportedImageResult? = importImageUriResult(noteId, blockId, uri).getOrNull()

    suspend fun importImageUriResult(
        noteId: String,
        blockId: String,
        uri: Uri
    ): Result<ImportedImageResult> = withContext(Dispatchers.IO) {
        val cacheDir = context.cacheDir.apply { if (!exists()) mkdirs() }
        val tempFile = runCatching { File.createTempFile("img_import_", ".tmp", cacheDir) }
            .getOrElse { return@withContext Result.failure(it) }

        var decoded: Bitmap? = null
        var oriented: Bitmap? = null
        var scaled: Bitmap? = null
        try {
            val resolver = context.contentResolver
            resolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output ->
                    input.copyTo(output, DEFAULT_BUFFER_SIZE)
                    output.flush()
                }
            } ?: return@withContext Result.failure(
                IllegalStateException("Unable to open image stream from provider.")
            )

            if (!tempFile.exists() || tempFile.length() <= 0L) {
                return@withContext Result.failure(
                    IllegalStateException("Selected image file is empty.")
                )
            }

            val exifOrientation = runCatching {
                ExifInterface(tempFile.absolutePath).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(tempFile.absolutePath, bounds)
            val rawW = bounds.outWidth
            val rawH = bounds.outHeight

            val initialBitmap = if (rawW > 0 && rawH > 0) {
                var inSampleSize = 1
                while (max(rawW, rawH) / (inSampleSize * 2) >= MAX_IMAGE_EDGE_PX) {
                    inSampleSize *= 2
                }
                val decodeOpts = BitmapFactory.Options().apply {
                    this.inSampleSize = inSampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                BitmapFactory.decodeFile(tempFile.absolutePath, decodeOpts)
                    ?: decodeWithImageDecoderFallback(tempFile)
            } else {
                decodeWithImageDecoderFallback(tempFile)
            }

            decoded = initialBitmap ?: return@withContext Result.failure(
                IllegalStateException("Unsupported or unreadable image format.")
            )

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

            vaultMutationCoordinator.withVaultWriteLock {
                vaultStorageManager.ensureNoteDirectory(noteId)
                val relativePath = vaultStorageManager.defaultAssetRelativePath(noteId, "$blockId.webp")
                val targetFile = vaultStorageManager.resolveVaultFile(relativePath)
                writeWebpAtomically(targetFile, finalBitmap)

                Result.success(
                    ImportedImageResult(
                        relativePath = relativePath,
                        pixelWidth = finalBitmap.width,
                        pixelHeight = finalBitmap.height
                    )
                )
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            scaled?.takeIf { !it.isRecycled }?.recycle()
            if (oriented != null && oriented !== decoded && !oriented.isRecycled) {
                oriented.recycle()
            }
            if (decoded != null && !decoded.isRecycled) {
                decoded.recycle()
            }
            runCatching { tempFile.delete() }
        }
    }

    private fun decodeWithImageDecoderFallback(file: File): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        return runCatching {
            val source = ImageDecoder.createSource(file)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val longest = max(w, h)
                if (longest > MAX_IMAGE_EDGE_PX && w > 0 && h > 0) {
                    val scale = MAX_IMAGE_EDGE_PX.toFloat() / longest.toFloat()
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(1),
                        (h * scale).roundToInt().coerceAtLeast(1)
                    )
                }
            }
        }.getOrNull()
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
            runCatching { fos.fd.sync() }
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
