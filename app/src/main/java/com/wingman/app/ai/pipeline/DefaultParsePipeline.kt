package com.wingman.app.ai.pipeline

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.ParsePipeline
import com.wingman.app.ai.PipelineResult
import com.wingman.app.ai.Prompt
import com.wingman.app.ai.pipeline.v4.NumberWords
import com.wingman.app.ai.pipeline.v4.Resolver
import java.time.LocalDateTime
import javax.inject.Inject

/**
 * One frozen version of the code around the model. The prompt is v2 in both; they differ in the harness's
 * normalize rules (N1–N4) and in the post-checks. [hash] is the laptop's `pipeline_hash.py` value.
 */
class PipelineConfig(
    val name: String,
    val hash: String,
    val normalizeV4: Boolean,
    val postChecks: PostChecks,
    val hints: (String, LocalDateTime) -> String,
) {
    companion object {
        val V2 = PipelineConfig("v2", PromptText.PIPELINE_HASH, normalizeV4 = false, PostChecks.V2, Hints::hints)
        val V4 = PipelineConfig("v4", "0d74e0b3e68b23ca", normalizeV4 = true, PostChecks.V4, Resolver::hints)

        /** v4 plus number words (W1) and title cleanup (T1); Kotlin-only, so it has no laptop hash. */
        val V41 = PipelineConfig("v4.1", "v4+W1+T1", normalizeV4 = true, PostChecks.V41) { text, now ->
            Resolver.hints(NumberWords.digitize(text), now)
        }
    }
}

/**
 * The frozen laptop pipeline in plain Kotlin: prompt → (model) → normalize → validate → post-checks.
 * The app ships [PipelineConfig.V41] (v4 plus two Kotlin rules); parity with the Python harness is checked by `ParityTest` on the
 * recorded model outputs of both versions.
 */
class DefaultParsePipeline(private val config: PipelineConfig) : ParsePipeline {
    @Inject constructor() : this(PipelineConfig.V41)

    override fun buildPrompt(input: String, context: ParseContext): Prompt = Prompt(
        system = PromptText.SYSTEM,
        user = ContextRenderer.render(PromptText.USER_TEMPLATE, input, context, config.hints),
    )

    /**
     * The harness retried inside the same conversation (user turn, model reply, then the retry message).
     * [Prompt] carries a single user turn, so the earlier exchange is quoted into it.
     */
    override fun retryPrompt(input: String, context: ParseContext, previousOutput: String, errors: List<String>): Prompt {
        val first = buildPrompt(input, context)
        return first.copy(
            user = first.user + "\n\nYour previous reply:\n" + previousOutput.trim() + "\n\n" + PromptText.retryMessage(errors),
        )
    }

    override fun interpret(input: String, context: ParseContext, rawOutput: String): PipelineResult {
        val obj = when (val n = Normalizer.normalize(rawOutput, config.normalizeV4)) {
            is Normalizer.Result.Error -> return PipelineResult.Invalid(listOf(n.message))
            is Normalizer.Result.Ok -> n.obj
        }
        val now = context.now.toLocalDateTime()
        val report = ActionValidator.validate(obj, context.activeTasks, now)
        if (report.errors.isNotEmpty()) return PipelineResult.Invalid(report.errors)
        val checked = config.postChecks.apply(ActionValidator.toActions(obj), CheckContext(input, context.activeTasks, now))
        if (checked.errors.isNotEmpty()) return PipelineResult.Invalid(checked.errors)
        return PipelineResult.Ok(checked.actions, checked.notes)
    }

    companion object {
        /**
         * Confirmation-card warnings for final actions: a due date before today or a snooze time in the
         * past (the harness reports these as warnings, never errors).
         */
        fun warnings(actions: List<AiAction>, context: ParseContext): List<String> {
            val now = context.now.toLocalDateTime()
            return actions.mapIndexedNotNull { i, a ->
                when {
                    a is AiAction.CreateTask && a.due != null && a.due < now.toLocalDate() -> "action $i: due ${a.due} is in the past"
                    a is AiAction.UpdateTask && a.changes.due != null && a.changes.due < now.toLocalDate() ->
                        "action $i: due ${a.changes.due} is in the past"
                    a is AiAction.SnoozeTask && a.until < now -> "action $i: snooze time is in the past"
                    else -> null
                }
            }
        }
    }
}
