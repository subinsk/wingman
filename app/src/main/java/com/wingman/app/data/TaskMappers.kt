package com.wingman.app.data

import com.wingman.app.data.db.TaskEntity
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
)
