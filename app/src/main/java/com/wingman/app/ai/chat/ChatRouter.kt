package com.wingman.app.ai.chat

import com.wingman.app.ai.TaskRef
import com.wingman.app.ai.pipeline.v4.NumberWords
import com.wingman.app.ai.pipeline.v4.Resolver
import com.wingman.app.ai.pipeline.v4.TaskMatcher
import com.wingman.app.ai.pipeline.v4.TextNorm
import java.time.LocalDateTime

/** Where one message goes: the task pipeline (cards) or the general chat model. */
enum class MessageRoute { TASK, CHAT }

/** The route and the rule that picked it ("schedule", "task verb", …), for tests and debugging. */
data class RouteDecision(val route: MessageRoute, val reason: String)

/**
 * Decides TASK vs CHAT for one message, in code, without calling the model. Plain Kotlin, no Android imports.
 *
 * TASK when any task signal is there (the task path is guarded by confirmation cards, so a wrong TASK costs a tap,
 * while a wrong CHAT loses a reminder): a follow-up to a pending clarify question, a task query ("what's due",
 * "when did I last…"), a date, time or repeat rule the pipeline's resolver can read, a title overlap with an open
 * task (the pipeline's [TaskMatcher]), a task verb (remind, pay, done, ho gaya, snooze, …), or a short errand
 * ("buy milk", "call the plumber").
 *
 * CHAT otherwise: questions, explanations, writing, maths, chit-chat. Two narrow exceptions win over a task verb:
 * plain arithmetic ("add 25 and 17") and a how/what/why question with nothing else task-like ("how do I cancel my
 * Netflix subscription?"); a date, a query word or a matching task title still makes those TASK.
 */
class ChatRouter {

    fun route(
        message: String,
        activeTasks: List<TaskRef>,
        now: LocalDateTime,
        pendingClarify: Boolean = false,
    ): RouteDecision {
        if (pendingClarify) return task("clarify follow-up")
        val text = TextNorm.norm(message)
        if (isArithmetic(text)) return chat("maths")
        if (QUERY.containsMatchIn(text)) return task("task query")
        if (hasSchedule(message, now)) return task("schedule")
        if (activeTasks.isNotEmpty() && TaskMatcher.candidates(message, activeTasks).isNotEmpty()) return task("title overlap")
        if (hasTaskVerb(text)) {
            return if (isExplanationQuestion(text)) chat("how/what question") else task("task verb")
        }
        if (isErrand(text)) return task("errand")
        return chat("no task signal")
    }

    /** A date, time, repeat rule, repeat start, month phrase or lead time the v4.1 resolver reads (greetings removed). */
    private fun hasSchedule(message: String, now: LocalDateTime): Boolean {
        // "Good morning" / "good night" are greetings, not times.
        val cleaned = GREETING.replace(message.lowercase(), " ")
        val r = Resolver.resolve(NumberWords.digitize(cleaned), now)
        return r.dates.isNotEmpty() || r.past.isNotEmpty() || r.time != null || r.recurrence != null ||
            r.start != null || r.vague != null || r.leadDays != null
    }

    private fun hasTaskVerb(text: String): Boolean {
        if (TASK_VERB.containsMatchIn(text)) return true
        return BOOK.findAll(text).any { isBookVerb(text, it) }
    }

    /** "book a cab" / "book gas" is a verb; "a good book on investing" or "books" is not. */
    private fun isBookVerb(text: String, m: MatchResult): Boolean {
        val before = text.substring(0, m.range.first).trim().split(' ').lastOrNull().orEmpty()
        val after = text.substring(m.range.last + 1).trim().split(' ').firstOrNull().orEmpty()
        if (before in BOOK_NOUN_BEFORE) return false
        if (after in BOOK_NOUN_AFTER) return false
        return true
    }

    /** Only numbers, operators and maths words: "15% of 2400", "add 25 and 17", "2+2". */
    private fun isArithmetic(text: String): Boolean {
        if (!text.any { it.isDigit() }) return false
        val rest = MATHS_WORDS.replace(text.replace('’', '\''), " ")
        return rest.isNotBlank() && MATHS_ONLY.matches(rest)
    }

    private fun isExplanationQuestion(text: String): Boolean =
        QUESTION_START.containsMatchIn(text) || HINGLISH_QUESTION.containsMatchIn(text)

    /** A short imperative errand at the start, not a question: "buy milk", "call the plumber". */
    private fun isErrand(text: String): Boolean {
        if ('?' in text) return false
        val words = text.trim().split(Regex("\\s+"))
        return words.size <= ERRAND_MAX_WORDS && (ERRAND_START.containsMatchIn(text) || HINGLISH_ERRAND.containsMatchIn(text))
    }

    private fun task(reason: String) = RouteDecision(MessageRoute.TASK, reason)
    private fun chat(reason: String) = RouteDecision(MessageRoute.CHAT, reason)

    private companion object {
        const val ERRAND_MAX_WORDS = 7

        val GREETING = Regex("""\b(good|gud) ?(morning|mrng|afternoon|evening|night|nite)\b|\bgm\b|\bgn\b|\bshubh (ratri|prabhat)\b""")

        // On TextNorm output: lowercased, SMS spellings mapped, padded with spaces.
        val TASK_VERB = Regex(
            """\b(remind(s|ed|er|ers)?|add(ed)?|pay|paid|payment|bills?|done|snooze(d)?|move(d)?|postpone(d)?|""" +
                """reschedule(d)?|delete(d)?|cancel(led|ed)?|expir(e|es|ed|y|ing)|renew(s|ed|al)?|mark(ed)?|""" +
                """completed|recharge(d)?|to-?do|todos?|""" +
                """ho gaya|ho gayi|ho gya|hogaya|hogya|bhar diya|bhar di|kar diya|kar di|de diya|jama kar\w*|khatam|""" +
                """yaad dila\w*|yaad rakh\w*|yaad karwa\w*|hata do|hatao|tal do|taal do|aage kar\w*)\b|""" +
                """\bremember to\b|\bdon'?t let me forget\b|\bset an? (alarm|reminder)\b""",
        )
        val BOOK = Regex("""\bbook(ed|ing)?\b""")
        val BOOK_NOUN_BEFORE = setOf(
            "a", "an", "the", "this", "that", "good", "best", "any", "which", "your", "my", "his", "her", "their", "one",
            "favourite", "favorite", "new", "great", "some", "next", "first", "famous", "kaunsi", "koi",
        )
        val BOOK_NOUN_AFTER = setOf("on", "about", "by", "club", "review", "reviews", "summary", "recommendation", "recommendations", "lover", "shelf", "store")

        val QUERY = Regex(
            """\b(due|overdue|pending|upcoming|baaki|bacha|bache)\b|\bwhen did i\b|\blast time i\b|""" +
                """\bwhat'?s on\b|\bwhat is on\b|\bwhat do i have\b|\banything (on|due|left)\b|""" +
                """\bmy (tasks|list|reminders|bills|schedule|todos?|to-?do list)\b|\bkab (kiya|kara|diya|bhara|bhari|liya)\b""",
        )

        val MATHS_WORDS = Regex(
            """\b(what's|whats|what|is|calculate|compute|add|plus|minus|times|into|multiplied|multiply|divided|divide|by|""" +
                """and|of|percent|sum|square|root|cube|the|equals|kitna|hota|hai|hoga)\b""",
        )
        val MATHS_ONLY = Regex("""[\d\s.,+\-*/x×÷%()^=?]+""")

        val QUESTION_START = Regex(
            """^\s*(how (do|does|did|can|could|should|would|to|is|are)|how's|what (is|are|does|do|was|were)|what's|whats|""" +
                """why|explain|define|tell me about|what does|meaning of|difference between)\b""",
        )
        val HINGLISH_QUESTION = Regex("""\b(kaise|kyun|kyon|kya hota|kya hai|matlab|meaning)\b""")

        val ERRAND_START = Regex(
            """^\s*(buy|call|pick up|submit|collect|visit|order|return|bring|clean|fix|wash|meet|file|drop off|""" +
                """get the|get my)\b""",
        )
        val HINGLISH_ERRAND = Regex("""\b(lana|lani|laana|lena|leni|bharna|bharni|jana|jaana|dena|deni|karwana|karwani) (hai|h)\b""")
    }
}
