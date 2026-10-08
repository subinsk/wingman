package com.wingman.app.ai.pipeline.v4

/**
 * v4.1 rule W1: spelled-out numbers become digits before the v4 rules read the message, so the frozen
 * grammar sees "on the 5th every month" for "on the fifth every month". Only in date or time context:
 *
 * - ordinals ("fifth", "twelfth", "twenty-first", "thirty first") after on/by/from/till/until/before/after
 *   (+ "the"), or after a bare "the" when a date word follows or nothing does ("rent due the twelfth"), or
 *   before "of <month>" / "<month>" / "(of) every month" / "tarikh". "first thing tomorrow" stays as it is.
 * - Hinglish ordinals before tarikh: pehli/doosri/teesri/chauthi tarikh → 1/2/3/4 tarikh.
 * - cardinals one…twelve (and ek…barah) before baje / o'clock / am / pm, after "at", and after
 *   half past / quarter past / quarter to / saadhe / sawa / paune.
 * - "N o'clock" → "N baje" (same AM/PM rule as a bare hour).
 *
 * The result is lowercased (every rule after it lowercases anyway).
 */
object NumberWords {
    private val ORDINALS = linkedMapOf(
        "first" to 1, "second" to 2, "third" to 3, "fourth" to 4, "fifth" to 5, "sixth" to 6, "seventh" to 7,
        "eighth" to 8, "ninth" to 9, "tenth" to 10, "eleventh" to 11, "twelfth" to 12, "thirteenth" to 13,
        "fourteenth" to 14, "fifteenth" to 15, "sixteenth" to 16, "seventeenth" to 17, "eighteenth" to 18,
        "nineteenth" to 19, "twentieth" to 20, "thirtieth" to 30,
    )
    private val UNITS = listOf("first", "second", "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth")
    private val CARDINALS = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5, "six" to 6, "seven" to 7, "eight" to 8,
        "nine" to 9, "ten" to 10, "eleven" to 11, "twelve" to 12,
        "ek" to 1, "do" to 2, "teen" to 3, "char" to 4, "chaar" to 4, "paanch" to 5, "panch" to 5, "chhe" to 6,
        "chhah" to 6, "saat" to 7, "aath" to 8, "nau" to 9, "das" to 10, "gyarah" to 11, "barah" to 12, "baarah" to 12,
    )
    private val ENGLISH_CARDINALS = CARDINALS.keys.take(12)
    private val HINDI_ORDINALS = mapOf(
        "pehli" to 1, "pahli" to 1, "doosri" to 2, "dusri" to 2, "teesri" to 3, "tisri" to 3, "chauthi" to 4,
    )
    private const val MONTH = """(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*"""

    private val ORDINAL = Regex(
        """\b(?:(twenty|thirty)[- ]?(${UNITS.joinToString("|")})|(${ORDINALS.keys.joinToString("|")}))\b""",
    )
    private val STRONG_BEFORE = Regex("""\b(?:on|by|from|till|until|before|after)(?: the)? $""")
    private val THE_BEFORE = Regex("""\bthe $""")
    private val DATE_AFTER = Regex(
        """^(?: of $MONTH| $MONTH|(?: of)? (?:every|each|this|next|the) month| (?:tarikh|tareekh)\b)""",
    )
    private val DATE_OR_END_AFTER = Regex(
        """^(?:\s*$|\s*[,.;!?]| (?:of|every|each|ko|ka|ki|tak|at|and|se|tarikh|tareekh|$MONTH)\b)""",
    )
    private val HINDI_ORDINAL = Regex("""\b(${HINDI_ORDINALS.keys.joinToString("|")}) (tarikh|tareekh)\b""")
    private val CARDINAL_BEFORE_TIME = Regex(
        """\b(${CARDINALS.keys.joinToString("|")}) ?(baje|bje|o'?clock|am|pm|a\.m\.|p\.m\.)(?![a-z])""",
    )
    private val CARDINAL_AFTER = Regex(
        """\b(at|half past|quarter past|quarter to|saa?dhe|sawa|paune) (${ENGLISH_CARDINALS.joinToString("|")})\b""",
    )
    private val O_CLOCK = Regex("""\b(\d{1,2}) ?o'?clock\b""")

    private fun suffix(n: Int): String = when {
        n % 100 in 11..13 -> "th"
        n % 10 == 1 -> "st"
        n % 10 == 2 -> "nd"
        n % 10 == 3 -> "rd"
        else -> "th"
    }

    private fun ordinalValue(m: MatchResult): Int? {
        val tens = m.groups[1]?.value
        if (tens != null) {
            val n = (if (tens == "twenty") 20 else 30) + UNITS.indexOf(m.groups[2]!!.value) + 1
            return n.takeIf { it <= 31 }
        }
        return ORDINALS[m.groups[3]!!.value]
    }

    fun digitize(text: String): String {
        var t = text.lowercase().replace('’', '\'')
        t = ORDINAL.replace(t) { m ->
            val n = ordinalValue(m) ?: return@replace m.value
            val before = t.substring(0, m.range.first)
            val after = t.substring(m.range.last + 1)
            val dateContext = STRONG_BEFORE.containsMatchIn(before) ||
                (THE_BEFORE.containsMatchIn(before) && DATE_OR_END_AFTER.containsMatchIn(after)) ||
                DATE_AFTER.containsMatchIn(after)
            if (dateContext) "$n${suffix(n)}" else m.value
        }
        t = HINDI_ORDINAL.replace(t) { "${HINDI_ORDINALS.getValue(it.groupValues[1])} ${it.groupValues[2]}" }
        t = CARDINAL_BEFORE_TIME.replace(t) { m ->
            val unit = m.groupValues[2]
            "${CARDINALS.getValue(m.groupValues[1])} ${if (unit.contains("clock")) "baje" else unit}"
        }
        t = CARDINAL_AFTER.replace(t) { "${it.groupValues[1]} ${CARDINALS.getValue(it.groupValues[2])}" }
        t = O_CLOCK.replace(t) { "${it.groupValues[1]} baje" }
        return t
    }
}
