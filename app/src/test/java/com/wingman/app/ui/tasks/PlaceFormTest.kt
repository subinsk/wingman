package com.wingman.app.ui.tasks

import com.wingman.app.domain.Category
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.location.DEFAULT_RADIUS_METERS
import com.wingman.app.domain.location.MIN_RADIUS_METERS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** The task form's place (v3 location reminders): the five fields in and out, merges, and the words. */
class PlaceFormTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private val dmart = TaskForm(title = "Buy milk").withPlaceLabel("DMart").withCoordinatesText("12.9716, 77.5946")

    private fun task(
        label: String? = "DMart",
        lat: Double? = 12.9716,
        lng: Double? = 77.5946,
        radius: Int? = 300,
        trigger: LocationTrigger? = LocationTrigger.LEAVE,
    ) = Task(
        id = 7,
        title = "Buy milk",
        kind = TaskKind.TASK,
        category = Category.OTHER,
        createdAt = 0,
        updatedAt = 0,
        locationLabel = label,
        lat = lat,
        lng = lng,
        radiusMeters = radius,
        locationTrigger = trigger,
    )

    // ---- encode / decode ----

    @Test
    fun `a place survives encode and decode`() {
        val form = dmart.withRadius(300).withTrigger(LocationTrigger.LEAVE)
        assertEquals(form, TaskForm.decode(form.encode()))
    }

    @Test
    fun `half-typed coordinates survive encode and decode`() {
        val form = TaskForm(title = "Buy milk").withPlaceLabel("Gym").withCoordinatesText("12.97,")
        val decoded = TaskForm.decode(form.encode())
        assertEquals(form, decoded)
        assertEquals("12.97,", decoded!!.coordinatesText)
        assertNull(decoded.lat)
    }

    @Test
    fun `a form saved before places still decodes, with no place`() {
        val old = """{"title":"Pay rent","kind":"BILL","category":"BILLS","importance":3,"dueDate":"2026-10-05",""" +
            """"dueTime":null,"recurrence":"MONTHLY:5","leadMinutes":4320,"leadOverridden":false,"notes":""}"""
        val form = TaskForm.decode(old)
        assertNotNull(form)
        assertEquals("Pay rent", form!!.title)
        assertEquals(LocalDate.of(2026, 10, 5), form.dueDate)
        assertNull(form.locationLabel)
        assertNull(form.lat)
        assertNull(form.lng)
        assertNull(form.radiusMeters)
        assertNull(form.locationTrigger)
        assertEquals("", form.coordinatesText)
        assertFalse(form.hasPlace)
    }

    // ---- from(task) ----

    @Test
    fun `from copies the place in`() {
        val form = TaskForm.from(task(), zone)
        assertEquals("DMart", form.locationLabel)
        assertEquals(12.9716, form.lat!!, 0.0)
        assertEquals(77.5946, form.lng!!, 0.0)
        assertEquals(300, form.radiusMeters)
        assertEquals(LocationTrigger.LEAVE, form.locationTrigger)
        assertEquals("12.9716, 77.5946", form.coordinatesText)
        assertTrue(form.hasPlace)
        assertNull(form.placeError)
    }

    @Test
    fun `from a task without a place gives an empty place`() {
        val form = TaskForm.from(task(null, null, null, null, null), zone)
        assertFalse(form.hasPlace)
        assertEquals("", form.coordinatesText)
        assertNull(form.placeSummary)
    }

    // ---- editing ----

    @Test
    fun `valid coordinates set the place with the default radius and arrive`() {
        assertTrue(dmart.hasPlace)
        assertEquals(DEFAULT_RADIUS_METERS, dmart.radiusMeters)
        assertEquals(LocationTrigger.ARRIVE, dmart.locationTrigger)
        assertEquals("12.9716, 77.5946", dmart.coordinatesText)
    }

    @Test
    fun `invalid coordinates unset the place and say so`() {
        val form = dmart.withCoordinatesText("12.97 north-ish")
        assertFalse(form.hasPlace)
        assertEquals(PlaceError.INVALID_COORDINATES, form.placeError)
        // The radius and trigger picked so far stay.
        assertEquals(DEFAULT_RADIUS_METERS, form.radiusMeters)
    }

    @Test
    fun `a name without coordinates can't be saved`() {
        val form = TaskForm(title = "Buy milk").withPlaceLabel("DMart")
        assertEquals(PlaceError.NEEDS_COORDINATES, form.placeError)
    }

    @Test
    fun `no place at all is fine`() {
        assertNull(TaskForm(title = "Buy milk").placeError)
        assertNull(TaskForm(title = "Buy milk").withPlaceLabel("").placeError)
    }

    @Test
    fun `the current location fills the coordinates field`() {
        val form = TaskForm(title = "Buy milk").withCoordinates(12.97159876, 77.59461234)
        assertEquals("12.971599, 77.594612", form.coordinatesText)
        assertEquals(12.97159876, form.lat!!, 0.0)
        assertEquals(DEFAULT_RADIUS_METERS, form.radiusMeters)
    }

    @Test
    fun `the radius never goes below the minimum`() {
        assertEquals(MIN_RADIUS_METERS, dmart.withRadius(20).radiusMeters)
    }

    @Test
    fun `remove place clears all five fields and the typed coordinates`() {
        val form = dmart.withRadius(500).withTrigger(LocationTrigger.LEAVE).withoutPlace()
        assertNull(form.locationLabel)
        assertNull(form.lat)
        assertNull(form.lng)
        assertNull(form.radiusMeters)
        assertNull(form.locationTrigger)
        assertEquals("", form.coordinatesText)
        assertEquals("Buy milk", form.title)
    }

    // ---- saving onto a task ----

    @Test
    fun `saving puts all five fields on the task`() {
        val saved = dmart.withPlaceLabel("  DMart ").applyPlaceTo(task(null, null, null, null, null))
        assertEquals("DMart", saved.locationLabel)
        assertEquals(12.9716, saved.lat!!, 0.0)
        assertEquals(77.5946, saved.lng!!, 0.0)
        assertEquals(DEFAULT_RADIUS_METERS, saved.radiusMeters)
        assertEquals(LocationTrigger.ARRIVE, saved.locationTrigger)
    }

    @Test
    fun `saving fills in defaults for a place with only coordinates`() {
        val form = TaskForm(title = "x", lat = 12.0, lng = 77.0)
        val saved = form.applyPlaceTo(task(null, null, null, null, null))
        assertNull(saved.locationLabel)
        assertEquals(DEFAULT_RADIUS_METERS, saved.radiusMeters)
        assertEquals(LocationTrigger.ARRIVE, saved.locationTrigger)
    }

    @Test
    fun `saving a removed place clears it from the task`() {
        val saved = TaskForm.from(task(), zone).withoutPlace().applyPlaceTo(task())
        assertNull(saved.locationLabel)
        assertNull(saved.lat)
        assertNull(saved.lng)
        assertNull(saved.radiusMeters)
        assertNull(saved.locationTrigger)
    }

    @Test
    fun `from then save keeps the place as it was`() {
        val original = task()
        assertEquals(original, TaskForm.from(original, zone).applyPlaceTo(original))
    }

    // ---- three-way merge ----

    @Test
    fun `a place the user changed wins as a whole`() {
        val loaded = TaskForm.from(task(), zone)
        val theirs = loaded.withPlaceLabel("Big Bazaar").withCoordinatesText("13.0, 77.6")
        val mine = loaded.withRadius(500)
        val merged = mine.mergedOnto(loaded, theirs)
        // The user's place, all of it: their name doesn't land on the user's coordinates or the other way round.
        assertEquals("DMart", merged.locationLabel)
        assertEquals(12.9716, merged.lat!!, 0.0)
        assertEquals(500, merged.radiusMeters)
        assertEquals("12.9716, 77.5946", merged.coordinatesText)
    }

    @Test
    fun `an untouched place takes the newer one as a whole`() {
        val loaded = TaskForm.from(task(), zone)
        val theirs = loaded.withPlaceLabel("Big Bazaar").withCoordinatesText("13.0, 77.6").withTrigger(LocationTrigger.ARRIVE)
        val mine = loaded.copy(title = "Buy milk and eggs")
        val merged = mine.mergedOnto(loaded, theirs)
        assertEquals("Buy milk and eggs", merged.title)
        assertEquals("Big Bazaar", merged.locationLabel)
        assertEquals(13.0, merged.lat!!, 0.0)
        assertEquals(77.6, merged.lng!!, 0.0)
        assertEquals(LocationTrigger.ARRIVE, merged.locationTrigger)
        assertEquals("13.0, 77.6", merged.coordinatesText)
    }

    @Test
    fun `a place the user removed stays removed`() {
        val loaded = TaskForm.from(task(), zone)
        val theirs = loaded.copy(notes = "the one near the station")
        val merged = loaded.withoutPlace().mergedOnto(loaded, theirs)
        assertFalse(merged.hasPlace)
        assertNull(merged.locationLabel)
        assertEquals("the one near the station", merged.notes)
    }

    // ---- words ----

    @Test
    fun `summary with a name`() {
        assertEquals("At DMart · when you arrive", describePlace("DMart", 12.9716, 77.5946, LocationTrigger.ARRIVE))
    }

    @Test
    fun `summary without a name uses the coordinates`() {
        assertEquals("At 12.9716, 77.5946 · when you leave", describePlace(null, 12.9716, 77.5946, LocationTrigger.LEAVE))
        assertEquals("At 12.9716, 77.5946 · when you leave", describePlace("  ", 12.97159876, 77.59461234, LocationTrigger.LEAVE))
    }

    @Test
    fun `summary in the form's voice`() {
        assertEquals("At DMart · when I arrive", dmart.placeSummary)
        assertEquals("At Home · when I leave", describePlace(" Home ", 1.0, 2.0, LocationTrigger.LEAVE, firstPerson = true))
    }

    @Test
    fun `task rows describe only a complete place`() {
        assertEquals("At DMart · when you leave", task().describePlace())
        assertNull(task(radius = null).describePlace())
        assertNull(task(null, null, null, null, null).describePlace())
    }

    @Test
    fun `coordinates are formatted with a dot and no trailing zeros`() {
        assertEquals("12.5, -77", formatCoordinates(12.5, -77.0))
        assertEquals("-33.8688, 151.2093", formatCoordinates(-33.86880, 151.20930))
        assertEquals("0, 12.000001", formatCoordinates(-0.0000001, 12.0000009))
    }

    @Test
    fun `the radius chips start at the minimum and include the default`() {
        assertEquals(MIN_RADIUS_METERS, RADIUS_OPTIONS.first())
        assertTrue(DEFAULT_RADIUS_METERS in RADIUS_OPTIONS)
        assertEquals(listOf(100, 150, 300, 500), RADIUS_OPTIONS)
    }
}
