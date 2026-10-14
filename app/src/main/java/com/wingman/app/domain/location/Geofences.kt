package com.wingman.app.domain.location

import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskStatus
import com.wingman.app.domain.hasLocation
import java.util.Locale

// Location reminders (v3): which tasks get a geofence, what to (re-)register, when a transition notifies, and what
// it says. Plain Kotlin, unit tested; location/GeofenceManager talks to Play services.

/** Play services allows 100 geofences per app; the rest wait until a nearer-due one is done. */
const val MAX_GEOFENCES = 100

/** Below this the fence is unreliable (Wi-Fi accuracy is 20–50 m); Google recommends 100–150 m at least. */
const val MIN_RADIUS_METERS = 100
const val DEFAULT_RADIUS_METERS = 150
const val MAX_RADIUS_METERS = 5_000

/** One geofence to register. The request id is [requestId] ("task:12"). */
data class FenceSpec(val taskId: Long, val lat: Double, val lng: Double, val radiusMeters: Int, val trigger: LocationTrigger) {
    val requestId: String get() = requestIdFor(taskId)

    /** Everything Play services is told; a change means re-adding. */
    val signature: String get() = "%.6f,%.6f,%d,%s".format(Locale.ROOT, lat, lng, radiusMeters, trigger.name)

    companion object {
        fun requestIdFor(taskId: Long) = "task:$taskId"

        fun taskIdOf(requestId: String): Long? = requestId.removePrefix("task:").takeIf { requestId.startsWith("task:") }?.toLongOrNull()
    }
}

/** The task's fence (radius clamped to [MIN_RADIUS_METERS]..[MAX_RADIUS_METERS]), or null if it has none or is closed. */
fun Task.fence(): FenceSpec? {
    if (!hasLocation || (status != TaskStatus.ACTIVE && status != TaskStatus.SNOOZED)) return null
    if (!validCoordinates(lat!!, lng!!)) return null
    return FenceSpec(id, lat, lng, radiusMeters!!.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS), locationTrigger!!)
}

/**
 * The fences to register, at most [limit]: open tasks with a place, the nearest due first (a snooze still pending at
 * [now] counts as the due time), then undated ones, most recently changed first. Ties by id.
 */
fun selectFences(tasks: List<Task>, now: Long, limit: Int = MAX_GEOFENCES): List<FenceSpec> =
    tasks.mapNotNull { task -> task.fence()?.let { Triple(task, it, task.fenceDue(now)) } }
        .sortedWith(
            compareBy<Triple<Task, FenceSpec, Long?>> { it.third == null }
                .thenBy { it.third ?: Long.MAX_VALUE }
                .thenByDescending { if (it.third == null) it.first.updatedAt else 0L }
                .thenBy { it.first.id },
        )
        .take(limit)
        .map { it.second }

/** The snooze time while it's still ahead; an elapsed snooze doesn't count (an undated task is undated again). */
fun Task.fenceDue(now: Long): Long? {
    val snooze = snoozedUntil
    return if (status == TaskStatus.SNOOZED && snooze != null && snooze > now) snooze else dueAt
}

/** What a sync does: fences to add (new or changed; adding replaces one with the same id) and ids to remove. */
data class FenceSync(val add: List<FenceSpec>, val remove: List<String>) {
    val isEmpty: Boolean get() = add.isEmpty() && remove.isEmpty()
}

/** From what should be registered and what is ([registered]: request id → signature). */
fun planFenceSync(desired: List<FenceSpec>, registered: Map<String, String>): FenceSync {
    val wanted = desired.associateBy { it.requestId }
    return FenceSync(
        add = desired.filter { registered[it.requestId] != it.signature },
        remove = registered.keys.filter { it !in wanted }.sorted(),
    )
}

fun validCoordinates(lat: Double, lng: Double): Boolean =
    !lat.isNaN() && !lng.isNaN() && lat in -90.0..90.0 && lng in -180.0..180.0 && !(lat == 0.0 && lng == 0.0)

/**
 * Coordinates typed by hand: "12.9716, 77.5946", "12.9716 77.5946", "12.9716° N, 77.5946° E", a Google Maps
 * "@12.9716,77.5946,17z" or "geo:12.97,77.59" link. S and W make the number negative. Null if it isn't two valid
 * numbers.
 */
fun parseCoordinates(text: String): Pair<Double, Double>? {
    val t = text.trim().uppercase(Locale.ROOT)
    val m = Regex("(-?\\d{1,3}(?:\\.\\d+)?)\\s*°?\\s*([NS])?\\s*[, ]\\s*(-?\\d{1,3}(?:\\.\\d+)?)\\s*°?\\s*([EW])?").find(t)
        ?: return null
    var lat = m.groupValues[1].toDoubleOrNull() ?: return null
    var lng = m.groupValues[3].toDoubleOrNull() ?: return null
    if (m.groupValues[2] == "S") lat = -kotlin.math.abs(lat)
    if (m.groupValues[4] == "W") lng = -kotlin.math.abs(lng)
    return if (validCoordinates(lat, lng)) lat to lng else null
}

/** A fence that just fired again within this is GPS jitter (in, out, in), not a new visit. */
const val FENCE_COOLDOWN_MS = 30 * 60_000L

/**
 * Whether a transition ([trigger] that happened at [now]) should show the task's location reminder: the task is open,
 * has that trigger, isn't snoozed into the future, and didn't fire in the last [FENCE_COOLDOWN_MS] ([lastFiredAt]).
 */
fun shouldNotifyFence(task: Task?, trigger: LocationTrigger, now: Long, lastFiredAt: Long?): Boolean {
    if (task == null || task.fence() == null || task.locationTrigger != trigger) return false
    if (task.status == TaskStatus.SNOOZED && (task.snoozedUntil ?: 0L) > now) return false
    return lastFiredAt == null || now - lastFiredAt !in 0 until FENCE_COOLDOWN_MS
}

/** A location reminder's text: "You're at DMart" / "Buy milk. Tick it off while you're there." */
data class LocationCopy(val title: String, val body: String)

fun locationReminderCopy(task: Task, trigger: LocationTrigger): LocationCopy {
    val place = task.locationLabel?.trim()?.takeIf { it.isNotEmpty() }
    return when (trigger) {
        LocationTrigger.ARRIVE -> LocationCopy(
            title = place?.let { "You're at $it" } ?: "You're there",
            body = "${task.title}. Tick it off while you're there.",
        )
        LocationTrigger.LEAVE -> LocationCopy(
            title = place?.let { "Leaving $it?" } ?: "Heading out?",
            body = "${task.title}. Before you go too far!",
        )
    }
}

/**
 * Whether a task write needs a geofence sync. [saved] is the task as saved, or null for a delete (or "everything
 * changed"): a delete always syncs, even when the registered set doesn't list the task yet, because an Undo right
 * after an add can run before the add's own sync registered the fence. A saved task matters when it has a place, or
 * had one ([registeredIds] still lists its fence). Decided under the sync lock, so it sees the sync before it.
 */
fun fenceChangeMatters(saved: Task?, registeredIds: Set<String>): Boolean =
    saved == null || saved.hasLocation || FenceSpec.requestIdFor(saved.id) in registeredIds

/**
 * Process start: force a full re-add (remove everything by PendingIntent, add the set again) only when the fences may
 * have been wiped ([sentinelGone]: our PendingIntent is gone, as after a reboot or force-stop) **and** Wingman thinks
 * some are registered ([knownRegistered]); otherwise a plain sync adds whatever is missing. Cold starts from alarms,
 * receivers and notification buttons are frequent and mustn't re-add every fence each time.
 */
fun forceFenceSyncOnStart(sentinelGone: Boolean, knownRegistered: Boolean): Boolean = sentinelGone && knownRegistered

/**
 * Whether a location ping (a fence that fired and was shown at [now]) writes to the task. Only an elapsed snooze is
 * ended (the task goes back to ACTIVE). Otherwise nothing is written: the ping is **not** the task's `lastRemindedAt`,
 * so a due-time reminder an hour later still fires (the ping's cooldown lives elsewhere).
 */
fun locationPingEndsSnooze(task: Task, now: Long): Boolean =
    task.status == TaskStatus.SNOOZED && (task.snoozedUntil ?: 0L) <= now
