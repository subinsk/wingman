package com.wingman.app.domain.suggest

import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.dueAtMillis
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

// Deterministic rules that turn an Indian SMS or app notification into a task candidate: bills, card statements,
// EMIs, premiums, plan and subscription expiries, document expiries, appointments and "Reminder:" messages.
// Precision over recall: anything unsure is null. Rules run in order; the first that decides wins.

private val I = setOf(RegexOption.IGNORE_CASE)

/** An explicit-year date this far back is an old message (or a statement date), not a due date. */
private const val MAX_DAYS_PAST = 30L

/** A due date this far ahead is a typo or not a due date. */
private const val MAX_DAYS_AHEAD = 400L

/** Reminder titles longer than this are probably a whole message, not a title. */
private const val MAX_REMINDER_TITLE = 60

private val BILL_WORD = Regex(
    """\bbills?\b|\bdues\b|\bamount\s+(?:due|payable)\b|\bdue\s+amount\b|\bpayment\s+(?:is\s+)?due\b|\boutstanding\b""",
    I,
)
private val DUE_WORD = Regex("""\bdue\b|\bpayable\b""", I)

/** "premium due", "bill is due", "payment is due": a due with no date that still means "pay this". */
private val STRONG_UNDATED = Regex(
    """\b(?:premium|bill|payment|emi|instal+ment|dues)\s+(?:amount\s+)?(?:is\s+|are\s+|has\s+become\s+)?(?:now\s+)?due\b""",
    I,
)

private val CARD = Regex(
    """\bcredit\s*card\b|\bcard\s+(?:no\.?\s*)?(?:ending|xx|x{2,}|\*{2,})|\bsbi\s*card\b|\bamex\b|\bamerican\s+express\b|\bone\s?card\b""",
    I,
)
private val CARD_DUE = Regex("""\bdue\b|\bpayable\b|\bstatement\b""", I)

/** "Pay via credit card/UPI": a way to pay something else, not a card bill. */
private val PAY_METHOD = Regex("""\b(?:via|using|through|by|with)\s+(?:your\s+|any\s+)?(?:\w+\s+)?(?:credit|debit)\s*cards?\b""", I)

private val EMI = Regex("""\bemis?\b|\binstal+ments?\b""", I)
private val LOAN_TYPE = Regex(
    """\b(home|housing|car|auto|vehicle|personal|two[- ]wheeler|bike|gold|education|consumer\s+durable|business)\s+loan\b""",
    I,
)

private val INSURANCE = Regex("""\binsurance\b|\bmediclaim\b""", I)
private val PREMIUM = Regex("""\bpremium\b""", I)
private val POLICY = Regex("""\bpolicy\b""", I)
private val RENEWISH = Regex("""\brenew|\bexpir|\blaps|\bvalid""", I)
private val INSURANCE_TYPES = listOf(
    "car" to Regex("""\b(?:car|private\s+car|four[- ]wheeler)\b""", I),
    "bike" to Regex("""\b(?:bike|two[- ]wheeler|2[- ]?wheeler|scooter)\b""", I),
    "motor" to Regex("""\b(?:motor|vehicle)\b""", I),
    "term" to Regex("""\bterm\b""", I),
    "health" to Regex("""\b(?:health|mediclaim|medical)\b""", I),
    "travel" to Regex("""\btravel\b""", I),
    "home" to Regex("""\bhome\s+insurance\b""", I),
    "life" to Regex("""\blife\b""", I),
)

private val DOCUMENTS = listOf(
    "Renew PUC certificate" to Regex("""\bpuc(?:c)?\b|\bpollution\s+(?:under\s+control|certificate)\b""", I),
    "Renew driving licence" to Regex("""\bdriving\s+licen[cs]e\b""", I),
    "Renew vehicle registration" to Regex("""\bregistration\s+certificate\b|\bvehicle\s+registration\b|\bRC\b""", I),
    "Renew fitness certificate" to Regex("""\bfitness\s+certificate\b""", I),
    "Renew passport" to Regex("""\bpassport\b""", I),
    "Update FASTag KYC" to Regex("""\bfastag\b[^.]{0,40}\bkyc\b|\bkyc\b[^.]{0,40}\bfastag\b""", I),
)
/** "DL" in capitals, as RTO messages write it ("Your DL no. KA01… expires on…"). */
private val DL_UPPER = Regex("""\bDL\b""")

private val PLAN_WORD = Regex("""\b(?:plan|pack|validity|recharge|package|services?|connection)\b""", I)
private val RECHARGE_WORD = Regex("""\brecharge\b""", I)
private val PLAN_ONLY = Regex("""\b(?:plan|pack|validity)\b""", I)
private val SUBSCRIPTION_WORD = Regex("""\b(subscription|membership)\b""", I)

private val APPOINTMENT = Regex(
    """\bappointments?\b|\bappt\b|\bconsultation\b|\b(?:sample|home)\s+collection\b|\bvaccinations?\b|\bvaccine\b|""" +
        """\b(?:car|bike|vehicle|two[- ]wheeler|scooter)\b[^.]{0,30}\bservic(?:e|ing)\b|\bservic(?:e|ing)\b[^.]{0,20}\b(?:scheduled|booked|due)\b|""" +
        """\bdue\s+for\s+servic(?:e|ing)\b|\bcheck-?up\b|\bhealth\s+check\b|\b(?:driving|dl)\s+test\b|""" +
        """\b(?:test|scan|visit)\s+(?:is\s+)?(?:scheduled|booked|confirmed)\b""",
    I,
)
private val CANCELLED = Regex("""\bcancel+(?:ed|lation)?\b|\bmissed\b|\bno[- ]show\b""", I)

/** "Slots are available on 14 Oct, book on CoWIN": an invitation to book, not a booking. */
private val NOT_BOOKED = Regex(
    """\bslots?\s+(?:is\s+|are\s+)?(?:now\s+)?(?:available|open)\b|\bavailable\s+slots?\b|\bis\s+available\s+on\b|""" +
        """\bbook\s+(?:a|an|your)\s+(?:slot|appointment)\b|\bbook\s+on\b""",
    I,
)

private val SERVICE_DUE = Regex("""\bdue\s+for\s+(?:its\s+|a\s+|the\s+)?(?:\w+\s+)?servic(?:e|ing)\b""", I)

/** "renews on 30 Oct", "will be auto-renewed": the provider renews it; nothing to do. */
private val AUTO_RENEW = Regex("""\bauto[- ]?renew|\brenews\b|\bwill\s+(?:be\s+)?(?:auto[- ]?)?renew(?:ed)?\b""", I)
private val HEALTH = Regex(
    """\bdr\.?\s|\bdoctor\b|\bclinic\b|\bhospitals?\b|\bdental\b|\bdentist\b|\blab\b|\blabs\b|\bdiagnostics?\b|""" +
        """\bsample\s+collection\b|\bpath\s*lab|\bvaccin|\bhealth\b|\bmedical\b|\bphysio|\bscan\b|\bblood\s+test\b|\bopd\b""",
    I,
)
private val DOCTOR = Regex("""\bDr\.?\s*([A-Z][A-Za-z]+(?:\s+[A-Z][A-Za-z]+){0,2})""")
private val PLACE = Regex(
    """\bat\s+((?:[A-Z][\w&'.-]*\s+){0,3}(?:Clinic|Hospitals?|Diagnostics|Centre|Center|Labs?|Healthcare|Medical\s+Centre))\b""",
)
/** "Technician visit is scheduled …" → "Technician visit". */
private val VISITOR = Regex("""\b(technician|engineer|executive|agent|plumber|electrician|inspection)\s+visit\b""", I)
private val VEHICLE = Regex("""\b(car|bike|vehicle|two[- ]wheeler|scooter)\b""", I)

private val REMINDER = Regex("""\breminder\s*[:\-]\s*""", I)
private val SENTENCE_END = Regex("""[.!?](?:\s|$)""")
private val TITLE_TAIL = Regex("""(?:[\s,:;\-]+|\b(?:on|at|for|is|are|by|due|scheduled|dated|date|from|will\s+be|has\s+been)\b)+$""", I)
private val TITLE_HEAD = Regex("""^(?:your|the|a|an)\s+""", I)

/** Turns message text into a [Candidate]; see [extract]. */
object SuggestionExtractor {

    /**
     * [text]: notification title + body joined with ". " (or an SMS body). [receivedAt]: when the message arrived; all
     * relative dates ("today", "tomorrow", "in 3 days", a date without a year) are relative to it, in [zone].
     * [trustedSender]: an SMS from a business sender id (or a notification from an allow-listed bank/telecom/utility
     * app). When false (a personal phone number), only the strongest bill patterns count (a known provider or an
     * amount, AND an anchored due date); appointments/reminders/document expiries are never taken from untrusted senders.
     */
    fun extract(text: String, receivedAt: Instant, zone: ZoneId, trustedSender: Boolean = true): Candidate? {
        val s = normalize(text)
        if (s.isEmpty()) return null
        if (Filters.isOtp(s) || Filters.isPromo(s) || Filters.isPastTransaction(s) || Filters.isDelivery(s)) return null
        val msg = Message(s, receivedAt.atZone(zone).toLocalDate(), zone, trustedSender)
        for (rule in RULES) {
            when (val outcome = rule(msg)) {
                null -> continue
                Outcome.Reject -> return null
                is Outcome.Found -> return outcome.candidate
            }
        }
        return null
    }

    private val RULES: List<(Message) -> Outcome?> = listOf(
        ::creditCard, ::emi, ::insurance, ::document, ::recharge, ::subscription, ::bill, ::appointment, ::reminder,
    )

    private fun normalize(text: String): String = text
        .replace('–', '-').replace('—', '-').replace('−', '-')
        .replace('‘', '\'').replace('’', '\'')
        .replace(Regex("""[\s   ]+"""), " ")
        .trim()

    // ---- Rules -------------------------------------------------------------------------------------------------

    /** Card statements: "HDFC Bank Credit Card XX1234 statement: Total due Rs 12,345.00 … payment due by 05 Nov". */
    private fun creditCard(m: Message): Outcome? {
        if (!CARD.containsMatchIn(PAY_METHOD.replace(m.text, " ")) || !CARD_DUE.containsMatchIn(m.text)) return null
        val bank = BANKS.findIn(m.text)?.name
        val title = if (bank != null) "Pay $bank credit card bill" else "Pay credit card bill"
        return m.payment(title, provider = bank != null, amount = Amounts.due(m.text))
    }

    /** "EMI of Rs 4,500 for loan a/c XX123 is due on 05-11-2026"; "… will be debited on 05-Nov". */
    private fun emi(m: Message): Outcome? {
        if (!EMI.containsMatchIn(m.text)) return null
        val lender = LENDERS.findIn(m.text)?.name
        val bank = BANKS.findIn(m.text)?.name
        val loanType = LOAN_TYPE.find(m.text)?.groupValues?.get(1)?.lowercase()?.replace(Regex("""\s+"""), " ")
        val loan = loanType?.let { "$it loan" } ?: "loan"
        val title = when {
            lender != null -> "Pay $lender EMI"
            bank != null -> "Pay $bank $loan EMI"
            else -> "Pay $loan EMI"
        }
        return m.payment(title, provider = lender != null || bank != null, amount = Amounts.due(m.text))
    }

    /** Premiums ("LIC premium of Rs 12,000 is due on 28/10/2026") and renewals ("car insurance expires on 12-Nov"). */
    private fun insurance(m: Message): Outcome? {
        val insurer = INSURERS.findIn(m.text)?.name
        val premium = PREMIUM.containsMatchIn(m.text) && SUBSCRIPTIONS.findIn(m.text) == null
        val insuranceWord = INSURANCE.containsMatchIn(m.text)
        if (insurer == null && !insuranceWord && !(premium && POLICY.containsMatchIn(m.text))) return null
        val type = INSURANCE_TYPES.firstOrNull { it.second.containsMatchIn(m.text) }?.first
        val amount = Amounts.due(m.text)

        if (premium && !RENEWISH.containsMatchIn(m.text)) {
            val title = when {
                insurer != null -> "Pay $insurer premium"
                type != null -> "Pay $type insurance premium"
                else -> "Pay insurance premium"
            }
            return m.payment(title, provider = insurer != null, amount = amount)
        }
        if (!m.trusted) return Outcome.Reject
        val title = when {
            type != null -> "Renew $type insurance"
            insurer != null -> "Renew $insurer policy"
            else -> "Renew insurance"
        }
        val due = m.anchored(EXPIRY_ANCHOR, PAY_ANCHOR) ?: return Outcome.Reject
        return m.found(title, TaskKind.BILL, Category.BILLS, due, amount)
    }

    /** PUC, licence, RC, passport, FASTag KYC: "Your PUC is valid upto 12-11-2026". Trusted senders only. */
    private fun document(m: Message): Outcome? {
        if (!m.trusted) return null
        val title = DOCUMENTS.firstOrNull { it.second.containsMatchIn(m.text) }?.first
            ?: if (DL_UPPER.containsMatchIn(m.text)) "Renew driving licence" else return null
        // No end date: maybe an appointment about the document (a passport appointment), so let later rules look.
        val due = m.anchored(EXPIRY_ANCHOR, PAY_ANCHOR) ?: return null
        return m.found(title, TaskKind.EXPIRY, Category.DOCUMENTS, due, amount = null)
    }

    /** Prepaid mobile, DTH and broadband plans: "Your Jio plan expires on 20-Oct-2026. Recharge now". */
    private fun recharge(m: Message): Outcome? {
        if (!m.trusted || BILL_WORD.containsMatchIn(m.text)) return null
        val brand = (DTH.findIn(m.text) ?: BROADBAND.findIn(m.text) ?: TELECOM.findIn(m.text))?.name
        val planWord = PLAN_WORD.containsMatchIn(m.text)
        val isPlan = if (brand != null) planWord else RECHARGE_WORD.containsMatchIn(m.text) && PLAN_ONLY.containsMatchIn(m.text)
        if (!isPlan) return null
        if (brand == null && SUBSCRIPTION_WORD.containsMatchIn(m.text)) return null // "Renew subscription" instead
        val due = m.anchored(EXPIRY_ANCHOR, PAY_ANCHOR) ?: return null
        val title = if (brand != null) "Recharge $brand" else "Recharge plan"
        // A price in a plan message is nearly always a pitch ("Recharge with Rs 299"); only a due amount counts.
        return m.found(title, TaskKind.BILL, Category.BILLS, due, Amounts.due(m.text, strict = true))
    }

    /** "Your Netflix subscription ends on 30 Oct" → "Renew Netflix". Trusted senders only. */
    private fun subscription(m: Message): Outcome? {
        if (!m.trusted) return null
        val brand = SUBSCRIPTIONS.findIn(m.text)?.name
        val word = SUBSCRIPTION_WORD.find(m.text)?.value?.lowercase()
        if (brand == null && word == null) return null
        val due = m.anchored(EXPIRY_ANCHOR, PAY_ANCHOR)
            ?: return if (AUTO_RENEW.containsMatchIn(m.text)) Outcome.Reject else null
        val title = if (brand != null) "Renew $brand" else "Renew $word"
        return m.found(title, TaskKind.BILL, Category.BILLS, due, Amounts.due(m.text, strict = true))
    }

    /** Utility, telecom postpaid, broadband and gas bills: "Your Airtel bill of Rs 499 is due on 18-Oct". */
    private fun bill(m: Message): Outcome? {
        val t = m.text
        val broadband = BROADBAND.findIn(t)
        val dth = DTH.findIn(t)
        val telecom = TELECOM.findIn(t)
        val (title, named) = when {
            broadband != null -> "Pay broadband bill" to true
            dth != null -> "Pay ${dth.name} bill" to true
            ELECTRICITY.containsMatchIn(t) -> "Pay electricity bill" to true
            GAS.containsMatchIn(t) -> "Pay gas bill" to true
            WATER.containsMatchIn(t) -> "Pay water bill" to true
            BROADBAND_WORDS.containsMatchIn(t) -> "Pay broadband bill" to false
            telecom != null -> "Pay ${telecom.name} bill" to true
            Regex("""\bmaintenance\b""", I).containsMatchIn(t) -> "Pay maintenance bill" to false
            Regex("""\bpostpaid\b|\bmobile\s+bill\b""", I).containsMatchIn(t) -> "Pay mobile bill" to false
            else -> "Pay bill" to false
        }
        val billish = BILL_WORD.containsMatchIn(t) || (named && DUE_WORD.containsMatchIn(t))
        if (!billish) return null
        // A generic "electricity bill" from a person is not a known provider; a board's name is.
        val provider = broadband != null || dth != null || telecom != null ||
            (ELECTRICITY.find(t)?.value?.lowercase()?.let { it != "electricity" && !it.endsWith(" bill") } ?: false) ||
            (GAS.find(t)?.value?.lowercase()?.let { !it.endsWith(" bill") } ?: false)
        return m.payment(title, provider = provider, amount = Amounts.due(t))
    }

    /** "Your appointment with Dr. Sharma … is confirmed for 14 Oct 2026 at 10:30 AM". Trusted senders only. */
    private fun appointment(m: Message): Outcome? {
        if (!m.trusted || !APPOINTMENT.containsMatchIn(m.text)) return null
        if (CANCELLED.containsMatchIn(m.text)) return Outcome.Reject
        // "Book a slot" is a pitch, except after "due for service" where booking it is the task.
        if (NOT_BOOKED.containsMatchIn(m.text) && !SERVICE_DUE.containsMatchIn(m.text)) return Outcome.Reject
        val due = m.anchored(EVENT_ANCHOR, PAY_ANCHOR) ?: return null
        val health = HEALTH.containsMatchIn(m.text) || HEALTH_PROVIDERS.findIn(m.text) != null
        val title = appointmentTitle(m.text)
        return m.found(title, TaskKind.TASK, if (health) Category.HEALTH else Category.PERSONAL, due, amount = null)
    }

    private fun appointmentTitle(t: String): String {
        val lab = HEALTH_PROVIDERS.findIn(t)?.name
        val doctor = DOCTOR.findAll(t).firstOrNull { !Regex("""(?i)^lal\b""").containsMatchIn(it.groupValues[1]) }
            ?.groupValues?.get(1)
            ?.split(' ')
            ?.takeWhile { it !in setOf("At", "On", "Is", "For", "In") }
            ?.joinToString(" ")
        val vehicle = VEHICLE.find(t)?.value?.lowercase()?.replace(Regex("""\s+"""), " ")
        return when {
            Regex("""\b(?:sample|home)\s+collection\b""", I).containsMatchIn(t) ->
                if (lab != null) "$lab sample collection" else "Sample collection"
            !doctor.isNullOrEmpty() -> "Appointment with Dr. $doctor"
            Regex("""\bvaccin""", I).containsMatchIn(t) -> "Vaccination"
            vehicle != null && Regex("""\bservic(?:e|ing)\b""", I).containsMatchIn(t) ->
                vehicle.replaceFirstChar { it.uppercase() } + " service"
            Regex("""\bpassport\b""", I).containsMatchIn(t) -> "Passport appointment"
            Regex("""\b(?:driving|dl)\s+test\b""", I).containsMatchIn(t) -> "Driving test"
            Regex("""\bdental\b|\bdentist\b""", I).containsMatchIn(t) -> "Dental appointment"
            Regex("""\bcheck-?up\b|\bhealth\s+check\b""", I).containsMatchIn(t) -> "Health checkup"
            VISITOR.find(t) != null -> VISITOR.find(t)!!.groupValues[1].lowercase().replaceFirstChar { it.uppercase() } + " visit"
            PLACE.find(t) != null -> "Appointment at ${PLACE.find(t)!!.groupValues[1].trim()}"
            lab != null -> "$lab appointment"
            else -> "Appointment"
        }
    }

    /** "Reminder: PTM at school on 15 Oct at 11 AM" → "PTM at school". Trusted senders only. */
    private fun reminder(m: Message): Outcome? {
        if (!m.trusted) return null
        val r = REMINDER.find(m.text) ?: return null
        val from = r.range.last + 1
        val sentenceEnd = SENTENCE_END.find(m.text, from)?.range?.first ?: m.text.length
        // The date: the first one in the reminder's sentence, or else one anchored later ("Last date 15 Oct").
        val inSentence = m.dates.firstOrNull { it.start >= from && it.start < sentenceEnd }
        val hit = inSentence
            ?: anchoredDate(m.text.substring(from), m.dates.filter { it.start >= from }.map {
                it.copy(start = it.start - from, end = it.end - from)
            }, EVENT_ANCHOR, PAY_ANCHOR, EXPIRY_ANCHOR)?.hit?.let { h -> h.copy(start = h.start + from, end = h.end + from) }
            ?: return null
        var cut = minOf(sentenceEnd, hit.start)
        TimeFinder.startBefore(m.text, hit)?.let { if (it >= from) cut = minOf(cut, it) }
        val title = m.text.substring(from, cut)
            .replace(TITLE_TAIL, "")
            .replace(TITLE_HEAD, "")
            .trim()
            .replace(TITLE_TAIL, "")
            .trim()
        if (title.isEmpty() || title.length > MAX_REMINDER_TITLE || title.none { it.isLetter() }) return Outcome.Reject
        val health = HEALTH.containsMatchIn(title)
        return m.found(
            title.replaceFirstChar { it.uppercase() },
            TaskKind.TASK,
            if (health) Category.HEALTH else Category.PERSONAL,
            hit,
            amount = null,
        )
    }

    // ---- Plumbing ----------------------------------------------------------------------------------------------

    private sealed interface Outcome {
        data class Found(val candidate: Candidate) : Outcome

        /** This rule recognized the message and it is not a task: stop, don't let a later rule guess. */
        data object Reject : Outcome
    }

    private class Message(val text: String, val today: LocalDate, val zone: ZoneId, val trusted: Boolean) {
        val dates: List<DateHit> by lazy { DateFinder.find(text, today) }

        fun anchored(vararg anchors: Regex): DateHit? = anchoredDate(text, dates, *anchors)?.hit

        /**
         * A bill-like candidate (BILL/BILLS) due on a [PAY_ANCHOR] date. Undated only for a trusted sender's
         * explicit "premium due"/"bill is due". An untrusted sender needs a [provider] or an [amount] and a date.
         */
        fun payment(title: String, provider: Boolean, amount: String?): Outcome {
            val due = anchored(PAY_ANCHOR)
            if (!trusted && (due == null || (!provider && amount == null))) return Outcome.Reject
            if (due == null) {
                return if (STRONG_UNDATED.containsMatchIn(text)) {
                    Outcome.Found(Candidate(title, TaskKind.BILL, Category.BILLS, dueAt = null, allDay = false, amount = amount))
                } else {
                    Outcome.Reject
                }
            }
            return found(title, TaskKind.BILL, Category.BILLS, due, amount)
        }

        /** The candidate due on [hit] (with the time written next to it, if any), or Reject if the date is implausible. */
        fun found(title: String, kind: TaskKind, category: Category, hit: DateHit, amount: String?): Outcome {
            if (hit.explicitYear && hit.date.isBefore(today.minusDays(MAX_DAYS_PAST))) return Outcome.Reject
            if (hit.date.isAfter(today.plusDays(MAX_DAYS_AHEAD))) return Outcome.Reject
            val time = TimeFinder.near(text, hit)
            return Outcome.Found(
                Candidate(
                    title = title,
                    kind = kind,
                    category = category,
                    dueAt = dueAtMillis(hit.date, time, zone),
                    allDay = time == null,
                    amount = amount,
                ),
            )
        }
    }
}
