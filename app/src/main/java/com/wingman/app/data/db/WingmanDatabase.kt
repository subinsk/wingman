package com.wingman.app.data.db

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase

/**
 * Version history (schemas in app/schemas/, never destructive):
 * - 1: M0 tables.
 * - 2: `tasks.lastRemindedAt` (M2 reminders), nullable, added by an auto-migration.
 */
@Database(
    entities = [TaskEntity::class, CompletionEntity::class, ActionLogEntity::class],
    version = 2,
    exportSchema = true,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class WingmanDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun completionDao(): CompletionDao
    abstract fun actionLogDao(): ActionLogDao

    companion object {
        const val NAME = "wingman.db"
    }
}
