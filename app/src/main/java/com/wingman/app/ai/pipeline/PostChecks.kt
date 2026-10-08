package com.wingman.app.ai.pipeline

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.TaskRef
import com.wingman.app.ai.pipeline.v4.CreateCues
import com.wingman.app.ai.pipeline.v4.FillFromCode
import com.wingman.app.ai.pipeline.v4.MissedRequestCheck
import com.wingman.app.ai.pipeline.v4.NumberWords
import com.wingman.app.ai.pipeline.v4.PostponeToSnooze
import com.wingman.app.ai.pipeline.v4.QueryCue
import com.wingman.app.ai.pipeline.v4.TaskReferenceResolution
import com.wingman.app.ai.pipeline.v4.TitleCleanup
import com.wingman.app.ai.pipeline.v4.UpdateEvidence
import java.time.LocalDateTime

/**
 * What a post-check sees besides the action: the user's message, the active tasks, local "now", and the
 * validated action list as it came in (before any check rewrote it).
 */
data class CheckContext(
    val text: String,
    val tasks: List<TaskRef>,
    val now: LocalDateTime,
    val originalActions: List<AiAction> = emptyList(),
)

/** Where checks report: [notes] explain rewrites; any [errors] reject the reply (the app retries once, then the form). */
class CheckLog {
    val notes = mutableListOf<String>()
    val errors = mutableListOf<String>()
}

/** A rewrite of one validated action (the per-action loop of `prepass.guard()`). */
fun interface ActionCheck {
    fun check(action: AiAction, ctx: CheckContext, log: CheckLog): AiAction
}

/** A rewrite of (or a verdict on) the whole list, run after every per-action check. */
fun interface ListCheck {
    fun check(actions: List<AiAction>, ctx: CheckContext, log: CheckLog): List<AiAction>
}

/**
 * The app-side post-checks on a validated action list, as a swappable chain. Per-action checks run on
 * each action in turn (so notes come out in the Python's order), then the list checks run in order.
 */
class PostChecks(
    private val perAction: List<ActionCheck>,
    private val perList: List<ListCheck>,
    /** Applied to the message before any check reads it (v4.1: spelled-out numbers → digits). */
    private val textRewrite: (String) -> String = { it },
) {
    data class Result(val actions: List<AiAction>, val notes: List<String>, val errors: List<String>)

    fun apply(actions: List<AiAction>, ctx: CheckContext): Result {
        val log = CheckLog()
        val c = ctx.copy(text = textRewrite(ctx.text), originalActions = actions)
        var out = actions.map { a -> perAction.fold(a) { acc, check -> check.check(acc, c, log) } }
        for (check in perList) out = check.check(out, c, log)
        return Result(out, log.notes.toList(), log.errors.toList())
    }

    companion object {
        /** Frozen v2 (`prepass_v2.guard(..., fill=True)`, hash adfa778923dc80cd). */
        val V2 = PostChecks(
            perAction = listOf(TaskReferenceCheck, CreateTaskFixes),
            perList = listOf(HintFill, CollapseClarifies),
        )

        /** Frozen v4 (`prepass.guard(..., fill=True)`, hash 0d74e0b3e68b23ca): rules G1–G10. */
        val V4 = PostChecks(
            perAction = listOf(TaskReferenceResolution, UpdateEvidence, QueryCue, PostponeToSnooze, CreateCues),
            perList = listOf(FillFromCode, MissedRequestCheck, CollapseClarifies),
        )

        /** v4.1 = v4 plus W1 (number words → digits, [NumberWords]) and T1 (date words out of titles, [TitleCleanup]). */
        val V41 = PostChecks(
            perAction = listOf(TaskReferenceResolution, UpdateEvidence, QueryCue, PostponeToSnooze, CreateCues, TitleCleanup),
            perList = listOf(FillFromCode, MissedRequestCheck, CollapseClarifies),
            textRewrite = NumberWords::digitize,
        )
    }
}

/** Several identical clarifies collapse into one. */
object CollapseClarifies : ListCheck {
    override fun check(actions: List<AiAction>, ctx: CheckContext, log: CheckLog): List<AiAction> =
        if (actions.isNotEmpty() && actions.all { it is AiAction.Clarify }) actions.take(1) else actions
}

/** The action's JSON `type`. */
internal val AiAction.wireType: String
    get() = when (this) {
        is AiAction.CreateTask -> "create_task"
        is AiAction.CompleteTask -> "complete_task"
        is AiAction.SnoozeTask -> "snooze_task"
        is AiAction.UpdateTask -> "update_task"
        is AiAction.DeleteTask -> "delete_task"
        is AiAction.Query -> "query"
        is AiAction.Clarify -> "clarify"
    }

/** The task id an action refers to, if any. */
internal val AiAction.taskIdOrNull: Long?
    get() = when (this) {
        is AiAction.CompleteTask -> taskId
        is AiAction.SnoozeTask -> taskId
        is AiAction.UpdateTask -> taskId
        is AiAction.DeleteTask -> taskId
        else -> null
    }
