package com.wingman.app.domain

enum class TaskKind { TASK, EXPIRY, BILL }

enum class Category { BILLS, GROCERY, HEALTH, DOCUMENTS, WORK, PERSONAL, OTHER }

enum class TaskStatus { ACTIVE, SNOOZED, DONE, ARCHIVED }

enum class TaskSource { MANUAL, AI }

object Importance {
    const val LOW = 1
    const val NORMAL = 2
    const val HIGH = 3
}
