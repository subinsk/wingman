package com.wingman.app.ai

import com.wingman.app.domain.Category
import com.wingman.app.domain.TaskKind
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime

// The contract between the pure parsing pipeline (prompt, hints, normalize, validate, guards) and the
// Android side (LiteRT-LM engine, chat, confirmation card). Plain Kotlin, no Android imports.
// The model only proposes these; deterministic code validates, confirms with the user, saves and schedules.

/** One validated action, mirroring the spec's JSON schema (`wingman-dev/ai/actions.schema.json`). */
sealed interface AiAction {
    data class CreateTask(
        val title: String,
        val kind: TaskKind,
        val category: Category,
        val importance: Int,
        val due: LocalDate?,
        val time: LocalTime?,
        /** Strict app format (see `domain/Recurrence.kt`), already normalized. */
        val recurrence: String?,
        /** Null means "use the default lead time for this kind/category". */
        val leadDays: Int?,
        val notes: String?,
    ) : AiAction

    data class CompleteTask(val taskId: Long) : AiAction

    data class SnoozeTask(val taskId: Long, val until: LocalDateTime) : AiAction

    /** Only the fields the user asked to change are non-null. */
    data class UpdateTask(val taskId: Long, val changes: TaskChanges) : AiAction

    data class DeleteTask(val taskId: Long) : AiAction

    data class Query(val filter: QueryFilter) : AiAction

    data class Clarify(val question: String) : AiAction
}

data class TaskChanges(
    val title: String? = null,
    val kind: TaskKind? = null,
    val category: Category? = null,
    val importance: Int? = null,
    val due: LocalDate? = null,
    val time: LocalTime? = null,
    val recurrence: String? = null,
    val leadDays: Int? = null,
    val notes: String? = null,
)

/** Mirrors the schema's query filter enum; [wire] is the JSON value. */
enum class QueryFilter(val wire: String) {
    DUE_TODAY("due_today"),
    DUE_TOMORROW("due_tomorrow"),
    DUE_THIS_WEEK("due_this_week"),
    DUE_NEXT_WEEK("due_next_week"),
    DUE_THIS_MONTH("due_this_month"),
    OVERDUE("overdue"),
    ALL("all"),
    ;

    companion object {
        fun fromWire(value: String): QueryFilter? = entries.firstOrNull { it.wire == value }
    }
}

/** An open task as the model sees it in the context block. */
data class TaskRef(val id: Long, val title: String, val dueAt: Long?, val allDay: Boolean)

/** Everything the prompt needs besides the user's message. [now] carries the device zone. */
data class ParseContext(val now: ZonedDateTime, val activeTasks: List<TaskRef>)

/** System + user turn for one model call. */
data class Prompt(val system: String, val user: String)

/** What the pipeline made of one raw model output. */
sealed interface PipelineResult {
    /** Valid actions after normalize, validate, fill-from-hints and guards. [notes] explains guard rewrites. */
    data class Ok(val actions: List<AiAction>, val notes: List<String> = emptyList()) : PipelineResult

    /** Unusable output; [errors] are fed back to the model on the single retry. */
    data class Invalid(val errors: List<String>) : PipelineResult
}

/** The pure pipeline (implemented in `ai/pipeline`), ported from `wingman-dev/ai` (frozen prompt v2 + prepass). */
interface ParsePipeline {
    fun buildPrompt(input: String, context: ParseContext): Prompt

    /** The retry prompt: the same conversation plus the validation errors from the first attempt. */
    fun retryPrompt(input: String, context: ParseContext, previousOutput: String, errors: List<String>): Prompt

    fun interpret(input: String, context: ParseContext, rawOutput: String): PipelineResult
}

/** Text in, text out. The Android implementation wraps LiteRT-LM; tests use a fake. */
interface LlmEngine {
    /** One fresh conversation per call. Throws on failure; honours coroutine cancellation (cancelProcess). */
    suspend fun generate(prompt: Prompt): String
}

/** The outcome of parsing one message end to end (prompt → model → interpret → maybe retry). */
sealed interface ParseOutcome {
    data class Actions(val actions: List<AiAction>, val notes: List<String>) : ParseOutcome

    /** Still invalid after the retry, or the model failed: open the manual form prefilled with [input]. */
    data class Fallback(val input: String, val reason: String) : ParseOutcome
}

/** The spec's `AiParser`: put the model behind this so a fake can be used in tests. */
interface AiParser {
    suspend fun parse(input: String, context: ParseContext): ParseOutcome
}
