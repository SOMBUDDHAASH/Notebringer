package com.notebringer.app.data.audio

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import com.notebringer.app.data.local.storage.VaultStorageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

enum class RecorderStatus {
    IDLE,
    RECORDING,
    PAUSED
}

data class ActiveRecordingSession(
    val blockId: String,
    val noteId: String,
    val relativePath: String,
    val title: String,
    val status: RecorderStatus,
    val startedAtEpochMs: Long
)

data class CompletedRecording(
    val blockId: String,
    val noteId: String,
    val relativePath: String,
    val title: String,
    val durationMs: Long,
    val startedAtEpochMs: Long
)

/**
 * Records AAC-LC `.m4a` speech audio (`44.1 kHz`, `96 kbps` mono) directly into
 * `vault/notes/<noteId>/assets/<blockId>.m4a` with pause/resume support across API 26–35.
 */
@Singleton
class AudioNoteRecorder @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vaultStorageManager: VaultStorageManager
) {
    private val _session = MutableStateFlow<ActiveRecordingSession?>(null)
    val session: StateFlow<ActiveRecordingSession?> = _session.asStateFlow()

    private var mediaRecorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var accumulatedMs: Long = 0L
    private var activeSegmentStartMs: Long = 0L

    fun currentElapsedMs(): Long {
        val current = _session.value ?: return 0L
        return if (current.status == RecorderStatus.RECORDING) {
            accumulatedMs + (SystemClock.elapsedRealtime() - activeSegmentStartMs).coerceAtLeast(0L)
        } else {
            accumulatedMs
        }
    }

    suspend fun start(
        noteId: String,
        blockId: String,
        title: String
    ): Boolean = withContext(Dispatchers.IO) {
        if (_session.value != null) {
            stopAndSave()
        }
        vaultStorageManager.ensureNoteDirectory(noteId)
        val relativePath = vaultStorageManager.defaultAssetRelativePath(noteId, "$blockId.m4a")
        val targetFile = vaultStorageManager.resolveVaultFile(relativePath)

        val recorder = createPlatformMediaRecorder()
        val started = runCatching {
            recorder.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioSamplingRate(44_100)
                setAudioEncodingBitRate(96_000)
                setAudioChannels(1)
                setOutputFile(targetFile.absolutePath)
                prepare()
                start()
            }
            true
        }.getOrElse {
            runCatching { recorder.reset() }
            runCatching { recorder.release() }
            runCatching { if (targetFile.exists()) targetFile.delete() }
            false
        }

        if (!started) return@withContext false

        mediaRecorder = recorder
        outputFile = targetFile
        accumulatedMs = 0L
        activeSegmentStartMs = SystemClock.elapsedRealtime()
        _session.value = ActiveRecordingSession(
            blockId = blockId,
            noteId = noteId,
            relativePath = relativePath,
            title = title,
            status = RecorderStatus.RECORDING,
            startedAtEpochMs = System.currentTimeMillis()
        )
        true
    }

    fun pause(): Boolean {
        val current = _session.value ?: return false
        if (current.status != RecorderStatus.RECORDING) return false
        val rec = mediaRecorder ?: return false

        val ok = runCatching {
            rec.pause()
            true
        }.getOrDefault(false)
        if (!ok) return false

        accumulatedMs += (SystemClock.elapsedRealtime() - activeSegmentStartMs).coerceAtLeast(0L)
        _session.value = current.copy(status = RecorderStatus.PAUSED)
        return true
    }

    fun resume(): Boolean {
        val current = _session.value ?: return false
        if (current.status != RecorderStatus.PAUSED) return false
        val rec = mediaRecorder ?: return false

        val ok = runCatching {
            rec.resume()
            true
        }.getOrDefault(false)
        if (!ok) return false

        activeSegmentStartMs = SystemClock.elapsedRealtime()
        _session.value = current.copy(status = RecorderStatus.RECORDING)
        return true
    }

    fun stopAndSave(): CompletedRecording? {
        val current = _session.value ?: return null
        val rec = mediaRecorder
        val targetFile = outputFile
        val finalDurationMs = currentElapsedMs().coerceAtLeast(1L)

        mediaRecorder = null
        outputFile = null
        _session.value = null
        accumulatedMs = 0L

        if (rec == null || targetFile == null) return null

        val stoppedCleanly = try {
            rec.stop()
            targetFile.exists() && targetFile.length() > 0L
        } catch (_: RuntimeException) {
            // Very brief (<300ms) stop can fail MediaRecorder.stop(); discard empty artifact safely.
            runCatching { if (targetFile.exists()) targetFile.delete() }
            false
        } finally {
            runCatching { rec.reset() }
            runCatching { rec.release() }
        }

        return if (stoppedCleanly) {
            CompletedRecording(
                blockId = current.blockId,
                noteId = current.noteId,
                relativePath = current.relativePath,
                title = current.title,
                durationMs = finalDurationMs,
                startedAtEpochMs = current.startedAtEpochMs
            )
        } else {
            null
        }
    }

    private fun createPlatformMediaRecorder(): MediaRecorder =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(context)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
}
