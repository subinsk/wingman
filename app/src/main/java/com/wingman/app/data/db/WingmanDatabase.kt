package com.wingman.app.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * Version history (schemas in app/schemas/, never destructive):
 * - 1: M0 tables.
 * - 2: `tasks.lastRemindedAt` (M2 reminders), nullable, added by an auto-migration.
 * - 3: v3. `tasks` gains the nullable location columns (`locationLabel`, `lat`, `lng`, `radiusMeters`,
 *   `locationTrigger`); new tables `suggestions` ("Wingman noticed") and `embeddings` (semantic search). Auto-migration.
 */
@Database(
    entities = [
        TaskEntity::class,
        CompletionEntity::class,
        ActionLogEntity::class,
        SuggestionEntity::class,
        EmbeddingEntity::class,
    ],
    version = 3,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3)],
)
abstract class WingmanDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun completionDao(): CompletionDao
    abstract fun actionLogDao(): ActionLogDao
    abstract fun suggestionDao(): SuggestionDao
    abstract fun embeddingDao(): EmbeddingDao
    abstract fun memoryDao(): MemoryDao

    companion object {
        const val NAME = "wingman.db"
    }
}
