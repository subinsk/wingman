package com.wingman.app.ui.chat

import com.wingman.app.ai.BACKGROUNDED_MESSAGE
import com.wingman.app.ai.STUCK_MESSAGE
import org.junit.Assert.assertEquals
import org.junit.Test

class ChatFailureTest {

    @Test
    fun `a timeout with no answer is offered again`() {
        assertEquals(
            ChatFailure.TIMEOUT,
            failureKind(noOutput = true, errors = listOf("the model took too long to answer (over 45 s)")),
        )
    }

    @Test
    fun `a timeout on the retry after a bad first answer is not a plain timeout`() {
        // The model did answer once (badly), so the form is the better next step.
        assertEquals(
            ChatFailure.OTHER,
            failureKind(noOutput = false, errors = listOf("the model took too long to answer (over 45 s)")),
        )
    }

    @Test
    fun `stuck and background win over a timeout`() {
        assertEquals(ChatFailure.STUCK, failureKind(true, listOf("took too long", "Sorry, $STUCK_MESSAGE.")))
        assertEquals(ChatFailure.BACKGROUND, failureKind(true, listOf("took too long", BACKGROUNDED_MESSAGE)))
    }

    @Test
    fun `anything else is other`() {
        assertEquals(ChatFailure.OTHER, failureKind(true, listOf("The AI model isn't imported yet.")))
        assertEquals(ChatFailure.OTHER, failureKind(true, emptyList()))
        assertEquals(ChatFailure.OTHER, failureKind(false, emptyList()))
    }
}
