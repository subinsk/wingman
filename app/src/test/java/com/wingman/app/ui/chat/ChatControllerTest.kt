package com.wingman.app.ui.chat

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.AiParser
import com.wingman.app.ai.BackgroundedException
import com.wingman.app.ai.MAX_INPUT_CHARS
import com.wingman.app.ai.ModelTimeoutException
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.QueryFilter
import com.wingman.app.ai.RawOutputCapture
import com.wingman.app.ai.TaskChanges
import com.wingman.app.data.ActionLog
import com.wingman.app.data.CompletionUndo
import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.TaskSource
import com.wingman.app.domain.TaskStatus
import com.wingman.app.ui.chat.ChatFixtures.CLOCK
import com.wingman.app.ui.chat.ChatFixtures.CURD
import com.wingman.app.ui.chat.ChatFixtures.ELECTRICITY
import com.wingman.app.ui.chat.ChatFixtures.OPEN
import com.wingman.app.ui.chat.ChatFixtures.RENT
import com.wingman.app.ui.chat.ChatFixtures.WATER
import com.wingman.app.ui.chat.ChatFixtures.ZONE
import com.wingman.app.ui.chat.ChatFixtures.at
import com.wingman.app.ui.chat.ChatFixtures.millis
import com.wingman.app.ui.tasks.CompletedEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.coroutines.EmptyCoroutineContext

class ChatControllerTest {

    /** Answers with queued outcomes; records what it was asked and "replies" into the capture like the engine. */
    private class ScriptedParser : AiParser {
        val inputs = mutableListOf<String>()
        val contexts = mutableListOf<ParseContext>()
        val queue = ArrayDeque<ParseOutcome>()
        var throwWith: Exception? = null

        override suspend fun parse(input: String, context: ParseContext): ParseOutcome {
            inputs += input
            contexts += context
            throwWith?.let { throw it }
            currentCoroutineContext()[RawOutputCapture]?.outputs?.add("{\"raw\":${inputs.size}}")
            return queue.removeFirst()
        }
    }

    private class FakeTasks(initial: List<Task>) : ChatTasks {
        val tasks = initial.associateBy { it.id }.toMutableMap()
        var nextId = 500L
        var failNextAdd = false
        val undone = mutableListOf<CompletionUndo>()

        override suspend fun openTasks() = tasks.values.filter { it.status == TaskStatus.ACTIVE || it.status == TaskStatus.SNOOZED }
        override suspend fun get(id: Long) = tasks[id]
        override suspend fun add(task: Task): Long {
            if (failNextAdd) {
                failNextAdd = false
                throw IllegalStateException("disk full")
            }
            val id = nextId++
            tasks[id] = task.copy(id = id)
            return id
        }
        override suspend fun update(task: Task): Boolean {
            if (task.id !in tasks) return false
            tasks[task.id] = task.copy(updatedAt = task.updatedAt + 1)
            return true
        }
        override suspend fun delete(id: Long) {
            tasks.remove(id)
        }
        override suspend fun snooze(id: Long, until: Instant): Task? {
            val task = tasks[id] ?: return null
            if (!until.isAfter(CLOCK.instant())) return null
            return task.copy(status = TaskStatus.SNOOZED, snoozedUntil = until.toEpochMilli(), updatedAt = 999).also { tasks[id] = it }
        }
        override suspend fun complete(id: Long, seenUpdatedAt: Long): CompletedEvent? {
            val before = tasks[id] ?: return null
            if (before.updatedAt != seenUpdatedAt) return null
            val after = before.copy(status = TaskStatus.DONE, updatedAt = 1000)
            tasks[id] = after
            return CompletedEvent(CompletionUndo(before, after, completionId = 1), "Consider it handled.")
        }
        override suspend fun undo(undo: CompletionUndo): Boolean {
            undone += undo
            tasks[undo.before.id] = undo.before
            return true
        }
    }

    private class FakeLog : ActionLog {
        data class Row(val input: String, val outputs: List<String>, val errors: List<String>, val parsedOk: Boolean, var finalAction: String?)

        val rows = mutableListOf<Row>()

        override suspend fun record(
            inputText: String,
            outputs: List<String>,
            errors: List<String>,
            notes: List<String>,
            parsedOk: Boolean,
            finalAction: String?,
        ): Long {
            rows += Row(inputText, outputs, errors, parsedOk, finalAction)
            return rows.size.toLong()
        }

        override suspend fun setFinalAction(id: Long, finalAction: String) {
            rows[(id - 1).toInt()].finalAction = finalAction
        }
    }

    private val parser = ScriptedParser()
    private val tasks = FakeTasks(OPEN)
    private val log = FakeLog()

    /** Runs [block] with a controller on this runBlocking thread; [settle] lets launched work finish. */
    private fun chat(memory: MemoryHook? = null, block: suspend Harness.() -> Unit) = runBlocking {
        val job = Job()
        val controller = ChatController(
            CoroutineScope(coroutineContext + job), parser, tasks, log, CLOCK, { ZONE }, { _, _ -> }, EmptyCoroutineContext,
            memory,
        )
        Harness(controller, job).block()
        job.cancel()
    }

    private class Harness(val controller: ChatController, private val job: Job) {
        suspend fun settle() {
            repeat(50) { yield() }
            while (job.children.any { it.isActive }) yield()
        }

        val items get() = controller.state.value.items
        fun cards() = items.filterIsInstance<ChatItem.Card>()
        fun lastWingman() = items.filterIsInstance<ChatItem.Wingman>().last().text
        suspend fun nextEvent(): ChatEvent = withTimeout(1_000) { controller.events.first() }
    }

    private fun createAction(
        title: String = "Mobile recharge",
        due: LocalDate? = LocalDate.of(2026, 10, 20),
        recurrence: String? = "MONTHLY:20",
    ) = AiAction.CreateTask(title, TaskKind.BILL, Category.BILLS, Importance.NORMAL, due, null, recurrence, 1, null)

    @Test
    fun `create shows the intro and a card, and Save stores an AI task`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(createAction()), emptyList())
        controller.send("  recharge my phone on the 20th every month ")
        assertTrue(controller.state.value.thinking)
        settle()
        assertFalse(controller.state.value.thinking)
        assertEquals("recharge my phone on the 20th every month", parser.inputs.single())
        assertEquals(
            listOf("recharge my phone on the 20th every month", CREATE_INTRO),
            items.take(2).map { (it as? ChatItem.User)?.text ?: (it as ChatItem.Wingman).text },
        )
        val card = cards().single()
        assertEquals(CardStatus.Pending, card.status)
        assertEquals("pending:create_task", log.rows.single().finalAction)
        assertEquals(listOf("{\"raw\":1}"), log.rows.single().outputs)
        assertTrue(log.rows.single().parsedOk)

        controller.confirm(card.id)
        settle()
        assertEquals(CardStatus.Done("Saved."), cards().single().status)
        val saved = tasks.tasks.getValue(500)
        assertEquals("Mobile recharge", saved.title)
        assertEquals(TaskSource.AI, saved.source)
        assertEquals("recharge my phone on the 20th every month", saved.sourceText)
        assertEquals(millis(10, 20), saved.dueAt)
        assertEquals("MONTHLY:20", saved.recurrence)
        assertEquals(1440, saved.leadMinutes)
        assertEquals("saved:create_task#500", log.rows.single().finalAction)

        // A second tap does nothing.
        controller.confirm(card.id)
        settle()
        assertEquals(1, tasks.tasks.count { it.key >= 500 })
    }

    @Test
    fun `the context is built from the open tasks in the device zone`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(AiAction.Query(QueryFilter.ALL)), emptyList())
        controller.send("everything?")
        settle()
        val context = parser.contexts.single()
        assertEquals(CLOCK.instant().atZone(ZONE), context.now)
        assertEquals(OPEN.map { it.id }.toSet(), context.activeTasks.map { it.id }.toSet())
    }

    @Test
    fun `cancel logs and changes nothing`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(createAction()), emptyList())
        controller.send("recharge")
        settle()
        controller.cancel(cards().single().id)
        settle()
        assertEquals(CardStatus.Cancelled, cards().single().status)
        assertEquals("cancelled:create_task", log.rows.single().finalAction)
        assertEquals(OPEN.size, tasks.tasks.size)
        controller.confirm(cards().single().id) // too late
        settle()
        assertEquals(OPEN.size, tasks.tasks.size)
    }

    @Test
    fun `edit opens the form prefilled and a save there closes the card`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(createAction()), emptyList())
        controller.send("recharge on the 20th")
        settle()
        val id = cards().single().id
        controller.edit(id)
        val event = nextEvent() as ChatEvent.OpenForm
        assertEquals(id, event.cardId)
        assertEquals("recharge on the 20th", event.sourceText)
        assertEquals("Mobile recharge", event.form.title)
        assertEquals(LocalDate.of(2026, 10, 20), event.form.dueDate)
        assertEquals("editing:create_task", log.rows.single().finalAction)
        controller.onFormSaved(id)
        settle()
        assertEquals(CardStatus.Done("Saved from the form."), cards().single().status)
        assertEquals("saved-in-form:create_task", log.rows.single().finalAction)
    }

    @Test
    fun `even a clearly named completion waits for its card, and Undo works after confirming`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(AiAction.CompleteTask(RENT.id)), emptyList())
        controller.send("paid the rent")
        settle()
        val card = cards().single()
        assertEquals("Mark “Pay rent” done?", (card.proposal as Proposal.Change).card.question)
        assertEquals(TaskStatus.ACTIVE, tasks.tasks.getValue(RENT.id).status)
        assertEquals("pending:complete_task#12", log.rows.single().finalAction)

        controller.confirm(card.id)
        settle()
        assertEquals(TaskStatus.DONE, tasks.tasks.getValue(RENT.id).status)
        assertEquals("saved:complete_task#12", log.rows.single().finalAction)
        val event = nextEvent() as ChatEvent.Completed
        assertEquals(card.id, event.cardId)

        controller.undo(event)
        settle()
        assertEquals(TaskStatus.ACTIVE, tasks.tasks.getValue(RENT.id).status)
        assertEquals("undone:complete_task#12", log.rows.single().finalAction)
        assertEquals(CardStatus.Done("Undone. It's back on your list."), cards().single().status)
    }

    @Test
    fun `a Hinglish completion gets the same card`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(AiAction.CompleteTask(ELECTRICITY.id)), emptyList())
        controller.send("bijli bill bhar diya")
        settle()
        val card = cards().single()
        assertEquals("Mark “Electricity bill” done?", (card.proposal as Proposal.Change).card.question)
        assertEquals(TaskStatus.ACTIVE, tasks.tasks.getValue(ELECTRICITY.id).status)
        assertEquals(CHANGE_INTRO, items[1].let { (it as ChatItem.Wingman).text })

        controller.confirm(card.id)
        settle()
        assertEquals(TaskStatus.DONE, tasks.tasks.getValue(ELECTRICITY.id).status)
        assertEquals(CardStatus.Done("Consider it handled."), cards().single().status)
        assertEquals(card.id, (nextEvent() as ChatEvent.Completed).cardId)
        assertEquals("saved:complete_task#15", log.rows.single().finalAction)
    }

    @Test
    fun `a task changed since the message isn't touched`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(AiAction.DeleteTask(CURD.id)), emptyList())
        controller.send("delete the curd one")
        settle()
        tasks.tasks[CURD.id] = CURD.copy(title = "Curd expires (2)", updatedAt = 5_000)
        controller.confirm(cards().single().id)
        settle()
        assertTrue(CURD.id in tasks.tasks)
        val status = cards().single().status as CardStatus.Failed
        assertTrue(status.note, status.note.contains("changed since you asked"))
        assertEquals("stale:delete_task#21", log.rows.single().finalAction)
    }

    @Test
    fun `a task deleted since the message is reported as gone`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(AiAction.SnoozeTask(WATER.id, LocalDateTime.of(2026, 10, 9, 9, 0))), emptyList())
        controller.send("later for the water bill")
        settle()
        tasks.tasks.remove(WATER.id)
        controller.confirm(cards().single().id)
        settle()
        val status = cards().single().status as CardStatus.Failed
        assertEquals("“Water bill” is gone now, so there's nothing to change.", status.note)
        assertEquals("stale:snooze_task#34", log.rows.single().finalAction)
    }

    @Test
    fun `delete always asks, then deletes`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(AiAction.DeleteTask(CURD.id)), emptyList())
        controller.send("delete the curd reminder")
        settle()
        val card = cards().single()
        assertTrue((card.proposal as Proposal.Change).card.destructive)
        assertTrue(CURD.id in tasks.tasks)
        controller.confirm(card.id)
        settle()
        assertFalse(CURD.id in tasks.tasks)
        assertEquals(CardStatus.Done("Deleted."), cards().single().status)
    }

    @Test
    fun `snooze and update save through the task store`() = chat {
        parser.queue += ParseOutcome.Actions(
            listOf(
                AiAction.SnoozeTask(ELECTRICITY.id, LocalDateTime.of(2026, 10, 9, 9, 0)),
                AiAction.UpdateTask(WATER.id, TaskChanges(due = LocalDate.of(2026, 10, 20))),
            ),
            emptyList(),
        )
        controller.send("electricity later, water bill to the 20th")
        settle()
        val (snooze, update) = cards()
        assertEquals("Snooze “Electricity bill” until Fri 9 AM?", (snooze.proposal as Proposal.Change).card.question)
        assertEquals("Move “Water bill” to 20 Oct?", (update.proposal as Proposal.Change).card.question)
        assertEquals("pending:snooze_task#15; pending:update_task#34", log.rows.single().finalAction)

        controller.confirm(update.id)
        settle()
        assertEquals(millis(10, 20), tasks.tasks.getValue(WATER.id).dueAt)
        assertEquals("pending:snooze_task#15; saved:update_task#34", log.rows.single().finalAction)

        controller.confirm(snooze.id)
        settle()
        assertEquals(at(10, 9).toEpochMilli(), tasks.tasks.getValue(ELECTRICITY.id).snoozedUntil)
        assertEquals(CardStatus.Done("Snoozed until Fri 9 AM."), cards().first().status)
        assertEquals("saved:snooze_task#15; saved:update_task#34", log.rows.single().finalAction)
    }

    @Test
    fun `multi-action gives one card per action, in order`() = chat {
        parser.queue += ParseOutcome.Actions(
            listOf(AiAction.CompleteTask(RENT.id), createAction("Buy groceries", LocalDate.of(2026, 10, 8), null)),
            emptyList(),
        )
        controller.send("paid the rent, and add buy groceries tomorrow")
        settle()
        val proposals = cards().map { it.proposal }
        assertTrue(proposals[0] is Proposal.Change)
        assertTrue(proposals[1] is Proposal.Create)
        assertEquals(CREATE_INTRO, (items[1] as ChatItem.Wingman).text)
        assertEquals(TaskStatus.ACTIVE, tasks.tasks.getValue(RENT.id).status)
    }

    @Test
    fun `a query is answered in code`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(AiAction.Query(QueryFilter.DUE_THIS_WEEK)), emptyList())
        controller.send("what's due this week?")
        settle()
        val answer = items.filterIsInstance<ChatItem.Answer>().single().answer
        assertEquals("Here's what's due this week:", answer.heading)
        assertEquals(listOf("Curd expires", "Electricity bill"), answer.rows.map { it.title })
        assertEquals("answered:query", log.rows.single().finalAction)
    }

    @Test
    fun `a question chip skips the model and the log`() = chat {
        controller.ask("What's due this week?", QueryFilter.DUE_THIS_WEEK)
        settle()
        assertEquals("What's due this week?", (items[0] as ChatItem.User).text)
        assertTrue(items[1] is ChatItem.Answer)
        assertTrue(parser.inputs.isEmpty())
        assertTrue(log.rows.isEmpty())
    }

    @Test
    fun `clarify asks, and the answer goes back with the question`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(AiAction.Clarify("Which bill do you mean?")), emptyList())
        controller.send("bill paid")
        settle()
        assertEquals("Which bill do you mean?", lastWingman())
        assertEquals("Which bill do you mean?", controller.state.value.pendingQuestion)
        assertEquals("clarify", log.rows.single().finalAction)

        parser.queue += ParseOutcome.Actions(listOf(AiAction.CompleteTask(WATER.id)), emptyList())
        controller.send("water")
        settle()
        assertEquals("bill paid - water (you asked: Which bill do you mean?)", parser.inputs.last())
        assertNull(controller.state.value.pendingQuestion)
        // The log keeps what the parser actually saw.
        assertEquals("bill paid - water (you asked: Which bill do you mean?)", log.rows.last().input)
        // Still a card, never a direct save.
        assertEquals(WATER.id, (cards().single().proposal as Proposal.Change).task.id)
        assertEquals(TaskStatus.ACTIVE, tasks.tasks.getValue(WATER.id).status)
    }

    @Test
    fun `fallback says so and opens the form with the raw sentence`() = chat {
        parser.queue += ParseOutcome.Fallback("asdf qwerty", "invalid after retry")
        controller.send("asdf qwerty")
        settle()
        assertEquals(FALLBACK_TEXT, lastWingman())
        assertEquals("asdf qwerty", items.filterIsInstance<ChatItem.Wingman>().last().formTitle)
        assertEquals(ChatEvent.OpenRawForm("asdf qwerty"), nextEvent())
        val row = log.rows.single()
        assertFalse(row.parsedOk)
        assertEquals("fallback", row.finalAction)
    }

    @Test
    fun `an engine failure is explained plainly and still opens the form`() = chat {
        parser.throwWith = IllegalStateException("The AI model isn't imported yet.")
        controller.send("pay rent")
        settle()
        assertEquals(
            "Something went wrong on my side: the AI model isn't imported yet. Here's the form with what you said.",
            lastWingman(),
        )
        assertEquals(listOf("The AI model isn't imported yet."), log.rows.single().errors)
        assertFalse(controller.state.value.thinking)
    }

    @Test
    fun `a timeout offers Try again and the form, without popping the form up`() = chat {
        parser.throwWith = ModelTimeoutException("the model took too long to answer (over 45 s)")
        controller.send("pay rent")
        settle()
        val bubble = items.filterIsInstance<ChatItem.Wingman>().last()
        assertEquals(TIMEOUT_TEXT, bubble.text)
        assertEquals("pay rent", bubble.formTitle)
        assertEquals(RetryRequest("pay rent", null, null), bubble.retry)
        assertNull(withTimeoutOrNull(200) { controller.events.first() })
        assertEquals("fallback", log.rows.single().finalAction)
    }

    @Test
    fun `Try again sends the same message once more, without a second user bubble`() = chat {
        parser.throwWith = ModelTimeoutException("the model took too long to answer (over 45 s)")
        controller.send("pay rent")
        settle()
        val bubble = items.filterIsInstance<ChatItem.Wingman>().last()
        parser.throwWith = null
        parser.queue += ParseOutcome.Actions(listOf(AiAction.Query(QueryFilter.ALL)), emptyList())
        controller.retry(bubble.id)
        settle()
        assertEquals(listOf("pay rent", "pay rent"), parser.inputs)
        assertEquals(1, items.count { it is ChatItem.User })
        // The pill is gone from the old bubble, and the answer came.
        assertNull((items.first { it.id == bubble.id } as ChatItem.Wingman).retry)
        assertTrue(items.last() is ChatItem.Answer)
        assertFalse(controller.state.value.thinking)
        // A second tap on the same (now pill-less) bubble does nothing.
        controller.retry(bubble.id)
        settle()
        assertEquals(2, parser.inputs.size)
    }

    @Test
    fun `a new message switches off older Try again pills`() = chat {
        parser.throwWith = ModelTimeoutException("the model took too long to answer (over 45 s)")
        controller.send("pay rent")
        settle()
        val stale = items.filterIsInstance<ChatItem.Wingman>().last()
        parser.throwWith = null
        parser.queue += ParseOutcome.Actions(listOf(AiAction.Query(QueryFilter.ALL)), emptyList())
        controller.send("what's due")
        settle()
        assertNull((items.first { it.id == stale.id } as ChatItem.Wingman).retry)
        // And the old bubble can't be retried any more.
        controller.retry(stale.id)
        settle()
        assertEquals(listOf("pay rent", "what's due"), parser.inputs)
    }

    private class FakeMemory(private val answer: String?) : MemoryHook {
        val asked = mutableListOf<String>()
        override fun isHistoryQuestion(message: String) = message.startsWith("when did I last")
        override suspend fun answer(message: String): String? {
            asked += message
            return answer
        }
    }

    @Test
    fun `a history question is answered from memory, without the parser`() {
        val memory = FakeMemory("You last paid electricity on Mon 5 Oct.")
        chat(memory) {
            controller.send("when did I last pay electricity?")
            settle()
            assertEquals("You last paid electricity on Mon 5 Oct.", lastWingman())
            assertTrue(parser.inputs.isEmpty())
            assertEquals(listOf("when did I last pay electricity?"), memory.asked)
            assertEquals("answered:memory", log.rows.single().finalAction)
            assertFalse(controller.state.value.thinking)
        }
    }

    @Test
    fun `a history question with nothing to go on says so`() = chat(FakeMemory(null)) {
        controller.send("when did I last renew the passport?")
        settle()
        assertEquals(MEMORY_FALLBACK_TEXT, lastWingman())
        assertTrue(parser.inputs.isEmpty())
    }

    @Test
    fun `other messages still go to the parser when memory is on`() = chat(FakeMemory("never")) {
        parser.queue += ParseOutcome.Actions(listOf(AiAction.Query(QueryFilter.ALL)), emptyList())
        controller.send("what's due")
        settle()
        assertEquals(listOf("what's due"), parser.inputs)
    }

    @Test
    fun `a message while thinking is ignored`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(AiAction.Query(QueryFilter.ALL)), emptyList())
        controller.send("one")
        controller.send("two")
        settle()
        assertEquals(listOf("one"), parser.inputs)
        assertEquals(1, items.count { it is ChatItem.User })
    }

    @Test
    fun `a past date on a new task is flagged but can still be saved`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(createAction(due = LocalDate.of(2026, 10, 1), recurrence = null)), emptyList())
        controller.send("recharge was due on the 1st")
        settle()
        val proposal = cards().single().proposal as Proposal.Create
        assertTrue(proposal.card.pastDue)
        controller.confirm(cards().single().id)
        settle()
        assertEquals(CardStatus.Done("Saved."), cards().single().status)
    }

    @Test
    fun `Edit locks the card until the form is saved or comes back unsaved`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(createAction()), emptyList())
        controller.send("recharge on the 20th")
        settle()
        val id = cards().single().id
        controller.edit(id)
        settle()
        assertEquals(CardStatus.Editing, cards().single().status)
        // A quick tap on Save while the form is open does nothing (the form would save a second copy).
        controller.confirm(id)
        settle()
        assertEquals(OPEN.size, tasks.tasks.size)
        // Back from the form without saving: the card is usable again.
        controller.onResume()
        settle()
        assertEquals(CardStatus.Pending, cards().single().status)
        assertEquals("pending:create_task", log.rows.single().finalAction)
        controller.confirm(id)
        settle()
        assertEquals(CardStatus.Done("Saved."), cards().single().status)
    }

    @Test
    fun `failures are logged as failed with a reason`() = chat {
        parser.queue += ParseOutcome.Actions(
            listOf(
                createAction(title = "  "),
                AiAction.SnoozeTask(ELECTRICITY.id, LocalDateTime.of(2026, 10, 7, 9, 0)),
                AiAction.UpdateTask(WATER.id, TaskChanges(recurrence = "MONTHLY:05")),
            ),
            emptyList(),
        )
        controller.send("three things")
        settle()
        cards().forEach { controller.confirm(it.id) }
        settle()
        assertEquals(
            "failed:create_task (invalid); failed:snooze_task#15 (time passed); failed:update_task#34 (doesn't fit)",
            log.rows.single().finalAction,
        )
        assertTrue(cards().all { it.status is CardStatus.Failed })
    }

    @Test
    fun `a save that throws can be tried again`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(createAction()), emptyList())
        controller.send("recharge on the 20th")
        settle()
        val id = cards().single().id
        tasks.failNextAdd = true
        controller.confirm(id)
        settle()
        val failed = cards().single().status as CardStatus.Failed
        assertTrue(failed.retry)
        assertEquals("failed:create_task (IllegalStateException)", log.rows.single().finalAction)
        controller.confirm(id)
        settle()
        assertEquals(CardStatus.Done("Saved."), cards().single().status)
        assertEquals("saved:create_task#500", log.rows.single().finalAction)
    }

    @Test
    fun `a change card that threw can be retried too`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(AiAction.DeleteTask(CURD.id)), emptyList())
        controller.send("delete the curd reminder")
        settle()
        val id = cards().single().id
        val realTasks = tasks.tasks.toMap()
        tasks.tasks.clear() // get() finds nothing: a plain failure, no retry
        controller.confirm(id)
        settle()
        assertFalse((cards().single().status as CardStatus.Failed).retry)
        tasks.tasks.putAll(realTasks)
        controller.confirm(id) // refused: not retryable
        settle()
        assertTrue(CURD.id in tasks.tasks)
    }

    @Test
    fun `after a clarify the task keeps the combined sentence`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(AiAction.Clarify("Which one?")), emptyList())
        controller.send("recharge")
        settle()
        parser.queue += ParseOutcome.Actions(listOf(createAction()), emptyList())
        controller.send("the phone one")
        settle()
        controller.confirm(cards().single().id)
        settle()
        assertEquals("recharge - the phone one", tasks.tasks.getValue(500).sourceText)
    }

    @Test
    fun `a message over the limit isn't sent to the model`() = chat {
        controller.send("x".repeat(MAX_INPUT_CHARS + 1))
        settle()
        assertTrue(parser.inputs.isEmpty())
        assertTrue(log.rows.isEmpty())
        assertEquals(TOO_LONG_TEXT, lastWingman())
        assertFalse(controller.state.value.thinking)
    }

    @Test
    fun `a reply stopped by going to the background doesn't pop the form up`() = chat {
        parser.throwWith = BackgroundedException()
        controller.send("pay rent")
        settle()
        assertEquals(BACKGROUND_STOP_TEXT, lastWingman())
        assertEquals("stopped:background", log.rows.single().finalAction)
        assertNull(withTimeoutOrNull(200) { controller.events.first() })
    }
}
