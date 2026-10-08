package com.wingman.app.data

import com.wingman.app.data.db.ActionLogEntity
import com.wingman.app.data.db.CompletionEntity
import com.wingman.app.data.db.TaskEntity
import com.wingman.app.domain.Completion
import com.wingman.app.domain.Task

fun TaskEntity.toDomain(): Task = Task(
    id = id,
    title = title,
    notes = notes,
    kind = kind,
    category = category,
    importance = importance,
    dueAt = dueAt,
    allDay = allDay,
    recurrence = recurrence,
    leadMinutes = leadMinutes,
    status = status,
    snoozedUntil = snoozedUntil,
    createdAt = createdAt,
    updatedAt = updatedAt,
    source = source,
    sourceText = sourceText,
    lastRemindedAt = lastRemindedAt,
    locationLabel = locationLabel,
    lat = lat,
    lng = lng,
    radiusMeters = radiusMeters,
    locationTrigger = locationTrigger,
)

fun Task.toEntity(): TaskEntity = TaskEntity(
    id = id,
    title = title,
    notes = notes,
    kind = kind,
    category = category,
    importance = importance,
    dueAt = dueAt,
    allDay = allDay,
    recurrence = recurrence,
    leadMinutes = leadMinutes,
    status = status,
    snoozedUntil = snoozedUntil,
    createdAt = createdAt,
    updatedAt = updatedAt,
    source = source,
    sourceText = sourceText,
    lastRemindedAt = lastRemindedAt,
    locationLabel = locationLabel,
    lat = lat,
    lng = lng,
    radiusMeters = radiusMeters,
    locationTrigger = locationTrigger,
)

fun CompletionEntity.toDomain(): Completion = Completion(
    id = id,
    taskId = taskId,
    completedAt = completedAt,
    dueAtThen = dueAtThen,
)

fun Completion.toEntity(): CompletionEntity = CompletionEntity(
    id = id,
    taskId = taskId,
    completedAt = completedAt,
    dueAtThen = dueAtThen,
)

fun ActionLogEntity.toLogEntry(): LogEntry = LogEntry(
    createdAt = createdAt,
    inputText = inputText,
    modelOutputJson = modelOutputJson,
    parsedOk = parsedOk,
    finalAction = finalAction,
)

fun LogEntry.toEntity(): ActionLogEntity = ActionLogEntity(
    createdAt = createdAt,
    inputText = inputText,
    modelOutputJson = modelOutputJson,
    parsedOk = parsedOk,
    finalAction = finalAction,
)
