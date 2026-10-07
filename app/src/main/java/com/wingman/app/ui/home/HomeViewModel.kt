package com.wingman.app.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wingman.app.ai.ModelFiles
import com.wingman.app.data.TaskRepository
import com.wingman.app.domain.Task
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.time.Clock
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class HomeUiState(
    val greeting: String,
    val dateLabel: String,
    /** Top 3 open tasks. Built in code, no AI call. */
    val briefing: List<Task> = emptyList(),
    val upNext: List<Task> = emptyList(),
    val aiReady: Boolean = false,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    repository: TaskRepository,
    private val modelFiles: ModelFiles,
    private val clock: Clock,
) : ViewModel() {

    // Bumped on every resume so the greeting, date and model status never go stale.
    private val resumeTick = MutableStateFlow(0)

    val uiState: StateFlow<HomeUiState> =
        combine(repository.observeOpenTasks(), resumeTick) { tasks, _ -> buildState(tasks) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), buildState(emptyList()))

    fun onResume() = resumeTick.update { it + 1 }

    // M1 swaps list order for the priority score; the split into briefing/up next stays.
    private fun buildState(tasks: List<Task>): HomeUiState {
        val now = clock.instant().atZone(ZoneId.systemDefault())
        return HomeUiState(
            greeting = greetingFor(now.hour),
            dateLabel = now.format(DATE_FORMAT),
            briefing = tasks.take(BRIEFING_SIZE),
            upNext = tasks.drop(BRIEFING_SIZE).take(UP_NEXT_SIZE),
            aiReady = modelFiles.isImported(),
        )
    }

    private companion object {
        const val BRIEFING_SIZE = 3
        const val UP_NEXT_SIZE = 3
        val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM", Locale.ENGLISH)
    }
}
