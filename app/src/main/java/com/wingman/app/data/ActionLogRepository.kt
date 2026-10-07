package com.wingman.app.data

import com.wingman.app.data.db.ActionLogDao
import com.wingman.app.data.db.ActionLogEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Clock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The `action_log` table: one row per parse attempt, for debugging the AI layer and building a test set from
 * real use. [record] writes the row when the parse returns; [setFinalAction] fills in what the user did with it.
 */
interface ActionLog {
    /** Returns the row id. */
    suspend fun record(
        inputText: String,
        outputs: List<String>,
        errors: List<String> = emptyList(),
        notes: List<String> = emptyList(),
        parsedOk: Boolean,
        finalAction: String?,
    ): Long

    suspend fun setFinalAction(id: Long, finalAction: String)
}

@Singleton
class ActionLogRepository @Inject constructor(
    private val dao: ActionLogDao,
    private val clock: Clock,
) : ActionLog {

    override suspend fun record(
        inputText: String,
        outputs: List<String>,
        errors: List<String>,
        notes: List<String>,
        parsedOk: Boolean,
        finalAction: String?,
    ): Long {
        val now = clock.millis()
        val id = dao.insert(
            ActionLogEntity(
                createdAt = now,
                inputText = inputText,
                modelOutputJson = encodeModelOutputs(outputs, errors, notes),
                parsedOk = parsedOk,
                finalAction = finalAction,
            ),
        )
        dao.prune(olderThan = pruneCutoff(now), keep = KEEP_ROWS)
        return id
    }

    override suspend fun setFinalAction(id: Long, finalAction: String) = dao.setFinalAction(id, finalAction)

    fun observeRecent(limit: Int): Flow<List<ActionLogEntity>> = dao.observeRecent(limit)

    companion object {
        /** The log keeps the last 1,000 parses, and nothing older than 180 days. */
        const val KEEP_ROWS = 1_000
        const val KEEP_DAYS = 180L

        fun pruneCutoff(now: Long): Long = now - KEEP_DAYS * 24 * 60 * 60 * 1000
    }
}

/**
 * `{"outputs": ["<raw reply>", "<raw retry reply>"]}`, plus `errors` (engine failures) and `notes` (guard
 * rewrites) when there are any. Raw replies are kept verbatim as strings, even when they aren't valid JSON.
 */
fun encodeModelOutputs(outputs: List<String>, errors: List<String> = emptyList(), notes: List<String> = emptyList()): String {
    val fields = buildMap {
        put("outputs", JsonArray(outputs.map(::JsonPrimitive)))
        if (errors.isNotEmpty()) put("errors", JsonArray(errors.map(::JsonPrimitive)))
        if (notes.isNotEmpty()) put("notes", JsonArray(notes.map(::JsonPrimitive)))
    }
    return JsonObject(fields).toString()
}
