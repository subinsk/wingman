package com.wingman.app.ai.pipeline

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.LlmEngine
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.Prompt
import com.wingman.app.ai.TaskRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class DefaultAiParserTest {
    private val ctx = ParseContext(
        ZonedDateTime.of(2026, 10, 7, 14, 30, 0, 0, ZoneId.of("Asia/Kolkata")),
        listOf(TaskRef(12, "Pay rent", null, true), TaskRef(15, "Electricity bill", null, true)),
    )

    private class Scripted(vararg replies: suspend () -> String) : LlmEngine {
        private val queue = ArrayDeque(replies.toList())
        val prompts = mutableListOf<Prompt>()

        override suspend fun generate(prompt: Prompt): String {
            prompts += prompt
            return queue.removeFirst().invoke()
        }
    }

    private fun parse(engine: LlmEngine, input: String = "electricity bill paid", timeout: Long = 1_000) =
        runBlocking { DefaultAiParser(engine, DefaultParsePipeline(), timeout).parse(input, ctx) }

    @Test
    fun `valid first reply needs one call`() {
        val engine = Scripted({ """{"actions":[{"type":"complete_task","taskId":15}]}""" })
        assertEquals(ParseOutcome.Actions(listOf(AiAction.CompleteTask(15)), emptyList()), parse(engine))
        assertEquals(1, engine.prompts.size)
        assertEquals(PromptText.SYSTEM, engine.prompts[0].system)
        assertTrue(engine.prompts[0].user.endsWith("User: electricity bill paid"))
        assertTrue("15 | Electricity bill | -" in engine.prompts[0].user)
    }

    @Test
    fun `invalid first reply is retried once with the errors`() {
        val engine = Scripted(
            { """{"actions":[{"type":"complete_task","taskId":99}]}""" },
            { """{"actions":[{"type":"complete_task","taskId":15}]}""" },
        )
        assertEquals(ParseOutcome.Actions(listOf(AiAction.CompleteTask(15)), emptyList()), parse(engine))
        val retry = engine.prompts[1].user
        assertTrue(retry.startsWith(engine.prompts[0].user))
        assertTrue("""{"actions":[{"type":"complete_task","taskId":99}]}""" in retry)
        assertTrue(
            retry.endsWith(
                "That output was rejected: action 0: taskId 99 is not an active task. Reply with the corrected JSON object only.",
            ),
        )
    }

    @Test
    fun `still invalid after the retry falls back to the manual form`() {
        val engine = Scripted({ "no idea" }, { "still no idea" })
        val out = parse(engine) as ParseOutcome.Fallback
        assertEquals("electricity bill paid", out.input)
        assertEquals("invalid after retry: no JSON found", out.reason)
        assertEquals(2, engine.prompts.size)
    }

    @Test
    fun `engine failure or timeout falls back without a retry`() {
        val failing = Scripted({ throw IllegalStateException("GPU lost") })
        assertEquals(ParseOutcome.Fallback("electricity bill paid", "engine error: GPU lost"), parse(failing))
        val hanging = Scripted({ awaitCancellation() })
        val out = parse(hanging, timeout = 50) as ParseOutcome.Fallback
        assertTrue(out.reason.startsWith("timeout"))
        assertEquals(1, hanging.prompts.size)
        val retryHangs = Scripted({ "nope" }, { awaitCancellation() })
        assertTrue((parse(retryHangs, timeout = 50) as ParseOutcome.Fallback).reason.startsWith("timeout"))
    }

    @Test
    fun `caller cancellation is not turned into a fallback`() = runBlocking {
        var result: ParseOutcome? = null
        var cancelled = false
        val job = launch {
            try {
                result = DefaultAiParser(Scripted({ awaitCancellation() }), DefaultParsePipeline(), 10_000).parse("x", ctx)
            } catch (e: CancellationException) {
                cancelled = true
                throw e
            }
        }
        yield()
        job.cancel()
        job.join()
        assertTrue(cancelled)
        assertEquals(null, result)
    }

    @Test
    fun `guard rewrites come back as notes`() {
        val engine = Scripted({ """{"actions":[{"type":"complete_task","taskId":15}]}""" })
        val out = parse(engine, input = "bill paid") as ParseOutcome.Actions
        assertEquals(listOf(AiAction.Clarify(com.wingman.app.ai.pipeline.v4.TaskReferenceResolution.NOT_FOUND)), out.actions)
        assertEquals(1, out.notes.size)
    }

    @Test
    fun `past due dates are warnings, not errors`() {
        val actions = listOf(
            AiAction.CreateTask("X", com.wingman.app.domain.TaskKind.TASK, com.wingman.app.domain.Category.OTHER, 2,
                java.time.LocalDate.of(2026, 10, 1), null, null, null, null),
        )
        assertEquals(listOf("action 0: due 2026-10-01 is in the past"), DefaultParsePipeline.warnings(actions, ctx))
    }
}
