package com.wingman.app.domain.suggest

import com.wingman.app.domain.ALL_DAY_TIME
import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale

// Which notifications and calendar events can become suggestions. Plain Kotlin, unit tested.

/** App starts don't rescan more often than this; the daily worker is the main schedule. */
const val START_SCAN_MIN_GAP_MS = 6 * 60 * 60_000L

/**
 * Whether an app start should run a scan now: a granted source whose last scan is at least [minGapMs] old (or that
 * never ran). Cold starts from a receiver, a geofence or an alarm happen often; they must not rescan the inbox each
 * time. A clock moved back counts as old.
 */
fun shouldScanOnStart(
    now: Long,
    lastSmsScan: Long,
    lastCalendarScan: Long,
    smsGranted: Boolean,
    calendarGranted: Boolean,
    minGapMs: Long = START_SCAN_MIN_GAP_MS,
): Boolean {
    fun due(last: Long) = last <= 0 || now - last !in 0 until minGapMs
    return (smsGranted && due(lastSmsScan)) || (calendarGranted && due(lastCalendarScan))
}

/** Which apps' notifications the listener reads. */
enum class NotificationScope {
    /** Banks, cards, telecom, utilities, insurance and wallets ([SourceApps.DEFAULT]). */
    DEFAULT_APPS,

    /** Every app except messaging, email and social ones ([SourceApps.MESSAGING], or the app says it's social). */
    ALL_EXCEPT_MESSAGING,
}

object SourceApps {
    /**
     * The default allowlist. Package names of the common Indian banking, card, telecom, DTH, utility, insurance and
     * payment apps; a name that isn't installed simply never matches.
     */
    val DEFAULT: Set<String> = setOf(
        // Banks and cards
        "com.snapwork.hdfc", "com.hdfcbank.payzapp", "com.csam.icici.bank.imobile", "com.icicibank.pockets",
        "com.sbi.lotusintouch", "com.sbi.SBIFreedomPlus", "com.sbicard.sbicardmobile", "com.axis.mobile",
        "com.msf.kbank.mobile", "com.kotak811mobilebankingapp.instantsavingsupiscanandpayrecharge",
        "com.bankofbaroda.mconnect", "com.yesbank", "com.indusind.indie", "com.idfcfirstbank.optimus",
        "com.rblbank.mobank", "com.aubank.aubankapp", "com.citi.citimobile", "com.americanexpress.android.acctsvcs.in",
        "com.sc.breeze", "com.hsbc.hsbcindia", "com.fss.unionbank", "com.canarabank.mobility", "com.pnb.pnbone",
        "com.bajajfinserv.app", "in.bajajfinservmarkets.app", "com.onecard.android",
        // Payments and bill pay
        "net.one97.paytm", "com.phonepe.app", "com.google.android.apps.nbu.paisa.user", "in.org.npci.upiapp",
        "com.dreamplug.androidapp", "com.mobikwik_new", "com.freecharge.android", "in.amazon.mShop.android.shopping.pay",
        // Telecom and DTH
        "com.myairtelapp", "com.jio.myjio", "com.mventus.selfcare.activity", "com.bsnl.bsnlselfcare",
        "com.ryzmedia.tatasky", "com.dishtv.dishtvbiz", "com.d2h.d2hcare", "com.sundirect.sdcustomer",
        // Electricity, gas, water
        "com.msedcl.app", "com.tatapower.tatapowerconsumer", "com.adanielectricity.consumer", "com.bses.brpl",
        "com.bescom.mithra", "com.igl.app", "com.mahanagargas.mgl", "com.cesc.consumer",
        // Insurance
        "com.lic.digital", "com.policybazaar.mobile", "com.hdfclife.hdfcclick2", "com.icicilombard.ilt",
        "com.starhealth.customer", "com.acko.android", "com.godigit.digit", "com.maxlife.customer",
        "com.nivabupa.health",
    )

    /** Never read in [NotificationScope.ALL_EXCEPT_MESSAGING]: chats, email and social apps (personal conversations). */
    val MESSAGING: Set<String> = setOf(
        "com.whatsapp", "com.whatsapp.w4b", "org.telegram.messenger", "org.thoughtcrime.securesms",
        "com.facebook.orca", "com.facebook.katana", "com.facebook.lite", "com.instagram.android",
        "com.snapchat.android", "com.twitter.android", "com.google.android.apps.messaging",
        "com.samsung.android.messaging", "com.android.messaging", "com.Slack", "com.microsoft.teams",
        "com.discord", "com.linkedin.android", "com.google.android.gm", "com.microsoft.office.outlook",
        "com.google.android.apps.dynamite", "com.truecaller", "com.google.android.dialer", "com.sharechat.app",
        "in.mohalla.sharechat", "com.reddit.frontpage", "com.google.android.apps.tachyon", "jp.naver.line.android",
        "com.viber.voip", "com.skype.raider", "us.zoom.videomeetings",
    )

    /**
     * Whether [pkg]'s notifications are read. Never Wingman's own ([ownPackage]), never messaging/social apps, and
     * otherwise the [DEFAULT] list, or (in [NotificationScope.ALL_EXCEPT_MESSAGING]) anything that doesn't call itself
     * social ([socialCategory]: ApplicationInfo.CATEGORY_SOCIAL).
     */
    fun allowed(pkg: String, scope: NotificationScope, ownPackage: String, socialCategory: Boolean): Boolean = when {
        pkg == ownPackage || pkg == "android" || pkg.startsWith("com.android.systemui") -> false
        pkg in MESSAGING -> false
        scope == NotificationScope.DEFAULT_APPS -> pkg in DEFAULT
        else -> !socialCategory
    }
}

/** The text of one posted notification, as the listener reads it. */
data class NotificationText(
    val title: String?,
    val text: String?,
    /** BigTextStyle, when there is one (usually the whole message). */
    val bigText: String?,
    /** InboxStyle lines. */
    val lines: List<String> = emptyList(),
)

object NotificationContent {
    /** What Android 15+ puts in place of a notification it thinks has an OTP, for listeners it doesn't trust. */
    const val REDACTED = "Sensitive notification content hidden"

    /** True when the body was hidden by the system (or is empty), so there's nothing to read. */
    fun isRedacted(n: NotificationText): Boolean {
        val body = (n.bigText ?: n.text)?.trim().orEmpty()
        return body.isEmpty() || body.equals(REDACTED, ignoreCase = true) ||
            body.contains("content hidden", ignoreCase = true)
    }

    /**
     * Title and body as one text for the extractor ("Airtel. Your bill of Rs 499 is due on 18-Oct"): the big text
     * if there is one (it holds the whole message), else the text and inbox lines. Null when redacted or empty.
     */
    fun combined(n: NotificationText): String? {
        if (isRedacted(n)) return null
        val body = n.bigText?.takeIf { it.isNotBlank() }
            ?: listOfNotNull(n.text).plus(n.lines).filter { it.isNotBlank() }.joinToString(". ")
        val title = n.title?.trim()?.takeIf { it.isNotEmpty() && !body.startsWith(it) }
        val text = listOfNotNull(title, body.trim()).joinToString(". ")
        return text.takeIf { it.isNotBlank() }?.take(MAX_TEXT)
    }

    private const val MAX_TEXT = 2_000
}

/** One calendar event instance, as `CalendarContract.Instances` gives it. Times are UTC millis. */
data class CalendarEvent(
    val eventId: Long,
    val title: String?,
    val begin: Long,
    val end: Long,
    val allDay: Boolean,
    val location: String? = null,
    val calendarName: String? = null,
    /** The calendar's owner account: holiday and birthday calendars have tell-tale ones. */
    val ownerAccount: String? = null,
    /** The event's repeat rule (RRULE); routine repeating events aren't suggested. */
    val rrule: String? = null,
    /** `Events.STATUS`: 2 = cancelled. */
    val status: Int? = null,
    /** `Events.SELF_ATTENDEE_STATUS`: 2 = declined. */
    val selfAttendeeStatus: Int? = null,
)

object CalendarSuggestions {

    /** The suggestion key: one per event instance (a moved event is a new instance). */
    fun sourceKey(event: CalendarEvent): String = "cal:${event.eventId}:${event.begin}"

    /**
     * The candidate for an upcoming event, or null for noise: no title, cancelled or declined, already started, a
     * repeating event (stand-ups, classes: the calendar already reminds you), holiday and birthday calendars, and
     * all-day events longer than a day (trips, leave). All-day events are due at 09:00 local on their day (their
     * times are UTC midnight).
     */
    fun candidate(event: CalendarEvent, now: Instant, zone: ZoneId): Candidate? {
        val title = event.title?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (event.status == STATUS_CANCELED || event.selfAttendeeStatus == ATTENDEE_DECLINED) return null
        if (!event.rrule.isNullOrBlank()) return null
        if (isHolidayOrBirthdays(event)) return null
        val dueAt: Long
        if (event.allDay) {
            if (event.end - event.begin > DAY_MS) return null
            val date = Instant.ofEpochMilli(event.begin).atZone(ZoneOffset.UTC).toLocalDate()
            if (date.isBefore(now.atZone(zone).toLocalDate())) return null
            dueAt = date.atTime(ALL_DAY_TIME).atZone(zone).toInstant().toEpochMilli()
        } else {
            if (event.begin < now.toEpochMilli()) return null
            dueAt = event.begin
        }
        val (kind, category) = classify(title + " " + event.location.orEmpty())
        return Candidate(
            title = title.take(MAX_TITLE),
            kind = kind,
            category = category,
            dueAt = dueAt,
            allDay = event.allDay,
        )
    }

    private fun isHolidayOrBirthdays(event: CalendarEvent): Boolean {
        val owner = event.ownerAccount.orEmpty().lowercase(Locale.ROOT)
        val name = event.calendarName.orEmpty().lowercase(Locale.ROOT)
        return owner.endsWith("#holiday@group.v.calendar.google.com") ||
            owner.endsWith("#contacts@group.v.calendar.google.com") ||
            "holiday" in name || "birthday" in name || "festival" in name
    }

    private val HEALTH = Regex(
        "\\b(doctor|dr\\.?|dentist|dental|clinic|hospital|check-?up|vaccin\\w*|physio\\w*|therapy|lab test|blood test|scan|mri|x-?ray|eye test|pharmacy|medicine)\\b",
    )
    private val WORK = Regex(
        "\\b(meeting|stand-?up|sync|interview|review|1:1|one on one|demo|presentation|sprint|client|office|call with|workshop|offsite)\\b",
    )
    private val BILLS = Regex("\\b(bill|pay|payment|emi|rent|premium|recharge|due)\\b")
    private val DOCUMENTS = Regex("\\b(passport|visa|rto|licen[cs]e|aadhaar|pan card|registration|notary|documents?)\\b")

    /** Kind is always TASK for an event (it's something to attend); the category comes from keywords. */
    fun classify(text: String): Pair<TaskKind, Category> {
        val t = text.lowercase(Locale.ROOT)
        val category = when {
            HEALTH.containsMatchIn(t) -> Category.HEALTH
            DOCUMENTS.containsMatchIn(t) -> Category.DOCUMENTS
            BILLS.containsMatchIn(t) -> Category.BILLS
            WORK.containsMatchIn(t) -> Category.WORK
            else -> Category.PERSONAL
        }
        return TaskKind.TASK to category
    }

    private const val STATUS_CANCELED = 2
    private const val ATTENDEE_DECLINED = 2
    private const val DAY_MS = 24 * 60 * 60_000L
    private const val MAX_TITLE = 80

    /** How far ahead the calendar is scanned. */
    const val SCAN_DAYS = 14
}
