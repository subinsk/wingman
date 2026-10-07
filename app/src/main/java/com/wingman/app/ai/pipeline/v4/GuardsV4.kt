package com.wingman.app.ai.pipeline.v4

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.TaskRef
import com.wingman.app.ai.pipeline.ActionCheck
import com.wingman.app.ai.pipeline.CheckContext
import com.wingman.app.ai.pipeline.CheckLog
import com.wingman.app.ai.pipeline.ListCheck
import com.wingman.app.ai.pipeline.taskIdOrNull
import com.wingman.app.ai.pipeline.wireType
import com.wingman.app.domain.Category
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.TaskKind
import java.time.LocalTime

// Frozen v4 `prepass.guard()` (hash 0d74e0b3e68b23ca), one rule per unit. Per-action rules run in this
// order on each action: G1, G10, G2, G8, then G3/G4/G5 on creates; then G6/G7 (fill) and G9 on the list.

private val NINE: LocalTime = LocalTime.of(9, 0)

private fun AiAction.withTaskId(id: Long): AiAction = when (this) {
    is AiAction.CompleteTask -> copy(taskId = id)
    is AiAction.SnoozeTask -> copy(taskId = id)
    is AiAction.UpdateTask -> copy(taskId = id)
    is AiAction.DeleteTask -> copy(taskId = id)
    else -> this
}

/** The words an action is about: a create's title, or the title of the task it acts on. */
internal fun labelOf(action: AiAction, tasks: List<TaskRef>): String = when (action) {
    is AiAction.CreateTask -> action.title
    else -> action.taskIdOrNull?.let { id -> tasks.lastOrNull { it.id == id }?.title } ?: ""
}

/**
 * G1 reference resolution: code decides which task a complete/snooze/update/delete means. The model's id
 * stands if some request names that task uniquely; else, with one id-taking action and exactly one
 * candidate in the whole message, code's id is used; otherwise the action becomes clarify (listing the
 * candidates when there are several, "I can't find that task" when none).
 */
object TaskReferenceResolution : ActionCheck {
    const val NOT_FOUND = "I can't find that task. Which one do you mean?"

    override fun check(action: AiAction, ctx: CheckContext, log: CheckLog): AiAction {
        val id = action.taskIdOrNull ?: return action
        val pieces = (Requests.segments(ctx.text) + Requests.parts(ctx.text)).distinct()
        val segIds = pieces.mapNotNull { TaskMatcher.candidates(it, ctx.tasks).singleOrNull()?.id }
        if (id in segIds) return action
        val whole = TaskMatcher.candidates(ctx.text, ctx.tasks)
        if (whole.size == 1 && ctx.originalActions.count { it.taskIdOrNull != null } == 1) {
            if (id == whole[0].id) return action
            log.notes += "taskId $id -> ${whole[0].id} (code match)"
            return action.withTaskId(whole[0].id)
        }
        // Like the Python, the pool may hold a task twice; the count decides "which one", the names are distinct.
        val pool = whole.ifEmpty { pieces.flatMap { TaskMatcher.candidates(it, ctx.tasks) } }
        val question = if (pool.size >= 2) {
            "Which one: " + pool.map { "\"${it.title}\"" }.distinct().joinToString(" or ") + "?"
        } else {
            NOT_FOUND
        }
        log.notes += "${action.wireType} $id not uniquely matched -> clarify"
        return AiAction.Clarify(question)
    }
}

/**
 * G10: in a multi-part message, an update that moves a task's date/time needs a date or time phrase in
 * the part that names that task; with a completion cue there it becomes a complete, otherwise clarify.
 */
object UpdateEvidence : ActionCheck {
    val DONE_CUE = Regex(
        """\b(paid|done|completed|finished|booked|renewed|submitted|returned|bhar diya|diya|kar liya|""" +
            """kar diya|ho gaya|ho gya|hogaya|le li|liya|khatam)\b""",
    )

    override fun check(action: AiAction, ctx: CheckContext, log: CheckLog): AiAction {
        if (action !is AiAction.UpdateTask || (action.changes.due == null && action.changes.time == null)) return action
        val parts = Requests.parts(ctx.text)
        if (parts.size < 2) return action
        val own = parts.firstOrNull { p -> TaskMatcher.candidates(p, ctx.tasks).map { it.id } == listOf(action.taskId) } ?: return action
        val rr = Resolver.resolve(own, ctx.now)
        if (rr.dates.isNotEmpty() || rr.time != null) return action
        return if (DONE_CUE.containsMatchIn(" $own ")) {
            log.notes += "update without a date in its own part, with a done cue -> complete"
            AiAction.CompleteTask(action.taskId)
        } else {
            log.notes += "update without a date in its own part -> clarify"
            AiAction.Clarify("What should I change, and on which task?")
        }
    }
}

/** G2: a query needs a question cue; otherwise the message is chat or noise. */
object QueryCue : ActionCheck {
    val QUERY_CUE = Regex(
        """\?|\b(what|whats|what's|which|show|list|kya|kaun|kitne|kitna|how many|any|anything|pending|""" +
            """due|overdue|batao|dikhao|bata|agenda|schedule|plan)\b""",
    )
    const val QUESTION = "What would you like me to add or change?"

    override fun check(action: AiAction, ctx: CheckContext, log: CheckLog): AiAction {
        if (action !is AiAction.Query || QUERY_CUE.containsMatchIn(TextNorm.norm(ctx.text))) return action
        log.notes += "query without a question cue -> clarify"
        return AiAction.Clarify(QUESTION)
    }
}

/** G8: "postpone" wording on an update that only moves the date/time makes it a snooze. */
object PostponeToSnooze : ActionCheck {
    val POSTPONE = Regex("""\b(tal|taal|postpone|postponed|later|baad|delay|snooze|push it|push the reminder)\b""")

    override fun check(action: AiAction, ctx: CheckContext, log: CheckLog): AiAction {
        if (action !is AiAction.UpdateTask) return action
        val ch = action.changes
        val onlyDateTime = ch.copy(due = null, time = null) == com.wingman.app.ai.TaskChanges()
        if (!onlyDateTime || !POSTPONE.containsMatchIn(TextNorm.norm(ctx.text))) return action
        log.notes += "update with postpone wording -> snooze"
        return AiAction.SnoozeTask(action.taskId, (ch.due ?: ctx.now.toLocalDate()).atTime(ch.time ?: NINE))
    }
}

/** G3 recurrence only with a repeat word; G4 WORK only with a work word; G5 every BILL is BILLS. */
object CreateCues : ActionCheck {
    val WORK_CUE = Regex(
        """\b(office|work|kaam|client|clients|boss|manager|team|report|reports|deadline|project|""" +
            """presentation|ppt|email|mail|invoice|standup|colleague|appraisal|payroll|sprint|interview|""" +
            """conference|offsite|timesheet)\b""",
    )

    override fun check(action: AiAction, ctx: CheckContext, log: CheckLog): AiAction {
        if (action !is AiAction.CreateTask) return action
        val t = TextNorm.norm(ctx.text)
        var a: AiAction.CreateTask = action
        if (!a.recurrence.isNullOrEmpty() && !Resolver.REPEAT_CUE.containsMatchIn(t)) {
            log.notes += "recurrence ${a.recurrence} dropped (no repeat word)"
            a = a.copy(recurrence = null)
        }
        if (a.category == Category.WORK && !WORK_CUE.containsMatchIn(t)) {
            log.notes += "WORK -> PERSONAL (no work word)"
            a = a.copy(category = Category.PERSONAL)
        }
        if (a.kind == TaskKind.BILL && a.category != Category.BILLS) {
            log.notes += "category -> BILLS"
            a = a.copy(category = Category.BILLS)
        }
        return a
    }
}

/**
 * G6/G7: code-resolved values always win: due, time, recurrence (with R7's first due), until and leadDays.
 * With several requests, each date-taking action gets the request whose words match it, or the one at the
 * same position; a create's time comes only from its own request.
 */
object FillFromCode : ListCheck {
    private class Unit(val text: String, val isWholeMessage: Boolean)

    /** A repeat rule from code is only used when the app can store it (deviation: the Python would keep e.g. YEARLY:02-31). */
    private fun usable(rule: String?): String? = rule?.takeIf(Recurrence::isValid)

    private fun assignUnits(dateActions: List<AiAction>, units: List<Unit>, tasks: List<TaskRef>): List<Unit?> {
        if (units.size == 1) return List(dateActions.size) { units[0] }
        return dateActions.mapIndexed { i, a ->
            val lt = TaskMatcher.tokens(labelOf(a, tasks))
            val scores = units.map { u -> TaskMatcher.tokens(u.text).count { w -> lt.any { x -> TaskMatcher.match(w, x) } } }
            val best = scores.maxOrNull() ?: 0
            when {
                best > 0 && scores.count { it == best } == 1 -> units[scores.indexOf(best)]
                units.size == dateActions.size -> units[i]
                else -> null
            }
        }
    }

    override fun check(actions: List<AiAction>, ctx: CheckContext, log: CheckLog): List<AiAction> {
        val now = ctx.now
        val today = now.toLocalDate()
        val wholeR = Resolver.resolve(ctx.text, now)
        val segs = Requests.segments(ctx.text)
        val dateIdx = actions.indices.filter {
            actions[it] is AiAction.CreateTask || actions[it] is AiAction.UpdateTask || actions[it] is AiAction.SnoozeTask
        }
        var units = (if (dateIdx.size <= segs.size) segs else Requests.parts(ctx.text)).map { Unit(it, false) }
        if (dateIdx.size == 1 && segs.size == 1) units = listOf(Unit(ctx.text, true))
        val out = actions.toMutableList()
        val assigned = assignUnits(dateIdx.map { actions[it] }, units, ctx.tasks)
        for ((k, idx) in dateIdx.withIndex()) {
            val seg = assigned[k] ?: if (dateIdx.size == 1) Unit(ctx.text, true) else continue
            val r = Resolver.resolve(seg.text, now)
            val d = r.oneDate()
            out[idx] = when (val a = out[idx]) {
                is AiAction.CreateTask -> {
                    var c = a.copy(leadDays = wholeR.leadDays)
                    val rule = usable(r.recurrence)
                    if (rule != null) {
                        val start = r.start ?: (if ((rule.startsWith("WEEKLY") || rule.startsWith("DAILY")) && d != null) d else today)
                        c = c.copy(recurrence = rule, time = r.time ?: c.time)
                        c = c.copy(due = Resolver.firstDue(rule, start, c.time, now) ?: c.due)
                        log.notes += "recurrence/due from code"
                    } else {
                        if (d != null) {
                            c = c.copy(due = d)
                            log.notes += "due from code"
                        } else if (r.vague != null && r.dates.isEmpty()) {
                            c = c.copy(due = null, notes = c.notes?.takeIf { it.isNotEmpty() } ?: pyCapitalize(r.vague))
                            log.notes += "vague month -> no due"
                        }
                        if (r.time != null) {
                            c = c.copy(time = r.time)
                        } else if (units.size > 1 && !seg.isWholeMessage && c.time != null) {
                            log.notes += "time dropped (none in this request's own words)"
                            c = c.copy(time = null)
                        }
                        val rec = c.recurrence
                        if (!rec.isNullOrEmpty() && c.due == null) c = c.copy(due = Resolver.firstDue(rec, today, c.time, now))
                    }
                    c
                }
                is AiAction.UpdateTask -> {
                    var ch = a.changes
                    if (d != null && ch.due != null) ch = ch.copy(due = d)
                    if (r.time != null && ch.time != null) ch = ch.copy(time = r.time)
                    val rule = usable(r.recurrence)
                    if (rule != null && ch.recurrence != null) ch = ch.copy(recurrence = rule)
                    a.copy(changes = ch)
                }
                is AiAction.SnoozeTask -> when {
                    d != null -> {
                        log.notes += "until from code"
                        a.copy(until = d.atTime(r.time ?: NINE))
                    }
                    r.time != null -> {
                        log.notes += "until from code (time only)"
                        val day = if (now.toLocalTime().isBefore(r.time)) today else today.plusDays(1)
                        a.copy(until = day.atTime(r.time))
                    }
                    else -> a
                }
                else -> a
            }
        }
        return out
    }

    /** Python's str.capitalize(): first letter upper, the rest lower. */
    private fun pyCapitalize(s: String): String =
        if (s.isEmpty()) s else s.substring(0, 1).uppercase() + s.substring(1).lowercase()
}

/** G9: two or more requests but one action back, and some request shares no word with it: reject (retry, then the form). */
object MissedRequestCheck : ListCheck {
    override fun check(actions: List<AiAction>, ctx: CheckContext, log: CheckLog): List<AiAction> {
        val segs = Requests.segments(ctx.text)
        if (segs.size < 2 || actions.size != 1 || actions[0] is AiAction.Clarify) return actions
        val lt = TaskMatcher.tokens(labelOf(actions[0], ctx.tasks))
        val orphan = segs.any { s ->
            val tok = TaskMatcher.tokens(s)
            tok.isNotEmpty() && tok.none { w -> lt.any { x -> TaskMatcher.match(w, x) } }
        }
        if (orphan) {
            log.errors += "The message has ${segs.size} separate requests but only one action came back; return one action per request."
        }
        return actions
    }
}
