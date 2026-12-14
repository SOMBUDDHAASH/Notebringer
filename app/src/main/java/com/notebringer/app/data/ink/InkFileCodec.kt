package com.notebringer.app.data.ink

import androidx.ink.brush.Brush
import androidx.ink.storage.decode
import androidx.ink.storage.encode
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInputBatch
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Versioned binary envelope around `androidx.ink.storage` (`StrokeInputBatch`) serialization.
 *
 * Envelope format (version 1):
 * - magic: Int (0x4E42494B = "NBIK")
 * - formatVersion: Int (1)
 * - strokeCount: Int
 * - Per stroke:
 *   - strokeIdMsb: Long
 *   - strokeIdLsb: Long
 *   - toolType: length-prefixed UTF-8 string
 *   - brushFamilyId: length-prefixed UTF-8 string
 *   - colorArgb: Int
 *   - sizePt: Float
 *   - epsilon: Float
 *   - batchByteLength: Int
 *   - batchBytes: ByteArray (gzipped protobuf produced by `StrokeInputBatch.encode`)
 */
@Singleton
class InkFileCodec @Inject constructor() {

    fun encodeToBytes(strokes: List<PersistedStroke>): ByteArray {
        val baos = ByteArrayOutputStream(strokes.size * 256 + 16)
        DataOutputStream(baos).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(FORMAT_VERSION)
            out.writeInt(strokes.size)

            for (item in strokes) {
                val uuid = parseUuidOrDeterministic(item.id)
                out.writeLong(uuid.mostSignificantBits)
                out.writeLong(uuid.leastSignificantBits)
                writeUtf8(out, item.toolType.name)
                writeUtf8(out, item.brushFamilyId)
                out.writeInt(item.authoredColorArgb)
                out.writeFloat(item.sizePt)
                out.writeFloat(item.epsilon)

                val batchOut = ByteArrayOutputStream()
                item.stroke.inputs.encode(batchOut)
                val batchBytes = batchOut.toByteArray()
                out.writeInt(batchBytes.size)
                out.write(batchBytes)
            }
            out.flush()
        }
        return baos.toByteArray()
    }

    fun decode(bytes: ByteArray): List<PersistedStroke> {
        if (bytes.isEmpty()) return emptyList()
        return DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            readEnvelope(input)
        }
    }

    fun decode(file: File): List<PersistedStroke> {
        if (!file.exists() || file.length() == 0L) return emptyList()
        return DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
            readEnvelope(input)
        }
    }

    fun writeAtomically(targetFile: File, strokes: List<PersistedStroke>): Long {
        val bytes = encodeToBytes(strokes)
        val parent = targetFile.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }

        val tmpFile = File(parent, "${targetFile.name}.tmp")
        FileOutputStream(tmpFile).use { fos ->
            fos.write(bytes)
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
            Files.move(
                tmpFile.toPath(),
                targetFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
        return bytes.size.toLong()
    }

    private fun readEnvelope(input: DataInputStream): List<PersistedStroke> {
        val magic = try {
            input.readInt()
        } catch (_: EOFException) {
            return emptyList()
        }
        if (magic != MAGIC) {
            throw IOException("Invalid ink file magic header: 0x${magic.toString(16)}")
        }

        val version = input.readInt()
        if (version != FORMAT_VERSION) {
            throw IOException("Unsupported ink file version: $version")
        }

        val count = input.readInt()
        if (count < 0 || count > MAX_STROKES_PER_LAYER) {
            throw IOException("Invalid stroke count: $count")
        }

        val result = ArrayList<PersistedStroke>(count)
        repeat(count) {
            val msb = input.readLong()
            val lsb = input.readLong()
            val strokeId = UUID(msb, lsb).toString()
            val toolName = readUtf8(input)
            val familyId = readUtf8(input)
            val colorArgb = input.readInt()
            val sizePt = input.readFloat()
            val epsilon = input.readFloat()
            val batchLen = input.readInt()
            if (batchLen < 0 || batchLen > MAX_SINGLE_BATCH_BYTES) {
                throw IOException("Invalid stroke batch length: $batchLen")
            }
            val batchBytes = ByteArray(batchLen)
            input.readFully(batchBytes)

            val toolType = InkToolType.fromNameOrFamilyId(toolName, familyId)
            val batch = StrokeInputBatch.decode(ByteArrayInputStream(batchBytes))
            val brush: Brush = InkBrushFactory.createBrush(
                toolType = toolType,
                colorArgb = colorArgb,
                sizePt = sizePt,
                opacity = 1.0f, // colorArgb already contains authored alpha
                epsilon = epsilon
            )
            val stroke = Stroke(brush, batch)
            result += PersistedStroke(
                id = strokeId,
                toolType = toolType,
                brushFamilyId = familyId,
                authoredColorArgb = colorArgb,
                sizePt = sizePt,
                epsilon = epsilon,
                stroke = stroke
            )
        }
        return result
    }

    private fun writeUtf8(out: DataOutputStream, value: String) {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        out.writeInt(bytes.size)
        out.write(bytes)
    }

    private fun readUtf8(input: DataInputStream): String {
        val len = input.readInt()
        if (len < 0 || len > 4096) {
            throw IOException("Invalid string length in ink header: $len")
        }
        val bytes = ByteArray(len)
        input.readFully(bytes)
        return String(bytes, StandardCharsets.UTF_8)
    }

    private fun parseUuidOrDeterministic(id: String): UUID =
        runCatching { UUID.fromString(id) }
            .getOrElse { UUID.nameUUIDFromBytes(id.toByteArray(StandardCharsets.UTF_8)) }

    companion object {
        const val MAGIC: Int = 0x4E42494B // "NBIK"
        const val FORMAT_VERSION: Int = 1
        private const val MAX_STROKES_PER_LAYER = 500_000
        private const val MAX_SINGLE_BATCH_BYTES = 16 * 1024 * 1024
    }
}
