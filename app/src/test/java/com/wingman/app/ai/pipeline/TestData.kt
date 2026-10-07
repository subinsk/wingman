package com.wingman.app.ai.pipeline

import com.wingman.app.ai.LlmEngine
import com.wingman.app.ai.ParseContext
import com.wingman.app.ai.Prompt
import com.wingman.app.ai.TaskRef
import kotlinx.coroutines.awaitCancellation
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The laptop harness's case files, recorded runs and golden outputs (src/test/resources/ai). */
object TestData {
    const val FINAL_RESULTS = "results-20261008-004018-final-v2-code.jsonl"
    const val BLIND_RESULTS = "results-20261008-005853-blind.jsonl"
    const val V4_TESTSET_RESULTS = "v4/results-20261008-014142-v4-dev-testset.jsonl"
    const val V4_BLIND_RESULTS = "v4/results-20261008-014143-v4-dev-blind.jsonl"

    /** The v4 live run on blindset2, once it has been copied in (null until then). */
    val V4_BLIND2_RESULTS: String? =
        "v4/results-20261008-014346-blind2.jsonl".takeIf { TestData::class.java.getResource("/ai/$it") != null }
    val ZONE: ZoneId = ZoneId.of("Asia/Kolkata")

    fun text(name: String): String =
        requireNotNull(TestData::class.java.getResource("/ai/$name")) { "missing test resource ai/$name" }.readText(Charsets.UTF_8)

    fun lines(name: String): List<JsonObject> =
        text(name).lines().filter { it.isNotBlank() }.map { PyJson.rawDecode(it.trim()).first.jsonObject }

    val cases: Map<String, JsonObject> by lazy {
        (lines("testset.jsonl") + lines("blindset.jsonl") + lines("v4/blindset2.jsonl")).associateBy { it.str("id")!! }
    }

    fun now(case: JsonObject): LocalDateTime = LocalDateTime.parse(case.str("now"))

    /** The harness's case context as the app would build it: `due` is a date (all day) or a date-time. */
    fun context(case: JsonObject): ParseContext {
        val tasks = (case["activeTasks"] as? JsonArray).orEmpty().map { el ->
            val t = el.jsonObject
            val due = t.str("due")
            val (dueAt, allDay) = when {
                due == null -> null to true
                due.length == 10 -> LocalDate.parse(due).atStartOfDay(ZONE).toInstant().toEpochMilli() to true
                else -> LocalDateTime.parse(due).atZone(ZONE).toInstant().toEpochMilli() to false
            }
            TaskRef(t["id"]!!.jsonPrimitive.long, t.str("title")!!, dueAt, allDay)
        }
        return ParseContext(now(case).atZone(ZONE), tasks)
    }
}

fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

fun JsonElement?.isNullish() = this == null || this is JsonNull

/** Replays recorded model outputs in order; a recorded timeout hangs until the parser's timeout cancels it. */
class ReplayEngine(private val attempts: List<JsonObject>) : LlmEngine {
    val prompts = mutableListOf<Prompt>()

    override suspend fun generate(prompt: Prompt): String {
        val i = prompts.size
        prompts += prompt
        val a = attempts.getOrNull(i) ?: error("the pipeline asked for attempt ${i + 1}, but only ${attempts.size} were recorded")
        if ((a["timeout"] as? JsonPrimitive)?.content == "true") awaitCancellation()
        return a.str("raw")!!
    }
}

fun JsonObject.array(key: String): List<JsonElement> = (this[key] as? JsonArray) ?: emptyList()

fun JsonElement.strings(): List<String> = jsonArray.map { it.jsonPrimitive.content }
