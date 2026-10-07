package com.wingman.app.ui.chat

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.AiParser
import com.wingman.app.ai.OffMainParser
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.QueryFilter
import com.wingman.app.ui.chat.ChatFixtures.CLOCK
import com.wingman.app.ui.chat.ChatFixtures.OPEN
import com.wingman.app.ui.chat.ChatFixtures.ZONE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OffMainParserTest {

    private val context = buildParseContext(OPEN, CLOCK.instant().atZone(ZONE))

    private class Recording : AiParser {
        var thread: Thread? = null
        var calls = 0

        override suspend fun parse(input: String, context: ParseContext): ParseOutcome {
            calls++
            thread = Thread.currentThread()
            return ParseOutcome.Actions(listOf(AiAction.Query(QueryFilter.ALL)), emptyList())
        }
    }

    @Test
    fun `parsing runs on the given dispatcher, not the caller's thread`() = runBlocking {
        val inner = Recording()
        OffMainParser(inner, Dispatchers.Default).parse("what's due?", context)
        assertNotEquals(Thread.currentThread(), inner.thread)
    }

    @Test
    fun `input far over the limit never reaches the model`() = runBlocking {
        val inner = Recording()
        val outcome = OffMainParser(inner).parse("x".repeat(OffMainParser.MAX_PARSER_INPUT_CHARS + 1), context)
        assertTrue(outcome is ParseOutcome.Fallback)
        assertEquals(0, inner.calls)
        // A clarify follow-up (message + reply + question) still fits.
        OffMainParser(inner).parse("x".repeat(1_000), context)
        assertEquals(1, inner.calls)
    }
}
