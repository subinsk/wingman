package com.wingman.app.ui.tasks

import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.TaskKind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/** A save that met a newer copy of the task (M5 review): the user's edits on top of the latest row. */
class TaskFormMergeTest {

    private val loaded = TaskForm(
        title = "Pay rent",
        kind = TaskKind.BILL,
        category = Category.BILLS,
        importance = Importance.HIGH,
        dueDate = LocalDate.of(2026, 10, 5),
        recurrence = Recurrence.Monthly(5),
        leadMinutes = 3 * 24 * 60,
        notes = "",
    )

    /** Done from the reminder: the rent moved to 5 Nov. */
    private val movedOn = loaded.copy(dueDate = LocalDate.of(2026, 11, 5))

    @Test
    fun `the user's title wins and the new due date is kept`() {
        val mine = loaded.copy(title = "Pay the rent")
        val merged = mine.mergedOnto(loaded, movedOn)
        assertEquals("Pay the rent", merged.title)
        assertEquals(LocalDate.of(2026, 11, 5), merged.dueDate)
        assertEquals(Recurrence.Monthly(5), merged.recurrence)
    }

    @Test
    fun `a schedule the user changed wins as a whole`() {
        val mine = loaded.copy(dueDate = LocalDate.of(2026, 10, 31), dueTime = LocalTime.of(18, 0), recurrence = Recurrence.Monthly(31))
        val merged = mine.mergedOnto(loaded, movedOn)
        assertEquals(LocalDate.of(2026, 10, 31), merged.dueDate)
        assertEquals(LocalTime.of(18, 0), merged.dueTime)
        assertEquals(Recurrence.Monthly(31), merged.recurrence)
    }

    @Test
    fun `nothing edited means the latest row as it is`() {
        val theirs = movedOn.copy(notes = "paid by UPI", importance = Importance.NORMAL)
        assertEquals(theirs, loaded.mergedOnto(loaded, theirs))
    }

    @Test
    fun `lead time and its override travel together`() {
        val mine = loaded.copy(leadMinutes = 60, leadOverridden = true)
        val theirs = movedOn.copy(leadMinutes = 7 * 24 * 60)
        val merged = mine.mergedOnto(loaded, theirs)
        assertEquals(60, merged.leadMinutes)
        assertEquals(true, merged.leadOverridden)
        // Untouched: theirs.
        val untouched = loaded.mergedOnto(loaded, theirs)
        assertEquals(7 * 24 * 60, untouched.leadMinutes)
    }

    @Test
    fun `each simple field merges on its own`() {
        val mine = loaded.copy(category = Category.PERSONAL, notes = "landlord's new account")
        val theirs = movedOn.copy(importance = Importance.LOW, kind = TaskKind.TASK)
        val merged = mine.mergedOnto(loaded, theirs)
        assertEquals(Category.PERSONAL, merged.category)
        assertEquals("landlord's new account", merged.notes)
        assertEquals(Importance.LOW, merged.importance)
        assertEquals(TaskKind.TASK, merged.kind)
    }
}
