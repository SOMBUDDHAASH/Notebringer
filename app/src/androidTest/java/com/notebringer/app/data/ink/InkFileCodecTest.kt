package com.notebringer.app.data.ink

import android.content.Context
import androidx.compose.ui.geometry.Offset
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.notebringer.app.ui.editor.history.EditorHistoryManager
import com.notebringer.app.ui.editor.history.IndexedStroke
import com.notebringer.app.ui.editor.history.InkEditorCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class InkFileCodecTest {

    private fun buildSamplePersistedStroke(
        toolType: InkToolType = InkToolType.PEN,
        colorArgb: Int = 0xFF1E293B.toInt(),
        sizePt: Float = 2.5f
    ): PersistedStroke {
        val batch = MutableStrokeInputBatch()
        for (i in 0..8) {
            batch.addOrThrow(
                type = InputToolType.STYLUS,
                x = 20f + i * 12f,
                y = 50f + i * 2f,
                elapsedTimeMillis = i * 16L,
                pressure = 0.6f
            )
        }
        val brush = InkBrushFactory.createBrush(
            toolType = toolType,
            colorArgb = colorArgb,
            sizePt = sizePt,
            opacity = 1.0f,
            epsilon = 0.1f
        )
        return PersistedStroke(
            id = UUID.randomUUID().toString(),
            toolType = toolType,
            brushFamilyId = toolType.brushFamilyId,
            authoredColorArgb = colorArgb,
            sizePt = sizePt,
            epsilon = 0.1f,
            stroke = Stroke(brush, batch)
        )
    }

    @Test
    fun roundTripEncodeDecodePreservesStrokesAndMetadata() {
        val codec = InkFileCodec()
        val context = ApplicationProvider.getApplicationContext<Context>()
        val targetFile = File(context.cacheDir, "codec_test_${UUID.randomUUID()}.ink")

        try {
            val s1 = buildSamplePersistedStroke(InkToolType.PEN, 0xFF111827.toInt(), 2.0f)
            val s2 = buildSamplePersistedStroke(InkToolType.HIGHLIGHTER, 0x6BFACC15.toInt(), 14.0f)

            val writtenBytes = codec.writeAtomically(targetFile, listOf(s1, s2))
            assertTrue(writtenBytes > 0L)
            assertTrue(targetFile.exists())
            assertFalse(File(targetFile.parentFile, "${targetFile.name}.tmp").exists())

            val decoded = codec.decode(targetFile)
            assertEquals(2, decoded.size)
            assertEquals(s1.id, decoded[0].id)
            assertEquals(s1.toolType, decoded[0].toolType)
            assertEquals(s1.authoredColorArgb, decoded[0].authoredColorArgb)
            assertEquals(s1.sizePt, decoded[0].sizePt, 1e-4f)
            assertEquals(s1.stroke.inputs.size, decoded[0].stroke.inputs.size)

            val origPt = StrokeInput()
            val decPt = StrokeInput()
            s1.stroke.inputs.populate(4, origPt)
            decoded[0].stroke.inputs.populate(4, decPt)
            assertEquals(origPt.x, decPt.x, 0.25f)
            assertEquals(origPt.y, decPt.y, 0.25f)

            assertEquals(s2.id, decoded[1].id)
            assertEquals(InkToolType.HIGHLIGHTER, decoded[1].toolType)
        } finally {
            targetFile.delete()
        }
    }

    @Test
    fun partialEraserSplitsStrokeAndUndoRestoresOriginal() {
        val stroke = buildSamplePersistedStroke(InkToolType.PEN, 0xFF111827.toInt(), 2.0f)
        val outcomes = StrokeEraserEngine.splitIntersectingStrokes(
            strokes = listOf(stroke),
            startPt = Offset(68f, 30f),
            endPt = Offset(68f, 90f),
            eraserRadiusPt = 10f
        )

        assertEquals(1, outcomes.size)
        assertTrue("Splitting mid-stroke should leave two segments", outcomes[0].replacementStrokes.size >= 2)

        val history = EditorHistoryManager()
        val addCmd = InkEditorCommand.AddStroke("p1", stroke)
        var list = addCmd.apply(emptyList())
        history.record(addCmd)

        val removeCmd = InkEditorCommand.RemoveStrokes("p1", listOf(IndexedStroke(0, stroke)))
        list = removeCmd.apply(list)
        history.record(removeCmd)
        assertTrue(list.isEmpty())

        val popped = history.popUndo() as InkEditorCommand
        list = popped.revert(list)
        assertEquals(listOf(stroke.id), list.map { it.id })
    }
}
