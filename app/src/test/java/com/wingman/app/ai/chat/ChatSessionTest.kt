package com.wingman.app.ai.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ChatSessionTest {

    private fun session(system: String = "sys") = ChatSession(system = { system })

    @Test
    fun `requests carry the system prompt, the history and the message`() {
        val s = session()
        val first = s.prepare("hi").request
        assertEquals("sys", first.system)
        assertEquals(emptyList<ChatTurn>(), first.history)
        assertEquals("hi", first.message)
        s.commit(first, "hello!")
        val second = s.prepare("how are you?").request
        assertEquals(listOf(ChatTurn("hi", "hello!")), second.history)
        assertEquals(first.conversationId, second.conversationId)
    }

    @Test
    fun `new chat clears the history and starts a new conversation`() {
        val s = session()
        val r = s.prepare("hi").request
        s.commit(r, "hello")
        s.reset()
        val next = s.prepare("again").request
        assertTrue(next.history.isEmpty())
        assertNotEquals(r.conversationId, next.conversationId)
        // A reply from before the reset is dropped.
        s.commit(r, "late")
        assertTrue(s.turns.isEmpty())
    }

    @Test
    fun `conversation ids are unique across sessions`() {
        assertNotEquals(session().conversationId, session().conversationId)
    }

    @Test
    fun `nothing is trimmed while it fits`() {
        val s = session()
        repeat(3) { i ->
            val p = s.prepare("question $i")
            assertFalse(p.trimmed)
            s.commit(p.request, "answer $i")
        }
        assertEquals(3, s.turns.size)
    }

    @Test
    fun `near the context window it restarts from the last few turns`() {
        val s = session()
        val longReply = "x".repeat(2_000) // about 500 tokens each
        repeat(7) { i -> s.commit(s.prepare("q$i").request, longReply) }
        val before = s.conversationId
        val p = s.prepare("one more")
        assertTrue(p.trimmed)
        assertTrue(p.request.history.size <= ChatSession.KEEP_TURNS)
        assertEquals("q6", p.request.history.last().user)
        assertNotEquals(before, p.request.conversationId)
        assertTrue(s.estimate("one more") <= s.inputBudget())
    }

    @Test
    fun `turns that still don't fit are dropped too`() {
        val s = ChatSession(system = { "sys" }, keepTurns = 4)
        val huge = "y".repeat(5_000) // about 1,250 tokens each
        repeat(4) { i -> s.commit(s.prepare("q$i").request, huge) }
        val p = s.prepare("next")
        assertTrue(p.trimmed)
        assertEquals(listOf("q2", "q3"), p.request.history.map { it.user })
    }

    @Test
    fun `the model's own token count is trusted when it's higher`() {
        val s = session()
        val r = s.prepare("hi").request
        s.commit(r, "short", tokenCount = 3_500)
        val p = s.prepare("and?")
        assertTrue(p.trimmed)
        assertTrue(p.request.history.isEmpty())
    }

    @Test
    fun `about four characters a token`() {
        assertEquals(0, ChatSession.estimateTokens(""))
        assertEquals(1, ChatSession.estimateTokens("abcd"))
        assertEquals(2, ChatSession.estimateTokens("abcde"))
        assertEquals(3_328, ChatSession(system = { "" }).inputBudget())
    }

    @Test
    fun `the system prompt says what Wingman can and can't do`() {
        val prompt = chatSystemPrompt(LocalDate.of(2026, 11, 2))
        assertTrue(prompt.contains("Monday, 2 November 2026"))
        listOf("offline", "no internet", "not sure", "short", "remind me", "can't see or change").forEach {
            assertTrue("missing: $it", prompt.contains(it))
        }
    }
}
