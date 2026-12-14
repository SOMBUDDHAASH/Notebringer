package com.notebringer.app.data.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import com.notebringer.app.data.local.storage.VaultStorageManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

data class AudioPlaybackUiState(
    val activeBlockId: String? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f
)

/**
 * Manages playback of AAC-LC `.m4a` note recordings with `AudioFocusRequest` (API 26+),
 * position ticker for live stroke highlighting, scrubbing, and `1.0x`–`2.0x` playback speed.
 */
@Singleton
class AudioNotePlayer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val vaultStorageManager: VaultStorageManager
) {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val playerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val _playbackState = MutableStateFlow(AudioPlaybackUiState())
    val playbackState: StateFlow<AudioPlaybackUiState> = _playbackState.asStateFlow()

    private var mediaPlayer: MediaPlayer? = null
    private var loadedRelativePath: String? = null
    private var tickerJob: Job? = null
    private var focusRequest: AudioFocusRequest? = null

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            pause()
        }
    }

    fun playOrSeek(
        blockId: String,
        relativePath: String,
        seekToMs: Long = 0L
    ): Boolean {
        val file = runCatching { vaultStorageManager.resolveVaultFile(relativePath) }.getOrNull()
        if (file == null || !file.isFile) return false

        val current = _playbackState.value
        if (mediaPlayer != null && current.activeBlockId == blockId && loadedRelativePath == relativePath) {
            val player = mediaPlayer ?: return false
            val targetMs = seekToMs.coerceIn(0L, player.duration.toLong().coerceAtLeast(0L))
            player.seekTo(targetMs.toInt())
            requestFocusIfNeeded()
            if (!player.isPlaying) {
                applySpeedToPlayer(player, current.speed)
                player.start()
            }
            _playbackState.update {
                it.copy(isPlaying = true, positionMs = targetMs, durationMs = player.duration.toLong().coerceAtLeast(0L))
            }
            startTicker()
            return true
        }

        stopAndRelease()

        val player = MediaPlayer()
        val prepared = runCatching {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            player.setDataSource(file.absolutePath)
            player.prepare()
            player.setOnCompletionListener {
                tickerJob?.cancel()
                abandonFocus()
                _playbackState.update { state ->
                    state.copy(isPlaying = false, positionMs = state.durationMs)
                }
            }
            val duration = player.duration.toLong().coerceAtLeast(0L)
            val clampedStart = seekToMs.coerceIn(0L, duration)
            if (clampedStart > 0L) {
                player.seekTo(clampedStart.toInt())
            }
            applySpeedToPlayer(player, _playbackState.value.speed)
            requestFocusIfNeeded()
            player.start()
            true
        }.getOrElse {
            runCatching { player.release() }
            false
        }

        if (!prepared) return false

        mediaPlayer = player
        loadedRelativePath = relativePath
        _playbackState.update { state ->
            state.copy(
                activeBlockId = blockId,
                isPlaying = true,
                positionMs = seekToMs.coerceIn(0L, player.duration.toLong().coerceAtLeast(0L)),
                durationMs = player.duration.toLong().coerceAtLeast(0L)
            )
        }
        startTicker()
        return true
    }

    fun togglePlayPause(fallbackBlockId: String?, fallbackRelativePath: String?) {
        val player = mediaPlayer
        val state = _playbackState.value
        if (player == null) {
            if (fallbackBlockId != null && !fallbackRelativePath.isNullOrBlank()) {
                playOrSeek(fallbackBlockId, fallbackRelativePath, seekToMs = 0L)
            }
            return
        }
        if (state.isPlaying) {
            pause()
        } else {
            if (fallbackBlockId != null && state.activeBlockId != fallbackBlockId && !fallbackRelativePath.isNullOrBlank()) {
                playOrSeek(fallbackBlockId, fallbackRelativePath, seekToMs = 0L)
                return
            }
            if (player.currentPosition >= (player.duration - 150).coerceAtLeast(0)) {
                player.seekTo(0)
            }
            requestFocusIfNeeded()
            applySpeedToPlayer(player, state.speed)
            player.start()
            _playbackState.update { it.copy(isPlaying = true) }
            startTicker()
        }
    }

    fun pause() {
        val player = mediaPlayer ?: return
        if (player.isPlaying) {
            runCatching { player.pause() }
        }
        tickerJob?.cancel()
        abandonFocus()
        _playbackState.update {
            it.copy(
                isPlaying = false,
                positionMs = runCatching { player.currentPosition.toLong() }.getOrDefault(it.positionMs)
            )
        }
    }

    fun seekTo(positionMs: Long) {
        val player = mediaPlayer ?: return
        val clamped = positionMs.coerceIn(0L, player.duration.toLong().coerceAtLeast(0L))
        runCatching { player.seekTo(clamped.toInt()) }
        _playbackState.update { it.copy(positionMs = clamped) }
    }

    fun cycleSpeed(): Float {
        val current = _playbackState.value.speed
        val next = when {
            current < 1.15f -> 1.25f
            current < 1.35f -> 1.5f
            current < 1.75f -> 2.0f
            else -> 1.0f
        }
        _playbackState.update { it.copy(speed = next) }
        mediaPlayer?.let { p ->
            if (_playbackState.value.isPlaying) {
                applySpeedToPlayer(p, next)
            }
        }
        return next
    }

    fun stopAndRelease() {
        tickerJob?.cancel()
        tickerJob = null
        mediaPlayer?.let { p ->
            runCatching { if (p.isPlaying) p.stop() }
            runCatching { p.reset() }
            runCatching { p.release() }
        }
        mediaPlayer = null
        loadedRelativePath = null
        abandonFocus()
        _playbackState.update { state ->
            AudioPlaybackUiState(speed = state.speed)
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = playerScope.launch {
            while (isActive) {
                val player = mediaPlayer
                if (player == null || !player.isPlaying) break
                val pos = runCatching { player.currentPosition.toLong() }.getOrDefault(0L)
                _playbackState.update { it.copy(positionMs = pos) }
                delay(TICK_INTERVAL_MS)
            }
        }
    }

    private fun applySpeedToPlayer(player: MediaPlayer, speed: Float) {
        runCatching {
            val params = player.playbackParams
            params.speed = speed
            player.playbackParams = params
        }
    }

    private fun requestFocusIfNeeded() {
        if (focusRequest != null) return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        focusRequest = req
        audioManager?.requestAudioFocus(req)
    }

    private fun abandonFocus() {
        focusRequest?.let { req ->
            runCatching { audioManager?.abandonAudioFocusRequest(req) }
        }
        focusRequest = null
    }

    companion object {
        private const val TICK_INTERVAL_MS = 100L
    }
}
