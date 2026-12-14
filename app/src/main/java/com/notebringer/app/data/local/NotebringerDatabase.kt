package com.notebringer.app.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import com.notebringer.app.data.local.converter.NotebringerTypeConverters
import com.notebringer.app.data.local.dao.ContentBlockDao
import com.notebringer.app.data.local.dao.FolderDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.PageDao
import com.notebringer.app.data.local.dao.StrokeLayerDao
import com.notebringer.app.data.local.dao.TagDao
import com.notebringer.app.data.local.entity.ContentBlockEntity
import com.notebringer.app.data.local.entity.FolderEntity
import com.notebringer.app.data.local.entity.NoteEntity
import com.notebringer.app.data.local.entity.NoteFtsEntity
import com.notebringer.app.data.local.entity.NoteTagCrossRef
import com.notebringer.app.data.local.entity.PageEntity
import com.notebringer.app.data.local.entity.StrokeLayerEntity
import com.notebringer.app.data.local.entity.TagEntity

@Database(
    entities = [
        FolderEntity::class,
        NoteEntity::class,
        NoteFtsEntity::class,
        PageEntity::class,
        StrokeLayerEntity::class,
        ContentBlockEntity::class,
        TagEntity::class,
        NoteTagCrossRef::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(NotebringerTypeConverters::class)
abstract class NotebringerDatabase : RoomDatabase() {
    abstract fun folderDao(): FolderDao
    abstract fun noteDao(): NoteDao
    abstract fun pageDao(): PageDao
    abstract fun strokeLayerDao(): StrokeLayerDao
    abstract fun contentBlockDao(): ContentBlockDao
    abstract fun tagDao(): TagDao

    companion object {
        const val DATABASE_NAME = "notebringer.db"
    }
}
