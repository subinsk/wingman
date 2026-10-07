package com.wingman.app.ui.debug

import android.content.Context
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wingman.app.BuildConfig
import com.wingman.app.ai.AiParser
import com.wingman.app.ai.AiSettings
import com.wingman.app.ai.EngineState
import com.wingman.app.ai.EngineStats
import com.wingman.app.ai.ModelFiles
import com.wingman.app.ai.ModelManager
import com.wingman.app.ai.ModelParser
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.RawOutputCapture
import com.wingman.app.ai.gb
import com.wingman.app.data.ActionLogRepository
import com.wingman.app.data.SampleTasks
import com.wingman.app.data.TaskRepository
import com.wingman.app.data.db.ActionLogDao
import com.wingman.app.data.db.CompletionDao
import com.wingman.app.data.db.TaskDao
import com.wingman.app.data.toDomain
import com.wingman.app.domain.Priority
import com.wingman.app.domain.ReminderSlot
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskStatus
import com.wingman.app.domain.reminderPlan
import com.wingman.app.reminders.ReminderHandler
import com.wingman.app.reminders.ReminderPermissions
import com.wingman.app.reminders.ReminderScheduler
import com.wingman.app.reminders.ReminderSweepWorker
import com.wingman.app.ui.tasks.minuteTicker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Clock
import java.time.Instant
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
    /** The active model: "Gemma 4 E2B · 2.4 GB", or "None". */
    val modelName: String,
    val modelPath: String,
)

/** One action_log row: "01:12:05 · paid the rent", "saved:complete_task#12". */
data class LogRowUi(val time: String, val input: String, val parsedOk: Boolean, val finalAction: String, val output: String)

/** One test sentence's result; [verdict] is null until it has run. */
data class SmokeRow(val id: String, val input: String, val verdict: SmokeVerdict? = null, val ms: Long? = null)

data class SmokeRun(
    val running: Boolean = false,
    val rows: List<SmokeRow> = emptyList(),
    /** "11/15 passed (73%), 0 wrong · 9.8 s average", once something has run. */
    val summary: String? = null,
)

data class AiDebugUi(
    val engine: EngineState = EngineState.NotLoaded,
    val stats: EngineStats = EngineStats(),
    val forceCpu: Boolean = false,
    val useFakeAi: Boolean = false,
    /** Models whose GPU run crashed the app, so they load on the CPU: "Gemma 4 E2B". */
    val gpuOffAfterCrash: List<String> = emptyList(),
    /** "Use fake AI" exists only in debug builds. */
    val fakeAllowed: Boolean = BuildConfig.DEBUG,
    val log: List<LogRowUi> = emptyList(),
    val smoke: SmokeRun = SmokeRun(),
    val message: String? = null,
)

/** One planned reminder: "Wed 7 Oct, 9:00 PM", "Curd expires", "First". */
data class PlannedRow(val time: String, val title: String, val slot: String)

data class DebugUiState(
    val appVersion: String,
    val taskCount: Int = 0,
    val completionCount: Int = 0,
    val actionLogCount: Int = 0,
    val device: DeviceStatus,
    /** The next reminders across all open tasks, from the same plan the scheduler arms. */
    val planned: List<PlannedRow> = emptyList(),
    /** The result of the last reminder tool. */
    val message: String? = null,
)

private data class Counts(val tasks: Int, val completions: Int, val actionLog: Int)

@HiltViewModel
class DebugViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val taskDao: TaskDao,
    completionDao: CompletionDao,
    actionLogDao: ActionLogDao,
    private val repository: TaskRepository,
    private val scheduler: ReminderScheduler,
    private val reminders: ReminderHandler,
    private val permissions: ReminderPermissions,
    private val modelFiles: ModelFiles,
    private val clock: Clock,
    private val modelManager: ModelManager,
    private val aiSettings: AiSettings,
    actionLog: ActionLogRepository,
    @ModelParser private val modelParser: AiParser,
) : ViewModel() {

    private val appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}, ${BuildConfig.BUILD_TYPE})"

    // Permissions and the model file can change while the app is in the background.
    private val device = MutableStateFlow(readDevice())
    private val message = MutableStateFlow<String?>(null)

    private val counts: Flow<Counts> =
        combine(taskDao.observeCount(), completionDao.observeCount(), actionLogDao.observeCount(), ::Counts)

    private val planned: Flow<List<PlannedRow>> =
        combine(repository.observeOpenTasks(), minuteTicker(clock)) { tasks, now -> plannedRows(tasks, now) }

    val uiState: StateFlow<DebugUiState> = combine(counts, device, planned, message) { c, d, p, m ->
        DebugUiState(appVersion, c.tasks, c.completions, c.actionLog, d, p, m)
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        DebugUiState(appVersion = appVersion, device = device.value),
    )

    fun refresh() {
        device.value = readDevice()
        modelManager.refreshMemory()
    }

    // ---- AI (M4) ----

    private val smoke = MutableStateFlow(SmokeRun())
    private val aiMessage = MutableStateFlow<String?>(null)
    private var smokeJob: Job? = null

    private val logRows: Flow<List<LogRowUi>> = actionLog.observeRecent(LOG_LIMIT).map { rows ->
        rows.map { row ->
            LogRowUi(
                time = format(Instant.ofEpochMilli(row.createdAt), LOG_TIME_FORMAT),
                input = row.inputText,
                parsedOk = row.parsedOk,
                finalAction = row.finalAction ?: "—",
                output = row.modelOutputJson ?: "",
            )
        }
    }

    private val settingsFlags: Flow<Triple<Boolean, Boolean, Set<String>>> =
        combine(aiSettings.forceCpu, aiSettings.useFakeAi, aiSettings.gpuBroken) { cpu, fake, broken -> Triple(cpu, fake, broken) }

    val aiState: StateFlow<AiDebugUi> = combine(
        combine(modelManager.state, modelManager.stats, ::Pair),
        settingsFlags,
        logRows,
        smoke,
        aiMessage,
    ) { (engine, stats), (cpu, fake, broken), log, run, note ->
        AiDebugUi(
            engine, stats, cpu, fake,
            gpuOffAfterCrash = ModelFiles.KNOWN.filter { it.id in broken }.map { it.label },
            log = log, smoke = run, message = note,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AiDebugUi())

    fun loadModel() {
        aiMessage.value = null
        viewModelScope.launch {
            aiMessage.value = try {
                "Loaded on ${modelManager.load()}."
            } catch (e: Exception) {
                e.message
            }
        }
    }

    fun unloadModel() {
        viewModelScope.launch {
            modelManager.unload()
            aiMessage.value = "Unloaded."
        }
    }

    fun setForceCpu(value: Boolean) {
        viewModelScope.launch {
            modelManager.setForceCpu(value)
            aiMessage.value = if (value) "CPU only. The next load uses the CPU." else "GPU allowed again. The next load tries it first."
        }
    }

    fun setUseFakeAi(value: Boolean) = aiSettings.setUseFakeAi(value)

    /** Lets the active model try the GPU again (after a crash, or a GPU failure this run). */
    fun resetGpu() {
        viewModelScope.launch {
            modelManager.resetGpu()
            aiMessage.value = "GPU allowed again for the active model. The next load tries it first."
        }
    }

    /** Runs `assets/ai/smoke.jsonl` through the real model, one sentence at a time. */
    fun runSmoke() {
        if (smokeJob?.isActive == true) return
        smokeJob = viewModelScope.launch {
            val cases = context.assets.open(SMOKE_ASSET).bufferedReader().use { SmokeTest.parseCases(it.readText()) }
            var rows = cases.map { SmokeRow(it.id, it.input) }
            smoke.value = SmokeRun(running = true, rows = rows)
            try {
                cases.forEachIndexed { index, case ->
                    val started = SystemClock.elapsedRealtime()
                    val outcome = try {
                        withContext(RawOutputCapture()) { modelParser.parse(case.input, SmokeTest.context(case)) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ParseOutcome.Fallback(case.input, e.message ?: e.javaClass.simpleName)
                    }
                    val took = SystemClock.elapsedRealtime() - started
                    rows = rows.toMutableList().also { it[index] = it[index].copy(verdict = SmokeTest.score(case, outcome), ms = took) }
                    smoke.value = SmokeRun(running = true, rows = rows, summary = smokeSummary(rows))
                }
            } finally {
                smoke.value = SmokeRun(running = false, rows = rows, summary = smokeSummary(rows))
            }
        }
    }

    fun stopSmoke() {
        smokeJob?.cancel()
    }

    private fun smokeSummary(rows: List<SmokeRow>): String? {
        val done = rows.filter { it.verdict != null }
        if (done.isEmpty()) return null
        val pass = done.count { it.verdict?.outcome == SmokeOutcome.PASS }
        val wrong = done.count { it.verdict?.outcome == SmokeOutcome.WRONG }
        val average = done.mapNotNull { it.ms }.average() / 1000
        return "%d/%d passed (%d%%), %d wrong · %.1f s average".format(
            Locale.ENGLISH, pass, done.size, pass * 100 / done.size, wrong, average,
        )
    }

    fun addSampleTasks() {
        viewModelScope.launch {
            repository.addAll(SampleTasks.build(clock.instant().atZone(ZoneId.systemDefault())))
        }
    }

    fun clearTasks() {
        viewModelScope.launch { repository.deleteAll() }
    }

    /**
     * A real task, "Test reminder", due one minute from now with no lead time, so its reminder fires with
     * working Done/Snooze buttons. Reuses the open one if it exists.
     */
    fun testReminder() {
        viewModelScope.launch {
            val now = clock.instant()
            val due = now.plusSeconds(TEST_DELAY_SECONDS).toEpochMilli()
            val existing = taskDao.getOpen().map { it.toDomain() }.firstOrNull { it.title == TEST_TITLE }
            if (existing != null) {
                repository.update(
                    existing.copy(
                        dueAt = due, allDay = false, leadMinutes = 0, status = TaskStatus.ACTIVE, snoozedUntil = null,
                    ),
                )
            } else {
                repository.add(
                    Task(
                        title = TEST_TITLE,
                        notes = "Made by Debug → Test reminder. Delete it any time.",
                        dueAt = due,
                        createdAt = now.toEpochMilli(),
                        updatedAt = now.toEpochMilli(),
                    ),
                )
            }
            message.value = "Test reminder set for ${format(Instant.ofEpochMilli(due), SECONDS_FORMAT)}."
        }
    }

    /** Shows the top task's reminder right now (its alarms are left alone). */
    fun fireTopNow() {
        viewModelScope.launch {
            val now = clock.instant()
            val top = Priority.sort(taskDao.getOpen().map { it.toDomain() }, now, ZoneId.systemDefault()).firstOrNull()
            message.value = when {
                top == null -> "No open tasks to remind you about."
                reminders.showNow(top) -> "Showed the reminder for “${top.title}”."
                else -> "Notifications are off, so nothing showed."
            }
        }
    }

    fun rescheduleAll() {
        viewModelScope.launch {
            val armed = scheduler.rescheduleAll()
            message.value = "Rescheduled: $armed alarms armed (${if (permissions.exactAlarmsAllowed()) "exact" else "10-minute window"})."
        }
    }

    /** Runs the daily sweep once through WorkManager, so the worker wiring is checked too. */
    fun runSweep() {
        ReminderSweepWorker.runOnce(context)
        message.value = "Daily sweep queued; it re-arms everything in a moment."
    }

    private fun plannedRows(tasks: List<Task>, now: Instant): List<PlannedRow> {
        val zone = ZoneId.systemDefault()
        return tasks
            .flatMap { task -> reminderPlan(task, now, zone).map { task to it } }
            .sortedBy { (_, reminder) -> reminder.at }
            .take(PLANNED_LIMIT)
            .map { (task, reminder) ->
                PlannedRow(format(Instant.ofEpochMilli(reminder.at), TIME_FORMAT_SHORT), task.title, reminder.slot.label())
            }
    }

    private fun ReminderSlot.label() = when (this) {
        ReminderSlot.FIRST -> "First"
        ReminderSlot.DUE -> "Due"
        ReminderSlot.NAG -> "Nag"
    }

    private fun format(instant: Instant, formatter: DateTimeFormatter) =
        instant.atZone(ZoneId.systemDefault()).format(formatter)

    private fun readDevice(): DeviceStatus {
        val zone = ZoneId.systemDefault()
        val now = clock.instant()
        return DeviceStatus(
            localTime = now.atZone(zone).format(TIME_FORMAT),
            zone = zone.id,
            epochMillis = now.toEpochMilli(),
            exactAlarmsAllowed = permissions.exactAlarmsAllowed(),
            notificationsEnabled = permissions.notificationsEnabled(),
            modelImported = modelFiles.isImported(),
            modelName = modelFiles.activeSpec?.let { "${it.label} · ${gb(modelFiles.fileFor(it).length())}" } ?: "None",
            modelPath = modelFiles.modelFile.absolutePath,
        )
    }

    private companion object {
        const val SMOKE_ASSET = "ai/smoke.jsonl"
        const val LOG_LIMIT = 20
        val LOG_TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("d MMM HH:mm:ss", Locale.ENGLISH)
        const val TEST_TITLE = "Test reminder"
        const val TEST_DELAY_SECONDS = 60L
        const val PLANNED_LIMIT = 10
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM yyyy, HH:mm:ss", Locale.ENGLISH)
        val TIME_FORMAT_SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM, h:mm a", Locale.ENGLISH)
        val SECONDS_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm:ss a", Locale.ENGLISH)
    }
}
