package com.wingman.app.data

import com.wingman.app.data.db.TaskDao
import com.wingman.app.data.db.TaskEntity
import com.wingman.app.domain.Task
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/** The only writer to the tasks table. M2 hooks the reminder scheduler in here. */
@Singleton
class TaskRepository @Inject constructor(
    private val taskDao: TaskDao,
) {
    fun observeOpenTasks(): Flow<List<Task>> =
        taskDao.observeOpen().map { rows -> rows.map(TaskEntity::toDomain) }

    suspend fun get(id: Long): Task? = taskDao.get(id)?.toDomain()

    suspend fun addAll(tasks: List<Task>) = taskDao.insertAll(tasks.map(Task::toEntity))

    suspend fun deleteAll() = taskDao.deleteAll()
}
