package com.wingman.app.ui.debug

import android.app.AlarmManager
import android.content.Context
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wingman.app.BuildConfig
import com.wingman.app.ai.ModelFiles
import com.wingman.app.data.SampleTasks
import com.wingman.app.data.TaskRepository
import com.wingman.app.data.db.ActionLogDao
import com.wingman.app.data.db.CompletionDao
import com.wingman.app.data.db.TaskDao
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class DeviceStatus(
    val localTime: String,
    val zone: String,
    val epochMillis: Long,
    val exactAlarmsAllowed: Boolean,
    val notificationsEnabled: Boolean,
    val modelImported: Boolean,
    val modelPath: String,
)

data class DebugUiState(
    val appVersion: String,
    val taskCount: Int = 0,
    val completionCount: Int = 0,
    val actionLogCount: Int = 0,
    val device: DeviceStatus,
)

@HiltViewModel
class DebugViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    taskDao: TaskDao,
    completionDao: CompletionDao,
    actionLogDao: ActionLogDao,
    private val repository: TaskRepository,
    private val modelFiles: ModelFiles,
    private val clock: Clock,
) : ViewModel() {

    private val appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})"

    // Permissions and the model file can change while the app is in the background.
    private val device = MutableStateFlow(readDevice())

    val uiState: StateFlow<DebugUiState> = combine(
        taskDao.observeCount(),
        completionDao.observeCount(),
        actionLogDao.observeCount(),
        device,
    ) { tasks, completions, actionLog, deviceStatus ->
        DebugUiState(appVersion, tasks, completions, actionLog, deviceStatus)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        DebugUiState(appVersion = appVersion, device = device.value),
    )

    fun refresh() {
        device.value = readDevice()
    }

    fun addSampleTasks() {
        viewModelScope.launch {
            repository.addAll(SampleTasks.build(clock.instant().atZone(ZoneId.systemDefault())))
        }
    }

    fun clearTasks() {
        viewModelScope.launch { repository.deleteAll() }
    }

    private fun readDevice(): DeviceStatus {
        val zone = ZoneId.systemDefault()
        val now = clock.instant()
        return DeviceStatus(
            localTime = now.atZone(zone).format(TIME_FORMAT),
            zone = zone.id,
            epochMillis = now.toEpochMilli(),
            exactAlarmsAllowed = context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true,
            notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled(),
            modelImported = modelFiles.isImported(),
            modelPath = modelFiles.modelFile.absolutePath,
        )
    }

    private companion object {
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm:ss", Locale.ENGLISH)
    }
}
