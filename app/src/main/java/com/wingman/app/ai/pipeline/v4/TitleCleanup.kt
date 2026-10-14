package com.wingman.app.ai.pipeline.v4

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.pipeline.ActionCheck
import com.wingman.app.ai.pipeline.CheckContext
import com.wingman.app.ai.pipeline.CheckLog

/**
 * v4.1 rule T1: the model often keeps the when in the title ("Pay the water bill on Friday"). Code owns
 * due/time/recurrence, so the phrases of the kinds the resolver found in the message are cut from a
 * create's title (and an update's new title):
 *
 * - repeats (when a repeat rule was resolved): "every day", "every Monday and Thursday", "on the 5th of every
 *   month", "every year on 12 August", daily/weekly/monthly/yearly, "har mahine 10 tarikh ko", "roz"…
 * - dates (when a date was resolved): today/tonight/tomorrow/kal/parso, "on/by/before/this/next … <date>",
 *   "14th October", "15/11", "end of month", "in 3 days"; a bare weekday or "the 5th" only at the end. Spelled-out
 *   ordinals count too ("on the fifth", "third November"), but only after "the" or next to a month ("for first aid" stays).
 * - times (when a time was resolved): "at 5", "4:30 pm", "5 baje", "in the morning", "this evening".
 *
 * The result must keep at least two meaningful words; otherwise the original title stays.
 */
object TitleCleanup : ActionCheck {
    private const val WD = """(?:monday|tuesday|wednesday|thursday|friday|saturday|sunday|mon|tue|tues|wed|thu|thur|thurs|fri|sat|sun)"""
    private const val WDS = """(?:mondays|tuesdays|wednesdays|thursdays|fridays|saturdays|sundays)"""
    private const val MON = """(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec|january|february|march|april|june|july|august|september|october|november|december)"""
    /** Spelled-out day ordinals ("fifth", "twenty-first"): the model writes them into titles as the user said them. */
    private const val ORD_WORD = """(?:(?:twenty|thirty)[- ]?(?:first|second|third|fourth|fifth|sixth|seventh|eighth|ninth)|first|second|third|fourth|fifth|sixth|seventh|eighth|ninth|tenth|eleventh|twelfth|thirteenth|fourteenth|fifteenth|sixteenth|seventeenth|eighteenth|nineteenth|twentieth|thirtieth)"""
    private const val ORD = """(?:\d{1,2}(?:st|nd|rd|th)|$ORD_WORD)"""
    private const val DAY_MONTH = """(?:(?:\d{1,2}(?:st|nd|rd|th)?|$ORD_WORD)(?: of)? $MON(?:,? \d{4})?|$MON (?:\d{1,2}(?:st|nd|rd|th)?|$ORD_WORD)(?:,? \d{4})?)"""
    private const val PREP = """(?:on|by|before|till|until|from|for|this|next|coming)"""
    private const val PART = """(?:morning|evening|afternoon|night)"""

    private fun rx(p: String) = Regex(p, RegexOption.IGNORE_CASE)

    private val REPEAT = listOf(
        rx("""\b(?:on )?(?:the )?$ORD (?:of )?(?:every|each) month\b"""),
        rx("""\b(?:every|each) month(?: on)?(?: the)? $ORD\b"""),
        rx("""\b(?:every|each) year(?: on(?: the)? $DAY_MONTH)?\b"""),
        rx("""\b(?:on )?$DAY_MONTH,? every year\b"""),
        rx("""\b(?:every|each) (?:other )?(?:day|week|month|year|weekday|weekend|$PART|$WD(?:s)?(?:(?: ?, ?| and | ?& ?)$WD(?:s)?)*)\b"""),
        rx("""\b(?:every|each) ?day\b"""),
        rx("""\bhar (?:din|roz|hafte|mahine|saal|month|week)(?: (?:ki|ke|ka))?(?: \d{1,2}(?: (?:tarikh|tareekh))?)?(?: ko)?\b"""),
        rx("""\b\d{1,2} (?:tarikh|tareekh)(?: ko)?\b"""),
        rx("""\b(?:on )?$WDS(?:(?: ?, ?| and | ?& ?)$WDS)*\b"""),
        rx("""\b(?:daily|weekly|monthly|yearly|annually|everyday|rozana|roz)\b"""),
    )
    private val DATE = listOf(
        rx("""\b(?:$PREP )?(?:the )?(?:day after tomorrow|today|tonight|tomorrow|tmrw|kal|parso|aaj)\b"""),
        rx("""\b(?:$PREP )?(?:the )?(?:end of (?:the |this |next )?month|month end|next week|next month)\b"""),
        rx("""\b(?:on |by |for )?(?:this|next|coming) weekend\b"""),
        rx("""\b(?:$PREP )?(?:the )?$DAY_MONTH\b"""),
        rx("""\b(?:$PREP )?\d{1,2}/\d{1,2}(?:/\d{2,4})?\b"""),
        rx("""\bin (?:\d+|a|an|one|two|three) (?:days?|weeks?)\b"""),
        rx("""\b$PREP (?:the )?(?:$WD|\d{1,2}(?:st|nd|rd|th))\b"""),
        rx("""\b$PREP the $ORD_WORD\b"""), // "on the fifth", but not "for first aid"
        // A bare weekday or "the 5th" at the end; a bare ordinal word only after "the" ("wait a second" stays).
        rx("""\s(?:the )?(?:$WD|\d{1,2}(?:st|nd|rd|th))\s*$"""),
        rx("""\sthe $ORD_WORD\s*$"""),
    )
    private val TIME = listOf(
        rx("""\b(?:at|@|by) ?\d{1,2}(?:[:.]\d{2})? ?(?:am|pm|a\.m\.|p\.m\.|baje|o'?clock)?(?![\w/])"""),
        rx("""\b\d{1,2}(?:[:.]\d{2})? ?(?:am|pm|a\.m\.|p\.m\.)(?![a-z])"""),
        rx("""\b\d{1,2}(?:[:.]\d{2})? ?(?:baje|o'?clock)\b"""),
        rx("""\b(?:subah|shaam|sham|raat|dopahar) \d{1,2}(?: baje)?\b"""),
        rx("""\b(?:in the|this|every) $PART\b"""),
        rx("""\b(?:at )?(?:noon|midnight)\b"""),
    )
    private val DANGLING_END = rx("""(?:\s+(?:on|at|by|for|from|before|till|until|and|ko|ki|ka|ke|the|of|every|&)|\s*[,;:\-])+\s*$""")
    private val DANGLING_START = rx("""^\s*(?:(?:on|at|by|and|,|-|&)\s+)+""")
    private val SPACES = Regex("""\s{2,}""")
    private val SPACE_COMMA = Regex("""\s+,""")
    private val WORD = Regex("""[A-Za-z]+""")
    private val NOT_MEANINGFUL = setOf("the", "a", "an", "to", "on", "at", "by", "for", "of", "in", "and", "my", "ko", "ki", "ka", "ke")

    override fun check(action: AiAction, ctx: CheckContext, log: CheckLog): AiAction {
        val title = when (action) {
            is AiAction.CreateTask -> action.title
            is AiAction.UpdateTask -> action.changes.title
            else -> null
        } ?: return action
        val clean = clean(title, Resolver.resolve(ctx.text, ctx.now))
        if (clean == title) return action
        log.notes += "title \"$title\" -> \"$clean\" (date words removed)"
        return when (action) {
            is AiAction.CreateTask -> action.copy(title = clean)
            is AiAction.UpdateTask -> action.copy(changes = action.changes.copy(title = clean))
            else -> action
        }
    }

    /** [title] without the phrases of the kinds [r] resolved; [title] itself if fewer than 2 meaningful words would remain. */
    fun clean(title: String, r: Resolver.Resolved): String {
        val patterns = buildList {
            if (r.recurrence != null) addAll(REPEAT)
            if (r.dates.isNotEmpty() || r.past.isNotEmpty() || r.vague != null || r.recurrence != null) addAll(DATE)
            if (r.time != null) addAll(TIME)
        }
        if (patterns.isEmpty()) return title
        var t = title
        for (p in patterns) t = p.replace(t, " ")
        t = SPACE_COMMA.replace(SPACES.replace(t, " "), ",")
        t = DANGLING_START.replace(DANGLING_END.replace(t, ""), "").trim()
        if (t == title.trim()) return title
        val meaningful = WORD.findAll(t).map { it.value.lowercase() }.count { it.length >= 2 && it !in NOT_MEANINGFUL }
        if (meaningful < 2) return title
        if (title.first().isUpperCase() && t.first().isLowerCase()) t = t.replaceFirstChar { it.uppercaseChar() }
        return t
    }
}
