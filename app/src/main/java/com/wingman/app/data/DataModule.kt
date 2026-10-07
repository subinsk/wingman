package com.wingman.app.data

import android.content.Context
import androidx.room.Room
import com.wingman.app.data.db.ActionLogDao
import com.wingman.app.data.db.CompletionDao
import com.wingman.app.data.db.TaskDao
import com.wingman.app.data.db.WingmanDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DataModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): WingmanDatabase =
        Room.databaseBuilder(context, WingmanDatabase::class.java, WingmanDatabase.NAME).build()

    @Provides
    fun provideTaskDao(db: WingmanDatabase): TaskDao = db.taskDao()

    @Provides
    fun provideCompletionDao(db: WingmanDatabase): CompletionDao = db.completionDao()

    @Provides
    fun provideActionLogDao(db: WingmanDatabase): ActionLogDao = db.actionLogDao()

    /** UTC clock; convert with ZoneId.systemDefault() at the point of display so zone changes apply. */
    @Provides
    @Singleton
    fun provideClock(): Clock = Clock.systemUTC()
}
