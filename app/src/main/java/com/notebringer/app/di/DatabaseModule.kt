package com.notebringer.app.di

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.dao.ContentBlockDao
import com.notebringer.app.data.local.dao.FolderDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.PageDao
import com.notebringer.app.data.local.dao.StrokeLayerDao
import com.notebringer.app.data.local.dao.TagDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideNotebringerDatabase(@ApplicationContext context: Context): NotebringerDatabase =
        Room.databaseBuilder(
            context,
            NotebringerDatabase::class.java,
            NotebringerDatabase.DATABASE_NAME
        )
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()

    @Provides fun provideFolderDao(db: NotebringerDatabase): FolderDao = db.folderDao()
    @Provides fun provideNoteDao(db: NotebringerDatabase): NoteDao = db.noteDao()
    @Provides fun providePageDao(db: NotebringerDatabase): PageDao = db.pageDao()
    @Provides fun provideStrokeLayerDao(db: NotebringerDatabase): StrokeLayerDao = db.strokeLayerDao()
    @Provides fun provideContentBlockDao(db: NotebringerDatabase): ContentBlockDao = db.contentBlockDao()
    @Provides fun provideTagDao(db: NotebringerDatabase): TagDao = db.tagDao()
}
