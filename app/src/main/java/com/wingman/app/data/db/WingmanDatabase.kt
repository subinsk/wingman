package com.wingman.app.data.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [TaskEntity::class, CompletionEntity::class, ActionLogEntity::class],
    version = 1,
    exportSchema = true,
)
abstract class WingmanDatabase : RoomDatabase() {
    abstract fun taskDao(): TaskDao
    abstract fun completionDao(): CompletionDao
    abstract fun actionLogDao(): ActionLogDao

    companion object {
        const val NAME = "wingman.db"
    }
}
