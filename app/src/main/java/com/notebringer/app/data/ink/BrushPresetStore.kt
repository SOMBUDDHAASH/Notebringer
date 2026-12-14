package com.notebringer.app.data.ink

import com.notebringer.app.data.local.storage.VaultStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class BrushPresetStore @Inject constructor(
    private val vaultStorageManager: VaultStorageManager
) {
    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val mutex = Mutex()
    private val presetsFlow = MutableStateFlow<List<BrushPreset>>(emptyList())
    private val prefsFlow = MutableStateFlow(EditorPreferences())
    private var initialized = false

    fun observePresets(): Flow<List<BrushPreset>> = presetsFlow.asStateFlow()

    fun observePreferences(): Flow<EditorPreferences> = prefsFlow.asStateFlow()

    suspend fun ensureLoaded() {
        if (initialized) return
        mutex.withLock {
            if (initialized) return@withLock
            withContext(Dispatchers.IO) {
                val presetsFile = vaultStorageManager.brushPresetsFile()
                val loadedPresets = if (presetsFile.exists()) {
                    runCatching {
                        json.decodeFromString<List<BrushPreset>>(presetsFile.readText())
                    }.getOrNull()
                } else {
                    null
                }
                val finalPresets = if (loadedPresets.isNullOrEmpty()) {
                    defaultSeedPresets().also { writeJsonAtomically(presetsFile, json.encodeToString(it)) }
                } else {
                    loadedPresets
                }
                presetsFlow.value = finalPresets

                val prefsFile = vaultStorageManager.editorPreferencesFile()
                val loadedPrefs = if (prefsFile.exists()) {
                    runCatching {
                        json.decodeFromString<EditorPreferences>(prefsFile.readText())
                    }.getOrNull()
                } else {
                    null
                } ?: EditorPreferences().also {
                    writeJsonAtomically(prefsFile, json.encodeToString(it))
                }
                prefsFlow.value = loadedPrefs
            }
            initialized = true
        }
    }

    suspend fun addPreset(preset: BrushPreset) {
        ensureLoaded()
        mutex.withLock {
            val updated = presetsFlow.value + preset
            presetsFlow.value = updated
            withContext(Dispatchers.IO) {
                writeJsonAtomically(vaultStorageManager.brushPresetsFile(), json.encodeToString(updated))
            }
        }
    }

    suspend fun deletePreset(presetId: String) {
        ensureLoaded()
        mutex.withLock {
            val updated = presetsFlow.value.filterNot { it.id == presetId }
            presetsFlow.value = updated
            withContext(Dispatchers.IO) {
                writeJsonAtomically(vaultStorageManager.brushPresetsFile(), json.encodeToString(updated))
            }
        }
    }

    suspend fun movePreset(fromIndex: Int, toIndex: Int) {
        ensureLoaded()
        mutex.withLock {
            val current = presetsFlow.value.toMutableList()
            if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) {
                return@withLock
            }
            val item = current.removeAt(fromIndex)
            current.add(toIndex, item)
            presetsFlow.value = current
            withContext(Dispatchers.IO) {
                writeJsonAtomically(vaultStorageManager.brushPresetsFile(), json.encodeToString(current))
            }
        }
    }

    suspend fun updatePreferences(transform: (EditorPreferences) -> EditorPreferences) {
        ensureLoaded()
        mutex.withLock {
            val updated = transform(prefsFlow.value)
            prefsFlow.value = updated
            withContext(Dispatchers.IO) {
                writeJsonAtomically(vaultStorageManager.editorPreferencesFile(), json.encodeToString(updated))
            }
        }
    }

    private fun writeJsonAtomically(target: File, payload: String) {
        val parent = target.parentFile
        if (parent != null && !parent.exists()) {
            parent.mkdirs()
        }
        val tmp = File(parent, "${target.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(payload.toByteArray(Charsets.UTF_8))
            fos.flush()
            fos.fd.sync()
        }
        try {
            Files.move(
                tmp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun defaultSeedPresets(): List<BrushPreset> = listOf(
        BrushPreset(
            id = "seed_black_fine",
            label = "Black Fine",
            toolType = InkToolType.PEN,
            colorArgb = 0xFF111827.toInt(),
            sizePt = 1.75f,
            opacity = 1.0f
        ),
        BrushPreset(
            id = "seed_blue_pen",
            label = "Blue Pen",
            toolType = InkToolType.PEN,
            colorArgb = 0xFF2563EB.toInt(),
            sizePt = 2.25f,
            opacity = 1.0f
        ),
        BrushPreset(
            id = "seed_red_pen",
            label = "Red Pen",
            toolType = InkToolType.PEN,
            colorArgb = 0xFFDC2626.toInt(),
            sizePt = 2.25f,
            opacity = 1.0f
        ),
        BrushPreset(
            id = "seed_fountain_ink",
            label = "Fountain",
            toolType = InkToolType.FOUNTAIN_PEN,
            colorArgb = 0xFF1E293B.toInt(),
            sizePt = 3.5f,
            opacity = 1.0f
        ),
        BrushPreset(
            id = "seed_yellow_highlighter",
            label = "Highlight",
            toolType = InkToolType.HIGHLIGHTER,
            colorArgb = 0xFFFACC15.toInt(),
            sizePt = 14.0f,
            opacity = 0.42f
        )
    )
}
