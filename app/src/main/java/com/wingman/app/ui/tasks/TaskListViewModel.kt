package com.wingman.app.ui.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.Task
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

@HiltViewModel
class TaskListViewModel @Inject constructor(
    repository: TaskRepository,
) : ViewModel() {

    /** Null until the first load, so the empty state doesn't flash. */
    val tasks: StateFlow<List<Task>?> = repository.observeOpenTasks()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}
