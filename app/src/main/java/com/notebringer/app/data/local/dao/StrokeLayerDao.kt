package com.notebringer.app.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.notebringer.app.data.local.entity.StrokeLayerEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface StrokeLayerDao {

    @Upsert
    suspend fun upsert(layer: StrokeLayerEntity)

    @Query("SELECT * FROM stroke_layers WHERE page_id = :pageId ORDER BY layer_order ASC")
    fun observeLayersForPage(pageId: String): Flow<List<StrokeLayerEntity>>

    @Query("SELECT * FROM stroke_layers WHERE page_id = :pageId ORDER BY layer_order ASC")
    suspend fun getLayersForPage(pageId: String): List<StrokeLayerEntity>

    @Query("SELECT file_relative_path FROM stroke_layers WHERE page_id = :pageId")
    suspend fun getFilePathsForPage(pageId: String): List<String>

    @Query(
        """
        UPDATE stroke_layers
        SET stroke_count = :strokeCount, byte_size = :byteSize, updated_at = :now
        WHERE id = :layerId
        """
    )
    suspend fun updateStats(layerId: String, strokeCount: Int, byteSize: Long, now: Long)

    @Query("SELECT file_relative_path FROM stroke_layers WHERE note_id = :noteId")
    suspend fun getFilePathsForNote(noteId: String): List<String>

    @Query("DELETE FROM stroke_layers WHERE id = :layerId")
    suspend fun deleteById(layerId: String)
}
