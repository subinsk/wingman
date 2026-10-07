package com.wingman.app.ui.chat

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.FakeAiParser
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.QueryFilter
import com.wingman.app.domain.TaskKind
import com.wingman.app.ui.chat.ChatFixtures.CLOCK
import com.wingman.app.ui.chat.ChatFixtures.ELECTRICITY
import com.wingman.app.ui.chat.ChatFixtures.OPEN
import com.wingman.app.ui.chat.ChatFixtures.RENT
import com.wingman.app.ui.chat.ChatFixtures.ZONE
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** The debug-only stand-in for the model (Debug → "Use fake AI"); just enough to drive the chat UI. */
class FakeAiParserTest {

    private val context = buildParseContext(OPEN, CLOCK.instant().atZone(ZONE))

    private fun parse(text: String) = runBlocking { FakeAiParser().parse(text, context) }

    private fun actions(text: String) = (parse(text) as ParseOutcome.Actions).actions

    @Test
    fun `create with a monthly rule`() {
        val create = actions("recharge my phone on the 20th every month").single() as AiAction.CreateTask
        assertEquals("Recharge my phone", create.title)
        assertEquals(TaskKind.BILL, create.kind)
        assertEquals("MONTHLY:20", create.recurrence)
        assertEquals(LocalDate.of(2026, 10, 20), create.due)
    }

    @Test
    fun `create with a day and a time`() {
        val create = actions("call the plumber tomorrow at 6 pm").single() as AiAction.CreateTask
        assertEquals(LocalDate.of(2026, 10, 8), create.due)
        assertEquals(LocalTime.of(18, 0), create.time)
    }

    @Test
    fun `changes to named tasks`() {
        assertEquals(
            AiAction.SnoozeTask(ELECTRICITY.id, LocalDateTime.of(2026, 10, 8, 9, 0)),
            actions("snooze the electricity bill").single(),
        )
        assertEquals(AiAction.CompleteTask(RENT.id), actions("paid the rent").single())
        assertTrue(actions("delete the curd reminder").single() is AiAction.DeleteTask)
        assertTrue(actions("move the water bill to the 25th").single() is AiAction.UpdateTask)
    }

    @Test
    fun `vague or unknown references ask`() {
        assertTrue(actions("bill paid").single() is AiAction.Clarify)
        assertTrue(actions("paid electricity and water").single() is AiAction.Clarify)
    }

    @Test
    fun `query, multi-action and fallback`() {
        assertEquals(AiAction.Query(QueryFilter.DUE_THIS_WEEK), actions("what's due this week?").single())
        val two = actions("paid the rent and add buy milk tomorrow")
        assertEquals(AiAction.CompleteTask(RENT.id), two[0])
        assertTrue(two[1] is AiAction.CreateTask)
        assertTrue(parse("asdfgh") is ParseOutcome.Fallback)
    }
}
