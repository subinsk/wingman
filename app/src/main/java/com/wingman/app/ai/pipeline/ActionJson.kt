package com.wingman.app.ai.pipeline

import com.wingman.app.ai.AiAction
import com.wingman.app.ai.TaskChanges
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.format.DateTimeFormatter

/**
 * [AiAction] back to the schema's JSON (`{"type":"create_task",...}`), e.g. for the action log or the
 * debug screen. `create_task` always carries all its keys; `update_task.changes` only the non-null ones.
 */
object ActionJson {
    private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    private val UNTIL = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm")

    fun encode(actions: List<AiAction>): JsonObject = JsonObject(mapOf("actions" to JsonArray(actions.map(::encode))))

    fun encode(action: AiAction): JsonObject {
        val m = LinkedHashMap<String, JsonElement>()
        m["type"] = JsonPrimitive(action.wireType)
        when (action) {
            is AiAction.CreateTask -> {
                m["title"] = JsonPrimitive(action.title)
                m["kind"] = JsonPrimitive(action.kind.name)
                m["category"] = JsonPrimitive(action.category.name)
                m["importance"] = JsonPrimitive(action.importance)
                m["due"] = action.due?.let { JsonPrimitive(it.toString()) } ?: JsonNull
                m["time"] = action.time?.let { JsonPrimitive(TIME.format(it)) } ?: JsonNull
                m["recurrence"] = action.recurrence?.let(::JsonPrimitive) ?: JsonNull
                m["leadDays"] = action.leadDays?.let(::JsonPrimitive) ?: JsonNull
                m["notes"] = action.notes?.let(::JsonPrimitive) ?: JsonNull
            }
            is AiAction.CompleteTask -> m["taskId"] = JsonPrimitive(action.taskId)
            is AiAction.SnoozeTask -> {
                m["taskId"] = JsonPrimitive(action.taskId)
                m["until"] = JsonPrimitive(UNTIL.format(action.until))
            }
            is AiAction.UpdateTask -> {
                m["taskId"] = JsonPrimitive(action.taskId)
                m["changes"] = encodeChanges(action.changes)
            }
            is AiAction.DeleteTask -> m["taskId"] = JsonPrimitive(action.taskId)
            is AiAction.Query -> m["filter"] = JsonPrimitive(action.filter.wire)
            is AiAction.Clarify -> m["question"] = JsonPrimitive(action.question)
        }
        return JsonObject(m)
    }

    private fun encodeChanges(c: TaskChanges): JsonObject {
        val m = LinkedHashMap<String, JsonElement>()
        c.title?.let { m["title"] = JsonPrimitive(it) }
        c.kind?.let { m["kind"] = JsonPrimitive(it.name) }
        c.category?.let { m["category"] = JsonPrimitive(it.name) }
        c.importance?.let { m["importance"] = JsonPrimitive(it) }
        c.due?.let { m["due"] = JsonPrimitive(it.toString()) }
        c.time?.let { m["time"] = JsonPrimitive(TIME.format(it)) }
        c.recurrence?.let { m["recurrence"] = JsonPrimitive(it) }
        c.leadDays?.let { m["leadDays"] = JsonPrimitive(it) }
        c.notes?.let { m["notes"] = JsonPrimitive(it) }
        return JsonObject(m)
    }
}
