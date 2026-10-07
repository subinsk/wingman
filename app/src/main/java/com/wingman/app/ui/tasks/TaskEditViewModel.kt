package com.wingman.app.ui.tasks

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.Task
import com.wingman.app.ui.navigation.TaskEditRoute
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** M0: resolves the route and loads the task. M1 adds the form state and save. */
@HiltViewModel
class TaskEditViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    repository: TaskRepository,
) : ViewModel() {

    val taskId: Long = savedStateHandle.toRoute<TaskEditRoute>().taskId
    val isNew: Boolean = taskId == TaskEditRoute.NEW_TASK

    private val _task = MutableStateFlow<Task?>(null)
    val task: StateFlow<Task?> = _task.asStateFlow()

    init {
        if (!isNew) {
            viewModelScope.launch { _task.value = repository.get(taskId) }
        }
    }
}
