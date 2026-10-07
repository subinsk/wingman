package com.wingman.app.ai.pipeline

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.math.BigInteger

/**
 * Model text → JSON, tolerating what small models do (port of the harness's `normalize()`):
 * code fences, prose around the JSON, a bare action or a bare list, mis-ordered or missing closing
 * brackets, numeric-string task ids, nulls in `update_task.changes` (the AI can't clear fields), and
 * the spelling of recurrence rules (WEEKLY day order, `MONTHLY:05`). Nothing else is guessed.
 */
internal object Normalizer {
    sealed interface Result {
        /** The top-level object; usually `{"actions":[...]}`, but validation still checks that. */
        data class Ok(val obj: JsonObject) : Result

        data class Error(val message: String) : Result
    }

    private val FENCES = Regex("^```(?:json)?\\s*|\\s*```$")
    private val DAY3 = listOf("MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN")
    private val MONTHLY_LEADING_ZERO = Regex("MONTHLY:0[1-9]")

    /** [v4] adds the frozen v4 harness rules N1–N4 (see [v4Fixes]). */
    fun normalize(raw: String, v4: Boolean = false): Result {
        val s = FENCES.replace(raw.trim(), "").trim()
        val start = listOf(s.indexOf('{'), s.indexOf('[')).filter { it >= 0 }.minOrNull()
            ?: return Result.Error("no JSON found")
        val body = s.substring(start)
        val parsed = try {
            PyJson.rawDecode(body).first
        } catch (e: JsonDecodeException) {
            try {
                PyJson.rawDecode(repairBrackets(body)).first
            } catch (_: JsonDecodeException) {
                return Result.Error("invalid JSON: ${e.msg} at ${e.pos}")
            }
        }
        val obj: JsonObject = when {
            parsed is JsonArray -> JsonObject(mapOf("actions" to parsed))
            parsed is JsonObject && "actions" !in parsed && "type" in parsed -> JsonObject(mapOf("actions" to JsonArray(listOf(parsed))))
            parsed is JsonObject -> parsed
            else -> return Result.Error("no JSON found") // unreachable: the value starts with { or [
        }
        val fixed = if (v4) v4Fixes(obj) else obj
        val actions = fixed["actions"] as? JsonArray ?: return Result.Ok(fixed)
        return Result.Ok(JsonObject(fixed + ("actions" to JsonArray(actions.map(::fixAction)))))
    }

    private val EXISTING = setOf("complete_task", "snooze_task", "update_task", "delete_task")
    private val MIDNIGHT_DUE = Regex("""\d{4}-\d{2}-\d{2}T00:00(:00)?""")
    private const val NOT_FOUND = "I can't find that task. Which one do you mean?"

    /**
     * v4 harness rules: N1 an empty `actions` list becomes clarify; N2 nullable create fields the model left
     * out are null (importance 2); N3 an existing-task action without an id becomes clarify; N4 a `due` of
     * `YYYY-MM-DDT00:00[:00]` keeps the date part.
     */
    private fun v4Fixes(obj: JsonObject): JsonObject {
        var o = obj
        val list = o["actions"]
        if (list is JsonArray && list.isEmpty()) {
            val clarify = JsonObject(mapOf("type" to JsonPrimitive("clarify"), "question" to JsonPrimitive("What would you like me to add or change?")))
            o = JsonObject(mapOf("actions" to JsonArray(listOf(clarify))))
        }
        val actions = o["actions"] as? JsonArray ?: return o
        return JsonObject(o + ("actions" to JsonArray(actions.map(::v4FixAction))))
    }

    private fun v4FixAction(el: JsonElement): JsonElement {
        if (el !is JsonObject) return el
        var a = LinkedHashMap<String, JsonElement>(el)
        val type = a["type"].stringOrNull()
        if (type == "create_task") {
            for (k in listOf("due", "time", "recurrence", "leadDays", "notes")) a.putIfAbsent(k, JsonNull)
            a.putIfAbsent("importance", JsonPrimitive(2))
        }
        if (type in EXISTING && (a["taskId"] == null || a["taskId"] is JsonNull)) {
            a = linkedMapOf("type" to JsonPrimitive("clarify"), "question" to JsonPrimitive(NOT_FOUND))
        }
        fun midnight(f: Map<String, JsonElement>): String? =
            f["due"].stringOrNull()?.takeIf { MIDNIGHT_DUE.matches(it) }?.take(10)
        midnight(a)?.let { a["due"] = JsonPrimitive(it) }
        (a["changes"] as? JsonObject)?.let { ch -> midnight(ch)?.let { a["changes"] = JsonObject(ch + ("due" to JsonPrimitive(it))) } }
        return JsonObject(a)
    }

    private fun fixAction(a: JsonElement): JsonElement {
        if (a !is JsonObject) return a
        val out = LinkedHashMap<String, JsonElement>(a)
        (out["changes"] as? JsonObject)?.let { ch -> out["changes"] = JsonObject(ch.filterValues { it !is JsonNull }) }
        val id = out["taskId"].stringOrNull()
        if (id != null && id.isNotEmpty() && id.all { Character.isDigit(it) }) {
            val big = BigInteger(id)
            out["taskId"] = if (big.bitLength() < 64) JsonPrimitive(big.toLong()) else JsonPrimitive(big)
        }
        out["recurrence"].stringOrNull()?.let { out["recurrence"] = JsonPrimitive(canonicalRecurrence(it)) }
        (out["changes"] as? JsonObject)?.let { ch ->
            ch["recurrence"].stringOrNull()?.let { r ->
                out["changes"] = JsonObject(ch + ("recurrence" to JsonPrimitive(canonicalRecurrence(r))))
            }
        }
        return JsonObject(out)
    }

    /**
     * Fixes the one structural slip E2B makes: closers in the wrong order or missing at the end
     * (`...}}}` where `...}}]}` was meant). Strings are left alone; nothing is ever deleted.
     * Like the Python, an escaped quote ends a string here (`\"` toggles the escape flag off first).
     */
    fun repairBrackets(s: String): String {
        val out = StringBuilder()
        val stack = ArrayDeque<Char>()
        var inStr = false
        var esc = false
        for (ch in s) {
            if (inStr) {
                out.append(ch)
                esc = ch == '\\' && !esc
                if (ch == '"' && !esc) inStr = false
                continue
            }
            if (ch == '"') {
                inStr = true
            } else if (ch == '{' || ch == '[') {
                stack.addLast(if (ch == '{') '}' else ']')
            } else if (ch == '}' || ch == ']') {
                if (stack.isEmpty()) break // stray closer after the value is complete
                while (stack.isNotEmpty() && stack.last() != ch) out.append(stack.removeLast())
                if (stack.isNotEmpty()) stack.removeLast()
            }
            out.append(ch)
            if (stack.isEmpty() && (ch == '}' || ch == ']')) break
        }
        while (stack.isNotEmpty()) out.append(stack.removeLast())
        return out.toString()
    }

    /**
     * Meaning-preserving spelling fixes only: WEEKLY days into Mon→Sun order without duplicates,
     * `MONTHLY:05` → `MONTHLY:5`. Anything else is left for `Recurrence.parse` to accept or reject.
     */
    fun canonicalRecurrence(rule: String): String {
        val r = rule.trim()
        if (r.startsWith("WEEKLY:")) {
            val codes = r.substring(7).split(",").map { it.trim().uppercase() }
            if (codes.isNotEmpty() && codes.all { it in DAY3 }) {
                return "WEEKLY:" + codes.toSet().sortedBy { DAY3.indexOf(it) }.joinToString(",")
            }
        }
        if (MONTHLY_LEADING_ZERO.matches(r)) return "MONTHLY:" + r.last()
        return r
    }
}
