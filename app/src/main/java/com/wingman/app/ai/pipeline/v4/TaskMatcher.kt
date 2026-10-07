package com.wingman.app.ai.pipeline.v4

import com.wingman.app.ai.TaskRef
import com.wingman.app.ai.pipeline.SequenceMatcher

/**
 * R8 code-side task matching (frozen v4 `_tokens`, `_match`, `candidates`). Content words are what remains
 * after numbers, a broad stop list and near-spellings of stop words are removed; words match by equality,
 * a small synonym class, a fuzzy typo (ratio ≥ 0.8) or a prefix abbreviation. A task is a candidate if at
 * least one title word matched and either nothing else in the message is left over or two title words
 * matched; only the best scorers are returned.
 */
object TaskMatcher {
    private val SYN_CLASSES = listOf(
        "electricity" to "electricity electric elec bijli light power current",
        "water" to "water paani pani",
        "medicine" to "medicine medicines meds dawai dawa davai dawaai goli tablet tablets pill pills",
        "milk" to "milk doodh dudh",
        "curd" to "curd dahi yogurt",
        "rent" to "rent kiraya",
        "mobile" to "mobile phone fone cell",
        "car" to "car gaadi gadi",
        "gas" to "gas cylinder lpg",
        "salary" to "salary pagaar tankhwah",
        "doctor" to "doctor dr doc",
        "vegetables" to "vegetables veggies sabzi sabji",
        "birthday" to "birthday bday",
    )
    private val SYN: Map<String, String> = buildMap {
        for ((canon, words) in SYN_CLASSES) for (w in words.split(" ")) put(w, canon)
    }
    private val CANONICAL: Set<String> = SYN.values.toSet()

    /** Words that never identify a task: actions, status, fillers, Hinglish particles, generic nouns, date/time words. */
    private val STOP: Set<String> = """
a an the my me i you it its this that these those to for of on at by in into with from as is are was be been am
and or but so also then too just now already finally please hey hi hello yaar bhai ok okay thanks thank
mark marked set make made do does did done doing complete completed finish finished over khatam ho gaya gya hogaya
paid pay payment delete deleted remove removed cancel cancelled drop hata hatao hatado
move moved push pushed shift shifted change changed update updated postpone postponed reschedule snooze snoozed
delay later baad tal taal remind reminder reminders yaad dila dilana dena dilao note task tasks one wala wali wale
kar karo karna karni karwa karwana kiya kiye diya de lena le li liya liye bhar bhara bharna jama
book booked booking add added create new item thing stuff again bhi ka ki ke ko se me mein par pe hai hain h tha thi
bill bills renew renewed renewal expires expiry expire due date time today tomorrow tonight kal aaj parso
morning evening night afternoon subah shaam raat dopahar week weekend month year next coming agle pichle last
monday tuesday wednesday thursday friday saturday sunday mon tue wed thu fri sat sun tarikh baje am pm about
take took taken get got go went call called
january february march april may june july august september october november december
jan feb mar apr jun jul aug sep sept oct nov dec
till until tak aage peeche hour hours ghanta ghante minute minutes mins day days din before pehle advance early
every each har roz daily weekly monthly yearly year saal theek thik fixed repaired high low priority important
urgent payed opens open remember want need wanna gonna should must can could will would
""".split(Regex("\\s+")).filter { it.isNotEmpty() }.toSet()
    private val STOP_LONG: List<String> = STOP.filter { it.length >= 3 }

    private val DIGITS_WORD = Regex("""\d+[a-z]*""")
    private val LETTERS = Regex("[a-z]+")

    private fun stem(w: String): String = when {
        w.length > 5 && w.endsWith("ing") -> w.dropLast(3)
        w.length > 4 && w.endsWith("ed") -> w.dropLast(2)
        w.length > 4 && w.endsWith("s") && !w.endsWith("ss") -> w.dropLast(1)
        else -> w
    }

    private val stopCache = HashMap<String, Boolean>()

    /** A stop word, the stem of one, or a near-spelling of one ("bil", "payed"). */
    private fun isStop(w: String): Boolean = synchronized(stopCache) {
        stopCache.getOrPut(w) {
            w in STOP || stem(w) in STOP ||
                (w.length >= 3 && STOP_LONG.any { x -> Math.abs(w.length - x.length) <= 1 && SequenceMatcher.ratio(w, x) >= 0.85 })
        }
    }

    /** Content words: numbers (5th, 10k, 6pm) dropped, synonyms mapped, stop words (and near-spellings) dropped. */
    fun tokens(s: String): List<String> {
        val out = mutableListOf<String>()
        for (m in LETTERS.findAll(DIGITS_WORD.replace(TextNorm.norm(s), " "))) {
            val w = SYN[m.value] ?: m.value
            if (w in CANONICAL) {
                out += w
            } else if (w.length >= 2 && !isStop(w)) {
                val st = stem(w)
                out += SYN[st] ?: st
            }
        }
        return out
    }

    /** Same word, a synonym, a fuzzy typo (both ≥ 3 letters, ratio ≥ 0.8) or an abbreviation (≥ 3 letters, a prefix of ≥ 5). */
    fun match(m: String, t: String): Boolean =
        m == t ||
            (m.length >= 3 && t.length >= 3 && SequenceMatcher.ratio(m, t) >= 0.8) ||
            (m.length >= 3 && t.length >= 5 && t.startsWith(m))

    /** (title words matched, message content words left unmatched). */
    private fun score(msg: List<String>, title: String): Pair<Int, Int> {
        val tt = tokens(title)
        val matched = tt.filter { t -> msg.any { match(it, t) } }.toSet()
        val unmatched = msg.count { m -> tt.none { match(m, it) } }
        return matched.size to unmatched
    }

    /** Tasks [text] could mean, best scorers only, in [tasks] order. */
    fun candidates(text: String, tasks: List<TaskRef>): List<TaskRef> {
        val msg = tokens(text)
        val scored = tasks.mapNotNull { t ->
            val (matched, unmatched) = score(msg, t.title)
            if (matched >= 1 && (unmatched == 0 || matched >= 2)) matched to t else null
        }
        if (scored.isEmpty()) return emptyList()
        val best = scored.maxOf { it.first }
        return scored.filter { it.first == best }.map { it.second }
    }
}

/** R9 request segments (frozen v4 `parts`, `segments`). */
object Requests {
    private val VERB = Regex(
        """\b(pay|paid|add|delete|remove|cancel|remind|call|buy|book|booked|snooze|move|push|shift|change|""" +
            """mark|complete|done|finish|finished|renew|renewed|submit|collect|pick|drop|take|took|get|clean|fix|""" +
            """return|send|visit|go|meet|schedule|set|postpone|update|create|recharge|order|bring|file|check|apply|""" +
            """expire|expires|expiring|khatam|kar|karo|karna|karni|karwana|karwani|kiya|diya|dena|lena|le|li|liya|""" +
            """jana|jaana|hata|hatao|bhar|bharna|tal|yaad|dilana|laana|lana|mangwana|bhejna|ho gaya|hogaya)\b""",
    )
    private val SPLIT = Regex("""\s*(?:[,;]+|\band\b|\balso\b|\bthen\b|\bphir\b|\bplus\b)\s*""")

    /** The raw pieces between separators (`, ; and also then phir plus`), on the normalized text. */
    fun parts(text: String): List<String> {
        val n = TextNorm.norm(text)
        return SPLIT.split(n).filter { it.isNotBlank() }.ifEmpty { listOf(n) }
    }

    /** Pieces joined back when a piece has no action verb ("every tuesday, thursday and saturday" stays one). */
    fun segments(text: String): List<String> {
        val n = TextNorm.norm(text)
        val segs = mutableListOf<String>()
        for (p in SPLIT.split(n).filter { it.isNotBlank() }) {
            if (segs.isNotEmpty() && !VERB.containsMatchIn(" $p ")) segs[segs.size - 1] = segs.last() + " , " + p else segs += p
        }
        return segs.ifEmpty { listOf(n) }
    }
}
