package com.wingman.app.domain

enum class TaskKind { TASK, EXPIRY, BILL }

enum class Category { BILLS, GROCERY, HEALTH, DOCUMENTS, WORK, PERSONAL, OTHER }

enum class TaskStatus { ACTIVE, SNOOZED, DONE, ARCHIVED }

/** SUGGESTION (v3): added from the "Wingman noticed" inbox (an SMS, a notification, the calendar). */
enum class TaskSource { MANUAL, AI, SUGGESTION }

/** A location reminder fires when the phone arrives at, or leaves, the task's place (v3). */
enum class LocationTrigger { ARRIVE, LEAVE }

object Importance {
    const val LOW = 1
    const val NORMAL = 2
    const val HIGH = 3
}
