package com.wingman.app.ai.pipeline

import com.wingman.app.ai.AiParser
import com.wingman.app.ai.LlmEngine
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.ParsePipeline
import com.wingman.app.ai.PipelineResult
import com.wingman.app.ai.Prompt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import javax.inject.Inject

/**
 * Prompt → generate → interpret, with one retry that feeds the validator's errors back, then the manual
 * form ([ParseOutcome.Fallback]) if it's still invalid, or if the engine throws or takes longer than
 * [timeoutMillis] per call. The timeout cancels the [LlmEngine.generate] coroutine, which must stop native
 * generation (`cancelProcess`). Cancellation of the caller is rethrown, never turned into a fallback.
 */
class DefaultAiParser(
    private val engine: LlmEngine,
    private val pipeline: ParsePipeline,
    private val timeoutMillis: Long,
) : AiParser {
    @Inject constructor(engine: LlmEngine, pipeline: ParsePipeline) : this(engine, pipeline, GENERATE_TIMEOUT_MILLIS)

    override suspend fun parse(input: String, context: ParseContext): ParseOutcome {
        val first = when (val g = generate(pipeline.buildPrompt(input, context))) {
            is Generated.Failed -> return ParseOutcome.Fallback(input, g.reason)
            is Generated.Text -> g.text
        }
        val errors = when (val r = interpret(input, context, first)) {
            is PipelineResult.Ok -> return ParseOutcome.Actions(r.actions, r.notes)
            is PipelineResult.Invalid -> r.errors
        }
        val second = when (val g = generate(pipeline.retryPrompt(input, context, first, errors))) {
            is Generated.Failed -> return ParseOutcome.Fallback(input, g.reason)
            is Generated.Text -> g.text
        }
        return when (val r = interpret(input, context, second)) {
            is PipelineResult.Ok -> ParseOutcome.Actions(r.actions, r.notes)
            is PipelineResult.Invalid -> ParseOutcome.Fallback(input, "invalid after retry: " + r.errors.joinToString("; "))
        }
    }

    private sealed interface Generated {
        data class Text(val text: String) : Generated

        data class Failed(val reason: String) : Generated
    }

    private suspend fun generate(prompt: Prompt): Generated = try {
        Generated.Text(withTimeout(timeoutMillis) { engine.generate(prompt) })
    } catch (_: TimeoutCancellationException) {
        Generated.Failed("timeout after ${timeoutMillis / 1000} s")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Generated.Failed("engine error: ${e.message ?: e::class.simpleName}")
    }

    /** The pipeline is pure and shouldn't throw; if it ever does, treat it like unusable output. */
    private fun interpret(input: String, context: ParseContext, raw: String): PipelineResult = try {
        pipeline.interpret(input, context, raw)
    } catch (e: RuntimeException) {
        PipelineResult.Invalid(listOf("internal error: ${e::class.simpleName}"))
    }

    companion object {
        /** Per model call. The laptop harness used 90 s on a desktop CPU; replies there took 13 s on average. */
        const val GENERATE_TIMEOUT_MILLIS = 45_000L
    }
}
