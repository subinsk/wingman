package com.wingman.app.data

import com.wingman.app.data.db.EmbeddingDao
import com.wingman.app.data.db.MemoryDao
import com.wingman.app.data.db.SuggestionDao
import com.wingman.app.data.db.WingmanDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** The version-3 DAOs (v3: suggestions, embeddings, memory and location reads). */
@Module
@InstallIn(SingletonComponent::class)
object InsightDataModule {
    @Provides
    fun provideSuggestionDao(db: WingmanDatabase): SuggestionDao = db.suggestionDao()

    @Provides
    fun provideEmbeddingDao(db: WingmanDatabase): EmbeddingDao = db.embeddingDao()

    @Provides
    fun provideMemoryDao(db: WingmanDatabase): MemoryDao = db.memoryDao()
}
