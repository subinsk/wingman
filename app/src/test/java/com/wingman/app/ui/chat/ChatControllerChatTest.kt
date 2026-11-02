package com.wingman.app.ui.chat

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.AiParser
import com.wingman.app.ai.ModelTimeoutException
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.chat.ChatEnd
import com.wingman.app.ai.chat.ChatModel
import com.wingman.app.ai.chat.ChatReply
import com.wingman.app.ai.chat.ChatRequest
import com.wingman.app.ai.chat.ChatTurn
import com.wingman.app.data.ActionLog
import com.wingman.app.data.CompletionUndo
import com.wingman.app.domain.Category
import com.wingman.app.domain.Importance
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.TaskStatus
import com.wingman.app.ui.chat.ChatFixtures.CLOCK
import com.wingman.app.ui.chat.ChatFixtures.OPEN
import com.wingman.app.ui.chat.ChatFixtures.ZONE
import com.wingman.app.ui.tasks.CompletedEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import kotlin.coroutines.EmptyCoroutineContext

/** General chat in [ChatController]: routing, streaming, Stop, New chat, the pills, and that nothing is written. */
class ChatControllerChatTest {

    private class FakeChat : ChatModel {
        val requests = mutableListOf<ChatRequest>()
        var chunks = listOf("**SIP**", " is monthly.")
        var end = ChatEnd.DONE
        var throwWith: Exception? = null

        /** When set, the reply waits here after its first chunk (so Stop can land mid-reply). */
        var gate: CompletableDeferred<Unit>? = null
        var released = 0

        override suspend fun reply(request: ChatRequest, onPartial: (String) -> Unit): ChatReply {
            requests += request
            throwWith?.let { throw it }
            var text = ""
            chunks.forEachIndexed { i, chunk ->
                text += chunk
                onPartial(text)
                if (i == 0) gate?.await()
            }
            return ChatReply(text, end)
        }

        override fun release() {
            released++
        }
    }

    private class ScriptedParser : AiParser {
        val inputs = mutableListOf<String>()
        val queue = ArrayDeque<ParseOutcome>()

        override suspend fun parse(input: String, context: ParseContext): ParseOutcome {
            inputs += input
            return queue.removeFirstOrNull() ?: ParseOutcome.Actions(listOf(AiAction.Clarify("Which one?")), emptyList())
        }
    }

    private class FakeTasks(initial: List<Task>) : ChatTasks {
        val tasks = initial.associateBy { it.id }.toMutableMap()
        var writes = 0

        override suspend fun openTasks() = tasks.values.filter { it.status == TaskStatus.ACTIVE || it.status == TaskStatus.SNOOZED }
        override suspend fun get(id: Long) = tasks[id]
        override suspend fun add(task: Task): Long {
            writes++
            tasks[900] = task.copy(id = 900)
            return 900
        }
        override suspend fun update(task: Task): Boolean = true.also { writes++ }
        override suspend fun delete(id: Long) {
            writes++
        }
        override suspend fun snooze(id: Long, until: Instant): Task? = null.also { writes++ }
        override suspend fun complete(id: Long, seenUpdatedAt: Long): CompletedEvent? = null.also { writes++ }
        override suspend fun undo(undo: CompletionUndo): Boolean = false
    }

    private class FakeLog : ActionLog {
        data class Row(val input: String, val outputs: List<String>, val errors: List<String>, val parsedOk: Boolean, val finalAction: String?)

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

        override suspend fun setFinalAction(id: Long, finalAction: String) {}
    }

    private val model = FakeChat()
    private val parser = ScriptedParser()
    private val tasks = FakeTasks(OPEN)
    private val log = FakeLog()

    private fun chat(block: suspend Harness.() -> Unit) = runBlocking {
        val job = Job()
        val controller = ChatController(
            CoroutineScope(coroutineContext + job), parser, tasks, log, CLOCK, { ZONE }, { _, _ -> }, EmptyCoroutineContext,
            memory = null, chat = model,
        )
        Harness(controller).block()
        job.cancel()
    }

    private class Harness(val controller: ChatController) {
        /** Lets launched work run (a reply held at the fake's gate stays suspended there). */
        suspend fun settle() {
            repeat(100) { yield() }
        }

        val state get() = controller.state.value
        val items get() = state.items
        fun replies() = items.filterIsInstance<ChatItem.Reply>()
    }

    private fun create(title: String) =
        AiAction.CreateTask(title, TaskKind.TASK, Category.OTHER, Importance.NORMAL, LocalDate.of(2026, 10, 9), null, null, null, null)

    @Test
    fun `a general question streams into a reply, nothing is saved and the log has no text`() = chat {
        controller.send("Explain SIP vs FD")
        assertTrue(state.thinking)
        settle()
        assertTrue(parser.inputs.isEmpty())
        val reply = replies().single()
        assertEquals("**SIP** is monthly.", reply.text)
        assertEquals("Explain SIP vs FD", reply.prompt)
        assertFalse(reply.streaming)
        assertNull(reply.note)
        assertTrue(reply.offerTask)
        assertFalse(state.busy)
        assertEquals(0, tasks.writes)
        assertEquals(listOf(FakeLog.Row("", emptyList(), emptyList(), true, "chat")), log.rows)
        assertEquals("Explain SIP vs FD", model.requests.single().message)
        assertTrue(model.requests.single().system.contains("offline"))
    }

    @Test
    fun `a task message still goes to the parser`() = chat {
        parser.queue += ParseOutcome.Actions(listOf(create("Pay rent")), emptyList())
        controller.send("pay rent on the 5th every month")
        settle()
        assertEquals(listOf("pay rent on the 5th every month"), parser.inputs)
        assertTrue(model.requests.isEmpty())
        assertEquals(1, items.filterIsInstance<ChatItem.Card>().size)
    }

    @Test
    fun `just chat sends even task-like messages to chat`() = chat {
        controller.setJustChat(true)
        controller.send("pay rent on the 5th")
        settle()
        assertTrue(parser.inputs.isEmpty())
        assertEquals("pay rent on the 5th", model.requests.single().message)
        controller.setJustChat(false)
        controller.send("pay rent on the 5th")
        settle()
        assertEquals(1, parser.inputs.size)
    }

    @Test
    fun `the typing dots come first, then the bubble streams, then Stop keeps what came`() = chat {
        val gate = CompletableDeferred<Unit>()
        model.gate = gate
        controller.send("tell me a joke")
        assertTrue(state.thinking)
        settle()
        val streaming = replies().single()
        assertTrue(streaming.streaming)
        assertEquals("**SIP**", streaming.text)
        assertFalse(state.thinking)
        assertTrue(state.generating)

        controller.send("another") // waits: one message at a time
        settle()
        assertEquals(1, items.count { it is ChatItem.User })

        controller.stop()
        settle()
        val stopped = replies().single()
        assertFalse(stopped.streaming)
        assertEquals(STOPPED_NOTE, stopped.note)
        assertEquals("**SIP**", stopped.text)
        assertFalse(state.busy)
        assertFalse(log.rows.single().parsedOk)

        // The partial reply is part of the history now.
        model.gate = null
        controller.send("and another?")
        settle()
        assertEquals(listOf(ChatTurn("tell me a joke", "**SIP**")), model.requests.last().history)
    }

    @Test
    fun `stop before any text says so`() = chat {
        model.chunks = emptyList()
        model.end = ChatEnd.STOPPED
        controller.send("tell me a joke")
        settle()
        assertTrue(replies().isEmpty())
        assertEquals(STOPPED_EMPTY_TEXT, items.filterIsInstance<ChatItem.Wingman>().last().text)
    }

    @Test
    fun `follow-ups carry the history in one conversation`() = chat {
        controller.send("what is a mutual fund?")
        settle()
        controller.send("and an index fund?")
        settle()
        val (first, second) = model.requests
        assertEquals(first.conversationId, second.conversationId)
        assertEquals(listOf(ChatTurn("what is a mutual fund?", "**SIP** is monthly.")), second.history)
    }

    @Test
    fun `a time cap keeps the text with a note`() = chat {
        model.end = ChatEnd.TIME_CAP
        controller.send("write a long poem")
        settle()
        assertEquals(TIME_CAP_NOTE, replies().single().note)
    }

    @Test
    fun `new chat clears the screen and the conversation`() = chat {
        controller.setJustChat(true)
        controller.send("hi")
        settle()
        val firstId = model.requests.single().conversationId
        controller.newChat()
        assertTrue(items.isEmpty())
        assertTrue(state.justChat) // the toggle stays
        assertEquals(1, model.released)
        controller.send("hello again")
        settle()
        val next = model.requests.last()
        assertTrue(next.history.isEmpty())
        assertNotEquals(firstId, next.conversationId)
    }

    @Test
    fun `new chat mid-reply leaves nothing of the old reply behind`() = chat {
        model.gate = CompletableDeferred()
        controller.send("tell me a story")
        settle()
        assertTrue(state.generating)
        controller.newChat()
        settle()
        assertTrue(items.isEmpty())
        assertFalse(state.busy)
    }

    @Test
    fun `a clarify offers to ask it as a question, which goes to chat`() = chat {
        controller.send("bill paid") // the parser asks "Which one?"
        settle()
        val clarify = items.filterIsInstance<ChatItem.Wingman>().last()
        assertEquals("Which one?", clarify.text)
        assertEquals("bill paid", clarify.chatInstead)
        assertEquals("Which one?", state.pendingQuestion)

        controller.askAsChat(clarify.id)
        settle()
        assertEquals("bill paid", model.requests.single().message)
        assertNull(state.pendingQuestion)
        assertNull((items.first { it.id == clarify.id } as ChatItem.Wingman).chatInstead)
        assertEquals(1, replies().size)
    }

    @Test
    fun `a reply to a clarify question goes to the parser, even if it looks like chat`() = chat {
        controller.send("bill paid")
        settle()
        controller.send("hello")
        settle()
        assertEquals(2, parser.inputs.size)
        assertTrue(parser.inputs.last().startsWith("bill paid - hello"))
        assertTrue(model.requests.isEmpty())
    }

    @Test
    fun `make it a task sends the message through the parser to a card`() = chat {
        controller.send("what is a good time to water plants?")
        settle()
        assertTrue(parser.inputs.isEmpty())
        parser.queue += ParseOutcome.Actions(listOf(create("Water the plants")), emptyList())
        val reply = replies().single()
        controller.makeTask(reply.id)
        settle()
        assertEquals(listOf("what is a good time to water plants?"), parser.inputs)
        assertFalse(replies().single().offerTask)
        assertEquals(1, items.filterIsInstance<ChatItem.Card>().size)
        assertEquals(0, tasks.writes) // still waits for the card's tap
    }

    @Test
    fun `a chat timeout offers try again, which asks the chat model again`() = chat {
        model.throwWith = ModelTimeoutException("the model took too long to answer (over 45 s)")
        controller.send("why is the sky blue?")
        settle()
        val failed = items.filterIsInstance<ChatItem.Wingman>().last()
        assertEquals(TIMEOUT_TEXT, failed.text)
        assertTrue(failed.retry!!.chat)
        assertNull(failed.formTitle)

        model.throwWith = null
        controller.retry(failed.id)
        settle()
        assertEquals(2, model.requests.size)
        assertTrue(parser.inputs.isEmpty())
        assertEquals(1, replies().size)
    }

    @Test
    fun `other chat failures are plain words and never open the form`() = chat {
        model.throwWith = IllegalStateException("The AI model isn't loaded.")
        controller.send("why is the sky blue?")
        settle()
        assertEquals("Something went wrong on my side: the AI model isn't loaded.", items.filterIsInstance<ChatItem.Wingman>().last().text)
    }

    @Test
    fun `a voice transcript is routed the same way`() = chat {
        controller.send("tell me a joke", fromVoice = true)
        settle()
        assertTrue((items.first() as ChatItem.User).fromVoice)
        assertEquals(1, model.requests.size)
        parser.queue += ParseOutcome.Actions(listOf(create("Call mom")), emptyList())
        controller.send("remind me to call mom at 6", fromVoice = true)
        settle()
        assertEquals(1, parser.inputs.size)
    }

    @Test
    fun `history trimming shows a quiet note`() = chat {
        model.chunks = listOf("z".repeat(2_000))
        controller.setJustChat(true)
        repeat(8) { i ->
            controller.send("question $i")
            settle()
        }
        assertEquals(TRIMMED_TEXT, items.filterIsInstance<ChatItem.Notice>().first().text)
        assertTrue(model.requests.last().history.size <= 4)
    }
}
