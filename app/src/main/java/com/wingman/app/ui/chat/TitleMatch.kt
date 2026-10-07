package com.wingman.app.ui.chat

/**
 * Does a message clearly name a task? Deliberately strict: a title with no distinctive word ("Pay bill"), a
 * message naming two tasks, or a Hinglish synonym don't count. Used by the debug [com.wingman.app.ai.FakeAiParser]
 * to pick a task. (It once decided whether a completion could skip its card; every AI action is now confirmed.)
 */
object TitleMatch {

    /** Words that say nothing about *which* task: "bill paid" with two bills must not match either. */
    private val GENERIC = setOf(
        "pay", "paid", "paying", "bill", "bills", "task", "tasks", "reminder", "remind", "the", "and", "for",
        "my", "mine", "this", "that", "with", "done", "due", "today", "tomorrow", "kal", "aaj", "book", "booked",
        "call", "renew", "renewal", "expires", "expiry", "expire", "get", "got", "buy", "bought", "new", "wala",
        "wali", "karna", "kar", "diya", "liya", "hai", "mark", "complete", "completed", "finish", "finished",
    )

    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")

    private fun words(text: String): List<String> =
        text.lowercase().split(SPLIT).filter { it.length >= MIN_WORD }

    /** The words of [title] that could tell it apart from other tasks. */
    fun distinctiveWords(title: String): List<String> = words(title).filterNot { it in GENERIC }

    /** True if a distinctive word of [title] is in [message] (plural/singular forms count: "salaries"). */
    fun mentions(message: String, title: String): Boolean {
        val said = words(message).toSet()
        return distinctiveWords(title).any { word -> said.any { sameWord(it, word) } }
    }

    /** [title] is mentioned and no other open task (by [otherTitles]) is. */
    fun clearlyMatches(message: String, title: String, otherTitles: List<String>): Boolean =
        mentions(message, title) && otherTitles.none { mentions(message, it) }

    private fun sameWord(a: String, b: String): Boolean {
        if (a == b) return true
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return short.length >= MIN_PREFIX && long.startsWith(short) && long.length - short.length <= 3
    }

    private const val MIN_WORD = 3
    private const val MIN_PREFIX = 4
}
