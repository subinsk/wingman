package com.wingman.app.domain.memory

import com.wingman.app.domain.Category
import com.wingman.app.domain.Completion
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.TaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class MemoryTest {

    private val kolkata = ZoneId.of("Asia/Kolkata")
    private val now = at(8, 14)

    private fun at(d: Int, h: Int, m: Int = 10, y: Int = 2026): Instant = ZonedDateTime.of(y, m, d, h, 0, 0, 0, kolkata).toInstant()

    private fun ms(d: Int, h: Int, m: Int = 10, y: Int = 2026) = at(d, h, m, y).toEpochMilli()

    // ---- questions ----

    @Test
    fun `when did I last questions`() {
        assertEquals(MemoryQuery("electricity", "paid"), MemoryQuestion.parse("When did I last pay electricity?"))
        assertEquals(MemoryQuery("electricity bill", "paid"), MemoryQuestion.parse("when did i last pay the electricity bill"))
        assertEquals(MemoryQuery("rent", "paid"), MemoryQuestion.parse("When did I last paid rent?"))
        assertEquals(MemoryQuery("car insurance", "renewed"), MemoryQuestion.parse("when did I last renew my car insurance?"))
        assertEquals(MemoryQuery("milk", "bought"), MemoryQuestion.parse("When did I last buy milk"))
        assertEquals(MemoryQuery("phone", "recharged"), MemoryQuestion.parse("when did i last recharge my phone?"))
        assertEquals(MemoryQuery("mom", "called"), MemoryQuestion.parse("When did I last call mom?"))
        assertEquals(MemoryQuery("dentist", "went"), MemoryQuestion.parse("when did I last go to the dentist?"))
        assertEquals(MemoryQuery("plants", "watered"), MemoryQuestion.parse("when did I last water the plants"))
        assertEquals(MemoryQuery("bathroom", "cleaned"), MemoryQuestion.parse("When did I last clean the bathroom?"))
        assertEquals(MemoryQuery("car", "serviced"), MemoryQuestion.parse("When did I last service the car?"))
        assertEquals(MemoryQuery("doctor", "visited"), MemoryQuestion.parse("when did i last visit the doctor"))
        assertEquals(MemoryQuery("tank", "emptied"), MemoryQuestion.parse("when did i last empty the tank"))
        // "do" says nothing: the task's kind decides the verb.
        assertEquals(MemoryQuery("laundry", null), MemoryQuestion.parse("when did I last do the laundry?"))
    }

    @Test
    fun `other phrasings`() {
        assertEquals(MemoryQuery("rent", "paid"), MemoryQuestion.parse("When was the last time I paid rent?"))
        assertEquals(MemoryQuery("phone", "recharged"), MemoryQuestion.parse("when's the last time i recharged my phone"))
        assertEquals(MemoryQuery("electricity bill", "paid"), MemoryQuestion.parse("When did I pay the electricity bill last?"))
        assertEquals(MemoryQuery("water bill", "paid"), MemoryQuestion.parse("when did I pay the water bill last time"))
        assertEquals(MemoryQuery("electricity bill", "paid"), MemoryQuestion.parse("When was the electricity bill last paid?"))
        assertEquals(MemoryQuery("milk", "bought"), MemoryQuestion.parse("Last time I bought milk?"))
        assertEquals(MemoryQuery("rent", "paid"), MemoryQuestion.parse("how long since I last paid rent?"))
        assertEquals(MemoryQuery("mom", "called"), MemoryQuestion.parse("How many days since I last called mom"))
        assertEquals(MemoryQuery("rent", "paid"), MemoryQuestion.parse("When did I last pay rent?"))
    }

    @Test
    fun `hinglish`() {
        assertEquals(MemoryQuery("bijli bill", "paid"), MemoryQuestion.parse("bijli ka bill last kab bhara?"))
        assertEquals(MemoryQuery("rent", "paid"), MemoryQuestion.parse("aakhri baar rent kab diya"))
        assertEquals(MemoryQuery("recharge", null), MemoryQuestion.parse("pichli baar recharge kab kiya tha?"))
        assertEquals(MemoryQuery("doodh", "bought"), MemoryQuestion.parse("doodh last kab liya"))
        // "kab" without a "last" word isn't a history question ("bill kab bharna hai" is about the future).
        assertNull(MemoryQuestion.parse("bill kab bharna hai"))
        assertNull(MemoryQuestion.parse("rent kab dena hai"))
    }

    @Test
    fun `not history questions`() {
        for (text in listOf(
            "remind me to pay rent on the last day of the month",
            "what's due this week?",
            "paid the electricity bill",
            "when is the electricity bill due?",
            "when did I add the rent task",
            "last day for passport renewal is 20 oct",
            "what did I do last week",
            "when did I last",
            "",
            "when did I last " + "pay ".repeat(60),
        )) {
            assertNull(text, MemoryQuestion.parse(text))
        }
        assertTrue(MemoryQuestion.isHistoryQuestion("when did I last pay electricity?"))
        assertFalse(MemoryQuestion.isHistoryQuestion("add milk tomorrow"))
    }

    // ---- answers ----

    private val electricity = Task(id = 4, title = "Electricity bill", kind = TaskKind.BILL, category = Category.BILLS, createdAt = 1, updatedAt = 1)

    @Test
    fun `the spec's answer`() {
        val history = listOf(
            Completion(1, 4, completedAt = ms(7, 19), dueAtThen = ms(5, 9)),
            Completion(2, 4, completedAt = ms(6, 19, m = 9), dueAtThen = ms(5, 9, m = 9)),
        )
        assertEquals(
            "You last paid Electricity bill on Wed 7 Oct (it was due Mon 5 Oct). That's 2 times on record.",
            MemoryAnswer.compose(electricity, history.reversed(), "paid", now, kolkata),
        )
        assertEquals(
            "You last paid Electricity bill on Wed 7 Oct (it was due Mon 5 Oct).",
            MemoryAnswer.compose(electricity, history.take(1), null, now, kolkata),
        )
    }

    @Test
    fun `verbs, due notes, years and no history`() {
        val mom = Task(id = 2, title = "Call mom", createdAt = 1, updatedAt = 1)
        assertEquals(
            "You last ticked off Call mom on Sun 4 Oct.",
            MemoryAnswer.compose(mom, listOf(Completion(1, 2, ms(4, 20), null)), null, now, kolkata),
        )
        assertEquals(
            "You last called mom on Sun 4 Oct (the day it was due).",
            MemoryAnswer.compose(mom, listOf(Completion(1, 2, ms(4, 20), ms(4, 9))), "called", now, kolkata),
        )
        // Another year shows the year.
        assertEquals(
            "You last paid Electricity bill on Sat 20 Dec 2025 (it was due Fri 5 Dec 2025).",
            MemoryAnswer.compose(electricity, listOf(Completion(1, 4, ms(20, 12, 12, 2025), ms(5, 9, 12, 2025))), null, now, kolkata),
        )
        assertEquals(
            "I don't have a record of you finishing Electricity bill yet.",
            MemoryAnswer.compose(electricity, emptyList(), "paid", now, kolkata),
        )
        assertEquals("I couldn't find anything like \"gym\" in your history.", MemoryAnswer.notFound("gym"))
    }

    @Test
    fun `a title starting with the verb drops it`() {
        val rent = Task(id = 6, title = "Pay rent", kind = TaskKind.BILL, createdAt = 1, updatedAt = 1)
        val history = listOf(Completion(1, 6, ms(6, 10), ms(5, 9)))
        assertEquals("You last paid rent on Tue 6 Oct (it was due Mon 5 Oct).", MemoryAnswer.compose(rent, history, "paid", now, kolkata))
        assertEquals("You last paid rent on Tue 6 Oct (it was due Mon 5 Oct).", MemoryAnswer.compose(rent, history, null, now, kolkata))
        assertEquals("rent", MemoryAnswer.objectOf("Pay rent", "paid"))
        assertEquals("mom", MemoryAnswer.objectOf("Call mom", "called"))
        assertEquals("Jio", MemoryAnswer.objectOf("Recharge Jio", "recharged"))
        assertEquals("Pay rent", MemoryAnswer.objectOf("Pay rent", "ticked off"))
        assertEquals("Electricity bill", MemoryAnswer.objectOf("Electricity bill", "paid"))
        assertEquals("Pay", MemoryAnswer.objectOf("Pay", "paid"))
    }

    // ---- fallback title match ----

    private val tasks = listOf(
        electricity,
        Task(id = 5, title = "Water bill", kind = TaskKind.BILL, createdAt = 1, updatedAt = 1),
        Task(id = 6, title = "Pay rent", kind = TaskKind.BILL, createdAt = 1, updatedAt = 1),
        Task(id = 7, title = "Mobile recharge", kind = TaskKind.BILL, createdAt = 1, updatedAt = 1),
        Task(id = 8, title = "Buy milk", category = Category.GROCERY, createdAt = 1, updatedAt = 1, status = TaskStatus.DONE),
        Task(id = 9, title = "Renew car insurance", createdAt = 1, updatedAt = 1),
        Task(id = 10, title = "Electricity bill (old flat)", createdAt = 1, updatedAt = 1),
    )

    @Test
    fun `title match by distinctive words`() {
        val done = mapOf(4L to ms(7, 19), 10L to ms(1, 19, m = 3))
        assertEquals(4L, MemoryMatch.best("electricity", tasks, done)?.id)
        // Both electricity tasks match one word; the more recently finished wins.
        assertEquals(4L, MemoryMatch.best("the electricity bill", tasks, done)?.id)
        assertEquals(10L, MemoryMatch.best("electricity old flat", tasks, done)?.id)
        assertEquals(6L, MemoryMatch.best("rent", tasks, done)?.id)
        assertEquals(8L, MemoryMatch.best("milk", tasks, done)?.id)
        assertEquals(9L, MemoryMatch.best("car insurance", tasks, done)?.id)
        assertEquals(7L, MemoryMatch.best("phone recharge", tasks, done)?.id)
        // Plurals and prefixes; Hinglish synonyms.
        assertEquals(5L, MemoryMatch.best("waters", tasks, done)?.id)
        assertEquals(4L, MemoryMatch.best("bijli bill", tasks, done)?.id)
        assertEquals(6L, MemoryMatch.best("kiraya", tasks, done)?.id)
        assertEquals(8L, MemoryMatch.best("doodh", tasks, done)?.id)
    }

    @Test
    fun `generic words alone match nothing`() {
        assertNull(MemoryMatch.best("bill", tasks, emptyMap()))
        assertNull(MemoryMatch.best("pay the bills", tasks, emptyMap()))
        assertNull(MemoryMatch.best("gym", tasks, emptyMap()))
        assertNull(MemoryMatch.best("electricity", emptyList(), emptyMap()))
    }

    @Test
    fun `with no history either, the lower id wins a tie`() {
        assertEquals(4L, MemoryMatch.best("electricity", tasks, emptyMap())?.id)
    }
}
