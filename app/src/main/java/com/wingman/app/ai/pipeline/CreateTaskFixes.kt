package com.wingman.app.ai.pipeline

import com.wingman.app.ai.AiAction
import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind

/**
 * Data rules on a new task (frozen v2, from `prepass.guard()`): a BILL is always BILLS; `leadDays` is
 * dropped unless the message asks for a lead time (before / pehle / advance / early / prior); a repeating
 * task with no due date gets its first occurrence on or after today.
 */
object CreateTaskFixes : ActionCheck {
    private val LEAD_TIME_WORDS = Regex("before|pehle|advance|early|prior")

    override fun check(action: AiAction, ctx: CheckContext, log: CheckLog): AiAction {
        if (action !is AiAction.CreateTask) return action
        var a: AiAction.CreateTask = action
        if (a.kind == TaskKind.BILL && a.category != Category.BILLS) {
            log.notes += "category set to BILLS (every BILL is BILLS)"
            a = a.copy(category = Category.BILLS)
        }
        if (a.leadDays != null && !LEAD_TIME_WORDS.containsMatchIn(ctx.text.lowercase())) {
            log.notes += "leadDays dropped (no lead time in the message)"
            a = a.copy(leadDays = null)
        }
        val rule = a.recurrence
        if (!rule.isNullOrEmpty() && a.due == null) {
            Hints.firstOccurrence(rule, ctx.now.toLocalDate())?.let {
                log.notes += "due set to the first occurrence"
                a = a.copy(due = it)
            }
        }
        return a
    }
}
