package com.wingman.app.data

import com.wingman.app.domain.Completion
import com.wingman.app.domain.Task

// Plain Kotlin (domain types only): what a backup holds, and how a restore merges it. Unit tested.

/** One `action_log` row, without its id. */
data class LogEntry(
    val createdAt: Long,
    val inputText: String,
    val modelOutputJson: String?,
    val parsedOk: Boolean,
    val finalAction: String?,
)

/**
 * Everything a backup holds. Task and completion ids are the ones in the source database; [actionLog] is null
 * when the backup was made without it.
 */
data class DataSnapshot(
    val tasks: List<Task>,
    val completions: List<Completion>,
    val actionLog: List<LogEntry>?,
)

enum class RestoreMode {
    /** Add what's missing; a task already here (same createdAt and title) is skipped with its history. */
    MERGE,

    /** Wipe tasks and history (and the action log, if the backup has one), then put the backup's in. */
    REPLACE,
}

/** What a restore did. */
data class RestoreResult(
    val mode: RestoreMode,
    val tasksAdded: Int,
    val tasksSkipped: Int,
    val completionsAdded: Int,
    val logEntriesAdded: Int,
)

/**
 * The writes one restore makes. [tasks] carry their **backup** ids, and [completions] point at those ids:
 * with [keepIds] (replace) they're inserted as they are; otherwise (merge) each task gets a new id and its
 * completions follow it.
 */
data class RestorePlan(
    val mode: RestoreMode,
    val tasks: List<Task>,
    val completions: List<Completion>,
    val actionLog: List<LogEntry>,
    /** Replace only: the backup has an action log, so the current one goes. */
    val replaceLog: Boolean,
    val tasksSkipped: Int,
) {
    val keepIds: Boolean get() = mode == RestoreMode.REPLACE

    /**
     * Replace only: every task goes and the backup's reuse their ids, so each suggestion's `taskId` would point
     * at a deleted task or, worse, at an unrelated restored one. They're unlinked (set to null, the suggestion
     * keeps its status) in the same transaction. A merge keeps the tasks, so their links stay.
     */
    val unlinkSuggestions: Boolean get() = mode == RestoreMode.REPLACE
}

/** Two tasks are "the same task" when they were created at the same moment with the same title. */
fun Task.backupKey(): Pair<Long, String> = createdAt to title.trim()

private fun LogEntry.key(): Pair<Long, String> = createdAt to inputText

/**
 * Plans a restore of [incoming] over [existingTasks] and [existingLog].
 *
 * - **Replace:** everything from the backup, ids kept. The action log is replaced only when the backup has one.
 * - **Merge:** a backup task whose [backupKey] matches a task here (or an earlier one in the backup) is skipped,
 *   and so is its history; the rest are added. Action log rows are added unless one with the same time and text
 *   is already here.
 * - Either way, completions whose task isn't restored are dropped, and every restored task's `lastRemindedAt` is
 *   set to [now]: reminders it "missed" before the restore weren't missed on this phone, so they aren't all
 *   caught up at once a minute later. Upcoming ones fire as planned.
 */
fun planRestore(
    existingTasks: List<Task>,
    existingLog: List<LogEntry>,
    incoming: DataSnapshot,
    mode: RestoreMode,
    now: Long,
): RestorePlan {
    val tasks = when (mode) {
        RestoreMode.REPLACE -> incoming.tasks
        RestoreMode.MERGE -> {
            val seen = existingTasks.mapTo(HashSet()) { it.backupKey() }
            incoming.tasks.filter { seen.add(it.backupKey()) }
        }
    }.map { it.copy(lastRemindedAt = now) }
    val restoredIds = tasks.mapTo(HashSet()) { it.id }
    val completions = incoming.completions.filter { it.taskId in restoredIds }
    val log = when (mode) {
        RestoreMode.REPLACE -> incoming.actionLog.orEmpty()
        RestoreMode.MERGE -> {
            val seen = existingLog.mapTo(HashSet()) { it.key() }
            incoming.actionLog.orEmpty().filter { seen.add(it.key()) }
        }
    }
    return RestorePlan(
        mode = mode,
        tasks = tasks,
        completions = completions,
        actionLog = log,
        replaceLog = mode == RestoreMode.REPLACE && incoming.actionLog != null,
        tasksSkipped = incoming.tasks.size - tasks.size,
    )
}
