package com.wingman.app.ai.pipeline

import com.wingman.app.ai.AiAction
import java.time.LocalTime

/**
 * Code owns what it resolved (frozen v2 `fill_from_hints()`): due/time/recurrence on the one create or
 * update, `until` on the one snooze. Only when exactly one action takes a date and the message resolves
 * to exactly one date (or one repeat rule), so nothing is guessed. An update only gets fields it already
 * changes.
 */
object HintFill : ListCheck {
    private val DEFAULT_SNOOZE_TIME: LocalTime = LocalTime.of(9, 0)

    override fun check(actions: List<AiAction>, ctx: CheckContext, log: CheckLog): List<AiAction> {
        val v = Hints.values(ctx.text, ctx.now)
        val targets = actions.withIndex().filter {
            it.value is AiAction.CreateTask || it.value is AiAction.UpdateTask || it.value is AiAction.SnoozeTask
        }
        if (targets.size != 1) return actions
        val (index, target) = targets.single()
        val date = v.dates.singleOrNull()
        val filled: AiAction = when (target) {
            is AiAction.CreateTask -> {
                var a = target
                if (v.recurrence != null) {
                    a = a.copy(recurrence = v.recurrence, due = date ?: a.due)
                    log.notes += "recurrence/due from hints"
                } else if (date != null) {
                    a = a.copy(due = date)
                    log.notes += "due from hints"
                }
                if (v.time != null) a = a.copy(time = v.time)
                a
            }
            is AiAction.UpdateTask -> {
                var ch = target.changes
                if (date != null && ch.due != null) {
                    ch = ch.copy(due = date)
                    log.notes += "changes.due from hints"
                }
                if (v.time != null && ch.time != null) ch = ch.copy(time = v.time)
                if (v.recurrence != null && ch.recurrence != null) ch = ch.copy(recurrence = v.recurrence)
                target.copy(changes = ch)
            }
            is AiAction.SnoozeTask -> if (date != null) {
                log.notes += "until from hints"
                target.copy(until = date.atTime(v.time ?: DEFAULT_SNOOZE_TIME))
            } else {
                target
            }
            else -> target
        }
        return actions.toMutableList().also { it[index] = filled }
    }
}
