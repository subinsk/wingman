package com.wingman.app.ai.pipeline

import com.wingman.app.ai.AiAction

/**
 * Task-reference resolution (frozen v2): an action on a task whose title shares no distinctive word with
 * the message becomes clarify. "Distinctive" skips generic words (bill, pay, task…); synonyms map
 * light/bijli → electricity, dahi → curd…; typos match fuzzily (difflib ratio ≥ 0.8, e.g. rnt → rent).
 * This turns "bill paid" with two bills, or "paid the broadband bill" with no such task, into clarify.
 */
object TaskReferenceCheck : ActionCheck {
    const val QUESTION = "Which task do you mean?"

    private val GENERIC = setOf("bill", "bills", "pay", "task", "reminder", "expires", "the", "and", "for", "renewal", "booking")
    private val SYNONYMS = mapOf(
        "light" to "electricity", "bijli" to "electricity", "electric" to "electricity", "dahi" to "curd",
        "doodh" to "milk", "salary" to "salary", "cylinder" to "cylinder", "rnt" to "rent", "kiraya" to "rent",
        "phone" to "mobile", "fone" to "mobile",
    )
    private val WORD = Regex("[a-z]+")

    override fun check(action: AiAction, ctx: CheckContext, log: CheckLog): AiAction {
        val id = action.taskIdOrNull ?: return action
        val title = ctx.tasks.lastOrNull { it.id == id }?.title ?: return action
        if (strongOverlap(title, ctx.text) > 0) return action
        log.notes += "${action.wireType} $id ($title) has no word in common with the message -> clarify"
        return AiAction.Clarify(QUESTION)
    }

    internal fun words(s: String): List<String> = WORD.findAll(s.lowercase()).map { SYNONYMS[it.value] ?: it.value }.toList()

    /** How many distinctive title words appear (exactly or fuzzily) in the message. */
    fun strongOverlap(title: String, text: String): Int {
        val tw = words(title).filter { it.length >= 3 && it !in GENERIC }
        val iw = words(text).filter { it.length >= 3 }
        return tw.count { w -> iw.any { x -> w == x || SequenceMatcher.ratio(w, x) >= 0.8 } }
    }
}
