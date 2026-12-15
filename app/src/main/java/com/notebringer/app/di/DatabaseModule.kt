package com.notebringer.app.di

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import com.notebringer.app.data.backup.VaultSwapRecovery
import com.notebringer.app.data.local.NotebringerDatabase
import com.notebringer.app.data.local.NotebringerMigrations
import com.notebringer.app.data.local.dao.AttributeDao
import com.notebringer.app.data.local.dao.BranchDao
import com.notebringer.app.data.local.dao.ContentBlockDao
import com.notebringer.app.data.local.dao.FolderDao
import com.notebringer.app.data.local.dao.NoteDao
import com.notebringer.app.data.local.dao.NoteLinkDao
import com.notebringer.app.data.local.dao.NoteRevisionDao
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
    fun provideNotebringerDatabase(@ApplicationContext context: Context): NotebringerDatabase {
        VaultSwapRecovery.recoverIfNeeded(
            filesDir = context.filesDir,
            liveDbFile = context.getDatabasePath(NotebringerDatabase.DATABASE_NAME)
        )
        return Room.databaseBuilder(
            context,
            NotebringerDatabase::class.java,
            NotebringerDatabase.DATABASE_NAME
        )
            .addMigrations(
                NotebringerMigrations.MIGRATION_1_2,
                NotebringerMigrations.MIGRATION_2_3
            )
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()
    }

    @Provides fun provideFolderDao(db: NotebringerDatabase): FolderDao = db.folderDao()
    @Provides fun provideNoteDao(db: NotebringerDatabase): NoteDao = db.noteDao()
    @Provides fun providePageDao(db: NotebringerDatabase): PageDao = db.pageDao()
    @Provides fun provideStrokeLayerDao(db: NotebringerDatabase): StrokeLayerDao = db.strokeLayerDao()
    @Provides fun provideContentBlockDao(db: NotebringerDatabase): ContentBlockDao = db.contentBlockDao()
    @Provides fun provideTagDao(db: NotebringerDatabase): TagDao = db.tagDao()
    @Provides fun provideNoteLinkDao(db: NotebringerDatabase): NoteLinkDao = db.noteLinkDao()
    @Provides fun provideNoteRevisionDao(db: NotebringerDatabase): NoteRevisionDao = db.noteRevisionDao()
    @Provides fun provideBranchDao(db: NotebringerDatabase): BranchDao = db.branchDao()
    @Provides fun provideAttributeDao(db: NotebringerDatabase): AttributeDao = db.attributeDao()
}
