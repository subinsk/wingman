package com.wingman.app.ui.chat

import com.wingman.app.data.ActionLog
import com.wingman.app.data.ActionLogRepository
import com.wingman.app.data.CompletionUndo
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.Task
import com.wingman.app.ui.tasks.CompletedEvent
import com.wingman.app.ui.tasks.TaskCompleter
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.first
import java.time.Instant
import javax.inject.Inject

/** What Chat needs from the task store. An interface so the chat logic is tested with an in-memory fake. */
interface ChatTasks {
    suspend fun openTasks(): List<Task>
    suspend fun get(id: Long): Task?

    /** Returns the new id. */
    suspend fun add(task: Task): Long

    /** False if the task is gone. */
    suspend fun update(task: Task): Boolean
    suspend fun delete(id: Long)
    suspend fun snooze(id: Long, until: Instant): Task?

    /** Through [TaskCompleter]'s guarded path (in-flight guard + `updatedAt` check). Null if refused. */
    suspend fun complete(id: Long, seenUpdatedAt: Long): CompletedEvent?
    /** False if the task changed since, so it was left alone (only the completion row went). */
    suspend fun undo(undo: CompletionUndo): Boolean
}

class RepositoryChatTasks @Inject constructor(
    private val repository: TaskRepository,
    private val completer: TaskCompleter,
) : ChatTasks {
    override suspend fun openTasks(): List<Task> = repository.observeOpenTasks().first()
    override suspend fun get(id: Long): Task? = repository.get(id)
    override suspend fun add(task: Task): Long = repository.add(task)
    override suspend fun update(task: Task): Boolean = repository.update(task)
    override suspend fun delete(id: Long) = repository.delete(id)
    override suspend fun snooze(id: Long, until: Instant): Task? = repository.snooze(id, until)
    override suspend fun complete(id: Long, seenUpdatedAt: Long): CompletedEvent? = completer.complete(id, seenUpdatedAt)
    override suspend fun undo(undo: CompletionUndo): Boolean = completer.tryUndo(undo)
}

@Module
@InstallIn(SingletonComponent::class)
abstract class ChatModule {
    @Binds
    abstract fun bindChatTasks(impl: RepositoryChatTasks): ChatTasks

    @Binds
    abstract fun bindActionLog(impl: ActionLogRepository): ActionLog
}
