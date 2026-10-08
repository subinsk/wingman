package com.wingman.app.domain.memory

import com.wingman.app.domain.Completion
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.formatDay
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

// "Memory" answers over task history (v3): "when did I last pay electricity?" → the matching task's latest
// completion. Plain Kotlin, unit tested. The Android side (ai/embed/MemoryAnswerer) finds the task by semantic
// search when EmbeddingGemma is imported, else by [MemoryMatch].

/**
 * A history question: [subject] is what to look for ("pay electricity", "renew car insurance"), [verb] the past
 * tense the answer uses ("paid"), or null when the question doesn't say (then the task's kind decides).
 */
data class MemoryQuery(val subject: String, val verb: String?)

object MemoryQuestion {

    private const val SUBJECT = "(?<s>.+?)"
    private const val END = "\\s*[?.!]*\\s*$"

    // Ordered: the first that matches wins. Each captures the verb (group "v", optional) and the subject (group "s").
    private val PATTERNS = listOf(
        // when did I last pay electricity / when did i last paid the rent
        Regex("^when\\s+did\\s+i\\s+last\\s+(?<v>[a-z]+)\\s+$SUBJECT$END"),
        // when was the last time I paid rent / when's the last time i recharged
        Regex("^when(?:\\s+was|'s|s)\\s+the\\s+last\\s+time\\s+(?:that\\s+)?i\\s+(?<v>[a-z]+)\\s+$SUBJECT$END"),
        // when did I pay the electricity bill last (time)
        Regex("^when\\s+did\\s+i\\s+(?<v>[a-z]+)\\s+$SUBJECT\\s+(?:for\\s+the\\s+)?last(?:\\s+time)?$END"),
        // when was the electricity bill last paid
        Regex("^when\\s+was\\s+$SUBJECT\\s+last\\s+(?<v>[a-z]+)$END"),
        // last time I paid rent? / last time i bought milk
        Regex("^(?:the\\s+)?last\\s+time\\s+i\\s+(?<v>[a-z]+)\\s+$SUBJECT$END"),
        // how long since I last paid rent / how many days since i last called mom
        Regex("^how\\s+(?:long|many\\s+days)\\s+(?:has\\s+it\\s+been\\s+)?since\\s+i\\s+last\\s+(?<v>[a-z]+)\\s+$SUBJECT$END"),
    )

    // Hinglish: "bijli ka bill last kab bhara", "aakhri baar rent kab diya", "pichli baar recharge kab kiya".
    private val HINGLISH = Regex(
        "^(?:(?:aakhri|akhri|aakhiri|pichli|pichhli)\\s+baar\\s+)?$SUBJECT\\s+(?:last\\s+|aakhri\\s+baar\\s+|pichli\\s+baar\\s+)?kab\\s+(?<v>[a-z]+)(?:\\s+(?:tha|thi|the|hai))?$END",
    )
    private val HINGLISH_CUE = Regex("\\b(?:last|aakhri|akhri|aakhiri|pichli|pichhli)\\b")

    /** Hinglish verbs and what they mean in the answer. */
    private val HINGLISH_VERBS = mapOf(
        "bhara" to "paid", "bhari" to "paid", "bhare" to "paid", "diya" to "paid", "di" to "paid", "kiya" to null,
        "kari" to null, "kara" to null, "liya" to "bought", "li" to "bought", "kharida" to "bought", "lagaya" to null,
        "karaya" to null,
    )

    /** "I", "my", articles: dropped from the front of the subject. */
    private val LEADING = Regex("^(?:(?:the|my|a|an|our|to|at|for|mera|meri|mere)\\s+)+")

    /** The question as a [MemoryQuery], or null if it isn't asking when something was last done. */
    fun parse(text: String): MemoryQuery? {
        val q = text.lowercase(Locale.ROOT).replace('’', '\'').replace(Regex("\\s+"), " ").trim()
        if (q.length > MAX_CHARS) return null
        for (pattern in PATTERNS) {
            val m = pattern.find(q) ?: continue
            val subject = clean(m.groups["s"]?.value) ?: continue
            return MemoryQuery(subject, pastTense(m.groups["v"]?.value))
        }
        if (q.contains(" kab ") && HINGLISH_CUE.containsMatchIn(q)) {
            val m = HINGLISH.find(q) ?: return null
            val verb = m.groups["v"]?.value.orEmpty()
            if (verb !in HINGLISH_VERBS) return null
            val subject = clean(m.groups["s"]?.value?.replace(Regex("\\b(?:ka|ki|ke)\\b"), " ")) ?: return null
            return MemoryQuery(subject, HINGLISH_VERBS[verb])
        }
        return null
    }

    /** True for a history question (cheap; for deciding whether to ask the memory before the parser). */
    fun isHistoryQuestion(text: String): Boolean = parse(text) != null

    private fun clean(raw: String?): String? {
        val s = raw?.trim()?.replace(LEADING, "")?.replace(Regex("\\s+"), " ")?.trim()
        return s?.takeIf { it.length >= 2 && it.split(' ').size <= MAX_SUBJECT_WORDS }
    }

    private val IRREGULAR = mapOf(
        "pay" to "paid", "paid" to "paid", "buy" to "bought", "bought" to "bought", "get" to "got", "got" to "got",
        "do" to null, "did" to null, "done" to null, "go" to "went", "went" to "went", "take" to "took",
        "took" to "took", "make" to "made", "made" to "made", "send" to "sent", "sent" to "sent", "have" to "had",
        "had" to "had", "see" to "saw", "saw" to "saw", "give" to "gave", "gave" to "gave", "eat" to "ate",
        "renew" to "renewed", "fill" to "filled", "refill" to "refilled",
    )

    /** "pay" → "paid", "recharge" → "recharged", "do" → null (says nothing). */
    fun pastTense(verb: String?): String? {
        val v = verb ?: return null
        if (v in IRREGULAR) return IRREGULAR[v]
        return when {
            v.endsWith("ed") -> v
            v.endsWith("e") -> v + "d"
            v.endsWith("y") && v.length > 2 && v[v.length - 2] !in "aeiou" -> v.dropLast(1) + "ied"
            else -> v + "ed"
        }
    }

    private const val MAX_CHARS = 200
    private const val MAX_SUBJECT_WORDS = 8
}

/**
 * The answer, from the task and its completions (newest first or in any order). Uses the query's verb, or "paid" for
 * a bill and "ticked off" otherwise:
 * "You last paid Electricity bill on Tue 7 Oct (it was due Mon 5 Oct)."
 */
object MemoryAnswer {
    fun compose(task: Task, completions: List<Completion>, verb: String?, now: Instant, zone: ZoneId): String {
        val did = verb ?: if (task.kind == TaskKind.BILL) "paid" else "ticked off"
        val last = completions.maxWithOrNull(compareBy<Completion> { it.completedAt }.thenBy { it.id })
            ?: return "I don't have a record of you finishing ${task.title} yet."
        val today = now.atZone(zone).toLocalDate()
        val doneDay = Instant.ofEpochMilli(last.completedAt).atZone(zone).toLocalDate()
        val due = last.dueAtThen?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val dueNote = when {
            due == null -> ""
            due == doneDay -> " (the day it was due)"
            else -> " (it was due ${formatDay(due, today)})"
        }
        val count = completions.size
        val times = if (count > 1) " That's $count times on record." else ""
        return "You last $did ${objectOf(task.title, did)} on ${formatDay(doneDay, today)}$dueNote.$times"
    }

    /**
     * The title as the verb's object: a title that starts with the same verb drops it, so "Pay rent" with "paid" reads
     * "paid rent", not "paid Pay rent". Otherwise the title as it is.
     */
    fun objectOf(title: String, did: String): String {
        val words = title.trim().split(Regex("\\s+"), limit = 2)
        if (words.size < 2) return title.trim()
        val first = words[0].lowercase(Locale.ROOT)
        return if (MemoryQuestion.pastTense(first) == did) words[1] else title.trim()
    }

    fun notFound(subject: String): String = "I couldn't find anything like \"$subject\" in your history."
}

/**
 * The fallback task match when the embedding model isn't imported: the task sharing the most distinctive words with
 * the subject (plurals and prefixes count: "bills" ~ "bill", "electric" ~ "electricity"; a few Hinglish words are
 * translated: "bijli" → electricity). Generic words ("pay", "bill") don't count on their own. Among equal matches,
 * a task with history wins, then the most recently finished, then the lower id. Null when nothing matches.
 */
object MemoryMatch {

    private val GENERIC = setOf(
        "pay", "paid", "paying", "bill", "bills", "task", "tasks", "the", "and", "for", "my", "this", "that", "with",
        "done", "due", "last", "time", "get", "got", "buy", "bought", "renew", "renewed", "do", "did", "make",
        "made", "take", "took", "kar", "kiya", "diya", "bhara", "wala", "wali",
    )

    private val SYNONYMS = mapOf(
        "bijli" to "electricity", "light" to "electricity", "power" to "electricity", "electric" to "electricity",
        "paani" to "water", "pani" to "water", "kiraya" to "rent", "kiraaya" to "rent", "dawai" to "medicine",
        "dawa" to "medicine", "doodh" to "milk", "sabzi" to "vegetables", "cylinder" to "gas", "lpg" to "gas",
        "mobile" to "phone", "wifi" to "broadband", "internet" to "broadband",
    )

    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")

    private fun words(text: String): Set<String> =
        text.lowercase(Locale.ROOT).split(SPLIT).filter { it.length >= 3 }.map { SYNONYMS[it] ?: it }.toSet()

    fun best(subject: String, tasks: List<Task>, lastDoneAt: Map<Long, Long>): Task? {
        val wanted = words(subject) - GENERIC
        if (wanted.isEmpty()) return null
        return tasks
            .map { task -> task to (words(task.title + " " + task.notes.orEmpty()) - GENERIC).count { w -> wanted.any { same(it, w) } } }
            .filter { it.second > 0 }
            .sortedWith(
                compareByDescending<Pair<Task, Int>> { it.second }
                    .thenByDescending { lastDoneAt[it.first.id] != null }
                    .thenByDescending { lastDoneAt[it.first.id] ?: 0L }
                    .thenBy { it.first.id },
            )
            .firstOrNull()?.first
    }

    private fun same(a: String, b: String): Boolean {
        if (a == b) return true
        val (short, long) = if (a.length <= b.length) a to b else b to a
        return short.length >= 4 && long.startsWith(short) && long.length - short.length <= 4
    }
}
