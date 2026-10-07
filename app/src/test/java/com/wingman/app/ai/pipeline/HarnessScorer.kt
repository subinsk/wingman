package com.wingman.app.ai.pipeline

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * Port of the harness scorer (`run_testset.py`: `score`, `list_diff`, `action_diff`, `blind_score`,
 * `blind_action_diff`), with Python `==` semantics. Outcomes: pass, clarify, invalid, wrong.
 */
object HarnessScorer {
    data class Score(val outcome: String, val diff: List<String>)

    private val MUST = mapOf(
        "create_task" to listOf("kind", "category", "due", "time", "recurrence"),
        "complete_task" to listOf("taskId"), "delete_task" to listOf("taskId"),
        "snooze_task" to listOf("taskId", "until"), "query" to listOf("filter"), "clarify" to emptyList(),
    )
    private val ENUM_TOKEN = Regex("""\b[A-Z][A-Z_]{2,}\b""")
    private val FLEX_ENUM = Regex("""(?:\w+ )?(category|kind) \((.*)\)""")

    /** [got] is null when the parse failed (fallback): invalid. */
    fun score(case: JsonObject, got: List<JsonObject>?): Score {
        if (got == null) return Score("invalid", listOf("fallback"))
        val best: List<String> = if ("flexible" in case) {
            blindScore(case, got)
        } else {
            val mm = case["mustMatch"]
            var b = listDiff(actionsOf(case["expected"]!!), got, mm)
            for (alt in case.array("alternatives")) {
                if (b.isEmpty()) break
                val d = listDiff(actionsOf(alt), got, mm)
                if (d.size < b.size) b = d
            }
            b
        }
        if (best.isEmpty()) return Score("pass", emptyList())
        val onlyClarify = got.all { it.str("type") == "clarify" }
        return Score(if (onlyClarify) "clarify" else "wrong", best)
    }

    private fun actionsOf(x: JsonElement): List<JsonObject> =
        ((if (x is JsonObject && "actions" in x) x["actions"] else x) as JsonArray).map { it.jsonObject }

    private fun eq(expected: JsonElement?, got: JsonElement?): Boolean {
        if (expected is JsonObject && "\$any" in expected) return (expected["\$any"] as JsonArray).any { pyEquals(it, got) }
        return pyEquals(expected, got)
    }

    private fun extraMust(mustMatch: JsonElement?, type: String): List<String> = when (mustMatch) {
        null, is JsonNull -> emptyList()
        is JsonObject -> (mustMatch[type] as? JsonArray)?.map { (it as JsonPrimitive).content }.orEmpty()
        is JsonArray -> mustMatch.map { (it as JsonPrimitive).content }
        else -> emptyList()
    }

    private fun field(action: JsonObject, path: String): JsonElement? {
        var cur: JsonElement? = action
        for (part in path.split(".")) cur = (cur as? JsonObject)?.get(part)
        return cur
    }

    private fun defaultLeadDays(kind: String?, category: String?): Int =
        if (category == "DOCUMENTS") 30 else when (kind) {
            "BILL" -> 3
            "EXPIRY" -> 1
            else -> 0
        }

    private fun actionDiff(exp: JsonObject, got: JsonObject, mustMatch: JsonElement?): List<String> {
        val t = exp.str("type")!!
        if (!pyEquals(exp["type"], got["type"])) return listOf("type ${got["type"]} != $t")
        val diffs = mutableListOf<String>()
        for (k in MUST[t].orEmpty()) if (!eq(exp[k], got[k])) diffs += "$k: ${got[k]} != ${exp[k]}"
        for (k in extraMust(mustMatch, t)) {
            if (k in MUST[t].orEmpty()) continue
            val e = field(exp, k)
            val g = field(got, k)
            if (!e.isNullish() || ('.' !in k && k in exp)) {
                val es = (e as? JsonPrimitive)?.takeIf { it.isString }?.content
                val gs = (g as? JsonPrimitive)?.takeIf { it.isString }?.content
                val ok = if (es != null && gs != null && k == "title") es.trim().lowercase() == gs.trim().lowercase() else eq(e, g)
                if (!ok) diffs += "$k (mustMatch): $g != $e"
            }
        }
        if (t == "create_task") {
            val expLead = exp["leadDays"]
            if (!expLead.isNullish()) {
                if (!pyEquals(got["leadDays"], expLead)) diffs += "leadDays: ${got["leadDays"]} != $expLead"
            } else {
                val g = got["leadDays"]
                val dflt = JsonPrimitive(defaultLeadDays(got.str("kind"), got.str("category")))
                if (!g.isNullish() && !pyEquals(g, dflt)) diffs += "leadDays: $g not asked for"
            }
            if (got.str("title")?.trim().isNullOrEmpty()) diffs += "empty title"
        }
        if (t == "update_task") {
            if (!eq(exp["taskId"], got["taskId"])) diffs += "taskId: ${got["taskId"]} != ${exp["taskId"]}"
            val ch = got["changes"] as? JsonObject ?: JsonObject(emptyMap())
            val expCh = exp["changes"]!!.jsonObject
            for ((k, v) in expCh) if (!eq(v, ch[k])) diffs += "changes.$k: ${ch[k]} != $v"
            val extra = ch.keys - expCh.keys
            if (extra.isNotEmpty()) diffs += "unexpected changes ${extra.sorted()}"
        }
        return diffs
    }

    private fun <T> permutations(items: List<T>): Sequence<List<T>> = sequence {
        if (items.size <= 1) {
            yield(items)
        } else {
            for (i in items.indices) {
                val rest = items.toMutableList().also { it.removeAt(i) }
                for (p in permutations(rest)) yield(listOf(items[i]) + p)
            }
        }
    }

    private fun listDiff(expected: List<JsonObject>, got: List<JsonObject>, mustMatch: JsonElement?): List<String> {
        if (expected.size != got.size) return listOf("${got.size} actions, expected ${expected.size}")
        var best: List<String>? = null
        for (perm in permutations(got)) {
            val d = expected.zip(perm).flatMap { (e, g) -> actionDiff(e, g, mustMatch) }
            if (best == null || d.size < best.size) best = d
            if (d.isEmpty()) break
        }
        return best!!
    }

    private fun blindActionDiff(exp: JsonObject, got: JsonObject, must: List<String>, flex: List<String>): List<String> {
        if (!pyEquals(exp["type"], got["type"])) return listOf("type ${got["type"]} != ${exp["type"]}")
        val diffs = mutableListOf<String>()
        for (entry in must) {
            val f = entry.split(" ")[0].split("(")[0]
            if (f in setOf("type", "no", "number", "") || f !in exp) continue
            var e = exp[f]
            var g = got[f]
            if (f == "changes") {
                e = JsonObject((e as? JsonObject).orEmpty().filterValues { it !is JsonNull })
                g = if (g is JsonObject && g.isNotEmpty()) g else JsonObject(emptyMap())
            }
            if (!pyEquals(e, g)) diffs += "$f: $g != $e"
        }
        for (entry in flex) {
            val m = FLEX_ENUM.matchAt(entry, 0) ?: continue
            val key = m.groupValues[1]
            if (key !in exp) continue
            val allowed = ENUM_TOKEN.findAll(m.groupValues[2]).map { JsonPrimitive(it.value) as JsonElement }.toList() + exp[key]
            if (allowed.none { pyEquals(it, got[key]) }) diffs += "$key: ${got[key]} not in $allowed"
        }
        return diffs
    }

    private fun blindScore(case: JsonObject, got: List<JsonObject>): List<String> {
        val must = case.array("mustMatch").map { (it as JsonPrimitive).content }
        val flex = case.array("flexible").map { (it as JsonPrimitive).content }
        if (must.any { it.startsWith("no taskId anywhere") } && got.any { "taskId" in it }) {
            return listOf("taskId present where the case forbids any")
        }
        if (must.any { it.startsWith("type (clarify only") } && !got.all { it.str("type") == "clarify" }) {
            return listOf("expected clarify only")
        }
        var best: List<String>? = null
        for (exp in listOf(actionsOf(case["expected"]!!)) + case.array("alternatives").map(::actionsOf)) {
            val d: List<String> = if (exp.size != got.size) {
                listOf("${got.size} actions, expected ${exp.size}")
            } else {
                var dd: List<String>? = null
                for (perm in permutations(got)) {
                    val x = exp.zip(perm).flatMap { (e, g) -> blindActionDiff(e, g, must, flex) }
                    if (dd == null || x.size < dd.size) dd = x
                    if (x.isEmpty()) break
                }
                dd!!
            }
            if (best == null || d.size < best.size) best = d
            if (best.isEmpty()) break
        }
        return best!!
    }
}
