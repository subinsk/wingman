package com.wingman.app.reminders

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.wingman.app.R
import com.wingman.app.domain.LocationTrigger
import com.wingman.app.domain.MorningBrief
import com.wingman.app.domain.ReminderChannel
import com.wingman.app.domain.Task
import com.wingman.app.domain.TaskStatus
import com.wingman.app.domain.location.locationReminderCopy
import com.wingman.app.domain.reminderCopy
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Posts and clears reminder notifications. One notification per task (tag [TAG_TASK], id = task id), so a
 * task never shows two at once; a newer reminder replaces the older one.
 *
 * All reminders share one group. When several arrive together (the 09:00 nags, catch-ups after a reboot),
 * only the first alerts; the rest are posted quietly and a summary ("3 things need you") collects them, so
 * it's one heads-up, not a burst.
 */
@Singleton
class ReminderNotifier @Inject constructor(@ApplicationContext private val context: Context) {

    private val manager = NotificationManagerCompat.from(context)

    private val avatar: Bitmap? by lazy { roundAvatar() }

    /** Safe to call on every start: creating an existing channel only updates its name and description. */
    fun createChannels() {
        val system = context.getSystemService(NotificationManager::class.java) ?: return
        system.createNotificationChannels(
            listOf(
                NotificationChannel(CHANNEL_URGENT, "Urgent", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Overdue and high-importance reminders"
                },
                NotificationChannel(CHANNEL_REMINDERS, "Reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Everything else that's coming up"
                },
                // v2: low importance, so no sound and no heads-up; it just sits in the shade.
                NotificationChannel(CHANNEL_BRIEF, "Morning brief", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Your day at a glance, once a morning"
                    setSound(null, null)
                    enableVibration(false)
                },
            ),
        )
    }

    /** Shows (or replaces) the reminder for [task] as of [now]. False if notifications are blocked. */
    fun show(task: Task, now: Instant): Boolean {
        if (!canPost()) return false
        val copy = reminderCopy(task, now, ZoneId.systemDefault())
        val urgent = copy.channel == ReminderChannel.URGENT
        val others = shownReminders().filter { it.id != notificationId(task.id) }
        val burst = others.any { now.toEpochMilli() - it.postTime in 0 until BURST_WINDOW_MS }
        val notification = NotificationCompat.Builder(context, if (urgent) CHANNEL_URGENT else CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setLargeIcon(avatar)
            .setColor(ContextCompat.getColor(context, R.color.violet))
            .setContentTitle(copy.title)
            .setContentText(copy.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(copy.body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(if (urgent) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT)
            .setWhen(now.toEpochMilli())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(ReminderIntents.openTask(context, task.id))
            .addAction(0, "Done", ReminderIntents.action(context, task.id, ReminderIntents.ACTION_DONE, task.dueAt))
            .addAction(
                0, "Snooze 1h",
                ReminderIntents.action(context, task.id, ReminderIntents.ACTION_SNOOZE_HOUR, task.dueAt),
            )
            .addAction(
                0, "Tomorrow 9 AM",
                ReminderIntents.action(context, task.id, ReminderIntents.ACTION_TOMORROW, task.dueAt),
            )
            .setGroup(GROUP)
            .setSilent(burst)
            .addExtras(Bundle().apply { putLong(EXTRA_SHOWN_DUE_AT, task.dueAt ?: ReminderIntents.NO_TIME) })
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        manager.notify(TAG_TASK, notificationId(task.id), notification)
        if (others.isNotEmpty()) {
            val anyUrgent = urgent || others.any { it.notification.channelId == CHANNEL_URGENT }
            postSummary(listOf(copy.title) + others.map { it.title() }, anyUrgent)
        }
        return true
    }

    /**
     * Shows (or replaces) the morning brief: one notification (tag [TAG_BRIEF]), silent, outside the reminders'
     * group; a tap opens Home. False if notifications are blocked.
     */
    @SuppressLint("MissingPermission") // hasPostPermission() is checked first.
    fun showBrief(brief: MorningBrief, now: Instant): Boolean {
        if (!canPost() || !hasPostPermission()) return false
        val notification = NotificationCompat.Builder(context, CHANNEL_BRIEF)
            .setSmallIcon(R.drawable.ic_notification)
            .setLargeIcon(avatar)
            .setColor(ContextCompat.getColor(context, R.color.violet))
            .setContentTitle(brief.title)
            .setContentText(brief.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(brief.body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setWhen(now.toEpochMilli())
            .setShowWhen(true)
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(BriefIntents.openHome(context))
            .build()
        manager.notify(TAG_BRIEF, BRIEF_ID, notification)
        return true
    }

    fun cancelBrief() = manager.cancel(TAG_BRIEF, BRIEF_ID)

    /**
     * v3: a location reminder ("You're at DMart" / "Buy milk. Tick it off while you're there."), on the urgent
     * channel (it's only useful right now), with **Done**, **Next visit** ([nextVisit]: just clears it, the fence fires
     * again next time) and **Tomorrow 9 AM** (a snooze; an undated task gets an alarm at the snooze time). No "Snooze
     * 1h": an hour later you're rarely still there. It's the task's one notification (same tag and id), so the buttons
     * clear it as they do a time reminder. False if notifications are blocked.
     */
    @SuppressLint("MissingPermission") // hasPostPermission() is checked first.
    fun showLocation(task: Task, trigger: LocationTrigger, now: Instant, nextVisit: PendingIntent): Boolean {
        if (!canPost() || !hasPostPermission()) return false
        val copy = locationReminderCopy(task, trigger)
        val notification = NotificationCompat.Builder(context, CHANNEL_URGENT)
            .setSmallIcon(R.drawable.ic_notification)
            .setLargeIcon(avatar)
            .setColor(ContextCompat.getColor(context, R.color.violet))
            .setContentTitle(copy.title)
            .setContentText(copy.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(copy.body))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setWhen(now.toEpochMilli())
            .setShowWhen(true)
            .setAutoCancel(true)
            .setContentIntent(ReminderIntents.openTask(context, task.id))
            .addAction(0, "Done", ReminderIntents.action(context, task.id, ReminderIntents.ACTION_DONE, task.dueAt))
            .addAction(0, "Next visit", nextVisit)
            .addAction(
                0, "Tomorrow 9 AM",
                ReminderIntents.action(context, task.id, ReminderIntents.ACTION_TOMORROW, task.dueAt),
            )
            .addExtras(Bundle().apply { putLong(EXTRA_SHOWN_DUE_AT, task.dueAt ?: ReminderIntents.NO_TIME) })
            .build()
        manager.notify(TAG_TASK, notificationId(task.id), notification)
        return true
    }

    private fun hasPostPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun cancel(taskId: Long) {
        manager.cancel(TAG_TASK, notificationId(taskId))
        // Cancelling a summary cancels its children, so it only goes once no reminder is left.
        if (shownReminders().none { it.id != notificationId(taskId) }) manager.cancel(TAG_SUMMARY, SUMMARY_ID)
    }

    /** Quiet summary for the group; the child that started the burst already alerted. */
    @SuppressLint("MissingPermission") // Only called from show(), after the permission check.
    private fun postSummary(titles: List<String>, urgent: Boolean) {
        val summary = NotificationCompat.Builder(context, if (urgent) CHANNEL_URGENT else CHANNEL_REMINDERS)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ContextCompat.getColor(context, R.color.violet))
            .setContentTitle("${titles.size} things need you")
            .setStyle(
                NotificationCompat.InboxStyle().also { style -> titles.forEach { style.addLine(it) } }
                    .setSummaryText("${titles.size} reminders"),
            )
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setGroup(GROUP)
            .setGroupSummary(true)
            .setSilent(true)
            .setAutoCancel(true)
            .build()
        manager.notify(TAG_SUMMARY, SUMMARY_ID, summary)
    }

    private fun shownReminders() = manager.activeNotifications.filter { it.tag == TAG_TASK }

    private fun StatusBarNotification.title(): String =
        notification.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString().orEmpty()

    /**
     * Clears a shown reminder that no longer applies: the task is gone or finished, snoozed for later, or
     * its due time moved (a recurring task was completed, or the date was edited).
     */
    fun syncWith(taskId: Long, task: Task?, now: Instant) {
        val shown = manager.activeNotifications.firstOrNull {
            it.tag == TAG_TASK && it.id == notificationId(taskId)
        } ?: return
        val shownDueAt = shown.notification.extras.getLong(EXTRA_SHOWN_DUE_AT, ReminderIntents.NO_TIME)
        val snoozedForLater = task?.status == TaskStatus.SNOOZED && (task.snoozedUntil ?: 0) > now.toEpochMilli()
        val outdated = task == null ||
            (task.status != TaskStatus.ACTIVE && task.status != TaskStatus.SNOOZED) ||
            snoozedForLater ||
            (task.dueAt ?: ReminderIntents.NO_TIME) != shownDueAt
        if (outdated) cancel(taskId)
    }

    /** Task ids with a reminder showing. */
    fun shownTaskIds(): List<Long> = shownReminders().map { it.id.toLong() }

    private fun canPost(): Boolean = manager.areNotificationsEnabled()

    /** The round Wingman face for the large icon. */
    private fun roundAvatar(): Bitmap? {
        val source = BitmapFactory.decodeResource(context.resources, R.drawable.wingman_head) ?: return null
        val size = AVATAR_PX
        val scale = size.toFloat() / minOf(source.width, source.height)
        val shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(
                Matrix().apply {
                    setScale(scale, scale)
                    postTranslate((size - source.width * scale) / 2f, (size - source.height * scale) / 2f)
                },
            )
        }
        val output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.shader = shader }
        Canvas(output).drawCircle(size / 2f, size / 2f, size / 2f, paint)
        return output
    }

    companion object {
        const val CHANNEL_URGENT = "urgent"
        const val CHANNEL_REMINDERS = "reminders"
        const val CHANNEL_BRIEF = "brief"
        private const val TAG_BRIEF = "brief"
        private const val BRIEF_ID = 1
        private const val TAG_TASK = "task"
        private const val TAG_SUMMARY = "summary"
        private const val SUMMARY_ID = 0
        private const val GROUP = "com.wingman.app.REMINDERS"

        /** Reminders posted this close together count as one burst. */
        private const val BURST_WINDOW_MS = 2 * 60_000L
        private const val EXTRA_SHOWN_DUE_AT = "com.wingman.app.shownDueAt"
        private const val AVATAR_PX = 192

        /** Room ids are small positive numbers; this keeps them as they are. */
        fun notificationId(taskId: Long): Int = taskId.toInt()
    }
}
