package com.wingman.app.ui.tasks

import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.Task
import com.wingman.app.domain.hasLocation
import com.wingman.app.domain.location.DEFAULT_RADIUS_METERS
import com.wingman.app.domain.location.MIN_RADIUS_METERS
import java.math.BigDecimal
import java.math.RoundingMode

// The "Place" row's words and numbers (v3 location reminders). Plain Kotlin, unit tested in PlaceTextTest.

/** The radius chips. 150 m is the default; below 100 m a geofence is unreliable. */
val RADIUS_OPTIONS = listOf(MIN_RADIUS_METERS, DEFAULT_RADIUS_METERS, 300, 500)

/** Why a place can't be saved yet; shown under the coordinates field. */
enum class PlaceError {
    /** The coordinates field holds something that isn't two valid numbers. */
    INVALID_COORDINATES,

    /** A name ("DMart") but no coordinates yet. */
    NEEDS_COORDINATES,
}

fun PlaceError.message(): String = when (this) {
    PlaceError.INVALID_COORDINATES -> "That doesn't look like coordinates. Try something like 12.9716, 77.5946."
    PlaceError.NEEDS_COORDINATES -> "Where is it? Use your current location or type its coordinates."
}

/** "12.9716, 77.5946": at most [decimals] places, trailing zeros dropped, always a dot. */
fun formatCoordinates(lat: Double, lng: Double, decimals: Int = 6): String =
    "${lat.trimmed(decimals)}, ${lng.trimmed(decimals)}"

private fun Double.trimmed(decimals: Int): String =
    BigDecimal.valueOf(this).setScale(decimals, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
        .let { if (it == "-0") "0" else it }

/**
 * "At DMart · when you arrive", or "At 12.9716, 77.5946 · when you leave" without a name. [firstPerson] is the form's
 * voice ("when I arrive", like its chips); the list speaks to the user.
 */
fun describePlace(label: String?, lat: Double, lng: Double, trigger: LocationTrigger, firstPerson: Boolean = false): String {
    val place = label?.trim()?.takeIf { it.isNotEmpty() } ?: formatCoordinates(lat, lng, decimals = 4)
    val who = if (firstPerson) "I" else "you"
    val verb = when (trigger) {
        LocationTrigger.ARRIVE -> "arrive"
        LocationTrigger.LEAVE -> "leave"
    }
    return "At $place · when $who $verb"
}

/** The task's place in words for its row, or null if it has none. */
fun Task.describePlace(): String? =
    if (hasLocation) describePlace(locationLabel, lat!!, lng!!, locationTrigger!!) else null
