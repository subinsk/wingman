package com.wingman.app.ai.pipeline

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.QueryFilter
import com.wingman.app.ai.TaskChanges
import com.wingman.app.ai.TaskRef
import com.wingman.app.domain.Category
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.TaskKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle

/**
 * Port of the harness's `validate()`: each action is checked against the schema variant for its own
 * `type` (`wingman-dev/ai/actions.schema.json`), with jsonschema's messages so retry prompts read the
 * same, then real dates, `Recurrence.parse`, task ids in the active list, and "update changes something".
 * A past due date or snooze time is only a warning (the confirmation card shows it).
 */
internal object ActionValidator {
    data class Report(val errors: List<String>, val warnings: List<String>)

    // ---- the schema, as data (property order = the schema's, which is jsonschema's error order)

    private sealed interface Rule

    private data object Const : Rule

    private data class Str(val min: Int? = null, val max: Int? = null, val pattern: String? = null) : Rule

    private data class Enum(val values: List<JsonPrimitive>) : Rule

    private data object Integer : Rule

    /** anyOf [the inner rule, null]. */
    private data class Nullable(val inner: Rule) : Rule

    private data class IntRange(val min: Int, val max: Int) : Rule

    private data class Obj(val props: List<Pair<String, Rule>>, val required: List<String>) : Rule

    private const val DATE = "^\\d{4}-\\d{2}-\\d{2}$"
    private const val TIME = "^([01]\\d|2[0-3]):[0-5]\\d$"
    private const val UNTIL = "^\\d{4}-\\d{2}-\\d{2}T([01]\\d|2[0-3]):[0-5]\\d$"
    private const val RECURRENCE = "^(DAILY|MONTHLY:LAST|MONTHLY:([1-9]|[12][0-9]|3[01])|YEARLY:(0[1-9]|1[0-2])-(0[1-9]|[12][0-9]|3[01])|" +
        "WEEKLY:(MON(,TUE)?(,WED)?(,THU)?(,FRI)?(,SAT)?(,SUN)?|TUE(,WED)?(,THU)?(,FRI)?(,SAT)?(,SUN)?|WED(,THU)?(,FRI)?(,SAT)?(,SUN)?|" +
        "THU(,FRI)?(,SAT)?(,SUN)?|FRI(,SAT)?(,SUN)?|SAT(,SUN)?|SUN))$"

    private val KIND = Enum(listOf("TASK", "BILL", "EXPIRY").map(::JsonPrimitive))
    private val CATEGORY = Enum(listOf("BILLS", "GROCERY", "HEALTH", "DOCUMENTS", "WORK", "PERSONAL", "OTHER").map(::JsonPrimitive))
    private val IMPORTANCE = Enum(listOf(1, 2, 3).map { JsonPrimitive(it) })
    private val TASK_FIELDS: List<Pair<String, Rule>> = listOf(
        "title" to Str(min = 1, max = 80),
        "kind" to KIND,
        "category" to CATEGORY,
        "importance" to IMPORTANCE,
        "due" to Nullable(Str(pattern = DATE)),
        "time" to Nullable(Str(pattern = TIME)),
        "recurrence" to Nullable(Str(pattern = RECURRENCE)),
        "leadDays" to Nullable(IntRange(0, 60)),
        "notes" to Nullable(Str(max = 200)),
    )

    private val VARIANTS: Map<String, Obj> = mapOf(
        "create_task" to Obj(
            listOf("type" to Const) + TASK_FIELDS,
            listOf("type", "title", "kind", "category", "importance", "due", "time", "recurrence", "leadDays", "notes"),
        ),
        "complete_task" to Obj(listOf("type" to Const, "taskId" to Integer), listOf("type", "taskId")),
        "snooze_task" to Obj(
            listOf("type" to Const, "taskId" to Integer, "until" to Str(pattern = UNTIL)),
            listOf("type", "taskId", "until"),
        ),
        "update_task" to Obj(
            listOf("type" to Const, "taskId" to Integer, "changes" to Obj(TASK_FIELDS, emptyList())),
            listOf("type", "taskId", "changes"),
        ),
        "delete_task" to Obj(listOf("type" to Const, "taskId" to Integer), listOf("type", "taskId")),
        "query" to Obj(
            listOf("type" to Const, "filter" to Enum(QueryFilter.entries.map { JsonPrimitive(it.wire) })),
            listOf("type", "filter"),
        ),
        "clarify" to Obj(listOf("type" to Const, "question" to Str(min = 1, max = 200)), listOf("type", "question")),
    )

    private val patternCache = HashMap<String, Regex>()

    private fun regex(p: String) = patternCache.getOrPut(p) { Regex(p) }

    /** jsonschema `iter_errors` for one value: (path, message) pairs. */
    private fun check(value: JsonElement, rule: Rule, path: List<String>, out: MutableList<Pair<List<String>, String>>) {
        when (rule) {
            Const -> Unit
            is Str -> {
                val s = value.stringOrNull()
                if (s == null) {
                    out += path to "${pyRepr(value)} is not of type 'string'"
                    return
                }
                val length = s.codePointCount(0, s.length)
                if (rule.min != null && length < rule.min) {
                    out += path to (pyRepr(value) + if (rule.min == 1) " should be non-empty" else " is too short")
                }
                if (rule.max != null && length > rule.max) out += path to "${pyRepr(value)} is too long"
                if (rule.pattern != null && !regex(rule.pattern).containsMatchIn(s)) {
                    out += path to "${pyRepr(value)} does not match ${pyReprString(rule.pattern)}"
                }
            }
            is Enum -> if (rule.values.none { enumEquals(it, value) }) {
                out += path to "${pyRepr(value)} is not one of ${rule.values.joinToString(", ", "[", "]") { pyRepr(it) }}"
            }
            Integer -> if (!value.isSchemaInteger()) out += path to "${pyRepr(value)} is not of type 'integer'"
            is IntRange -> Unit // only used inside Nullable
            is Nullable -> {
                val ok = value is JsonNull || when (val inner = rule.inner) {
                    is IntRange -> value.isSchemaInteger() && value.decimalValue()!!.let {
                        it >= inner.min.toBigDecimal() && it <= inner.max.toBigDecimal()
                    }
                    else -> mutableListOf<Pair<List<String>, String>>().also { check(value, inner, path, it) }.isEmpty()
                }
                if (!ok) out += path to "${pyRepr(value)} is not valid under any of the given schemas"
            }
            is Obj -> {
                if (value !is JsonObject) {
                    out += path to "${pyRepr(value)} is not of type 'object'"
                    return
                }
                for ((name, sub) in rule.props) value[name]?.let { check(it, sub, path + name, out) }
                for (name in rule.required) if (name !in value) out += path to "${pyReprString(name)} is a required property"
                val known = rule.props.map { it.first }.toSet()
                val extras = value.keys.filter { it !in known }.sorted()
                if (extras.isNotEmpty()) {
                    val verb = if (extras.size == 1) "was" else "were"
                    out += path to "Additional properties are not allowed (${extras.joinToString(", ") { pyReprString(it) }} $verb unexpected)"
                }
            }
        }
    }

    /** jsonschema's enum equality: 2 == 2.0, but booleans never equal numbers. */
    private fun enumEquals(allowed: JsonPrimitive, value: JsonElement): Boolean {
        if (value.isBoolean()) return false
        return pyEquals(allowed, value)
    }

    fun validate(obj: JsonObject, activeTasks: List<TaskRef>, now: LocalDateTime): Report {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val actions = obj["actions"] as? JsonArray
        if (actions == null || actions.size !in 1..5 || obj.keys != setOf("actions")) {
            return Report(listOf("top level must be {\"actions\":[1 to 5 actions]}"), warnings)
        }
        actions.forEachIndexed { i, a ->
            val type = (a as? JsonObject)?.get("type")
            val variant = type.stringOrNull()?.let { VARIANTS[it] }
            if (variant == null) {
                errors += "action $i: unknown type ${if (a is JsonObject) pyRepr(type) else pyRepr(a)}" // Python: f"{x if dict else a!r}" reprs both
                return@forEachIndexed
            }
            val found = mutableListOf<Pair<List<String>, String>>()
            check(a, variant, emptyList(), found)
            for ((path, message) in found) {
                val shown = if (message.length < 120) message else message.take(117) + "..."
                errors += "action $i ${path.joinToString("/").ifEmpty { "(action)" }}: $shown"
            }
        }
        if (errors.isNotEmpty()) return Report(errors.take(4), warnings)

        val ids = activeTasks.map { it.id }.toSet()
        val today = now.toLocalDate()
        actions.forEachIndexed { i, el ->
            val a = el as JsonObject
            val t = a["type"].stringOrNull()
            if ("taskId" in a && a["taskId"].longValueOrNull().let { it == null || it !in ids }) {
                errors += "action $i: taskId ${pyStr(a["taskId"])} is not an active task"
            }
            val fields: JsonObject = when (t) {
                "create_task" -> a
                "update_task" -> a["changes"] as JsonObject
                else -> JsonObject(emptyMap())
            }
            fields["due"]?.takeIf { it !is JsonNull }?.let { due ->
                val date = parseDate(due.stringOrNull())
                if (date == null) {
                    errors += "action $i: due ${pyStr(due)} is not a real date"
                } else if (date < today) {
                    warnings += "action $i: due ${pyStr(due)} is in the past"
                }
            }
            fields["time"]?.takeIf { it !is JsonNull }?.let { time ->
                if (parseTime(time.stringOrNull()) == null) errors += "action $i: bad time ${pyStr(time)}"
            }
            fields["recurrence"]?.takeIf { it !is JsonNull }?.let { rec ->
                if (rec.stringOrNull()?.let(Recurrence::isValid) != true) {
                    errors += "action $i: recurrence ${pyStr(rec)} is not an allowed form"
                }
            }
            if (t == "update_task" && fields.isEmpty()) errors += "action $i: update_task with no changes"
            if (t == "snooze_task") {
                val until = parseUntil(a["until"].stringOrNull())
                if (until == null) {
                    errors += "action $i: until ${pyStr(a["until"])} is not a real date-time"
                } else if (until < now) {
                    warnings += "action $i: snooze time is in the past"
                }
            }
        }
        return Report(errors, warnings)
    }

    // ---- strict parsing (Python: date.fromisoformat after a \d{4}-\d{2}-\d{2} fullmatch; years 1..9999)

    private val DATE_FULL = Regex("\\d{4}-\\d{2}-\\d{2}")
    private val TIME_FULL = Regex("([01]\\d|2[0-3]):[0-5]\\d")
    private val DATE_FMT = DateTimeFormatter.ofPattern("uuuu-MM-dd").withResolverStyle(ResolverStyle.STRICT)
    private val UNTIL_FMT = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm").withResolverStyle(ResolverStyle.STRICT)
    private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

    fun parseDate(s: String?): LocalDate? {
        if (s == null || !DATE_FULL.matches(s)) return null
        return try {
            LocalDate.parse(s, DATE_FMT).takeIf { it.year >= 1 }
        } catch (_: DateTimeParseException) {
            null
        }
    }

    fun parseTime(s: String?): LocalTime? =
        if (s != null && TIME_FULL.matches(s)) LocalTime.parse(s, TIME_FMT) else null

    fun parseUntil(s: String?): LocalDateTime? {
        if (s == null || s.length != 16 || s[10] != 'T') return null
        if (parseDate(s.substring(0, 10)) == null || parseTime(s.substring(11)) == null) return null
        return try {
            LocalDateTime.parse(s, UNTIL_FMT)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    // ---- typed conversion of a validated action list

    /** Only call on an object that [validate] accepted without errors. */
    fun toActions(obj: JsonObject): List<AiAction> = (obj["actions"] as JsonArray).map { toAction(it as JsonObject) }

    private fun toAction(a: JsonObject): AiAction = when (val type = a["type"].stringOrNull()) {
        "create_task" -> AiAction.CreateTask(
            title = a["title"].stringOrNull()!!,
            kind = TaskKind.valueOf(a["kind"].stringOrNull()!!),
            category = Category.valueOf(a["category"].stringOrNull()!!),
            importance = a["importance"].longValueOrNull()!!.toInt(),
            due = parseDate(a["due"].stringOrNull()),
            time = parseTime(a["time"].stringOrNull()),
            recurrence = a["recurrence"].stringOrNull(),
            leadDays = a["leadDays"].longValueOrNull()?.toInt(),
            notes = a["notes"].stringOrNull(),
        )
        "complete_task" -> AiAction.CompleteTask(a["taskId"].longValueOrNull()!!)
        "snooze_task" -> AiAction.SnoozeTask(a["taskId"].longValueOrNull()!!, parseUntil(a["until"].stringOrNull())!!)
        "update_task" -> {
            val ch = a["changes"] as JsonObject
            AiAction.UpdateTask(
                a["taskId"].longValueOrNull()!!,
                TaskChanges(
                    title = ch["title"].stringOrNull(),
                    kind = ch["kind"].stringOrNull()?.let(TaskKind::valueOf),
                    category = ch["category"].stringOrNull()?.let(Category::valueOf),
                    importance = ch["importance"].longValueOrNull()?.toInt(),
                    due = parseDate(ch["due"].stringOrNull()),
                    time = parseTime(ch["time"].stringOrNull()),
                    recurrence = ch["recurrence"].stringOrNull(),
                    leadDays = ch["leadDays"].longValueOrNull()?.toInt(),
                    notes = ch["notes"].stringOrNull(),
                ),
            )
        }
        "delete_task" -> AiAction.DeleteTask(a["taskId"].longValueOrNull()!!)
        "query" -> AiAction.Query(QueryFilter.fromWire(a["filter"].stringOrNull()!!)!!)
        "clarify" -> AiAction.Clarify(a["question"].stringOrNull()!!)
        else -> error("unknown type $type")
    }
}
