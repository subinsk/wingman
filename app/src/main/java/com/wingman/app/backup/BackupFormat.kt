package com.wingman.app.backup

import com.wingman.app.data.DataSnapshot
import com.wingman.app.data.LogEntry
import com.wingman.app.domain.Category
import com.wingman.app.domain.Completion
import com.wingman.app.domain.Importance
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.Recurrence
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskKind
import com.wingman.app.domain.TaskSource
import com.wingman.app.domain.TaskStatus
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

// The backup's JSON, its own stable shape (not the Room entities, so a schema change doesn't change old files).
// Plain Kotlin: unit tested.

@Serializable
data class BackupFile(
    val format: String = FORMAT,
    val schemaVersion: Int = BackupFormat.SCHEMA_VERSION,
    val appVersion: String,
    val appVersionCode: Long,
    /** The Room schema version the data came from (2 = M2's `lastRemindedAt`, 3 = v3's location columns). */
    val databaseVersion: Int,
    val exportedAt: Long,
    val tasks: List<BackupTask>,
    val completions: List<BackupCompletion>,
    /** Absent when exported without the action log. */
    val actionLog: List<BackupLogEntry>? = null,
) {
    companion object {
        const val FORMAT = "wingman-backup"
    }
}

/** Enums are kept as their names and checked on the way in. Times are UTC epoch millis. */
@Serializable
data class BackupTask(
    val id: Long,
    val title: String,
    val notes: String? = null,
    val kind: String,
    val category: String,
    val importance: Int,
    val dueAt: Long? = null,
    val allDay: Boolean = false,
    val recurrence: String? = null,
    val leadMinutes: Int = 0,
    val status: String,
    val snoozedUntil: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val source: String,
    val sourceText: String? = null,
    val lastRemindedAt: Long? = null,
    // v3 location reminder (database version 3). Optional, so older files (and older apps) read fine.
    val locationLabel: String? = null,
    val lat: Double? = null,
    val lng: Double? = null,
    val radiusMeters: Int? = null,
    val locationTrigger: String? = null,
    /**
     * v3: the real source when [source] had to be written as one older apps know. A task added from the suggestions
     * inbox is exported as `source = "MANUAL"`, `sourceDetail = "SUGGESTION"`, so an older app restores it (as manual)
     * instead of rejecting the whole file; this app prefers [sourceDetail] when it knows it.
     */
    val sourceDetail: String? = null,
)

@Serializable
data class BackupCompletion(
    val id: Long,
    val taskId: Long,
    val completedAt: Long,
    val dueAtThen: Long? = null,
)

@Serializable
data class BackupLogEntry(
    val createdAt: Long,
    val inputText: String,
    val modelOutputJson: String? = null,
    val parsedOk: Boolean,
    val finalAction: String? = null,
)

/** What a backup file says about itself, for a "Restore 23 tasks from 8 Oct?" confirmation. */
data class BackupInfo(
    val appVersion: String,
    val exportedAt: Long,
    val tasks: Int,
    val completions: Int,
    val logEntries: Int?,
)

object BackupFormat {
    /** Bump on a change old versions can't read; [decode] refuses files from a newer schema. */
    const val SCHEMA_VERSION = 1

    /** How much of a file [looksLikeBackup] needs to see. */
    const val PEEK_BYTES = 64

    /**
     * Whether a file's first bytes ([head], up to [PEEK_BYTES]) could start a backup: the encrypted magic "WGMX",
     * or JSON that opens with `{` after an optional UTF-8 BOM and whitespace. Cheap, so a large file of another
     * kind is turned away before it's read.
     */
    fun looksLikeBackup(head: ByteArray): Boolean {
        if (BackupCrypto.isEncrypted(head)) return true
        var i = 0
        if (head.size >= 3 && head[0] == 0xEF.toByte() && head[1] == 0xBB.toByte() && head[2] == 0xBF.toByte()) i = 3
        while (i < head.size && head[i].toInt().toChar() in " \t\r\n") i++
        return i < head.size && head[i] == '{'.code.toByte()
    }

    private const val MAX_TITLE_CHARS = 2_000
    private const val MAX_TEXT_CHARS = 100_000

    private val json = Json {
        // Fields added later (same schema version) are skipped by older apps instead of failing.
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun encode(
        snapshot: DataSnapshot,
        appVersion: String,
        appVersionCode: Long,
        databaseVersion: Int,
        exportedAt: Long,
    ): ByteArray {
        val file = BackupFile(
            appVersion = appVersion,
            appVersionCode = appVersionCode,
            databaseVersion = databaseVersion,
            exportedAt = exportedAt,
            tasks = snapshot.tasks.map { it.toBackup() },
            completions = snapshot.completions.map { BackupCompletion(it.id, it.taskId, it.completedAt, it.dueAtThen) },
            actionLog = snapshot.actionLog?.map {
                BackupLogEntry(it.createdAt, it.inputText, it.modelOutputJson, it.parsedOk, it.finalAction)
            },
        )
        return json.encodeToString(BackupFile.serializer(), file).toByteArray(Charsets.UTF_8)
    }

    /**
     * Parses and checks a plain JSON backup. Every row must be valid (known enums, importance 1–3, a repeat rule
     * the app accepts, unique ids, history that points at a task in the file); otherwise nothing is restored
     * ([BackupException.Damaged]), since a bad row means the file was changed or cut short.
     */
    fun decode(bytes: ByteArray): Pair<BackupInfo, DataSnapshot> {
        val text = bytes.toString(Charsets.UTF_8).trimStart('﻿')
        if (!text.trimStart().startsWith("{")) throw BackupException.NotABackup()
        val file = try {
            json.decodeFromString(BackupFile.serializer(), text)
        } catch (e: SerializationException) {
            if (!text.contains("\"${BackupFile.FORMAT}\"")) throw BackupException.NotABackup()
            throw BackupException.Damaged("unreadable JSON", e)
        } catch (e: IllegalArgumentException) {
            throw BackupException.Damaged("unreadable JSON", e)
        }
        if (file.format != BackupFile.FORMAT) throw BackupException.NotABackup()
        if (file.schemaVersion > SCHEMA_VERSION) throw BackupException.TooNew()
        if (file.schemaVersion < 1) throw BackupException.Damaged("schema version ${file.schemaVersion}")

        val ids = HashSet<Long>()
        val tasks = file.tasks.map { row ->
            if (!ids.add(row.id) || row.id <= 0) throw BackupException.Damaged("task id ${row.id} is invalid or repeated")
            row.toTask()
        }
        val completionIds = HashSet<Long>()
        val completions = file.completions.map {
            if (it.taskId !in ids) throw BackupException.Damaged("history points at missing task ${it.taskId}")
            if (!completionIds.add(it.id)) throw BackupException.Damaged("history id ${it.id} is repeated")
            if (it.completedAt < 0) throw BackupException.Damaged("history ${it.id} has a bad time")
            Completion(id = it.id, taskId = it.taskId, completedAt = it.completedAt, dueAtThen = it.dueAtThen)
        }
        val log = file.actionLog?.map {
            if (it.inputText.length > MAX_TEXT_CHARS) throw BackupException.Damaged("an action log entry is too long")
            LogEntry(it.createdAt, it.inputText, it.modelOutputJson, it.parsedOk, it.finalAction)
        }
        val info = BackupInfo(file.appVersion, file.exportedAt, tasks.size, completions.size, log?.size)
        return info to DataSnapshot(tasks, completions, log)
    }

    private fun Task.toBackup() = BackupTask(
        id = id,
        title = title,
        notes = notes,
        kind = kind.name,
        category = category.name,
        importance = importance,
        dueAt = dueAt,
        allDay = allDay,
        recurrence = recurrence,
        leadMinutes = leadMinutes,
        status = status.name,
        snoozedUntil = snoozedUntil,
        createdAt = createdAt,
        updatedAt = updatedAt,
        source = (if (source in LEGACY_SOURCES) source else TaskSource.MANUAL).name,
        sourceDetail = source.name.takeIf { source !in LEGACY_SOURCES },
        sourceText = sourceText,
        lastRemindedAt = lastRemindedAt,
        locationLabel = locationLabel,
        lat = lat,
        lng = lng,
        radiusMeters = radiusMeters,
        locationTrigger = locationTrigger?.name,
    )

    private fun BackupTask.toTask(): Task {
        fun bad(why: String): Nothing = throw BackupException.Damaged("task $id: $why")
        val title = title.trim()
        if (title.isEmpty()) bad("no title")
        if (title.length > MAX_TITLE_CHARS) bad("title too long")
        if ((notes?.length ?: 0) > MAX_TEXT_CHARS || (sourceText?.length ?: 0) > MAX_TEXT_CHARS) bad("text too long")
        if (importance !in Importance.LOW..Importance.HIGH) bad("importance $importance")
        if (recurrence != null && Recurrence.parse(recurrence) == null) bad("repeat rule \"$recurrence\"")
        if (recurrence != null && dueAt == null) bad("repeats without a due date")
        if (leadMinutes < 0) bad("negative lead time")
        if (createdAt < 0 || updatedAt < 0) bad("bad times")
        if (lat != null && (lat.isNaN() || lat !in -90.0..90.0)) bad("latitude $lat")
        if (lng != null && (lng.isNaN() || lng !in -180.0..180.0)) bad("longitude $lng")
        if (radiusMeters != null && radiusMeters <= 0) bad("radius $radiusMeters")
        if ((locationLabel?.length ?: 0) > MAX_TITLE_CHARS) bad("place name too long")
        return Task(
            id = id,
            title = title,
            notes = notes,
            kind = enumOrNull<TaskKind>(kind) ?: bad("unknown kind \"$kind\""),
            category = enumOrNull<Category>(category) ?: bad("unknown category \"$category\""),
            importance = importance,
            dueAt = dueAt,
            allDay = allDay,
            recurrence = recurrence,
            leadMinutes = leadMinutes,
            status = enumOrNull<TaskStatus>(status) ?: bad("unknown status \"$status\""),
            snoozedUntil = snoozedUntil,
            createdAt = createdAt,
            updatedAt = updatedAt,
            source = sourceDetail?.let { enumOrNull<TaskSource>(it) }
                ?: enumOrNull<TaskSource>(source) ?: bad("unknown source \"$source\""),
            sourceText = sourceText,
            lastRemindedAt = lastRemindedAt,
            locationLabel = locationLabel,
            lat = lat,
            lng = lng,
            radiusMeters = radiusMeters,
            locationTrigger = locationTrigger?.let { enumOrNull<LocationTrigger>(it) ?: bad("unknown trigger \"$it\"") },
        )
    }

    /** Sources every app version can read (M0–v2); newer ones go in [BackupTask.sourceDetail]. */
    private val LEGACY_SOURCES = setOf(TaskSource.MANUAL, TaskSource.AI)

    private inline fun <reified E : Enum<E>> enumOrNull(name: String): E? = enumValues<E>().firstOrNull { it.name == name }
}
