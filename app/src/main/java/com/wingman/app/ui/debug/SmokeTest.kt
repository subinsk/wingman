package com.wingman.app.ui.debug

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.ParseOutcome
import com.wingman.app.ai.TaskRef
import com.wingman.app.domain.ALL_DAY_TIME
import com.wingman.app.ui.chat.wireType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.longOrNull
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One test sentence from `assets/ai/smoke.jsonl` (a slice of the laptop test set, same format). */
data class SmokeCase(
    val id: String,
    val category: String,
    val now: LocalDateTime,
    val tasks: List<TaskRef>,
    val input: String,
    /** The expected actions, in the spec's JSON; a value may be `{"$any": [...]}`. */
    val expected: JsonArray,
    /** Other complete answers that also count. */
    val alternatives: List<JsonArray> = emptyList(),
)

enum class SmokeOutcome {
    PASS,

    /** Asked a question or fell back to the form where an action was expected: costs a turn, harms nothing. */
    SAFE,

    /** A valid action that isn't the expected one: the bad case. */
    WRONG,
}

data class SmokeVerdict(val outcome: SmokeOutcome, val why: String? = null)

/**
 * Debug → "Run test sentences": the spec's M4 phone check, made easy. A simplified version of the laptop scorer
 * (`wingman-dev/ai/run_testset.py`): the number and type of actions, plus the key fields — kind, category, due,
 * time and recurrence for a new task (leadDays only when the case gives one), the task id, the snooze time, the
 * changed fields of an update, the query filter. Titles, importance, notes and question wording don't count.
 */
object SmokeTest {

    /** The test set's clocks are local times in this zone. */
    val ZONE: ZoneId = ZoneId.of("Asia/Kolkata")

    private val JSON = Json { ignoreUnknownKeys = true }
    private val MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
    private val HOUR_MINUTE: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

    fun parseCases(jsonl: String): List<SmokeCase> = jsonl.lineSequence()
        .map(String::trim)
        .filter(String::isNotEmpty)
        .map { line ->
            val o = JSON.parseToJsonElement(line).jsonObject
            SmokeCase(
                id = o.str("id"),
                category = o.str("category"),
                now = LocalDateTime.parse(o.str("now")),
                tasks = o.getValue("activeTasks").jsonArray.map { t ->
                    val task = t.jsonObject
                    val due = task["due"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content?.let(LocalDate::parse)
                    TaskRef(
                        id = task.getValue("id").jsonPrimitive.long,
                        title = task.str("title"),
                        dueAt = due?.atTime(ALL_DAY_TIME)?.atZone(ZONE)?.toInstant()?.toEpochMilli(),
                        allDay = true,
                    )
                },
                input = o.str("input"),
                expected = o.getValue("expected").jsonArray,
                alternatives = o["alternatives"]?.jsonArray?.map { it.jsonArray }.orEmpty(),
            )
        }
        .toList()

    fun context(case: SmokeCase): ParseContext = ParseContext(now = case.now.atZone(ZONE), activeTasks = case.tasks)

    fun score(case: SmokeCase, outcome: ParseOutcome): SmokeVerdict {
        val actions = when (outcome) {
            is ParseOutcome.Fallback -> return SmokeVerdict(SmokeOutcome.SAFE, "fallback: ${outcome.reason}")
            is ParseOutcome.Actions -> outcome.actions
        }
        val expectsClarify = case.expected.all { it.jsonObject.str("type") == "clarify" }
        if (actions.isNotEmpty() && actions.all { it is AiAction.Clarify }) {
            return if (expectsClarify) SmokeVerdict(SmokeOutcome.PASS) else SmokeVerdict(SmokeOutcome.SAFE, "asked instead")
        }
        val candidates = listOf(case.expected) + case.alternatives
        if (candidates.any { mismatch(it, actions) == null }) return SmokeVerdict(SmokeOutcome.PASS)
        return SmokeVerdict(SmokeOutcome.WRONG, mismatch(case.expected, actions))
    }

    /** Null when [actual] matches [expected] (order doesn't matter); otherwise the first reason it doesn't. */
    fun mismatch(expected: JsonArray, actual: List<AiAction>): String? {
        if (expected.size != actual.size) return "${actual.size} actions, expected ${expected.size}"
        val unused = actual.toMutableList()
        for (element in expected) {
            val want = element.jsonObject
            val hit = unused.firstOrNull { fieldMismatch(want, it) == null }
            if (hit == null) {
                val sameType = unused.firstOrNull { it.wireType() == want.str("type") }
                return sameType?.let { fieldMismatch(want, it) } ?: "no ${want.str("type")}"
            }
            unused.remove(hit)
        }
        return null
    }

    private fun fieldMismatch(want: JsonObject, action: AiAction): String? {
        val type = want.str("type")
        if (action.wireType() != type) return "type ${action.wireType()}, expected $type"
        fun check(field: String, actual: Any?): String? {
            val expected = want[field] ?: return null
            return if (valueMatches(expected, actual)) null else "$field ${actual ?: "null"}, expected $expected"
        }
        return when (action) {
            is AiAction.CreateTask -> check("kind", action.kind.name)
                ?: check("category", action.category.name)
                ?: check("due", action.due?.toString())
                ?: check("time", action.time?.format(HOUR_MINUTE))
                ?: check("recurrence", action.recurrence)
                ?: want["leadDays"]?.takeUnless { it is JsonNull }?.let { check("leadDays", action.leadDays) }
            is AiAction.CompleteTask -> check("taskId", action.taskId)
            is AiAction.DeleteTask -> check("taskId", action.taskId)
            is AiAction.SnoozeTask -> check("taskId", action.taskId) ?: check("until", action.until.format(MINUTE))
            is AiAction.UpdateTask -> check("taskId", action.taskId) ?: changesMismatch(want, action)
            is AiAction.Query -> check("filter", action.filter.wire)
            is AiAction.Clarify -> null
        }
    }

    private fun changesMismatch(want: JsonObject, action: AiAction.UpdateTask): String? {
        val expected = want["changes"]?.jsonObject ?: JsonObject(emptyMap())
        val c = action.changes
        val actual: Map<String, Any?> = mapOf(
            "title" to c.title,
            "kind" to c.kind?.name,
            "category" to c.category?.name,
            "importance" to c.importance,
            "due" to c.due?.toString(),
            "time" to c.time?.format(HOUR_MINUTE),
            "recurrence" to c.recurrence,
            "leadDays" to c.leadDays,
            "notes" to c.notes,
        )
        for ((key, value) in expected) {
            if (!valueMatches(value, actual[key])) return "changes.$key ${actual[key] ?: "null"}, expected $value"
        }
        // Titles and notes are wording; any other change nobody asked for is wrong.
        val extra = actual.filter { (key, value) -> value != null && key !in expected && key != "title" && key != "notes" }
        return extra.keys.firstOrNull()?.let { "unexpected change $it" }
    }

    private fun valueMatches(expected: JsonElement, actual: Any?): Boolean = when {
        expected is JsonObject && "\$any" in expected -> expected.getValue("\$any").jsonArray.any { valueMatches(it, actual) }
        expected is JsonNull -> actual == null
        expected is JsonPrimitive -> actual != null && (expected.content == actual.toString() ||
            (expected.longOrNull != null && expected.longOrNull == (actual as? Number)?.toLong()))
        else -> false
    }

    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content
}
